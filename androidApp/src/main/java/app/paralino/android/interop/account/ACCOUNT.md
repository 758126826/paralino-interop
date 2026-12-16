# 自有账号（手机号 / 邮箱 + 密码）说明

第十五阶段 B 组（fork 安卓登录注册页）。relay 组并行实现服务器接口，
own-app 组另行处理，本文件只管 fork 安卓侧。

## 1. 页面与文件

- `ui/account/AccountAuthScreen.kt`：登录注册页。默认手机号页签
  （手机号 + 密码），可切换邮箱页签（邮箱 + 密码）；登录 / 注册切换；
  注册可选填邀请码（ML 开头，页面明示只用于付费减免、与设备绑定无关）。
  邮箱注册在邮箱框下有验证码行（6 位数字输入 +「获取验证码」，
  倒计时 60 秒禁用显示「xx秒后重发」，发送中禁用）；手机号注册
  明示「手机号注册不需要验证码」；邮箱登录不显示验证码。
  中文界面，Material2 + AppColors（嫩粉白玉 accent），触控 ≥48dp，
  深浅主题，大字体整页滚动（预览含深色 + fontScale 1.5，
  预览态含验证码倒计时与已发送提示）。
- `ui/account/AccountUiModels.kt`：无状态 UI 状态 / 动作 / 入口卡状态，
  输入过滤与提交可用性判定。
- `ui/account/AccountEntryCard.kt`：账号入口卡（面板 / 宿主共用）。
  未登录显示「登录 / 注册」，已登录显示脱敏账号 + 退出（二次确认）。
- `account/AccountClient.kt`：`AccountClient`（register / login /
  sendEmailCode / resetPasswordByEmailCode / bind-device）+
  `AccountSessionStore`（Keystore AES-256-GCM 加密会话，
  与 `billing/EntitlementStore` 同模式，独立别名 `interop_account_key`，
  prefs `interop_account`）。
- 入口衔接：`ui/InteropPanelScreen.kt` 新增可选参数
  `accountEntryState / onAccountClick / onAccountLogoutClick`
  （null 不展示，不放死入口）；`ui/InteropPanelHostScreen.kt`
  成员选择页顶部 + 成员面板内各一张账号卡，默认未登录态 +
  接线说明弹窗（与邀请 / 绑定卡同口径）。
- 绑定预填：`ui/bind/BindUiModels.kt` 新增
  `BindUiState.withAccountPhoneCandidate(candidate)`，
  账号手机号自动预填「我的手机号」输入框（未绑定、输入为空、
  候选合法时才预填，不覆盖用户输入，仍须用户点绑定确认）。

## 2. 服务器契约（relay 组实现，联调逐项确认）

服务器地址与现有客户端一致：共用 `BillingServerConfig`（同一 relay host），
共用 `BillingHttp`。

- `POST /account/email-code {email, purpose:'register'|'reset'}`
  → 200 `{sent:true, expiresInSeconds:600, resendAfterSeconds:60, emailMasked}`；
  未配置 503 `email_code_not_configured`；重发太快 / 限速 429
  `email_code_resend_too_soon` / `rate_limited`（带 `retryAfterSeconds`）；
  发送失败 502 `email_send_failed`
- `POST /account/register {phone? | email?, password, emailCode?, inviteCode?, deviceId?}`
  → `{token, accountId, phone?, email?, phoneTail?, expiresAt?}`
  （客户端容忍 token 别名 accessToken / authToken，accountId 别名 id / userId）。
  邮箱注册 `emailCode` 可选（第二十阶段）：填了须 6 位数字
  （客户端本地先验），错 / 过期 400 `invalid_email_code`；留空
  客户端不发送该字段，服务器建号回 `emailVerified=false`
  （邮箱暂未验证，配置后补验），客户端解析存入会话；手机号
  注册不要求、不发送该字段
- `POST /account/reset-password-by-email-code {email, emailCode, newPassword}`
  → 成功后用新密码重新登录（不回会话）；码错 / 过期同
  `invalid_email_code`，未配置 / 限速 / 发送失败同 email-code 口径
  （旧路径保留，登录页找回统一走下面的 `/account/recover`）
- `POST /account/recover {phone?|email?, oldPassword?, boundEmail?,
  emailCode?, newPassword, deviceId?, deviceToken?}`（第六十七阶段）
  多因素确定性评分：完整账号 5 + 旧密码 35 + 绑定邮箱验证码 40 +
  常用设备 40（已登记）/20（曾用）+ 常用网络 20，满 60 且至少
  两项通过才重置；成功 200 `{recovered:true, score,
  confidence:"high"|"medium", factors:[String]}`，不回令牌，
  用新密码重新登录。失败 400 `recovery_not_enough` 通用文案
  （不区分账号存在与否、不回分数明细）；429 锁定带
  `retryAfterSeconds`；新密码格式不对 400 `invalid_password`。
  客户端 `AccountClient.recoverAccount` 对接，宿主自动带本机
  deviceId（DeviceIdentityStore）+ deviceToken
  （GroupClient.deviceToken 现取，取不到不带）
- `POST /account/login {phone? | email?, password, deviceId?}` → 同上
- `POST /account/bind-device {deviceId, deviceName?}`（Bearer 账号令牌）
  → `{deviceId?, status?}`，把本机登记到账号名下（设备注册；
  与「绑定对方设备」`/bind/*` 手机号查找 + 对方确认是两回事）

规则口径：

- 邀请码可选填、ML 开头，只用于 ¥50 付费减免（一人减 ¥2、邀满 25 人
  免费开通、被邀请人完成配对后计入、一机一码），与设备绑定无关；
  绑定后不可改、不能绑自己的码，服务器判定。
- 新密码本地预检至少 8 位、至多 128 位；服务器规则若更严，
  以服务器错误码映射文案为准（weak_password 等）。
- 邮箱验证码错误文案中文映射：未配置（503 /
  email_code_not_configured）→「邮箱暂未验证，可先注册，配置后补验」
  （重置场景→「…暂时不能自助重置密码，请联系作者」），发送按钮
  同时禁用显示「暂未开通」但不挡邮箱注册提交；重发太快（429 email_code_resend_too_soon）→
  「发送太频繁，请 xx 秒后再获取验证码」并按秒数倒计时；
  码错 / 过期（400 invalid_email_code）→「验证码不对或已过期，
  请重新获取」；发送失败（502 email_send_failed）、网络错误单独提示。
  注意：`BillingHttp` 当前只透传错误 `code` / `message`，429 的
  `retryAfterSeconds` 字段未透传到 `BillingApiException`；客户端先从
  服务器 message 提取秒数、提取不到按契约 60 秒兜底。联调时若
  BillingHttp 补透传该字段，`AccountClient.retrySecondsFromMessage`
  应改读字段值（本组范围只改账号相关，未动 billing 层）。
- 验证码只存在于输入框状态与 POST body，不落盘、不写日志；
  邮箱改动清旧验证码输入与提示防串号（倒计时保留防绕过重发间隔）；
  发送期间邮箱已改则发送结果作废；注册成功清验证码与密码。
- 错误文案中文映射：重复注册（409 / account_exists 等）→
  「已经注册过了，请直接登录」；密码错误与账号不存在不区分
  （401/403/404 / invalid_credentials 等）→「手机号/邮箱或密码不正确」，
  防枚举账号；限速锁定（429 / account_locked 等）→
  「尝试太多次，账号已暂时锁定，请稍后再试」；邀请码无效单独提示，
  可清空后注册。
- 服务器必须：只存密码哈希（bcrypt / argon2 等）不存明文；
  登录失败限速 / 锁定；令牌可撤销、设过期；bind-device 以令牌身份
  为准，不只信客户端传的 deviceId 声称归属。

## 3. 与原 Appwrite 登录的关系（切换点）

- 上游 Appwrite 登录代码全部保留，不删除、不改动：
  `ui/login/LoggedOutScreen.kt`、`ui/login/LoginScreen.kt`、
  `remote/appwrite/*`、core-presentation login 等。
- 界面默认走自有账号的切换点（第十六阶段 A 组已执行）：
  1. 未登录首屏默认路由 `AppScreen.LoggedOut.OwnAccount`
     （`ui/account/AccountAuthHostScreen`，手机号页签默认）；
     上游登录/注册/邮箱验证/找回/改邮箱/改密码/游客转正路由
     保留定义但一律落自有账号页，界面不可达、无备用入口。
  2. 互通面板 / 宿主账号卡：已在本组接好参数位，接线时传入真实
     状态与跳转（见第 4 节）。
  3. 鉴权令牌来源：`BillingServerConfig.authTokenProvider` 改接
     `AccountSessionStore.authTokenProvider()`，邀请 / 绑定 / 付费 /
     截屏密钥等客户端统一以自有账号 Bearer 令牌鉴权。
- 两套账号不互通、不自动迁移：Appwrite 账号不能登录自有账号接口，
  自有账号也不能登录 Appwrite；已用 Appwrite 的用户需重新注册
  自有账号（群组 / 位置数据迁移不在本阶段范围，需另行决策）。

## 4. 接线状态（第十六阶段 A 组）

1. 导航已接：`LoggedOut.OwnAccount` / `MainHome.OwnAccount` 路由，
   互通面板账号卡点击跳自有账号页，成功后返回并刷新账号卡状态。
2. 状态持有：ViewModel 持有 `AccountAuthUiState`，提交调
   `AccountClient.login / register`；成功后依次
   `AccountSessionStore.save(session)` →
   `AccountClient.bindDevice(session, deviceId, deviceName)` 登记本机
   （失败不回滚登录，提示稍后重试）→ 清空密码输入。
   deviceId 用现有设备标识来源（与信令 / 权益同一 deviceId，勿另造）。
3. 账号卡状态：`AccountEntryUiState.fromSession(store.load())`；
   退出回调 `store.clear()` 后刷新（权益令牌不清，换账号流程另定）。
4. 绑定预填：进绑定页时
   `state.withAccountPhoneCandidate(store.bindPhoneCandidate())`。
5. 服务器地址单点 `interop/ServerConfig.RELAY_BASE_URL`
   （https 待注入，空串=未配置禁用提交）；`BillingServerConfig.baseUrl`
   默认指向该常量，账号/绑定/邀请/付费客户端经 ServerConfig 工厂取址，
   authTokenProvider 接 `store.authTokenProvider()`。
6. 忘记密码 / 账号找回（第六十七阶段已接线）：登录页「忘记密码 /
   账号找回」同页切换找回界面，账号复用登录页签，旧密码、绑定
   邮箱 + 验证码（`sendEmailCode(boundEmail, RESET)`）可选，
   新密码 + 确认必填，常用设备/常用网络自动验证；提交调
   `AccountClient.recoverAccount` 并自动带本机 deviceId +
   deviceToken。成功清密码/验证码与已记住的旧密码、切回登录
   预填账号；失败通用文案不提示哪项不对，429 倒计时禁用；
   仍找不回联系作者 JL39023。登录/注册同时补传本机 deviceId
   供服务器记常用设备。

## 5. 安全文案与过渡期风险（如实注明）

- 密码与邮箱验证码只出现在对应 POST body，不进 URL、不写日志；
  本组代码不打任何日志。邮箱验证码不落盘；密码唯一落盘路径是
  用户勾选「记住密码」（任务 A，默认勾选、取消后记拒绝标记
  不再默认勾选）：登录/注册成功后经 RememberedPasswordStore
  用 Android Keystore AES-256-GCM 加密保存（独立别名、不存
  明文、无降级备用密钥，Keystore 失败放弃保存不清本次登录），
  退出登录不清该记录，回登录页自动填账号+密码（掩码展示）；
  取消勾选「记住密码」或「记住账号」立即清除已存密码。
  会话令牌与完整手机号 / 邮箱 Keystore 加密存储，UI 只展示
  脱敏（138****1234 / a***@example.com）。
- 密码传输依赖 https：`BillingServerConfig` 默认拒绝 http，
  仅本地调试可显式 `allowInsecureHttpForDebug`。
- 过渡期风险：ECS 当前若只有 http + IP、域名与证书未就绪，
  正式包绝不能放开明文 http 上线——密码与令牌在路上可被窃听 / 篡改，
  窃听者可直接登录账号。上线前必须先上 https（域名 + 证书），
  并确认 relay 只接受 https。同一风险已同步注明在 BILLING.md。
- 登录只是身份确认，不自动开通任何互通授权；查看对方内容仍走
  互通确认 / 常设授权 / 敏感内容屏蔽门禁。邀请码减免同样不改变门禁。
- 客户端防破解边界同 EntitlementStore：本地加密与脱敏提高成本，
  真正兜底是服务器侧限速锁定、令牌撤销、异常登录监控。

## 6. 未验证项

- 未编译、未真机、未联调（本组验收口径：静态自查）。
- relay `/account/*` 字段与错误码为契约假设（容忍别名），
  联调后回填本文件与 AccountClient 注释。
- https 上线、登出接口（服务器侧令牌撤销）待 relay 确认；
  邮箱验证码契约（第十九阶段）待 relay 联调：email-code /
  reset-password-by-email-code 实际响应、429 retryAfterSeconds
  透传（见第 2 节注意）、重置密码页面 UI 接线。

## 7. 个人账户与单设备登录（任务 C）

- 设置根页顶部「个人账户」卡（脱敏账号 + 单设备登录说明）；
  已登录进个人账户页，未登录进自有账号登录页。个人账户页
  （`ui/account/PersonalAccountScreen.kt`）含账号信息（登录
  账号/类型/邮箱验证/注册时间/最近登录/本机登录时间/已登记
  设备数/登录有效期）、账号安全（单设备登录说明、修改密码、
  忘记密码路径）、退出登录；进页拉 `GET /account/me` 校验会话。
- 单设备登录：服务器每账号只保留一个 active session，
  注册/登录轮换 session 并写入令牌 sid；后登录使旧令牌下次
  账号请求回 401 `session_replaced`（文案「该账号已在其他
  设备登录，本机登录已失效，请重新登录」）。安卓主门控启动
  即查、每分钟复查 `/account/me`，被顶掉清本机会话、弹窗
  提示并回登录页；进个人账户页也会立即校验。网络失败不踢。
- 顶掉只失效账号会话：设备登记、群组、好友、绑定关系与
  设备令牌不受影响，重新登录即恢复账号功能。
- 修改密码 `POST /account/change-password`（当前密码校验、
  与登录共用锁定计数、新密码规则同注册、不能与旧密码相同）：
  成功回新令牌本机继续登录（保持原「记住账号」勾选状态，
  已记住密码同步更新），旧令牌失效。退出登录
  `POST /account/logout` 服务器结束会话（尽力而为，失败也
  清本机），令牌复用回普通 401。
- 注销账号 `POST /account/delete`（个人账户页「危险区」）：
  先弹后果说明（删除范围/匿名审计保留/不退款/对方已保存
  内容无法收回），再输入当前密码 + 亲手输入「注销账号」
  二次确认，两项齐全才可点确认注销；服务器校验密码（与
  登录共用锁定）+ 确认词后真实删除账号及关联数据（已登记
  设备、群组、好友、绑定、长期授权撤销、邀请与付费权益，
  订单只留匿名审计）。成功弹「账号已注销」，清本机会话、
  本账号记住密码与本地权益令牌，回登录页；失败（密码错/
  锁定/服务器存储异常）明示账号未注销并留在确认弹窗；
  网络失败明示结果不确定、重新登录确认。同一手机号/邮箱
  可重新注册为全新账号，旧数据不恢复。
- 旧版本令牌（无 sid）在账号尚无 active session 时仍可用，
  首次新登录后即被顶掉；部署新 relay + 装新包后双机查验
  见 VERIFICATION_CHECKLIST.md「个人账户/单设备登录」小节。
