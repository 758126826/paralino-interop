# 敏感内容屏蔽（masking）设计与接入说明

第五阶段 A 组交付。B 组接入时把本文要点并入 INTEGRATION.md，C 组做设置 UI 时以
`MaskingSettings.kt` 的策略函数为准。

## 铁律

- 屏蔽在被看手机源头处理：画面离开手机前先打码，原文不传输、不保存、不进日志；
  保存库（vault）只存打码版。
- 识别不是 100%，多层 fail-safe；OCR 失败/超时/不确定时 fail-closed——
  整帧打码或丢弃，绝不放行原文。
- 屏蔽默认开启，只能设备主人（被看方本人）在本机调整；关闭/弱化需二次确认并记审计；
  对方（查看方）无权关闭，信令层不得暴露任何远程改设置入口。

## 分层设计

```
帧 (Bitmap) + 来源 MaskSource + 前台包名(可空)
  │
  ├─ 0. 设置层 MaskingSettings（默认全开；总开关关→放行+审计 PASSED_DISABLED）
  ├─ 1. 敏感应用整屏层 SensitiveAppRegistry
  │     短信/银行/支付/验证器/密码管理器 → 整帧占位图
  │     社交（微信/QQ/Telegram…）默认不整屏，靠 OCR 层（理由见下）
  ├─ 2. OCR 区域层 OcrEngine → CodePatternDetector
  │     验证码语境（含混合码）/ 独立6位 / 银行卡Luhn+卡号语境 /
  │     身份证校验位+证件语境 / 密码字段 / 手机号座机 / 存款余额金额
  │     → 区域马赛克+半透明遮罩（FrameMasker，画在副本上）
  └─ 3. fail-closed：OCR 异常/超时 → 整帧占位图（OCR_UNCERTAIN）
```

入口契约：`MaskingGate.process(bitmap, source, foregroundPackage): MaskResult`，
默认实现 `DefaultMaskingGate`（构造注入 settingsStore / OcrEngine /
SensitiveAppRegistry / MaskingAuditSink）。审计只记来源、判定类型、区域数、
原因类别，绝不记原文；事件名见 `MaskingAuditEvents`（现有 AuditAction 无屏蔽
专用值，B 组把事件名写进 AuditEntry.detail 映射，或在 model 层加枚举后改映射）。

### 社交类不整屏的理由

微信/QQ 是共享屏幕时最常停留的画面，整屏屏蔽会让功能基本不可用；聊天里的
验证码多以文本呈现，OCR 层能覆盖主要风险。代价：微信支付、红包金额等页面
与聊天同包名，包名层无法区分，只能靠 OCR。支付宝主体即支付/金融，归支付类
默认整屏。主人可在设置中把社交类改为整屏（`SensitiveAppRegistry`
的 `wholeFrameCategories` 构造参数，C 组 UI 暴露时同样走二次确认+审计：
把社交改回不整屏属于弱化）。

## 真实边界（如实说明，不包装）

- **识别非 100%**：OCR 漏识/错识（8 看成 B、数字拆块、小字/低对比度）时
  区域层会漏。整屏层是主要兜底；通知栏验证码不在敏感应用内，只能靠 OCR 层，
  这是已知最薄弱环节。4-5 位无语境数字不打码（房间号/年份/价格太常见），
  无关键词的短验证码可能漏检。订单号/邮编等 6 位数字会被误打码，可接受。
- **前台包名是近似推断**：来自 UsageStatsManager（见 apps/AppUsageProvider），
  可能延迟/缺失。拿不到包名时整屏层不触发，靠 OCR + fail-closed；
  切到银行应用的头一两帧若推断未跟上，靠 OCR 层挡卡号/验证码/手机号/
  余额金额（阶段44-5 起金额已入规则），仍是残余风险，接入时可在
  切应用瞬间先整帧一帧再恢复。
- **摄像头画面不做 OCR（阶段44-5 核查结论，诚实标注）**：摄像头拍到
  纸面证件/银行卡/另一块屏幕时，角度倾斜、反光、抖动、遮挡、距离使
  OCR 漏识率远高于屏幕帧，区域复用窗口内纸面一移动就可能露出原文；
  且现采集链 Camera2Capturer 直连 VideoSource、没有逐帧拦截点，
  要 fail-closed 必须改成扣帧等 OCR 判定再放行（加延迟、耗电、发热，
  还要处理 I420↔Bitmap 转换与帧率崩塌），做完仍不可靠、给人虚假
  安全感。故明确不打码、不宣称打码：同意弹窗明示「摄像头画面不自动
  打码、勿对着证件/屏幕」，靠常驻提示 + 随时停止。摄像头录制同理
  （当前只有占位实现，start() 抛异常，不产生录像文件；真实接入时
  保存同意文案须明示原文保存）。
- **FLAG_SECURE 窗口系统已空白**：银行等应用设 FLAG_SECURE 的窗口在
  MediaProjection 捕获中由系统直接呈现为空白/黑屏，原文根本进不了帧，
  本模块无需也无法处理。它只覆盖设了标志的窗口，通知栏、未设标志的
  页面仍靠本模块两层兜底，不要因为「银行有 FLAG_SECURE」就关整屏层。
- **包名清单需持续维护**：新银行/支付应用、换包名都会漏；关键词启发
  （bank/pay/authenticator/password/wallet 等）是第二道防线。
  Google 密码管理器在 GMS 包内无法整屏，靠 OCR + FLAG_SECURE。
- **占位图不泄露原因**：整帧占位文案对所有原因一律相同
  （「敏感内容已屏蔽」），不区分银行应用还是 OCR 失败；
  具体原因只进本机审计。

## 功耗 / 延迟取舍

- 截屏/录屏/相册存库：逐帧完整 OCR（长边上限 1920，超时 3s），宁可慢不可漏。
- 实时共享 `LiveMaskingPolicy`：OCR 输入降采样长边 720；两次检测至少间隔
  300ms（阶段44-5 由 500ms 缩短），间隔内复用上次区域（最长 1500ms）；
  切应用立即失效重检；首帧先检测后放行；OCR 失败后 1s 内直接整帧不重试。
  残余窗口：新验证码/短信横幅弹出到下次检测之间最多约 300ms+OCR 耗时
  可能未打码（通知横幅不改变前台包名，不触发立即重检）；
  再缩短间隔降风险、增功耗，参数可调但调大间隔属于弱化，应走审计。
- 降采样降低小字识别率，与功耗的取舍写明在此；低端机接入时实测帧率再定参数。

## ML Kit 选型

本阶段只留接口与占位实现（`MlKitOcrEnginePlaceholder`，调用抛
`OcrUnavailableException` → fail-closed 整帧），不引依赖。接入时：

```kotlin
implementation("com.google.mlkit:text-recognition:16.0.1")
implementation("com.google.mlkit:text-recognition-chinese:16.0.1") // 中文模型必需
```

- 用捆绑模型版（`com.google.mlkit:*` 独立 SDK），不用 Play 服务动态下载版：
  direct 去谷歌版与国内无 GMS 设备下载不了模型，OCR 会恒不可用、
  画面恒整帧屏蔽。代价是 APK 体积增加（中文模型数 MB 至十余 MB，接入实测），
  模型更新随发版。
- 替代方案：Tesseract（开源无 GMS，中文+数字识别率/速度弱，调参成本高）；
  PaddleOCR（中文强，集成最重，需评估低端机帧率）。Android 无公开通用
  OCR 系统 API；无障碍节点树不是 OCR 且本项目禁用。
- 实现要点见 `OcrEngine.kt` 类注释（行级文本块、矩形换算、
  无框敏感行抛异常走 fail-closed）。

## 接入时序（B 组）

1. 构造（被看方一侧，应用级单例）：
   `DefaultMaskingGate(SharedPreferencesMaskingSettingsStore(context),
   ocrEngine, SensitiveAppRegistry(), auditSink, ownPackageName = 本应用包名)`。
   auditSink 把 `onMasked(source, decision)` 映射到 AuditLog
   （事件名 `MaskingAuditEvents.*`，detail 只写来源/数量/原因类别）；
   覆写 `onPassedWhileDisabled` 记 `masking.passed_disabled`。
2. 截屏：SingleShotCapture 拿到帧后、JPEG 编码前
   `process(frame, SCREENSHOT, foregroundPackage)`，只编码返回的 bitmap；
   Regions/WholeFrame 时立即回收原帧。门抛异常 → 丢弃该帧并报错，禁止原样回传。
3. 录屏：编码管线每帧 `process(frame, SCREEN_RECORD, pkg)`；
   实时共享：`SCREEN_LIVE` 且调用方单飞（上一帧未返回就丢新帧，不排队）。
4. 相册存库（阶段44-5 已接线）：`saveAlbumPhotoToVault` 存库前经
   `AlbumSaveMasker.maskBytesForSave`（内部 `process(img, ALBUM_SAVE, null)`，
   认保存方本机屏蔽设置）只存打码版；打码不可用/失败取消保存不存原文。
   `maskAlbumOnSave` 被主人关闭时门会放行原文——保存铁律的最终责任在
   设置二次确认文案，接入层不要再加旁路。注意相册索引/缩略图/原图
   实时查看传输不打码（主人授权范围内的查看，见 AlbumSaveMasker 说明），
   只有落盘保存打码；截屏保存不重复打码（源头已打码，完整图密文亦然）。
5. 前台包名：从 AppUsageProvider.currentForegroundApp() 取，
   无权限/推断不出传 null，不要用无障碍等旁路补齐。
6. 设置 UI（C 组）：改开关先过 `MaskingSettingsPolicy.requiresSecondConfirmation`，
   弱化弹二次确认（文案含 `weakenedItems` 清单与后果），确认后 save 并记
   `masking.settings_weakened`；加强直接 save 记 `settings_strengthened`。
   设置入口只出现在被看方本机界面，查看方界面不得出现。

## 文件清单

| 文件 | 内容 |
|---|---|
| MaskingModels.kt | MaskRect / MaskReason / MaskRegion / MaskDecision / MaskSource（纯逻辑） |
| SensitiveAppRegistry.kt | 敏感包名清单 + 类别 + 关键词启发 |
| CodePatternDetector.kt | OcrTextBlock + 纯逻辑模式检测 |
| OcrEngine.kt | OCR 接口 / 不可用实现 / ML Kit 占位与选型说明 |
| FrameMasker.kt | MaskResult / MaskingGate / MaskingAuditSink / LiveMaskingPolicy / 打码绘制 / DefaultMaskingGate |
| MaskingSettings.kt | 设置模型 / SharedPreferences 存储 / 二次确认策略 / 审计事件名 |
| test/CodePatternDetectorTest.kt | 纯 JVM 测试（kotlinc 可跑，待 CI） |
| test/SensitiveAppRegistryTest.kt | 敏感应用清单/启发纯 JVM 测试（阶段44-5 新增） |
| test/mirror_test.py | 同批用例的 Python 镜像（本机无 kotlinc 时验证规则逻辑） |

## 接线现状核查（阶段44-5）

| 路径 | 打码接线 | fail-closed |
|---|---|---|
| 单帧截屏 | ScreenShareService.maskAndEncodeScreenshot → prepareScreenshotBitmaps（SCREENSHOT），先屏蔽后半屏/编码 | gate 未注入/超时/异常 → 报错不发送 |
| 实时屏幕 | WebRtcScreenPeer.onFrame → runtimeMaskingHook（SCREEN_LIVE），编码前打码；Service 逐帧查 gate+supportsMasking | 无 hook/gate → 丢帧；OCR 失败 → 整帧占位；残余窗口约 300ms |
| 摄像头实时 | 无（直连采集，无逐帧拦截） | 不打码，同意弹窗明示，见上诚实边界 |
| 屏幕录制 | 本机采集录制仅接口+maskScreenRecordingFrame（占位 start 抛异常）；观看端 RemoteVideoVaultRecorder 录源头已打码的远端帧 | 本机录制无产物，真实接入必须逐帧过 SCREEN_RECORD；观看端录到的即屏蔽后画面 |
| 摄像头录制 | 本机占位实现；观看端 RemoteVideoVaultRecorder 可录远端摄像头帧 | 摄像头源头不打码，录像即原文保存，文案不得宣称已打码 |
| 相册查看传输 | 索引/缩略图/原图不打码（授权范围内查看） | 靠同意+加密通道，不靠打码 |
| 相册存库 | saveAlbumPhotoToVault → AlbumSaveMasker（ALBUM_SAVE），只存打码版 | 打码失败取消保存，不存原文 |
| 截屏存库 | 源头已打码的预览/完整图密文直接存，不重复打码 | 源头 fail-closed 已覆盖 |
