# 保存库（Vault）Compose UI 接入说明（第三阶段 B 组）

> 状态：新增 UI 文件，未编译、未真机验证。本目录只新增文件，未改动任何现有文件。
> 全部界面为无状态 Composable + 回调参数，不接真实数据层；中文文案。
> 铁律：保存需对方事先同意（saveAllowed 才可保存/录制）、导出脱离加密保护须二次确认、
> 删除/清空二次确认、应用锁未解锁不露任何条目信息。禁止静默保存，接入时不得弱化。

## 1. 文件清单（`androidApp/src/main/java/app/paralino/android/interop/ui/vault/`）

包名统一 `app.paralino.android.interop.ui.vault`。

| 文件 | 内容 |
|---|---|
| `VaultUiCommon.kt` | 图标集中映射（`VaultItemType.iconPainter()`）、字节/时长/时间格式化、今天/昨天/更早分组、筛选 chip、类型徽章、开关行、二次确认弹窗 `VaultConfirmDialog`、detailJson 粗解析兜底、预览假数据 |
| `VaultHomeScreen.kt` | 保存库主页（标题+容量条+搜索+类型/成员筛选+分组列表+空状态）+ 应用锁锁屏页 `VaultLockedScreen` |
| `VaultDetailScreen.kt` | 详情页（图片/视频/音频/定位/应用情况按类型展示、授权信息卡、删除/导出二次确认）+ 播放状态模型 `VaultPlaybackState` |
| `VaultSettingsCard.kt` | 设置卡（保留天数/容量上限/自动清理/应用锁/按人按类型清空） |
| `RecordingToggle.kt` | 观看页录制并保存开关（saveAllowed 门控、录制中红点闪烁+计时、深色叠加变体） |

每个界面带浅色 + 深色各一的 `@Preview`（`AppTheme(useDarkTheme = false/true)` 包裹，
与第二阶段 UI 一致），预览用 `vaultPreviewItems()` 假数据（七类各一条）。

## 2. 共享契约引用（A 组核心，package `app.paralino.android.interop.vault`）

本目录只引用、不定义以下类型。A 组 `vault/VaultModels.kt` 已落地并静态核对一致：

- `VaultItemType` 七值 + `labelZh`（筛选 chip、徽章、列表文案直接用 labelZh）。
- `VaultItem(id, type, peerDeviceId, peerName, createdAt, durationMs, sizeBytes,
  grantNonce, saveAllowed, relativePath, thumbnailRelativePath, sha256, title, detailJson)`；
  预览假数据用命名参数构造，类型与 A 组一致（durationMs/relativePath/
  thumbnailRelativePath 可空，其余如契约）。
- `RetentionPolicy(retentionDays: Int, maxTotalBytes: Long, autoCleanup: Boolean)`；
  设置卡用 `policy.copy(...)` 回报变更。retentionDays <= 0 表示不按天数过期
  （A 组已确认），设置卡「不限」选项传 0。

## 3. 依赖与风格（与第二阶段一致，零新增依赖）

- Material2（`androidx.compose.material`）：`MaterialTheme.colors/typography`、
  `OutlinedTextField/Switch/Slider/Dialog`，无 Material3、无 material-icons。
- 色彩只用 `AppColors` + `MaterialTheme.colors`：accent `0xFF26A69A`、accentDark、
  accentLight、redMain、highlightGold；深浅色经 `AppTheme` 自动切换，不写死深浅色值
  （录制开关深色叠加变体除外，底色同 ViewerScreen 控制栏）。
- 卡片 16–20dp 圆角、surface 底、图标放 tinted 圆角方块；按钮胶囊形
  （复用第二阶段 `InteropPrimaryButton/InteropSecondaryButton/interopAccentContent`，
  同模块 internal 可见）；字体走 Montserrat（MaterialTheme.typography），
  时长/坐标/哈希用等宽字体防跳动。
- 图标只用原作者 `CoreAppIcons`。缺：相册照片/截屏/录屏/摄像头/录音/播放/暂停专用图标，
  集中映射在 `VaultUiCommon.kt`（与第二阶段映射一致：相册→LibraryBooks、截屏→Visibility、
  录屏→PhoneAndroid、摄像头→CircleWithDot、录音→Communication、播放→ChevronRight 圆钮、
  暂停→StopCircle），补图标时只改映射。

## 4. 各界面接入说明

- **主页** `VaultHomeScreen`：传全量 `items`，搜索/类型/成员过滤与分组在 UI 内完成；
  `searchQuery/selectedType/selectedPeerDeviceId` 由调用方持有（方便进程重建恢复）；
  `usedBytes` 建议传条目 sizeBytes 之和或核心层统计值，`maxTotalBytes` 来自
  `RetentionPolicy.maxTotalBytes`。成员筛选仅在成员数 > 1 时显示。
  `isLocked=true` 时整屏锁屏页（不渲染列表），`onUnlock` 拉起系统生物识别/PIN，
  验证成功后调用方置 `isLocked=false`。缩略图经 `thumbnailContent` 注入解密后图片，
  仅当条目 `thumbnailRelativePath != null` 时调用。
- **详情** `VaultDetailScreen`：播放为接口占位——上层用 ExoPlayer（视频）/
  MediaPlayer（音频）驱动，`playbackState` 回填进度（建议 250–500ms 刷新一次），
  `onTogglePlayPause` 切换播放，`onSeekToFraction` 收到 0f..1f 后 seekTo；
  视频画面经 `videoContent` 注入 PlayerView 的 AndroidView，图片经 `imageContent`
  注入（建议双指缩放）。定位 `locationDetail` / 应用情况 `appUsageSnapshotText`
  不传时 UI 粗解析 `detailJson`（latitude/longitude/address/accuracyMeters/
  snapshotText 键），正式接入建议上层用真 JSON 解析后传入。
  删除/导出先弹二次确认，确认后才回调 `onDelete/onExport`；导出文案已明示
  「导出后脱离加密保护」，上层走系统分享/保存到相册等。
- **设置卡** `VaultSettingsCard`：`onPolicyChange` 回报完整新 `RetentionPolicy`，
  上层持久化并触发核心层清理检查；应用锁开关单独传（不在 RetentionPolicy 内）。
  按人/按类型清空入口在数据为空时自动隐藏，确认弹窗写清条数，确认后回调
  `onClearByPeer(peerDeviceId)` / `onClearByType(type)`。
- **录制开关** `RecordingToggle`：嵌入 ViewerScreen（视频上叠加用 `darkOverlay=true`）。
  `saveAllowed` 来自当前授权票据；false 时开关禁用并显示「对方未同意保存」说明。
  `onRecordingChange(true)` 后上层开始录制并每秒回填 `elapsedSeconds`；
  关闭即停止并落盘保存库。对方端录制状态提示由会话层/状态条负责，不在本组件内。

## 5. 未验证项

- 未编译（按任务要求）：Material2 API 签名（Switch/Slider/OutlinedTextField 颜色参数）、
  `CoreAppIcons` 图标名、A 组契约类型字段名/类型、预览渲染均为静态核对结论，
  首次编译需确认。静态自查已核：包名统一 `app.paralino.android.interop.ui.vault`；
  import 均来自已有依赖（compose foundation/material/runtime/ui/animation-core、
  ui-tooling-preview、core 的 AppColors/AppTheme/CoreAppIcons、第二阶段 ui 的
  internal 共用件、A 组 vault 契约）；未用 Material3 / material-icons / 实验 API。
- 真实缩略图/图片/视频画面/地图均为注入点或占位，未接播放器与数据层；
  进度刷新、解锁验证、清理执行由接入方实现。
- 文案为中文硬编码，未进 moko 字符串资源；正式接入时应抽到
  `core-resources-moko` 做多语言（与第二阶段一致）。
