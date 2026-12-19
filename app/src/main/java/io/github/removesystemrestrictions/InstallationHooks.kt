package io.github.removesystemrestrictions

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.View
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.security.MessageDigest
import java.util.zip.ZipFile

internal class InstallationHooks(
    private val module: XposedModule,
    private val enabled: (Context, String) -> Boolean,
) {
    fun installClient(loader: ClassLoader, apkPath: String) {
        if (!matchesAnyDex(apkPath, "classes.dex", SUPPORTED_INSTALLER_DEX)) {
            module.log(Log.WARN, TAG, "Unsupported installer DEX. Installation hooks skipped.")
            return
        }
        val fragment = Class.forName("w5.d0", false, loader)
        val base = Class.forName("t5.g", false, loader)
        val getContext = fragment.getMethod("getContext")
        val installButton = fragment.getDeclaredMethod("L0")
        val continueInstall = fragment.getDeclaredMethod("d2")
        val startInstall = fragment.getDeclaredMethod("r0")
        val setAuthorized = base.getDeclaredMethod("Q0", Boolean::class.javaPrimitiveType)
        val networkWarning = fragment.getDeclaredMethod("z2", fragment, View::class.java)
        val authorize = fragment.getDeclaredMethod(
            "l2", Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        )
        val developerCheck = fragment.getDeclaredMethod("U1")
        val proceed = module.getInvoker(continueInstall)
        val clickInstall = module.getInvoker(installButton)
        val authorizeInstall = module.getInvoker(setAuthorized)
        val install = module.getInvoker(startInstall)

        fun context(owner: Any?): Context? {
            val context = getContext.invoke(owner) as? Activity ?: return null
            return context.takeUnless { it.isFinishing || it.isDestroyed }
        }

        module.hook(networkWarning).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .intercept { chain ->
                val owner = chain.getArg(0)
                val context = context(owner)
                if (context == null || !enabled(context, SettingsProvider.KEY_SKIP_INSTALL_AUTH)) {
                    return@intercept chain.proceed()
                }
                module.log(Log.INFO, TAG, "Continuing past the installer network authorization warning.")
                clickInstall.invoke(owner)
            }
        module.hook(authorize).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .intercept { chain ->
                val context = context(chain.thisObject)
                if (context == null || !enabled(context, SettingsProvider.KEY_SKIP_INSTALL_AUTH)) {
                    return@intercept chain.proceed()
                }
                module.log(Log.INFO, TAG, "Skipping the installer's one-time authorization.")
                authorizeInstall.invoke(chain.thisObject, true)
                install.invoke(chain.thisObject)
            }
        module.hook(developerCheck).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .intercept { chain ->
                val context = context(chain.thisObject)
                if (context == null || !enabled(context, SettingsProvider.KEY_SKIP_DEVELOPER_VERIFICATION)) {
                    return@intercept chain.proceed()
                }
                module.log(Log.INFO, TAG, "Skipping the installer developer verification prompt.")
                proceed.invoke(chain.thisObject)
            }
        // Restore calls that ART may have inlined into the install button and dialog callbacks.
        fragment.declaredMethods.filter { !java.lang.reflect.Modifier.isAbstract(it.modifiers) }
            .forEach { module.deoptimize(it) }
        module.log(Log.INFO, TAG, "Installation UI hooks registered.")
    }

    fun installSystem(loader: ClassLoader) {
        if (!matchesDex("/system/framework/services.jar", "classes3.dex", SERVICES_DEX)) {
            module.log(Log.WARN, TAG, "Unsupported system services DEX. Developer verification hook skipped.")
            return
        }
        val sessionClass = Class.forName("com.android.server.pm.PackageInstallerSession", false, loader)
        val shouldVerify = sessionClass.getDeclaredMethod("shouldUseVerificationService")
        val source = sessionClass.getDeclaredField("mOriginalInstallerPackageName").apply { isAccessible = true }
        val user = sessionClass.getDeclaredField("userId").apply { isAccessible = true }
        val params = sessionClass.getDeclaredField("params").apply { isAccessible = true }
        val sessionParams = Class.forName("android.content.pm.PackageInstaller\$SessionParams")
        val staged = sessionParams.getDeclaredField("isStaged").apply { isAccessible = true }
        val flags = sessionParams.getDeclaredField("installFlags").apply { isAccessible = true }
        val settings = SystemSettings()
        module.hook(shouldVerify).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .intercept { chain ->
                val owner = chain.thisObject
                val sessionParamsValue = params.get(owner)
                if (!settings.skipDeveloperVerification || user.getInt(owner) != 0 ||
                    source.get(owner) != INSTALLER || staged.getBoolean(sessionParamsValue) ||
                    flags.getInt(sessionParamsValue) and INSTALL_APEX != 0
                ) {
                    return@intercept chain.proceed()
                }
                module.log(Log.INFO, TAG, "Skipping developer verification for a Xiaomi installer APK session.")
                false
            }
        sessionClass.declaredMethods.filter {
            it.name == "startDeveloperVerificationSession" || it.name == "destroyInternal"
        }.forEach { module.deoptimize(it) }
        sessionClass.declaredConstructors.forEach { module.deoptimize(it) }

        val manager = Class.forName("com.android.server.SystemServiceManager", false, loader)
        val bootPhase = manager.declaredMethods.single { it.name == "startBootPhase" }
        val context = manager.getDeclaredField("mContext").apply { isAccessible = true }
        module.hook(bootPhase).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .intercept { chain ->
                val result = chain.proceed()
                if (chain.getArg(1) == 1000) settings.start(context.get(chain.thisObject) as Context)
                result
            }
        module.log(Log.INFO, TAG, "System developer verification hook registered.")
    }

    // Query the module provider off the package-manager thread and outside session locks.
    private inner class SystemSettings {
        @Volatile var skipDeveloperVerification = false
            private set
        private var started = false

        @Synchronized fun start(context: Context) {
            if (started) return
            started = true
            val thread = HandlerThread("RemoveRestrictionsSettings").apply { start() }
            val handler = Handler(thread.looper)
            fun refresh() {
                skipDeveloperVerification = try {
                    fun read(key: String): Boolean {
                        val uri = SettingsProvider.CONTENT_URI.buildUpon().path(key).build()
                        return context.contentResolver.query(uri, null, null, null, null)?.use {
                            it.moveToFirst() && it.getInt(it.getColumnIndexOrThrow(SettingsProvider.COLUMN_VALUE)) != 0
                        } ?: false
                    }
                    read(SettingsProvider.KEY_MASTER_ENABLED) &&
                        read(SettingsProvider.KEY_SKIP_DEVELOPER_VERIFICATION)
                } catch (_: Exception) {
                    false
                }
            }
            handler.post {
                try {
                    context.contentResolver.registerContentObserver(
                        android.net.Uri.parse("content://${SettingsProvider.AUTHORITY}"), true,
                        object : ContentObserver(handler) {
                            override fun onChange(selfChange: Boolean) = refresh()
                        },
                    )
                    context.registerReceiver(object : BroadcastReceiver() {
                        override fun onReceive(context: Context, intent: Intent) {
                            refresh()
                            ModuleStatus.reportRuntimeStatus(context, ModuleStatus.COMP_SYSTEM_INSTALL, ModuleStatus.STATE_ACTIVE)
                        }
                    }, IntentFilter(Intent.ACTION_USER_UNLOCKED), null, handler, Context.RECEIVER_NOT_EXPORTED)
                    refresh()
                    ModuleStatus.reportRuntimeStatus(context, ModuleStatus.COMP_SYSTEM_INSTALL, ModuleStatus.STATE_ACTIVE)
                } catch (error: Exception) {
                    skipDeveloperVerification = false
                    module.log(Log.WARN, TAG, "System settings observer unavailable. Bypass disabled.", error)
                }
            }
        }
    }

    private fun matchesDex(path: String, entry: String, expected: String): Boolean {
        return matchesAnyDex(path, entry, setOf(expected))
    }

    private fun matchesAnyDex(path: String, entry: String, expected: Set<String>): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        ZipFile(path).use { zip ->
            val dex = zip.getEntry(entry) ?: return false
            zip.getInputStream(dex).use { input ->
                val buffer = ByteArray(32768)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } in expected
    }

    companion object {
        const val INSTALLER = "com.miui.packageinstaller"
        private const val TAG = "RemoveSystemRestrictions"
        private const val INSTALL_APEX = 0x20000
        private val SUPPORTED_INSTALLER_DEX = setOf(
            // 5.5.8.1.0-20261106
            "c66fe06aee2dfa5e2da665bf7390b8160c56789a1533c0ed637dc6f7bb42e4d7",
            // 5.5.9.0.0-20261119
            "0faad24c39f384f03c62a08cb875099a6c9683da71cac429731c1b264dec1305",
        )
        private const val SERVICES_DEX = "5d618b3e919c8c3e723a4c76414be5f6c3c0d3de938e2828fe4fb6eeb8e1b06c"
    }
}
