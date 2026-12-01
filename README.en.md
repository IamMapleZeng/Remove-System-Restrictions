# Remove System Restrictions

## 0.6.0 invisible watermark removal & Never Sleep

1. **Invisible Watermark Removal** (two independent switches, disabled by default, controlled by the master switch):
   - **Mode A: Disable app watermark rendering** (lossless): Blocks watermark views/drawables/overlays and ultra-low-opacity `Canvas` text, tiled `BitmapShader`, and `Bitmap` watermark draws in target apps. `staticScope` is now `false` so you can select any third-party app in LSPosed.
   - **Mode B: Auto-sanitize screenshots** (universal): Hooks screenshot saving (`Bitmap.compress`) and `ExifInterface.saveAttributes()` in `com.miui.screenshot` / `com.android.systemui` to apply micro-resampling, intermediate JPEG re-encoding, near-white/near-black clamping, subtle mid-tone jitter, and EXIF metadata stripping.
2. **Never Sleep (full integration)**:
   - **Unlock "Never" screen timeout** (enabled by default): Clears `IS_OLED` in `com.android.settings` to restore the native "Never" sleep timeout on OLED devices, with live current-timeout display and a shortcut to Lock Screen settings.
   - **Anti-Burn-in Idle Dim (No Lock)** (disabled by default): Hooks `PowerManagerService` and `DisplayDimModifier` in `system` to dim to hardware minimum brightness after a configurable idle delay (15s–30m) without locking; touch to restore.

Updated app display name to **Remove System Restrictions**.

## 0.5.1 interface update

Language settings are now available through the globe icon in the top-right toolbar. The old language card has been removed.

## 0.5.0 development update

A new switch, enabled by default and controlled by the master switch, automatically accepts verified system permission warnings. It covers the shared Security Center special permission screens (notification access, unknown-source installation, usage access, device administration, USB debugging, accessibility, MIUI optimization and OAID), USB security confirmation steps, stock root authorization, ADB installation confirmation, accessibility service requests, the Settings Fastboot option and privacy authorization revocation.

Enable the Security Center and Settings LSPosed scopes and restart after updating. Disabling the new switch restores these confirmation paths; the existing USB countdown-only switch remains independent. Original callbacks perform the actual operations and return results. Caller checks and subsequent verification stages remain in place.

This covers specific firmware entry points, rather than arbitrary dialogs. Factory reset, formatting, lock-screen authentication and unrelated dialogs are outside this implementation. All 9 class reflection contracts and target DEX fingerprints have been checked against the connected device's APKs. Runtime activation and switch-off regressions still require LSPosed testing. An APK with a different signing certificate cannot replace an existing installation.

[简体中文](README.md) · **English**

A Kotlin LSPosed module for the Xiaomi 15 Ultra (`xuanyuan`). It supports enabling USB installation and security debugging without a SIM card, skipping security-debugging countdowns, bypassing online name checks, and skipping APK installation verification. The Material 3 settings app supports English and Simplified Chinese.

Current version **0.6.0**, version code **10**. Application ID is `io.github.iammaplezeng.removesystemrestrictions`.

[Download the latest release](https://github.com/IamMapleZeng/Remove-System-Restrictions/releases/latest) · [Report an issue](https://github.com/IamMapleZeng/Remove-System-Restrictions/issues)

## Supported environment

| Component | Target version |
| --- | --- |
| Device | Xiaomi 15 Ultra, `xuanyuan` |
| Firmware | China HyperOS `OS4.0.3.0.XOACNXM`, Android 17 / API 37 |
| Framework | Active LSPosed 2.2.1 (7912), Modern Xposed API 102 |
| Security Center | `13.8.1-261023.0.1` |
| Xiaomi Package Installer | `5.5.8.1.0-20261106` |

USB, security-debugging, and installation hooks target the implementations in this environment. Relevant Security Center, installer, and system-services hooks check their DEX fingerprints. Updates that change a fingerprint cause that hook group to be skipped with a log entry.

## Features

| Switch | Behavior |
| --- | --- |
| Bypass SIM verification | Routes the matched SIM rejection through the stock success flow for Install via USB and USB debugging (Security settings) |
| Skip security-debugging countdowns | Enables each confirmation button immediately in the three-step flow |
| Bypass hotspot name verification | Skips online compliance checks when saving the hotspot SSID |
| Bypass Bluetooth name verification | Skips Bluetooth name compliance checks |
| Bypass device name verification | Saves the device name through the name-check callback |
| Skip one-time install authorization | Skips the installer's failed-network-check warning and one-time authorization after the user taps Install |
| Skip developer identity verification | Skips Xiaomi's developer verification prompt and system developer verification for the corresponding APK sessions |

All feature switches are enabled by default. The app provides a master switch, feature switches, and a language setting. The two installation switches are independent and follow the master switch. Enabling them removes the corresponding stock authorization or developer identity checks.

## Installation and upgrades

1. Download `Remove-system-restrictions-0.5.1-debug.apk`. This release uses a different certificate from 0.4.0 and cannot update it in place. Record your settings and scopes, uninstall the old version, install this release, re-enable the module and its scopes in LSPosed, and restart. Devices using the 0.5.0 APK built in this session support an in-place update to 0.5.1.
2. Enable the module in LSPosed and select the scopes needed for your features.

| Scope | Purpose |
| --- | --- |
| Security Center, `com.miui.securitycenter` | USB SIM bypass and security-debugging countdowns |
| Settings, `com.android.settings` | Device, hotspot, and Bluetooth names |
| Package Installer, `com.miui.packageinstaller` | One-time authorization and installer developer verification prompts |
| Permission Manager, `com.lbe.security.miui` | Background name checks and reset notification protection |
| System Framework, `system` | System developer identity verification |

3. **Restart the phone after upgrading or adding scopes** so all target processes load the new code.
4. Select your features in the module app. After changing installation switches, close the current APK installation page and reopen the same APK.
5. For USB features, manually enable the corresponding Developer Options switches. Xiaomi account and network requirements in the stock flow may still apply.

System configuration refreshes on a background thread after boot, user unlock, and preference changes. An unreadable configuration or failed observer registration disables the system developer-verification bypass.

## Implementation and scope in 0.3.0

Separate hooks handle the installer network-warning entry, one-time authorization flow, and developer verification prompt. Installation then continues through the stock installer. The implementation targets the actual DEX of the installer version above, including the relevant entry points in `w5.d0`.

The system hook intercepts `PackageInstallerSession.shouldUseVerificationService()`. It skips developer verification only for ordinary APK sessions owned by user 0 whose original installer is `com.miui.packageinstaller`. Staged installations and APEX sessions continue through system handling.

Signature conflicts, damaged APKs, compatibility problems, and other installation restrictions can still cause installation to fail.

## Validation

- SIM-less USB installation and security debugging were verified on the target device. Both slots reported `ABSENT,ABSENT`, and the corresponding system properties became `1`.
- The user confirmed that name changes worked after enabling the module and its Settings scope.
- Version 0.3.0 passed build and APK signature checks and was installed over the existing module. The user confirmed successful APK installation. Logs confirmed execution of both the installer developer-prompt hook and the system APK-session hook.
- Independent off/on regression for the two new switches and an APK rejected by an active developer-verification policy remain unverified. The final exception protection for system configuration observation was compiled and installed and will load on the next restart.

Filter LSPosed logs by `RemoveSystemRestrictions` to inspect hook registration, execution, or compatibility failures. Compare both switches off, each enabled separately, and both enabled. Reopen the same APK for each test.

## Disabling and rollback

After disabling an installation switch, reopen the APK installation page. To disable the module fully, turn it off in LSPosed and restart. USB installation and security-debugging options previously saved by the system can be turned off manually in Developer Options.

## Build

Use JDK 17, Android SDK Platform 35, Build Tools 35.0.0, and the bundled Gradle 8.10.2 Wrapper.

```powershell
.\gradlew.bat :app:assembleDebug
```

On macOS / Linux, run `./gradlew :app:assembleDebug`. The output is `app/build/outputs/apk/debug/app-debug.apk`. Published APKs use a debug certificate. Subsequent local builds need the same signing key to update an existing installation.

The module uses the [libxposed API](https://github.com/libxposed/api).

## Background name protection in 0.4.0

Skipping the Settings rename check leaves background verification active. On the target device, Permission Manager's WNProvider schedules WNChecker.checkSchedule() about 15 seconds after an online check. Subsequent scheduling can also recheck cached names. A rejected name produces a miui.intent.action.wn.check.result broadcast that causes a reset to the default.

Version 0.4.0 handles the following paths inside Permission Manager.

- Completes synchronous and asynchronous provider requests for enabled name types without the corresponding network check.
- Intercepts cache checks, immediate checks, and background network checks.
- Suppresses name-reset notifications caused directly by cached or pushed keywords.

Type 0 is hotspot, 1 is local Bluetooth, and 4 is device name. Wi-Fi Direct types 2/3 follow the device-name switch. The three feature switches and master switch are read when checks execute. Existing cached data is retained so disabling a switch restores stock checking.

**Select Permission Manager (com.lbe.security.miui) in LSPosed, then restart.** The target is Permission Manager 4.0.0 (versionCode 400), with a DEX fingerprint check. Protection requires the module to remain enabled. Firmware or Permission Manager updates may require adaptation.

The update also fixes Context lookup in the hotspot fragment and makes the Bluetooth region-helper bypass honor its feature switch.

Targeted validation includes renaming while online, waiting beyond the 15-second recheck interval, reopening Settings, checking retention after restart, and disabling each name switch to compare the stock flow. Completed checks are recorded in the delivery notes.

On-device 0.4.0 validation: after updating, selecting Permission Manager, and restarting, logs confirmed registration of the background name hooks and interception of hotspot (type 0) and derived Wi-Fi Direct device-name (type 2) cache requests. The user changed the device, Bluetooth, and hotspot names while online and confirmed no reset after at least one minute. Longer online periods, multiple restarts, switch-off regression, and deliberate triggering of background remote-check and cached-reset notification branches remain unverified.
