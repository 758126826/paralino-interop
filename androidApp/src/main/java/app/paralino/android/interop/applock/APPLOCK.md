# 应用锁核心（interop/applock）设计说明

第四阶段 A 组交付：应用锁核心逻辑，不含 UI、不改现有文件。
包名 `app.paralino.android.interop.applock`，minSdk 29 / compileSdk 36。

## 文件清单

| 文件 | 职责 |
|---|---|
| `AppLockModels.kt` | 解锁方式、自动上锁策略、设置、验证结果、生物识别可用性等模型 |
| `CredentialStore.kt` | 密码/PIN 与手势图案的盐+慢哈希存储、错误限流；设置持久化（`AppLockSettingsStore`） |
| `BiometricAuth.kt` | 框架 `BiometricPrompt` 封装：可用性检测、认证、错误码中文映射 |
| `VaultKeyWrapper.kt` | 可选严格模式的主密钥包裹方案（接口+可运行骨架，默认不启用） |
| `AppLockManager.kt` | 统一门面，实现 `vault.VaultAppLock`（isEnabled/isUnlocked/lock） |
| `APPLOCK.md` | 本说明 |

## 与 vault 的对接：保存写入与查看解锁分离

- vault 文件加密：`KeystoreVaultCrypto`，Keystore 别名 `interop_vault_key`，
  AES-256-GCM，**不绑生物识别**（`setUserAuthenticationRequired(false)`），
  原因是已同意会话要在后台落盘保存。
- 本包只做**查看门禁**：打开保存库、查看/导出/删除、改应用锁设置前验人。
- **保存写入路径不查应用锁状态**，锁定期间后台保存照常加密写入，
  解锁后才可查看。接入方不得在保存路径（Recorder/Repository 写入）上
  加 `isUnlocked` 检查，否则后台保存静默失败——这是破坏现有流程。
- `AppLockManager` 实现 `vault.VaultAppLock`，可直接替换
  `InMemoryVaultAppLock` 注入 UI 层，接口不变。

## 铁律与实现要点

- 人脸/指纹只调系统 `android.hardware.biometrics.BiometricPrompt`
  （框架 API 28+），**不新增 AndroidX 生物识别库 依赖**。系统只回
  成功/失败/错误码，应用拿不到生物特征数据；禁止自采人脸模板、
  相机自研识别、无障碍/悬浮窗仿冒弹窗。本包零命中上述做法。
- 允许 `DEVICE_CREDENTIAL`（锁屏密码/PIN/图案）兜底。
  框架组合限制与版本守卫（`BiometricAuth` 内已处理并注释）：
  - `setAllowedAuthenticators` / `canAuthenticate(Int)` 为 API 30+；
    API 29 用 `setDeviceCredentialAllowed(Boolean)` + 无参
    `canAuthenticate()`（设备凭据状态改查 `KeyguardManager.isDeviceSecure`）。
  - `BIOMETRIC_STRONG or DEVICE_CREDENTIAL` 组合要求 API 30+；
    API 29 无法强制强生物识别（Class 3），弹窗可能接受弱人脸。
    产品若要求全版本强生物识别，须在 API 29 禁用生物识别解锁。
  - 允许设备凭据时不能同时设负按钮；CryptoObject 不能与
    DEVICE_CREDENTIAL 组合（设备凭据解不开绑认证密钥）。
  - API 30+ 一律请求 `BIOMETRIC_STRONG`（强生物识别优先）。
- 密码/图案存储：随机 16B 盐 + PBKDF2WithHmacSHA256 600,000 次迭代
  （OWASP 现行建议；平台内置，API 26+），存应用私有 SharedPreferences
  （`interop_applock_credentials`），常量时间比较，入参/派生材料用后清零。
  - 为何不用 Argon2：平台未内置、项目无现成依赖，引入 native 库增加
    体积与审计面；记录带 `algo` 字段预留迁移（校验成功后重存）。
  - 图案：3x3 节点 0-8 序列（4-9 个不重复）规范化为带域分隔前缀的
    数字序列后同样慢哈希；轨迹坐标/时序明文不落盘。密码同理加前缀，
    防两种方式串用。
  - 限流：连续失败计数+锁定截止持久化（重启/杀进程不能绕过）；
    第 5 次失败起锁 30s，之后每次翻倍，上限 15 分钟；锁定期间不做
    校验（正确输入也拒绝）；成功清零。密码与图案共用同一计数，
    防换方式绕过。
  - 慢哈希为阻塞调用（数百毫秒级），须在后台线程执行。
- 自动上锁：`onAppBackgrounded` 记录单调时钟，`onAppForegrounded`
  按策略（立即/1 分钟/5 分钟/手动）判定；进程重启默认锁定
  （解锁态只存内存）。
- 二次验证：导出/删除/改设置可分别要求新鲜验证（成功验证后 60 秒
  窗口内免重复），`requiresReauth(SensitiveAction)` 判定。
- 主密钥包裹（`VaultKeyWrapper`）：默认模式仅 UI 门禁、后台可保存；
  严格模式为随机 DEK + 密码 KEK 包裹 + 生物识别 CryptoObject 包裹
  双包裹，解锁方式变更时重包裹。严格模式代价是锁定期间后台保存
  受限（DEK 不在内存），且密码遗忘+生物识别失效即不可恢复，
  故默认不启用、须用户显式开启并明示。细节见该文件头注释。

## 威胁模型边界

应用锁防的是**顺手翻看**：手机已解锁交给他人、短暂离手、孩子乱点时，
保存库内容不被直接看到/导出/删除；错误限流防在锁定页上在线猜 PIN/图案。

不防（不要向用户承诺）：

- root/已解锁 Bootloader/取证提取：应用私有目录与 Keystore 在
  root 面前强度大幅下降；默认模式下拿到私有目录文件+Keystore 使用权
  即可解密（严格模式可提高这一层门槛，但仍不防运行时内存提取）。
- 机主本人：改系统时间可缩短限流等待（锁定截止用墙钟持久化）；
  清除应用数据即重置应用锁（同时 vault 密钥消失、旧内容不可恢复，
  与 vault 现有预期一致）。
- 离线猜测：拿到凭据记录/包裹串后可离线猜密码，强度靠 PBKDF2
  迭代与密码本身；4 位 PIN 离线可被穷举，UI 应建议 6 位以上 PIN
  或字母密码，图案应避免简单形状（L 形、直线等）。
- 肩窥、录屏、已授权的无障碍服务读取屏幕等系统层风险不在本包范围。

## 接入步骤（后续阶段，本阶段未改任何现有文件）

1. AndroidManifest 增加普通权限 `android.permission.USE_BIOMETRIC`
   （安装时授予，无运行时弹窗）。当前清单尚无此权限，不加则生物
   识别弹窗会失败。**不要**加悬浮窗/无障碍相关权限。
2. 备份规则：将 `interop_applock_credentials` 与
   `interop_applock_settings` 两个 prefs 文件排除出云备份与
   设备迁移（`dataExtractionRules` / `fullBackupContent`），
   避免凭据哈希随备份外流。
3. 构造单例 `AppLockManager(context)`，以 `VaultAppLock` 注入
   vault UI，替换 `InMemoryVaultAppLock`。
4. 锁定页 UI：进入 vault 前查 `isEnabled()/isUnlocked()`，锁定时
   只显示锁定页（不展示标题/缩略图）；按 `availableMethods()`
   展示入口；先查 `lockoutRemainingMs()` 禁用输入并倒计时；
   密码/图案验证在后台线程调 `unlockWithPassword/unlockWithPattern`；
   生物识别调 `authenticateWithBiometric(...)`（主线程拉起）。
5. 生命周期：退后台调 `onAppBackgrounded()`，回前台调
   `onAppForegrounded()` 并按返回值决定是否展示锁定页；
   锁屏广播可直接调 `lock()`。
6. 设置页：设密码/图案（两次输入一致校验在交付 CharArray/IntArray
   前完成，交付后会被清零）→ `setupPassword/setupPattern` →
   `enable()` → 回锁定页验证一次。改设置/关闭/清除前先
   `requiresReauth(SETTINGS_CHANGE)`，需要时先验证。
7. 导出/删除入口前 `requiresReauth(EXPORT/DELETE)`，需要时先验证
   再执行。保存写入路径**不要**加任何应用锁检查。
8. 严格模式（如产品决定启用）：按 `VaultKeyWrapper.kt` 文件头
   接入步骤做 vault 层 DEK 化与文件转加密，并明示后台保存限制；
   未启用时本文件代码不参与运行。

## 真机测试点（未验证项，本阶段未编译未上真机）

- [ ] API 29 设备：生物识别弹窗、设备凭据兜底、弱人脸被接受的
      实际表现；`setDeviceCredentialAllowed` 路径无异常。
- [ ] API 30+ 设备：`BIOMETRIC_STRONG or DEVICE_CREDENTIAL` 组合、
      仅强生物识别、负按钮二选一无 IllegalArgumentException。
- [ ] 未录入指纹/人脸、未设锁屏凭据、无硬件（模拟器）时
      `availability()` 返回值与 UI 引导是否正确。
- [ ] 生物识别连续失败触发系统 LOCKOUT / LOCKOUT_PERMANENT 时
      中文提示与回退密码路径；用户取消静默回锁定页。
- [ ] PBKDF2 600k 迭代在目标机型的解锁耗时（低端机是否可接受，
      必要时调整新记录迭代数——调整前先给 WrappedKey 加迭代字段，
      见 VaultKeyWrapper 注释）。
- [ ] 限流阶梯：5 次失败锁 30s、递增、上限 15 分钟；锁定中杀进程/
      重启后仍锁定；成功后计数清零；改系统时间的影响符合预期。
- [ ] 自动上锁四种策略；进程被杀后重启默认锁定；后台已同意保存
      在锁定期间仍能落盘、解锁后可见（核心回归点）。
- [ ] 二次验证：导出/删除/改设置在已解锁但超 60 秒时重新验证；
      关闭对应开关后不再验证；锁定态下改设置被拒绝。
- [ ] 图案：4 节点下限、重复节点、畸形输入计入失败次数；
      密码长度边界（4/128）。
- [ ] 严格模式骨架（若启用）：密码包裹/解包、生物识别 CryptoObject
      包裹/解包、新增指纹录入后密钥失效走密码兜底重包裹、
      换密码重包裹失败时旧包裹仍可用。
- [ ] USE_BIOMETRIC 权限加入清单后弹窗正常；未加时错误可诊断。
