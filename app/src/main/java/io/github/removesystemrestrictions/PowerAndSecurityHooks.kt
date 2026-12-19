package io.github.removesystemrestrictions

import android.content.Context
import android.os.SystemClock
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * 第 2 批 PowerKeeper & SecurityCenter 系统限制解除：
 * 1. PowerKeeper（com.miui.powerkeeper）：
 *    - 解除强制锁 60Hz（全局高刷解锁）：DisplayFrameSetting.isFeatureOn / setScreenEffect*
 *    - 解除低电量/温控降帧限频：DisplayFrameSetting.setFpsAyncInternal（低于 120Hz 时拦截）
 * 2. SecurityCenter（com.miui.securitycenter）：
 *    - 解除安全中心「高危/风险应用」拦截与断网限制：RiskAppNetworkMonitor / RiskAppNetworkConfig /
 *      RiskyAppDescriptionList / RiskApp / CloudScanPayload
 */
internal class PowerAndSecurityHooks(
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

    fun installPowerKeeper(loader: ClassLoader) {
        runCatching {
            val dfsClass = Class.forName("com.miui.powerkeeper.statemachine.DisplayFrameSetting", false, loader)

            // 1. 解除全局高刷 60Hz 锁帧
            runCatching {
                val isFeatureOn = dfsClass.getDeclaredMethod("isFeatureOn")
                module.hook(isFeatureOn)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        if (isEnabledFast(SettingsProvider.KEY_UNLOCK_HIGH_REFRESH_RATE)) {
                            return@intercept false
                        }
                        chain.proceed()
                    }
            }

            val screenEffectMethods = dfsClass.declaredMethods.filter {
                it.name == "setScreenEffect" || it.name == "setScreenEffectInternal"
            }
            for (method in screenEffectMethods) {
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        if (isEnabledFast(SettingsProvider.KEY_UNLOCK_HIGH_REFRESH_RATE)) {
                            return@intercept null
                        }
                        chain.proceed()
                    }
            }

            // 2. 解除温控 / 低电量降帧限频（低于 120Hz 的动态降帧请求跳过）
            val fpsMethods = dfsClass.declaredMethods.filter {
                it.name == "setFpsAyncInternal" || it.name == "setFpsAync"
            }
            for (method in fpsMethods) {
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        if (isEnabledFast(SettingsProvider.KEY_BYPASS_THERMAL_FPS_LIMIT)) {
                            val fpsArg = chain.args.firstOrNull { it is Int } as? Int
                            if (fpsArg != null && fpsArg in 1 until 120) {
                                return@intercept if (method.returnType == Boolean::class.javaPrimitiveType) false else null
                            }
                        }
                        chain.proceed()
                    }
            }

            module.log(Log.INFO, TAG, "PowerKeeper high-refresh-rate and thermal FPS hooks registered.")
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook PowerKeeper DisplayFrameSetting: ${it.message}")
        }
    }

    fun installSecurityCenterRiskBypass(loader: ClassLoader) {
        // 1. RiskAppNetworkMonitor：阻止安全中心对风险应用断网
        runCatching {
            val monitorClass = Class.forName(
                "com.miui.networkassistant.monitor.RiskAppNetworkMonitor",
                false,
                loader
            )
            monitorClass.declaredMethods.firstOrNull { it.name == "isInBlockList" }?.let { method ->
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        if (isEnabledFast(SettingsProvider.KEY_BYPASS_RISK_APP_BLOCK)) {
                            return@intercept false
                        }
                        chain.proceed()
                    }
            }
            monitorClass.declaredMethods.firstOrNull { it.name == "requestBlockList" }?.let { method ->
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        if (isEnabledFast(SettingsProvider.KEY_BYPASS_RISK_APP_BLOCK)) {
                            return@intercept null
                        }
                        chain.proceed()
                    }
            }
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook RiskAppNetworkMonitor: ${it.message}")
        }

        // 2. RiskAppNetworkConfig.getBlockPackageNameList -> emptyList()
        runCatching {
            val configClass = Class.forName(
                "com.miui.networkassistant.config.RiskAppNetworkConfig",
                false,
                loader
            )
            configClass.declaredMethods.firstOrNull { it.name == "getBlockPackageNameList" }?.let { method ->
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        if (isEnabledFast(SettingsProvider.KEY_BYPASS_RISK_APP_BLOCK)) {
                            return@intercept emptyList<String>()
                        }
                        chain.proceed()
                    }
            }
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook RiskAppNetworkConfig: ${it.message}")
        }

        // 3. RiskyAppDescriptionList.getBlockingApps -> emptyList()
        runCatching {
            val descListClass = Class.forName(
                "com.miui.riskyapp.model.RiskyAppDescriptionList",
                false,
                loader
            )
            descListClass.declaredMethods.firstOrNull { it.name == "getBlockingApps" }?.let { method ->
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        if (isEnabledFast(SettingsProvider.KEY_BYPASS_RISK_APP_BLOCK)) {
                            return@intercept emptyList<String>()
                        }
                        chain.proceed()
                    }
            }
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook RiskyAppDescriptionList: ${it.message}")
        }

        // 4. RiskApp.getRiskType & CloudScanPayload.getRiskType -> 0
        for (modelName in listOf("com.miui.riskyapp.model.RiskApp", "com.miui.riskyapp.model.CloudScanPayload")) {
            runCatching {
                val cls = Class.forName(modelName, false, loader)
                cls.declaredMethods.firstOrNull {
                    it.name == "getRiskType" && it.returnType == Int::class.javaPrimitiveType
                }?.let { method ->
                    module.hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept { chain ->
                            if (isEnabledFast(SettingsProvider.KEY_BYPASS_RISK_APP_BLOCK)) {
                                return@intercept 0
                            }
                            chain.proceed()
                        }
                }
            }.onFailure {
                module.log(Log.WARN, TAG, "Failed to hook $modelName.getRiskType: ${it.message}")
            }
        }

        module.log(Log.INFO, TAG, "SecurityCenter risk-app bypass hooks registered.")
    }

    companion object {
        const val POWER_KEEPER = "com.miui.powerkeeper"
        private const val TAG = "RemoveSystemRestrictions"
        private const val CACHE_TTL_MS = 3_000L
    }
}
