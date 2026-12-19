package io.github.removesystemrestrictions

import android.content.Context
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

/**
 * 第 1 批 SystemUI & Settings 系统限制解除：
 * 1. SystemUI：允许滑动清除不可清除的系统常驻通知
 * 2. SystemUI：解除状态栏通知图标数量限制（提升至 10 个）
 * 3. SystemUI：解除锁屏下拉控制中心限制
 * 4. Settings：解除系统应用「停用 / 通知开关」置灰锁定
 */
internal class SystemUiAndSettingsHooks(
    private val module: XposedModule,
    private val isFeatureEnabled: (Context, String) -> Boolean,
) {
    private val cacheValues = ConcurrentHashMap<String, Boolean>()
    private val cacheTimestamps = ConcurrentHashMap<String, Long>()

    private val currentApplicationMethod: Method? by lazy {
        runCatching {
            Class.forName("android.app.ActivityThread").getDeclaredMethod("currentApplication").apply {
                isAccessible = true
            }
        }.getOrNull()
    }

    private fun isEnabledFast(key: String, hintContext: Context? = null): Boolean {
        val now = SystemClock.elapsedRealtime()
        val last = cacheTimestamps[key] ?: 0L
        if (now - last < CACHE_TTL_MS) {
            return cacheValues[key] ?: SettingsProvider.defaultValueForKey(key)
        }
        val ctx = hintContext ?: runCatching {
            currentApplicationMethod?.invoke(null) as? Context
        }.getOrNull() ?: return cacheValues[key] ?: SettingsProvider.defaultValueForKey(key)

        cacheTimestamps[key] = now
        val enabled = runCatching { isFeatureEnabled(ctx, key) }
            .getOrDefault(cacheValues[key] ?: SettingsProvider.defaultValueForKey(key))
        cacheValues[key] = enabled
        return enabled
    }

    fun installSystemUi(loader: ClassLoader) {
        hookClearableNotifications(loader)
        hookStatusBarIconLimit(loader)
        hookLockscreenControlCenter(loader)
        module.log(Log.INFO, TAG, "SystemUI Batch-1 hooks registered.")
    }

    fun installSettings(loader: ClassLoader) {
        hookUnlockSystemAppNotifications(loader)
        hookUnlockSystemAppDisable(loader)
        module.log(Log.INFO, TAG, "Settings Batch-1 hooks registered.")
    }

    // 1. 允许滑动清除不可清除的系统常驻通知
    private fun hookClearableNotifications(loader: ClassLoader) {
        val targets = listOf(
            "com.android.systemui.statusbar.notification.collection.NotificationEntry" to "isClearable",
            "com.android.systemui.statusbar.notification.collection.NotificationEntryAdapter" to "isClearable",
            "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow" to "canViewBeDismissed",
        )
        for ((className, methodName) in targets) {
            runCatching {
                val clazz = Class.forName(className, false, loader)
                val method = clazz.getDeclaredMethod(methodName)
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        if (isEnabledFast(SettingsProvider.KEY_CLEARABLE_NOTIFICATIONS)) {
                            return@intercept true
                        }
                        chain.proceed()
                    }
            }.onFailure {
                module.log(Log.WARN, TAG, "Failed to hook $className.$methodName: ${it.message}")
            }
        }

        runCatching {
            val sbnIsClearable = StatusBarNotification::class.java.getDeclaredMethod("isClearable")
            module.hook(sbnIsClearable)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    if (isEnabledFast(SettingsProvider.KEY_CLEARABLE_NOTIFICATIONS)) {
                        return@intercept true
                    }
                    chain.proceed()
                }
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook StatusBarNotification.isClearable: ${it.message}")
        }
    }

    // 2. 解除状态栏通知图标数量限制
    private fun hookStatusBarIconLimit(loader: ClassLoader) {
        runCatching {
            val containerClass = Class.forName(
                "com.android.systemui.statusbar.phone.NotificationIconContainer",
                false,
                loader
            )
            val maxField = findFieldRecursive(containerClass, "mMaxStaticIcons")?.apply { isAccessible = true }
            val setMaxMethod = containerClass.getDeclaredMethod("setMaxIconsAmount", Int::class.javaPrimitiveType)
            module.hook(setMaxMethod)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    if (isEnabledFast(SettingsProvider.KEY_UNLOCK_STATUSBAR_ICONS)) {
                        val original = (chain.getArg(0) as? Int) ?: 3
                        val expanded = max(original, MAX_STATUSBAR_ICONS)
                        val result = chain.proceed(arrayOf(expanded))
                        if (maxField != null && chain.thisObject != null) {
                            runCatching { maxField.setInt(chain.thisObject, expanded) }
                        }
                        return@intercept result
                    }
                    chain.proceed()
                }
            module.log(Log.INFO, TAG, "Hooked NotificationIconContainer.setMaxIconsAmount().")
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook NotificationIconContainer: ${it.message}")
        }
    }

    // 3. 解除锁屏界面下拉控制中心限制
    private fun hookLockscreenControlCenter(loader: ClassLoader) {
        runCatching {
            val ccClass = Class.forName(
                "com.android.systemui.controlcenter.policy.ControlCenterControllerImpl",
                false,
                loader
            )
            val isPanelEnabled = ccClass.getDeclaredMethod("isPanelEnabled")
            module.hook(isPanelEnabled)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    if (isEnabledFast(SettingsProvider.KEY_UNLOCK_LOCKSCREEN_PANEL)) {
                        return@intercept true
                    }
                    chain.proceed()
                }
            module.log(Log.INFO, TAG, "Hooked ControlCenterControllerImpl.isPanelEnabled().")
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook ControlCenterControllerImpl: ${it.message}")
        }
    }

    // 4a. 解除系统应用通知开关置灰锁定
    private fun hookUnlockSystemAppNotifications(loader: ClassLoader) {
        val backendClasses = listOf(
            "com.android.settings.notification.MiuiNotificationBackend",
            "com.android.settings.notification.NotificationBackend",
        )
        for (className in backendClasses) {
            runCatching {
                val clazz = Class.forName(className, false, loader)
                val loadMethods = clazz.declaredMethods.filter { it.name == "loadAppRow" }
                for (method in loadMethods) {
                    module.hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept { chain ->
                            val row = chain.proceed() ?: return@intercept null
                            val ctx = chain.getArg(0) as? Context
                            if (isEnabledFast(SettingsProvider.KEY_UNLOCK_SYSTEM_APP_CONTROLS, ctx)) {
                                setBooleanFieldIfPresent(row, "systemApp", false)
                                setBooleanFieldIfPresent(row, "lockedImportance", false)
                                setBooleanFieldIfPresent(row, "cantBlock", false)
                            }
                            row
                        }
                }
            }.onFailure {
                module.log(Log.WARN, TAG, "Failed to hook $className.loadAppRow: ${it.message}")
            }
        }
    }

    // 4b. 解除系统应用「停用」按钮置灰锁定
    private fun hookUnlockSystemAppDisable(loader: ClassLoader) {
        runCatching {
            val ctrlClass = Class.forName(
                "com.android.settings.applications.appinfo.AppButtonsPreferenceController",
                false,
                loader
            )
            val handleDisableable = ctrlClass.getDeclaredMethod("handleDisableable")
            module.hook(handleDisableable)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    if (isEnabledFast(SettingsProvider.KEY_UNLOCK_SYSTEM_APP_CONTROLS)) {
                        return@intercept true
                    }
                    result
                }
            module.log(Log.INFO, TAG, "Hooked AppButtonsPreferenceController.handleDisableable().")
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook AppButtonsPreferenceController: ${it.message}")
        }
    }

    private fun setBooleanFieldIfPresent(target: Any, fieldName: String, value: Boolean) {
        runCatching {
            val field = findFieldRecursive(target.javaClass, fieldName) ?: return
            field.isAccessible = true
            field.setBoolean(target, value)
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

    private companion object {
        const val TAG = "RemoveSystemRestrictions"
        const val CACHE_TTL_MS = 3_000L
        const val MAX_STATUSBAR_ICONS = 10
    }
}
