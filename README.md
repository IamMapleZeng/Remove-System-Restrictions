# Remove system restrictions

**简体中文** · [English](README.en.md)

小米 15 Ultra（`xuanyuan`）上的 Kotlin LSPosed 模块，提供免 SIM 卡开启 USB 安装与安全调试、跳过安全调试倒计时、免联网验证修改名称，以及 APK 安装验证跳过功能。应用内提供 Material 3 设置界面和中英文切换。

当前版本 **0.3.0**，内部版本号 **6**。应用包名为 `io.github.iammaplezeng.removesystemrestrictions`。

[下载最新版本](https://github.com/IamMapleZeng/Remove-system-restrictions/releases/latest) · [反馈问题](https://github.com/IamMapleZeng/Remove-system-restrictions/issues)

## 适配环境

| 项目 | 适配版本 |
| --- | --- |
| 手机 | 小米 15 Ultra，`xuanyuan` |
| 系统 | 国行 HyperOS `OS4.0.3.0.XOACNXM`，Android 17 / API 37 |
| 框架 | 已激活的 LSPosed 2.2.1（7912），Modern Xposed API 102 |
| 安全中心 | `13.8.1-261023.0.1` |
| 小米安装器 | `5.5.8.1.0-20261106` |

USB、安全调试和新增安装功能按上述系统中的实现适配。安全中心、安装器及系统服务的相关 Hook 会核对对应 DEX 指纹，更新导致指纹变化时会记录日志并跳过该组 Hook。

## 功能

| 开关 | 行为 |
| --- | --- |
| 免插 SIM 卡允许 USB 调试/安装 | 将已匹配的 SIM 卡拒绝结果转入原厂成功流程，开启 Install via USB 和 USB debugging (Security settings) |
| 跳过安全调试 5 秒倒计时 | 保留三步确认，立即启用每一步的确认按钮 |
| 绕过个人热点名称联网验证 | 跳过保存热点 SSID 时的联网合规检查 |
| 绕过蓝牙名称联网验证 | 跳过蓝牙名称合规检查 |
| 绕过设备名称联网验证 | 通过名称检查回调保存设备名称 |
| 跳过单次安装授权 | 手动点击安装后，跳过安装器联网检查失败弹窗和单次授权步骤 |
| 跳过开发者身份验证 | 跳过小米安装器的开发者验证提示，以及系统侧对应 APK 会话的开发者验证 |

所有功能开关默认开启。应用内提供总开关、功能开关及语言设置。两个新增安装功能独立控制，并受总开关控制。跳过功能会省去对应的原厂授权或开发者身份检查。

## 安装与升级

1. 下载 Release 中的 `Remove-system-restrictions-0.3.0-debug.apk` 并安装。0.3.0 与此前安装在测试手机上的 0.2.0 使用相同签名，可覆盖升级。
2. 在 LSPosed 中启用模块，并按需勾选以下作用域。

| 作用域 | 用途 |
| --- | --- |
| 安全中心，`com.miui.securitycenter` | USB 安装与安全调试免 SIM 卡、跳过倒计时 |
| 系统设置，`com.android.settings` | 设备、热点及蓝牙名称修改 |
| 应用包安装程序，`com.miui.packageinstaller` | 单次安装授权及安装器开发者验证提示 |
| 系统框架，`system` | 系统侧开发者身份验证 |

3. **新增作用域或升级模块后重启手机**，使所有目标进程加载新代码。
4. 打开模块设置，选择需要的功能。修改安装功能开关后，退出当前 APK 安装页面，再打开同一 APK 测试。
5. 使用 USB 功能时，在开发者选项中手动开启对应系统开关。原厂流程要求的小米账号和联网条件仍可能适用。

系统侧配置在开机完成、用户解锁及开关修改时通过后台线程刷新。配置暂时不可读或监听注册失败时，系统侧开发者验证绕过按关闭处理。

## 0.3.0 的实现与范围

小米安装器的网络警告入口、单次授权流程和开发者验证提示分别由 Hook 处理，后续安装由原厂安装流程执行。适配基于上述安装器的实际 DEX，包含 `w5.d0` 中的对应入口。

系统侧拦截 `PackageInstallerSession.shouldUseVerificationService()`，只对主用户（user 0）、原始安装器为 `com.miui.packageinstaller` 的普通 APK 会话跳过开发者验证。暂存安装和 APEX 会话沿用系统处理。

APK 签名冲突、文件损坏、版本兼容性和其他安装限制仍可能导致安装失败。

## 验证情况

- 无 SIM 卡开启 USB 安装与安全调试已在目标机验证，双卡槽报告 `ABSENT,ABSENT`，对应系统属性为 `1`。
- 使用者启用模块及系统设置作用域后，确认名称修改功能生效。
- 0.3.0 已通过构建及 APK 签名检查，已覆盖安装到目标机。使用者确认 APK 安装成功，日志确认安装器开发者提示 Hook 和系统 APK 会话 Hook 均命中。
- 两个新增开关各自关闭后的回归测试，以及实际被启用的开发者验证策略拒绝的 APK 场景尚未单独验证。最后补加的系统配置监听异常保护已编译并安装，待下次重启加载。

可在 LSPosed 日志中按 `RemoveSystemRestrictions` 筛选注册、命中或适配失败记录。测试时依次比较两个开关均关闭、分别开启及同时开启的结果，每次重新打开同一 APK。

## 停用与撤销

关闭相应安装开关后，重新打开 APK 安装页面。完全停用时，在 LSPosed 中停用模块并重启。此前通过系统保存的 USB 安装或安全调试开关可在开发者选项中手动关闭。

## 构建

使用 JDK 17、Android SDK Platform 35、Build Tools 35.0.0 和项目自带的 Gradle 8.10.2 Wrapper。

```powershell
.\gradlew.bat :app:assembleDebug
```

macOS / Linux 使用 `./gradlew :app:assembleDebug`。输出为 `app/build/outputs/apk/debug/app-debug.apk`。发布 APK 使用调试签名，本机后续构建需使用相同签名密钥才能覆盖已有安装。

模块使用 [libxposed API](https://github.com/libxposed/api)。
