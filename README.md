# Install-via-USB-Without-SIM

用于小米 15 Ultra（`xuanyuan`）的 Android Kotlin LSPosed 模块。针对国行 HyperOS `OS4.0.3.0.XOACNXM`（Android 17 / API 37）和安全中心 `13.8.1-261023.0.1`（`40001381`）中，开发者选项里带开关的 **Install via USB**。要求已激活的 LSPosed 2.2.1（7912）及 Modern Xposed API 102。

## 安装

v0.1.2 为 LSPosed 仓库投稿采用新包名 `io.github.iammaplezeng.installviausbwithoutsim`。从 v0.1.0 或 v0.1.1 迁移时，在 LSPosed 停用旧模块，再安装和启用新版。v0.1.2 已通过构建及签名验证。

1. 将 `Install-via-USB-Without-SIM-0.1.2-debug.apk` 复制到手机，用文件管理器点击安装。系统可能要求单独允许该文件管理器安装应用。USB 安装关闭时，通过电脑执行 `adb install` 可能返回 `INSTALL_FAILED_USER_RESTRICTED`。
2. 打开 LSPosed 管理器，启用 **Install-via-USB-Without-SIM**，确认作用域为**安全中心**（`com.miui.securitycenter`），重启手机使进程重新加载。
3. 保持联网，并使用原厂流程所需的小米账号。在开发者选项中打开带开关的 **Install via USB**（副标题为 **Allow installing apps via USB**）。同名的下一行带右箭头，进入安装管理页面。
4. 退出并重新打开开发者选项，检查开关是否仍为开启。模块会在点击开关并收到匹配的服务器拒绝时生效。

## 实现依据

在连接的目标手机上提取系统 Settings 和安全中心的 APK，使用 JADX 和 Android SDK 的资源及 DEX 工具核对调用链。无 SIM 的实机复现日志显示：

```text
AdbInstallActivity: start request for adb install!
AdbInstallActivity: response: {"status":"-1","message":"Insert your SIM card"}
AdbInstallActivity: server result: Insert your SIM card
```

- Settings 的 `adb_install` 开关由 `AdbInstallPreferenceController` 处理，打开时通过 `startActivityForResult`（请求码 `11`）发送 `com.miui.securitycenter.action.ADB_INSTALL_VERIFY`。右箭头条目是 `usb_install`，目标为 `PackageManagerActivity`。USB 调试（安全设置）使用 `adb_input`、不同的 Intent 和请求码 `12`。
- 安全中心的 `AdbInstallVerifyActivity` 在联网且原厂账号条件满足后，请求 `https://srv.sec.miui.com/data/adb`。`classes3.dex` 中的异步任务将服务端成功转换为 `null`，将拒绝转换为消息字符串。收到 `null` 时，原厂回调走 `z0()` 的成功分支，由小米代码持久化开关。
- 这台手机上的 SIM 阻拦是**服务器授权拒绝**。按强制开启需求，模块在授权回调中将已复现的英文拒绝消息替换为 `null`，让原厂回调执行成功分支。其他消息、账号流程及网络错误按原厂逻辑处理。ADB 主机的 RSA 授权、每次安装的确认和 USB 调试（安全设置）仍由系统处理。

## Hook 边界

模块只在安全中心主进程运行。启动时核对机型、系统版本、Android API 以及安全中心 `classes3.dex` 的 SHA-256。目标为 `AdbInstallVerifyActivity$b.onPostExecute(Object)`，DEX 中的桥接方法，将参数转交给 `b(String)`。每次调用还核对主线程、Activity 类与生命周期、来自 Settings 的调用方、Intent action、`is_input` 标志和完整的拒绝消息。反射或版本校验失败时退出，Hook 使用 libxposed 的 `PROTECTIVE` 异常模式。

安全中心更新导致 DEX 哈希变化，或者服务器改用其他语言或文案时，模块会保留原厂结果。日志只记录模块决策，省略账号、SIM 标识和服务器正文。

## 构建

使用 JDK 17、Android SDK Platform 35、Build Tools 35.0.0，以及项目自带的 Gradle 8.10.2 Wrapper。

```powershell
.\gradlew.bat :app:assembleDebug
```

macOS / Linux 使用 `./gradlew :app:assembleDebug`。也可用 Android Studio 打开工程根目录。设置 `ANDROID_HOME`，或让 Android Studio 生成本机 `local.properties`。输出为 `app/build/outputs/apk/debug/app-debug.apk`。交付 APK 使用调试签名。

## 验证与撤销

v0.1.0 已在小米 15 Ultra、HyperOS `OS4.0.3.0.XOACNXM`、LSPosed 2.2.1（7912）上验证开关成功开启。启用模块并重启后，手机仍报告双卡槽 `ABSENT,ABSENT`，服务器仍回复 `status=-1` 和 `Insert your SIM card`。LSPosed 日志确认命中，随后系统属性 `persist.security.adbinstall` 变为 `1`。v0.1.1 增加自适应图标，已通过构建及签名验证。新电脑的 RSA 弹窗、首次安装其他 APK 的确认行为及插卡后的回归测试尚未实测。

- 基线验证已在目标机完成。手机无 SIM 时，点击开关会请求小米服务器并收到上面记录的拒绝。APK 已成功编译，已验证签名及 Modern Xposed 入口与作用域。交付 APK 的 SHA-256 为 `5df7d7274f719a08eb505e070838be52e0b435d1ceee5e9fa5d96ea6b2803b14`。
- 启用模块后，打开开关。LSPosed 日志可通过标记 `InstallViaUsbWithoutSim` 筛选。成功命中应记录 `Overriding the SIM denial for the Settings USB install switch.`。退出并重新进入开发者选项后核对实际状态，不要只看点击瞬间的界面。
- 使用已授权的电脑运行 `adb devices`，再试装一个可卸载的测试 APK，并按手机上的原厂提示操作。在未授权的电脑上验证仍需要手机确认。检查 **USB debugging (Security settings)**、同名箭头条目以及关闭 USB 安装开关的操作。
- 要撤销，先从开发者选项关闭 **Install via USB**，再在 LSPosed 停用模块并重启。如果先卸载模块，之前由系统保存的开关可能仍为开启，可返回开发者选项手动关闭。

模块入口、作用域和异常模式使用 [libxposed 官方 API](https://github.com/libxposed/api)。[LSPosed 2.2.1 发布频道](https://t.me/s/lsposed)提供该框架版本的信息。
