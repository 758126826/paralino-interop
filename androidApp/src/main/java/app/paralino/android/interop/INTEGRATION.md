# Interop（互通）模块接入说明

> 状态：骨架代码，未编译、未真机验证（工具链未装）。本目录只新增文件，未改动任何现有文件。
> 全部功能为「互通确认模式」：对方授权、共享时常驻提示、随时停止、双方审计。
> 禁止静默/隐藏查看、禁止无障碍静默截屏、禁止绕过系统 MediaProjection 弹窗。
> 保存铁律（第三阶段）：查看内容（定位/相册/屏幕/录像/录音）保存到请求方手机
> 保存库（vault）必须事先申请、对方在确认弹窗看到明示文案「对方可将本次内容
> 保存到其手机中随时查看」并单独同意保存才可保存；可拒绝保存但同意查看，
> 未同意保存只看不存；禁止静默录制/保存；保存记录双方审计可见。

## 1. 文件清单

| 路径（相对 `interop/`） | 内容 |
|---|---|
| `model/ConsentModels.kt` | ConsentScope（含 VAULT_SAVE）/ ConsentRequest（saveRequested）/ ConsentGrant（saveAllowed，isValidAt）/ InteropSession / AuditEntry（VAULT_SAVED/VIEWED/DELETED/EXPORTED）/ GrantVerifier |
| `signaling/InteropSignalingClient.kt` | 信令接口（回调式）、消息类型常量、SignalingEnvelope |
| `signaling/RelaySignalingClient.kt` | OkHttp WebSocket 实现骨架（/ws 房间） |
| `screen/ScreenShareService.kt` | mediaProjection 前台服务、常驻通知+停止、VirtualDisplay/ImageReader、单帧模式 |
| `screen/ScreenShareController.kt` | createScreenCaptureIntent 契约、每次会话重新授权 |
| `screen/SingleShotCapture.kt` | 单帧截屏（复用服务单帧模式，截完立即停） |
| `screen/ScreenFrameSink.kt` | 帧接口 + ScreenShareRuntime 注入点 |
| `screen/ScreenMasking.kt` | 屏蔽接入：前台包名提供者、实时帧打码挂钩/节流策略、截屏打码（第五阶段 B 组） |
| `notification/CompactShareNotification.kt` | 共享常驻通知紧凑小字 helper，三服务共用（第五阶段 B 组） |
| `album/AlbumAccessManager.kt` | Photo Picker、媒体权限检查、索引查询、缩略图 |
| `album/AlbumTransfer.kt` | InteropCipher 接口、64KB 分片、SHA-256、断点续传收发骨架 |
| `webrtc/WebRtcPeer.kt` | PeerConnection/ScreenPeer 抽象、IceServerConfig、占位实现（TODO） |
| `audit/AuditLog.kt` | AuditLog 接口、内存/文件 append-only 实现骨架 |
| `camera/` | 前置/后置摄像头：CameraShareController/Service、VideoSource 接口（第二阶段） |
| `audio/` | 麦克风：MicShareController/Service、AudioSource 接口、静音/回声消除/降噪开关（第二阶段） |
| `apps/` | 应用使用情况：UsageStatsManager 查询、权限引导（第二阶段） |
| `ui/` | Compose 界面：互通面板/确认弹窗（含申请保存/同意保存独立开关、保存结果明示）/状态条/观看页/相册网格/应用情况页，见 ui/UI_INTEGRATION.md（第二阶段） |
| `vault/` | 保存库：VaultModels（VaultItem/RetentionPolicy）/ VaultRepository + FileVaultRepository（加密落盘、保留清理、审计）/ VaultCrypto（KeystoreVaultCrypto）/ VaultAppLock（应用锁）/ VaultRecorder（SessionRecorder）/ VaultExporter（导出）（第三阶段） |
| `ui/vault/` | 保存库界面：VaultHomeScreen / VaultUiCommon（第三阶段） |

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
- 保存库（vault）无新增敏感权限：内容只存应用私有目录（加密，见第 6 节），
  不写公共相册/下载目录，不申请 `WRITE_EXTERNAL_STORAGE`/`MANAGE_EXTERNAL_STORAGE`；
  导出走系统分享（`ACTION_SEND` + FileProvider 临时 URI 授权），不需要存储权限。
  应用锁若用生物识别，`USE_BIOMETRIC` 为普通权限（normal），仍须在 Manifest 声明并说明用途。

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

保存同意时序（第三阶段，在通用时序上叠加，不替代任何一步）：

```
请求方                                    被请求方（资源所有者）
  │  发起弹窗「申请保存到我的手机」开关        │
  │  （默认关；开才置 saveRequested=true）     │
  │  consent.request(saveRequested)           │
  │ ────────────────────────────────────────▶ │ 弹窗明示「对方可将本次内容保存到
  │                                           │ 其手机中随时查看」+ 独立保存开关
  │                                           │ （默认关，可只同意查看）
  │  consent.grant(saveAllowed) / reject      │ 同意查看才签票据；saveAllowed
  │ ◀──────────────────────────────────────── │ 只在保存开关打开时为 true
  │  验签（含 saveAllowed canonical）          │
  │  结果弹窗明示保存是否获准                  │
  │  会话中保存入口仅 saveAllowed=true 时可用   │ 保存事件经信令同步，双方记
  │  保存 → vault 加密入库存                   │ 审计 VAULT_SAVED
```

铁律细则：

- `saveRequested=false` 不得签发 `saveAllowed=true` 票据；会话中途想保存
  必须停止并重新发起带申请的请求，不得悄悄开启录制/保存。
- `saveAllowed=false`（含旧票据缺省）的会话，任何保存入口（录制开关、
  截帧存库、相册原图存库、定位轨迹存库、录音存库）必须禁用或拒绝，
  并在 UI 明示「对方未同意保存，只看不存」；录制类入口在启动录制前和
  入库存时各复核一次票据（防会话中途票据过期/被收回后仍落盘）。
- 同意查看与同意保存是两个独立决定：保存开关默认关，同意按钮文案随开关
  显示「同意查看」/「同意查看并保存」；点弹窗外/返回键绝不等于同意任一项。
- 保存、查看保存库、删除、导出分别记审计 `VAULT_SAVED` / `VAULT_VIEWED` /
  `VAULT_DELETED` / `VAULT_EXPORTED`，保存方本地一份并同步被查看方一份，
  双方可见；审计 detail 只写条目类型/来源，不写内容本身。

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
票据 scope 线缆名用 `ConsentScope.wireName`（album.read/screen.live/screen.capture/location.share/camera.front/camera.back/mic.live/apps.usage/vault.save），
签名 canonical JSON 为固定键序 `{"issuer":...,"subject":...,"scope":...,"notBefore":...,"expiresAt":...,"nonce":...}`。
第三阶段起 `saveAllowed`（布尔）纳入签名 canonical，键序在 `nonce` 之后：
`{...,"nonce":...,"saveAllowed":true|false}`。兼容旧票据的约定（安卓与中继
server.js `canonicalTicket` 必须一致）：仅当票据显式带 `saveAllowed` 字段时
才把它纳入 canonical；缺省按 `false`（只看不存）且 canonical 字节与旧版
完全相同，旧签名仍可验。新签发一律显式带 `saveAllowed`（true/false 都带），
序列化发往中继/对方时不得省略默认值——这样事后增删/篡改该字段都会验签失败，
「只看不存」票据无法被升级成可保存。`saveAllowed` 非布尔（如字符串 `"true"`）
中继直接判无效。安卓本地执行端验签同样执行此约定，不能只靠中继 `/grant/verify`。

信令消息类型见 `InteropMessageType`：consent.request/grant/reject、session.start/stop、
webrtc.offer/answer/ice、album.index/request/chunk、screen.capture.request/result。

## 6. 保存库（vault）接线

模块：`interop/vault/`（数据层）+ `interop/ui/vault/`（界面），入口建议见
ui/UI_INTEGRATION.md。接线要点：

- **保存门禁**：所有保存路径（ViewerScreen 录制开关、截帧、相册存库、
  定位/录音存库）启动前核对当前会话票据 `saveAllowed=true` 且未过期；
  `VaultRepository.save()` 入库存时再强制复核条目的 saveAllowed 标记，
  双重把关。`saveAllowed=false` 时入口禁用并明示只看不存（见第 4 节时序）。
- **加密落盘**：内容文件经 `VaultCrypto`（`KeystoreVaultCrypto`，Android
  Keystore 持有密钥）加密后存应用私有目录 `files/vault/files/<id>.bin`，
  索引 `index.json` 只存元数据（来源成员、类型、时间、保留期限），不存明文内容；
  缩略图同样加密。密钥不绑用户认证（应用锁是访问门禁、不是加密层，两者不互相替代）。
  卸载应用即删除保存库；云备份须排除 vault 目录（`dataExtractionRules`/
  `fullBackupContent`），避免保存内容被系统备份带出设备——接入时确认现有规则。
- **应用锁**：`VaultAppLock` 控制打开保存库前的验证（PIN/生物识别由接入层实现）；
  锁定时保存库界面不可见、条目不可打开；切后台/超时自动上锁。应用锁关闭时
  仍有文件加密兜底，但界面应提示开启。
- **保留策略**：`RetentionPolicy` 定义保留天数/容量上限，过期条目在打开
  保存库与写入新条目时清理（记 `VAULT_DELETED`，detail 注明过期清理）；
  支持单条删除、按人清空、按类型清空，删除须二次确认并同步审计给对方。
- **导出**：`VaultExporter` 解密后经系统分享（`ACTION_SEND` + FileProvider
  临时 URI）导出，导出前二次确认弹窗明示「导出后内容离开保存库加密保护」，
  记 `VAULT_EXPORTED` 并同步审计；临时明文文件分享后立即删除，不落公共目录。
- **审计同步**：保存/查看/删除/导出事件经信令同步被查看方，双方审计可见；
  对方离线时本地排队、上线补发，不得因同步失败而跳过本地审计。
- **权限**：无新增敏感权限（见第 3 节）；录制复用会话已授予的
  MediaProjection/摄像头/麦克风授权，不因保存另开采集通道——保存的是
  已获准查看的同一路内容，禁止为保存单独静默采集。
- **DI**：Koin 注册 `VaultRepository`（FileVaultRepository）、`VaultCrypto`
  （KeystoreVaultCrypto）、`VaultAppLock`、`VaultExporter`（FileVaultExporter）、
  各 `SessionRecorder` 实现；占位录制器（Placeholder*Recorder）接入真实
  MediaRecorder/MediaProjection 录制后替换。

## 7. 真机测试清单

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
- [ ] 保存同意：申请保存且对方打开保存开关同意——可保存、结果弹窗明示已获准、
      保存库可见条目、双方审计有 VAULT_SAVED。
- [ ] 拒绝保存只看不存：对方只同意查看（保存开关关）——查看正常、所有保存/
      录制入口禁用或拒绝并明示、保存库无新条目；未申请保存时同样只看不存。
- [ ] 保存票据：篡改 saveAllowed、给旧票据注入 saveAllowed=true、过期票据
      保存、会话中途票据过期后落盘——全部拒绝。
- [ ] 保存库：单条删除、按人清空、按类型清空（二次确认）、过期清理自动删、
      删除后文件与缩略图都不可恢复、双方审计有 VAULT_DELETED。
- [ ] 应用锁：开启后打开保存库须验证、切后台/超时自动上锁、锁定时条目不可见；
      关闭应用锁有风险提示。Keystore 密钥在锁屏/重启后仍可解密已存条目。
- [ ] 导出：二次确认明示离开加密保护、走系统分享、取消导出无文件产生、
      导出后临时明文删除、双方审计有 VAULT_EXPORTED。
- [ ] 保存内容类型各一：定位、相册、屏幕录像、摄像头录像、录音保存后
      在保存库可随时查看（VAULT_VIEWED 审计），大文件不卡死、容量上限生效。

## 8. 未验证项与风险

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
- 保存库未验证：vault/ 与 ui/vault/ 为第三阶段并行新增，未编译、未真机；
  Keystore 加密、应用锁、保留清理、导出分享、录制器真实实现均待联调；
  审计同步信令消息类型（vault.* 事件）待与信令层对齐后补入 InteropMessageType。
  中继侧 vault.save 白名单 + saveAllowed canonical 兼容已由 smoke 覆盖
  （见 paralino-relay README），安卓侧签名/验签实现须按同一约定落地。

---

## 第四阶段：应用锁 + 服务器唤醒/低功耗后台（2026-12-14）

新增目录：`applock/`（核心）、`wake/`（唤醒协议）、`ui/applock/`（UI）。
细节见各目录 APPLOCK.md / WAKE.md / APPLOCK_UI_INTEGRATION.md，本节只记接线要点。

### 应用锁

- 三种解锁：自定义密码/PIN、手势图案（3x3）、系统生物识别（人脸/指纹）。
  生物识别只调框架 `android.hardware.biometrics.BiometricPrompt`，系统只回成功/失败，
  拿不到人脸/指纹数据，禁止自采生物特征模板；允许设备凭据（锁屏密码）兜底。
  API 29 无法强制强生物识别（`setAllowedAuthenticators` 为 API 30+），接入时产品抉择。
- 密码/图案存盐 + PBKDF2WithHmacSHA256 600,000 次慢哈希（algo 字段预留迁移 Argon2），
  轨迹明文不落盘；连续失败阶梯锁定（5 次起 30s 翻倍至 15 分钟），锁定状态持久化。
- 保存写入与查看解锁分离：`interop_vault_key` 不绑生物识别，已同意会话在锁定期间
  照常后台保存；应用锁只门禁查看/导出/删除/改设置。禁止在保存路径加 isUnlocked 检查。
  严格模式（DEK 双包裹）为可选骨架，启用代价见 applock/APPLOCK.md。
- 自动上锁：立即/1 分钟/5 分钟/手动（核心）；UI 侧四档含 30 分钟，接入映射时对齐。
  导出/删除二次验证带 60 秒新鲜度窗口。进程重启默认锁定。
- 待补 Manifest：`USE_BIOMETRIC`（普通权限，当前缺失）；两个 applock prefs 文件
  排除出备份/迁移规则。保存库设置卡原「应用锁」单开关与新设置卡总开关只保留一处。

### 服务器唤醒 / 低功耗

- 平时无常驻轮询、无保活黑科技（双进程/无障碍/悬浮窗保活全禁）；只有原有推送通道
  （direct 版 UnifiedPush/WebSocket、playStore 版 FCM，复用既有入口不另起注册）
  + 可选原有定位前台服务。命令到达才短时唤醒，超时释放 WakeLock 回睡。
- 中继新增命令队列：`POST /command`、`GET /command?device=`、
  `POST /command/:id/receipt`、`GET /command/:id`。载荷端到端加密不透明，
  推送只带 commandId+typeHint 最小提示，唤醒后向服务器拉取；TTL≤10 分钟、
  nonce 去重、每设备上限+限速、回执状态机合法迁移校验。smoke 49/49 全过。
  推送触发为接口钩子（WS 在线直达 / WAKE_PUSH_WEBHOOK_URL），未配真实凭据时
  响应 pushTriggered:false 仅暂存。
- 唤醒只弹确认，绝不静默开摄像头/麦克风/屏幕：全屏意图通知
  （`USE_FULL_SCREEN_INTENT`，Android 14+ 默认仅来电/闹钟类授予，被拒降级
  高优先级通知为常态路径）+「查看并确认」/「拒绝」，通知文案不泄露请求者与范围；
  对方同意后才走既有确认→系统弹窗→前台服务流程，满足 Android 14+ 后台启动限制。
- 真实边界：强行停止后任何推送唤不醒；厂商杀后台/Doze/Standby 可延迟至命令过期
  （回执 EXPIRED，需重新发起）；FCM 高优先级有配额会被降级。电池优化白名单
  引导页已做（三星优先），需用户手动设置，不设置可能收不到唤醒。
- 待补 Manifest：`USE_FULL_SCREEN_INTENT`、`WAKE_LOCK`、WakeActionReceiver、
  确认界面 Activity；`POST_NOTIFICATIONS` 与 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`
  按现有权限流程，Play 政策申报（全屏意图/电池优化豁免）上架前处理。
- 中继 /command 与既有端点一样暂无设备鉴权（上限+限速+短 TTL 缓解），
  上线前加短期令牌鉴权，客户端已预留 Authorization 头；命令队列内存态，
  重启丢未完成命令。

### 真机清单（第四阶段新增）

- 三种解锁各自设置/修改/验证；错误 5 次锁定与倒计时；杀进程后锁定状态保持；
  切后台按策略上锁；导出/删除二次验证；锁定期间已同意会话后台保存照常落盘。
- 杀后台（非强行停止）后推送唤醒弹确认；拒绝/超时回执正确；Doze 下命令过期；
  全屏意图被拒时降级通知；功耗观察：`adb shell dumpsys batterystats` +
  `dumpsys power` 对比开/关唤醒的唤醒锁与耗电。

### 常设授权（一次同意、长期有效）

- 配对/添加设备时主人一次性设置：八功能逐项开关、是否允许保存、有效期
  （30 天/90 天/长期直至撤销）、可选时间段（含跨夜）。只能主人本机
  设置/修改/撤销，远程命令不得创建或扩大授权。
- 覆盖范围内命令不再弹我方确认窗，直接执行；保留共享中常驻通知+状态条
  （“XX 正在查看你的屏幕，点击停止”）、每次执行双方审计、一键停止当前会话、
  一键撤销、到期自动失效+续期提醒（到期前 7 天/1 天/当天，只提醒主人）。
  超出范围（未开功能/未同意保存/已过期/不在时间段/已撤销）才弹确认窗。
- 系统硬弹窗无法免除：屏幕共享/截屏 MediaProjection 每次会话必弹（安卓规则）；
  摄像头/麦克风/相册/定位/使用情况访问首次授予后不再弹（可被系统设置撤掉）。
  常设授权只免我方确认窗，不与系统弹窗叠加重复。
- 模型：standing/StandingGrant（版本递增防回放、墓碑防撤销后复活、fail-closed）；
  常设授权是长期策略，ConsentGrant 是单次会话票据，自动执行时签发 30 分钟
  短期票据（saveAllowed 取交集、不过授权到期与时间段结束）。
  服务器 /standing/verify、/standing/revoke、/standing/status 仅辅助验签与
  撤销登记，执行决策永远在被控手机本地，服务器不替代主人授权。
- UI：ui/standing/ 设置页（配对流程）、管理页（查看/修改/续期/撤销）、编辑页。

---

## 第五阶段：敏感内容屏蔽接入 + 通知紧凑小字（2026-12-14，B 组）

分工：A 组 `masking/`（MaskingGate/OCR/敏感 App/设置存储）、B 组接入点 +
通知、C 组 `ui/masking/` 设置界面。本节只记 B 组接入与验收。

### 屏蔽铁律与 fail-closed 决策

- 屏蔽在被看手机源头：原文 Bitmap 不传输、不保存、不进日志、不进审计 detail；
  审计只记事件类型与打码区域数（A 组 MaskingAuditEvents）。
- MaskingGate 可空注入。未注入且屏蔽启用（默认）时 fail-closed，二选一取
  「拒绝」：截屏失败报错不发送、实时帧丢弃、录制帧丢弃、相册保存抛错拒绝。
  不采用「整屏占位发送」兜底未注入场景——占位图应由 gate 在判定
  WholeFrame 时生成；gate 缺失说明屏蔽链路没接通，必须暴露为错误，
  不能用占位图掩盖接线缺失。
- 唯一放行原文的路径是主人自己关闭屏蔽（enabled=false；相册另有
  maskAlbumOnSave 开关）。关闭须二次确认 + 审计（C 组 UI + A 组
  MaskingSettingsPolicy/MaskingAuditEvents）。`failClosed=false` 不打开发送/
  保存路径，只影响 gate 内部对 OCR 不确定区域的处理（A 组定义）。
- 设置 provider 未注入时按 MaskingSettings 默认值（启用、fail-closed），
  不因设置没接上就默认关闭。接线：`{ maskingSettingsStore.load() }`。

### 屏蔽时序

截屏（SCREENSHOT）：

```
对方请求 → 本机弹窗同意 → 系统 MediaProjection 弹窗同意
  → ScreenShareService 取一帧 → 立即停 projection（不持续采集）
  → 取前台包名（UsageStats 推断；无权限=null，降级纯 OCR）
  → MaskingGate.process(bitmap, SCREENSHOT, foregroundPackage)（超时 15s）
      ├─ Pass/Regions → 打码后 Bitmap 编码 JPEG → 加密回传 → 双方审计
      ├─ WholeFrame   → 占位图编码回传（对方看到「已屏蔽」）
      └─ gate 未注入/抛错/超时 → 截屏失败报错，不发送任何画面
  → 原文与打码图编码后立即 recycle
```

实时屏幕（SCREEN_LIVE）：帧接收端（WebRTC 适配层）实现打码挂钩
`LiveFrameMaskingHook` 并声明 `ScreenFrameSink.supportsMasking=true`；
节流策略 `LiveMaskingPolicy`：OCR 判断至多每 500ms 一次、区间复用、
前台包名变化立即重判、切敏感 App 立即整帧、判断超时（1s）/失败整帧
占位或丢帧、不阻塞采集线程。Service 侧门禁：屏蔽启用而 gate 未注入或
接收端未声明 supportsMasking → 逐帧丢弃 + `onMaskingUnavailable` 回调
一次（状态条提示「屏蔽不可用，画面已暂停」），原文帧不进视频轨。
已知残余风险：区间复用窗口内新出现的敏感内容最长暴露一个 OCR 周期。

屏幕录制（SCREEN_RECORD）：真实编码管线每帧进编码器前调
`vault/maskScreenRecordingFrame()`；返回 null 丢帧，连续丢帧暂停并提示；
敏感/不确定录占位图保持时间轴。`ScreenRecorder.maskingGate` 注入点已加
（默认 null，占位实现不受影响）。保存库 `FileVaultRepository.save()` 接收
已编码 opaque 字节、无法在该层打码，故不改保存路径——打码必须在编码前，
缩略图同理（生成方先打码再编码传入）。

相册保存（ALBUM_SAVE）：`album/AlbumSaveMasker.maskForSave/maskBytesForSave`
在存入保存库前打码，受 enabled + maskAlbumOnSave 双开关控制（默认都开）；
gate 未注入/解码失败/打码失败抛错拒绝保存。字节版重编码 JPEG 并剥离
EXIF；PNG→JPEG、动图丢帧须在保存 UI 明示。相册索引/缩略图/原图传输是
授权范围内实时查看，不在此打码；保存是落盘留存，单独开关默认开。

前台包名：`screen/UsageStatsForegroundPackageProvider` 复用
apps/AppUsageProvider 的 UsageStats queryEvents 推断法。未直接调用
`AppUsageProvider.currentForegroundApp()` 的原因：该接口是 APPS_USAGE
会话内的对外查询（无会话失败、每次记审计 VIEWED），截屏/共享会话通常
无此会话。包名只在本机做屏蔽决策，不发送、不记日志；无使用情况访问
权限返回 null 降级 OCR。后续建议 apps 组提供无会话/无审计的轻量查询，
届时删除本类并经 `ScreenShareRuntime.foregroundPackageProvider` 注入。
注入点：SingleShotCapture / ScreenShareController 构造参数
（maskingGate / maskingSettingsProvider / foregroundPackageProvider，
只覆盖非空值）或直接赋值 ScreenShareRuntime；正式版换 Koin。

摄像头画面不走屏蔽管线（物理世界 OCR 不可靠，见 A 组 MaskingModels
注释）；麦克风无画面。两者靠同意弹窗 + 常驻通知 + 随时停止。

### 通知紧凑小字样式

三共享服务共用 `notification/CompactShareNotification`（选独立
notification/ 包而非 screen/，避免 camera/audio 反向依赖 screen 包）：

- 一行小标题：「屏幕共享中 · 点击停止」「摄像头共享中 · 点击停止」
  「麦克风共享中 · 点击停止」（单帧截屏为「屏幕截取中 · 点击停止」）；
  状态细节只放 subText 单行（前置摄像头 · 含麦克风 / 已静音 / 截取一帧）。
- 无 contentText、无大图标、无展开样式（禁止 BigText/BigPicture/Inbox）；
  setShowWhen(false)、setOnlyAlertOnce(true)；文案不写对方 deviceId/昵称。
- 渠道 IMPORTANCE_LOW（API 25 以下 PRIORITY_LOW）：常驻通知栏、状态栏
  图标可见、无声音/振动/横幅。不用 IMPORTANCE_MIN（会被折叠隐藏，
  等于绕过前台服务通知要求），不用 DEFAULT/HIGH（声音/heads-up 打扰）。
  ongoing 不可划掉，「停止」action 始终保留；VISIBILITY_PUBLIC 保证锁屏
  也能看能停（文案为通用状态，无隐私泄露）。切换朝向/静音 action 保留。
- 渠道迁移：程序不能降低已创建渠道的 importance，旧 HIGH 渠道沿用同 ID
  紧凑化对老用户不生效。故三服务改用 `interop_*_share_v2` 渠道并在
  ensureChannel 时删除旧渠道；代价是用户旧渠道自定义设置被重置一次。
- 唤醒确认通知（wake/WakeNotificationPresenter）只缩短文案
  （「互通请求 · 待确认」/「点开确认或拒绝」）+ setShowWhen(false)；
  它不是常驻提示，保留 IMPORTANCE_HIGH、heads-up/全屏意图与
  「查看并确认/拒绝」醒目操作，不弱化到看不见。

### 真机清单（第五阶段新增）

- [ ] 短信验证码截屏：被看手机打开含验证码的短信（用测试验证码），对方
      请求截屏——回传图验证码区域已打码，其余内容可见；审计有打码记录，
      detail 无验证码原文。
- [ ] 银行 App 整屏：被看手机停在银行/支付 App（或敏感名单内 App），
      截屏与实时共享均整屏占位，原文一像素不出手机；切回普通 App 后
      恢复正常画面（实时路径一个 OCR 周期内）。
- [ ] 通知栏验证码：共享中下拉通知栏/验证码横幅弹出——验证码区域打码；
      实时路径记录暴露时长（应 ≤ 一个 OCR 节流周期 + 判断耗时）。
- [ ] OCR 失败 fail-closed：模拟 OCR 不可用（关 ocrEnabled 或注入失败
      gate）——截屏报错不发送 / 实时整帧占位或暂停 / 录制丢帧提示 /
      相册保存拒绝；任何路径不出现未打码画面。
- [ ] MaskingGate 未注入：不注入 gate 启动截屏/共享/录制/相册保存——
      全部按上条 fail-closed，状态条有「屏蔽不可用」提示，不静默放行。
- [ ] 关闭屏蔽二次确认 + 审计：设置里关 enabled（及 maskAlbumOnSave、
      failClosed 等弱化项）——弹二次确认、审计有 SETTINGS_WEAKENED；
      关闭后截屏为原文（主人明确决定）；重新打开审计有
      SETTINGS_STRENGTHENED。
- [ ] 相册保存打码：保存含验证码/银行卡号的相册图进保存库——库内为
      打码版、EXIF 已剥离；关 maskAlbumOnSave 后保存为原图且 UI 明示；
      gate 未注入时保存被拒绝、无新条目。
- [ ] 通知小字与停止可点：三服务通知均为一行小字、无展开、无声音横幅；
      通知栏与锁屏均可见，「停止」可点且立即停采集；切换朝向/静音
      action 正常；老版本升级后旧 HIGH 渠道被 v2 LOW 渠道替换。
- [ ] 唤醒通知：文案紧凑但 heads-up/全屏确认仍醒目，「查看并确认/拒绝」
      可点；锁屏不泄露请求者与范围。
- [ ] FLAG_SECURE 空白帧：被看手机打开 FLAG_SECURE 页面（银行密码页等）
      共享/截屏——系统给出黑/空白帧，不崩溃、不误判为屏蔽故障；
      对方看到空白并有合理提示，离开该页后恢复。
- [ ] 无使用情况访问权限：不授予时截屏/共享靠 OCR 打码（验证码仍打码），
      不因拿不到前台包名放行原文；授予后敏感 App 整屏生效。

### 安全验证三项（抓包 / 保存库 / 服务器日志）

统一用测试验证码（如自备测试短信或记事本显示固定串 `483920`，不要用
真实银行验证码做测试），三项共用同一串便于搜索。

1. 抓包验证传输无明文验证码：
   - 步骤：被看手机显示测试验证码画面；在路由器镜像口用 Wireshark，
     或在查看方手机用 PCAPdroid，或被看手机 adb tcpdump（需 root/调试
     构建时）抓包；期间分别做一次截屏回传与一段实时共享（含验证码
     画面）；停止抓包后在 Wireshark 用「查找分组 → 字符串」搜索
     `483920`，再搜索带空格变体 `483 920` 与十六进制编码；同时确认
     载荷为 TLS（信令/中继）与 DTLS-SRTP（WebRTC 媒体）密文。
   - 通过标准：验证码数字串零命中；抓包中看不到可读画面载荷/信令明文
     （只见连接元数据与密文）。任一命中即失败，停止发布并排查加密接线。
2. 保存库文件搜不到验证码明文：
   - 步骤：把含测试验证码的截屏/相册图/屏幕录制保存进保存库；用
     `adb shell run-as <包名>`（调试构建）或设备文件管理器导出应用
     私有目录 `files/vault/`（含内容文件、缩略图、`index.json`）；
     对全部文件执行 `grep -r "483920"` 与 `strings` 后搜索；再在应用内
     打开该条目确认显示的是打码版。
   - 通过标准：文件与索引中验证码串零命中；条目内容为打码版且落盘为
     加密字节（strings 无可读图片/文本内容）。任一命中即失败。
3. 服务器日志无内容：
   - 步骤：上述截屏/共享/保存全程后，查看中继服务器日志（journalctl/
     日志文件），搜索测试验证码串与画面相关字段；抽查会话时段日志行，
     确认只有连接/房间/设备/消息类型/时间/字节数等元数据。
   - 通过标准：日志中无验证码、无画面/载荷原文、无解密后内容；
     只有元数据。任一内容命中即失败，排查中继日志打印 payload 的代码。

### 未验证项（第五阶段 B 组）

- 未编译（工具链未装）：masking 契约按 A 组约定编码，A 组
  FrameMasker.kt（MaskingGate/MaskResult）落地后需核对签名；
  LiveMaskingPolicy 与 A 组 gate 内部节流需对齐，避免双重节流。
- 实时帧打码挂钩只有接口与 Service 丢帧门禁，WebRTC 帧适配层实现
  （supportsMasking=true 的 sink）随 WebRTC 接入落地，未真机验证帧率
  与 OCR 周期暴露时长。
- 通知 LOW 渠道在各厂商 ROM 的折叠/排序表现、锁屏停止可点性待真机确认；
  若某 ROM 把 LOW 通知折叠到不可见，须升回 DEFAULT（无声音配置）并记录。

---

## 第六阶段：付费（激活码主方案 + 官方支付骨架）（2026-12-14，B 组）

新增目录：`billing/`（模型 / 门禁 / 验签存储 / 激活码兑换 / 订单客户端 /
微信支付宝骨架）。细节见 billing/BILLING_ANDROID.md，本节只记接线要点。

### 定版与铁律

- 摄像头（前置/后置）+ 屏幕（实时/截屏）¥50 买断（5000 分 CNY，
  商品 paid_features_v1，令牌 expiresAt=0 永久）；位置/相册/麦克风/
  应用情况/保存库动作免费。付费范围可配置（PaidFeatureConfig）。
- 用户无营业执照：主方案「个人收款码 + Young 手动发激活码 + App 内兑换」
  （LicenseRedeemClient，POST /license/redeem）。微信/支付宝官方支付
  骨架保留，`BillingConfig.officialPaymentEnabled` 默认 false，
  Provider 返回 NotConfigured，UI 隐藏官方支付入口，只显示激活码兑换 +
  购买指引。商户开通后按 BILLING_ANDROID.md 第 7 节启用。
- **付费 ≠ 对方同意**：PaywallGate 只管本机权益，互通确认 / 常设授权 /
  屏蔽 / 保存同意（saveAllowed）全部照常。没权益先付费再请求，
  不先打扰对方弹窗；买了也照常等对方同意。
- 权益以服务器 Ed25519 签名令牌为准（订单与激活码共用格式/验签/存储，
  来源标注 order/license 仅展示）。客户端每次加载重验签，
  无明文已购开关；商户密钥绝不进客户端。

### 付费入口拦截点

1. **互通面板八入口**（ui/InteropPanelScreen.kt）：屏幕 SCREEN_LIVE、
   截屏 SCREEN_CAPTURE、前置 CAMERA_FRONT、后置 CAMERA_BACK 四个付费项，
   点击先 `PaywallGate.check(scopeWireName)`；NeedsPayment 进付费页，
   Allowed 才走原发起请求流程。未购时四卡片显示「¥50」角标
   （`isPaidFeature` 判定），免费四项不变。
2. **观看页**（ui/ViewerScreen.kt）：进入时按 feature 复核一次
   （防面板外入口绕过）；切换前/后摄像头（onSwitchCamera）时按目标朝向
   复核；截帧按钮（onScreenshot）按 SCREEN_CAPTURE 复核。
   会话中途查到撤销：停止观看并提示权益已撤销，不继续出画面。
3. **录制开关**（ui/vault/RecordingToggle.kt）：开启前
   `PaywallGate.checkRecording(会话scope)` 与 saveAllowed 双门禁都过才可录；
   未购禁用并提示先购买（与「对方未同意保存」文案区分），
   录制中关闭不受限。免费画面录制自然放行付费层。
4. **会话启动前复核**：对方同意、系统弹窗通过、真正启动采集/传输前
   再 check 一次（防付费页返回后状态变化、撤销刚生效）。
   被查看方一侧不查付费（付费是查看方权益），照常只查授权与屏蔽。

### 接线与状态

- DI（Koin）：BillingConfig.DEFAULT、EntitlementStore
  （EntitlementTokenCodec + ParasodiumEntitlementVerifier 复用 parasodium，
  minSdk 29 全版本可验签；java.security Ed25519 需 API 33+ 不作主路径）、
  PaywallGate（entitlementProvider 接 store.loadEntitlementOrNull）、
  OrderClient / LicenseRedeemClient（baseUrl 与 RelaySignalingClient 同源，
  必须 https）、WechatPayProvider / AlipayProvider（开关关也可注册）。
- 付费页（UI 层待接，Material2/AppColors）：¥50.00、解锁范围、购买指引
  （个人收款码图片与文案由 Young 提供，提醒核对收款人）、激活码输入
  （自动大写/分组展示、错误通俗文案、退避倒计时）、恢复购买入口；
  明示「买的是本机权益，对方仍需同意」。
- 离线/撤销：永久令牌离线可用；启动/进付费功能前距上次服务器校验
  >24h 且有网时查 /entitlement/status，查到退款撤销立即失效；
  7 天联系不上服务器只提示不硬锁。换机同账号恢复购买（服务器为新
  deviceId 重签令牌），或联系 Young 凭付款凭证重发激活码。
- 待补：`interop_billing` prefs 排除备份/迁移；发布前内置服务器公钥
  （EntitlementPublicKey.BUILT_IN_BASE64URL，现为空走 TOFU）；
  ECS 中继上 https（域名+证书）后付费接口才能上线。

### 真机清单（第六阶段新增）

- [ ] 未购点四付费项进付费页，免费四项直达授权；付费角标只在四付费项。
- [ ] 激活码兑换成功后四付费项放行到对方确认弹窗；输错/已兑换/作废/
      限速文案正确；连错退避倒计时，重启不清零。
- [ ] 兑换后断网重启付费功能可用；服务器撤销后联网立即失效；
      篡改本地数据按未购处理；换机同账号恢复成功。
- [ ] 录制开关：未购禁用提示购买、未同意保存禁用提示保存同意，
      两者都过才可录；观看页切换摄像头/截帧复核生效。
- [ ] 官方支付开关关：无微信/支付宝入口，Provider 返回未开通。
- [ ] API 29 真机令牌验签通过；抓包激活码/令牌只走 https，日志无敏感串。

### 未验证项（第六阶段 B 组）

- 未编译、未真机；服务器契约未联调（签名对象为 canonical JSON 字节、
  激活码规范化一致性、错误码、公钥编码、换机重签策略需与 A 组对齐，
  用测试向量验证）。付费页 UI 与购买指引待接。客户端破解无法绝对防住，
  兜底靠服务器一次性激活码/账号绑定/撤销名单，见 BILLING_ANDROID.md。


---

## 第七阶段 B 组：收款码嵌入 + 交易单号提交（2026-12-14）

- 定版流程（Young 选定先开通后核查）：扫真实个人收款码付 ¥50 →
  微信/支付宝账单复制交易单号 → 付费墙提交后自动开通；虚假单号
  事后查实封禁权益。个人码无官方验单接口，文案如实提示自动开通 +
  虚假封禁，不声称服务器向渠道核实真伪。激活码保留，官方支付默认关。
- UI（ui/billing/PaywallScreen.kt）：收款码占位卡替换为真实 Image
  （drawable-nodpi/pay_qr_wechat.png、pay_qr_alipay.png，白底等比、
  微信/支付宝切换、点击放大对话框、长按/按钮保存相册）；四步文案；
  新增交易单号提交区（渠道、单号粘贴、金额固定 ¥50、付款时间默认
  现在可改、提交即开通/处理中兜底/已拒绝状态）；收款码区、提交区、激活码区
  已接进 PurchaseContent（此前只定义未接线）。诚实卡保留。
- 核心（billing/ClaimClient.kt）：POST /claim/submit
  {channel,tradeNo,amountFen:5000,paidAt,deviceId,accountId?} 通过即
  {claimId,status:"confirmed",entitlementToken} 直接开通，令牌走
  EntitlementStore 验签保存（来源 CLAIM）；GET /claim/status 仅
  pending 异常兜底刷新；claimId 本地持久化防丢失。
  契约细节见 billing/BILLING_ANDROID.md 第 3、4 节。
- 待接线：PaywallActions 的 ViewModel 实现（调 ClaimClient/
  LicenseRedeemClient、状态回流、打开自动查状态）；联系方式微信号/QQ
  TODO 待 Young 提供。未编译、未真机、claim 接口未联调。

---

## 第八阶段 C 组：安卓接线落地（2026-12-14，验证用）

细节见同目录 `WIRING_STAGE8C.md`，本节只记要点。未编译、未提交、未部署。

- Manifest（main）：新增 CAMERA/RECORD_AUDIO、FOREGROUND_SERVICE_CAMERA/
  MICROPHONE/MEDIA_PROJECTION、PACKAGE_USAGE_STATS（tools:ignore）、
  USE_BIOMETRIC、USE_FULL_SCREEN_INTENT、WAKE_LOCK、READ_MEDIA_IMAGES/
  VISUAL_USER_SELECTED、uses-feature 非必需；POST_NOTIFICATIONS 与
  REQUEST_IGNORE_BATTERY_OPTIMIZATIONS 已有不重复；三共享服务
  （mediaProjection / camera|microphone / microphone，exported=false）+
  WakeActionReceiver 已声明。flavor manifest 未改。
- UI 入口：群组详情底部互通卡 → `AppScreen.MainHome.InteropPanel(groupId)` →
  `InteropPanelHostScreen`（复用 GroupDetailViewModel 选成员）→
  `InteropPanelScreen`（paidFeaturesUnlocked=false，付费锁+¥50 保留，
  点击只弹门禁说明，不发送请求）。真实发起待信令/权益接线。
- WebRTC：`org.webrtc:google-webrtc` 已不在 Maven Central，改用
  `io.github.webrtc-sdk:android:150.7871.10`（BSD-3-Clause，包名 org.webrtc.*），
  依赖已加。`webrtc/WebRtcPeerImpl.kt` 真实实现骨架：PeerConnectionFactory、
  屏幕帧打码 hook 在编码前（无 hook 丢帧 fail-closed）、Camera2Capturer、
  JavaAudioDeviceModule 麦克风、信令桥走 relay WebSocket、TURN 从
  /turn/config 下发、DTLS-SRTP 默认加密、relayOnly 可选。
- OCR：`com.google.mlkit:text-recognition-chinese:16.0.1` 捆绑中文模型
  依赖已加；`masking/MlKitOcrEngine.kt` 实现 OcrEngine，失败抛
  OcrUnavailableException 保持 fail-closed，敏感行无矩形整帧屏蔽。
- 编译风险：WebRTC M150 Observer/API 签名、ML Kit 与 AGP 9.5/compileSdk 37
  兼容、AAR 体积/ABI/16KB 对齐、宿主复用 GroupDetailViewModel——
  云端编译后逐项核对，清单见 WIRING_STAGE8C.md 第 6 节。
