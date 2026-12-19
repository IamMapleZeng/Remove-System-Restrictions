package io.github.removesystemrestrictions

import android.app.Activity
import android.content.Context
import android.net.Uri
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

class RemoveSystemRestrictionsModule : XposedModule() {
    private var isSecurityCenterProcess = false
    private var isSettingsProcess = false
    private var isInstallerProcess = false
    private var isPermissionManagerProcess = false
    private var isScreenshotProcess = false
    private var isSystemUiProcess = false
    private var isPowerKeeperProcess = false
    private var isThemeManagerProcess = false
    private val nameComplianceHooks by lazy { NameComplianceHooks(this, ::isFeatureEnabled) }
    private val systemConfirmationHooks by lazy { SystemConfirmationHooks(this, ::isFeatureEnabled) }
    private val installationHooks by lazy { InstallationHooks(this, ::isFeatureEnabled) }
    private val invisibleWatermarkDisableHooks by lazy { InvisibleWatermarkDisableHooks(this, ::isFeatureEnabled) }
    private val screenshotSanitizerHooks by lazy { ScreenshotSanitizerHooks(this, ::isFeatureEnabled) }
    private val neverSleepHooks by lazy { NeverSleepHooks(this, ::isFeatureEnabled) }
    private val systemRestrictionsHooks by lazy { SystemRestrictionsHooks(this) }
    private val systemUiAndSettingsHooks by lazy { SystemUiAndSettingsHooks(this, ::isFeatureEnabled) }
    private val powerAndSecurityHooks by lazy { PowerAndSecurityHooks(this, ::isFeatureEnabled) }
    private val themeAndLauncherHooks by lazy { ThemeAndLauncherHooks(this, ::isFeatureEnabled) }

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        if (!param.isSystemServer) {
            when (param.processName) {
                SECURITY_CENTER -> isSecurityCenterProcess = true
                SETTINGS -> isSettingsProcess = true
                InstallationHooks.INSTALLER -> isInstallerProcess = true
                NameComplianceHooks.PACKAGE -> isPermissionManagerProcess = true
                ScreenshotSanitizerHooks.MIUI_SCREENSHOT -> isScreenshotProcess = true
                ScreenshotSanitizerHooks.SYSTEM_UI -> isSystemUiProcess = true
                PowerAndSecurityHooks.POWER_KEEPER -> isPowerKeeperProcess = true
                ThemeAndLauncherHooks.THEME_MANAGER -> isThemeManagerProcess = true
            }
        }
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (isPermissionManagerProcess && param.isFirstPackage && param.packageName == NameComplianceHooks.PACKAGE) {
            if (!ModuleStatus.isTargetFirmwareExact()) {
                reportStatusDeferred(ModuleStatus.COMP_PERMISSION_MANAGER, ModuleStatus.STATE_MISMATCH, "firmware")
                return
            }
            try {
                if (!ModuleStatus.matchesDex(param.applicationInfo.sourceDir, "classes.dex", ModuleStatus.LBE_DEX_SHA256)) {
                    reportStatusDeferred(ModuleStatus.COMP_PERMISSION_MANAGER, ModuleStatus.STATE_MISMATCH, "dex")
                } else {
                    nameComplianceHooks.install(param.classLoader, param.applicationInfo.sourceDir)
                    reportStatusDeferred(ModuleStatus.COMP_PERMISSION_MANAGER, ModuleStatus.STATE_ACTIVE)
                }
            } catch (error: Exception) {
                reportStatusDeferred(ModuleStatus.COMP_PERMISSION_MANAGER, ModuleStatus.STATE_FAILED, error.message.orEmpty())
                log(Log.WARN, TAG, "Background name hook unavailable.", error)
            } catch (error: LinkageError) {
                reportStatusDeferred(ModuleStatus.COMP_PERMISSION_MANAGER, ModuleStatus.STATE_FAILED, error.message.orEmpty())
                log(Log.WARN, TAG, "Background name hook unavailable.", error)
            }
        } else if (isSecurityCenterProcess && param.isFirstPackage && param.packageName == SECURITY_CENTER) {
            hookSecurityCenter(param)
        } else if (isSettingsProcess && param.isFirstPackage && param.packageName == SETTINGS) {
            hookSettings(param)
        } else if (isInstallerProcess && param.isFirstPackage && param.packageName == InstallationHooks.INSTALLER) {
            if (!ModuleStatus.isTargetBuildMatch()) {
                reportStatusDeferred(ModuleStatus.COMP_INSTALLER, ModuleStatus.STATE_MISMATCH, "firmware")
                return
            }
            try {
                if (!ModuleStatus.matchesAnyDex(param.applicationInfo.sourceDir, "classes.dex", ModuleStatus.SUPPORTED_INSTALLER_DEX)) {
                    log(Log.WARN, TAG, "Unsupported installer DEX. Installation hooks skipped.")
                    reportStatusDeferred(ModuleStatus.COMP_INSTALLER, ModuleStatus.STATE_MISMATCH, "dex")
                    return
                }
                installationHooks.installClient(param.classLoader, param.applicationInfo.sourceDir)
                reportStatusDeferred(ModuleStatus.COMP_INSTALLER, ModuleStatus.STATE_ACTIVE)
            } catch (error: Exception) {
                reportStatusDeferred(ModuleStatus.COMP_INSTALLER, ModuleStatus.STATE_FAILED, error.message.orEmpty())
                log(Log.WARN, TAG, "Installation UI hook unavailable.", error)
            } catch (error: LinkageError) {
                reportStatusDeferred(ModuleStatus.COMP_INSTALLER, ModuleStatus.STATE_FAILED, error.message.orEmpty())
                log(Log.WARN, TAG, "Installation UI hook unavailable.", error)
            }
        } else if (isScreenshotProcess && param.isFirstPackage && param.packageName == ScreenshotSanitizerHooks.MIUI_SCREENSHOT) {
            screenshotSanitizerHooks.install(param.packageName)
            reportStatusDeferred(ModuleStatus.COMP_SCREENSHOT_SANITIZER, ModuleStatus.STATE_ACTIVE, param.packageName)
        } else if (isSystemUiProcess && param.isFirstPackage && param.packageName == ScreenshotSanitizerHooks.SYSTEM_UI) {
            screenshotSanitizerHooks.install(param.packageName)
            invisibleWatermarkDisableHooks.install(param.packageName, includeCanvasHeuristics = false)
            systemUiAndSettingsHooks.installSystemUi(param.classLoader)
            reportStatusDeferred(ModuleStatus.COMP_SCREENSHOT_SANITIZER, ModuleStatus.STATE_ACTIVE, param.packageName)
            reportStatusDeferred(ModuleStatus.COMP_SYSTEM_UI, ModuleStatus.STATE_ACTIVE)
        } else if (isPowerKeeperProcess && param.isFirstPackage && param.packageName == PowerAndSecurityHooks.POWER_KEEPER) {
            powerAndSecurityHooks.installPowerKeeper(param.classLoader)
            reportStatusDeferred(ModuleStatus.COMP_POWER_KEEPER, ModuleStatus.STATE_ACTIVE)
        } else if (isThemeManagerProcess && param.isFirstPackage && param.packageName == ThemeAndLauncherHooks.THEME_MANAGER) {
            themeAndLauncherHooks.installThemeManager(param.classLoader)
            reportStatusDeferred(ModuleStatus.COMP_THEME_MANAGER, ModuleStatus.STATE_ACTIVE)
        } else if (param.isFirstPackage && param.packageName !in WATERMARK_HOOK_EXCLUDED_PACKAGES) {
            invisibleWatermarkDisableHooks.install(param.packageName, includeCanvasHeuristics = true)
            reportStatusDeferred(ModuleStatus.COMP_WATERMARK_DISABLE, ModuleStatus.STATE_ACTIVE, param.packageName)
        }
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        try {
            neverSleepHooks.installSystem(param.classLoader)
        } catch (error: Exception) {
            log(Log.WARN, TAG, "NeverSleep system hook unavailable.", error)
        } catch (error: LinkageError) {
            log(Log.WARN, TAG, "NeverSleep system hook unavailable.", error)
        }

        try {
            systemRestrictionsHooks.installSystem(param.classLoader)
        } catch (error: Exception) {
            log(Log.WARN, TAG, "SystemRestrictionsHooks unavailable.", error)
        } catch (error: LinkageError) {
            log(Log.WARN, TAG, "SystemRestrictionsHooks unavailable.", error)
        }

        if (Build.DEVICE != DEVICE || Build.VERSION.INCREMENTAL != BUILD || Build.VERSION.SDK_INT != SDK) return
        try {
            installationHooks.installSystem(param.classLoader)
        } catch (error: Exception) {
            log(Log.WARN, TAG, "System developer verification hook unavailable.", error)
        } catch (error: LinkageError) {
            log(Log.WARN, TAG, "System developer verification hook unavailable.", error)
        }
    }

    private fun isSettingEnabled(context: Context, key: String): Boolean {
        return try {
            val uri = Uri.parse("content://${SettingsProvider.AUTHORITY}/$key")
            val cursor = context.contentResolver.query(uri, null, null, null, null)
            cursor?.use {
                if (it.moveToFirst()) {
                    val valueIndex = it.getColumnIndex(SettingsProvider.COLUMN_VALUE)
                    if (valueIndex != -1) {
                        return it.getInt(valueIndex) != 0
                    }
                }
            }
            SettingsProvider.defaultValueForKey(key)
        } catch (t: Throwable) {
            SettingsProvider.defaultValueForKey(key)
        }
    }

    private fun isFeatureEnabled(context: Context, subKey: String): Boolean {
        if (!isSettingEnabled(context, SettingsProvider.KEY_MASTER_ENABLED)) {
            return false
        }
        return isSettingEnabled(context, subKey)
    }

    private fun reportStatusDeferred(component: String, state: String, detail: String = "") {
        val thread = Thread {
            try {
                Thread.sleep(800L)
                val appMethod = Class.forName("android.app.ActivityThread").getDeclaredMethod("currentApplication").apply {
                    isAccessible = true
                }
                var ctx = appMethod.invoke(null) as? Context
                if (ctx == null) {
                    Thread.sleep(1500L)
                    ctx = appMethod.invoke(null) as? Context
                }
                ModuleStatus.reportRuntimeStatus(ctx, component, state, detail)
            } catch (_: Throwable) {
            }
        }
        thread.isDaemon = true
        thread.name = "RSR-Status-$component"
        thread.start()
    }

    // =========================================================================
    // 安全中心 Hook：USB安装/调试绕过 SIM 卡限制及跳过倒计时
    // =========================================================================

    private fun hookSecurityCenter(param: XposedModuleInterface.PackageReadyParam) {
        if (Build.DEVICE != DEVICE || Build.VERSION.INCREMENTAL != BUILD ||
            Build.VERSION.SDK_INT != SDK
        ) {
            reportStatusDeferred(ModuleStatus.COMP_SECURITY_CENTER, ModuleStatus.STATE_MISMATCH, "firmware")
            log(Log.INFO, TAG, "Unsupported firmware or Security Center version. Hook skipped.")
            return
        }

        try {
            if (!matchesSecurityCenterDex(param.applicationInfo.sourceDir)) {
                reportStatusDeferred(ModuleStatus.COMP_SECURITY_CENTER, ModuleStatus.STATE_MISMATCH, "dex")
                log(Log.INFO, TAG, "Unsupported Security Center DEX. Hook skipped.")
                return
            }
            installVerificationHook(param.classLoader)
            installCountdownHooks(param.classLoader)
            systemConfirmationHooks.installSecurityCenter(param.classLoader)
            powerAndSecurityHooks.installSecurityCenterRiskBypass(param.classLoader)
            reportStatusDeferred(ModuleStatus.COMP_SECURITY_CENTER, ModuleStatus.STATE_ACTIVE)
            log(Log.INFO, TAG, "Hooks registered for USB verification and the security debugging countdown.")
        } catch (error: Exception) {
            reportStatusDeferred(ModuleStatus.COMP_SECURITY_CENTER, ModuleStatus.STATE_FAILED, error.message.orEmpty())
            log(Log.WARN, TAG, "Hook unavailable. Stock verification remains active.", error)
        } catch (error: LinkageError) {
            reportStatusDeferred(ModuleStatus.COMP_SECURITY_CENTER, ModuleStatus.STATE_FAILED, error.message.orEmpty())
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

            if (!isFeatureEnabled(activity, SettingsProvider.KEY_BYPASS_SIM)) {
                return@intercept chain.proceed()
            }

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

                if (!isFeatureEnabled(activity, SettingsProvider.KEY_SKIP_COUNTDOWN)) {
                    return@intercept result
                }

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

    // =========================================================================
    // 系统设置（com.android.settings）Hook：绕过设备名称、蓝牙名称、热点名称的联网验证
    // =========================================================================

    private fun hookSettings(param: XposedModuleInterface.PackageReadyParam) {
        val loader = param.classLoader
        hookDeviceNameVerification(loader)
        hookHotspotNameVerification(loader)
        hookBluetoothNameVerification(loader)
        neverSleepHooks.installSettings(loader)
        systemUiAndSettingsHooks.installSettings(loader)
        themeAndLauncherHooks.installSettingsLauncher(loader)
        systemConfirmationHooks.installSettings(loader, param.applicationInfo.sourceDir)
        reportStatusDeferred(ModuleStatus.COMP_SETTINGS, ModuleStatus.STATE_ACTIVE)
    }

    private fun hookDeviceNameVerification(loader: ClassLoader) {
        try {
            val checkManagerClass = Class.forName("com.android.settings.DeviceNameCheckManager", false, loader)
            val callbackInterface = Class.forName("com.android.settings.DeviceNameCheckManager\$GetResultSuccessCallback", false, loader)
            val method = checkManagerClass.getDeclaredMethod(
                "getDeviceNameCheckResult",
                Context::class.java,
                String::class.java,
                Int::class.javaPrimitiveType,
                callbackInterface
            )
            val resolveMethod = callbackInterface.methods.firstOrNull { it.name == "resolveResult" }

            hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                val context = chain.getArg(0) as? Context
                val bluetoothEditor = context?.javaClass?.name ==
                    "com.android.settings.bluetooth.BluetoothDeviceNameEditActivity" ||
                    (context as? Activity)?.intent?.getBundleExtra(":settings:show_fragment_args")
                        ?.getString(":miui:starting_window_label") == "bluetooth_label"
                val key = if (bluetoothEditor) SettingsProvider.KEY_BYPASS_BLUETOOTH_NAME
                    else NameComplianceHooks.featureForType(chain.getArg(2) as Int)
                if (context == null || key == null || !isFeatureEnabled(context, key)) {
                    return@intercept chain.proceed()
                }

                val inputName = chain.getArg(1) as? String
                val callback = chain.getArg(3)
                if (callback != null && resolveMethod != null) {
                    resolveMethod.invoke(callback, inputName)
                    log(Log.INFO, TAG, "Bypassed name editing check, type=${chain.getArg(2)}.")
                    return@intercept null
                }
                chain.proceed()
            }
            log(Log.INFO, TAG, "Hooked DeviceNameCheckManager.getDeviceNameCheckResult successfully.")
        } catch (t: Throwable) {
            log(Log.WARN, TAG, "Failed to hook DeviceNameCheckManager: ${t.message}")
        }
    }

    private fun hookHotspotNameVerification(loader: ClassLoader) {
        try {
            val tetherClass = Class.forName("com.android.settings.wifi.EditTetherFragment", false, loader)
            val method = tetherClass.getDeclaredMethod("isSoftApSsidchanged")
            val getContext = tetherClass.getMethod("getContext")
            hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                val context = getContext.invoke(chain.thisObject) as? Context
                if (context == null || !isFeatureEnabled(context, SettingsProvider.KEY_BYPASS_HOTSPOT_NAME)) {
                    return@intercept chain.proceed()
                }
                chain.proceed()
                log(Log.INFO, TAG, "Bypassed personal hotspot name online check.")
                false
            }
            deoptimize(tetherClass.getDeclaredMethod("onSave"))
            log(Log.INFO, TAG, "Hooked EditTetherFragment.isSoftApSsidchanged successfully.")
        } catch (t: Throwable) {
            log(Log.WARN, TAG, "Failed to hook EditTetherFragment: ${t.message}")
        }
    }

    private fun hookBluetoothNameVerification(loader: ClassLoader) {
        try {
            val miuiBTUtils = Class.forName("com.android.settings.bluetooth.MiuiBTUtils", false, loader)
            
            val complianceMethod = miuiBTUtils.declaredMethods.firstOrNull {
                it.name == "isSupportNameComplianceCheck" && it.parameterTypes.size == 1 && it.parameterTypes[0] == Context::class.java
            }
            if (complianceMethod != null) {
                hook(complianceMethod).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                    val context = chain.getArg(0) as? Context
                    if (context == null || !isFeatureEnabled(context, SettingsProvider.KEY_BYPASS_BLUETOOTH_NAME)) {
                        return@intercept chain.proceed()
                    }
                    log(Log.INFO, TAG, "Bypassed Bluetooth name compliance check.")
                    false
                }
            }

            val intlMethod = miuiBTUtils.declaredMethods.firstOrNull {
                it.name == "isInternationalBuild" && it.parameterTypes.isEmpty()
            }
            val currentApplication = getInvoker(
                Class.forName("android.app.ActivityThread").getDeclaredMethod("currentApplication")
            )
            if (intlMethod != null) {
                hook(intlMethod).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                    val context = currentApplication.invoke(null) as? Context
                    if (context == null || !isFeatureEnabled(context, SettingsProvider.KEY_BYPASS_BLUETOOTH_NAME)) {
                        return@intercept chain.proceed()
                    }
                    true
                }
            }

            log(Log.INFO, TAG, "Hooked MiuiBTUtils methods for Bluetooth compliance successfully.")
        } catch (t: Throwable) {
            log(Log.WARN, TAG, "Failed to hook MiuiBTUtils: ${t.message}")
        }
    }

    private companion object {
        const val TAG = "RemoveSystemRestrictions"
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
        const val MODULE_PACKAGE = "io.github.iammaplezeng.removesystemrestrictions"
        val WATERMARK_HOOK_EXCLUDED_PACKAGES = setOf(
            MODULE_PACKAGE,
            SECURITY_CENTER,
            SETTINGS,
            InstallationHooks.INSTALLER,
            NameComplianceHooks.PACKAGE,
            ScreenshotSanitizerHooks.MIUI_SCREENSHOT,
            ScreenshotSanitizerHooks.SYSTEM_UI,
            PowerAndSecurityHooks.POWER_KEEPER,
            ThemeAndLauncherHooks.THEME_MANAGER,
            "android",
        )
    }
}
