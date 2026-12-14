# 手机号绑定设备接线说明（第十三阶段 B 组，未编译、未真机验证）

## 区分口径（定版，勿混淆）

- 邀请码（ML 开头，`ui/invite/InviteScreen` + `billing/InviteClient`）只用于 ¥50 付费减免，不能绑定设备。
- 绑定对方设备（本目录 + `bind/BindClient`）不用邀请码：输入对方手机号只是查找设备，对方在自己设备上点「同意」后才绑上；知道号码不能冒充、不能强绑。
- 「绑定邀请码」= 绑定减免关系；「绑定设备」= 手机号查找 + 对方确认。配对（互通确认 / 常设授权）是绑定之后的授权层，三者互不替代。
- 绑定成功不自动开通任何互通授权：授权在常设授权（`ui/standing`）里单独设置，没设置的项目每次仍要对方点「同意」。

## 文件

- `bind/BindClient.kt`：服务器客户端，Bearer 经 `BillingServerConfig.authTokenProvider` 注入（与 InviteClient 共用 `BillingHttp`）。完整手机号只进 POST body，不进 URL / 日志 / 落盘；响应只取尾号，服务器误回完整 `phone` 也只截尾号。
- `ui/bind/BindUiModels.kt`：`BindUiState` / `BindActions`（无状态 Composable 约定同邀请页）。
- `ui/bind/BindDeviceScreen.kt`：同页四区——我的手机号（绑定/换绑、尾号、只存哈希说明）、输入对方手机号查找 + 脱敏设备列表 + 发起请求、收到的请求（同意/拒绝）+ 发出的请求状态、已绑定设备（尾号、解绑二次确认、拉黑/取消拉黑）。

## 服务器契约（A 组并行实现，字段容忍别名见 BindClient 解析处）

- `POST /device/bind-phone {phone}` Bearer → `{phoneTail?}`；服务器只存手机号哈希（UI 据此说明，联调确认）。
- `POST /device/lookup-by-phone {phone}` Bearer → `{devices:[{deviceId,deviceName,phoneTail}]}`；404 按「没查到」空结果处理。
- `POST /bind/request {targetDeviceId}`、`POST /bind/respond {requestId,accept}` Bearer。
- `GET /bind/list` Bearer → `{bound:[...],incoming:[...],outgoing:[...]}`，手机号只尾号 `phoneTail`；若回带 `myPhoneTail`，客户端填入 `BindList.myPhoneTail`。
- `POST /bind/unbind|block|unblock {peerDeviceId}` Bearer。

## 上层接线待办（本组未做）

1. 导航：面板两张卡已区分（`InteropPanelScreen.onInviteClick` / `onBindDeviceClick`），宿主 `InteropPanelHostScreen` 目前仍是说明弹窗，待替换为真实跳转并填 `inviteDiscountText` / `bindDeviceText`。
2. 状态持有：进绑定页调 `BindClient.list()` 填 `listState` 与 `myPhoneTail`；各动作成功后刷新列表，同意绑定成功时用 `notice` 提示「已绑定，授权请到常设授权里设置」，并置 `standingGrantEntryEnabled=true` + 实现 `onOpenStandingGrant`。
3. 防重复点：同意/拒绝期间把 requestId 放进 `respondingRequestIds`，解绑/拉黑期间把 peerDeviceId 放进 `busyPeerIds`。
4. 付费墙明细已补齐：始终显示「原价 ¥50 - 邀请减免 ¥X = 应付 ¥Y（已邀 N/25 人，邀满 25 人免费）」，上层打开付费墙时仍须用 `InviteClient.fetchStatus` 填 `InviteDiscountUiState`，金额以服务器为准。

## 未验证

- 未编译、未真机、未联调服务器；字段别名、错误码（already_bound / blocked / self_bind 等）、只存哈希口径、拉黑后已绑定关系如何处理，均待 A 组契约定版后逐项确认。
