package io.github.removesystemrestrictions

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.WindowManager
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * 集成 NeverSleep 全部功能：
 * 1. 设置（com.android.settings）：在 KeyguardTimeoutDropDownPreference / KeyguardTimeoutListPreference
 *    初始化 IS_OLED 时拦截 SystemProperties.get("ro.vendor.display.type" / "ro.display.type")，
 *    使原生「永不 / Never」自动息屏选项不被 OLED 截断；
 * 2. 系统框架（system / android）：在「永不息屏」状态下无操作超时后自动降至硬件最低亮度防烧屏且不锁屏。
 */
internal class NeverSleepHooks(
    private val module: XposedModule,
    private val isFeatureEnabled: (Context, String) -> Boolean,
) {
    private val currentApplicationMethod: Method? by lazy {
        runCatching {
            Class.forName("android.app.ActivityThread").getDeclaredMethod("currentApplication").apply {
                isAccessible = true
            }
        }.getOrNull()
    }

    @Volatile
    private var idleDimEnabled: Boolean = false

    @Volatile
    private var globalBlackoutEnabled: Boolean = false

    @Volatile
    private var idleDimDelayMs: Long = DEFAULT_IDLE_DIM_DELAY_MS

    @Volatile
    private var configLoadedFromSystem: Boolean = false

    @Volatile
    private var receiverRegistered: Boolean = false

    @Volatile
    private var lastNeverModeActive: Boolean = false

    @Volatile
    private var systemContext: Context? = null

    @Volatile
    private var desiredBlackoutVisible: Boolean = false

    private var blackoutView: View? = null

    private val uiHandler: Handler by lazy {
        runCatching {
            val uiThreadClass = Class.forName("com.android.server.UiThread")
            uiThreadClass.getMethod("getHandler").invoke(null) as Handler
        }.getOrElse {
            Handler(Looper.getMainLooper())
        }
    }

    fun installSettings(loader: ClassLoader) {
        hookDisplayTypeForKeyguardTimeout()
    }

    fun installSystem(loader: ClassLoader) {
        hookPowerManagerIdleDim(loader)
        hookDisplayDimMinimumBrightness(loader)
    }

    /**
     * KeyguardTimeoutDropDownPreference.<clinit>() 通过读取
     * SystemProperties.get("ro.vendor.display.type") 与 SystemProperties.get("ro.display.type")
     * 初始化 private static final boolean IS_OLED。
     * 在此处仅对来自 KeyguardTimeout* 的调用返回空串，即可让 <clinit> 原生将 IS_OLED 初始化为 false，
     * 避免 Android 17 ART 拒绝反射修改 static final 字段，且不影响设置内其他 OLED 判断。
     */
    private fun hookDisplayTypeForKeyguardTimeout() {
        runCatching {
            val sysPropsClass = Class.forName("android.os.SystemProperties")
            val getMethod = sysPropsClass.getDeclaredMethod("get", String::class.java)
            module.hook(getMethod)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val key = chain.getArg(0) as? String
                    if (key == PROP_VENDOR_DISPLAY_TYPE || key == PROP_DISPLAY_TYPE) {
                        val fromKeyguardTimeout = Thread.currentThread().stackTrace.any { frame ->
                            frame.className.contains("KeyguardTimeout")
                        }
                        if (fromKeyguardTimeout) {
                            val context = runCatching {
                                currentApplicationMethod?.invoke(null) as? Context
                            }.getOrNull()
                            val enabled = if (context != null) {
                                isFeatureEnabled(context, SettingsProvider.KEY_UNLOCK_NEVER_SLEEP)
                            } else {
                                SettingsProvider.defaultValueForKey(SettingsProvider.KEY_UNLOCK_NEVER_SLEEP)
                            }
                            if (enabled) {
                                module.log(Log.INFO, TAG, "Unlocked Never sleep option by returning non-oled for $key.")
                                return@intercept ""
                            }
                        }
                    }
                    chain.proceed()
                }
            module.log(Log.INFO, TAG, "Hooked SystemProperties.get(String) for NeverSleep.")
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook SystemProperties.get for NeverSleep: ${it.message}")
        }
    }

    private fun hookPowerManagerIdleDim(loader: ClassLoader) {
        val pmsClass = runCatching {
            Class.forName("com.android.server.power.PowerManagerService", false, loader)
        }.getOrNull()
        if (pmsClass == null) {
            module.log(Log.WARN, TAG, "PowerManagerService not found for NeverSleep.")
            return
        }

        runCatching {
            val systemReadyMethods = pmsClass.declaredMethods.filter { it.name == "systemReady" }
            for (method in systemReadyMethods) {
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val result = chain.proceed()
                        val instance = chain.thisObject
                        if (instance != null) {
                            ensureInitialized(instance)
                        }
                        result
                    }
            }

            val dimDurationMethod = pmsClass.getDeclaredMethod(
                "getScreenDimDurationLocked",
                Long::class.javaPrimitiveType
            )
            module.hook(dimDurationMethod)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    if (!configLoadedFromSystem) {
                        chain.thisObject?.let { ensureInitialized(it) }
                    }

                    val screenOffTimeout = (chain.getArg(0) as? Long) ?: return@intercept result
                    val isNever = screenOffTimeout >= Int.MAX_VALUE.toLong()
                    lastNeverModeActive = isNever
                    if (!isNever || !idleDimEnabled) {
                        return@intercept result
                    }

                    val delayMs = idleDimDelayMs
                    if (delayMs >= MIN_IDLE_DIM_DELAY_MS && screenOffTimeout > delayMs) {
                        return@intercept screenOffTimeout - delayMs
                    }
                    result
                }
            module.log(Log.INFO, TAG, "Hooked PowerManagerService.getScreenDimDurationLocked(long) for NeverSleep.")
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook PowerManagerService for NeverSleep.", it)
        }
    }

    private fun hookDisplayDimMinimumBrightness(loader: ClassLoader) {
        val dimModifierClass = runCatching {
            Class.forName("com.android.server.display.brightness.clamper.DisplayDimModifier", false, loader)
        }.getOrNull()
        if (dimModifierClass == null) {
            module.log(Log.WARN, TAG, "DisplayDimModifier not found for NeverSleep.")
            return
        }

        val minBrightnessField = runCatching {
            dimModifierClass.getDeclaredField("mScreenBrightnessMinimumConfig").apply { isAccessible = true }
        }.getOrNull()

        runCatching {
            val methods = dimModifierClass.declaredMethods.filter { it.name == "getBrightnessAdjusted" }
            for (method in methods) {
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val result = chain.proceed()
                        if (!lastNeverModeActive || !idleDimEnabled || minBrightnessField == null) {
                            return@intercept result
                        }
                        val minBrightness = runCatching {
                            minBrightnessField.getFloat(chain.thisObject)
                        }.getOrNull()
                        if (minBrightness != null && minBrightness > 0f && !minBrightness.isNaN()) {
                            return@intercept minBrightness
                        }
                        result
                    }
            }
            val shouldApplyMethods = dimModifierClass.declaredMethods.filter { it.name == "shouldApply" }
            for (method in shouldApplyMethods) {
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val result = chain.proceed()
                        val isDim = result == true
                        val shouldBlackout = isDim && lastNeverModeActive && idleDimEnabled && globalBlackoutEnabled
                        updateBlackoutOverlay(shouldBlackout)
                        result
                    }
            }
            module.log(Log.INFO, TAG, "Hooked DisplayDimModifier.getBrightnessAdjusted() & shouldApply() for NeverSleep.")
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook DisplayDimModifier for NeverSleep.", it)
        }
    }

    private fun updateBlackoutOverlay(visible: Boolean) {
        if (visible == desiredBlackoutVisible) return
        desiredBlackoutVisible = visible
        val ctx = systemContext ?: return
        uiHandler.post {
            applyBlackoutOverlayOnUiThread(ctx, desiredBlackoutVisible)
        }
    }

    private fun applyBlackoutOverlayOnUiThread(ctx: Context, show: Boolean) {
        val wm = runCatching {
            ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        }.getOrNull() ?: return

        if (show) {
            if (blackoutView != null) return
            val view = View(ctx).apply {
                setBackgroundColor(Color.BLACK)
            }
            val windowTypes = intArrayOf(
                TYPE_SECURE_SYSTEM_OVERLAY,
                TYPE_DISPLAY_OVERLAY,
                TYPE_SYSTEM_ERROR,
            )
            @Suppress("DEPRECATION")
            val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_FULLSCREEN or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

            for (windowType in windowTypes) {
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    windowType,
                    flags,
                    PixelFormat.OPAQUE
                ).apply {
                    title = "NeverSleepBlackout"
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    }
                }
                val added = runCatching {
                    wm.addView(view, params)
                    true
                }.getOrDefault(false)
                if (added) {
                    blackoutView = view
                    module.log(Log.INFO, TAG, "NeverSleep global blackout overlay shown (type=$windowType).")
                    return
                }
            }
            module.log(Log.WARN, TAG, "Failed to attach NeverSleep global blackout overlay.")
        } else {
            val view = blackoutView ?: return
            blackoutView = null
            runCatching {
                wm.removeViewImmediate(view)
            }.onFailure {
                runCatching { wm.removeView(view) }
            }
            module.log(Log.INFO, TAG, "NeverSleep global blackout overlay hidden.")
        }
    }

    @Synchronized
    private fun ensureInitialized(pmsInstance: Any) {
        if (configLoadedFromSystem && receiverRegistered) return
        try {
            val ctxField = findFieldRecursive(pmsInstance.javaClass, "mContext") ?: return
            ctxField.isAccessible = true
            val ctx = ctxField.get(pmsInstance) as? Context ?: return
            systemContext = ctx

            if (!configLoadedFromSystem) {
                val cr = ctx.contentResolver
                val sysEnabled = Settings.System.getInt(cr, SYS_KEY_IDLE_DIM_ENABLED, -1)
                if (sysEnabled != -1) {
                    idleDimEnabled = (sysEnabled == 1)
                    idleDimDelayMs = Settings.System.getLong(cr, SYS_KEY_IDLE_DIM_DELAY_MS, DEFAULT_IDLE_DIM_DELAY_MS)
                }
                val sysBlackout = Settings.System.getInt(cr, SYS_KEY_GLOBAL_BLACKOUT_ENABLED, -1)
                if (sysBlackout != -1) {
                    globalBlackoutEnabled = (sysBlackout == 1)
                }
                configLoadedFromSystem = true
                module.log(
                    Log.INFO,
                    TAG,
                    "NeverSleep loaded config: idleDimEnabled=$idleDimEnabled, globalBlackout=$globalBlackoutEnabled, delayMs=$idleDimDelayMs"
                )
            }

            if (!receiverRegistered) {
                val filter = IntentFilter(ACTION_UPDATE_CONFIG)
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent?) {
                        if (intent == null || intent.action != ACTION_UPDATE_CONFIG) return
                        val enabled = intent.getBooleanExtra(SettingsProvider.KEY_IDLE_DIM_ENABLED, false)
                        val blackout = intent.getBooleanExtra(SettingsProvider.KEY_GLOBAL_BLACKOUT_ENABLED, false)
                        val delayMs = intent.getLongExtra(SettingsProvider.KEY_IDLE_DIM_DELAY_MS, DEFAULT_IDLE_DIM_DELAY_MS)
                            .coerceIn(MIN_IDLE_DIM_DELAY_MS, MAX_IDLE_DIM_DELAY_MS)

                        idleDimEnabled = enabled
                        globalBlackoutEnabled = blackout
                        idleDimDelayMs = delayMs
                        if (!enabled || !blackout) {
                            updateBlackoutOverlay(false)
                        }

                        val token = Binder.clearCallingIdentity()
                        try {
                            val cr = context.contentResolver
                            Settings.System.putInt(cr, SYS_KEY_IDLE_DIM_ENABLED, if (enabled) 1 else 0)
                            Settings.System.putInt(cr, SYS_KEY_GLOBAL_BLACKOUT_ENABLED, if (blackout) 1 else 0)
                            Settings.System.putLong(cr, SYS_KEY_IDLE_DIM_DELAY_MS, delayMs)
                        } catch (t: Throwable) {
                            module.log(Log.WARN, TAG, "Failed to persist NeverSleep config to Settings.System", t)
                        } finally {
                            Binder.restoreCallingIdentity(token)
                        }
                        module.log(
                            Log.INFO,
                            TAG,
                            "NeverSleep config updated: enabled=$enabled, globalBlackout=$blackout, delayMs=$delayMs"
                        )
                        Thread {
                            ModuleStatus.reportRuntimeStatus(context, ModuleStatus.COMP_NEVER_SLEEP_SYSTEM, ModuleStatus.STATE_ACTIVE)
                        }.apply { isDaemon = true }.start()
                    }
                }
                if (Build.VERSION.SDK_INT >= 33) {
                    ctx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    ctx.registerReceiver(receiver, filter)
                }
                receiverRegistered = true
                module.log(Log.INFO, TAG, "Registered NeverSleep config receiver in system_server.")
            }
        } catch (t: Throwable) {
            module.log(Log.WARN, TAG, "Failed to initialize NeverSleep in system_server.", t)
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
        const val ACTION_UPDATE_CONFIG = "io.github.iammaplezeng.removesystemrestrictions.ACTION_UPDATE_NEVERSLEEP"
        const val SYS_KEY_IDLE_DIM_ENABLED = "neversleep_idle_dim_enabled"
        const val SYS_KEY_GLOBAL_BLACKOUT_ENABLED = "neversleep_global_blackout_enabled"
        const val SYS_KEY_IDLE_DIM_DELAY_MS = "neversleep_idle_dim_delay_ms"
        const val DEFAULT_IDLE_DIM_DELAY_MS = 5 * 60_000L // 5 minutes
        const val MIN_IDLE_DIM_DELAY_MS = 5_000L
        const val MAX_IDLE_DIM_DELAY_MS = 3_600_000L

        private const val TAG = "RemoveSystemRestrictions"
        private const val PROP_VENDOR_DISPLAY_TYPE = "ro.vendor.display.type"
        private const val PROP_DISPLAY_TYPE = "ro.display.type"
        private const val TYPE_SECURE_SYSTEM_OVERLAY = 2015
        private const val TYPE_DISPLAY_OVERLAY = 2026
        private const val TYPE_SYSTEM_ERROR = 2010
    }
}
