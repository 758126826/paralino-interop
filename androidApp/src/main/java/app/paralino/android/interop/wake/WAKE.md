# 服务器唤醒 / 低功耗后台（第四阶段 B 组）

> 状态：骨架代码，未编译、未真机验证。本目录只新增文件，未改动 fork 其他文件，
> 未改 Manifest、未填任何真实凭据。接入时按本文接线。
>
> 铁律：**禁止静默唤醒开摄像头/麦克风/屏幕**。唤醒只弹确认，对方在确认界面
> 明确同意后才走 ConsentGrant 签发 + 系统权限/MediaProjection 弹窗 + 会话启动。
> 无常驻轮询、无保活黑科技（双进程/无障碍/悬浮窗保活全禁）。

## 1. 文件清单

| 文件 | 内容 |
|---|---|
| `WakeModels.kt` | WakeCommandType（八功能 scope + LOCATION_REFRESH，vault.save 不可唤醒）/ WakeCommand（加密载荷、issuedAt/expiresAt、nonce、结构校验）/ CommandReceiptStatus 状态机（QUEUED/DELIVERED/WOKEN/CONSENTED/REJECTED/EXPIRED/TIMED_OUT/FAILED 合法迁移校验）/ PushWakeHint 最小推送载荷（只带 commandId+类型提示） |
| `WakeCommandClient.kt` | OkHttp 拉取待处理命令、回执上报、nonce 防重放（ProcessedNonceStore 持久化接口）、过期丢弃、解密后与 ConsentRequest 核对、WakePayloadCrypto/WakeConsentPresenter 接口、发起方 enqueue/queryStatus |
| `WakeNotificationPresenter.kt` | 全屏意图通知（USE_FULL_SCREEN_INTENT、Android 14 `canUseFullScreenIntent` 检查、被拒降级高优先级通知）、查看并确认/拒绝 PendingIntent、通用文案不泄露细节、超时撤销、WakeLockGuard 限时持有（acquire 带超时、finally 释放）、WakeActionReceiver |
| `PowerPolicy.kt` | 功耗策略常量与判定：无轮询、无保活、命令 TTL 上限 10 分钟、确认超时 60 秒、WakeLock 上限 60 秒、Doze 行为 |
| `WAKE.md` | 本文：接线说明、时序、厂商限制、真机测试点 |

中继侧对应实现：`paralino-relay` 的 `/command` 命令队列端点（见其 README）。

## 2. 功耗策略

- **平时不醒**：不设周期 AlarmManager、不做 WorkManager 周期拉命令、不为等命令
  长连中继 WS。平时只有原有推送通道（UnifiedPush 分发器 / FCM / direct 版
  NotificationSocketService）+ 可选的原有定位 FGS（Paralino 本来就有的，
  不是为唤醒新加的）。`PowerPolicy.POLLING_ALLOWED=false`、
  `KEEP_ALIVE_TRICKS_ALLOWED=false`，接入时不要改。
- **心跳仅 WS 已连接时**：信令 WS 只在会话期间连接（RelaySignalingClient
  pingInterval 25s），会话结束即断开；direct 版通知 WS 是原作者既有实现，
  沿用其连接/心跳策略，本模块不新增连接、不改其心跳。
- **命令到达短时唤醒**：推送到达 → WakeLockGuard 限时持有（≤60s）→
  拉命令（单次超时 15s）→ 解密校验 → 弹确认 → 回执 WOKEN → 释放 WakeLock。
  确认等待期间不持 WakeLock（通知由系统托管）；同意后进入正常会话
  （FGS 常驻提示），拒绝/超时撤通知回睡；会话结束释放 FGS 与 WS。
- **Doze / App Standby**：FCM 高优先级 data 消息可短暂穿透 Doze 唤醒
  （有配额，滥发会被降级为普通优先级——ParalinoFcmService 已有
  deprioritized 检测）；UnifiedPush 取决于分发器（ntfy 等自有长连接，
  耗电在分发器侧）；普通优先级推送与网络会被延迟到维护窗口，
  命令可能因此过期——这是可接受的失败模式：回执 EXPIRED，
  发起方重新发起，不用轮询/保活对抗系统。
- **不索取忽略电池优化为默认**：只在用户主动开启唤醒功能且实测唤不醒时，
  引导其自愿设置（见第 5 节厂商路径），文案说明代价，不反复弹窗。

## 3. 推送接线说明（复用原作者入口，不另起推送注册）

唤醒不注册新的推送通道、不填真实凭据；只在原有入口的回调里多转交一步。
推送载荷最小化：只带 `commandId` + `typeHint`（PushWakeHint），
不带理由/昵称/内容；无载荷推送（原有「有新消息」信号）时 hint 传 null，
客户端拉取全部待处理命令。

### 3.1 direct 版 UnifiedPush

入口：`androidApp/src/direct/.../notification/UnifiedPushEventService.kt`
的 `onMessage(message, instance)`，现有逻辑是 `pushProvider.syncPushNotifications()`。
接入时在其后（或并行）转交，message.content 为推送字节，约定为
PushWakeHint 的 JSON（`{"commandId":...,"typeHint":...}`），解析失败按 null 处理：

```kotlin
override fun onMessage(message: PushMessage, instance: String) {
    pushProvider.syncPushNotifications()          // 原有逻辑不动
    // 新增：唤醒转交。onMessage 在后台线程回调，仍须用 goAsync/协程承接网络拉取，
    // WakeLockGuard 限时持有，处理完释放回睡；禁止在此启动任何采集。
    wakeEntryPoint.onPushWake(parseHintOrNull(message.content))
}
```

endpoint 注册仍走原有 `onNewEndpoint` → `IPushProviderManager.syncPushToken()`
流程不变；中继 webhook 指向该 endpoint 的配置在部署侧完成（env），
代码里不写真实 endpoint/密钥。

### 3.2 playStore 版 FCM

入口：`androidApp/src/playStore/.../notification/ParalinoFcmService.kt`
的 `onMessageReceived(message)`，现有逻辑是 `syncPushNotifications()` +
deprioritized 日志。接入时从 `message.data` 取 hint 转交：

```kotlin
override fun onMessageReceived(message: RemoteMessage) {
    // 原有逻辑不动（syncPushNotifications / deprioritized 日志）
    val hint = PushWakeHint.fromDataMap(message.data)   // 只认 commandId/typeHint
    if (hint != null) wakeEntryPoint.onPushWake(hint)   // 后台执行 + WakeLockGuard
}
```

服务端发 FCM 时用 data 消息、高优先级、只带 commandId/typeHint 两个键；
不要用 notification 消息（系统托盘展示会绕过确认逻辑且文案可能泄露）。
FCM 凭据在部署侧（中继 webhook 转发到自有推送服务时配置），代码不填。

### 3.3 direct 版 WebSocket 已连接时直达

direct 版 NotificationSocketService / PushServiceWebSocketManager 已有
通知 WS 长连接时，中继在 POST /command 后若发现目标设备在任一信令房间
在线，会直发 `{"type":"wake.command","commandId":...,"typeHint":...}`
最小消息（响应 `pushTriggered:true, wsDelivered:true`）。
接入时在既有 WS 消息分发处识别 `type == "wake.command"` 并转交
`wakeEntryPoint.onPushWake(hint)`；WS 未连接则靠 UnifiedPush/FCM，
两者都不可用时命令仅暂存（pushTriggered=false），用户下次打开应用时
补拉（已过期则丢弃回执 EXPIRED）。不为唤醒新增长连接。

### 3.4 wakeEntryPoint 约定（接入层实现）

```kotlin
// 伪代码：Koin 注入 WakeCommandClient + WakeLockGuard，后台作用域执行
fun onPushWake(hint: PushWakeHint?) {
    scope.launch(Dispatchers.IO) {
        wakeLockGuard.withWakeLock {          // ≤60s，finally 释放
            runCatching { wakeCommandClient.onPushWake(hint) }
        }
    }
}
```

应用启动/回到前台时也应补拉一次（`onPushWake(null)`），覆盖推送丢失；
这是事件驱动补拉，不是轮询。

## 4. Manifest 接入改动（接入时手动改，本骨架未改）

```xml
<!-- 全屏意图通知：Android 14+ 默认仅来电/闹钟类自动授予，
     其他应用须用户在系统设置手动授予，代码已做 canUseFullScreenIntent 检查与降级 -->
<uses-permission android:name="android.permission.USE_FULL_SCREEN_INTENT" />

<!-- 短时 WakeLock（normal 权限）：仅拉命令+弹确认期间限时持有 -->
<uses-permission android:name="android.permission.WAKE_LOCK" />

<!-- 通知「拒绝」/划掉动作接收器：只认本应用 PendingIntent -->
<receiver
    android:name=".interop.wake.WakeActionReceiver"
    android:enabled="true"
    android:exported="false" />
```

确认界面 Activity 由接入层提供并声明 `exported=false`；
`POST_NOTIFICATIONS` 已有（API 33+ 须运行时申请，被拒时 presenter
返回 NOTIFICATION_PERMISSION_DENIED，命令超时回执，不静默开始会话）。
Google Play 对 USE_FULL_SCREEN_INTENT 有政策审核（限来电/闹钟等场景申报），
上架前须评估：若审核不通过，降级路径（高优先级通知）就是正式形态，
功能不依赖全屏意图才能工作。

Android 14+ 后台启动限制提醒：camera/mic/mediaProjection 类型 FGS
在后台启动受限、须用户交互（如点击通知进入前台后启动）。
本设计天然满足：用户点通知 → 确认界面（前台）→ 明确同意 → 系统弹窗 →
启动对应 FGS。任何「推送到达直接 startForegroundService 采集」的改法都禁止。

## 5. 厂商杀后台真实限制与白名单手动设置路径

真实边界：国产厂商（小米/华为/荣耀/OPPO/vivo 等）与三星的省电策略会
杀后台、限制自启动、延迟或拦截推送与全屏意图；应用被「强行停止」后
任何推送都唤不醒（系统级行为，无解，也不应绕）。FCM 在无 Google 服务的
设备上不可用，direct 版靠 UnifiedPush 分发器（分发器本身也可能被杀）。
以下路径只能引导用户手动设置，代码不能代开（无障碍代点禁止）：

- **三星 One UI**：设置 → 应用程序 → Paralino → 电池 → 选择「不受限制」；
  设置 → 电池和设备维护 → 电池 → 后台使用限制 → 将 Paralino 加入
  「永不自动休眠的应用程序」；确认「睡眠应用程序/深度睡眠应用程序」
  列表里没有 Paralino。Android 14+ 全屏通知：设置 → 应用程序 →
  Paralino → 通知 → 全屏通知 → 允许（或用
  `WakeNotificationPresenter.fullScreenIntentSettingsIntent` 直达）。
- **小米 HyperOS/MIUI**：设置 → 应用设置 → 应用管理 → Paralino →
  省电策略选「无限制」；自启动管理中允许 Paralino（及 UnifiedPush
  分发器）自启动；通知管理允许横幅/锁屏通知。
- **华为/荣耀**：设置 → 应用和服务 → 应用启动管理 → Paralino 关闭
  「自动管理」，手动开启自启动/关联启动/后台活动。
- **OPPO ColorOS**：设置 → 应用 → Paralino → 耗电管理 → 允许后台运行；
  自启动管理允许。
- **vivo OriginOS**：设置 → 应用与权限 → 权限管理 → 自启动允许；
  电池 → 后台耗电管理选「允许后台高耗电」。
- **通用**：设置 → 应用 → Paralino → 电池 → 不受限制（Android 原生路径）；
  通知权限与全屏通知权限在应用通知设置内。

引导原则：只在用户主动开启互通唤醒、且真机实测唤不醒时展示对应厂商路径
（按 Build.MANUFACTURER 分流），说明「不设置也能用，只是对方发起时
可能要等你打开应用才看到」；不反复弹窗、不吓唬、不默认索取。

## 6. 时序图（文字版）

```
发起方 A                中继 relay                 目标方 B（息屏/后台）
  │ POST /command          │                            │
  │ (密文载荷+nonce+过期)   │                            │
  │ ─────────────────────▶ │ 暂存 QUEUED                │
  │                        │ 触发推送（最小载荷）         │
  │                        │  WS在线直达 / webhook        │
  │                        │ ──{commandId,typeHint}───▶ │ 推送通道唤醒进程
  │                        │                            │ WakeLock 限时持有
  │ GET /command/:id       │ GET /command?device=B      │
  │ (查状态: QUEUED)        │ ◀───────────────────────── │ 拉取命令
  │                        │ 推进 DELIVERED              │ 解密校验+nonce 防重放
  │                        │ POST .../receipt WOKEN     │ 弹确认通知（全屏/高优先级）
  │                        │ ◀───────────────────────── │ 释放 WakeLock
  │                        │                            │ 用户点「查看并确认」
  │                        │                            │ → 确认界面（范围/理由/保存明示）
  │                        │         同意 │ 拒绝 │ 超时60s│
  │                        │ POST receipt CONSENTED/    │
  │                        │   REJECTED/TIMED_OUT       │
  │ GET /command/:id       │ ◀───────────────────────── │
  │ (看到结果)              │                            │
  │ 同意后：consent.grant / session.start 走信令，系统弹窗后才启动采集 FGS
  │ 拒绝/超时/过期：不启动任何采集，双方记审计，B 回睡
```

失败分支：推送未触发（pushTriggered=false）→ B 下次打开应用补拉；
命令过期 → 中继推进 EXPIRED、拉取不再返回；解密/校验失败 → 回执 FAILED；
nonce 重放 → 本地静默丢弃不重复弹确认。

## 7. 真机测试点

- [ ] **杀后台推送唤醒**：B 划掉最近任务（非强行停止）→ A 发起 →
      B 收到确认通知（锁屏全屏拉起 / 解锁 heads-up）；点确认进界面，
      同意后才出现系统权限/MediaProjection 弹窗，拒绝后无任何采集启动。
- [ ] **强行停止**：B 被强行停止 → A 发起 → B 无反应、A 查状态停在
      QUEUED→EXPIRED（预期行为，验证不假装送达）；B 手动打开应用后补拉
      （未过期则弹确认，已过期丢弃）。
- [ ] **Doze**：`adb shell dumpsys deviceidle force-idle` 进入 Doze →
      A 发起 → 记录 FCM 高优先级是否唤醒、UnifiedPush 分发器表现、
      命令是否过期回执 EXPIRED；`adb shell dumpsys deviceidle unforce`
      恢复。另测 App Standby bucket 降级（`adb shell am set-standby-bucket`）。
- [ ] **Android 14+ 全屏权限**：未授予 USE_FULL_SCREEN_INTENT 时降级
      高优先级通知且不崩溃；授予后锁屏全屏拉起；中途收回权限后下一次
      自动降级。通知权限被拒时无通知、回执 TIMED_OUT/EXPIRED、无采集。
- [ ] **拒绝/超时回执**：点通知「拒绝」→ A 查到 REJECTED；划掉通知 →
      TIMED_OUT；不处理 60 秒 → 通知自动撤销、TIMED_OUT；确认界面
      停留超 deadline 后点同意应无效（界面核对 deadline）。
- [ ] **重放与过期**：同一命令重复推送只弹一次确认；过期命令不弹、
      回执 EXPIRED；篡改载荷/元数据回执 FAILED 不弹确认。
- [ ] **功耗观察**：静置一夜前后对比
      `adb shell dumpsys batterystats --charged <package>` 与
      `adb shell dumpsys batterystats --checkin` 中本应用 wakelock 时长；
      `adb shell dumpsys power | grep -i paralino` 确认无残留 WakeLock；
      确认无周期唤醒（batterystats 中 alarm/wakeup 计数不随时间线性增长）。
      唤醒一次的 wakelock 时长应在秒级（拉取+弹通知），远低于 60s 上限。
- [ ] **厂商机型**：三星（One UI）+ 至少一台国产机型，按第 5 节路径
      设置前后各测一次唤醒成功率，记录真实结果，不承诺必达。
- [ ] **会话结束释放**：同意进入会话后结束会话 → FGS 通知消失、
      WS 断开、无残留 WakeLock（dumpsys power 核对）。

## 8. 未验证项与已知限制

- 未编译、未真机：androidx.core NotificationCompat 传递依赖可见性、
  API 34 `canUseFullScreenIntent` / `ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT`
  签名、OkHttp 5.x API 均需首次编译确认。
- 中继 `/command` 与其他端点一样尚无设备鉴权：知道 deviceId 即可拉取/
  上报回执（载荷是密文，拉走也解不开；但可伪造回执骚扰、刷命令占队列）。
  已有缓解：每设备上限、速率限制、nonce 去重、短 TTL、载荷不透明。
  上线前应给中继加设备鉴权（短期令牌），客户端已预留 Authorization 头。
- 推送触发只是接口钩子：中继配置 webhook/UP endpoint 后 POST 最小载荷，
  未配置则仅暂存并在响应标注 pushTriggered=false；FCM/UnifiedPush 的
  真实凭据与发送服务由部署侧配置，代码与本文均不含真实凭据。
- WakeConsentRuntime 为内存注册表：进程被杀后待确认请求不恢复
  （设计如此，恢复必须重新发起、重新确认）。
- 全屏意图在 Android 14+ 非来电/闹钟应用默认不授予、Play 政策审核严格，
  降级高优先级通知是常态路径，产品文案不要承诺「必定全屏弹出」。
