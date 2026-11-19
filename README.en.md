# Remove system restrictions

[简体中文](README.md) · **English**

A Kotlin LSPosed module for the Xiaomi 15 Ultra (`xuanyuan`). It supports enabling USB installation and security debugging without a SIM card, skipping security-debugging countdowns, bypassing online name checks, and skipping APK installation verification. The Material 3 settings app supports English and Simplified Chinese.

Current version **0.3.0**, version code **6**. Application ID is `io.github.iammaplezeng.removesystemrestrictions`.

[Download the latest release](https://github.com/IamMapleZeng/Remove-system-restrictions/releases/latest) · [Report an issue](https://github.com/IamMapleZeng/Remove-system-restrictions/issues)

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

1. Install `Remove-system-restrictions-0.3.0-debug.apk` from Releases. Version 0.3.0 uses the same certificate as the 0.2.0 installation on the test device and supports an in-place update.
2. Enable the module in LSPosed and select the scopes needed for your features.

| Scope | Purpose |
| --- | --- |
| Security Center, `com.miui.securitycenter` | USB SIM bypass and security-debugging countdowns |
| Settings, `com.android.settings` | Device, hotspot, and Bluetooth names |
| Package Installer, `com.miui.packageinstaller` | One-time authorization and installer developer verification prompts |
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
