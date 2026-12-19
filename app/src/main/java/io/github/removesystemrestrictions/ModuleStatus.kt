package io.github.removesystemrestrictions

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * 统一管理各模块组件的目标固件、DEX 指纹核对及运行时 Hook 生效状态。
 */
internal object ModuleStatus {
    // 固件基准信息
    const val TARGET_DEVICE = "xuanyuan"
    const val TARGET_BUILD = "OS4.0.3.0.XOACNXM"
    const val TARGET_SDK = 37

    // 各组件 DEX 指纹（供 Hook 与主界面版本检测共用）
    const val SECURITY_CENTER_DEX_SIZE = 8_571_668L
    const val SECURITY_CENTER_DEX_SHA256 = "262174ba91e0609016bea82e9f68d2ece049ef1a3a107014cbfacc0d104a65ce"
    const val SETTINGS_DEX2_SHA256 = "d29c06640ecb84e2ed5c34f686145c53754fdde73c10a2b07bd023ab8eeb20de"
    const val SETTINGS_DEX3_SHA256 = "e186227feee882cef11277469d1cffe68e6b18f66eaa57f455b2da455205bed9"
    const val LBE_DEX_SHA256 = "4d49653e7a039803ecc69741772b626a0b767dc032929cee8eedba7597538d1c"
    const val SERVICES_DEX3_SHA256 = "5d618b3e919c8c3e723a4c76414be5f6c3c0d3de938e2828fe4fb6eeb8e1b06c"

    val SUPPORTED_INSTALLER_DEX = setOf(
        // 5.5.8.1.0-20261106
        "c66fe06aee2dfa5e2da665bf7390b8160c56789a1533c0ed637dc6f7bb42e4d7",
        // 5.5.9.0.0-20261119
        "0faad24c39f384f03c62a08cb875099a6c9683da71cac429731c1b264dec1305",
    )

    // 运行时状态组件键
    const val COMP_SECURITY_CENTER = "security_center"
    const val COMP_SETTINGS = "settings"
    const val COMP_PERMISSION_MANAGER = "permission_manager"
    const val COMP_INSTALLER = "installer"
    const val COMP_SYSTEM_INSTALL = "system_install"
    const val COMP_NEVER_SLEEP_SYSTEM = "never_sleep_system"
    const val COMP_SYSTEM_RESTRICTIONS = "system_restrictions"
    const val COMP_SYSTEM_UI = "system_ui"
    const val COMP_POWER_KEEPER = "power_keeper"
    const val COMP_THEME_MANAGER = "theme_manager"
    const val COMP_SCREENSHOT_SANITIZER = "screenshot_sanitizer"
    const val COMP_WATERMARK_DISABLE = "watermark_disable"

    // 状态值
    const val STATE_ACTIVE = "ACTIVE"
    const val STATE_MISMATCH = "MISMATCH"
    const val STATE_FAILED = "FAILED"
    const val STATE_UNKNOWN = "UNKNOWN"

    // SettingsProvider.call 协议
    const val METHOD_REPORT_STATUS = "report_status"
    const val EXTRA_COMPONENT = "component"
    const val EXTRA_STATE = "state"
    const val EXTRA_DETAIL = "detail"
    const val EXTRA_BOOT_COUNT = "boot_count"
    const val EXTRA_TIMESTAMP = "timestamp"

    fun isTargetFirmwareExact(): Boolean {
        return Build.DEVICE == TARGET_DEVICE &&
            Build.VERSION.INCREMENTAL == TARGET_BUILD &&
            Build.VERSION.SDK_INT == TARGET_SDK
    }

    fun isTargetBuildMatch(): Boolean {
        return Build.DEVICE == TARGET_DEVICE && Build.VERSION.INCREMENTAL == TARGET_BUILD
    }

    fun getBootCount(context: Context): Int {
        return runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        }.getOrDefault(-1)
    }

    fun computeDexSha256(apkPath: String, entryName: String, expectedSize: Long? = null): String? {
        return runCatching {
            val file = File(apkPath)
            if (!file.exists() || !file.canRead()) return null
            val digest = MessageDigest.getInstance("SHA-256")
            ZipFile(file).use { zip ->
                val dex = zip.getEntry(entryName) ?: return null
                if (expectedSize != null && dex.size != expectedSize) return null
                zip.getInputStream(dex).use { input ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }

    fun matchesDex(apkPath: String, entryName: String, expected: String, expectedSize: Long? = null): Boolean {
        val actual = computeDexSha256(apkPath, entryName, expectedSize) ?: return false
        return actual == expected
    }

    fun matchesAnyDex(apkPath: String, entryName: String, expected: Set<String>): Boolean {
        val actual = computeDexSha256(apkPath, entryName) ?: return false
        return actual in expected
    }

    /**
     * 从被 Hook 进程向模块 SettingsProvider 上报运行时状态（异步或安全调用，失败静默忽略）。
     */
    fun reportRuntimeStatus(context: Context?, component: String, state: String, detail: String = "") {
        val ctx = context ?: return
        runCatching {
            val extras = Bundle().apply {
                putString(EXTRA_COMPONENT, component)
                putString(EXTRA_STATE, state)
                putString(EXTRA_DETAIL, detail)
                putInt(EXTRA_BOOT_COUNT, getBootCount(ctx))
                putLong(EXTRA_TIMESTAMP, System.currentTimeMillis())
            }
            val uri = Uri.parse("content://${SettingsProvider.AUTHORITY}")
            ctx.contentResolver.call(uri, METHOD_REPORT_STATUS, component, extras)
        }
    }
}
