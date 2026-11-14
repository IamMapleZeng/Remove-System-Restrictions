package io.github.installviausbwithoutsim

import android.app.Activity
import android.os.AsyncTask
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.util.Log
import android.view.View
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
            installVerificationHook(param.classLoader)
            installCountdownHooks(param.classLoader)
            log(Log.INFO, TAG, "Hooks registered for USB verification and the security debugging countdown.")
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

    private fun installVerificationHook(loader: ClassLoader) {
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
            val intent = activity.intent ?: return@intercept chain.proceed()
            if (activity.isFinishing || activity.isDestroyed) return@intercept chain.proceed()

            val isInput = intent.getBooleanExtra("is_input", false)
            val fromDeveloperOptions = if (isInput) {
                val caller = activity.callingActivity
                caller?.packageName == SECURITY_CENTER && caller.className == INPUT_ACTIVITY &&
                    intent.action == null && intent.component?.className == VERIFY_ACTIVITY
            } else {
                activity.callingPackage == SETTINGS && intent.action == VERIFY_ACTION
            }
            if (!fromDeveloperOptions) return@intercept chain.proceed()

            val option = if (isInput) "USB debugging (Security settings)" else "the Settings USB install switch"
            log(Log.INFO, TAG, "Overriding the SIM denial for $option.")
            // null is Xiaomi's success result. The original callback handles persistence and UI.
            chain.proceed(arrayOfNulls<Any>(1))
        }
    }

    private fun installCountdownHooks(loader: ClassLoader) {
        val activityClass = Class.forName(INPUT_ACTIVITY, false, loader).asSubclass(Activity::class.java)
        val handlerClass = Class.forName("$INPUT_ACTIVITY\$a", false, loader).asSubclass(Handler::class.java)
        check(activityClass.classLoader === loader && handlerClass.classLoader === loader)
        val countdown = activityClass.getDeclaredField("g")
        val handlerField = activityClass.getDeclaredField("h")
        check(countdown.type == Int::class.javaPrimitiveType && !Modifier.isStatic(countdown.modifiers))
        check(handlerField.type == Handler::class.java && !Modifier.isStatic(handlerField.modifiers))
        countdown.isAccessible = true
        handlerField.isAccessible = true
        val entryPoints = listOf(
            activityClass.getDeclaredMethod("onCreate", Bundle::class.java),
            activityClass.getDeclaredMethod("onClick", View::class.java),
        )
        for (method in entryPoints) {
            hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                val result = chain.proceed()
                val activity = activityClass.cast(chain.thisObject) ?: return@intercept result
                if (Looper.myLooper() != Looper.getMainLooper() || activity.isFinishing ||
                    activity.isDestroyed || activity.callingPackage != SETTINGS ||
                    activity.intent?.action != INPUT_ACTION
                ) {
                    return@intercept result
                }
                val handler = handlerClass.cast(handlerField.get(activity)) ?: return@intercept result
                if (!handler.hasMessages(COUNTDOWN_TICK) || countdown.getInt(activity) != 5) {
                    return@intercept result
                }

                // The original last tick restores the localized label and enables the button.
                handler.removeMessages(COUNTDOWN_TICK)
                countdown.setInt(activity, 1)
                val tick = Message.obtain(handler, COUNTDOWN_TICK)
                try {
                    handler.handleMessage(tick)
                } finally {
                    tick.recycle()
                }
                log(Log.INFO, TAG, "Completed the security debugging countdown.")
                result
            }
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
        const val INPUT_ACTIVITY = "com.miui.permcenter.install.AdbInputApplyActivity"
        const val INPUT_ACTION = "com.miui.securitycenter.action.ADB_INPUT_APPLY"
        const val VERIFY_ACTIVITY = "com.miui.permcenter.install.AdbInstallVerifyActivity"
        const val VERIFY_ACTION = "com.miui.securitycenter.action.ADB_INSTALL_VERIFY"
        const val COUNTDOWN_TICK = 100
        const val SIM_DENIAL = "Insert your SIM card"
    }
}
