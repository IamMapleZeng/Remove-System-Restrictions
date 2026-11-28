package io.github.removesystemrestrictions

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Entry points verified against the target firmware's DEX, never arbitrary dialogs. */
internal class SystemConfirmationHooks(
    private val module: XposedModule,
    private val enabled: (Context, String) -> Boolean,
) {
    fun installSecurityCenter(loader: ClassLoader) {
        register("special permission confirmations") { specialPermissions(loader) }
        register("USB security confirmation") {
            stepActivity(loader, "com.miui.permcenter.install.AdbInputApplyActivity", "f", "h", "e", 3)
        }
        register("root permission confirmation") {
            stepActivity(loader, "com.miui.permcenter.root.RootApplyActivity", "f", "h", "c", 5)
        }
        register("ADB install confirmation") { adbInstall(loader) }
        register("accessibility service confirmation") { accessibility(loader) }
    }

    fun installSettings(loader: ClassLoader, apkPath: String) {
        if (Build.DEVICE != "xuanyuan" || Build.VERSION.INCREMENTAL != "OS4.0.3.0.XOACNXM" ||
            Build.VERSION.SDK_INT != 37) return
        register("bootloader option confirmation") {
            checkDex(apkPath, "classes2.dex", "d29c06640ecb84e2ed5c34f686145c53754fdde73c10a2b07bd023ab8eeb20de")
            stepActivity(loader, "com.android.settings.BootloaderApplyActivity",
                "mCurrentStep", "mHandler", "mAcceptButton", 5)
        }
        register("privacy revocation confirmation") {
            checkDex(apkPath, "classes3.dex", "e186227feee882cef11277469d1cffe68e6b18f66eaa57f455b2da455205bed9")
            privacyRevocation(loader)
        }
    }

    private fun active(activity: Activity): Boolean =
        Looper.myLooper() == Looper.getMainLooper() && !activity.isFinishing &&
            !activity.isDestroyed && enabled(activity, SettingsProvider.KEY_SKIP_SYSTEM_CONFIRMATIONS)

    private fun specialPermissions(loader: ClassLoader) {
        val base = Class.forName("com.miui.permcenter.privacymanager.InterceptBaseFragment", false, loader)
        val permission = Class.forName("com.miui.permcenter.privacymanager.InterceptPermissionFragment", false, loader)
        val miui = Class.forName("com.miui.permcenter.privacymanager.InterceptMIUIFragment", false, loader)
        val getActivity = base.getMethod("getActivity")
        val timer = field(base, "b", Handler::class.java)
        val checkbox = field(permission, "k", CheckBox::class.java)
        val accept = base.getMethod("e0", Boolean::class.javaPrimitiveType)
        val update = base.getMethod("k0", Int::class.javaPrimitiveType)
        val inflate = base.getDeclaredMethod("onInflateView",
            LayoutInflater::class.java, ViewGroup::class.java, Bundle::class.java)
        module.hook(inflate).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            val result = chain.proceed()
            val owner = chain.thisObject ?: return@intercept result
            // Only the two verified implementations; their overrides apply USB/MIUI side effects.
            if (owner.javaClass != permission && owner.javaClass != miui) return@intercept result
            val activity = getActivity.invoke(owner) as? Activity ?: return@intercept result
            if (!active(activity)) return@intercept result
            (timer.get(owner) as? Handler)?.removeCallbacksAndMessages(null)
            update.invoke(owner, 0)
            if (permission.isInstance(owner)) (checkbox.get(owner) as? CheckBox)?.isChecked = true
            accept.invoke(owner, true)
            module.log(Log.INFO, TAG, "Accepted special permission confirmation: ${owner.javaClass.simpleName}.")
            result
        }
    }

    private fun stepActivity(loader: ClassLoader, name: String, stepName: String,
                             handlerName: String, buttonName: String, finalStep: Int) {
        val type = Class.forName(name, false, loader).asSubclass(Activity::class.java)
        val step = field(type, stepName, Int::class.javaPrimitiveType!!)
        val handler = field(type, handlerName, Handler::class.java)
        val button = field(type, buttonName, Button::class.java)
        val click = module.getInvoker(type.getDeclaredMethod("onClick", View::class.java))
        module.hook(type.getDeclaredMethod("onCreate", Bundle::class.java))
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                val result = chain.proceed()
                val activity = chain.thisObject as? Activity ?: return@intercept result
                if (!active(activity)) return@intercept result
                val accept = button.get(activity) as? Button ?: return@intercept result
                // Null when the original USB flow has already launched its verification activity.
                val timer = handler.get(activity) as? Handler ?: return@intercept result
                timer.removeMessages(100)
                step.setInt(activity, finalStep)
                click.invoke(activity, accept)
                module.log(Log.INFO, TAG, "Accepted confirmation steps: $name.")
                result
            }
    }

    private fun adbInstall(loader: ClassLoader) {
        val type = Class.forName("com.miui.permcenter.install.AdbInstallActivity", false, loader)
        val dialogType = Class.forName("miuix.appcompat.app.AlertDialog", false, loader)
        val timer = field(type, "m", Handler::class.java)
        val click = module.getInvoker(type.getDeclaredMethod("onClick",
            DialogInterface::class.java, Int::class.javaPrimitiveType))
        module.hook(type.getDeclaredMethod("onDialogCreated", dialogType))
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                val result = chain.proceed() // Initializes the APK data and checkbox used by onClick.
                val activity = chain.thisObject as? Activity ?: return@intercept result
                if (!active(activity)) return@intercept result
                val dialog = chain.getArg(0) as? DialogInterface ?: return@intercept result
                (timer.get(activity) as? Handler)?.removeMessages(10)
                click.invoke(activity, dialog, -2) // This dialog's NEGATIVE button means continue install.
                dialog.dismiss()
                module.log(Log.INFO, TAG, "Accepted ADB installation confirmation.")
                result
            }
    }

    private fun accessibility(loader: ClassLoader) {
        val type = Class.forName("com.miui.permcenter.AccessibilityServiceActivity", false, loader)
        val dialogType = Class.forName("miuix.appcompat.app.AlertDialog", false, loader)
        val info = type.getDeclaredField("g").apply { isAccessible = true }
        val component = type.getDeclaredField("i").apply { isAccessible = true }
        val click = module.getInvoker(type.getDeclaredMethod("onClick",
            DialogInterface::class.java, Int::class.javaPrimitiveType))
        module.hook(type.getDeclaredMethod("onDialogCreated", dialogType))
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                val activity = chain.thisObject as? Activity
                if (activity == null || !active(activity) || info.get(activity) == null ||
                    component.get(activity) == null) return@intercept chain.proceed()
                // onActivityCreated has already validated the caller and initialized its Messenger.
                click.invoke(activity, chain.getArg(0), -1)
                module.log(Log.INFO, TAG, "Accepted accessibility service confirmation.")
                null
            }
    }

    private fun privacyRevocation(loader: ClassLoader) {
        val type = Class.forName("com.android.settings.privacy.PrivacyRevocationSettings", false, loader)
        val dialog = type.getDeclaredField("mRevokeDialog").apply { isAccessible = true }
        val timer = field(type, "mCountdownTimer", CountDownTimer::class.java)
        val click = type.declaredMethods.single { it.name == "handleClick" && it.parameterCount == 1 }
        module.hook(click).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            val result = chain.proceed()
            val activity = chain.thisObject as? Activity ?: return@intercept result
            if (!active(activity)) return@intercept result
            val owner = dialog.get(activity) ?: return@intercept result
            val showing = owner.javaClass.getMethod("isShowing").invoke(owner) as? Boolean
            if (showing != true) return@intercept result
            (timer.get(activity) as? CountDownTimer)?.cancel()
            val button = owner.javaClass.getMethod("getButton", Int::class.javaPrimitiveType)
                .invoke(owner, -1) as? Button ?: return@intercept result
            button.isEnabled = true
            button.performClick()
            module.log(Log.INFO, TAG, "Accepted privacy revocation confirmation.")
            result
        }
    }

    private fun field(type: Class<*>, name: String, expected: Class<*>): Field =
        type.getDeclaredField(name).apply {
            check(expected.isAssignableFrom(this.type)) { "Unexpected field ${type.name}.$name" }
            isAccessible = true
        }

    private fun checkDex(path: String, entry: String, expected: String) {
        val actual = ZipFile(path).use { zip ->
            zip.getInputStream(checkNotNull(zip.getEntry(entry))).use { input ->
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(32768)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }
        }
        check(actual == expected) { "Unsupported $entry; confirmation hook skipped" }
    }

    private inline fun register(label: String, action: () -> Unit) {
        try {
            action()
            module.log(Log.INFO, TAG, "Registered $label.")
        } catch (error: Exception) {
            module.log(Log.WARN, TAG, "Could not register $label.", error)
        } catch (error: LinkageError) {
            module.log(Log.WARN, TAG, "Could not register $label.", error)
        }
    }

    private companion object {
        const val TAG = "RemoveSystemRestrictions"
    }
}
