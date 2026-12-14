# 应用锁 + 电池引导 Compose UI 接入说明（第四阶段 C 组）

> 状态：新增 UI 文件，未编译、未真机验证。本目录只新增文件，未改动任何现有文件。
> 全部界面为「UI 模型 + 回调接口」，中文文案。
> 铁律：锁屏不泄露保存库内容（连数量/容量/成员名都不露）；生物识别不能是唯一
> 解锁方式；至少保留一种可用方式；导出/删除二次验证开关默认开；
> 电池引导如实说明后果与耗电，不夸大、不静默申请。接入时不得弱化。

## 1. 文件清单（`androidApp/src/main/java/app/paralino/android/interop/ui/applock/`）

包名统一 `app.paralino.android.interop.ui.applock`。

| 文件 | 内容 |
|---|---|
| `AppLockUiModels.kt` | UI 侧模型（`UnlockMethod`/`PasswordKind`/`BiometricAvailability`/`AutoLockOption` 四档/`UnlockPurpose`/`AppLockSettingsUiState`/`LockoutState`/`AppLockUnlockUiState`/电池模型/唤醒通知文案常量）、纯函数（强度评估、手势校验、倒计时格式化）、回调接口（`AppLockUnlockCallbacks`/`AppLockCredentialCallbacks`/`AppLockSettingsCallbacks`/`BatteryGuideCallbacks`）、本包共用 UI 件（开关行/chip/横幅/徽章/返回钮） |
| `UnlockScreen.kt` | 解锁页：密码/PIN 输入（掩码+显隐）、手势绘制、人脸/指纹按钮，三者按启用状态展示；错误横幅、锁定倒计时、验证中状态；风格同保存库锁屏 |
| `PatternLockView.kt` | 3×3 手势绘制组件：Canvas+拖动手势、轨迹连线、节点高亮、跳点补选、抬手回调节点序列、错误变红抖动、成功态 |
| `SetPasswordScreen.kt` | 设置/修改密码或 PIN：验旧凭据→输入新→再次确认，强度条+提示、两次一致、新旧不得相同 |
| `SetPatternScreen.kt` | 设置/修改手势：验旧图案→绘制新→再画确认，两次一致校验、不一致变红重画、新旧不得相同 |
| `AppLockSettingsCard.kt` | 设置卡：总开关、三种方式开关+设置/修改入口、自动上锁四档、导出/删除二次验证开关、电池白名单入口；不可用/唯一方式/无兜底时禁用并说明原因 |
| `BatteryGuideScreen.kt` | 电池白名单引导：状态卡、为什么/耗电说明、厂商选择（三星优先）+ 分厂商步骤、打开系统设置/请求白名单/重新检测回调 |

每个界面带浅色 + 深色各一的 `@Preview`（`AppTheme(useDarkTheme = false/true)` 包裹，
与第二/三阶段 UI 一致）。

## 2. 解耦约定（与 A 组核心并行开发）

- 本包**不 import** `interop.applock` 核心包，也不 import 保存库核心包；
  只依赖第二阶段 UI 共用件（`InteropPrimaryButton`/`InteropSecondaryButton`/
  `interopAccentContent`，同模块 internal）、原作者 `CoreAppIcons`、
  `AppColors`/`AppTheme`。零新增依赖：不用 Material3、不用 material-icons、
  不引入 `androidx.biometric`（生物识别弹窗由接入层拉起，UI 只上报点击）。
- 接入层（ViewModel）负责双向映射：核心状态 → UI 模型传入；
  回调意图 → 核心调用 → 回填新状态。UI 不做哈希、不存凭据、不计数失败次数、
  不构造系统 Intent。
- 图标映射集中在 `UnlockMethod.iconPainter()`：密码→`Password`、
  手势→`HandSwipeTouch`、生物识别→`FocusPersonOn`（CoreAppIcons 无指纹/人脸
  专用图标，人脸框语义最接近）；其余用 `Lock/LockOpen/ShieldLock/BatteryFull/
  AccessTime/DownloadArrow/Delete/Visibility/VisibilityOff/CheckCircle/Warning/
  InfoCircle/NotificationsActive/Settings/ChevronLeft/ChevronRight/Check`，
  均为已核对存在的 CoreAppIcons 条目。

## 3. 入口挂载

### 3.1 保存库锁屏替换

现状：`VaultHomeScreen(isLocked = true)` 渲染 `VaultLockedScreen`（单个
「解锁查看」按钮，解锁走系统验证回调）。接入应用锁后二选一：

- **推荐**：上层在 `isLocked` 时直接渲染 `UnlockScreen(purpose = VAULT)`，
  不再走 `VaultLockedScreen`；解锁成功后置 `isLocked = false` 显示保存库主页。
  `onBack` 传返回上一页的回调。
- 若保留 `VaultLockedScreen` 作入口页，其 `onUnlock` 应导航到 `UnlockScreen`，
  不要绕过三种方式的启用状态直接拉生物识别。

应用入口锁（若启用）同理：`UnlockScreen(purpose = APP_ENTRY, onBack = null)`
——不给返回钮，避免绕过。

### 3.2 设置页入口

- `AppLockSettingsCard` 挂在设置页保存库设置卡（`VaultSettingsCard`）下方；
  原保存库设置卡里的「应用锁」单开关与本卡总开关是同一状态，接入时
  **只保留一处**（建议保留本卡，保存库卡的开关行移除或改为跳转本卡），
  避免两处状态不一致。此改动在现有文件里，由接入方执行，本组未改。
- 设置卡「设置/修改密码」→ `SetPasswordScreen`（未设置用 `SET_NEW`，
  已设置用 `CHANGE`）；「设置/修改手势」→ `SetPatternScreen` 同理。
- 设置卡「电池优化白名单」行 → `BatteryGuideScreen`；也可在首次启用互通/
  首次收到唤醒失败时主动引导一次（不要反复弹窗打扰）。

### 3.3 二次验证挂载

- 导出：保存库详情页导出二次确认弹窗确认后，若 `requireForExport` 开，
  先渲染 `UnlockScreen(purpose = EXPORT)`，成功再执行导出；
  取消/返回 = 不导出。
- 删除：同理 `purpose = DELETE`，成功再执行删除。
- 二次验证的解锁**不**应顺带延长保存库解锁有效期（或按核心层策略明确），
  接入时与 A 组确认。

## 4. 与 A 组核心对接点（逐项）

| UI 侧 | 接入层要做的事 |
|---|---|
| `AppLockSettingsUiState` | 从核心设置映射：总开关、各方式已设置/已启用、密码形态、自动上锁档位、二次验证开关；`biometricAvailability` 用 `BiometricManager.canAuthenticate(BIOMETRIC_STRONG or BIOMETRIC_WEAK)` 结果映射（SUCCESS→AVAILABLE，NO_HARDWARE→NO_HARDWARE，NONE_ENROLLED→NOT_ENROLLED，HW_UNAVAILABLE→TEMPORARILY_UNAVAILABLE，其余→UNKNOWN） |
| `onPasswordSubmit` / `onPatternSubmit` | 交核心校验（哈希比对）；成功→导航离开/置解锁态；失败→回填 `AppLockUnlockUiState(errorMessage, lockout)`。错误文案建议带剩余次数（如「PIN 不正确，还可以再试 2 次」），进入冷却时填 `lockout.remainingSeconds`，UI 本地递减显示、核心层权威判定 |
| `onBiometricClick` | 拉 `BiometricPrompt`（标题建议「解锁保存库」，负按钮「取消」；不要开 `setDeviceCredentialAllowed` 绕过自有密码策略，除非产品明确决定）；成功同密码成功路径，失败/取消回填错误文案，保持锁定 |
| `onVerifyOldPassword` / `onVerifyOldPattern` | 核心校验旧凭据；成功置 `oldCredentialVerified = true` 驱动 UI 下一步，失败填 `oldVerifyError`。**页面离开/保存完成后必须重置 `oldCredentialVerified = false`**，否则下次进入修改页会跳过验旧 |
| `onSavePassword` / `onSavePattern` | 核心哈希存储（加盐慢哈希，如 PBKDF2/Argon2，由 A 组定）、置对应 `passwordSet/patternSet = true` 并默认启用该方式、导航返回设置卡；保存期间回填 `isSaving = true` |
| 设置卡各开关回调 | 持久化并回填新 `AppLockSettingsUiState`；核心层复核 UI 规则（至少一种方式、生物识别须有兜底），不信任 UI 禁用状态 |
| `AutoLockOption.delayMillis` | 离开保存库/退后台后按此计时重新上锁；`IMMEDIATELY` = 离开即锁。与现有 `VaultAppLock.lock()` 语义对齐 |
| 手势节点序列 | 编号 0..8 行优先（左上 0、右下 8），最少 4 点（`MIN_PATTERN_NODES`）；核心哈希输入须用同一编号与分隔方式，跳点补选已在 UI 完成，核心不要再补 |
| `BatteryGuideUiState.status` | `PowerManager.isIgnoringBatteryOptimizations(packageName)` → GRANTED/NOT_GRANTED；异常→UNKNOWN。从系统设置返回（ON_RESUME）自动复检并回填 |
| `BatteryGuideUiState.manufacturer` | 按 `Build.MANUFACTURER` 映射（samsung→SAMSUNG，xiaomi/redmi→XIAOMI，huawei/honor→HUAWEI，oppo/oneplus/realme→OPPO，vivo/iqoo→VIVO，其余→OTHER） |
| `onOpenSystemSettings` | `Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`；无此 Activity 时兜底 `ACTION_APPLICATION_DETAILS_SETTINGS`（本应用详情，data = package URI） |
| `onRequestWhitelist` | `Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`（data = package URI）；需 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 权限，且应用商店对该权限有政策审查——不满足时改为只跳设置列表，不要硬申请 |
| `onRefreshStatus` | 重新检测并回填 status（可短暂置 `isRefreshing`） |

凭据明文纪律：回调参数里的密码/节点序列只用于当次校验/哈希，
不落盘、不打日志、不进崩溃报告；UI 侧输入不进 SavedState，
进程重建后输入框为空（预期行为）。

## 5. 唤醒确认通知样式说明

文案常量在 `WakeConfirmNotificationCopy`（标题/正文/按钮），通知层直接引用，
不要另写一份。样式要求：

- **标题**：「互通请求待确认」；**正文**：「有人向你发起互通请求，点开查看并
  决定是否同意。」——不写请求者姓名、不写请求类型（位置/屏幕/相册等）、
  不写保存库数量，锁屏与通知栏可见文案零内容泄露。
- **按钮**：主按钮「查看」（打开应用 → 应用锁（如启用）→ 互通确认弹窗，
  详情只在应用内展示）；次按钮「忽略」（关闭通知，不等于拒绝——请求在
  应用内仍保留到过期，过期状态按第二阶段规则明确展示）。
  **不要**在通知上放「同意」按钮：同意必须在应用内看清请求内容后作出。
- **渠道**：独立通知渠道（如「互通请求」），重要性 HIGH（需要及时唤醒），
  锁屏可见性设为 `VISIBILITY_SECRET` 或至少不显示正文详情；
  图标用应用图标单色版，不用请求者头像。
- **时效**：请求过期后自动撤下通知（`setTimeoutAfter` 或过期时 cancel），
  避免用户点开已过期的请求还以为有效。
- 电池白名单未加入时通知可能延迟——这是 `BatteryGuideScreen` 引导的
  存在理由，通知文案本身不要提电池（避免吓唬），引导入口放在设置里。

## 6. 真机 UI 检查点

1. 三种方式组合矩阵：只密码、只手势、密码+手势、密码+生物识别、
   三者全开——解锁页页签/按钮展示正确，无可用方式时显示兜底提示不白屏。
2. 密码/PIN：掩码、显隐切换、PIN 只收数字且截断到 6 位、输错清空、
   剩余次数文案、冷却倒计时期间全部输入禁用、倒计时归零可重试。
3. 手势：轨迹跟手、跳点补选（0→2 自动连 1、0→8 连 4）、骑士步不补点、
   不足 4 点提示、错误变红抖动后清空、快速滑动不丢点、大字体/小屏下
   288dp 绘制区不溢出。
4. 设置/修改：两次不一致停留在确认步、修改须先验旧（验错不前进）、
   新旧相同被拒、保存后返回设置卡状态更新、再次进入修改页仍需验旧
   （`oldCredentialVerified` 已重置）。
5. 设置卡：关最后一种方式被禁用、生物识别未录入时禁用且原因文案正确、
   无兜底时生物识别开关禁用、总开关关时下方全禁用且状态保留。
6. 生物识别：弹窗拉起/取消/失败回落到密码手势、连续失败系统锁定后
   提示文案与 `TEMPORARILY_UNAVAILABLE` 一致。
7. 电池引导：三星真机按路径能找到「不受限制」与「从未自动休眠」；
   状态检测与系统设置实际值一致；从系统设置返回自动复检；
   「请求加入白名单」弹窗出现或被拒时有手动路径兜底。
8. 深浅色：全部页面深色下文字/轨迹/横幅可读，accent 对比度足够；
   系统字体放大 1.3 倍时按钮文案不截断。
9. 锁屏泄露检查：解锁页与唤醒通知在锁屏状态下不露条目数量、成员名、
   请求类型；最近任务缩略图是否需要 `FLAG_SECURE` 由接入层评估
   （保存库/解锁页建议开启）。

## 7. 未验证项

- 未编译（按任务要求）：Material2 API 签名（OutlinedTextField trailingIcon/
  颜色参数、Switch 颜色）、Canvas/手势 API（detectDragGestures、
  Animatable）、`CoreAppIcons` 图标名、预览渲染均为静态核对结论，
  首次编译需确认。
- 生物识别弹窗、白名单检测与 Intent 跳转、失败计数与冷却策略均在
  接入/核心层，本包只有回调与文案，未接真实实现。
- 厂商菜单路径按各品牌当前主流系统版本编写，未逐机型真机核对；
  文案已声明版本差异并给出搜索兜底。
- 中文文案硬编码，未进 moko 字符串资源；正式接入时应抽到
  `core-resources-moko` 做多语言（与第二/三阶段一致）。
