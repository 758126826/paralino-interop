# 付费安卓接入说明（第六阶段 B 组 + 第七阶段 B 组）

> 状态：核心代码已写，未编译、未真机验证（工具链未装）。本目录只新增文件，
> 未改动现有文件（INTEGRATION.md 增补除外）。
> 设计系统：UI 层用 Material2 / AppColors（见 ui/InteropPanelScreen.kt），
> 本目录是数据 / 逻辑层，不含 Compose 界面；付费页 UI 由上层按本文时序接。

## 1. 定版方案

- 收费：摄像头（前置 / 后置）+ 屏幕（实时 / 截屏）¥50 买断（5000 分 CNY，
  商品 `paid_features_v1`，令牌 `expiresAt=0` 永久）。
  免费：位置、相册、麦克风、应用情况、保存库动作本身。
  付费范围可配置（`PaidFeatureConfig`），默认如上。
- **主方案：交易单号提交（第七阶段 B 组定版）**。用户无营业执照，
  微信 / 支付宝官方商户暂不开通，Young 用个人收款码收款；个人码无官方
  验单接口，服务器不能向微信/支付宝核实单号真伪。Young 选定
  「先自动开通、事后核查」：扫码付 ¥50 → 账单复制交易单号 →
  付费墙提交 → 服务器格式/防重检查通过即签发令牌自动开通 →
  Young 事后对照账单核查，虚假单号查实封禁权益（撤销机制）。
  文案铁律：如实提示「提交交易单号后自动开通；请勿提交虚假单号，
  查实将封禁权益」，不得声称服务器向渠道核实真伪。
- **激活码兑换保留**为并行入口（Young 手动发码时用），与提交单号二选一。
- **官方支付骨架保留、默认关**：`BillingConfig.officialPaymentEnabled=false`，
  `WechatPayProvider` / `AlipayProvider` 返回 `NotConfigured`，
  UI 隐藏微信 / 支付宝入口，只显示激活码兑换 + 购买指引。
  将来办营业执照 / 个体户并开通商户后，按第 7 节启用。
- 铁律：付费 ≠ 对方同意。互通确认 / 常设授权 / 屏蔽 / 保存同意全部照常，
  `PaywallGate` 只管本机权益。买了也不能跳过对方弹窗；
  没买则在发起请求前先进付费页，不先打扰对方。

## 2. 文件清单（interop/billing/）

| 文件 | 内容 |
|---|---|
| `BillingModels.kt` | Product（paid_features_v1 / 5000 分 / CNY）、Entitlement（状态 未购/已购/过期/退款撤销、来源 order/license）、OrderState、PayProvider、PayParams、PaidFeatureConfig、BillingConfig（officialPaymentEnabled 默认 false） |
| `PaywallGate.kt` | isPaidFeature / check（放行/需付费/已过期/已撤销）、录制按会话 scope 判定；免费直接放行 |
| `EntitlementStore.kt` | 令牌解析 + Ed25519 验签（parasodium）、canonical 严格比对、Keystore 加密存储、每次加载重验签、公钥 pinning、离线宽限 / 撤销记录、包签名辅助检查 |
| `PaymentProvider.kt` | 官方支付接口、调起/回调结果、回调注册表、OfficialPaymentConfig |
| `WechatPayProvider.kt` | 微信骨架：PayReq 字段映射、errCode 映射、WXEntryActivity 接入注释；未接入返回 NotConfigured |
| `AlipayProvider.kt` | 支付宝骨架：orderString 透传、resultStatus 映射；未接入返回 NotConfigured |
| `OrderClient.kt` | 订单创建/查单轮询（退避+超时）、支付后确认、恢复购买、权益状态、公钥拉取、撤销刷新；OkHttp 复用现有依赖 |
| `LicenseRedeemClient.kt` | 激活码兑换：规范化、错误码通俗文案、客户端防爆破退避（持久化） |
| `ClaimClient.kt` | 交易单号提交：POST /claim/submit、GET /claim/status、claimId 本地持久化、confirmed 令牌验签保存（来源 CLAIM） |
| `BILLING_ANDROID.md` | 本文件 |

## 3. 服务器契约（A 组实现，安卓按此对接）

| 接口 | 请求 | 响应 |
|---|---|---|
| `POST /claim/submit` | `{channel:"wechat"\|"alipay", tradeNo, amountFen:5000, paidAt(epoch 毫秒), deviceId, accountId?}` | `通过即 {claimId, status:"confirmed", entitlementToken} 直接开通；未通过 {claimId, status:"rejected", rejectReason}；pending 仅异常兜底` |
| `GET /claim/status?claimId=&deviceId=` | — | 同上；confirmed 必须带 entitlementToken |
| `POST /license/redeem` | `{code, deviceId, accountId}`（code 已规范化：大写、无空格连字符） | `{entitlementToken}`；失败 `{code, message?}` |
| `POST /order/create` | `{deviceId, accountId, provider:"wechat"\|"alipay", productId:"paid_features_v1"}` | `{orderId, amountFen:5000, currency:"CNY", provider, expiresAt, payParams:{...}\|null, status}` |
| `GET /order/status?orderId=` | — | `{orderId, status:"pending\|paid\|expired\|refunded\|revoked", amountFen, provider, entitlementToken?}` |
| `GET /entitlement/public-key` | — | `{publicKey, keyId?, algorithm?}`（base64url/base64，raw 32B 或 SPKI DER 均可） |
| `GET /entitlement/status?deviceId=&accountId=` | — | `{status:"active\|none\|revoked\|refunded\|expired", entitlementToken?, source?:"order"\|"license"}` |

权益令牌：`base64url(canonicalJsonPayload).base64url(ed25519Signature)`，
payload 固定键序 `{accountId, deviceId, features, issuedAt, orderId, productId, expiresAt}`，
features 为 wireName 数组字典序排序去重，时间为 epoch 毫秒，`expiresAt=0` 永久。
**签名对象是 canonical JSON 的 UTF-8 字节**（不是 base64url 段）——联调第一确认项。
激活码令牌的 `orderId` 由服务器填兑换记录 ID。

安卓侧容忍项（服务器不必依赖）：payParams 微信小写字段名、支付宝 `orderInfo`、
订单 expiresAt 秒级时间、权益状态 `paid/not_purchased` 别名、claim 状态
`submitted/reviewing→pending`、`approved→confirmed`、`denied→rejected`。
正式契约以本表为准。

claim 服务器要求：同一 tradeNo 全局只能开通一次（唯一约束，重复提交
返回已有 claim 或明确拒绝，不得重复开通 / 泄露他人 claim）；claim 绑
deviceId（+accountId 若有），查状态校验归属防冒领；提交接口按
deviceId/IP 限速；日志不记完整交易单号。claim 令牌 orderId 由服务器
填 claimId。错误码：`duplicate_trade_no` 单号已提交 / `amount_mismatch`
金额不符 / `rate_limited` 或 429 限速（安卓按 HTTP 409/429 兜底）。

激活码错误码（服务器返回 `code`，安卓映射通俗文案）：
`license_not_found` 码不存在 / `already_redeemed` 已兑换 /
`license_voided` 已作废 / `license_expired` 已过期 /
`rate_limited` 或 HTTP 429 限速锁定 / `invalid_format` 格式错误。
安卓同时按 HTTP 状态兜底（404/409/410/429/400）。

## 4. 交易单号提交时序（主路径，第七阶段 B 组）

```
付费墙四步文案：1 扫码付 ¥50 2 账单复制交易单号 3 下方提交 4 提交后自动开通
收款码：真实图片 drawable-nodpi/pay_qr_wechat.png / pay_qr_alipay.png
  （完整二维码带白边，白底等比展示，点击放大对话框，长按/按钮保存相册）
用户提交 → ClaimClient.submit(channel, tradeNo, paidAt, deviceId, accountId?)
  → 本地预检（单号 6–64 位、付款时间不晚于现在+10 分钟）+ 去空白规范化
  → POST /claim/submit {channel, tradeNo, amountFen:5000, paidAt, deviceId, accountId?}
      ├─ rejected → 展示原因，表单可改后重新提交
      ├─ pending（异常兜底）→ 本地保存 claimId，UI 显示处理中可刷新
      └─ confirmed（正常路径）→ entitlementToken 拉公钥 pinning →
                     EntitlementStore 验签保存（来源 CLAIM）→ 自动开通
事后核查：Young 对照账单查虚假单号 → 服务器撤销权益 → 客户端在线校验失效封禁
pending 兜底时打开付费墙自动 refreshSavedClaim() / 用户点刷新
  → GET /claim/status?claimId=&deviceId=（confirmed 补令牌开通）
```

## 4b. 激活码兑换时序（并行入口）

```
用户点付费入口（面板四付费项/观看页/录制开关）
  → PaywallGate.check(scope)
      ├─ Allowed → 照常走互通确认/常设授权/系统弹窗
      └─ NeedsPayment → 付费页（¥50、解锁范围、购买指引、激活码输入框）
            购买指引：展示个人收款码与付款说明（收款人核对、备注要求、
            发码方式与时效——文案与收款码图片由 Young 提供，UI 层接入；
            提醒用户核对收款人姓名，防假冒收款码）
用户付款 → Young 核对到账 → 手动发激活码（线下渠道）
用户输入激活码 → LicenseRedeemClient.redeem()
  → 规范化（去空格/大写/去连字符）+ 本地格式预检
  → 客户端退避检查（失败多次需等待，见第 6 节）
  → POST /license/redeem {code, deviceId, accountId}
      ├─ 失败 → 通俗文案（不存在/已兑换/已作废/限速/格式错误），不清空输入便于改错
      └─ 成功 → GET /entitlement/public-key → pinning 校验
              → EntitlementStore.saveVerifiedToken(来源=LICENSE)
                  验签通过才落盘；验签失败报错不放行
              → 清空输入框，刷新门禁，回到原入口继续授权流程
```

注意：兑换成功只解决付费层。回到入口后仍须对方同意；
付费页文案必须明示「购买的是本机功能权益，对方仍需同意才能查看」，
避免用户误以为付钱就能直接看对方手机。

## 5. 换机 / 重装恢复

权益绑账号 + 设备（令牌含 accountId / deviceId），恢复分三档：

1. **同账号恢复（首选）**：新机登录同账号 → 付费页「恢复购买」→
   `OrderClient.restorePurchase(deviceId, accountId, store)` →
   服务器按账号查权益，**为新 deviceId 重新签发令牌**后下发 →
   验签保存。服务器不能把旧设备令牌原样下发（deviceId 不符会被安卓拒绝），
   必须重签；旧设备权益是否同时失效由服务器策略决定（建议同账号限 1–2 台，
   超限提示联系客服，防止一个激活码全家共用扩散）。
2. **联系 Young 重发**：账号找回失败 / 服务器无记录时，用户提供付款凭证
   （付款时间、金额、收款记录截图）联系 Young 核对后重发新激活码，
   旧码作废。付费页购买指引里写明联系方式与所需凭证。
3. **退款撤销**：退款后服务器把权益置 revoked；客户端在线校验
   （启动 / 进入付费功能前，距上次校验 >24h 且有网时查
   `/entitlement/status`）查到即记录并立即失效。离线时永久令牌可用，
   超过 7 天联系不上服务器只提示联网确认，默认不硬锁（买断不误伤离线用户）。

退出账号 / 换账号时调用 `EntitlementStore.clear()` 清本地令牌，
服务器权益不受影响，新账号走自己的恢复流程。

## 6. 防爆破

- **服务器为主**（A 组落实）：激活码足够长且随机（建议 ≥16 位、
  不易混淆字符集避开 0/O/1/I/L）、只存哈希不存明文、一次性兑换、
  按 deviceId / accountId / IP 限速（如 10 分钟 5 次失败锁定 30 分钟）、
  异常尝试告警。攻击者绕过 App 直调接口时只有服务器限速有效。
- **客户端配合**（已实现）：失败退避前 3 次不等待，之后
  5s → 15s → 30s → 60s → 上限 5 分钟，状态持久化重启不清零；
  兑换按钮倒计时禁用。激活码不落盘、不写日志、只走 https POST body。
- **https 前置**：`BillingServerConfig` 默认拒绝 http。
  ECS 中继若当前只有 http，上线付费前必须先上域名 + 证书；
  否则激活码与令牌明文传输，可被窃听盗用。

## 7. 官方支付启用步骤（商户开通后）

前置：营业执照 / 个体户 → 微信支付商户号 + 支付宝商家账号 →
服务器完成下单签名、回调验签、查单、退款（商户密钥只在服务器）。

依赖坐标（接入时取官方最新稳定版并锁定，不要照抄旧版本号）：

```kotlin
// 微信 OpenSDK（Maven Central）
implementation("com.tencent.mm.opensdk:wechat-sdk-android:<最新稳定版>")
// 支付宝 SDK（Maven Central）
implementation("com.alipay.sdk:alipaysdk-android:<最新稳定版>")
```

微信开放平台配置：注册移动应用，填**包名 + 发布签名 MD5**（填错报签名错误），
绑定微信支付商户号，拿到 AppID 填 `OfficialPaymentConfig.wechatAppId`。
Manifest 增补：

```xml
<queries>
    <package android:name="com.tencent.mm" />
    <package android:name="com.eg.android.AlipayGphone" />
</queries>
<!-- 微信回调：类名与包名写死，<应用包名>.wxapi.WXEntryActivity -->
<activity
    android:name=".wxapi.WXEntryActivity"
    android:exported="true"
    android:launchMode="singleTop"
    android:taskAffinity="<应用包名>"
    android:theme="@android:style/Theme.Translucent.NoTitleBar" />
```

支付宝开放平台配置：创建移动应用，开通 APP 支付，配置 RSA2 应用公钥
（私钥只放服务器），SDK 的 H5PayActivity 等由 manifest 合并带入，按官方文档核对。

客户端启用顺序：注入 `sdkLauncher` 真实实现（微信 PayReq 逐字段赋值 +
sendReq；支付宝子线程 payV2）→ 服务器 payParams 下发联调 →
`officialPaymentEnabled=true`（服务器与客户端同时开）→ UI 显示官方支付入口。
支付结果一律以服务器查单为准（`OrderClient.confirmAfterPayment`），
SDK 回调成功只是提示；用户取消也要查一次单防已扣款。

## 8. 验签选型与公钥 pinning

- minSdk 29：`java.security` Ed25519 需 API 33+，不能作唯一路径。
  复用项目 parasodium（libsodium `crypto_sign_*` 即 Ed25519）：
  `cryptoSignOpen` combined 形式拼「签名||payload」验签并比对还原消息，
  全版本可用，不新增 BouncyCastle。将来 parasodium 补
  `crypto_sign_verify_detached` 绑定时只换 `ParasodiumEntitlementVerifier` 内部。
- 公钥：32 字节 raw（SPKI DER 自动剥前缀）。**发布前必须把服务器公钥填入
  `EntitlementPublicKey.BUILT_IN_BASE64URL`**；为空时走 TOFU 首次拉取固定，
  弱于内置，仅供开发期。服务器换钥须发版内置新公钥（或双钥过渡），
  不能只在服务器换。
- 本地存储：Keystore AES-256-GCM 加密（别名 `interop_billing_key`，
  复用 vault 的 KeystoreVaultCrypto），每次加载重验签，无明文已购开关。
  令牌哈希 / 包签名指纹为辅助检测。**如实边界**：客户端破解无法绝对防住
  （改验签代码即可绕本地门禁），兜底靠服务器侧一次性激活码、账号绑定、
  撤销名单与异常监控；不要宣传绝对防破解。

## 9. 接线要点（UI / DI 层）

- DI（Koin）：`BillingConfig.DEFAULT`、`EntitlementStore`
  （codec = `EntitlementTokenCodec(ParasodiumEntitlementVerifier(parasodium))`）、
  `PaywallGate(entitlementProvider = { store.loadEntitlementOrNull(...) })`、
  `OrderClient` / `LicenseRedeemClient`（baseUrl 与 RelaySignalingClient 同源）、
  两个 PaymentProvider（开关关时也可注册，UI 按 `isAvailable` 显隐）。
- 拦截点见 INTEGRATION.md 第六阶段：面板四付费项、观看页、录制开关、
  会话启动前复核。付费页用 Material2 / AppColors，价格 ¥50.00、
  解锁范围、激活码输入（自动大写、4 位分组展示）、购买指引、
  恢复购买入口、错误文案原样展示 `RedeemResult.Failed.message`。
- 备份排除：`interop_billing` prefs（含加密令牌与退避状态）排除出
  云备份 / 设备迁移规则，与 applock prefs 同口径处理。

## 10. 测试清单

- [ ] 未购点四付费项 → 付费页；免费四项（位置/相册/麦克风/应用情况）直达授权流程。
- [ ] 激活码兑换成功 → 四付费项放行到授权弹窗（对方仍需同意）；来源显示激活码。
- [ ] 输错码 / 已兑换码 / 作废码 / 过期码 / 格式错误 → 对应通俗文案，不放行。
- [ ] 连错多次 → 客户端退避倒计时；服务器限速锁定文案正确；重启 App 退避不清零。
- [ ] 小写、带空格、带连字符输入同一码 → 兑换成功（规范化一致）。
- [ ] 兑换后断网重启 → 付费功能离线可用；7 天未联网只提示不锁。
- [ ] 服务器撤销 / 退款后联网 → 付费功能立即失效并提示；客服解除后联网恢复。
- [ ] 篡改本地 prefs / 换伪造令牌 / 拷别人令牌 → 验签失败按未购，提示恢复购买。
- [ ] 换机同账号恢复 → 新机可用；旧机按服务器策略处理；无账号联系重发流程走通。
- [ ] 公钥不一致（服务器换钥未发版）→ 明确报错不放行；内置公钥与服务器一致。
- [ ] 官方支付开关关 → 无微信/支付宝入口，Provider 返回未开通，无假成功。
- [ ] （商户开通后）微信/支付宝各付一笔、取消一笔、杀进程回调丢失后查单恢复、
      金额篡改拦截、退款后权益失效。
- [ ] Android 10（API 29）真机验签通过（parasodium 路径）；API 33+ 同样通过。
- [ ] 抓包确认激活码 / 令牌只走 https，日志无激活码、无令牌、无 payParams 签名。
- [ ] 收款码微信/支付宝切换、点击放大、长按保存相册后扫一扫可识别，金额 ¥50。
- [ ] 提交单号 → 立即自动开通；pending 兜底杀进程重开自动查状态不丢；
      拒绝带原因可改后重提；同一单号重复提交不重复开通；
      虚假单号事后撤销后联网权益失效。
- [ ] 单号粘贴带空格、付款时间改到过去/未来、渠道选错 → 提示通俗不误报成功。

## 11. 未验证项

- 未编译：parasodium `cryptoSignOpen` 签名、OkHttp 5.x、kotlinx-serialization
  用法按现有代码风格静态自查，首次编译逐项确认。
- 服务器契约未联调：签名对象（canonical 字节 vs base64url 段）、
  激活码规范化一致性、错误码取值、公钥编码、权益状态字段、
  换机重签与设备数策略，均需与 A 组对齐后用测试向量验证
  （服务器签一份已知令牌，安卓验签通过才算对齐）。
- 收款码真实图片已嵌入（第七阶段 B 组）；联系方式（微信号/QQ）仍为
  TODO 占位，待 Young 提供后经 PaywallConfig 注入。
- claim 接口（/claim/submit、/claim/status）服务器未联调：字段、状态值、
  重复单号与归属校验、confirmed 令牌下发需与服务器组对齐验证。
- 付费墙 ViewModel 接线（PaywallActions 实现、打开自动查 claim 状态、
  entitlement 转 Owned）不在本组范围，契约见 PaywallUiModels.kt。
- 内置公钥未填（开发期 TOFU）；https 域名证书待 ECS 侧落实。
