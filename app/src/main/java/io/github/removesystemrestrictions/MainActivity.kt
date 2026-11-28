package io.github.removesystemrestrictions

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        contentResolver.notifyChange(SettingsProvider.CONTENT_URI, null)
    }

    companion object {
        const val LANG_SYSTEM = "system"
        const val LANG_ZH = "zh"
        const val LANG_EN = "en"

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
        val switchMaster = findViewById<MaterialSwitch>(R.id.switch_master)
        val switchBypassSim = findViewById<MaterialSwitch>(R.id.switch_bypass_sim)
        val systemConfirmations = findViewById<MaterialSwitch>(R.id.switch_skip_system_confirmations)
        val switchSkipCountdown = findViewById<MaterialSwitch>(R.id.switch_skip_countdown)
        val switchBypassHotspot = findViewById<MaterialSwitch>(R.id.switch_bypass_hotspot_name)
        val switchBypassBt = findViewById<MaterialSwitch>(R.id.switch_bypass_bluetooth_name)
        val switchBypassDevice = findViewById<MaterialSwitch>(R.id.switch_bypass_device_name)

        val skipInstallAuth = findViewById<MaterialSwitch>(R.id.switch_skip_install_auth)
        val skipDeveloperVerification = findViewById<MaterialSwitch>(R.id.switch_skip_developer_verification)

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
            switchBypassDevice
        )

        // 默认都是开启 (true)
        val isMasterOn = prefs.getBoolean(SettingsProvider.KEY_MASTER_ENABLED, true)
        switchMaster.isChecked = isMasterOn
        switchBypassSim.isChecked = prefs.getBoolean(SettingsProvider.KEY_BYPASS_SIM, true)
        switchSkipCountdown.isChecked = prefs.getBoolean(SettingsProvider.KEY_SKIP_COUNTDOWN, true)
        switchBypassHotspot.isChecked = prefs.getBoolean(SettingsProvider.KEY_BYPASS_HOTSPOT_NAME, true)
        switchBypassBt.isChecked = prefs.getBoolean(SettingsProvider.KEY_BYPASS_BLUETOOTH_NAME, true)
        switchBypassDevice.isChecked = prefs.getBoolean(SettingsProvider.KEY_BYPASS_DEVICE_NAME, true)

        skipInstallAuth.isChecked = prefs.getBoolean(SettingsProvider.KEY_SKIP_INSTALL_AUTH, true)
        skipDeveloperVerification.isChecked = prefs.getBoolean(SettingsProvider.KEY_SKIP_DEVELOPER_VERIFICATION, true)
        skipInstallAuth.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_SKIP_INSTALL_AUTH, checked).apply()
        }
        skipDeveloperVerification.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_SKIP_DEVELOPER_VERIFICATION, checked).apply()
        }
        updateSubSwitches(isMasterOn, subSwitches)

        switchMaster.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SettingsProvider.KEY_MASTER_ENABLED, isChecked).apply()
            updateSubSwitches(isChecked, subSwitches)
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

    override fun onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        super.onDestroy()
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

    private fun updateSubSwitches(masterEnabled: Boolean, switches: Array<MaterialSwitch>) {
        for (s in switches) {
            s.isEnabled = masterEnabled
            s.alpha = if (masterEnabled) 1.0f else 0.4f
        }
    }
}
