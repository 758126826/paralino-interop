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
| LocaPeer（daygle/LocaPeer） | MIT | SOS 一键广播给指定联系人、围栏进出、静默时段但 SOS 穿透、定位精度门 | **部分**：SOS 二次确认+精度门概念已实现；跨机投递待 relay 事件接口（第 4 节）；Nostr 协议不借。https://github.com/daygle/LocaPeer |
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
| 围栏到达/离开提醒 | 复用既有地点围栏记录（本机能解开的）、迟滞半径、精度门、状态持久化防重复报、首次判定只建基线、本机通知 | `interop/borrowed/GeofenceEngine.kt`、`BorrowedNotifier.kt` |
| 到达提醒（到家/到公司） | 命名含家/公司/学校等地点进入时生成 ARRIVED 事件，事件不带坐标 | 同上 |
| SOS 求助 | 二次确认防误触、记录当前位置+电量、本机高优先级通知、事件落发件箱 | 同上 |
| 设备状态（电量/网络） | 复用阶段 F 的 DeviceStatusProvider 读本机状态，一键上报自有 relay（既有 `/device/status/report`），并展示群组成员状态/低电量 | `ui/borrowed/BorrowedSafetyCard.kt` + 既有 `ParityClient` |

同意门禁一致性：只用本机自己的位置；记录/检测都要本机用户点开；
SOS 要二次确认；轨迹默认只存本机应用私有目录、不上送；到达事件
不带坐标。没有任何静默记录、后台常驻监听或绕过系统权限的路径。

## 4. 跨机投递：待接的 relay 事件契约（未实现原因）

SOS / 到达事件目前**只落本机发件箱 + 本机通知，UI 如实显示「待投递」**，
没有冒充已通知对方。原因是现有通道都不能直接用：

- relay `/command` 类型白名单没有 sos/arrival，且接收端在并行子任务
  改的会话文件（InteropSessionManager）里，本阶段不碰以免冲突；
- 既有群地点记录载荷是本机密钥加密，群成员解不开，不能当事件信箱；
- 设备身份钥是签名钥（PURPOSE_SIGN），不能直接做 ECDH 解密，
  存转发式端到端加密需要先登记一把专用协商公钥。

建议集成阶段二选一接通（不要两条都做）：

**方案 A（推荐）relay 群事件信箱**

- `POST /borrowed/event`：设备令牌鉴权 + 群成员校验 + 限流；
  body `{eventId, groupId, kind, ciphertext, createdAt, expiresAt}`，
  服务器只存密文不解析（与 `/location/report` 同口径）。
- `GET /borrowed/events?groupId=&since=`：群成员拉取；
  `POST /borrowed/event/:id/ack`：已读回执。
- 载荷加密：登记专用协商公钥后按接收人逐个 ECIES，或群密钥定版后
  用群密钥；到达事件不带坐标，SOS 坐标只在用户确认后进密文。
- 防骚扰：仅同群成员、SOS 冷却（如 60 秒）、拉黑名单生效、
  事件过期自动删（SOS 建议 24 小时、到达 7 天）。

**方案 B 命令队列扩展**

- relay 白名单加 `sos.alert` / `arrival.alert`，接收端在会话管理器
  里处理这两类「发送方主动披露」命令：验签后直接弹通知，
  不走查看同意弹窗（接收方不需要同意才能收到求助），但必须验
  同群关系与签名防冒充。

接通后客户端只需把 `BorrowedStore` 发件箱里 `delivered=false` 的
事件逐条上送并回写状态，UI 文案再改成「已投递」。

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
  `interop/borrowed/` 4 个文件、`ui/borrowed/BorrowedSafetyCard.kt`；
  既有文件只改 `FeatureParityScreen.kt` 一处入口（import + 一行调用）。
- 未复制任何上游代码，未新增第三方依赖。
