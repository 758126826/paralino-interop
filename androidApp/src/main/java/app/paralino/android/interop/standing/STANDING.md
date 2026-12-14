# 常设授权（Standing Authorization）— 第四阶段追加 D 组

包名 `app.paralino.android.interop.standing`。本组只新增 `standing/` 目录，
不改现有文件；接入接线（设置 UI、唤醒路径分流、服务器端点）按本文实施。

## 一句话

设备主人在配对/添加设备时一次性在本机设置常设授权：八个功能逐项开关、
是否允许保存、有效期（30 天 / 90 天 / 长期直至撤销）、可选每日时间段
（如 08:00–22:00，支持跨夜）。覆盖范围内的命令到达后**不再弹我方确认窗**，
直接执行；超出范围（未开功能 / 未同意保存 / 已过期 / 不在时间段 / 已撤销）
才弹确认窗。

**铁律**：

1. 常设授权只免「我方确认窗」，**不免系统硬弹窗**。屏幕共享/单帧截屏的
   MediaProjection 系统弹窗每次会话必弹，任何授权/票据/白名单都绕不过
   （系统强制，应用层无合法绕法）。摄像头/麦克风/相册/定位/使用情况访问是
   系统权限：主人首次在系统弹窗授予后后续不再弹，但那是系统权限状态，
   主人在系统设置撤掉后常设授权再全也开不了。
2. 常设授权只能由**设备主人本人在本机**设置/修改/撤销。远程命令（唤醒命令、
   信令、对方发来的任何数据）不得创建或扩大授权；对方与服务器只有主人私钥
   签名的只读副本，改一字节签名失效。
3. 免确认不等于静默：自动执行会话照常有共享中常驻通知 + 状态条
   （`ui/SharingStatusBar`）、双方审计、一键停止当前会话、一键撤销。
   禁止借常设授权做隐藏查看/静默采集。

## 文件清单

| 文件 | 内容 |
|---|---|
| `StandingGrant.kt` | 数据模型：`StandingGrant`（grantId、owner/grantee、scopes、saveAllowed、validity、issuedAt/expiresAt、allowedTimeWindow、version、revoked/revokedAt、signatureBase64）、`StandingValidity`（DAYS_30/DAYS_90/UNTIL_REVOKED）、`AllowedTimeWindow`（跨夜、时区）、结构校验、修改/续期/撤销草稿构造 |
| `StandingGrantStore.kt` | 持久化：`StandingGrantStore` 接口（权威写入/镜像写入分开、按设备对查询、撤销即时生效、版本防回放、到期/续期查询）、`FileStandingGrantStore`（应用私有目录单 JSON、tmp+fsync+rename 原子写）、内存实现（测试） |
| `StandingAuthorizer.kt` | 决策引擎：`evaluate(...)` → `AutoExecute(grant, ticket)` / `NeedConfirmation(reason, grant)`；时间段判定；自动签发短期 `ConsentGrant` 票据；`StandingAudit` 审计条目构造 |
| `StandingGrantCrypto.kt` | 签名/验签接口与 canonical（与中继 grant canonical 对齐）、撤销通知模型 `StandingRevocationNotice`（版本号防重放） |
| `STANDING.md` | 本文 |

## 核心概念：长期策略 vs 单次票据

- **常设授权 = 长期策略**（30 天/90 天/直至撤销），主人本机设置、主人私钥签名。
- **ConsentGrant = 单次会话票据**（短有效期、新 nonce），会话层只认票据。
- 常设授权只是**免确认签发票据的来源之一**：自动执行的票据与手动确认后签发的
  票据同结构、同 canonical、同验签路径，区别仅在签发前是否弹过我方确认窗。
- 自动票据有效期 30 分钟（`SESSION_TICKET_TTL_MS`），且不活过常设授权到期与
  时间段结束（三者取最早）。长会话到期前由会话层重新 `evaluate` 续票：
  条件仍满足无感续上；已被撤销/过期/出时间段则停会话或弹确认。
- 票据 `saveAllowed` = 常设授权 saveAllowed **且** 本次请求 saveRequested（交集）。
  本次没申请保存，票据不带保存权，会话中途不得悄悄开启保存（同 ConsentModels 铁律）。
- `VAULT_SAVE` 不进常设授权的 scopes：保存是独立开关 `saveAllowed`，
  不是第九个功能开关；校验拒绝混入。以保存为命令功能恒判 `NOT_GRANTED`。

## 时序

### 1. 配对时设置（主人本机）

```
主人打开配对/添加设备 → 配对完成（钉住对方公钥）
  → 设置页：八功能逐项开关（默认全关）+ 保存开关（默认关）
            + 有效期三选一 + 可选时间段（默认全天）
  → StandingGrant.createDraft(...) → StandingGrantCrypto.signGrant(主人私钥)
  → store.putLocalAuthoritative(签名授权)        // 同步落盘
  → 审计 standing:created（主人侧）
  → 把签名副本发给对方（信令/中继），对方验签后 putVerifiedMirror
    并记对方侧审计；服务器登记（端点待实现，见下）
```

默认全关是硬要求：配对完成不等于授权任何功能，主人逐项打开才算数。
设置页文案必须明示：开启后对方在有效期内发起该功能将不再弹确认窗直接执行
（屏幕类仍弹系统弹窗），保存开关另行明示「对方可将内容保存到其手机中随时查看」。

### 2. 命令到达 → 决策

```
对方发起功能（唤醒命令/信令）→ 主人设备拉取、解密、校验（既有流程）
  → StandingAuthorizer.evaluate(request, now)
      ├─ AutoExecute(grant, ticket)
      │    → 回执 CONSENTED（语义：已按常设授权同意，非主人刚点确认；
      │      回执 detail 标注 standing，接入层与中继对齐文案）
      │    → 会话层启动：系统弹窗/权限照走（见矩阵）→ 常驻通知+状态条
      │      （标注「常设授权自动执行」+ 一键停止）→ 双方审计
      └─ NeedConfirmation(reason, grant)
           → 弹我方确认窗，文案按 reason 区分：
             NO_GRANT 无常设授权 / NOT_GRANTED 该功能未开 /
             SAVE_NOT_ALLOWED 未同意保存（可只同意查看）/
             EXPIRED 已过期（可顺带续期入口）/
             OUTSIDE_TIME_WINDOW 不在允许时间段 / REVOKED 已撤销
           → 主人同意 → 既有手动签发票据流程（本次同意不自动改常设授权）
           → 拒绝/超时 → 回执 REJECTED/TIMED_OUT（既有状态机不变）
```

判定顺序（先命中先返回）：无记录/非法/验签失败 → 已撤销 → 已过期/未生效 →
功能未开 → 保存未允许 → 不在时间段 → 自动执行。全部 fail-closed：
任何异常都回到弹确认窗，绝不因出错而自动执行。

### 3. 修改 / 续期 / 撤销（主人本机）

```
设置页改开关/时间段/档位 → grant.revisedDraft(...)（version+1）
  → 签名 → putLocalAuthoritative → 审计 standing:modified/renewed
  → 新签名副本同步对方镜像（对方只接受更高 version）
撤销（一键）→ store.revokeLocal(...)（构造撤销版→签名→落盘，同步完成）
  → 同时停掉该对方正在进行的自动执行会话（UI 接线要求，见下）
  → 审计 standing:revoked → 发 StandingRevocationNotice + 撤销版副本
    给对方与服务器（对方验签、按 version 防重放后更新镜像墓碑）
```

- 仅改开关/时间段**不顺带续期**（沿用原 expiresAt）；换档位或显式续期才重算。
- 已过期可续期（`revisedDraft(renew = true)`）；已撤销不可复活，
  重新授权由主人新建（同一设备对沿用同一 grantId、version 继续递增，
  墓碑不删——删墓碑即失去防回放依据）。
- 撤销即时生效指主人本机：落盘后下一次判定必然 `REVOKED`。
  通知对方/服务器只是让对方尽快知道，通知丢失不影响主人侧安全性。
- 撤销按钮必须同时停当前会话：撤销管「以后」，一键停止管「现在」，
  UI 上合并为一个动作避免主人以为撤销了还在播。状态条的一键停止只停
  当前会话、不动常设授权，文案须区分「停止本次」与「撤销常设授权」。

## 系统弹窗矩阵

「我方确认窗」= 本应用的同意弹窗（常设授权可免）；「系统弹窗」= Android 系统
强制弹窗（常设授权**不可免**）；「首次权限」= 系统运行时/特殊权限，
主人首次授予后系统不再弹，撤掉后恢复弹/拒绝。

| 功能 | 我方确认窗（常设覆盖时） | 系统弹窗（每次会话） | 首次权限（授予后不再弹） |
|---|---|---|---|
| 相册 album.read | 免 | 无 | 相册/媒体读取权限（READ_MEDIA_*，按系统版本与授权范围） |
| 屏幕共享 screen.live | 免 | **MediaProjection 必弹** | 无（弹窗本身即每次授权） |
| 单帧截屏 screen.capture | 免 | **MediaProjection 必弹** | 无（同上，一帧一弹） |
| 定位 location.share | 免 | 无 | 定位权限（ACCESS_FINE/COARSE_LOCATION；后台定位另有系统限制） |
| 前置摄像头 camera.front | 免 | 无 | CAMERA 权限 |
| 后置摄像头 camera.back | 免 | 无 | CAMERA 权限（与前置共用） |
| 麦克风 mic.live | 免 | 无 | RECORD_AUDIO 权限 |
| 应用使用情况 apps.usage | 免 | 无 | 「使用情况访问」特殊权限（PACKAGE_USAGE_STATS，系统设置手动开） |
| 保存 vault.save | 由 saveAllowed 开关决定（关→弹确认单独问保存） | 无 | 无（保存到对方手机保存库，无系统弹窗；导出到应用外另走系统分享） |

注：

- 屏幕类是唯一「常设授权开了也每次弹系统窗」的功能，设置页与确认窗文案
  必须提前告诉主人，避免误以为设置坏了。主人不在手机旁时屏幕类命令会卡在
  系统弹窗直到超时——这是系统设计，不是缺陷，不得用无障碍等手段绕过。
- Android 14+ 前台服务（camera/mic/mediaProjection 类型）启动限制照常适用：
  自动执行路径同样需要满足系统对 FGS 启动与权限的要求，常设授权不豁免。
- 权限被撤/未授予时会话启动失败：回执 FAILED 并审计，不得静默重试索权；
  主人下次打开应用时在设置页提示补权限。

## 签名与 canonical（与中继对齐）

已读 `paralino-relay/server.js` 的 `canonicalTicket` 核对，约定一致：
固定键序紧凑 JSON、scope 用 wireName、saveAllowed 布尔字面量且显式出现、
epoch 毫秒数字、签名 Base64 单独承载、Ed25519 + SPKI DER 公钥（Base64）。

常设授权 canonical（字段序固定，改序即全部旧签名失效）：

```json
{"type":"standing-grant","grantId":"...","ownerDeviceId":"...","granteeDeviceId":"...",
 "scopes":["album.read","mic.live"],"saveAllowed":false,"validity":"DAYS_30",
 "issuedAt":1765000000000,"expiresAt":1767592000000,
 "allowedTimeWindow":{"startMinuteOfDay":480,"endMinuteOfDay":1320,"timeZoneId":"Asia/Shanghai"},
 "version":1,"revoked":false,"revokedAt":null}
```

- scopes 按 wireName 字典序；null 显式输出；`type` 做域分隔，
  常设授权/撤销通知/会话票据三类签名互不可挪用。
- 撤销通知 canonical：`{"type":"standing-revocation","grantId":...,"ownerDeviceId":...,
  "granteeDeviceId":...,"version":N,"revokedAt":...}`，version 为撤销后版本号。
- 验签公钥必须来自配对时钉住的主人公钥，不得用消息自带公钥。
- 自动执行票据 canonical 与中继 `canonicalTicket` 逐字节一致
  （`StandingCanonical.consentTicketBytes`），中继 `/grant/verify` 可直接验。

### 服务器端点（待实现，本组未改中继）

中继目前只有会话票据 `POST /grant/verify`。建议后续追加（实现时按上 canonical 验签）：

- `POST /standing/grant`：登记/更新常设授权副本（验签 + version 单调递增才接受）。
- `POST /standing/revoke`：撤销通知登记（验签 + version 防重放）。
- 服务器登记仅作辅助（对方查询状态、票据校验参考）；真实执行判定永远在
  主人设备，服务器说「有效」不能让主人设备自动执行，服务器被攻破也不能
  伪造授权（无主人私钥）。

## 审计事件清单

双方各存一份（append-only，既有 AuditLog）。现有 `AuditAction` 无常设专用动作，
本组以映射 + detail `standing:` 前缀落地，接入层加专用枚举时按前缀迁移：

| 事件 | AuditAction | detail 前缀 | 谁记 |
|---|---|---|---|
| 授权创建 | GRANTED | `standing:created` | 主人创建时；对方收到镜像时 |
| 授权修改（开关/时间段/档位） | GRANTED | `standing:modified` | 同上 |
| 续期 | GRANTED | `standing:renewed` | 同上 |
| 撤销 | STOPPED | `standing:revoked` | 主人撤销时；对方收到通知时 |
| 到期自动失效 | STOPPED | `standing:expired` | 主人判定/提醒调度发现过期时（每版本只记一次，调用方去重） |
| 自动执行（免确认签发票据） | GRANTED | `standing:auto-execute` | 主人判定通过时（Authorizer 内置）；对方收到票据/会话开始按既有 STARTED 记 |
| 需确认（超出常设范围） | REQUESTED | `standing:need-confirmation reason=...` | 主人判定未通过时（Authorizer 内置） |
| 一键停止当前会话 | STOPPED | `standing:session-stopped` | 主人点停止时；对方会话结束按既有 STOPPED 记 |
| 保存（saveAllowed 会话内） | VAULT_SAVED 等 | 既有口径 | 既有保存库审计，不变 |

detail 只写 grantId/version/开关摘要/reason，禁止写内容、理由原文、密钥。

## 续期提醒策略

- 限期授权（30/90 天）：到期前 **7 天**首次提醒、到期前 **1 天**再提醒、
  到期当天告知已失效（`StandingGrant.renewalReminderAt` = 到期前 7 天，
  `store.listRenewalDue` 供调度查询；1 天/当天由调度层按 expiresAt 计算）。
- 提醒只发主人本机（本地通知/设置页角标），不经服务器、不打扰对方；
  文案写清对方、已开功能、到期时间，带「续期」「撤销」「忽略」入口。
  忽略后不再重复轰炸（同一版本每档只提醒一次，调度层记已提醒标记）。
- 到期自动失效无需主人操作：判定层直接判 EXPIRED 回到弹确认窗；
  提醒只是避免主人误以为还免确认。长期授权不提醒（无到期），
  但设置页应常显「长期有效直至撤销」并提供一键撤销。
- 续期入口同时出现在：提醒通知、设置页、以及 EXPIRED 确认窗
  （主人确认本次的同时可顺带续期，但续期动作本身仍是主人本机显式操作，
  不得因点了「同意本次」就默认续期）。

## 时间段判定说明

- 左闭右开 `[start, end)`，分钟粒度；`start > end` 为跨夜
  （22:00–06:00 = 当晚 22:00 至次日 06:00，06:00:00 起不再允许）。
- 时区显式存入授权（主人设置时设备时区），判定按存下时区，不随设备
  当前时区漂移；改时区由主人编辑授权（新版本重签）。
- 夏令时：墙上时间判定以 java.time 时区规则为准，跳时/回拨当天窗口
  实际长度增减一小时，属预期；票据到期封顶用近似换算（见
  `AllowedTimeWindow.windowEndApproxMs`），误差只影响会话提前结束或
  多跑到下一次续票判定，不会把段外误判为段内放行新会话。
- 设备时钟被改：判定以主人设备时钟为准（本机策略本机时钟），
  时钟异常最多让主人自己的授权提前/延后生效，不产生越权；
  issuedAt 在未来时判 EXPIRED 弹确认，不自动执行。

## 存储与防回放

- 主人权威存储与对方镜像同为 `FileStandingGrantStore`
  （应用私有目录单 JSON，原子写；接入时排除出备份/迁移规则——
  授权随设备走，恢复到新设备不应自动生效，新设备由主人重新设置）。
- 每设备对一份现行记录含墓碑；写入要求 grantId 一致且 version 严格递增，
  旧版/等版/换 ID 一律拒绝。撤销后重放旧未撤销版本复活不了。
- 权威写入只接受 owner == 本机；镜像写入只接受 grantee == 本机且
  owner != 本机（外部副本不能改本机权威状态）。镜像写入前调用方必须验签。
- 文件损坏 fail-closed：读按无记录（弹确认窗），写拒绝覆盖保现场，
  主人在设置页手动重置（接入层 UI）。

## 接入接线清单（后续组）

1. 设置 UI：配对完成页 + 成员详情页入口；八开关默认关、保存默认关、
   有效期三选一、时间段可选；文案明示免确认后果与屏幕类系统弹窗。
2. 唤醒/信令路径：解密校验后先 `evaluate`，AutoExecute 走会话启动 +
   回执（detail 标注 standing），NeedConfirmation 走既有确认窗。
3. 状态条/常驻通知：自动执行会话标注来源；一键停止只停会话；
   设置页撤销同时停会话。
4. 签名实现：接既有加密体系（Ed25519、SPKI DER 公钥 Base64 与中继一致），
   注入 `StandingSigner/StandingVerifier`；Authorizer 注入验签与审计。
5. 副本同步：创建/修改/撤销后把签名副本 + 撤销通知发对方（及服务器，
   待端点）；对方验签后镜像落盘并记审计。
6. 续期提醒调度：本地通知（到期前 7 天/1 天/当天），每版本每档一次。
7. 中继端点：`POST /standing/grant`、`POST /standing/revoke`（验签+版本防重放）。

## 真机测试点

1. 配对后默认全关：对方发起任一功能仍弹确认窗。
2. 只开相册：相册免确认直达；屏幕/摄像头等未开功能仍弹确认窗。
3. 开屏幕共享：我方确认窗不弹，但 MediaProjection 系统弹窗每次都弹；
   主人不点系统弹窗则会话不开始、超时回执正确。
4. 摄像头/麦克风：首次系统权限弹窗出现，授予后后续免确认+免系统弹；
   在系统设置撤掉权限后自动执行失败并回执/审计，不静默重试。
5. 保存开关关 + 对方申请保存：弹确认且可只同意查看；保存开关开 +
   对方申请保存：免确认且可保存，双方 VAULT_SAVED 审计齐全；
   对方未申请保存时票据不带保存权，会话内无保存入口。
6. 时间段 08:00–22:00：段内免确认、段外弹确认（reason 文案正确）；
   跨夜 22:00–06:00：23:00 与 05:00 免确认、12:00 弹确认；
   边界 22:00:00 整点判段外。改设备时区后仍按授权内时区判定。
7. 有效期：改系统时间到到期后判 EXPIRED 弹确认；到期前 7 天/1 天
   提醒各出现一次；续期后恢复免确认且 version 递增。
8. 一键停止：自动执行会话中点状态条停止，会话立即结束、常设授权不变，
   下次命令仍可自动执行。
9. 一键撤销：撤销后正在进行的会话被停、下次命令弹确认（REVOKED 文案）；
   对方收到撤销通知后镜像更新；重放撤销前的旧授权副本被拒绝。
10. 篡改镜像副本任一字段（多开一个功能/改 saveAllowed/延长期限）：
    验签失败被拒绝；远程命令尝试创建/扩大授权无任何入口生效。
11. 长会话续票：会话超 30 分钟无感续上；中途撤销/到期/出时间段后
    续票被拦，会话停止或弹确认，不无限跑下去。
12. 杀进程/重启后授权状态保持；文件损坏时回到弹确认窗且设置页可重置；
    备份恢复到新设备后授权不自动生效。
13. 双方审计对账：创建/修改/撤销/到期/自动执行/停止事件双方齐全，
    detail 无内容与密钥。

## 未验证项（本组范围）

- 未编译、未跑单元测试（本组只写新目录，不提交不编译不部署）；
  逻辑为静态自查，接入时需补判定矩阵/跨夜/canonical 逐字节的单测，
  并与中继 Node 侧对同一组向量互验 canonical 与签名。
- 签名实现（Ed25519 具体库、公钥编码）未接，接口已按中继口径定死。
- 设置 UI、唤醒分流、状态条标注、续期提醒调度、服务器端点均未实现，
  按上文接线清单后续组落地。
