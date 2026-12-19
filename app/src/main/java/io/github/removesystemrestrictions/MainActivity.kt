package io.github.removesystemrestrictions

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.divider.MaterialDivider
import com.google.android.material.materialswitch.MaterialSwitch
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var textCurrentTimeout: TextView
    private lateinit var textIdleDimDelayValue: TextView
    private lateinit var textFirmwareStatus: TextView
    private lateinit var statusListContainer: LinearLayout
    private lateinit var rowIdleDimDelay: View
    private lateinit var switchMaster: MaterialSwitch
    private lateinit var switchIdleDim: MaterialSwitch
    private lateinit var switchGlobalBlackout: MaterialSwitch
    private lateinit var switchBypassSecureFlag: MaterialSwitch
    private lateinit var switchBypassRestrictedSettings: MaterialSwitch
    private lateinit var switchAllowDowngrade: MaterialSwitch
    private lateinit var switchUnlockMultiWindow: MaterialSwitch
    private lateinit var switchAllowAudioCapture: MaterialSwitch
    private val statusExecutor = Executors.newSingleThreadExecutor()
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        contentResolver.notifyChange(SettingsProvider.CONTENT_URI, null)
        refreshStatusPanel()
    }

    companion object {
        const val LANG_SYSTEM = "system"
        const val LANG_ZH = "zh"
        const val LANG_EN = "en"

        private val IDLE_DIM_DELAY_VALUES_MS = longArrayOf(
            15_000L,
            30_000L,
            60_000L,
            2 * 60_000L,
            5 * 60_000L,
            10 * 60_000L,
            15 * 60_000L,
            30 * 60_000L
        )

        fun applyLocale(context: Context): Context {
            val prefs = context.getSharedPreferences(SettingsProvider.PREF_NAME, Context.MODE_PRIVATE)
            val lang = prefs.getString(SettingsProvider.KEY_LANGUAGE, LANG_SYSTEM) ?: LANG_SYSTEM
            val locale = when (lang) {
                LANG_ZH -> Locale.SIMPLIFIED_CHINESE
                LANG_EN -> Locale.ENGLISH
                else -> Locale.getDefault()
            }
            Locale.setDefault(locale)
            val config = Configuration(context.resources.configuration)
            config.setLocale(locale)
            return context.createConfigurationContext(config)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(applyLocale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = getSharedPreferences(SettingsProvider.PREF_NAME, Context.MODE_PRIVATE)

        prefs.registerOnSharedPreferenceChangeListener(preferenceListener)

        findViewById<MaterialToolbar>(R.id.toolbar).setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_language) {
                showLanguageDialog()
                true
            } else {
                false
            }
        }

        // 功能开关
        switchMaster = findViewById(R.id.switch_master)
        val switchBypassSim = findViewById<MaterialSwitch>(R.id.switch_bypass_sim)
        val systemConfirmations = findViewById<MaterialSwitch>(R.id.switch_skip_system_confirmations)
        val switchSkipCountdown = findViewById<MaterialSwitch>(R.id.switch_skip_countdown)
        val switchBypassHotspot = findViewById<MaterialSwitch>(R.id.switch_bypass_hotspot_name)
        val switchBypassBt = findViewById<MaterialSwitch>(R.id.switch_bypass_bluetooth_name)
        val switchBypassDevice = findViewById<MaterialSwitch>(R.id.switch_bypass_device_name)

        val skipInstallAuth = findViewById<MaterialSwitch>(R.id.switch_skip_install_auth)
        val skipDeveloperVerification = findViewById<MaterialSwitch>(R.id.switch_skip_developer_verification)
        val disableInvisibleWatermark = findViewById<MaterialSwitch>(R.id.switch_disable_invisible_watermark)
        val sanitizeScreenshotWatermark = findViewById<MaterialSwitch>(R.id.switch_sanitize_screenshot_watermark)
        val switchUnlockNeverSleep = findViewById<MaterialSwitch>(R.id.switch_unlock_never_sleep)
        switchIdleDim = findViewById(R.id.switch_idle_dim)
        switchGlobalBlackout = findViewById(R.id.switch_global_blackout)
        switchBypassSecureFlag = findViewById(R.id.switch_bypass_secure_flag)
        switchBypassRestrictedSettings = findViewById(R.id.switch_bypass_restricted_settings)
        switchAllowDowngrade = findViewById(R.id.switch_allow_downgrade)
        switchUnlockMultiWindow = findViewById(R.id.switch_unlock_multiwindow)
        switchAllowAudioCapture = findViewById(R.id.switch_allow_audio_capture)
        val switchClearableNotifications = findViewById<MaterialSwitch>(R.id.switch_clearable_notifications)
        val switchUnlockStatusBarIcons = findViewById<MaterialSwitch>(R.id.switch_unlock_statusbar_icons)
        val switchUnlockLockscreenPanel = findViewById<MaterialSwitch>(R.id.switch_unlock_lockscreen_panel)
        val switchUnlockSystemAppControls = findViewById<MaterialSwitch>(R.id.switch_unlock_system_app_controls)
        val switchUnlockHighRefreshRate = findViewById<MaterialSwitch>(R.id.switch_unlock_high_refresh_rate)
        val switchBypassThermalFpsLimit = findViewById<MaterialSwitch>(R.id.switch_bypass_thermal_fps_limit)
        val switchBypassRiskAppBlock = findViewById<MaterialSwitch>(R.id.switch_bypass_risk_app_block)
        val switchUnlockThirdPartyLauncher = findViewById<MaterialSwitch>(R.id.switch_unlock_third_party_launcher)
        val switchUnlockThemeImport = findViewById<MaterialSwitch>(R.id.switch_unlock_theme_import)
        textCurrentTimeout = findViewById(R.id.text_current_timeout)
        textIdleDimDelayValue = findViewById(R.id.text_idle_dim_delay_value)
        textFirmwareStatus = findViewById(R.id.text_firmware_status)
        statusListContainer = findViewById(R.id.status_list_container)
        rowIdleDimDelay = findViewById(R.id.row_idle_dim_delay)
        findViewById<MaterialButton>(R.id.btn_refresh_status).setOnClickListener {
            refreshStatusPanel()
        }
        findViewById<MaterialButton>(R.id.btn_open_lock_screen_settings).setOnClickListener {
            openLockScreenSettings()
        }
        rowIdleDimDelay.setOnClickListener {
            showIdleDelayDialog()
        }

        // 所有分组默认收起，点击标题栏展开/收起
        setupCollapsibleSection(R.id.header_status_panel, R.id.content_status_panel, R.id.arrow_status_panel)
        setupCollapsibleSection(R.id.header_system_confirmations, R.id.content_system_confirmations, R.id.arrow_system_confirmations)
        setupCollapsibleSection(R.id.header_usb_debug, R.id.content_usb_debug, R.id.arrow_usb_debug)
        setupCollapsibleSection(R.id.header_name_compliance, R.id.content_name_compliance, R.id.arrow_name_compliance)
        setupCollapsibleSection(R.id.header_app_install, R.id.content_app_install, R.id.arrow_app_install)
        setupCollapsibleSection(R.id.header_screen_window, R.id.content_screen_window, R.id.arrow_screen_window)
        setupCollapsibleSection(R.id.header_notifications_systemui, R.id.content_notifications_systemui, R.id.arrow_notifications_systemui)
        setupCollapsibleSection(R.id.header_invisible_watermark, R.id.content_invisible_watermark, R.id.arrow_invisible_watermark)
        setupCollapsibleSection(R.id.header_never_sleep, R.id.content_never_sleep, R.id.arrow_never_sleep)
        setupCollapsibleSection(R.id.header_launcher_theme, R.id.content_launcher_theme, R.id.arrow_launcher_theme)

        systemConfirmations.isChecked = prefs.getBoolean(SettingsProvider.KEY_SKIP_SYSTEM_CONFIRMATIONS, true)
        systemConfirmations.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_SKIP_SYSTEM_CONFIRMATIONS, checked).apply()
        }

        val subSwitches = arrayOf(
            systemConfirmations,
            skipInstallAuth,
            skipDeveloperVerification,
            switchBypassSim,
            switchSkipCountdown,
            switchBypassHotspot,
            switchBypassBt,
            switchBypassDevice,
            disableInvisibleWatermark,
            sanitizeScreenshotWatermark,
            switchUnlockNeverSleep,
            switchIdleDim,
            switchGlobalBlackout,
            switchBypassSecureFlag,
            switchBypassRestrictedSettings,
            switchAllowDowngrade,
            switchUnlockMultiWindow,
            switchAllowAudioCapture,
            switchClearableNotifications,
            switchUnlockStatusBarIcons,
            switchUnlockLockscreenPanel,
            switchUnlockSystemAppControls,
            switchUnlockHighRefreshRate,
            switchBypassThermalFpsLimit,
            switchBypassRiskAppBlock,
            switchUnlockThirdPartyLauncher,
            switchUnlockThemeImport
        )

        // 原有选项默认开启，隐水印去除与防烧屏降亮度默认关闭（按需开启）
        val isMasterOn = prefs.getBoolean(SettingsProvider.KEY_MASTER_ENABLED, true)
        switchMaster.isChecked = isMasterOn
        switchBypassSim.isChecked = prefs.getBoolean(SettingsProvider.KEY_BYPASS_SIM, true)
        switchSkipCountdown.isChecked = prefs.getBoolean(SettingsProvider.KEY_SKIP_COUNTDOWN, true)
        switchBypassHotspot.isChecked = prefs.getBoolean(SettingsProvider.KEY_BYPASS_HOTSPOT_NAME, true)
        switchBypassBt.isChecked = prefs.getBoolean(SettingsProvider.KEY_BYPASS_BLUETOOTH_NAME, true)
        switchBypassDevice.isChecked = prefs.getBoolean(SettingsProvider.KEY_BYPASS_DEVICE_NAME, true)

        skipInstallAuth.isChecked = prefs.getBoolean(SettingsProvider.KEY_SKIP_INSTALL_AUTH, true)
        skipDeveloperVerification.isChecked = prefs.getBoolean(SettingsProvider.KEY_SKIP_DEVELOPER_VERIFICATION, true)
        disableInvisibleWatermark.isChecked = prefs.getBoolean(
            SettingsProvider.KEY_DISABLE_INVISIBLE_WATERMARK,
            SettingsProvider.defaultValueForKey(SettingsProvider.KEY_DISABLE_INVISIBLE_WATERMARK)
        )
        sanitizeScreenshotWatermark.isChecked = prefs.getBoolean(
            SettingsProvider.KEY_SANITIZE_SCREENSHOT_WATERMARK,
            SettingsProvider.defaultValueForKey(SettingsProvider.KEY_SANITIZE_SCREENSHOT_WATERMARK)
        )
        switchUnlockNeverSleep.isChecked = prefs.getBoolean(
            SettingsProvider.KEY_UNLOCK_NEVER_SLEEP,
            SettingsProvider.defaultValueForKey(SettingsProvider.KEY_UNLOCK_NEVER_SLEEP)
        )
        val idleDimOn = readIdleDimEnabled()
        val globalBlackoutOn = readGlobalBlackoutEnabled()
        switchIdleDim.isChecked = idleDimOn
        switchGlobalBlackout.isChecked = globalBlackoutOn
        textIdleDimDelayValue.text = "${formatDuration(readIdleDimDelay())}  ›"

        switchBypassSecureFlag.isChecked = readSystemRestrictionFlag(
            SettingsProvider.KEY_BYPASS_SECURE_FLAG,
            SystemRestrictionsHooks.SYS_KEY_BYPASS_SECURE_FLAG
        )
        switchBypassRestrictedSettings.isChecked = readSystemRestrictionFlag(
            SettingsProvider.KEY_BYPASS_RESTRICTED_SETTINGS,
            SystemRestrictionsHooks.SYS_KEY_BYPASS_RESTRICTED_SETTINGS
        )
        switchAllowDowngrade.isChecked = readSystemRestrictionFlag(
            SettingsProvider.KEY_ALLOW_DOWNGRADE,
            SystemRestrictionsHooks.SYS_KEY_ALLOW_DOWNGRADE
        )
        switchUnlockMultiWindow.isChecked = readSystemRestrictionFlag(
            SettingsProvider.KEY_UNLOCK_MULTIWINDOW,
            SystemRestrictionsHooks.SYS_KEY_UNLOCK_MULTIWINDOW
        )
        switchAllowAudioCapture.isChecked = readSystemRestrictionFlag(
            SettingsProvider.KEY_ALLOW_AUDIO_CAPTURE,
            SystemRestrictionsHooks.SYS_KEY_ALLOW_AUDIO_CAPTURE
        )

        val bindSysRestriction: (MaterialSwitch, String) -> Unit = { sw, key ->
            sw.setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(key, checked).apply()
                broadcastSystemRestrictionsConfig(switchMaster.isChecked)
            }
        }
        bindSysRestriction(switchBypassSecureFlag, SettingsProvider.KEY_BYPASS_SECURE_FLAG)
        bindSysRestriction(switchBypassRestrictedSettings, SettingsProvider.KEY_BYPASS_RESTRICTED_SETTINGS)
        bindSysRestriction(switchAllowDowngrade, SettingsProvider.KEY_ALLOW_DOWNGRADE)
        bindSysRestriction(switchUnlockMultiWindow, SettingsProvider.KEY_UNLOCK_MULTIWINDOW)
        bindSysRestriction(switchAllowAudioCapture, SettingsProvider.KEY_ALLOW_AUDIO_CAPTURE)

        val bindSimplePref: (MaterialSwitch, String) -> Unit = { sw, key ->
            sw.isChecked = prefs.getBoolean(key, SettingsProvider.defaultValueForKey(key))
            sw.setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(key, checked).apply()
            }
        }
        bindSimplePref(switchClearableNotifications, SettingsProvider.KEY_CLEARABLE_NOTIFICATIONS)
        bindSimplePref(switchUnlockStatusBarIcons, SettingsProvider.KEY_UNLOCK_STATUSBAR_ICONS)
        bindSimplePref(switchUnlockLockscreenPanel, SettingsProvider.KEY_UNLOCK_LOCKSCREEN_PANEL)
        bindSimplePref(switchUnlockSystemAppControls, SettingsProvider.KEY_UNLOCK_SYSTEM_APP_CONTROLS)
        bindSimplePref(switchUnlockHighRefreshRate, SettingsProvider.KEY_UNLOCK_HIGH_REFRESH_RATE)
        bindSimplePref(switchBypassThermalFpsLimit, SettingsProvider.KEY_BYPASS_THERMAL_FPS_LIMIT)
        bindSimplePref(switchBypassRiskAppBlock, SettingsProvider.KEY_BYPASS_RISK_APP_BLOCK)
        bindSimplePref(switchUnlockThirdPartyLauncher, SettingsProvider.KEY_UNLOCK_THIRD_PARTY_LAUNCHER)
        bindSimplePref(switchUnlockThemeImport, SettingsProvider.KEY_UNLOCK_THEME_IMPORT)

        skipInstallAuth.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_SKIP_INSTALL_AUTH, checked).apply()
        }
        skipDeveloperVerification.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_SKIP_DEVELOPER_VERIFICATION, checked).apply()
        }
        disableInvisibleWatermark.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_DISABLE_INVISIBLE_WATERMARK, checked).apply()
        }
        sanitizeScreenshotWatermark.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_SANITIZE_SCREENSHOT_WATERMARK, checked).apply()
        }
        switchUnlockNeverSleep.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_UNLOCK_NEVER_SLEEP, checked).apply()
        }
        switchIdleDim.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_IDLE_DIM_ENABLED, checked).apply()
            if (!checked && switchGlobalBlackout.isChecked) {
                switchGlobalBlackout.isChecked = false
            }
            val effectiveDim = switchMaster.isChecked && checked
            val effectiveBlackout = effectiveDim && switchGlobalBlackout.isChecked
            updateIdleDimDelayRow(effectiveDim)
            broadcastNeverSleepConfig(effectiveDim, effectiveBlackout, readIdleDimDelay())
        }
        switchGlobalBlackout.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_GLOBAL_BLACKOUT_ENABLED, checked).apply()
            if (checked && !switchIdleDim.isChecked) {
                switchIdleDim.isChecked = true
            }
            val effectiveDim = switchMaster.isChecked && switchIdleDim.isChecked
            val effectiveBlackout = effectiveDim && checked
            updateIdleDimDelayRow(effectiveDim)
            broadcastNeverSleepConfig(effectiveDim, effectiveBlackout, readIdleDimDelay())
        }
        updateSubSwitches(isMasterOn, subSwitches)
        updateIdleDimDelayRow(isMasterOn && (idleDimOn || globalBlackoutOn))

        switchMaster.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_MASTER_ENABLED, isChecked).apply()
            updateSubSwitches(isChecked, subSwitches)
            val effectiveDim = isChecked && switchIdleDim.isChecked
            val effectiveBlackout = effectiveDim && switchGlobalBlackout.isChecked
            updateIdleDimDelayRow(effectiveDim)
            broadcastNeverSleepConfig(effectiveDim, effectiveBlackout, readIdleDimDelay())
            broadcastSystemRestrictionsConfig(isChecked)
            Toast.makeText(this, if (isChecked) R.string.tip_enabled else R.string.tip_disabled, Toast.LENGTH_SHORT).show()
        }

        switchBypassSim.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_BYPASS_SIM, isChecked).apply()
        }

        switchSkipCountdown.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_SKIP_COUNTDOWN, isChecked).apply()
        }

        switchBypassHotspot.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_BYPASS_HOTSPOT_NAME, isChecked).apply()
        }

        switchBypassBt.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_BYPASS_BLUETOOTH_NAME, isChecked).apply()
        }

        switchBypassDevice.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_BYPASS_DEVICE_NAME, isChecked).apply()
        }
    }

    override fun onResume() {
        super.onResume()
        updateTimeoutDisplay()
        val masterOn = prefs.getBoolean(SettingsProvider.KEY_MASTER_ENABLED, true)
        val dimOn = masterOn && readIdleDimEnabled()
        val blackoutOn = dimOn && readGlobalBlackoutEnabled()
        broadcastNeverSleepConfig(dimOn, blackoutOn, readIdleDimDelay())
        broadcastSystemRestrictionsConfig(masterOn)
        statusListContainer.postDelayed({ refreshStatusPanel() }, 250L)
    }

    override fun onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        statusExecutor.shutdownNow()
        super.onDestroy()
    }

    private enum class BadgeTone { GREEN, AMBER, RED, NEUTRAL }

    private data class StatusItem(
        val title: String,
        val versionText: String?,
        val description: String,
        val versionBadge: String,
        val versionTone: BadgeTone,
        val runtimeBadge: String,
        val runtimeTone: BadgeTone,
    )

    private fun refreshStatusPanel() {
        val appContext = applicationContext
        statusExecutor.execute {
            val items = collectComponentStatuses(appContext)
            val firmwareOk = ModuleStatus.isTargetFirmwareExact()
            val firmwareText = getString(
                if (firmwareOk) R.string.status_firmware_match else R.string.status_firmware_mismatch,
                Build.DEVICE,
                Build.VERSION.INCREMENTAL,
                Build.VERSION.SDK_INT
            )
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                textFirmwareStatus.text = firmwareText
                renderStatusItems(items)
            }
        }
    }

    private fun collectComponentStatuses(ctx: Context): List<StatusItem> {
        val statusPrefs = ctx.getSharedPreferences(SettingsProvider.STATUS_PREF_NAME, Context.MODE_PRIVATE)
        val currentBoot = ModuleStatus.getBootCount(ctx)
        val masterOn = prefs.getBoolean(SettingsProvider.KEY_MASTER_ENABLED, true)

        fun isPrefOn(key: String): Boolean {
            return masterOn && prefs.getBoolean(key, SettingsProvider.defaultValueForKey(key))
        }

        fun getPkgInfo(pkg: String): Pair<String?, String?> {
            return runCatching {
                val info = ctx.packageManager.getPackageInfo(pkg, 0)
                Pair(info.versionName, info.applicationInfo?.sourceDir)
            }.getOrDefault(Pair(null, null))
        }

        fun runtimeState(component: String): String {
            val savedBoot = statusPrefs.getInt("${component}_boot", -2)
            if (currentBoot != -1 && savedBoot != currentBoot) return ModuleStatus.STATE_UNKNOWN
            return statusPrefs.getString("${component}_state", ModuleStatus.STATE_UNKNOWN)
                ?: ModuleStatus.STATE_UNKNOWN
        }

        fun resolveRuntimeBadge(switchOn: Boolean, versionMatched: Boolean, state: String): Pair<String, BadgeTone> {
            if (!switchOn) return Pair(getString(R.string.status_runtime_disabled), BadgeTone.NEUTRAL)
            if (!versionMatched || state == ModuleStatus.STATE_MISMATCH || state == ModuleStatus.STATE_FAILED) {
                return Pair(getString(R.string.status_runtime_failed), BadgeTone.RED)
            }
            return if (state == ModuleStatus.STATE_ACTIVE) {
                Pair(getString(R.string.status_runtime_active), BadgeTone.GREEN)
            } else {
                Pair(getString(R.string.status_runtime_pending), BadgeTone.AMBER)
            }
        }

        val items = mutableListOf<StatusItem>()

        // 1. 安全中心
        run {
            val (ver, apk) = getPkgInfo("com.miui.securitycenter")
            val match = apk != null && ModuleStatus.isTargetFirmwareExact() &&
                ModuleStatus.matchesDex(apk, "classes3.dex", ModuleStatus.SECURITY_CENTER_DEX_SHA256, ModuleStatus.SECURITY_CENTER_DEX_SIZE)
            val (vText, vTone) = when {
                apk == null -> Pair(getString(R.string.status_version_unknown), BadgeTone.NEUTRAL)
                match -> Pair(getString(R.string.status_version_match), BadgeTone.GREEN)
                else -> Pair(getString(R.string.status_version_mismatch), BadgeTone.RED)
            }
            val switchOn = isPrefOn(SettingsProvider.KEY_BYPASS_SIM) ||
                isPrefOn(SettingsProvider.KEY_SKIP_COUNTDOWN) ||
                isPrefOn(SettingsProvider.KEY_SKIP_SYSTEM_CONFIRMATIONS)
            val (rText, rTone) = resolveRuntimeBadge(switchOn, match, runtimeState(ModuleStatus.COMP_SECURITY_CENTER))
            items.add(
                StatusItem(
                    title = getString(R.string.status_comp_security_center),
                    versionText = ver,
                    description = getString(R.string.status_comp_security_center_desc),
                    versionBadge = vText,
                    versionTone = vTone,
                    runtimeBadge = rText,
                    runtimeTone = rTone,
                )
            )
        }

        // 2. 系统设置
        run {
            val (ver, apk) = getPkgInfo("com.android.settings")
            val dexMatch = apk != null &&
                ModuleStatus.matchesDex(apk, "classes2.dex", ModuleStatus.SETTINGS_DEX2_SHA256) &&
                ModuleStatus.matchesDex(apk, "classes3.dex", ModuleStatus.SETTINGS_DEX3_SHA256)
            val (vText, vTone) = when {
                apk == null -> Pair(getString(R.string.status_version_unknown), BadgeTone.NEUTRAL)
                dexMatch -> Pair(getString(R.string.status_version_match), BadgeTone.GREEN)
                else -> Pair(getString(R.string.status_version_mismatch), BadgeTone.RED)
            }
            val switchOn = isPrefOn(SettingsProvider.KEY_BYPASS_HOTSPOT_NAME) ||
                isPrefOn(SettingsProvider.KEY_BYPASS_BLUETOOTH_NAME) ||
                isPrefOn(SettingsProvider.KEY_BYPASS_DEVICE_NAME) ||
                isPrefOn(SettingsProvider.KEY_UNLOCK_NEVER_SLEEP) ||
                isPrefOn(SettingsProvider.KEY_SKIP_SYSTEM_CONFIRMATIONS)
            val (rText, rTone) = resolveRuntimeBadge(switchOn, true, runtimeState(ModuleStatus.COMP_SETTINGS))
            items.add(
                StatusItem(
                    title = getString(R.string.status_comp_settings),
                    versionText = ver,
                    description = getString(R.string.status_comp_settings_desc),
                    versionBadge = vText,
                    versionTone = vTone,
                    runtimeBadge = rText,
                    runtimeTone = rTone,
                )
            )
        }

        // 3. 权限管理
        run {
            val (ver, apk) = getPkgInfo("com.lbe.security.miui")
            val match = apk != null && ModuleStatus.isTargetFirmwareExact() &&
                ModuleStatus.matchesDex(apk, "classes.dex", ModuleStatus.LBE_DEX_SHA256)
            val (vText, vTone) = when {
                apk == null -> Pair(getString(R.string.status_version_unknown), BadgeTone.NEUTRAL)
                match -> Pair(getString(R.string.status_version_match), BadgeTone.GREEN)
                else -> Pair(getString(R.string.status_version_mismatch), BadgeTone.RED)
            }
            val switchOn = isPrefOn(SettingsProvider.KEY_BYPASS_HOTSPOT_NAME) ||
                isPrefOn(SettingsProvider.KEY_BYPASS_BLUETOOTH_NAME) ||
                isPrefOn(SettingsProvider.KEY_BYPASS_DEVICE_NAME)
            val (rText, rTone) = resolveRuntimeBadge(switchOn, match, runtimeState(ModuleStatus.COMP_PERMISSION_MANAGER))
            items.add(
                StatusItem(
                    title = getString(R.string.status_comp_lbe),
                    versionText = ver,
                    description = getString(R.string.status_comp_lbe_desc),
                    versionBadge = vText,
                    versionTone = vTone,
                    runtimeBadge = rText,
                    runtimeTone = rTone,
                )
            )
        }

        // 4. 应用包安装程序
        run {
            val (ver, apk) = getPkgInfo(InstallationHooks.INSTALLER)
            val match = apk != null && ModuleStatus.isTargetBuildMatch() &&
                ModuleStatus.matchesAnyDex(apk, "classes.dex", ModuleStatus.SUPPORTED_INSTALLER_DEX)
            val (vText, vTone) = when {
                apk == null -> Pair(getString(R.string.status_version_unknown), BadgeTone.NEUTRAL)
                match -> Pair(getString(R.string.status_version_match), BadgeTone.GREEN)
                else -> Pair(getString(R.string.status_version_mismatch), BadgeTone.RED)
            }
            val switchOn = isPrefOn(SettingsProvider.KEY_SKIP_INSTALL_AUTH) ||
                isPrefOn(SettingsProvider.KEY_SKIP_DEVELOPER_VERIFICATION)
            val (rText, rTone) = resolveRuntimeBadge(switchOn, match, runtimeState(ModuleStatus.COMP_INSTALLER))
            items.add(
                StatusItem(
                    title = getString(R.string.status_comp_installer),
                    versionText = ver,
                    description = getString(R.string.status_comp_installer_desc),
                    versionBadge = vText,
                    versionTone = vTone,
                    runtimeBadge = rText,
                    runtimeTone = rTone,
                )
            )
        }

        // 5. 系统框架（安装验证）
        run {
            val match = ModuleStatus.isTargetFirmwareExact() &&
                ModuleStatus.matchesDex("/system/framework/services.jar", "classes3.dex", ModuleStatus.SERVICES_DEX3_SHA256)
            val (vText, vTone) = if (match) {
                Pair(getString(R.string.status_version_match), BadgeTone.GREEN)
            } else {
                Pair(getString(R.string.status_version_mismatch), BadgeTone.RED)
            }
            val switchOn = isPrefOn(SettingsProvider.KEY_SKIP_DEVELOPER_VERIFICATION)
            val (rText, rTone) = resolveRuntimeBadge(switchOn, match, runtimeState(ModuleStatus.COMP_SYSTEM_INSTALL))
            items.add(
                StatusItem(
                    title = getString(R.string.status_comp_system_install),
                    versionText = "services.jar",
                    description = getString(R.string.status_comp_system_install_desc),
                    versionBadge = vText,
                    versionTone = vTone,
                    runtimeBadge = rText,
                    runtimeTone = rTone,
                )
            )
        }

        // 6. 系统框架（永不息屏：降亮度 + 全局黑屏）
        run {
            val switchOn = masterOn && (readIdleDimEnabled() || readGlobalBlackoutEnabled())
            val (rText, rTone) = resolveRuntimeBadge(switchOn, true, runtimeState(ModuleStatus.COMP_NEVER_SLEEP_SYSTEM))
            items.add(
                StatusItem(
                    title = getString(R.string.status_comp_never_sleep_system),
                    versionText = null,
                    description = getString(R.string.status_comp_never_sleep_system_desc),
                    versionBadge = getString(R.string.status_version_universal),
                    versionTone = BadgeTone.GREEN,
                    runtimeBadge = rText,
                    runtimeTone = rTone,
                )
            )
        }

        // 7. 系统框架（通用限制解除）
        run {
            val switchOn = isPrefOn(SettingsProvider.KEY_BYPASS_SECURE_FLAG) ||
                isPrefOn(SettingsProvider.KEY_BYPASS_RESTRICTED_SETTINGS) ||
                isPrefOn(SettingsProvider.KEY_ALLOW_DOWNGRADE) ||
                isPrefOn(SettingsProvider.KEY_UNLOCK_MULTIWINDOW) ||
                isPrefOn(SettingsProvider.KEY_ALLOW_AUDIO_CAPTURE)
            val (rText, rTone) = resolveRuntimeBadge(switchOn, true, runtimeState(ModuleStatus.COMP_SYSTEM_RESTRICTIONS))
            items.add(
                StatusItem(
                    title = getString(R.string.status_comp_system_restrictions),
                    versionText = null,
                    description = getString(R.string.status_comp_system_restrictions_desc),
                    versionBadge = getString(R.string.status_version_universal),
                    versionTone = BadgeTone.GREEN,
                    runtimeBadge = rText,
                    runtimeTone = rTone,
                )
            )
        }

        // 8. 系统界面（SystemUI）
        run {
            val (sysUiVer, _) = getPkgInfo(ScreenshotSanitizerHooks.SYSTEM_UI)
            val switchOn = isPrefOn(SettingsProvider.KEY_CLEARABLE_NOTIFICATIONS) ||
                isPrefOn(SettingsProvider.KEY_UNLOCK_STATUSBAR_ICONS) ||
                isPrefOn(SettingsProvider.KEY_UNLOCK_LOCKSCREEN_PANEL)
            val (rText, rTone) = resolveRuntimeBadge(switchOn, true, runtimeState(ModuleStatus.COMP_SYSTEM_UI))
            items.add(
                StatusItem(
                    title = getString(R.string.status_comp_system_ui),
                    versionText = sysUiVer,
                    description = getString(R.string.status_comp_system_ui_desc),
                    versionBadge = getString(R.string.status_version_universal),
                    versionTone = BadgeTone.GREEN,
                    runtimeBadge = rText,
                    runtimeTone = rTone,
                )
            )
        }

        // 9. 电量与性能（PowerKeeper）
        run {
            val (pkVer, _) = getPkgInfo(PowerAndSecurityHooks.POWER_KEEPER)
            val switchOn = isPrefOn(SettingsProvider.KEY_UNLOCK_HIGH_REFRESH_RATE) ||
                isPrefOn(SettingsProvider.KEY_BYPASS_THERMAL_FPS_LIMIT)
            val (rText, rTone) = resolveRuntimeBadge(switchOn, true, runtimeState(ModuleStatus.COMP_POWER_KEEPER))
            items.add(
                StatusItem(
                    title = getString(R.string.status_comp_power_keeper),
                    versionText = pkVer,
                    description = getString(R.string.status_comp_power_keeper_desc),
                    versionBadge = getString(R.string.status_version_universal),
                    versionTone = BadgeTone.GREEN,
                    runtimeBadge = rText,
                    runtimeTone = rTone,
                )
            )
        }

        // 10. 主题壁纸（ThemeManager）
        run {
            val (tmVer, _) = getPkgInfo(ThemeAndLauncherHooks.THEME_MANAGER)
            val switchOn = isPrefOn(SettingsProvider.KEY_UNLOCK_THEME_IMPORT)
            val (rText, rTone) = resolveRuntimeBadge(switchOn, true, runtimeState(ModuleStatus.COMP_THEME_MANAGER))
            items.add(
                StatusItem(
                    title = getString(R.string.status_comp_theme_manager),
                    versionText = tmVer,
                    description = getString(R.string.status_comp_theme_manager_desc),
                    versionBadge = getString(R.string.status_version_universal),
                    versionTone = BadgeTone.GREEN,
                    runtimeBadge = rText,
                    runtimeTone = rTone,
                )
            )
        }

        // 11. 截屏与隐水印去除
        run {
            val (ssVer, _) = getPkgInfo(ScreenshotSanitizerHooks.MIUI_SCREENSHOT)
            val sanitizeOn = isPrefOn(SettingsProvider.KEY_SANITIZE_SCREENSHOT_WATERMARK)
            val disableOn = isPrefOn(SettingsProvider.KEY_DISABLE_INVISIBLE_WATERMARK)
            val switchOn = sanitizeOn || disableOn
            val ssState = runtimeState(ModuleStatus.COMP_SCREENSHOT_SANITIZER)
            val wmState = runtimeState(ModuleStatus.COMP_WATERMARK_DISABLE)
            val hookedAppsCount = if (wmState == ModuleStatus.STATE_ACTIVE) {
                statusPrefs.getStringSet("${ModuleStatus.COMP_WATERMARK_DISABLE}_pkgs", emptySet())?.size ?: 0
            } else {
                0
            }
            val anyActive = (sanitizeOn && ssState == ModuleStatus.STATE_ACTIVE) ||
                (disableOn && wmState == ModuleStatus.STATE_ACTIVE)
            val (rText, rTone) = resolveRuntimeBadge(
                switchOn,
                true,
                if (anyActive) ModuleStatus.STATE_ACTIVE else ModuleStatus.STATE_UNKNOWN
            )
            val desc = if (hookedAppsCount > 0) {
                "${getString(R.string.status_comp_watermark_desc)}（${getString(R.string.status_watermark_apps_count, hookedAppsCount)}）"
            } else {
                getString(R.string.status_comp_watermark_desc)
            }
            items.add(
                StatusItem(
                    title = getString(R.string.status_comp_watermark),
                    versionText = ssVer,
                    description = desc,
                    versionBadge = getString(R.string.status_version_universal),
                    versionTone = BadgeTone.GREEN,
                    runtimeBadge = rText,
                    runtimeTone = rTone,
                )
            )
        }

        return items
    }

    private fun renderStatusItems(items: List<StatusItem>) {
        statusListContainer.removeAllViews()
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val onSurface = resolveThemeColor(com.google.android.material.R.attr.colorOnSurface)
        val onSurfaceVariant = resolveThemeColor(com.google.android.material.R.attr.colorOnSurfaceVariant)

        items.forEachIndexed { index, item ->
            if (index > 0) {
                statusListContainer.addView(MaterialDivider(this))
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(10), 0, dp(10))
            }

            val topLine = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val titleView = TextView(this).apply {
                text = if (!item.versionText.isNullOrBlank()) {
                    "${item.title}  ·  ${item.versionText}"
                } else {
                    item.title
                }
                setTextColor(onSurface)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            topLine.addView(titleView)

            val badges = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            badges.addView(createBadgeView(item.versionBadge, item.versionTone, isNight))
            val runtimeView = createBadgeView(item.runtimeBadge, item.runtimeTone, isNight).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = dp(6)
                }
            }
            badges.addView(runtimeView)
            topLine.addView(badges)
            row.addView(topLine)

            val descView = TextView(this).apply {
                text = item.description
                setTextColor(onSurfaceVariant)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(3)
                }
            }
            row.addView(descView)
            statusListContainer.addView(row)
        }
    }

    private fun createBadgeView(label: String, tone: BadgeTone, isNight: Boolean): TextView {
        val (bgColor, textColor) = when (tone) {
            BadgeTone.GREEN -> if (isNight) {
                Pair(Color.parseColor("#2B5035"), Color.parseColor("#C3EECA"))
            } else {
                Pair(Color.parseColor("#D5E8D4"), Color.parseColor("#1D4B28"))
            }
            BadgeTone.AMBER -> if (isNight) {
                Pair(Color.parseColor("#4D3B14"), Color.parseColor("#FAD78C"))
            } else {
                Pair(Color.parseColor("#FFF0CC"), Color.parseColor("#7A5200"))
            }
            BadgeTone.RED -> if (isNight) {
                Pair(Color.parseColor("#5C1F22"), Color.parseColor("#FFB4AB"))
            } else {
                Pair(Color.parseColor("#FFDAD6"), Color.parseColor("#93000A"))
            }
            BadgeTone.NEUTRAL -> if (isNight) {
                Pair(Color.parseColor("#2C322C"), Color.parseColor("#B8C0B6"))
            } else {
                Pair(Color.parseColor("#E6EBE4"), Color.parseColor("#555E54"))
            }
        }

        return TextView(this).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(bgColor)
            }
        }
    }

    private fun resolveThemeColor(attr: Int): Int {
        val tv = TypedValue()
        theme.resolveAttribute(attr, tv, true)
        return tv.data
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun readIdleDimEnabled(): Boolean {
        val sys = Settings.System.getInt(contentResolver, NeverSleepHooks.SYS_KEY_IDLE_DIM_ENABLED, -1)
        if (sys != -1) {
            return sys == 1
        }
        return prefs.getBoolean(
            SettingsProvider.KEY_IDLE_DIM_ENABLED,
            SettingsProvider.defaultValueForKey(SettingsProvider.KEY_IDLE_DIM_ENABLED)
        )
    }

    private fun readGlobalBlackoutEnabled(): Boolean {
        val sys = Settings.System.getInt(contentResolver, NeverSleepHooks.SYS_KEY_GLOBAL_BLACKOUT_ENABLED, -1)
        if (sys != -1) {
            return sys == 1
        }
        return prefs.getBoolean(
            SettingsProvider.KEY_GLOBAL_BLACKOUT_ENABLED,
            SettingsProvider.defaultValueForKey(SettingsProvider.KEY_GLOBAL_BLACKOUT_ENABLED)
        )
    }

    private fun readIdleDimDelay(): Long {
        val sys = Settings.System.getLong(contentResolver, NeverSleepHooks.SYS_KEY_IDLE_DIM_DELAY_MS, -1L)
        if (sys > 0L) {
            return sys
        }
        return prefs.getLong(SettingsProvider.KEY_IDLE_DIM_DELAY_MS, NeverSleepHooks.DEFAULT_IDLE_DIM_DELAY_MS)
    }

    private fun readSystemRestrictionFlag(prefKey: String, sysKey: String): Boolean {
        val sys = Settings.System.getInt(contentResolver, sysKey, -1)
        if (sys != -1) return sys == 1
        return prefs.getBoolean(prefKey, SettingsProvider.defaultValueForKey(prefKey))
    }

    private fun broadcastSystemRestrictionsConfig(masterOn: Boolean) {
        fun effective(prefKey: String, sysKey: String): Boolean {
            return masterOn && prefs.getBoolean(prefKey, readSystemRestrictionFlag(prefKey, sysKey))
        }
        val intent = Intent(SystemRestrictionsHooks.ACTION_UPDATE_CONFIG).apply {
            putExtra(
                SettingsProvider.KEY_BYPASS_SECURE_FLAG,
                effective(SettingsProvider.KEY_BYPASS_SECURE_FLAG, SystemRestrictionsHooks.SYS_KEY_BYPASS_SECURE_FLAG)
            )
            putExtra(
                SettingsProvider.KEY_BYPASS_RESTRICTED_SETTINGS,
                effective(SettingsProvider.KEY_BYPASS_RESTRICTED_SETTINGS, SystemRestrictionsHooks.SYS_KEY_BYPASS_RESTRICTED_SETTINGS)
            )
            putExtra(
                SettingsProvider.KEY_ALLOW_DOWNGRADE,
                effective(SettingsProvider.KEY_ALLOW_DOWNGRADE, SystemRestrictionsHooks.SYS_KEY_ALLOW_DOWNGRADE)
            )
            putExtra(
                SettingsProvider.KEY_UNLOCK_MULTIWINDOW,
                effective(SettingsProvider.KEY_UNLOCK_MULTIWINDOW, SystemRestrictionsHooks.SYS_KEY_UNLOCK_MULTIWINDOW)
            )
            putExtra(
                SettingsProvider.KEY_ALLOW_AUDIO_CAPTURE,
                effective(SettingsProvider.KEY_ALLOW_AUDIO_CAPTURE, SystemRestrictionsHooks.SYS_KEY_ALLOW_AUDIO_CAPTURE)
            )
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        sendBroadcast(intent)
    }

    private fun broadcastNeverSleepConfig(enabled: Boolean, globalBlackout: Boolean, delayMs: Long) {
        val intent = Intent(NeverSleepHooks.ACTION_UPDATE_CONFIG).apply {
            putExtra(SettingsProvider.KEY_IDLE_DIM_ENABLED, enabled)
            putExtra(SettingsProvider.KEY_GLOBAL_BLACKOUT_ENABLED, globalBlackout)
            putExtra(SettingsProvider.KEY_IDLE_DIM_DELAY_MS, delayMs)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        sendBroadcast(intent)
    }

    private fun updateIdleDimDelayRow(enabled: Boolean) {
        rowIdleDimDelay.isEnabled = enabled
        rowIdleDimDelay.isClickable = enabled
        rowIdleDimDelay.alpha = if (enabled) 1.0f else 0.4f
    }

    private fun updateTimeoutDisplay() {
        val ms = Settings.System.getLong(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 30_000L)
        if (ms >= Int.MAX_VALUE.toLong()) {
            textCurrentTimeout.setText(R.string.never_sleep_timeout_never)
        } else {
            textCurrentTimeout.text = formatDuration(ms)
        }
    }

    private fun formatDuration(ms: Long): String {
        return if (ms >= 60_000L) {
            val mins = ms / 60_000L
            getString(if (mins == 1L) R.string.never_sleep_timeout_minute_single else R.string.never_sleep_timeout_minutes, mins)
        } else {
            val secs = ms / 1000L
            getString(R.string.never_sleep_timeout_seconds, secs)
        }
    }

    private fun showIdleDelayDialog() {
        val current = readIdleDimDelay()
        val labels = IDLE_DIM_DELAY_VALUES_MS.map { formatDuration(it) }.toTypedArray()
        val checked = IDLE_DIM_DELAY_VALUES_MS.indexOf(current).let { if (it >= 0) it else 4 }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pref_idle_dim_delay_title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                val selected = IDLE_DIM_DELAY_VALUES_MS[which]
                prefs.edit().putLong(SettingsProvider.KEY_IDLE_DIM_DELAY_MS, selected).apply()
                textIdleDimDelayValue.text = "${formatDuration(selected)}  ›"
                val effectiveDim = switchMaster.isChecked && switchIdleDim.isChecked
                val effectiveBlackout = effectiveDim && switchGlobalBlackout.isChecked
                broadcastNeverSleepConfig(effectiveDim, effectiveBlackout, selected)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openLockScreenSettings() {
        val intents = arrayOf(
            Intent().setComponent(
                ComponentName(
                    "com.android.settings",
                    "com.android.settings.Settings\$LockScreenSettingsActivity"
                )
            ),
            Intent(Settings.ACTION_DISPLAY_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in intents) {
            try {
                startActivity(intent)
                return
            } catch (_: Throwable) {
            }
        }
    }

    private fun showLanguageDialog() {
        val options = arrayOf(
            getString(R.string.lang_follow_system),
            getString(R.string.lang_chinese),
            getString(R.string.lang_english)
        )
        val keys = arrayOf(LANG_SYSTEM, LANG_ZH, LANG_EN)
        val current = prefs.getString(SettingsProvider.KEY_LANGUAGE, LANG_SYSTEM) ?: LANG_SYSTEM
        val checkedItem = keys.indexOf(current).coerceAtLeast(0)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pref_language_title)
            .setSingleChoiceItems(options, checkedItem) { dialog, which ->
                val selectedLang = keys[which]
                if (selectedLang != current) {
                    prefs.edit().putString(SettingsProvider.KEY_LANGUAGE, selectedLang).apply()
                    dialog.dismiss()
                    recreate()
                } else {
                    dialog.dismiss()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun setupCollapsibleSection(headerId: Int, contentId: Int, arrowId: Int) {
        val header = findViewById<View>(headerId)
        val content = findViewById<View>(contentId)
        val arrow = findViewById<View>(arrowId)
        header.setOnClickListener {
            val expand = content.visibility != View.VISIBLE
            content.visibility = if (expand) View.VISIBLE else View.GONE
            arrow.animate().rotation(if (expand) 180f else 0f).setDuration(180L).start()
        }
    }

    private fun updateSubSwitches(masterEnabled: Boolean, switches: Array<MaterialSwitch>) {
        for (s in switches) {
            s.isEnabled = masterEnabled
            s.alpha = if (masterEnabled) 1.0f else 0.4f
        }
    }
}
