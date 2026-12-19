package io.github.removesystemrestrictions

import android.app.AppOpsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.os.Binder
import android.os.Build
import android.provider.Settings
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import kotlin.math.max

/**
 * 通用系统框架（system_server）限制解除集合：
 * 1. 解除禁止截屏 / 录屏（WindowState.isSecureLocked）
 * 2. 解除侧载 APK「受限设置（Restricted Settings）」拦截（AppOpsService）
 * 3. 允许 APK 降级覆盖安装（PackageManagerServiceUtils.checkDowngrade）
 * 4. 解除小窗 / 分屏应用限制与数量上限（ActivityRecord / Task / MiuiFreeFormStackDisplayStrategy）
 * 5. 解除系统内录音频限制（AudioAttributes.getAllowedCapturePolicy）
 */
internal class SystemRestrictionsHooks(
    private val module: XposedModule,
) {
    @Volatile
    private var bypassSecureFlag: Boolean = false

    @Volatile
    private var bypassRestrictedSettings: Boolean = false

    @Volatile
    private var allowDowngrade: Boolean = false

    @Volatile
    private var unlockMultiWindow: Boolean = false

    @Volatile
    private var allowAudioCapture: Boolean = false

    @Volatile
    private var configInitialized: Boolean = false

    private val opAccessRestrictedSettings: Int by lazy {
        runCatching {
            val method = AppOpsManager::class.java.getDeclaredMethod("strOpToOp", String::class.java)
            method.invoke(null, "android:access_restricted_settings") as Int
        }.getOrDefault(119)
    }

    private val syncNotedAppOpCtor: Constructor<*>? by lazy {
        runCatching {
            val cls = Class.forName("android.app.SyncNotedAppOp")
            cls.getDeclaredConstructor(
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                String::class.java,
                String::class.java
            ).apply { isAccessible = true }
        }.getOrNull()
    }

    fun installSystem(loader: ClassLoader) {
        hookBootPhaseForConfig(loader)
        hookSecureFlag(loader)
        hookRestrictedSettings(loader)
        hookAllowDowngrade(loader)
        hookMultiWindowAndFreeForm(loader)
        hookAudioCapturePolicy()
        module.log(Log.INFO, TAG, "SystemRestrictionsHooks registered in system_server.")
    }

    private fun hookBootPhaseForConfig(loader: ClassLoader) {
        runCatching {
            val managerClass = Class.forName("com.android.server.SystemServiceManager", false, loader)
            val bootPhaseMethod = managerClass.declaredMethods.single { it.name == "startBootPhase" }
            val ctxField = findFieldRecursive(managerClass, "mContext")?.apply { isAccessible = true } ?: return
            module.hook(bootPhaseMethod)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    if (chain.getArg(1) == 1000) {
                        val ctx = ctxField.get(chain.thisObject) as? Context
                        if (ctx != null) {
                            ensureInitialized(ctx)
                        }
                    }
                    result
                }
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook SystemServiceManager for SystemRestrictionsHooks.", it)
        }
    }

    @Synchronized
    private fun ensureInitialized(ctx: Context) {
        if (configInitialized) return
        configInitialized = true
        try {
            val cr = ctx.contentResolver
            bypassSecureFlag = Settings.System.getInt(cr, SYS_KEY_BYPASS_SECURE_FLAG, 1) == 1
            bypassRestrictedSettings = Settings.System.getInt(cr, SYS_KEY_BYPASS_RESTRICTED_SETTINGS, 1) == 1
            allowDowngrade = Settings.System.getInt(cr, SYS_KEY_ALLOW_DOWNGRADE, 1) == 1
            unlockMultiWindow = Settings.System.getInt(cr, SYS_KEY_UNLOCK_MULTIWINDOW, 1) == 1
            allowAudioCapture = Settings.System.getInt(cr, SYS_KEY_ALLOW_AUDIO_CAPTURE, 1) == 1

            val filter = IntentFilter(ACTION_UPDATE_CONFIG)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent?) {
                    if (intent == null || intent.action != ACTION_UPDATE_CONFIG) return
                    bypassSecureFlag = intent.getBooleanExtra(SettingsProvider.KEY_BYPASS_SECURE_FLAG, false)
                    bypassRestrictedSettings = intent.getBooleanExtra(SettingsProvider.KEY_BYPASS_RESTRICTED_SETTINGS, false)
                    allowDowngrade = intent.getBooleanExtra(SettingsProvider.KEY_ALLOW_DOWNGRADE, false)
                    unlockMultiWindow = intent.getBooleanExtra(SettingsProvider.KEY_UNLOCK_MULTIWINDOW, false)
                    allowAudioCapture = intent.getBooleanExtra(SettingsProvider.KEY_ALLOW_AUDIO_CAPTURE, false)

                    val token = Binder.clearCallingIdentity()
                    try {
                        val resolver = context.contentResolver
                        Settings.System.putInt(resolver, SYS_KEY_BYPASS_SECURE_FLAG, if (bypassSecureFlag) 1 else 0)
                        Settings.System.putInt(resolver, SYS_KEY_BYPASS_RESTRICTED_SETTINGS, if (bypassRestrictedSettings) 1 else 0)
                        Settings.System.putInt(resolver, SYS_KEY_ALLOW_DOWNGRADE, if (allowDowngrade) 1 else 0)
                        Settings.System.putInt(resolver, SYS_KEY_UNLOCK_MULTIWINDOW, if (unlockMultiWindow) 1 else 0)
                        Settings.System.putInt(resolver, SYS_KEY_ALLOW_AUDIO_CAPTURE, if (allowAudioCapture) 1 else 0)
                    } catch (t: Throwable) {
                        module.log(Log.WARN, TAG, "Failed to persist SystemRestrictions config.", t)
                    } finally {
                        Binder.restoreCallingIdentity(token)
                    }
                    module.log(
                        Log.INFO,
                        TAG,
                        "SystemRestrictions updated: secure=$bypassSecureFlag, restricted=$bypassRestrictedSettings, " +
                            "downgrade=$allowDowngrade, multiWindow=$unlockMultiWindow, audio=$allowAudioCapture"
                    )
                    Thread {
                        ModuleStatus.reportRuntimeStatus(
                            context,
                            ModuleStatus.COMP_SYSTEM_RESTRICTIONS,
                            ModuleStatus.STATE_ACTIVE
                        )
                    }.apply { isDaemon = true }.start()
                }
            }
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                ctx.registerReceiver(receiver, filter)
            }
            Thread {
                ModuleStatus.reportRuntimeStatus(
                    ctx,
                    ModuleStatus.COMP_SYSTEM_RESTRICTIONS,
                    ModuleStatus.STATE_ACTIVE
                )
            }.apply { isDaemon = true }.start()
            module.log(Log.INFO, TAG, "SystemRestrictionsHooks initialized and receiver registered.")
        } catch (t: Throwable) {
            module.log(Log.WARN, TAG, "Failed to initialize SystemRestrictionsHooks.", t)
        }
    }

    // 1. 解除禁止截屏 / 录屏（FLAG_SECURE）
    private fun hookSecureFlag(loader: ClassLoader) {
        runCatching {
            val windowStateClass = Class.forName("com.android.server.wm.WindowState", false, loader)
            val isSecureMethod = windowStateClass.getDeclaredMethod("isSecureLocked")
            module.hook(isSecureMethod)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    if (bypassSecureFlag) {
                        return@intercept false
                    }
                    chain.proceed()
                }
            module.log(Log.INFO, TAG, "Hooked WindowState.isSecureLocked().")
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook WindowState.isSecureLocked(): ${it.message}")
        }
    }

    // 2. 解除侧载 APK「受限设置（Restricted Settings）」拦截
    private fun hookRestrictedSettings(loader: ClassLoader) {
        runCatching {
            val appOpsClass = Class.forName("com.android.server.appop.AppOpsService", false, loader)
            val checkMethods = appOpsClass.declaredMethods.filter {
                it.name == "checkOperationUnchecked" || it.name == "checkOperationImpl"
            }
            for (method in checkMethods) {
                if (method.returnType != Int::class.javaPrimitiveType) continue
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        if (bypassRestrictedSettings) {
                            val code = chain.getArg(0) as? Int
                            if (code == opAccessRestrictedSettings) {
                                return@intercept AppOpsManager.MODE_ALLOWED
                            }
                        }
                        chain.proceed()
                    }
            }

            val noteMethods = appOpsClass.declaredMethods.filter {
                it.name == "noteOperationUnchecked" || it.name == "noteOperationImpl"
            }
            for (method in noteMethods) {
                if (method.returnType.name != "android.app.SyncNotedAppOp") continue
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        if (bypassRestrictedSettings) {
                            val code = chain.getArg(0) as? Int
                            if (code == opAccessRestrictedSettings) {
                                val pkg = chain.getArg(2) as? String
                                val attr = chain.getArg(3) as? String
                                val noted = runCatching {
                                    syncNotedAppOpCtor?.newInstance(AppOpsManager.MODE_ALLOWED, code, attr, pkg)
                                }.getOrNull()
                                if (noted != null) {
                                    return@intercept noted
                                }
                            }
                        }
                        chain.proceed()
                    }
            }
            module.log(Log.INFO, TAG, "Hooked AppOpsService for Restricted Settings bypass (op=$opAccessRestrictedSettings).")
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook AppOpsService: ${it.message}")
        }
    }

    // 3. 允许 APK 降级覆盖安装
    private fun hookAllowDowngrade(loader: ClassLoader) {
        runCatching {
            val pmUtilsClass = Class.forName("com.android.server.pm.PackageManagerServiceUtils", false, loader)
            val methods = pmUtilsClass.declaredMethods.filter { it.name == "checkDowngrade" }
            for (method in methods) {
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        if (allowDowngrade) {
                            return@intercept null
                        }
                        chain.proceed()
                    }
            }
            module.log(Log.INFO, TAG, "Hooked PackageManagerServiceUtils.checkDowngrade (${methods.size} overloads).")
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook checkDowngrade: ${it.message}")
        }
    }

    // 4. 解除小窗 / 分屏应用限制与同时小窗数量上限
    private fun hookMultiWindowAndFreeForm(loader: ClassLoader) {
        val wmBoolMethods = mapOf(
            "com.android.server.wm.ActivityRecord" to setOf(
                "isResizeable",
                "supportsSplitScreenWindowingMode",
                "supportsSplitScreenWindowingModeInDisplayArea",
                "supportsMultiWindowInDisplayAreaForSplit",
            ),
            "com.android.server.wm.Task" to setOf(
                "isResizeable",
                "supportsSplitScreenWindowingMode",
                "supportsSplitScreenWindowingModeInDisplayArea",
                "supportsMultiWindowInDisplayAreaForSplit",
                "supportsMultiWindowInDisplayAreaForFreeForm",
            ),
        )
        for ((className, methodNames) in wmBoolMethods) {
            runCatching {
                val clazz = Class.forName(className, false, loader)
                val methods = clazz.declaredMethods.filter {
                    it.name in methodNames && it.returnType == Boolean::class.javaPrimitiveType
                }
                for (method in methods) {
                    module.hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept { chain ->
                            if (unlockMultiWindow) {
                                return@intercept true
                            }
                            chain.proceed()
                        }
                }
            }.onFailure {
                module.log(Log.WARN, TAG, "Failed to hook $className multi-window methods: ${it.message}")
            }
        }

        // HyperOS 同时小窗数量上限提升（默认 2 -> 6）
        runCatching {
            val strategyClass = Class.forName("com.android.server.wm.MiuiFreeFormStackDisplayStrategy", false, loader)
            val countMethods = strategyClass.declaredMethods.filter {
                it.name == "getMaxMiuiFreeFormStackCount" && it.returnType == Int::class.javaPrimitiveType
            }
            for (method in countMethods) {
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val result = chain.proceed()
                        if (unlockMultiWindow && result is Int) {
                            return@intercept max(result, MAX_FREEFORM_COUNT)
                        }
                        result
                    }
            }
            module.log(Log.INFO, TAG, "Hooked MiuiFreeFormStackDisplayStrategy.getMaxMiuiFreeFormStackCount().")
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook MiuiFreeFormStackDisplayStrategy: ${it.message}")
        }

        // 允许任意小窗贴边挂起
        runCatching {
            val ffManagerClass = Class.forName("com.android.server.wm.MiuiFreeFormManagerService", false, loader)
            val pinMethods = ffManagerClass.declaredMethods.filter {
                it.name == "isSupportPin" && it.returnType == Boolean::class.javaPrimitiveType
            }
            for (method in pinMethods) {
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        if (unlockMultiWindow) {
                            return@intercept true
                        }
                        chain.proceed()
                    }
            }
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook MiuiFreeFormManagerService.isSupportPin: ${it.message}")
        }
    }

    // 5. 解除系统内录音频限制
    private fun hookAudioCapturePolicy() {
        runCatching {
            val method = AudioAttributes::class.java.getDeclaredMethod("getAllowedCapturePolicy")
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    if (allowAudioCapture) {
                        return@intercept AudioAttributes.ALLOW_CAPTURE_BY_ALL
                    }
                    chain.proceed()
                }
            module.log(Log.INFO, TAG, "Hooked AudioAttributes.getAllowedCapturePolicy().")
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook AudioAttributes.getAllowedCapturePolicy(): ${it.message}")
        }
    }

    private fun findFieldRecursive(startClass: Class<*>, name: String): Field? {
        var current: Class<*>? = startClass
        while (current != null) {
            runCatching { return current.getDeclaredField(name) }
            current = current.superclass
        }
        return null
    }

    companion object {
        const val ACTION_UPDATE_CONFIG = "io.github.iammaplezeng.removesystemrestrictions.ACTION_UPDATE_SYS_RESTRICTIONS"
        const val SYS_KEY_BYPASS_SECURE_FLAG = "rsr_bypass_secure_flag"
        const val SYS_KEY_BYPASS_RESTRICTED_SETTINGS = "rsr_bypass_restricted_settings"
        const val SYS_KEY_ALLOW_DOWNGRADE = "rsr_allow_downgrade"
        const val SYS_KEY_UNLOCK_MULTIWINDOW = "rsr_unlock_multiwindow"
        const val SYS_KEY_ALLOW_AUDIO_CAPTURE = "rsr_allow_audio_capture"

        private const val TAG = "RemoveSystemRestrictions"
        private const val MAX_FREEFORM_COUNT = 6
    }
}
