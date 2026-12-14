# Interop UI 完整美观审计（第五阶段 C 组）

> 范围：`ui/` 全部 22 个既有 .kt（约 1.2 万行，含 applock/、standing/、vault/）
> + 本阶段新增 `ui/masking/` 3 个文件。设计系统：Material2、AppColors
> accent `0xFF26A69A`、Montserrat（经 MaterialTheme.typography）、
> 16–20dp 圆角卡、胶囊按钮、深浅色跟随 AppTheme、零新增依赖。
>
> **审计方法（如实标注）**：静态审计，未真机渲染、未编译（按任务要求）。
> 手段：逐文件通读布局结构 + 脚本扫描（硬编码 `Color(0x…)`、clickable
> 目标尺寸、固定 height/width、maxLines=1 分布、圆角分布、空/错误态
> 参数存在性、Preview 深浅覆盖）。对比度 / 溢出结论为按 dp/sp 数值推算，
> 不是实测；真机清单见文末遗留项。

## 1. 总体结论

既有 UI 骨架是整齐的：颜色几乎全部走 `AppColors` + `MaterialTheme.colors`，
状态色语义全界面统一（绿 accent=共享/生效、金 highlightGold=等待/警告、
红 redMain=拒绝/过期/停止/危险、灰 onSurface alpha=未授权/禁用），
卡片 20dp、内嵌行 14–16dp、图标方块 12dp、胶囊按钮的语言一致，
每文件有浅+深 Preview（共 49 个，含新增）。主要问题集中在四类，
本阶段能直接修的已修（见第 3 节）：

1. **可点区域 <48dp 系统性偏小**：返回圆钮 40dp（12 处）、停止胶囊
   36–42dp（5 处）、chip 约 35dp（3 个共用组件）、清空搜索 32dp、
   凭据入口行约 44dp。
2. **硬编码颜色散落**：深金 `0xFF8D6E00` 在 7 个文件重复 9 处；
   观看页底色/控制栏、录制开关、相册占位渐变写死色值。
3. **大字体 / 小屏脆弱点**：固定高度按钮 48dp（大字体截字）、
   手势区固定 288dp（320dp 小屏溢出）、保存库设置 6/5 个 chip 挤一行、
   详情信息行标签固定 84dp、弹窗内容不可滚动（横屏/大字体溢出）、
   观看页底部控制栏 320dp 宽放不下 4 个按钮。
4. **空/错误态不齐**：相册、应用情况页只有空态/无权限态，
   加载失败无处展示（会与空态混淆）；开关行只有开关本体可点，
   标题区点了没反应且无 Switch 语义。

## 2. 逐界面结论表

图例：✅ 良好；🔧 本阶段已修；⚠️ 遗留（见第 4 节）。

| 界面（文件） | 深浅色 | 字体放大 | 小屏 | 空/错误态 | 圆角间距 | 状态色 | 可点≥48 | 文案重叠 |
|---|---|---|---|---|---|---|---|---|
| 互通面板 InteropPanelScreen | ✅🔧金色集中 | 🔧描述行固定高→min | ✅两列 weight | ✅状态徽章齐 | ✅20dp卡 | ✅绿金红灰 | 🔧返回40→48、卡内停止38→48 | ✅省略号 |
| 发起/收到/结果弹窗 ConsentDialogs | ✅ | 🔧弹窗可滚动、时长chip42→48 | 🔧同左 | ✅发送中/拒绝/过期/同意齐 | ✅28dp弹窗 | ✅ | 🔧保存开关整行可点 | ✅ |
| 共享状态条 SharingStatusBar | ✅渐变白字 | 🔧小字化+省略 | 🔧紧凑单行 | —常驻条 | 🔧20→16dp | ✅绿底红停止 | 🔧停止42→48 | 🔧屏蔽小字独立行 |
| 观看页 ViewerScreen | 🔧底色改 AppColors | ✅ | 🔧底栏间距收紧 | ✅等待/连接/拒绝/过期/停止+🔧屏蔽占位 | ✅28dp底栏 | ✅LIVE红/屏蔽金 | 🔧返回40→48 | 🔧副标题省略 |
| 相册 AlbumGridScreen | 🔧占位渐变改 AppColors | ⚠️缩略图字10sp | ✅3列网格 | 🔧补错误横幅+重试 | ✅16dp格 | ✅ | 🔧返回/停止36→48 | ✅ |
| 应用情况 AppUsageScreen | 🔧金色集中 | ✅ | ✅滚动列 | 🔧补错误横幅；空/无权限原有 | ✅20dp卡 | ✅ | 🔧返回/停止→48 | ✅ |
| 保存库主页 VaultHomeScreen | ✅ | ✅LazyColumn | ✅筛选横滚 | ✅空/搜索空/锁定；⚠️无加载错误态 | ✅18dp行 | ✅容量金/红 | 🔧返回/设置/清空32→48 | ✅ |
| 保存库详情 VaultDetailScreen | ✅ | 🔧信息行标签比例宽 | ✅滚动 | ✅各类型占位；⚠️文件损坏态无 | ✅20dp卡 | ✅同意绿/异常红 | 🔧返回→48 | ✅ |
| 保存库设置卡 VaultSettingsCard | ✅ | 🔧chip分行3/行 | 🔧同左 | ✅清空二次确认 | ✅20dp卡 | ✅危险红 | 🔧chip→48（共用件） | ✅ |
| 保存库共用 VaultUiCommon | ✅ | 🔧确认弹窗可滚动 | ✅ | ✅ | ✅ | ✅ | 🔧chip/开关整行 | ✅ |
| 录制开关 RecordingToggle | 🔧底色/金色集中 | ✅ | ✅ | ✅未同意禁用+明示 | ✅18dp | ✅录制红/未同意金 | ⚠️开关行未整行可点 | ✅ |
| 应用锁设置卡+共用件 | 🔧金色集中 | 🔧弹窗/行高 | ✅ | ✅无可用方式警告 | ✅20dp卡 | ✅错误红/警告金 | 🔧返回/chip/凭据行/开关整行 | ✅ |
| 解锁/设密码/设图案 | ✅ | ✅滚动列 | 🔧手势区自适应宽 | ✅错误/锁定倒计时/空方式齐 | ✅ | ✅错误红 | ✅主按钮48 | ✅ |
| 手势绘制 PatternLockView | ✅ | — | 🔧288固定→上限288自适应 | ✅错误抖动 | — | ✅错误红/成功绿 | ✅节点命中区大 | — |
| 电池引导 BatteryGuideScreen | 🔧金色集中 | ✅滚动 | ✅ | ✅状态卡 | ✅ | ✅金警告 | ✅ | ✅ |
| 常设授权设置/编辑 | ✅ | ✅滚动+错误横幅 | ⚠️时间窗两盒并排大字体 | ✅错误态原有 | ✅ | ✅ | 🔧chip/开关整行/保存中min高 | ✅ |
| 常设授权管理 | 🔧金色集中 | 🔧续期弹窗可滚动 | ✅滚动 | ✅空态/撤销确认 | ✅ | ✅生效绿/将到期金/过期红/撤销灰 | 🔧返回→48 | ✅ |
| 常设共用件 StandingUiModels | 🔧金色集中 | 🔧确认弹窗可滚动 | ✅ | ✅横幅四色 | ✅ | ✅ | 🔧chip/开关整行 | ✅ |
| **屏蔽设置卡（新）** masking/MaskingSettingsCard | ✅跟随主题 | ✅开关行min48整行可点 | ✅ | ✅关闭警告/非主人禁用/二次确认 | ✅20dp卡同骨架 | ✅保护中绿/关闭红 | ✅ | ✅ |
| **屏蔽占位（新）** masking/MaskedPlaceholder | ✅深色底同观看页 | ✅ | ✅ | ✅整屏/区域/小字三件 | ✅ | ✅屏蔽金徽章（观看页） | —不可点 | ✅只说大类 |
| **安全说明（新）** masking/SecurityExplainScreen | ✅跟随主题 | ✅滚动 | ✅ | —说明页 | ✅20dp节卡 | ✅金诚实边界卡 | ✅返回48 | ✅ |

## 3. 已修项（文件 + 改法）

### 可点区域 ≥48dp
- 返回/设置圆钮 40→48dp：InteropPanelScreen、AlbumGridScreen、
  AppUsageScreen、ViewerScreen、vault/VaultHomeScreen（3 处）、
  vault/VaultDetailScreen、applock/AppLockUiModels（AppLockBackButton）、
  standing/StandingUiModels（StandingBackButton）。
- 停止胶囊：Album/AppUsage 36→`heightIn(min=48)`、面板卡内停止 38→48、
  SharingStatusBar 42→48（小字化同时保可点区）、ConsentDialogs 时长
  chip 42→48。
- chip 共用件加 `heightIn(min=48)`：vault/VaultUiCommon.VaultFilterChip、
  applock/AppLockUiModels.AppLockChip、standing/StandingUiModels.StandingChip。
- VaultHomeScreen 清空搜索 32→48dp；applock/AppLockSettingsCard
  CredentialEntryRow 加 min 高 48dp。
- 开关行整行可点 + `Role.Switch` 语义（Switch 本体 onCheckedChange=null，
  避免双触发）：VaultSwitchRow、AppLockSwitchRow、StandingSwitchRow、
  ConsentDialogs.SaveConsentRow；新 MaskingSwitchRow 同写法。

### 硬编码颜色
- 新增 `interopGoldContent()`（InteropPanelScreen，与 interopAccentContent
  并列）：深金色值全 UI 只剩这一处定义，替换 7 文件 9 处散落写法。
- ViewerScreen：`Color(0xFF000E0A)`→`AppColors.darkBackground`、
  `Color(0xB30A1512)`→`AppColors.darkSurface.copy(alpha=0.70f)`；
  vault/RecordingToggle 同款替换。
- AlbumGridScreen 占位渐变 4 组写死色→AppColors accent 家族组合。
- 验收扫描：`grep -rn 'Color(0x' ui/` 只剩 interopGoldContent 定义 1 处
  （AppColors 无深金色，属必要例外，已注释）。Color.White/Black 仅用于
  渐变/深色底/红按钮上的前景与阴影，属语义正确用法，保留。

### 字体放大 / 小屏
- 主/次按钮、危险确认、发送中/保存中占位：`height(48)`→`heightIn(min=48)`
  （InteropPanelScreen、ConsentDialogs、VaultUiCommon、StandingUiModels、
  StandingGrantSetupScreen），大字体不截字。
- applock/PatternLockView：`size(288dp)`→`widthIn(max=288)+fillMaxWidth+
  aspectRatio(1)`，小屏收缩不溢出。
- vault/VaultSettingsCard：保留天数 6 chip、容量 5 chip 改每行 3 个
  （chunked(3)+占位 Spacer 对齐），小屏/大字体不截断。
- vault/VaultDetailScreen：信息行标签固定 84dp→weight 0.34/0.66 比例；
  保存同意行标签改 widthIn(min=84)；删 2 个无用 import。
- 弹窗内容加 verticalScroll：ConsentDialogs 四弹窗、VaultConfirmDialog、
  StandingConfirmDialog、StandingRenewDialog、新屏蔽关闭确认弹窗。
- ViewerScreen 底栏：外边距 20→12、内边距 18→14、按钮间距 20→12，
  320dp 宽可放下 4 按钮；副标题补省略号。
- InteropFeatureCard 描述行 `height(34)`→`heightIn(min=34)`。
- 脚注对比度：Album/AppUsage 页脚 alpha 0.5→0.62。

### 空/错误态补齐
- 新增共用 `InteropErrorBanner`（红淡底+警告+可选重试胶囊≥48dp，
  InteropPanelScreen 内 internal）。
- AlbumGridScreen / AppUsageScreen 新增可选参数 `errorText`/`onRetry`
  （默认 null，兼容现有调用），错误态与空态/无权限态明确区分。

### 本阶段新增 UI（任务 2–4 + 追加安全说明）
- `masking/MaskingSettingsCard.kt`：总开关（默认开）+ 敏感应用整屏 /
  OCR 识别 / 相册保存打码三子开关；关总开关二次确认弹窗（明示验证码等
  可能被看到/保存）+ `MaskingSettingsAuditCallback` 审计回调接口；
  `canEdit=false`（非主人）全部禁用并明示；识别非 100%、只能主人调整
  文案；「为什么要屏蔽？」入口行（onOpenSecurityExplain）。
- `masking/MaskedPlaceholder.kt`：观看端整屏占位（深色底、锁图标、
  「敏感内容已屏蔽」+ 原因小字，只说大类不泄露内容）、
  `MaskedRegionBanner` 区域打码提示条、`MaskedStatusHint` 被看端小字。
- `masking/SecurityExplainScreen.kt`（选 ui/masking/ 与设置卡同包，
  入口直达）：四节通俗说明 + 诚实边界卡（木马/root 防不住，
  不写绝对保证）。
- SharingStatusBar 小字化：主文案 14.5→12.5sp 单行、次行 11sp、
  图标盒 38→30dp、圆角 20→16dp、内边距收紧；停止胶囊 ≥48dp；
  新增 `maskedHint` 参数（ActiveSharingItem 同步），屏蔽时小字行
  追加「敏感内容已屏蔽」。
- ViewerScreen 接入占位：新增参数 `maskedReason` / `regionMaskReason`
  （默认 null 兼容现有调用；选参数而非枚举值——屏蔽是 LIVE 子状态
  非终态）。整屏屏蔽优先于 videoContent 渲染，绝不透出最后一帧；
  顶部 LIVE 红徽章换金色「已屏蔽」徽章，副标题明示。

## 4. 遗留项（未修 / 需真机或上层配合）

1. **未真机渲染**：全部结论静态推算。需真机清单：深浅色各界面截图、
   字体放大 1.3/2.0、小屏 320dp、横屏弹窗、TalkBack 遍历开关行与
   状态条、屏蔽占位与真实视频切换帧（确认无最后一帧闪现）。
2. **未编译**（按任务要求）：新文件引用 A 组契约
   `app.paralino.android.interop.masking.{MaskingSettings,MaskReason}`
   （已核对 A 组落地签名一致）；Material2 toggleable/Role、
   CoreAppIcons 图标名（Lock/ShieldLock/VisibilityOff/Search/
   LibraryBooks/InfoCircle/NotificationsActive/PrivacyZone/Key/
   Password/LicenseTicket 均已核对存在）待首次编译确认。
3. **文案硬编码中文**：全 ui/ 未进 moko 字符串资源（既有遗留，
   正式接入抽资源做多语言）；新文件沿用同约定。
4. **缩略图角标 10–10.5sp**（AlbumGridScreen 文件名/时长）低于
   caption 常规下限，大字体下仍小；属照片角标惯例，保留并标注。
5. **maxLines=1 共 54 处**：多为标题/徽章/chip 且带省略号，合理；
   开关行标题单行省略——长标题（如多语言译文）会被截，抽字符串时复核。
6. **RecordingToggle 未整行可点**：禁用时需保留说明可读，整行 toggle
   与「未同意保存」说明的语义合并需真机 TalkBack 验证后再改。
7. **VaultHome 无加载错误态、VaultDetail 无文件损坏态**：需上层先有
   错误状态来源再加参数，本阶段只补了有明确数据流的相册/应用情况页。
8. **常设授权时间窗两盒并排**（StandingGrantSetupScreen）：大字体下
   时间文案可能挤压，需真机看；同理 VaultHome 筛选 chip 横滚无
   边缘渐隐提示（可发现性）。
9. **图标替代映射**：相册/摄像头/麦克风/银行卡等无专用图标，
   沿用既有 CoreAppIcons 近似（映射集中在 iconPainter 函数），
   补图标资源时只改映射。
10. **Switch 本体视觉高度 <48dp**：靠整行 toggleable 补可点区；
    Material2 Switch 无 min touch 保证，真机点按验证。

## 5. 验收证据（静态）

- 硬编码颜色：`grep -rn 'Color(0x' ui/ --include='*.kt'`
  → 仅 InteropPanelScreen.kt:177 interopGoldContent 定义 1 处。
- 48dp：clickable 前置尺寸脚本扫描无 <48dp 目标（3 处误报为 Spacer
  高度，人工核对均为 heightIn(min=48) 行）；`heightIn(min = 48.dp)`
  共 23 处；固定 height 30–47dp 容器扫描为零（Spacer 除外）。
- 圆角分布：20dp×43、16dp×31、12dp×9、18dp×7、14dp×6、28dp×5
  （弹窗）、24dp×4——与 16–20dp 卡片语言一致，无野值。
- Preview：49 个，深浅成对（新文件各含浅+深）。
- git status：本组改动只在 `ui/` 内（工作区另有 A/B 组并行改动，
  不属本组）；未提交、未编译、未部署。
