package io.github.removesystemrestrictions

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

class SettingsProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "io.github.iammaplezeng.removesystemrestrictions.provider"
        val CONTENT_URI: Uri = Uri.parse("content://$AUTHORITY/settings")
        const val PREF_NAME = "module_settings"

        // 语言设置：system, zh, en
        const val KEY_LANGUAGE = "app_language"

        // 功能开关
        const val KEY_MASTER_ENABLED = "master_enabled"
        const val KEY_BYPASS_SIM = "bypass_sim"
        const val KEY_SKIP_INSTALL_AUTH = "skip_install_auth"
        const val KEY_SKIP_DEVELOPER_VERIFICATION = "skip_developer_verification"
        const val KEY_SKIP_SYSTEM_CONFIRMATIONS = "skip_system_confirmations"
        const val KEY_SKIP_COUNTDOWN = "skip_countdown"

        // 联网验证绕过
        const val KEY_BYPASS_HOTSPOT_NAME = "bypass_hotspot_name"
        const val KEY_BYPASS_BLUETOOTH_NAME = "bypass_bluetooth_name"
        const val KEY_BYPASS_DEVICE_NAME = "bypass_device_name"

        // 隐水印去除
        const val KEY_DISABLE_INVISIBLE_WATERMARK = "disable_invisible_watermark"
        const val KEY_SANITIZE_SCREENSHOT_WATERMARK = "sanitize_screenshot_watermark"

        // 永不息屏 (NeverSleep)
        const val KEY_UNLOCK_NEVER_SLEEP = "unlock_never_sleep"
        const val KEY_IDLE_DIM_ENABLED = "idle_dim_enabled"
        const val KEY_GLOBAL_BLACKOUT_ENABLED = "global_blackout_enabled"
        const val KEY_IDLE_DIM_DELAY_MS = "idle_dim_delay_ms"

        const val COLUMN_KEY = "key"
        const val COLUMN_VALUE = "value"

        fun defaultValueForKey(key: String): Boolean {
            return when (key) {
                KEY_DISABLE_INVISIBLE_WATERMARK,
                KEY_SANITIZE_SCREENSHOT_WATERMARK,
                KEY_IDLE_DIM_ENABLED,
                KEY_GLOBAL_BLACKOUT_ENABLED -> false
                else -> true
            }
        }
    }

    private fun getPrefs(): SharedPreferences? {
        return context?.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val cursor = MatrixCursor(arrayOf(COLUMN_KEY, COLUMN_VALUE))
        val prefs = getPrefs() ?: return cursor

        val key = uri.lastPathSegment
        if (key != null && key != "settings") {
            val value = prefs.getBoolean(key, defaultValueForKey(key))
            cursor.addRow(arrayOf(key, if (value) 1 else 0))
        } else {
            for ((k, v) in prefs.all) {
                if (v is Boolean) {
                    cursor.addRow(arrayOf(k, if (v) 1 else 0))
                }
            }
        }
        return cursor
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.dir/vnd.$AUTHORITY.settings"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
