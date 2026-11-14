package io.github.installviausbwithoutsim

import android.app.Activity
import android.os.AsyncTask
import android.os.Build
import android.os.Looper
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Modifier
import java.security.MessageDigest
import java.util.zip.ZipFile

class InstallViaUsbModule : XposedModule() {
    private var isSecurityCenterProcess = false

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        isSecurityCenterProcess = !param.isSystemServer && param.processName == SECURITY_CENTER
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (!isSecurityCenterProcess || !param.isFirstPackage || param.packageName != SECURITY_CENTER) return
        if (Build.DEVICE != DEVICE || Build.VERSION.INCREMENTAL != BUILD ||
            Build.VERSION.SDK_INT != SDK
        ) {
            log(Log.INFO, TAG, "Unsupported firmware or Security Center version. Hook skipped.")
            return
        }

        try {
            if (!matchesSecurityCenterDex(param.applicationInfo.sourceDir)) {
                log(Log.INFO, TAG, "Unsupported Security Center DEX. Hook skipped.")
                return
            }
            installHook(param.classLoader)
            log(Log.INFO, TAG, "Hook registered for the Install via USB SIM denial.")
        } catch (error: Exception) {
            log(Log.WARN, TAG, "Hook unavailable. Stock verification remains active.", error)
        } catch (error: LinkageError) {
            log(Log.WARN, TAG, "Hook unavailable. Stock verification remains active.", error)
        }
    }

    private fun matchesSecurityCenterDex(apkPath: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        ZipFile(apkPath).use { apk ->
            val dex = apk.getEntry("classes3.dex") ?: return false
            if (dex.size != SECURITY_CENTER_DEX_SIZE) return false
            apk.getInputStream(dex).use { input ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val size = input.read(buffer)
                    if (size == -1) break
                    digest.update(buffer, 0, size)
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == SECURITY_CENTER_DEX_SHA256
    }

    private fun installHook(loader: ClassLoader) {
        val activityClass = Class.forName(VERIFY_ACTIVITY, false, loader).asSubclass(Activity::class.java)
        val taskClass = Class.forName("$VERIFY_ACTIVITY\$b", false, loader)
        check(taskClass.classLoader === loader && activityClass.classLoader === loader)
        check(taskClass.superclass == AsyncTask::class.java)

        // This is the AsyncTask override as stored in DEX. Its typed delegate is obfuscated.
        val callback = taskClass.getDeclaredMethod("onPostExecute", Any::class.java)
        check(callback.returnType == Void.TYPE && callback.isBridge && !Modifier.isStatic(callback.modifiers))
        val activityRef = taskClass.getDeclaredField("a")
        check(activityRef.type == WeakReference::class.java && !Modifier.isStatic(activityRef.modifiers))
        activityRef.isAccessible = true

        hook(callback).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            if (chain.getArg(0) != SIM_DENIAL || Looper.myLooper() != Looper.getMainLooper()) {
                return@intercept chain.proceed()
            }
            val owner = (activityRef.get(chain.thisObject) as? WeakReference<*>)?.get()
            if (owner?.javaClass != activityClass) return@intercept chain.proceed()
            val activity = activityClass.cast(owner) ?: return@intercept chain.proceed()
            val intent = activity.intent
            if (activity.isFinishing || activity.isDestroyed || activity.callingPackage != SETTINGS ||
                intent?.action != VERIFY_ACTION || intent.getBooleanExtra("is_input", false)
            ) {
                return@intercept chain.proceed()
            }

            log(Log.INFO, TAG, "Overriding the SIM denial for the Settings USB install switch.")
            // null is Xiaomi's success result. The original callback handles persistence and UI.
            chain.proceed(arrayOfNulls<Any>(1))
        }
    }

    private companion object {
        const val TAG = "InstallViaUsbWithoutSim"
        const val DEVICE = "xuanyuan"
        const val BUILD = "OS4.0.3.0.XOACNXM"
        const val SDK = 37
        const val SECURITY_CENTER_DEX_SIZE = 8_571_668L
        const val SECURITY_CENTER_DEX_SHA256 = "262174ba91e0609016bea82e9f68d2ece049ef1a3a107014cbfacc0d104a65ce"
        const val SETTINGS = "com.android.settings"
        const val SECURITY_CENTER = "com.miui.securitycenter"
        const val VERIFY_ACTIVITY = "com.miui.permcenter.install.AdbInstallVerifyActivity"
        const val VERIFY_ACTION = "com.miui.securitycenter.action.ADB_INSTALL_VERIFY"
        const val SIM_DENIAL = "Insert your SIM card"
    }
}
