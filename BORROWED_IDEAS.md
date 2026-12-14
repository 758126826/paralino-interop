# 同类开源借鉴清单（BORROWED_IDEAS）

> 第二十七阶段 G，2026-12-14。用 browser.search 查家庭定位 / 位置共享 /
> 远程协助 / 屏幕共享开源项目后整理。本文不是法律意见；正式发布前
> 许可证口径应再请律师过一遍。

## 1. 借鉴规则（铁律）

1. **只借鉴功能概念与实现思路，不复制代码。** 本阶段新增代码全部自研，
   未引入任何上游依赖、未粘贴任何上游代码片段（haversine 等通用数学
   公式为自写实现）。
2. **AGPL / GPL / EPL 项目只看概念**，不把其代码、界面布局细节、文案、
   图标、协议字段搬进自有部分（与 OWN_APP_PLAN.md 的独立实现口径一致）。
3. **Apache-2.0 / MIT 项目同样只借概念**；将来若真要引入其代码或库，
   必须保留版权与许可声明并在本文件登记，未登记者不得引入。
4. 借来的功能必须服从本项目既有口径：原 UI 白玉嫩粉、数据走自有
   ECS relay、收费隐藏全免费、同意门禁一致（显式开启、可随时停止、
   不静默记录/查看）。

## 2. 来源清单

| 项目 | 许可 | 借鉴点 | 是否实现 |
|---|---|---|---|
| OwnTracks Android（owntracks/android；Recorder 为 GPL-2.0-or-later） | EPL-1.0（Android App） | 圆形 regions/waypoints、enter/leave 事件、本机判定、电量随位置上报、自托管服务器 | **部分**：围栏进出判定+迟滞+精度门已实现；MQTT 协议不借（走自有 relay）。参考：https://www.home-assistant.io/integrations/owntracks.html |
| Traccar（traccar/traccar） | Apache-2.0 | 历史轨迹回放、圆形围栏进出通知、事件通知分发、设备在线/电量状态 | **部分**：轨迹回放（滑杆+播放+里程/时长）、围栏事件已实现；多协议接入/车队报表不借。参考：https://www.opensourcefleet.com/docs/software-hub/fleet-management/traccar |
| Home Assistant Companion Android（home-assistant/android） | Apache-2.0 | zone 到达/离开、手机传感器（电量/连接状态）上报到自有服务器、通知 | **部分**：到达提醒（家/公司等命名地点）、设备状态上报到自有 relay 已实现；自动化引擎不借。参考：https://topgit.dev/repo/home-assistant/android |
| Dawarich（Freika/dawarich） | AGPL-3.0 | 位置历史可视化、停留点（visits）、里程统计 | **部分**：只做轨迹里程/时长统计；热力图/停留点聚类/导入导出未做（见第 5 节）。https://github.com/Freika/dawarich |
| LocaPeer（daygle/LocaPeer） | MIT | SOS 一键广播给指定联系人、围栏进出、静默时段但 SOS 穿透、定位精度门 | **部分**：SOS 二次确认+精度门概念已实现；跨机投递已接自有 relay 群事件信箱（第 4 节）；Nostr 协议不借。https://github.com/daygle/LocaPeer |
| flock（forgesworn/flock） | MIT | 本机围栏判定、事件时才披露位置、SOS 前轨迹缓冲 | **部分**：本机判定、到达事件不带坐标已实现；胁迫/ duress 模式未做（需单独安全评审） |
| FamilyGuard（dreamagent-xyz/FamilyGuard） | MIT | SOS 长按防误触、围栏安全区、轨迹回放 | **部分**：SOS 防误触（二次确认弹窗）+回放已实现；长按手势未做。https://github.com/dreamagent-xyz/FamilyGuard |
| KinderGuard（kinderguard） | AGPL-3.0 | 预期到达（到点没到才提醒）、断网轨迹补传且不误报围栏、SOS 持续位置 | **否**：预期到达需 relay 定时调度；补传需位置上报通道定版后再做。https://git.ishfam.ch/Kinderguard/kinderguard |
| xLab Family Locator（CJNG20u/xlab-family-locator） | GPL-3.0 | 到达/离开/低电量/位置过期智能提醒、行程回放 | **部分**：到达/离开/低电量展示已实现；位置过期提醒、行程切分未做。https://github.com/CJNG20u/xlab-family-locator |
| RustDesk（rustdesk/rustdesk） | AGPL-3.0 | 自托管 rendezvous/relay、会话同意、端到端加密 | **否（仅概念）**：远程控制与本项目「只看不控+同意门禁」口径冲突，不做控制；自托管 relay 概念本项目已有。https://github.com/rustdesk/rustdesk |
| MeshCentral（Ylianst/MeshCentral） | Apache-2.0 | 浏览器远程协助、设备组权限、会话审计、Android 端 MediaProjection 同意后共享 | **否（仅概念）**：屏幕共享已有自研实现；终端/文件管理/无人值守不借。参考：https://opensourcepicks.com/apps/meshcentral/ |
| scrcpy（Genymobile/scrcpy） | Apache-2.0 | 低延迟屏幕镜像、码率/分辨率自适应思路 | **否（仅概念）**：需 USB/ADB 调试通道，不适合家人远程协助场景。https://github.com/Genymobile/scrcpy |
| Jitsi Meet（jitsi/jitsi-meet） | Apache-2.0 | WebRTC 屏幕共享、自适应码率、入会等待室（同意） | **否（仅概念）**：已有自研 WebRTC 会话；多人会议不在本阶段范围。https://github.com/jitsi/jitsi-meet |

## 3. 本阶段已实现（最小实现，入口嵌入原 UI）

入口：「更多功能」页（FeatureParityScreen）地点围栏卡下方新增
「安全与轨迹」卡（白玉嫩粉，与原页一致），只加一行调用，冲突最小。

| 功能 | 实现 | 文件 |
|---|---|---|
| 轨迹回放 | 本机显式开启记录（离开页面即停监听）、点位去重/限容、滑杆+播放回放、里程/时长统计、清除 | `interop/borrowed/BorrowedModels.kt`（GeoTrack）、`BorrowedStore.kt`、`ui/borrowed/BorrowedSafetyCard.kt` |
| 围栏到达/离开提醒 | 复用既有地点围栏记录（本机能解开的）、迟滞半径、精度门、状态持久化防重复报、首次判定只建基线、本机通知 + 群事件信箱投递给成员 | `interop/borrowed/GeofenceEngine.kt`、`BorrowedNotifier.kt`、`GroupEventClient.kt` |
| 到达提醒（到家/到公司） | 命名含家/公司/学校等地点进入时生成 ARRIVED 事件，事件不带坐标 | 同上 |
| SOS 求助 | 二次确认防误触、记录当前位置+电量、本机高优先级通知、事件落发件箱并经群事件信箱投递给成员 | 同上 + `GroupEventReceiver.kt` |
| 设备状态（电量/网络） | 复用阶段 F 的 DeviceStatusProvider 读本机状态，一键上报自有 relay（既有 `/device/status/report`），并展示群组成员状态/低电量 | `ui/borrowed/BorrowedSafetyCard.kt` + 既有 `ParityClient` |

同意门禁一致性：只用本机自己的位置；记录/检测都要本机用户点开；
SOS 要二次确认；轨迹默认只存本机应用私有目录、不上送；到达事件
不带坐标。没有任何静默记录、后台常驻监听或绕过系统权限的路径。

## 4. 跨机投递：relay 群事件信箱（已接通，自研）

SOS / 到达 / 离开事件已接通跨机投递，走方案 A（自有 relay 群事件
信箱），**全部自研实现，未复制任何上游代码、未引入上游依赖**
（LocaPeer / flock / FamilyGuard 等只借了 SOS 广播、到达提醒的
功能概念，见第 2 节；许可口径不变）。

relay 接口（`paralino-relay/server.js`，字段以代码为准）：

- `POST /group/event`：设备令牌鉴权 + 群成员校验（非成员/群不存在
  统一 403）+ 限速（设备 30/分钟、SOS 10/分钟，env 可调）；
  body `{eventId, groupId, kind, placeName?, lat?, lng?,
  accuracyMeters?, batteryPercent?, ciphertext?, createdAt?,
  expiresAt?}`，kind 为 `sos` / `arrived` / `left` / `fence_enter`。
  发送方按令牌盖章不能冒充；**坐标只允许 SOS 带**（到达/离开带
  坐标 400），载荷最小化；`ciphertext` 为可选不透明字段（未来
  群密钥载荷预留，服务器不解析）；同群同 eventId 重发幂等，
  同一 eventId 可发多个群组；过期服务器固定（SOS 24 小时、
  其余 7 天，客户端只能缩短）；拉黑关系成员收不到；日志只记
  eventId/group/kind/seq，不记地点名与坐标。
- `GET /group/events?groupId=&since=&limit=&includeRead=1`：
  按设备游标（服务器 seq）拉未读，响应带 `nextCursor`/`hasMore`；
  自己发的/拉黑的/已读的不返回但推进游标；游标越界自动自愈。
- `POST /group/event/ack`：批量已读回执，幂等。
- WS 提示：在线成员经既有信令 WebSocket 收到最小提示
  `{type:"group.event",eventId,groupId}` 后拉本体；离线成员
  下次拉取补收。信箱随统一 store 持久化，重启不丢，过期清扫；
  群组解散/删除时清掉该群信箱。

Android（`interop/borrowed/GroupEventClient.kt` +
`GroupEventReceiver.kt`）：SOS（二次确认保留）与到达/离开先落
本机发件箱，再投递到全部群组信箱，至少一群确认收下才标记
「已投递」，没群组/没网留在发件箱自动重试。接收端轮询
（60 秒）+ WS 提示双通道，启动即补收离线事件；收到后弹中文
通知（来源成员、时间、电量，SOS 带位置），点通知打开应用并
携带群组/事件标识；已见集合 + 已读回执防重复弹，回执失败
不推进游标、下轮重试。

真实边界（如实标注）：

- 载荷是**最小明文字段到自有 ECS relay**（地点名、电量；
  SOS 坐标只在用户确认后上送），还不是端到端加密——设备身份钥
  是签名钥不能做 ECDH，群密钥/专用协商公钥定版后可迁到
  `ciphertext` 字段，接口已预留。服务器日志不打印内容详情。
- 接收器是进程内轮询+WS，不做前台服务常驻；进程被杀后靠下次
  打开应用（进「安全与轨迹」卡启动接收器）补收，事件在信箱
  保留到过期。点通知目前打开应用并带标识，界面层跳到对应
  群组卡片的接线未做（家人动态列表可看）。
- 未真机双机验证（本阶段不编译、不部署）；relay 冒烟已覆盖
  成员/非成员、重复拉取、已读、过期、限速、WS 提示、多群
  同 eventId、游标自愈与重启持久化。

## 5. 未实现及原因

| 未做 | 原因 |
|---|---|
| 后台围栏检测（关页面也提醒） | 需前台服务或 GeofencingClient + 后台定位权限，与省电口径和并行地图任务冲突；当前为页面内记录期间自动检测 + 手动立即检测 |
| 地图上画轨迹线 | 地图文件（OwnMapScreen）并行子任务在改；回放先用滑杆+坐标，集成时用 `GeoTrack.normalize` 的点列画 polyline 即可 |
| 预期到达（到点没到提醒） | 需 relay 定时调度 + 位置上报通道定版 |
| 停留点聚类 / 热力图 / 导入导出 | Dawarich 式重功能，超出最小实现；里程/时长统计已覆盖日常需要 |
| 远程控制（点按/输入对方手机） | 与同意门禁「只看不控」口径冲突，RustDesk/scrcpy 仅借概念 |
| 胁迫模式 / 死人开关 / 接近提醒 | 安全语义需单独评审，避免误报与被滥用 |
| 多人会议式屏幕共享 | 已有自研一对一 WebRTC 会话，多人不在本阶段范围 |

## 6. 验收说明

- 静态验收：本阶段不提交、不编译（按任务要求）。
- 新增文件：`BORROWED_IDEAS.md`（本文件）、
  `interop/borrowed/` 6 个文件（含群事件信箱客户端与接收器）、
  `ui/borrowed/BorrowedSafetyCard.kt`；
  既有文件只改 `FeatureParityScreen.kt` 一处入口（import + 一行调用）。
- 未复制任何上游代码，未新增第三方依赖。群事件信箱为自研实现，
  只借功能概念（见第 4 节）。
