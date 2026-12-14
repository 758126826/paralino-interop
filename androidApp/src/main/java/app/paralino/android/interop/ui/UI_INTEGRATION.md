# Interop（互通）Compose UI 接入说明

> 状态：新增 UI 文件，未编译、未真机验证。本目录只新增文件，未改动任何现有文件。
> 全部界面为无状态 Composable + 回调参数，不接真实数据层；中文文案。
> 铁律：全部互通确认——发起等对方确认、共享中常驻状态条 + 一键停止、
> 拒绝 / 过期明确展示。禁止静默 / 隐藏式设计，接入时不得弱化。

## 1. 文件清单（`androidApp/src/main/java/app/paralino/android/interop/ui/`）

| 文件 | 内容 |
|---|---|
| `InteropPanelScreen.kt` | 共用类型（`InteropFeature` 八入口 / `InteropConsentState` / `InteropFeatureStatus`）+ 成员互通面板（两列卡片网格）+ 状态徽章 / 主次按钮等共用组件 |
| `ConsentDialogs.kt` | 发起请求底部弹窗（理由必填）、收到请求确认弹窗（有效期选择）、拒绝 / 过期结果弹窗 |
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
- **收到弹窗** `requesterName/reason` 来自 `ConsentRequest`；
  `requestExpiresText` 由 `ConsentRequest.expiresAt` 倒计时生成，过期后自动关弹窗
  并按过期处理（不默认同意、不默认拒绝后继续展示）。
- **状态条** `elapsedSeconds` 每秒刷新；`isOutgoing` 区分「我共享给对方 /
  我查看对方」，两端都要显示。
- **观看页** `videoContent` 注入 WebRTC 渲染 View（`AndroidView` 包
  `SurfaceViewRenderer`）；`connectionState` 由信令 / Peer 状态映射，
  `REJECTED/EXPIRED/STOPPED` 整屏展示原因。`onScreenshot` 只截当前帧并记审计
  `CAPTURED`；`onSwitchCamera` 需对方重新确认新摄像头 scope
  （前/后是两个独立 scope，不可静默切换——切换应发起新请求或经对方在弹窗确认）。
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
