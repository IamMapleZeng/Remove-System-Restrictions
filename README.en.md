# Install-via-USB-Without-SIM

[简体中文](README.md) · **English**

An Android Kotlin LSPosed module for Xiaomi 15 Ultra (`xuanyuan`) running the China build of HyperOS `OS4.0.3.0.XOACNXM` (Android 17 / API 37) with Security Center `13.8.1-261023.0.1` (`40001381`). It lets **Install via USB** and **USB debugging (Security settings)** pass verification without a SIM card. USB security debugging keeps its three confirmation steps, with each button available immediately. Requires an active LSPosed 2.2.1 (7912) with Modern Xposed API 102.

## Installation

Version 0.1.2 adopted the package name `io.github.iammaplezeng.installviausbwithoutsim` for submission to the LSPosed repository. If you are migrating from 0.1.0 or 0.1.1, disable the old module in LSPosed before installing and enabling the new version. Version 0.1.2 passed build and signature verification.

The APK uses a debug signing certificate. If your installed APK uses a different certificate, uninstall it, install the new APK, and enable the module again in LSPosed.

1. Copy `Install-via-USB-Without-SIM-0.1.3-debug.apk` to your phone and install it using a file manager. Android may ask you to allow the file manager to install apps. While USB installation is off, running `adb install` from a computer may return `INSTALL_FAILED_USER_RESTRICTED`.
2. In LSPosed Manager, enable **Install-via-USB-Without-SIM**, select **Security Center** (`com.miui.securitycenter`) in its scope, and reboot the phone.
3. Keep the phone online and use the Xiaomi account required by the stock flow. In Developer options, turn on the **Install via USB** switch labeled **Allow installing apps via USB**. The next row has the same title and an arrow that opens the installation management screen.
4. Turn on **USB debugging (Security settings)**. Complete all three confirmations, then reopen Developer options to verify that the switch is on.

## How it works

The Settings and Security Center APKs were extracted from the target phone. JADX and the Android SDK resource and DEX tools were used to trace the call chain. The stock Install via USB flow produced this log on the phone without a SIM card.

```text
AdbInstallActivity: start request for adb install!
AdbInstallActivity: response: {"status":"-1","message":"Insert your SIM card"}
AdbInstallActivity: server result: Insert your SIM card
```

- The `adb_install` switch is handled by `AdbInstallPreferenceController`, which starts `com.miui.securitycenter.action.ADB_INSTALL_VERIFY` with request code `11` through `startActivityForResult`. The row with the arrow is `usb_install` and opens `PackageManagerActivity`. USB debugging (Security settings) uses `adb_input`, a separate Intent, and request code `12`.
- With network access and the stock account requirements met, Security Center's `AdbInstallVerifyActivity` sends a request to `https://srv.sec.miui.com/data/adb`. The asynchronous task in `classes3.dex` returns `null` for success or a message string for a rejection. On `null`, Xiaomi's `z0()` success branch saves the switch state.
- The module replaces the observed English SIM rejection with `null` in the verification callback. The original callback then runs the success branch. Xiaomi's code still handles other messages, account checks, network errors, ADB host RSA authorization, and per-install confirmations.
- The same DEX shows that all three confirmations in `AdbInputApplyActivity` use handler message `100`. When the screen opens or a click starts a new countdown, the module invokes the stock final tick to enable the button. The third confirmation starts `AdbInstallVerifyActivity` with `is_input=true`. Its success branch writes `persist.security.adbinput`.

## Hook scope

The module runs in the Security Center main process and checks the device, firmware build, Android API level, and SHA-256 of Security Center's `classes3.dex` before registering hooks. In the verification task, the DEX bridge method `AdbInstallVerifyActivity$b.onPostExecute(Object)` delegates to `b(String)`. The hook checks the main thread, activity class and lifecycle, caller, Intent, and full rejection message.

Install via USB requires the `ADB_INSTALL_VERIFY` action from Settings. USB debugging (Security settings) requires an explicit verification Intent from Security Center's `AdbInputApplyActivity` with `is_input=true`. The countdown hooks match the `ADB_INPUT_APPLY` action from Settings. The hooks use libxposed's `PROTECTIVE` exception mode.

A different DEX hash or server rejection message leaves stock behavior in place. Module logs record decisions without account details, SIM identifiers, or response bodies.

## Build

Use JDK 17, Android SDK Platform 35, Build Tools 35.0.0, and the included Gradle 8.10.2 Wrapper.

```powershell
.\gradlew.bat :app:assembleDebug
```

On macOS and Linux, run `./gradlew :app:assembleDebug`. You can also open the project root in Android Studio. Set `ANDROID_HOME` or let Android Studio generate a local `local.properties`. The debug-signed APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Verification and rollback

- With 0.1.0, Install via USB was verified on the target Xiaomi 15 Ultra with LSPosed 2.2.1 (7912). Both slots reported `ABSENT,ABSENT`, the server still returned `status=-1` and `Insert your SIM card`, and the module log confirmed that the hook matched. The system property `persist.security.adbinstall` then became `1`. Version 0.1.1 added an adaptive icon and passed build and signature checks.
- Version 0.1.3 passed compilation, signature, and Modern Xposed entry point and scope checks. On the target phone, both SIM slots reported `ABSENT,ABSENT` and both `persist.security.adbinput` and `persist.security.adbinstall` were `1`.
- To check your installation, reopen Developer options and verify both switches. Filter LSPosed logs by `InstallViaUsbWithoutSim`. A matched USB install rejection logs `Overriding the SIM denial for the Settings USB install switch.`
- Check that each security debugging confirmation button is available immediately. After the last confirmation, `adb shell getprop persist.security.adbinput` should return `1`. Turning the switch off should return it to `0`.
- To test USB installation, run `adb devices` from an authorized computer, install a removable test APK, and follow the phone's prompts. The RSA prompt on a new computer, the first confirmation for installing a different APK, and regression testing with a SIM inserted are still pending.
- To revert, turn off the relevant switches in Developer options, disable the module in LSPosed, and reboot. If you uninstall the module first, return to Developer options to turn off any switches the system previously saved as enabled.

See the [official libxposed API](https://github.com/libxposed/api) for module entry points, scope, and exception modes, and the [LSPosed release channel](https://t.me/s/lsposed) for the framework release.
