# Interop（互通）Compose UI 接入说明

> 状态：新增 UI 文件，未编译、未真机验证。本目录只新增文件，未改动任何现有文件。
> 全部界面为无状态 Composable + 回调参数，不接真实数据层；中文文案。
> 铁律：全部互通确认——发起等对方确认、共享中常驻状态条 + 一键停止、
> 拒绝 / 过期明确展示。禁止静默 / 隐藏式设计，接入时不得弱化。
> 保存铁律（第三阶段）：保存到自己手机保存库必须事先申请、对方单独同意；
> 发起弹窗「申请保存到我的手机」开关默认关，收到弹窗明示「对方可将本次内容
> 保存到其手机中随时查看」+ 独立保存开关默认关（可只同意查看），
> 结果弹窗明示保存是否获准；未获准时保存/录制入口禁用，只看不存。

## 1. 文件清单（`androidApp/src/main/java/app/paralino/android/interop/ui/`）

| 文件 | 内容 |
|---|---|
| `InteropPanelScreen.kt` | 共用类型（`InteropFeature` 八入口 / `InteropConsentState` / `InteropFeatureStatus`）+ 成员互通面板（两列卡片网格）+ 状态徽章 / 主次按钮等共用组件 |
| `ConsentDialogs.kt` | 发起请求底部弹窗（理由必填 + 申请保存开关默认关）、收到请求确认弹窗（有效期选择 + 独立同意保存开关默认关/只看不存明示）、拒绝 / 过期结果弹窗（可明示保存是否获准）、同意结果弹窗 `ConsentGrantedDialog`（明示保存获准/未获准） |
| `vault/VaultHomeScreen.kt`、`vault/VaultUiCommon.kt` | 保存库主页与共用组件（第三阶段，见第 5 节保存库入口建议） |
| `SharingStatusBar.kt` | 共享中常驻状态条（单条 + 多条堆叠），红色一键停止 |
| `ViewerScreen.kt` | 摄像头 / 屏幕 / 麦克风观看页（视频注入点、顶部信息、底部半透明控制栏、终态整屏展示） |
| `AlbumGridScreen.kt` | 相册网格页（`LazyVerticalGrid`、授权范围提示条、缩略图注入点） |
| `AppUsageScreen.kt` | 应用情况页（当前前台大卡片、最近使用列表、权限未授予引导卡片） |

每个文件带浅色 + 深色各一的 `@Preview`（`AppTheme(useDarkTheme = false/true)` 包裹，
与现有 `GroupMemberPreview.kt` 等预览写法一致）。

## 2. 依赖核查结论（2026-12-14 只读核查）

来源：`gradle/libs.versions.toml` + `androidApp/build.gradle.kts` + `shared/build.gradle.kts`。

- **没有 Compose Material3**：项目只有 Material2（`androidx.compose.material`，
  经 `compose-bom 2026.09.00` 的 `compose-material` 引入）。原作者主题
  `AppTheme` / `AppColors`（`core-ui/core-ui-common/.../theme/`）也是 Material2 的
  `lightColors/darkColors`。本 UI 全部按 Material2 API 写
  （`MaterialTheme.colors/typography`、`Button/OutlinedButton/OutlinedTextField`），
  **不需要新增任何依赖**。若将来项目升 Material3，本目录需整体迁移。
- **没有 material-icons 依赖**：图标用原作者自有 `CoreAppIcons`
  （`core-resources/core-resources-icons`，经 `:shared` 以 `api` 暴露给 androidApp，
  `CoreAppIcons.X.asPainterResource()`）。`AppColors` / `AppTheme` 同样经
  `:core-ui-common` 的 `api` 暴露，androidApp 可直接 import（现有预览已如此用）。
- `compose-ui-tooling-preview` 已在 androidApp 依赖中，`@Preview` 可用。
- `LazyVerticalGrid` 属 `compose-foundation`，已有。
- CoreAppIcons 缺相册 / 摄像头 / 麦克风 / 静音专用图标，替代映射（集中在
  `InteropPanelScreen.kt` 的 `InteropFeature.iconPainter()` 与 `ViewerScreen.kt`）：
  相册→`LibraryBooks`，前置摄像头→`AccountCircle`，后置摄像头→`CircleWithDot`，
  麦克风→`Communication`，静音→`VisibilityOff`/`Communication` + 文字标签。
  补图标时只改映射，不动界面结构。

## 3. 与模型层的对应关系

UI 层用自有枚举 `InteropFeature`，只通过 `scopeWireName` 与
`interop/model/ConsentModels.kt` 的 `ConsentScope` 对应，避免 UI 硬依赖
ConsentScope 新条目、受合并顺序影响：

| InteropFeature | ConsentScope | wireName |
|---|---|---|
| `LOCATION` | `LOCATION_SHARE` | `location.share` |
| `ALBUM` | `ALBUM_READ` | `album.read` |
| `SCREEN_LIVE` | `SCREEN_LIVE` | `screen.live` |
| `SCREEN_CAPTURE` | `SCREEN_CAPTURE` | `screen.capture` |
| `CAMERA_FRONT` | `CAMERA_FRONT` | `camera.front` |
| `CAMERA_BACK` | `CAMERA_BACK` | `camera.back` |
| `MIC` | `MIC_LIVE` | `mic.live` |
| `APPS_USAGE` | `APPS_USAGE` | `apps.usage` |

转换：`InteropFeature.fromWireName(scope.wireName)`；
反向 `ConsentScope.fromWireName(feature.scopeWireName)`。

`ConsentScope.VAULT_SAVE`（`vault.save`）不是面板功能卡片，不新增
`InteropFeature`：它是保存动作的独立范围，由弹窗开关
（`ConsentRequest.saveRequested` / `ConsentGrant.saveAllowed`）表达，
保存库入口是独立页面（见第 4、5 节）。

状态映射建议（ViewModel 层做，UI 不感知会话对象）：

| InteropSessionState / 情况 | InteropConsentState |
|---|---|
| 无会话 / `STOPPED` | `IDLE`（未授权） |
| `REQUESTED`（已发出未回复） | `WAITING`（等待对方确认） |
| `GRANTED` / `ACTIVE` | `ACTIVE`（共享中），同时挂 `SharingStatusBar` |
| `REJECTED` | `REJECTED`（对方已拒绝）+ 弹 `ConsentOutcomeDialog` |
| `EXPIRED` / 票据过期 | `EXPIRED`（已过期）+ 弹 `ConsentOutcomeDialog` |

## 4. 入口挂到成员详情页的接法

现有结构：成员在群组详情里展示
（`core-ui-details` 的 `GroupDetailScreenCore` / `GroupMemberWithLocations`，
androidApp 侧 `ui/groups/GroupDetailScreen.kt`），导航是 Navigation3
（`ui/navigation/AppScreen.kt` 的 `sealed interface AppScreen : NavKey` +
`MainNavHost.kt` 的 `entry<...>`）。

接入时（需改现有文件，本任务未改）建议三步：

1. **导航加三个目的地**（`AppScreen.MainHome` 内，仿 `GroupDetails` 写法）：

   ```kotlin
   @Serializable
   data class InteropPanel(val groupId: String, val memberId: String, val deviceId: String) : AppScreen

   @Serializable
   data class InteropViewer(val memberId: String, val deviceId: String, val featureWireName: String) : AppScreen

   @Serializable
   data class InteropAlbum(val memberId: String, val deviceId: String) : AppScreen

   @Serializable
   data class InteropAppUsage(val memberId: String, val deviceId: String) : AppScreen

   // 保存库（第三阶段）：memberId 可空表示看全部成员的保存内容
   @Serializable
   data class InteropVault(val memberId: String? = null) : AppScreen
   ```

   导航参数只传 ID 与 wireName，成员名 / 状态由 ViewModel 按 ID 查，
   不把整个状态塞进 NavKey（进程重建后状态以会话层为准，共享不自动恢复）。

2. **成员处加入口**：在成员卡片 / 成员详情区域加「互通」入口行
   （图标 `CoreAppIcons.ShareLocation` 或 `Communication` + 文案「互通确认」+
   副文案「对方同意后才能查看」），点击 push `InteropPanel`。
   若该成员已有进行中的共享，入口行同时显示 `InteropStatusPill(ACTIVE)` 语义的提示，
   且全局状态条（下一步）必须已在显示。

3. **全局常驻状态条**：在主界面 Scaffold 顶部（`MainActivity` / `MainNavHost`
   外层）挂 `SharingStatusBarStack`，数据来自会话层所有 ACTIVE 会话。
   只要有 ACTIVE 就显示，不随页面切换消失；`onStop` 直接停对应会话并记审计，
   `onItemClick` 跳对应查看页。这是铁律项，不可做成可关闭横幅。

面板内点击行为建议（`InteropPanelScreen.onFeatureClick`）：

| 卡片状态 | 点击行为 |
|---|---|
| `IDLE` / `REJECTED` / `EXPIRED` | 弹 `RequestConsentBottomSheet`（理由必填）→ 发送 `consent.request` → 状态转 `WAITING` |
| `WAITING` | 展示等待中（可取消请求）；不重复发送 |
| `ACTIVE` | 按入口进查看页：摄像头/屏幕/麦克风→`ViewerScreen`，相册→`AlbumGridScreen`，应用情况→`AppUsageScreen`，位置→既有地图，截屏→查看结果图 |
| 卡片内「停止共享」 | 直接停会话（`onStopFeature`），不进二级确认 |

保存库页面入口建议（第三阶段）：

- **互通面板底部入口行**（首选）：面板卡片网格下方加「我的保存库」整行入口
  （文案「保存库」+ 副文案「对方同意保存的内容都在这里，随时查看」+ 条目数），
  点击 push `InteropVault(memberId = 当前成员)`，先过应用锁再进
  `ui/vault/VaultHomeScreen`。入口不做成第九张功能卡片——保存不是查看功能，
  避免误以为点开就能保存。
- **成员页入口**（可选补充）：成员详情「互通」区下加「与 TA 的保存内容」行，
  同样 push `InteropVault(memberId)`；另在个人/设置页可加全局「保存库」入口
  push `InteropVault(null)` 看全部成员。两处入口共用同一页面与应用锁门禁。
- 保存库内删除/按人清空/导出均二次确认；导出走系统分享并明示离开加密保护
  （接线细节见 ../INTEGRATION.md 第 6 节）。

收到请求一侧：在任意页面收到 `consent.request` 时弹 `IncomingConsentDialog`
（全局弹窗宿主，与状态条同层）。同意 → 按所选 `ConsentDurationOption.durationMillis`
生成 `ConsentGrant.expiresAt` 并签发；拒绝 → 回 `consent.reject` 并记审计。
弹窗的 `onDismissRequest` 已映射为拒绝——**绝不能把点外侧 / 返回键映射为同意**。

## 5. 各界面状态来源说明

- **面板** `statuses: List<InteropFeatureStatus>`：ViewModel 汇总八个 scope 的
  当前会话状态；`elapsedSeconds` 由会话 `startedAt` 每秒刷新；`detailText`
  放「还剩 X 分钟」「今天 14:32 被拒绝」等。缺失入口自动按 `IDLE` 展示。
- **发起弹窗** `reason` 由调用方 `remember` 持有；`isSending` 控制发送中态；
  发送成功后关弹窗、卡片转 `WAITING`。理由原样进 `ConsentRequest.reason`。
  `saveRequested`（申请保存开关，默认关）同样由调用方持有并原样进
  `ConsentRequest.saveRequested`；每次打开弹窗重置为关，不得记住上次的开。
- **收到弹窗** `requesterName/reason` 来自 `ConsentRequest`；
  `requestExpiresText` 由 `ConsentRequest.expiresAt` 倒计时生成，过期后自动关弹窗
  并按过期处理（不默认同意、不默认拒绝后继续展示）。
  `saveRequestedByRequester` 来自 `ConsentRequest.saveRequested`；
  `saveAllowed`（同意保存开关）由调用方持有、每次弹窗重置为关，点「同意查看」
  时只把开关当前值写入 `ConsentGrant.saveAllowed` 并签名——开关关就是只看不存。
  未申请保存时弹窗明示只看不存且无开关，绝不签发可保存票据。
- **结果弹窗** 对方同意后弹 `ConsentGrantedDialog(saveAllowed = 票据值)` 明示
  保存获准/未获准；过期弹 `ConsentOutcomeDialog(saveAllowed = 票据值)`；
  拒绝传 null。保存/录制入口的可用性只认已验签票据的 `saveAllowed`，
  不认弹窗开关的本地状态。
- **状态条** `elapsedSeconds` 每秒刷新；`isOutgoing` 区分「我共享给对方 /
  我查看对方」，两端都要显示。
- **观看页** `videoContent` 注入 WebRTC 渲染 View（`AndroidView` 包
  `SurfaceViewRenderer`）；`connectionState` 由信令 / Peer 状态映射，
  `REJECTED/EXPIRED/STOPPED` 整屏展示原因。`onScreenshot` 只截当前帧并记审计
  `CAPTURED`；`onSwitchCamera` 需对方重新确认新摄像头 scope
  （前/后是两个独立 scope，不可静默切换——切换应发起新请求或经对方在弹窗确认）。
  录制开关（第三阶段，接入时在底部控制栏新增）：仅当当前票据
  `saveAllowed=true` 时可用，文案「录制并保存到我的手机」；`saveAllowed=false`
  时显示为禁用并可点开说明「对方未同意保存，只看不存」，不得隐藏成无入口
  让人误以为能录，也不得可用。录制中控制栏与状态条明示「录制保存中」，
  停止录制即加密入保存库并记 `VAULT_SAVED`；相册页「保存原图」、定位页
  「保存轨迹」等保存入口同此门禁。
- **相册页** `photos` 来自授权范围内索引；`thumbnailContent` 注入真实缩略图
  （本文件不引图片库）；`scopeText/expiresText` 来自授权票据，过期立即离开本页
  并弹结果弹窗。每次点开照片记审计 `VIEWED`。
- **应用情况页** `hasUsagePermission` 为对方设备上报的
  `PACKAGE_USAGE_STATS` 授予状态；未授予时引导卡片的
  `onRequestPermission` 建议向对方发送开启引导（信令消息），
  **不能**远程代开、不能绕过。`usageFraction` 由调用方按最长时长归一化。

## 6. 设计说明（如何贴合原作者风格）

- 色彩只用 `AppColors` + `MaterialTheme.colors`：accent `0xFF26A69A`、
  accentDark `0xFF00796B`、accentLight `0xFF80CBC4`、redMain `0xFFB3261E`、
  highlightGold 等；浅色背景 `lightBackground/lightSurface`、深色
  `darkBackground/darkSurface` 均经 `AppTheme` 自动切换，界面不写死深浅色值
  （观看页全屏深色除外，其底色即 `darkBackground`、控制栏为 darkSurface 系半透明）。
- 卡片语言仿成员详情的 `GroupSpaceFocusedFeatureElement`：16–20dp 圆角、
  surface 底、图标放 8–14dp 圆角 tinted 方块、激活态 accent 淡底 + accent 描边 +
  柔和 accent 色阴影、拒绝态 redMain 淡底；标题 SemiBold/Bold、副文案 62% 透明度。
- 按钮仿原作者 `ButtonStyle.SMALL`：胶囊形、48dp 高、accentDark 填充白字、
  描边次按钮；停止 / 拒绝统一 redMain。
- 字体走 `MaterialTheme.typography`（Montserrat），时长用等宽字体防跳动。
- 状态色语义全界面统一：绿（accent）=共享中，金（highlightGold）=等待确认，
  红（redMain）=拒绝 / 过期 / 停止，灰=未授权。

## 7. 未验证项

- 未编译（按任务要求）：Material2 API 签名、`CoreAppIcons` 图标名、
  `AppTheme(useDarkTheme=)` 参数、预览渲染均为静态核对结论，首次编译需确认。
  静态自查已核：包名统一 `app.paralino.android.interop.ui`；import 均来自已有依赖
  （compose foundation/material/runtime/ui、ui-tooling-preview、core 的
  `AppColors/AppTheme/CoreAppIcons`）；未用 Material3 / material-icons / 实验 API。
- `AppTheme` 预览依赖 moko 字体资源（`asFont()!!`），与现有预览同路径，
  若预览环境缺字体资源会与现有预览一同失败，非本目录引入。
- 真实视频 / 缩略图 / 应用图标均为注入点或占位，未接 WebRTC 与数据层；
  时长刷新、倒计时、状态流转由接入方 ViewModel 实现。
- 文案为中文硬编码，未进 moko 字符串资源；正式接入时应抽到
  `core-resources-moko` 做多语言（项目现有 20+ 语言）。
- 第三阶段保存开关/结果明示与 `ui/vault/` 保存库界面未编译、未真机；
  Material2 `Switch` 颜色 API、保存库入口挂载、ViewerScreen 录制开关
  （接入时新增）均待首次编译与真机清单（见 ../INTEGRATION.md 第 7 节）确认。

## 8. 敏感内容屏蔽 UI（第五阶段 C 组）+ 安全说明页

新增 `ui/masking/` 三文件（审计结论见同目录 `UI_AUDIT.md`）：

| 文件 | 内容 |
|---|---|
| `masking/MaskingSettingsCard.kt` | 屏蔽设置卡：总开关（默认开）+ 敏感应用整屏 / OCR 识别 / 相册保存打码三子开关；关总开关二次确认 + 审计回调接口；「为什么要屏蔽？」入口行 |
| `masking/MaskedPlaceholder.kt` | 观看端整屏占位 `MaskedPlaceholder`、区域打码提示条 `MaskedRegionBanner`、被看端小字 `MaskedStatusHint` |
| `masking/SecurityExplainScreen.kt` | 安全说明页（四节：系统弹窗 / 验证码屏蔽 / 谁能看到什么 / 如何撤销 + 诚实边界）。放 ui/masking/ 与设置卡同包，入口直达 |

### 8.1 屏蔽设置卡入口与接线

入口建议（主人一侧）：互通面板底部或成员页「互通」区下加设置区，
与保存库设置卡 / 应用锁设置卡同列挂载；或个人设置页独立入口。
**只能在被看端手机主人自己的界面出现**，观看端不得出现可改的屏蔽设置。

```kotlin
// 上层持有：val store: MaskingSettingsStore（A 组契约）
// var settings by remember { mutableStateOf(store.load()) }
MaskingSettingsCard(
    settings = settings,
    onSettingsChange = { next ->
        settings = next
        store.save(next)          // 持久化
        maskingEngine.apply(next) // 下发 A 组引擎，立即生效
    },
    canEdit = isDeviceOwner,      // 非主人传 false：全部禁用并明示
    auditCallback = object : MaskingSettingsAuditCallback {
        override fun onMaskingMasterDisabledConfirmed() {
            auditLog.record("MASKING_DISABLED") // 关总开关必记审计
        }
        override fun onMaskingMasterEnabled() {
            auditLog.record("MASKING_ENABLED")
        }
        override fun onMaskingOptionChanged(option: String, enabled: Boolean) {
            auditLog.record("MASKING_OPTION", "$option=$enabled")
        }
    },
    onOpenSecurityExplain = { nav.push(SecurityExplain) },
)
```

约定：`failClosed` 不在 UI 暴露（识别不确定默认整屏屏蔽，文案已明示）；
关总开关的二次确认在卡内完成，`onSettingsChange(enabled=false)` 只在
主人确认后才回调，取消则设置不变；审计回调在关闭生效前触发。

### 8.2 占位与状态条接法（观看端 / 被看端）

- **观看端整屏屏蔽**：`ViewerScreen(..., maskedReason = reason)`，
  reason 为 A 组 `MaskReason`，非空且 LIVE 时整屏 `MaskedPlaceholder`，
  即使 videoContent 非空也不渲染真实画面；解除传 null 恢复。
  选参数而非新 `ViewerConnectionState` 枚举值：屏蔽是 LIVE 子状态，
  时长/停止照常。B 组信令收到屏蔽事件后映射 reason 传入即可，
  占位文案只说大类（不写应用名/数字）。
- **观看端区域打码**：`ViewerScreen(..., regionMaskReason = reason)`，
  画面上方叠小字提示条；整屏屏蔽时自动不显示区域条。
- **被看端小字提示**：`SharingStatusBar(..., maskedHint = true)` 或
  `ActiveSharingItem(..., maskedHint = true)`，状态条小字行追加
  「敏感内容已屏蔽」；通知栏小字由 B 组通知侧处理，文案与此一致即可。
  状态条已小字化（主文案 12.5sp 单行 + 11sp 次行），停止按钮 ≥48dp。

### 8.3 安全说明页入口

- **屏蔽设置卡内**：已挂「为什么要屏蔽？安全说明」入口行，
  `onOpenSecurityExplain` 回调 push 本页即可（见 8.1）。
- **常设授权设置页**（只写接法，未改 standing UI 文件）：在
  `standing/StandingGrantSetupScreen.kt` 的 `StandingIronLawCard`
  下方加一行入口（仿 MaskingSettingsCard 入口行骨架：InfoCircle 图标
  +「为什么每次都要确认？安全说明」+ ChevronRight，整行 ≥48dp），
  点击 push `SecurityExplainScreen(onBack = { pop() })`；导航目的地
  仿第 4 节加 `@Serializable data object InteropSecurityExplain : AppScreen`。
  本页无状态、无参数（仅 onBack），两处入口共用同一页。

## 9. 付费墙入口接法（第六阶段 C 组，方案一定版）

定版方案（2026-12-14 Young 已选）：**激活码 + 个人收款码手动发码**。
摄像头/屏幕四项 ¥50 一次性解锁；用户扫个人收款码付款 → 联系作者发
付款截图 → 作者发激活码 → 付费墙输入兑换自动解锁。微信/支付宝官方
商户支付保留代码但开关默认关、完全不渲染，开通路径见 ../BILLING.md。

新增 `ui/billing/` 三文件：

| 文件 | 内容 |
|---|---|
| `billing/PaywallUiModels.kt` | 契约：价格常量 ¥50、`PAID_FEATURES` 四项、`PayProvider`、`PaywallOrderState`/`ActivationCodeState` 状态机、`PaywallEntitlement`、`PaywallConfig`（官方支付开关/收款联系方式/闲鱼爱发电链接占位）、`PaywallActions` 回调、激活码格式化（大写/分组/粘贴识别）。billing 核心组未落地时自定命名，核心组按此映射 |
| `billing/PaywallScreen.kt` | 付费墙页：价格大字、四项说明、诚实卡（付费≠对方同意）、激活码兑换主区（输入/兑换/成功/失败/已兑换/限速）、收款码占位区（微信/支付宝切换、步骤 1-2-3、联系方式一键复制、防诈骗提醒）、恢复权益、已购状态与订单信息；官方支付区仅 `officialPaymentEnabled=true` 时渲染 |
| `billing/PaywallLockBadge.kt` | 付费锁标识：`PaidLockBadge`（小锁+¥50 角标）、`PaidUnlockedBadge`（已解锁）、`PaidLockIcon` |

### 9.1 面板四个付费入口改造（已直接改 InteropPanelScreen）

`InteropPanelScreen` 新增两个带默认值参数，既有调用方与预览不变：

```kotlin
InteropPanelScreen(
    // ...原参数不变...
    paidFeaturesUnlocked = entitlement is PaywallEntitlement.Owned,
    onPaidFeatureLockedClick = { feature -> nav.push(InteropPaywall) },
)
```

- 付费四项 = 前置摄像头 / 后置摄像头 / 实时屏幕 / 截屏
  （`billing.PAID_FEATURES`，判定用 `feature.isPaidFeature()`）；
- 未购（`paidFeaturesUnlocked=false`）：四张卡右上角箭头换成
  `PaidLockBadge`（小锁 + ¥50），点击走 `onPaidFeatureLockedClick`
  跳付费墙，不进授权请求弹窗；免费四入口（位置/相册/麦克风/应用情况）
  完全不变；
- 已购：角标消失，卡片与点击恢复原样，授权流程不变——付费解锁的是
  功能使用权，每次查看仍须对方同意；
- `onPaidFeatureLockedClick` 为 null 时回落 `onFeatureClick`，
  由调用方自行分流。

### 9.2 付费墙导航与接线

导航目的地仿第 4 节加 `@Serializable data object InteropPaywall : AppScreen`，
入口除面板锁卡外，建议设置页加「摄像头与屏幕功能」行（未购显示
`PaidLockBadge`，已购显示 `PaidUnlockedBadge`）。

```kotlin
PaywallScreen(
    state = paywallUiState,   // ViewModel 持有：entitlement/codeInput/codeState/config
    actions = object : PaywallActions {
        override fun onCodeInputChange(raw: String) {
            // 格式化回填：自动大写、4 位分组、粘贴识别
            state = state.copy(codeInput = formatActivationCode(raw))
        }
        override fun onRedeemCode() { /* 服务端校验码 → 成功置 Owned；同设备重兑幂等 */ }
        override fun onCopyContact(kind: ContactKind) { /* 复制微信号/QQ + 已复制反馈 */ }
        override fun onOpenPurchaseLink(link: PurchaseLink) { /* 打开闲鱼/爱发电链接 */ }
        override fun onRestorePurchase() { /* 恢复权益：查服务端权益，恢复不了引导联系作者 */ }
        override fun onPay(provider: PayProvider) { /* 官方支付开通后：下单拉起，成功认服务端回调 */ }
        // onProviderSelected/onAgreementCheckedChange/onRetry/
        // onOpenTerms/onOpenPrivacy/onStartUsing/onClose 按名实现
    },
)
```

配置注入（`PaywallConfig`）：`officialPaymentEnabled` 默认 false；
`wechatId`/`qqNumber` 待 Young 提供后填入（为空不展示复制行）；
`xianyuUrl`/`afdianUrl` 上架后填入（为空不展示入口）。
收款码图片替换点见 `PaywallScreen.PurchaseQrSection` 注释
（`drawable-nodpi/pay_qr_wechat.png`、`pay_qr_alipay.png`）。

### 9.3 文案铁律与未验证项

- 诚实卡不可删改：付费解锁功能使用权，不等于对方同意查看；
  对方授权/屏蔽规则不变。退款文案为占位【待确认】，Young 定版前
  不得对外发布（见 ../BILLING.md 第 5 节）；
- 无虚假紧迫营销：无倒计时、无原价划线、无名额话术；
- 未编译、未真机：Material2 `OutlinedTextField`/`Checkbox` API、
  `CoreAppIcons.Lock/CheckCircle/ContentCopy/LicenseTicket` 图标名、
  内部组件跨子包引用（`interopAccentContent` 等 internal 函数）、
  预览渲染均为静态核对，首次编译需确认；真机清单见 ../BILLING.md 第 8 节。
