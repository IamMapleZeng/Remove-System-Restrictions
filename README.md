# Remove system restrictions

**简体中文** · [English](README.en.md)

用于小米 15 Ultra（`xuanyuan`）的 Android Kotlin LSPosed 模块。针对国行 HyperOS `OS4.0.3.0.XOACNXM`（Android 17 / API 37）。支持**无需插 SIM 卡开启 USB 安装与安全调试**，**跳过安全调试 5 秒倒计时**，并支持**绕过设备名称、个人热点名称、蓝牙名称联网合规验证**。内置 Material 3 控制界面，支持应用内切换中/英文语言（默认跟随系统），所有功能默认开启并支持动态独立控制，修改即时生效。

要求已激活的 LSPosed 2.2.1（7912）及 Modern Xposed API 102。

---

## 核心特性

- **免 SIM 卡开启开发者选项**：
  - **Install via USB**（允许通过 USB 安装应用）与 **USB debugging (Security settings)**（USB 调试安全设置）在无 SIM 卡时直接通过服务端校验。
- **跳过警告倒计时**：
  - USB 安全调试保留三步警告确认流程，但跳过 5 秒等待，每一步的确认按钮均可立即点击。
- **免联网验证修改名称**：
  - **设备名称**：在关于手机中修改设备名称时绕过云端敏感词审核与断网拦截。
  - **个人热点名称**：修改便携式热点（SoftAP SSID）名称免联网合规审核，任意命名。
  - **蓝牙名称**：修改蓝牙广播设备名称免联网合规校验，解决断网无法修改或提示敏感词问题。
- **Material 3 设置界面**：
  - 提供现代化的独立设置应用界面，包含全局总开关及各子项开关，**所有功能默认开启**。
  - **语言自由切换**：支持在中/英文之间切换，默认跟随系统。
  - 基于跨进程 `ContentProvider` 实现配置同步，**开关修改即时生效，无需重启设备**。

---

## 安装与配置

应用包名：`io.github.iammaplezeng.removesystemrestrictions`（v0.2.0）。

1. **安装 APK**：
   - 将生成的 `app-debug.apk` 安装到手机上。
   - 打开桌面的 **Remove system restrictions** 应用，即可看到 Material 3 设置主界面，各项功能已默认开启。
2. **在 LSPosed 中激活**：
   - 打开 LSPosed 管理器，启用 **Remove system restrictions** 模块。
   - 勾选作用域：
     - **安全中心**（`com.miui.securitycenter`）：用于 USB 安装与安全调试免 SIM 卡、跳过倒计时。
     - **系统设置**（`com.android.settings`）：用于设备名称、热点名称、蓝牙名称免联网验证。
   - 重启手机或强制停止上述应用，使 Hook 生效。
3. **开启系统开关**：
   - 保持联网并登录小米账号，在开发者选项中开启 **Install via USB** 与 **USB debugging (Security settings)**。
   - 在系统设置中自由修改设备名、热点名及蓝牙名，即使断网或包含特殊词汇也能正常保存。

---

## 实现依据

在连接的目标手机上提取系统 Settings 和安全中心的 APK，使用 JADX 和 Android SDK 的资源及 DEX 工具核对调用链：

1. **USB 安装与调试免 SIM 卡**：
   - 安全中心的 `AdbInstallVerifyActivity` 请求 `https://srv.sec.miui.com/data/adb`。无 SIM 卡时服务端返回 `{"status":"-1","message":"Insert your SIM card"}`。模块拦截授权异步回调 `AdbInstallVerifyActivity$b.onPostExecute(Object)`，将拒绝消息替换为 `null`（原厂成功标志），促使系统走成功分支持久化开关。
   - `AdbInputApplyActivity` 的三次警告倒计时共用消息 `100`。模块在检测到倒计时启动时，调用最后一次计时回调立即启用按钮。
2. **设备/热点/蓝牙名称免联网验证**：
   - **设备名称**：系统设置中调用 `com.android.settings.DeviceNameCheckManager.getDeviceNameCheckResult(...)` 进行联网敏感词验证。模块拦截该方法并通过回调直接调用 `resolveResult(name)`，跳过网络请求直接返回成功。
   - **热点名称**：Hook `com.android.settings.wifi.EditTetherFragment.isSoftApSsidchanged(...)` 返回 `false`，使修改流程直接进入无联网校验的保存逻辑。
   - **蓝牙名称**：Hook `com.android.settings.bluetooth.MiuiBTUtils` 的 `isSupportNameComplianceCheck(...)` 返回 `false` 并使 `isInternationalBuild()` 返回 `true`，绕过合规性验证。

---

## 构建

使用 JDK 17、Android SDK Platform 35、Build Tools 35.0.0 以及 Gradle 8.13 / 8.10.2。

```powershell
.\gradlew.bat :app:assembleDebug
```

macOS / Linux 使用 `./gradlew :app:assembleDebug`。
输出路径为 `app/build/outputs/apk/debug/app-debug.apk`。

---

## 验证与撤销

- **验证**：
  - 开发者选项中，双卡槽为 `ABSENT,ABSENT` 时可成功开启 USB 安装及安全调试，系统属性 `persist.security.adbinput` 与 `persist.security.adbinstall` 变为 `1`。
  - 断网状态下前往系统设置，修改设备名称、热点 SSID 和蓝牙名称，均能顺利保存。
  - 在 LSPosed 日志中筛选 `RemoveSystemRestrictions` 可查看模块各项 Hook 的拦截与放行记录。
- **撤销**：
  - 可直接在应用的 Material 3 界面中关闭总开关或单独功能开关（即时生效）。
  - 若需完全停用，在系统开发者选项中关闭 USB 对应开关，并在 LSPosed 中停用模块后重启。

---

模块入口、作用域和异常模式使用 [libxposed 官方 API](https://github.com/libxposed/api)。[LSPosed 2.2.1 发布频道](https://t.me/s/lsposed)提供该框架版本的信息。
