package io.github.removesystemrestrictions

import android.content.Context
import android.os.SystemClock
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * 第 3 批 第三方桌面与主题商店限制解除：
 * 1. Settings（com.android.settings）：
 *    - 解除第三方桌面拦截：DefaultHomeSettings$DefaultHomeSettingsFragment.shouldBlockThirdDesktop(String) -> false
 * 2. ThemeManager（com.android.thememanager）：
 *    - 解除主题本地导入 DRM 校验：miui.drm.DrmManager.isLegal(...) -> DRM_SUCCESS，isPermanentRights(...) -> true
 *    - 解除主题资源授权校验：Resource.isAuthorizedResource() -> true
 */
internal class ThemeAndLauncherHooks(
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

    private fun isEnabledFast(key: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        val last = cacheTimestamps[key] ?: 0L
        if (now - last < CACHE_TTL_MS) {
            return cacheValues[key] ?: SettingsProvider.defaultValueForKey(key)
        }
        val ctx = runCatching {
            currentApplicationMethod?.invoke(null) as? Context
        }.getOrNull() ?: return cacheValues[key] ?: SettingsProvider.defaultValueForKey(key)

        cacheTimestamps[key] = now
        val enabled = runCatching { isFeatureEnabled(ctx, key) }
            .getOrDefault(cacheValues[key] ?: SettingsProvider.defaultValueForKey(key))
        cacheValues[key] = enabled
        return enabled
    }

    fun installSettingsLauncher(loader: ClassLoader) {
        runCatching {
            val fragmentClass = Class.forName(
                "com.android.settings.applications.DefaultHomeSettings\$DefaultHomeSettingsFragment",
                false,
                loader
            )
            val method = fragmentClass.getDeclaredMethod("shouldBlockThirdDesktop", String::class.java)
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    if (isEnabledFast(SettingsProvider.KEY_UNLOCK_THIRD_PARTY_LAUNCHER)) {
                        return@intercept false
                    }
                    chain.proceed()
                }
            module.log(Log.INFO, TAG, "Hooked DefaultHomeSettingsFragment.shouldBlockThirdDesktop().")
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook shouldBlockThirdDesktop: ${it.message}")
        }
    }

    fun installThemeManager(loader: ClassLoader) {
        // 1. miui.drm.DrmManager.isLegal(...) -> DrmResult.DRM_SUCCESS
        runCatching {
            val drmManager = Class.forName("miui.drm.DrmManager", false, loader)
            val drmResultClass = Class.forName("miui.drm.DrmManager\$DrmResult", false, loader)
            val drmSuccess = drmResultClass.enumConstants?.firstOrNull {
                (it as? Enum<*>)?.name == "DRM_SUCCESS"
            }

            if (drmSuccess != null) {
                val isLegalMethods = drmManager.declaredMethods.filter {
                    it.name == "isLegal" && it.returnType == drmResultClass
                }
                for (method in isLegalMethods) {
                    module.hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept { chain ->
                            if (isEnabledFast(SettingsProvider.KEY_UNLOCK_THEME_IMPORT)) {
                                return@intercept drmSuccess
                            }
                            chain.proceed()
                        }
                }
            }

            val permMethods = drmManager.declaredMethods.filter {
                it.name == "isPermanentRights" && it.returnType == Boolean::class.javaPrimitiveType
            }
            for (method in permMethods) {
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        if (isEnabledFast(SettingsProvider.KEY_UNLOCK_THEME_IMPORT)) {
                            return@intercept true
                        }
                        chain.proceed()
                    }
            }
            module.log(Log.INFO, TAG, "Hooked miui.drm.DrmManager for ThemeManager.")
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook DrmManager: ${it.message}")
        }

        // 2. Resource.isAuthorizedResource() -> true
        runCatching {
            val resourceClass = Class.forName(
                "com.android.thememanager.basemodule.resource.model.Resource",
                false,
                loader
            )
            val isAuthorized = resourceClass.getDeclaredMethod("isAuthorizedResource")
            module.hook(isAuthorized)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    if (isEnabledFast(SettingsProvider.KEY_UNLOCK_THEME_IMPORT)) {
                        return@intercept true
                    }
                    chain.proceed()
                }
            module.log(Log.INFO, TAG, "Hooked Resource.isAuthorizedResource() for ThemeManager.")
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook Resource.isAuthorizedResource: ${it.message}")
        }
    }

    companion object {
        const val THEME_MANAGER = "com.android.thememanager"
        private const val TAG = "RemoveSystemRestrictions"
        private const val CACHE_TTL_MS = 3_000L
    }
}
