# My Love — 家人位置共享与互通

> 基于开源项目 [Paralino](https://github.com/paralino/paralino)（AGPL-3.0）二次开发的安卓应用，服务器为自有 ECS，界面白玉嫩粉、默认中文。
> **下载（国内直连，无需 VPN）：http://121.43.61.114/mylove/**
> 联系微信：JL39023

## 应用作用

My Love 是给家人用的安全互通软件，主要照顾老人、孩子和不熟悉手机的家人：

- **位置共享**：双方同意后在地图（高德/谷歌卫星图、路况图层）上互相看到位置，对方以小人物图标显示，走路/跑步/骑车/开车/上下楼状态自动识别，可一键跳转高德导航找人。
- **SOS 求助**：一键发出求助，家人首页红色提醒+警报铃，实时轨迹同步到接收方，处理后归档可重看。
- **地点围栏**：地图标记半径或手画范围，指定群成员进出圈提醒，出圈响警报。
- **群组与好友**：建群、邀请码加入、搜索账号加好友、群聊、备注与头像。
- **互通查看**（均须对方同意）：相册、截屏、实时屏幕、前后摄像头、麦克风、应用使用、剪贴板、设备详情（型号/电量/Wi-Fi 等）；清晰度可选，验证码/银行卡等敏感信息自动打码。
- **一次同意长期互通**：同意一次开通全部功能并互惠互看，不再每次弹窗；不想被看哪项，在互通开关逐项关闭，立即生效；后台 2 分钟自动关闭共享。
- **保险库**：保存的照片/截屏/录制加密分类存放，密码/手势/指纹/人脸解锁。
- **收费**：完整功能一次性 ¥50，邀请好友每人减 ¥2、邀满 25 人免费；未付费相册显示 10 张、摄像头/屏幕低清档、麦克风需解锁。收费只在点击付费服务时出现。
- **多语言**：默认简体中文，法律页/引导页/设置可切换全部已打包语言。
- **合规**：首次打开法律告知强制阅读；禁止在手机主人不知情时安装使用，违规依法承担责任；授权对话框逐项告知风险。

## 更新日志

### 测试包27（编译中）
- 引导页图片与功能对齐重绘；好友/群成员备注+头像；授权对话框逐功能风险告知；对方手机详细信息（Wi-Fi/型号/电量等）；常用功能置顶、当前状态卡、一键全部停止。

### 测试包26（2026-12-15）
- 语言切换修复（法律/引导中英全文、设置显眼语言卡）；互通关闭说明明示；谷歌地图慢加载不误报失败；后台申请挂起唤起、打开应用自动开始，位置过期修复；相册解锁入口醒目；保险库三入口（主页/设置/保存后直达）。
- 服务器同步更新，下载页更新至包26。

### 测试包25（2026-12-15）
- 说明页图片更名 My Love 并加大；全部语言可选，法律页/引导页/设置三处语言选择；收费提示只在点击付费服务时出现；未付费摄像头再降至 360×640；修复「操作太频繁」误报（隧道后按真实 IP 分桶限流）。

### 测试包24（2026-12-15）
- 引导页真实图片；申请同意延迟再加速；互惠强制同意（对方同意后互看，法律 v4）；后台 2 分钟自动关闭共享；已登记设备以实际登录为准；可见性审计修复陌生人可见漏洞（冒烟 364 项）。

### 测试包23（2026-12-15）
- 相册解锁文案、取消截屏半屏；邀请人数与充值金额同步；个人账户/改密码/单设备登录顶掉；消息与 SOS 记录归档；申请权限提速；12 条优化（置顶/搜索/快捷回复/勿扰/字体/深色/临时共享/数据导出/桌面快捷方式/版本检查等）；分享带下载链接；8 页详细操作引导；下载页上线。

### 测试包22（2026-12-15）
- 首次申请全屏提醒与未处理回告；收费分档（相册10张、摄像头/屏幕低清、麦克风收费）；保险库分类与录制保存；安全加固（私钥证明、blob 鉴权、限流）；敏感打码补强。

### 测试包21 及更早
- 好友搜索添加与共享申请；清晰度四档可选；视频页横屏、其余竖屏锁定；法律 v3 禁止偷装条款；消息发送方不提示数量、确认后升级不复活；WebRTC 远端画面绑定修复（黑屏根因）；白玉毛玻璃界面、背景图片；SOS 首页卡与实时轨迹、群聊；围栏成员监测与出圈警报；毛玻璃图标后恢复红色图标；一键同意全功能、图标浅/深状态；地图高德/谷歌双源；邮箱验证码注册、游客进入、记住密码；My Love 名称图标、白玉嫩粉主题、删除原作者信息。

---

以下为上游 Paralino 原始 README（保留出处与许可说明）：

<p align="center">
  <img src="public/paralino-icon-1024-rounded.png" alt="Paralino logo" width="96" height="96" />
</p>

<h1 align="center">Paralino - More than Location Sharing</h1>

<p align="center">
  <img src="public/paralino_banner_github.jpg" alt="Paralino - More than location sharing" width="1200" />
</p>

<p align="center">
<a href="https://paralino.com/">Website</a> | <a href="https://paralino.com/download">Download</a> | <a href="https://paralino.com/help">Docs</a> | <a href="https://portal.paralino.com/roadmap">Roadmap</a> | <a href="https://portal.paralino.com/changelog">Changelog</a>
</p>

Paralino is an end-to-end encrypted, privacy-focused, real-time location sharing and family safety app for Android and iOS.

Don't want to share with others? Use it for yourself in your personal space to track your own devices and record your own location history.

## What Paralino offers

### Groups & devices

- **[Real-time location](https://paralino.com/help/location-sharing/how-location-updates-work)**: continuous location updates with live device movement tracking.
- **[Location history](https://paralino.com/help/location-history/introduction)**: track your own location history or share it with others. Use it to review your trips and recall specific moments in time.
- **[Private groups](https://paralino.com/help/groups/create-join-group)**: create private groups for your family and friends to granularly control sharing in different social contexts.
- **[Personal space](https://paralino.com/help/personal-space/introduction)**: a dedicated section in the app only for you and your devices. Use it to find your own devices, track your trips, review your own location history and more.
- **Device status monitoring**: check speed, elevation, battery level, signal strength, etc. in real-time directly on the map.
- **Multiple devices**: connect multiple devices like phones and tablets to the same account and share your location seamlessly from all of them.

### Control & alerts

- **[Full sharing control](https://paralino.com/help/location-sharing/sharing-data)**: you choose what, when, and with whom to share. Don't share battery level, skip including your speed, share only for 2 hours, only share approximate location, and many more granular controls.
- **[Privacy zones](https://paralino.com/help/privacy-zones/introduction)**: create special areas on the map which will obscure your actual location and automatically switch to approximate sharing when you enter them.
- **[Place alerts](https://paralino.com/help/places/place-notifications)**: create geofences and get alerts when someone from your group enters or leaves a specific place like home, work, school, etc.
- **[Low battery alerts](https://paralino.com/help/location-sharing/battery-notifications)**: get alerts when someone's device is running low on battery.
- **[Proper battery optimization](https://paralino.com/help/location-sharing/location-settings/)**: you control how hard you want Paralino to work in the background. Pick your performance profile and the app will do the rest.
- **Rich push notifications**: get alerts when someone joins a group, starts sharing their location, has low battery, enters a predefined place, etc.

### Privacy & trust

- **[End-to-end encryption](https://paralino.com/architecture)**: your location and all related data are encrypted end-to-end, never leave your device in plain text, and only you and your family's devices can decrypt it.
- **[Fully de-googled Android](https://paralino.com/help/general/de-googled-android-app)**: the dedicated APK edition contains no Google services, uses MapLibre for maps, [UnifiedPush](https://unifiedpush.org/) or direct WebSocket connections for push notifications, and native AOSP LocationManager for location tracking. Built-in app updates without the need for manual downloads when new versions are released.
- **EU-based 🇪🇺**: built and hosted in the European Union.
- **No ads, no tracking, no data selling**: your data stays yours.

## E2EE

To check out how Paralino implements end-to-end encryption, please visit the [Architecture](https://paralino.com/architecture) page.

## Download

- iOS ([App Store](https://apps.apple.com/app/id6736908747))
- Android with Google Maps ([Google Play](https://play.google.com/store/apps/details?id=app.paralino.android))

### Android de-googled APK

You can download the de-googled APK from the [Download](https://paralino.com/download) page, or directly from the [GitHub Releases](https://github.com/paralino/paralino/releases).

Use this command to verify the signature of the APK:
```bash
apksigner verify -v --print-certs --min-sdk-version 29 ParalinoAndroidDirect.apk
```

**SHA-256** signing certificate hash:
```
7C:36:87:CA:81:BC:A2:0C:32:09:5E:CE:AD:18:29:09:DC:50:87:03:6A:37:F0:77:2B:2D:9E:5D:85:91:41:DC
```

## Modules & Architecture

The project is structured as a modular Kotlin Multiplatform repository to maximize code reuse across Android and iOS. Besides business logic, the vast majority of the UI is also shared between the two platforms by Compose Multiplatform.

* **`androidApp`**: Android-specific module containing platform-specific implementations and build definitions.
* **`iosApp`**: Xcode project containing a native iOS application based on Swift/SwiftUI and wrappers for Compose components.
* **`shared`**: The central library linking the common KMP core directly into both the Android app and the iOS framework.
* **`core-*`**: Shared core libraries containing general utilities, business logic, models, resources, UI components, etc.

## Building & Running

Before building Paralino locally, ensure you have the following IDEs installed on your system:

- **Android Studio** (Quail 2026.1.1 or newer)
- **Xcode** (26.5 or newer, required for iOS and running on macOS 26.5 or newer)

### Clone the Repository Recursively
Paralino utilizes several Git submodules, so clone the project recursively:

```bash
git clone --recursive https://github.com/paralino/paralino.git
```

### Running the Android Application
To build and install the application onto an active Android emulator or physical device, either tap on the **Run** button in Android Studio or run the following command in the terminal:

```bash
./gradlew :androidApp:installDirectReleaseLocal
```

The **directReleaseLocal** build type is already configured to use your local keystore and requires zero project setup or configuration in order to have an optimized, locally built, fully functional APK installed on your device. Besides using your local keystore, there is no difference between _directReleaseLocal_ and the officially distributed de-googled APK.

### iOS Application
You can also run the iOS application directly through Xcode, but certain features like push notifications and background location tracking will not work since those are only available on approved production builds.

## Contributing

Bug reports, feature ideas, and general feedback are very welcome.
You can help by opening issues, sharing thoughts on [GitHub Discussions](https://github.com/paralino/paralino/discussions), or using our [feedback portal](https://portal.paralino.com).

See [CONTRIBUTING](CONTRIBUTING.md) for details on how to report bugs, suggest enhancements, and get in touch.

Paralino Android and iOS apps are open-source for the purpose of providing trust and transparency into the inner workings of the project.
Considering that and due to a tightly planned [roadmap](https://portal.paralino.com/roadmap), external code contributions via pull requests are not enabled at this stage.

## License

This project is licensed under the **[GNU Affero General Public License v3 (AGPL-3.0)](https://www.gnu.org/licenses/agpl-3.0.html)**.

Google Play and the Google Play logo are trademarks of Google LLC. Apple, the Apple logo, and other Apple trademarks are trademarks of Apple Inc.
