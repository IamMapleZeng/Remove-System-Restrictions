# Remove system restrictions

[简体中文](README.md) · **English**

An Android Kotlin LSPosed module for Xiaomi 15 Ultra (`xuanyuan`) running China HyperOS `OS4.0.3.0.XOACNXM` (Android 17 / API 37). It allows enabling **Install via USB** and **USB debugging (Security settings)** without a SIM card, **skips the 5-second security countdowns**, and provides **bypasses for online compliance checks when setting Device Name, Personal Hotspot Name, and Bluetooth Name**. Includes a Material 3 management interface supporting English/Chinese switching (follows system by default) where all toggles are enabled by default and take effect immediately.

Requires an active LSPosed 2.2.1 (7912) and Modern Xposed API 102.

---

## Key Features

- **Bypass SIM Requirement for Developer Options**:
  - Lets **Install via USB** (Allow installing apps via USB) and **USB debugging (Security settings)** pass server verification without a physical SIM card.
- **Skip Warning Countdowns**:
  - Keeps the 3-step confirmation flow for USB security debugging, but eliminates the 5-second wait per step.
- **Bypass Online Name Compliance Verification**:
  - **Device Name**: Bypass cloud sensitive-word censorship and offline errors in "About Phone".
  - **Personal Hotspot (SoftAP SSID)**: Change your hotspot name freely without network compliance verification.
  - **Bluetooth Name**: Modify device Bluetooth broadcast name without network compliance checks or keyword blocks.
- **Material 3 Control UI**:
  - Standalone settings interface with a master switch and individual feature toggles (**all enabled by default**).
  - **In-App Language Switching**: Switch seamlessly between English and Simplified Chinese (follows system by default).
  - Uses an IPC `ContentProvider` for dynamic preference syncing—**changes take effect immediately without rebooting**.

---

## Installation & Setup

Package name: `io.github.iammaplezeng.removesystemrestrictions` (v0.2.0).

1. **Install the APK**:
   - Install the compiled `app-debug.apk` onto your device.
   - Open the **Remove system restrictions** app from your launcher to access the Material 3 settings interface (all features enabled by default).
2. **Enable in LSPosed**:
   - Open LSPosed Manager and enable **Remove system restrictions**.
   - Check the recommended scopes:
     - **Security Center** (`com.miui.securitycenter`): For USB installation and debugging SIM bypasses + countdown skip.
     - **Settings** (`com.android.settings`): For Device, Hotspot, and Bluetooth name verification bypasses.
   - Reboot your device or restart the target processes.
3. **Toggle Settings**:
   - Keep network connection and Xiaomi account logged in. Turn on **Install via USB** and **USB debugging (Security settings)** in Developer Options.
   - Freely rename your device, hotspot, and Bluetooth in system settings even when offline or using custom words.

---

## Implementation Details

Disassembled target APKs via JADX to analyze the call chains:

1. **USB Install & Debugging SIM Bypass**:
   - Security Center's `AdbInstallVerifyActivity` requests `https://srv.sec.miui.com/data/adb`. Without a SIM card, the server returns `{"status":"-1","message":"Insert your SIM card"}`. The module intercepts `AdbInstallVerifyActivity$b.onPostExecute(Object)` and replaces the refusal message with `null` (the stock success signal), leading to `z0()` persisting the switch.
   - `AdbInputApplyActivity` warning countdowns use handler message `100`. The module triggers the final tick handler on creation/click to immediately enable the button.
2. **Online Name Compliance Bypasses**:
   - **Device Name**: Settings invokes `com.android.settings.DeviceNameCheckManager.getDeviceNameCheckResult(...)` for online word filtering. The module intercepts this and directly calls `resolveResult(name)` on the callback, bypassing the cloud audit request.
   - **Hotspot Name**: Hooks `com.android.settings.wifi.EditTetherFragment.isSoftApSsidchanged(...)` to return `false`, causing the save routine to bypass online checks.
   - **Bluetooth Name**: Hooks `com.android.settings.bluetooth.MiuiBTUtils.isSupportNameComplianceCheck(...)` to return `false` and `isInternationalBuild()` to return `true`, completely disabling the compliance check.

---

## Building

Requires JDK 17, Android SDK Platform 35, Build Tools 35.0.0, and Gradle 8.13 / 8.10.2.

```powershell
.\gradlew.bat :app:assembleDebug
```

On macOS / Linux: `./gradlew :app:assembleDebug`.
Output APK location: `app/build/outputs/apk/debug/app-debug.apk`.

---

## Verification & Rollback

- **Verification**:
  - In Developer Options, with both SIM slots reporting `ABSENT,ABSENT`, the USB switches enable properly, setting `persist.security.adbinput` and `persist.security.adbinstall` to `1`.
  - In Settings, device name, hotspot SSID, and Bluetooth name can be modified and saved while in airplane mode.
  - Check LSPosed logs with tag `RemoveSystemRestrictions` for interception logs.
- **Rollback**:
  - Disable toggles directly in the app's Material 3 interface (takes effect immediately).
  - To fully revert, disable the Developer Options switches, disable the module in LSPosed, and reboot.

---

Module entry points, scope, and exception modes use the [official libxposed API](https://github.com/libxposed/api). See the [LSPosed release channel](https://t.me/s/lsposed) for framework information.
