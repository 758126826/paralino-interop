# Interop（互通）模块接入说明

> 状态：骨架代码，未编译、未真机验证（工具链未装）。本目录只新增文件，未改动任何现有文件。
> 全部功能为「互通确认模式」：对方授权、共享时常驻提示、随时停止、双方审计。
> 禁止静默/隐藏查看、禁止无障碍静默截屏、禁止绕过系统 MediaProjection 弹窗。

## 1. 文件清单

| 路径（相对 `interop/`） | 内容 |
|---|---|
| `model/ConsentModels.kt` | ConsentScope / ConsentRequest / ConsentGrant（isValidAt）/ InteropSession / AuditEntry / GrantVerifier |
| `signaling/InteropSignalingClient.kt` | 信令接口（回调式）、消息类型常量、SignalingEnvelope |
| `signaling/RelaySignalingClient.kt` | OkHttp WebSocket 实现骨架（/ws 房间） |
| `screen/ScreenShareService.kt` | mediaProjection 前台服务、常驻通知+停止、VirtualDisplay/ImageReader、单帧模式 |
| `screen/ScreenShareController.kt` | createScreenCaptureIntent 契约、每次会话重新授权 |
| `screen/SingleShotCapture.kt` | 单帧截屏（复用服务单帧模式，截完立即停） |
| `screen/ScreenFrameSink.kt` | 帧接口 + ScreenShareRuntime 注入点 |
| `album/AlbumAccessManager.kt` | Photo Picker、媒体权限检查、索引查询、缩略图 |
| `album/AlbumTransfer.kt` | InteropCipher 接口、64KB 分片、SHA-256、断点续传收发骨架 |
| `webrtc/WebRtcPeer.kt` | PeerConnection/ScreenPeer 抽象、IceServerConfig、占位实现（TODO） |
| `audit/AuditLog.kt` | AuditLog 接口、内存/文件 append-only 实现骨架 |
| `camera/` | 前置/后置摄像头：CameraShareController/Service、VideoSource 接口（第二阶段） |
| `audio/` | 麦克风：MicShareController/Service、AudioSource 接口、静音/回声消除/降噪开关（第二阶段） |
| `apps/` | 应用使用情况：UsageStatsManager 查询、权限引导（第二阶段） |
| `ui/` | Compose 界面：互通面板/确认弹窗/状态条/观看页/相册网格/应用情况页，见 ui/UI_INTEGRATION.md（第二阶段） |

## 2. 现有依赖核查（2026-12-14 只读核查）

来源：`gradle/libs.versions.toml` + `androidApp/build.gradle.kts`。
项目：minSdk 29 / targetSdk 37 / compileSdk 37（核查时值；交付时该文件已被并行改动为 36，非本任务所改），Kotlin 2.4.21，Koin 4.2.2，Compose。

已有、可直接用（无需新增）：

| 依赖 | 版本 | 本模块用途 |
|---|---|---|
| OkHttp（okhttp + bom） | 5.5.1 | RelaySignalingClient WebSocket |
| Ktor client core/logging | 3.6.0 | （备用；无 ktor-websockets，故信令用 OkHttp） |
| kotlinx-coroutines-core | 1.11.0 | SingleShotCapture 协程版、AlbumTransfer |
| kotlinx-serialization-json + serialization 插件 | 1.12.0 | 模型 @Serializable |
| activity-compose | 1.13.0 | PickVisualMedia / StartActivityForResult 契约 |
| appcompat | 1.8.0 | AppCompatActivity / Fragment 契约注册 |
| androidx.core（传递依赖，现有通知代码已用 NotificationCompat） | — | 通知、ContextCompat |
| Koin android/compose | 4.2.2 | 正式接入时做 DI（替代 ScreenShareRuntime 静态注入） |

需新增：

| 依赖 | 建议 | 说明 |
|---|---|---|
| `org.webrtc:google-webrtc` | 接入时取 Maven Central 最新稳定版并锁定 | 屏幕视频轨 + DataChannel；体积大、多 ABI .so，需评估 direct flavor 的 64 位 abiFilters 与 APK 体积；引入前 ScreenPeer 只有占位实现 |

不需要新增：图片加载库、权限库（accompanist-permissions 已有）、JSON 库。

## 3. AndroidManifest 改动（接入时手动改，本骨架未改）

现有 Manifest 已有：`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_LOCATION`、`POST_NOTIFICATIONS`、
定位权限；且用 `tools:node="remove"` 移除了 `READ_EXTERNAL_STORAGE`/`WRITE_EXTERNAL_STORAGE`（保持移除）。

需新增权限：

```xml
<!-- 屏幕共享前台服务类型权限，API 34+ 强制；低版本声明无害 -->
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION" />

<!-- 相册全量读（仅用户选择共享整个相册时运行时申请；Photo Picker 路径不需要） -->
<uses-permission android:name="android.permission.READ_MEDIA_IMAGES" />

<!-- API 34+ 部分授权：用户只选部分照片时系统授予，不要主动当作全量申请目标 -->
<uses-permission android:name="android.permission.READ_MEDIA_VISUAL_USER_SELECTED" />

<!-- 摄像头/麦克风（第二阶段，运行时申请；系统指示器不可隐藏） -->
<uses-permission android:name="android.permission.CAMERA" />
<uses-permission android:name="android.permission.RECORD_AUDIO" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_CAMERA" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MICROPHONE" />

<!-- 应用使用情况（特殊权限：声明后仍须用户在系统设置手动授予使用情况访问，
     代码只能跳转 Settings.ACTION_USAGE_ACCESS_SETTINGS 引导，不能代开） -->
<uses-permission android:name="android.permission.PACKAGE_USAGE_STATS"
    tools:ignore="ProtectedPermissions" />

<!-- 不要加回 READ_EXTERNAL_STORAGE；API 32 及以下走 Photo Picker。
     若将来确需兼容旧全量读，必须带 android:maxSdkVersion="32" 并重新评估隐私声明。 -->
```

需新增 Service 声明（放进主 Manifest 的 `<application>`）：

```xml
<service
    android:name=".interop.screen.ScreenShareService"
    android:enabled="true"
    android:exported="false"
    android:foregroundServiceType="mediaProjection" />
<service
    android:name=".interop.camera.CameraShareService"
    android:enabled="true"
    android:exported="false"
    android:foregroundServiceType="camera|microphone" />
<service
    android:name=".interop.audio.MicShareService"
    android:enabled="true"
    android:exported="false"
    android:foregroundServiceType="microphone" />
```

说明：

- `POST_NOTIFICATIONS` 已有；API 33+ 需运行时申请，否则常驻通知不显示——
  但前台服务通知在未授权时仍会出现在任务管理器/通知抽屉的 FGS 区域，
  产品上仍应申请该权限保证「常驻提示」真正可见，拒绝时应提示用户并可选择不开始共享。
- Google Play 上架时 mediaProjection FGS 需在 Play Console 申报用途并提供演示视频；
  READ_MEDIA_IMAGES 需通过照片/视频权限政策审核（Photo Picker 优先可降低审核风险）。
- 不要声明无障碍服务、不要申请 `SYSTEM_ALERT_WINDOW` 等与静默查看相关的权限。

## 4. UI 入口与时序

入口：在成员详情页（GroupDetail 相关界面）加「互通」区，四个按钮对应四个 ConsentScope，
文案必须明示对方会收到确认弹窗。对方一侧收到请求时弹应用内确认框（展示请求方、范围、理由），
同意/拒绝都记审计并回信令。

通用时序：

```
请求方                                    被请求方（资源所有者）
  │  consent.request(ConsentRequest)          │
  │ ────────────────────────────────────────▶ │ 弹窗展示理由 → 同意/拒绝
  │  consent.grant(ConsentGrant) / reject     │ 同意则签发短期票据
  │ ◀──────────────────────────────────────── │
  │  校验票据签名+有效期（GrantVerifier）       │
  │  session.start                            │
  │ ────────────────────────────────────────▶ │ 按 scope 启动对应模块（见下）
  │            … 会话进行中，双方常驻提示 …      │
  │  session.stop（任一方，随时）              │ 立即停止采集/传输
  │ ◀───────────────────────────────────────▶ │ 双方各记审计 STOPPED
```

各 scope 启动方式：

- `SCREEN_LIVE`：被共享方在应用内同意后，`ScreenShareController.launchScreenCaptureConsent()`
  拉系统弹窗 → 同意后启动 `ScreenShareService` → 帧经 `ScreenFrameSink` 进 WebRTC 视频轨 →
  offer/answer/ICE 经信令交换。停止：通知按钮 / 应用内按钮 / 对方 session.stop，任一触发都停。
- `SCREEN_CAPTURE`：同上走 `SingleShotCapture.capture()`，一帧 JPEG 加密后经
  `screen.capture.result`（小图）或 DataChannel/`/blob`（大图）回传，截完服务自停。
- `ALBUM_READ`：被查看方二选一——Photo Picker 选图（推荐）或授权整个相册；
  索引经 `album.index`（加密）发送，对方点选后 `album.request`，
  原图 64KB 分片经 DataChannel 或 `/blob` 传输（`album.chunk` 仅作控制/小分片通道时用）。
  查看方每次打开照片记审计 VIEWED。
- `LOCATION_SHARE`：复用既有位置共享，但必须走同一套请求/弹窗/审计，
  不能因为「本来就在共享位置」就跳过确认。

DI 接入：把 `ScreenShareRuntime` 静态注入换成 Koin module
（AuditLog、InteropSignalingClient、InteropCipher、GrantVerifier、ScreenPeer 工厂），
在 `di/KoinSetup.kt` 注册；本骨架为避免改现有文件暂用静态持有。

## 5. 与中继服务器接口对接表

中继只做转发与短期凭据下发，看不到明文（payload 必须端到端加密）。

| 接口 | 方法/协议 | 用途 | 客户端对应 |
|---|---|---|---|
| `/ws?room=<roomId>&device=<deviceId>` | WebSocket | 信令房间转发（线缆格式见下） | RelaySignalingClient |
| `/pair/create`、`/pair/redeem` | POST | 6 位配对码（10 分钟、单次使用），兑换后双方拿到对方 deviceId+公钥 | 接入时新增（用已有 Ktor/OkHttp） |
| `/grant/verify` | POST | 可选辅助校验：Ed25519 验签+时间窗+scope 白名单（本地执行端验签为主，服务器 valid 不能单独放行） | GrantVerifier 的远程实现 |
| `/blob/:id` | PUT/GET/DELETE | DataChannel 不可用时原图/截屏密文暂存（≤20MB、默认 24h 过期清理） | AlbumTransfer 的通道实现 |
| `/turn/config?deviceId=<id>` | GET | 下发 TURN iceServers（coturn REST 临时凭证） | TurnConfigResponse |
| `/health` | GET | 健康检查 | 部署自检 |

线缆信封（与 paralino-relay server.js 一致，RelaySignalingClient 内做映射）：
发送 `{"type":...,"to":<deviceId|null>,"payload":<加密后JSON字符串>,"timestamp":...}`，
服务器盖章 `from`/`room` 后转发；`to` 缺省/null/`"*"` 为房间广播，定向必须带 `to`。
服务器系统消息 `welcome/join/leave/error` 由客户端内部消化。
票据 scope 线缆名用 `ConsentScope.wireName`（album.read/screen.live/screen.capture/location.share/camera.front/camera.back/mic.live/apps.usage），
签名 canonical JSON 为固定键序 `{"issuer":...,"subject":...,"scope":...,"notBefore":...,"expiresAt":...,"nonce":...}`。

信令消息类型见 `InteropMessageType`：consent.request/grant/reject、session.start/stop、
webrtc.offer/answer/ice、album.index/request/chunk、screen.capture.request/result。

## 6. 真机测试清单

- [ ] Android 10（API 29）、13（33）、14（34）、15/16 各一台：系统弹窗、常驻通知、停止按钮。
- [ ] Android 14+：每次会话都重新弹窗；复用旧授权 Intent 应失败且不崩溃；
      先启动 FGS 再 getMediaProjection 的顺序无 SecurityException。
- [ ] 共享中：切后台、锁屏、来电、旋转屏幕、折叠屏展开——帧率/黑屏/崩溃情况。
- [ ] 停止路径：通知停止、应用内停止、对方 session.stop、系统界面停止、杀进程——
      每条都确认采集真正停止且审计有 STOPPED。
- [ ] 拒绝路径：应用内拒绝、系统弹窗拒绝——无任何帧/照片发出，审计有 REJECTED。
- [ ] 相册：Photo Picker 选图、API 34 部分授权、API 33 全量授权、拒绝权限——
      索引只含授权范围内照片。
- [ ] 传输：大图（>10MB）分片、断网重连断点续传、分片校验失败重传、整文件 SHA-256。
- [ ] 票据：过期票据、错 scope、错 subject、重放 nonce、伪造签名——全部拒绝。
- [ ] 通知权限被拒（API 33+）时共享提示的可见性与产品兜底文案。
- [ ] WebRTC 接入后：同网/跨网/NAT 后、TURN 兜底、弱网丢帧不阻塞采集线程。
- [ ] 摄像头：前置/后置分别授权、切换须目标朝向票据、系统指示器可见、拒绝 CAMERA 权限不启动。
- [ ] 麦克风：静音开关双方同步、回声消除/降噪不支持时不假装开启、拒绝 RECORD_AUDIO 不启动。
- [ ] 应用情况：未授予使用情况访问时只显示引导；授予后当前前台/最近使用与系统设置一致；
      权限被收回后立即结束会话且不返回缓存；后台列表文案为「最近用过（近似）」。
- [ ] UI：深浅色、拒绝/过期终态、共享中状态条常驻、停止按钮处处可用。

## 7. 未验证项与风险

- 未编译：工具链未装，以下均为静态自查结论，需首次编译时逐项确认——
  androidx.core/fragment 的传递依赖可见性、`getParcelableExtra(name, clazz)` API 33 签名、
  OkHttp 5.x WebSocket API、activity 1.13 PickMultipleVisualMedia 签名。
- WebRTC 未实现：`PlaceholderScreenPeer` 调用即抛 NotImplementedError；
  google-webrtc 版本、ABI、体积、与 direct flavor 的兼容性待接入时评估。
- 加密未实现：InteropCipher/GrantVerifier 只有接口，需接 parasodium 既有体系，
  密钥协商与设备身份绑定（防中间人换设备）是接入时的核心安全工作。
- 中继未对接：/pair、/grant/verify、/blob、/turn/config 的字段以服务端实现为准，
  本文件对接表为客户端预期，联调时对齐。
- ScreenShareRuntime 静态注入仅为骨架，正式版换 Koin，避免进程重建后回调丢失；
  进程被杀后共享不自动恢复（设计如此，恢复必须重新授权）。
- 审计文件为明文 JSON Lines 骨架，正式版应加密存储并做轮转；
  轮转/删除策略需产品确认，避免审计被悄悄清除。
- Play 政策：mediaProjection FGS 申报、READ_MEDIA_IMAGES 审核、目标 SDK 37 的
  后续行为变更（Android 16/17）需上架前复核。
