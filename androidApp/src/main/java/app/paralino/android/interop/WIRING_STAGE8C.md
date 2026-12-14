# 第八阶段 C 组：fork 版安卓接线落地（验证用，2026-12-14）

> 状态：代码已落地，未编译、未提交、未部署（云端编译由主会话触发）。
> 门禁不变：付费 ¥50、对方同意/一次同意常设授权、验证码屏蔽 fail-closed、
> 保存单独同意——本次接线不绕过、不弱化任何一项。

## 1. Manifest 对照表（androidApp/src/main/AndroidManifest.xml）

| 项 | 状态 | 说明 |
|---|---|---|
| CAMERA / RECORD_AUDIO | 新增 | 运行时申请，系统指示器不可隐藏 |
| FOREGROUND_SERVICE_CAMERA / MICROPHONE / MEDIA_PROJECTION | 新增 | API 34+ 类型权限 |
| PACKAGE_USAGE_STATS | 新增 | `tools:ignore="ProtectedPermissions"`；仍须用户在系统设置手动授予，代码只能引导 |
| USE_BIOMETRIC | 新增 | 普通权限；只调系统 BiometricPrompt，不采模板 |
| USE_FULL_SCREEN_INTENT | 新增 | Android 14+ 默认不授予，被拒降级高优先级通知；Play 须申报 |
| POST_NOTIFICATIONS | 已有 | 补注释：拒绝时常驻提示不可见，应提示并可不开始共享 |
| REQUEST_IGNORE_BATTERY_OPTIMIZATIONS | 已有（定位） | 不重复声明，注释说明互通唤醒复用同一权限做白名单引导 |
| READ_MEDIA_IMAGES / READ_MEDIA_VISUAL_USER_SELECTED | 新增（INTEGRATION 清单） | Photo Picker 不需要；全量读才运行时申请 |
| WAKE_LOCK | 新增（INTEGRATION 第四阶段清单） | 唤醒短时限时锁，非保活 |
| uses-feature camera/microphone required=false | 新增 | 无硬件设备仍可安装 |
| ScreenShareService | 新增 | `foregroundServiceType=mediaProjection`，exported=false |
| CameraShareService | 新增 | `camera\|microphone`，exported=false |
| MicShareService | 新增 | `microphone`，exported=false |
| WakeActionReceiver | 新增 | exported=false，无 intent-filter，只认本应用 PendingIntent |
| 确认界面 Activity | 未新增 | WakeNotificationPresenter 构造参数传 MainActivity 即可；MainActivity 处理 EXTRA_COMMAND_ID 并弹 IncomingConsentDialog 待接（见第 5 节） |
| READ/WRITE_EXTERNAL_STORAGE | 保持 remove | 不加回 |
| SYSTEM_ALERT_WINDOW / 无障碍 | 不声明 | 禁止静默查看相关权限 |

flavor manifest（direct/playStore）未改：互通为双渠道共用功能，
权限与服务放 main；direct 的 REQUEST_INSTALL_PACKAGES 等与互通无关。

## 2. UI 入口（最小侵入）

- `ui/groups/GroupDetailScreen.kt`：Scaffold 加 `bottomBar` 互通入口卡
  （`InteropEntryCard`，中文文案明示「对方同意后才能查看 · 屏幕/摄像头 ¥50」），
  不改 GroupDetailScreenCore（core-ui）内部结构。
- `ui/navigation/AppScreen.kt`：新增 `MainHome.InteropPanel(groupId)` NavKey。
- `ui/navigation/MainNavHost.kt`：新增 entry → `InteropPanelHostScreen`。
- `interop/ui/InteropPanelHostScreen.kt`（新）：复用 GroupDetailViewModel
  列出非自己成员 → 选成员进既有 `InteropPanelScreen`；
  `paidFeaturesUnlocked=false`，付费四项锁 + ¥50 角标保留，
  点击付费项/免费项只弹门禁说明，不发送请求、不产生访问。
  真实发起（PaywallGate → consent.request → 对方弹窗/常设授权 → 系统弹窗）
  待信令/权益接线后替换说明弹窗。

## 3. WebRTC 接入

选型：`org.webrtc:google-webrtc` 已不在 Maven Central（末版 1.0.32006，
JCenter 关闭后不可解析），改用维护中的预编译线
`io.github.webrtc-sdk:android:150.7871.10`（Maven Central 现有版本线，
BSD-3-Clause，包名仍 `org.webrtc.*`）。已加依赖：
gradle/libs.versions.toml（webrtcAndroid）+ androidApp implementation +
proguard keep 兜底。体积大、多 ABI .so：direct 已限 arm64-v8a/x86_64，
playStore 靠 AAB 按 ABI 分包；APK 体积增量待云端编译后实测。

实现：`interop/webrtc/WebRtcPeerImpl.kt`（新）
- `WebRtcPeerConnectionFactory`：EglBase、硬编解码工厂、JavaAudioDeviceModule
  （硬件回声消除/降噪）、`createPeer(maskingHook, …)`、`runtimeMaskingHook()`
  从 ScreenShareRuntime 组装打码 hook。
- `WebRtcScreenPeer : ScreenPeer`：Unified Plan、MAXBUNDLE、TURN iceServers
  注入、DataChannel（可靠有序，文件分片）、offer/answer/ICE、
  远端轨 `remoteVideoSink` 注入点、close 全释放。
- 屏幕：`addScreenVideoTrack`（isScreencast）+ `onFrame(Image)` →
  Bitmap → 打码 hook（编码前）→ I420 → VideoSource。hook 未注入时
  supportsMasking=false 且 onFrame 直接丢帧（双重 fail-closed）。
  帧转换骨架以正确性优先（NV21+JPEG 中转、逐像素 ARGB→I420），
  帧率/功耗待真机实测后优化，语义不得改变。
- 摄像头：`addCameraVideoTrack(facing,…)` Camera2Capturer 直连，
  `switchCamera`（目标朝向票据由上层先校验）；不走屏蔽管线。
- 麦克风：`addMicrophoneTrack` + `setMicrophoneMuted`（静音状态信令同步归上层）。
- 信令：`WebRtcSignalingBridge` SDP/ICE ↔ relay WebSocket
  （webrtc.offer/answer/ice），payload 加密注入点 `encryptPayload`
  正式版必须接端到端加密，明文透传仅限本地联调。
- TURN：`TurnConfigClient.fetch(relayBaseUrl, deviceId, authToken)`
  GET /turn/config，解析 iceServers（urls 数组/字符串两种形态）+ expiresAt；
  临时凭据过期前重拉，长期密码不进客户端。relayBaseUrl 正式版必须 https。
- 加密：DTLS-SRTP / DataChannel DTLS 为默认，不关闭任何加密选项；
  ICE 默认 ALL（直连优先、TURN 兜底），`relayOnly=true` 可只走 TURN 隐藏 IP。

## 4. OCR 接入

- 依赖：`com.google.mlkit:text-recognition-chinese:16.0.1`（捆绑模型，
  约数 MB/ABI，离线、无 GMS 依赖，direct 去谷歌版可用；中文模型含拉丁/数字，
  不再叠加拉丁模型）。已加 libs.versions + androidApp + proguard keep。
- 实现：`interop/masking/MlKitOcrEngine.kt`（新）实现既有 `OcrEngine`：
  ChineseTextRecognizerOptions、InputImage.fromBitmap、Task 协程桥接、
  行级 OcrTextBlock + MaskRect.fromPixels 归一化。
- fail-closed 保持：引擎异常/输入无效/敏感行无有效矩形 → 抛
  OcrUnavailableException 整帧屏蔽；空列表只表示识别成功且无文字；
  识别文本不落盘、不进日志/审计。超时由 DefaultMaskingGate 控制。

## 5. 未完成 / 下一步（接线剩余）

1. 云端编译验证（主会话触发）：重点看 WebRTC/ML Kit AAR 与 AGP 9.5 /
   compileSdk 37 / targetSdk 37 的 manifest merger、namespace、16KB 页对齐。
2. DI（Koin）：注册 WebRtcPeerConnectionFactory、MlKitOcrEngine →
   DefaultMaskingGate、PaywallGate/EntitlementStore、信令客户端；
   ScreenShareRuntime 静态注入换 Koin（gate/settings/foreground provider）。
3. 面板发起流程：替换宿主说明弹窗为 PaywallGate → RequestConsentBottomSheet
   → consent.request；ACTIVE 进 ViewerScreen（remoteVideoSink 接
   SurfaceViewRenderer）；全局 SharingStatusBar + IncomingConsentDialog 宿主。
4. MainActivity 处理 Wake EXTRA_COMMAND_ID → 确认弹窗；
   推送入口（UnifiedPush/FCM）接 WakeCommandClient 拉命令。
5. relay https + /turn/config、/pair、/license/redeem、/claim/submit 联调；
   信令 payload 端到端加密注入。
6. 真机清单：见 INTEGRATION.md 第 7 节及各阶段新增清单
   （系统弹窗、常驻小字通知、验证码打码、付费锁、常设授权、唤醒确认）。

## 6. 编译风险点（静态标注）

- WebRTC M150 API 签名：PeerConnection.Observer 方法集（onConnectionChange 等）、
  IceServer.builder(List)、Camera2Capturer/CameraEventsHandler、
  JavaI420Buffer 字段、DataChannel.Observer——按上游当前 API 写，
  首次编译逐项核对，签名漂移只改本文件。
- ML Kit 16.0.1 与 AGP 9.5/compileSdk 37 兼容性、consumer proguard、
  play-services-tasks 传递依赖与现有 Firebase 依赖的版本对齐。
- 两 AAR 体积与 direct 64 位 abiFilters、playStore AAB 分包；
  16KB page size 对齐（targetSdk 37 / Android 16+ 要求）待编译产物检查。
- InteropPanelHostScreen 复用 GroupDetailViewModel：koinViewModel 参数注入
  与群组详情同实例策略、Payload 分支、Material2 AlertDialog 签名。
- Manifest：foregroundServiceType 组合 camera|microphone 在 API 29/30
  旧设备上的 lint/安装兼容（类型权限低版本声明无害，服务类型自 API 29 起）。
