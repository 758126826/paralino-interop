# 自有源码版方案（OWN_APP_PLAN）

> 阶段：第七阶段 C 组。日期：2026-12-14。
> 目的：不用 Paralino 上游 AGPL 源码，用自研代码做一个可收费发布的新应用。
> 骨架位置：`~/workspace/projects/own-app/`（不含任何上游代码/资源）。
> 本文不是法律意见；正式收费发布前应请律师过一遍许可证与商标。

---

## 0. 先说清一条铁律

**改名、换皮、改包名、删 LICENSE，都不能避开 AGPL。**

- 只要复制了上游代码、或在上游代码上改（衍生作品），整个作品仍受 AGPL-3.0 约束：
  分发 APK、或通过网络提供服务时，必须向用户提供对应完整源码（AGPL 第 13 条的网络条款比 GPL 更严）。
- AGPL 并不禁止收费。fork 版完全可以收费卖，但买家有权拿到源码并再分发——这正是 Young 想避开的。
- 所以自有版的唯一合规路线是：**独立实现**。只参考「功能概念」（如"群组共享实时位置"这种想法本身不受版权保护），
  不复制上游的代码、界面布局细节、图标、文案、字符串、数据库结构、协议字段设计。
- 自研的 interop/ 与中继服务器是自己写的，可以带走（见第 1 节审计），但要先切断它们对上游的耦合点。

---

## 1. 审计：fork 各模块来源与规模

统计方法：2026-12-14 本地工作树实测（排除 `.git/.gradle/build`）。
行数含 `.kt/.kts/.java/.swift/.xml/.md/.js/.json/.toml` 等文本文件；
`core-db` 行数被 31 个 JSON schema 撑大，`core-resources` 被多语言字符串 XML 撑大，
`appwrite-android` 被 453 个 Markdown 文档撑大——看规模时以文件数和 Kotlin 文件数为准。
自研增量以 git diff 为准：上游基线 `29c636b4f`（Merge branch 'dev'）到 HEAD，
共 102 个文件、+31,257 / −3 行，其中 interop/ 占 99 个文件、+31,214 行；
interop 之外只改了 3 个文件（新增 `.github/workflows/build-direct.yml` 39 行、
`.gitignore` 加一行、`.gitmodules` 改子模块 URL）。

### 1.1 上游 AGPL 部分（根目录 LICENSE = GNU AGPL v3）

| 模块 | 文件数 | 文本行数 | 说明 |
|---|---:|---:|---|
| core-base | 28 | 923 | KMP 基础工具 |
| core-db | 111 | 52,347 | 数据库层（78 个 .kt + 31 个 JSON schema） |
| core-domain | 303 | 45,444 | 业务逻辑（300 个 .kt），上游核心 |
| core-presentation | 172 | 29,598 | 5 个子模块的 ViewModel/状态 |
| core-resources | 345 | 35,371 | 图标 150 个 SVG、字符串 171 个 XML、字体 7 个 TTF、图片 |
| core-ui | 171 | 40,774 | 5 个子模块的 Compose UI 与主题 |
| shared | 22 | 3,497 | KMP 聚合层 |
| androidApp（interop 之外） | 约 204 | 约 20,755 | 原有 Android 层：ui 74 个 .kt、tracking/provider/remote/notification 等；含上游图标/启动图/占位图与 AndroidManifest |
| iosApp（含 appwrite-apple 子模块） | 614 | 47,784 | Swift 299 个文件 + 本地化字符串等 |
| public / config | 6 | 53 | 上游 logo、横幅图、配置 JSON |
| .github/workflows/tests.yml | 1 | 96 | 上游 CI |

结论：**以上全部不能带进自有版**，包括看似不起眼的：

- 图标（core-resources 的 150 个 SVG、androidApp 的 mipmap 启动图标、`ic_launcher-playstore.png`）；
- 文案与多语言字符串（core-resources 的字符串 XML、iosApp 的 .strings）；
- 字体（7 个 TTF，各自另有字体许可证，更不能默认带走）；
- 主题色值/设计系统实现（core-ui 的 AppTheme/AppColors）；
- 数据库表结构与 JSON schema、深链域名 `paralino.app`、包名 `app.paralino.android`；
- README/CONTRIBUTING/SECURITY 等文档与 public/ 宣传图。

这些必须全部自研或换用许可证干净的第三方替代（见 1.4）。

### 1.2 子模块（各自许可证，与主仓 AGPL 分开看）

| 子模块 | 文件数 | 行数 | 许可证（实测文件） | 自有版可用性 |
|---|---:|---:|---|---|
| parasodium | 33（.kt 10 + .so 4） | 1,855 | **MPL-2.0**（LICENSE + NOTICE：含 Lazysodium 衍生，Copyright Terl Tech Ltd） | 可用，但 MPL 是文件级 copyleft：改过它的文件要开源并保留声明；且它是上游作者的封装库，建议改用上游原版 Lazysodium 或 libsodium 官方绑定，避免"看起来像搬上游"的争议。interop/billing/EntitlementStore.kt 现在直接 import 它（见 1.3）。 |
| appwrite-android | 633（.kt 151 + .md 453） | 36,890 | **BSD-3-Clause**（LICENSE.md，Copyright Appwrite） | 许可证干净可用；但自有版后端走自有 ECS 中继，不需要 Appwrite SDK，默认不引入。 |
| iosApp/appwrite-apple | （含在 iosApp 计数内） | — | BSD-3-Clause（LICENSE） | 同上，自有版先做 Android，不引入。 |

### 1.3 自研部分（可以带走，但要切耦合）

**interop/**（`androidApp/src/main/java/app/paralino/android/interop/`）：
99 个文件（85 个 .kt + 13 个 .md + 1 个 .py），约 30,987 行（git diff 增量 +31,214 行，口径略有差异）。

| 子包 | 文件 | 行数 | 子包 | 文件 | 行数 |
|---|---:|---:|---|---:|---:|
| ui（含 vault/applock/standing/masking/billing 子界面） | 33 | 16,327 | masking | 9 | 1,575 |
| billing | 9 | 2,467 | wake | 5 | 1,339 |
| applock | 6 | 1,778 | vault | 7 | 1,003 |
| standing | 5 | 1,631 | screen | 5 | 916 |
| camera | 4 | 660 | audio | 3 | 618 |
| album / apps | 各 2 | 432 / 441 | model / signaling / notification / webrtc / audit | 1–2 | 65–246 |

耦合点（实测 import 扫描，这是搬运前必须处理完的清单）：

1. **28 个文件** import 上游 `app.paralino.core.*`，全部集中在 UI 层：
   `CoreAppIcons`（25 个文件用了 44 个不同图标名）+ `AppColors` + `AppTheme`。
   → 自有版用自有设计系统（Material 3 主题 + Material Icons Extended，Apache-2.0）逐个替换；
   图标名映射表要自己写，不能把上游 SVG 描一遍。
2. **1 个文件** `billing/EntitlementStore.kt` import `app.paralino.parasodium.*`。
   → 换成自有签名验证实现（Android Keystore + Ed25519/ ECDSA，JDK 自带或 BouncyCastle），或引原版 Lazysodium。
3. 包名与字符串：全部文件 package 是 `app.paralino.android.interop.*`，
   另有 Intent action 字符串（如 `app.paralino.android.interop.screen.START`）、注释里的 Paralino 字样 21 处。
   → 搬运脚本统一改包名（见第 3 节），注释文案人工过一遍改成自有说法。
4. 收款码图 `pay_qr_wechat.png` / `pay_qr_alipay.png`（未提交、Young 自己的图）在
   `androidApp/src/main/res/drawable-nodpi/`，不在 interop/ 内。→ 是自有素材，可带走，放进自有版 res 并改资源名。
   同目录的 `image_map_wide_placeholder.jpg` 是上游的，不能带。

**中继服务器**（`~/workspace/projects/paralino-relay/`）：自研，零依赖 Node。
10 个文件：`server.js` 2,562 行、`test/smoke.js` 1,216 行、README 245 行 + deploy/systemd/env 示例。
现有接口：`/health`、配对 `/pair/create|redeem`、信令 `/command`、授权票据 `/grant/verify`、
长期授权 `/standing/verify|status|revoke`、激活码 `/license/generate|redeem|status|revoke`、
订单 `/order/create|status|revoke` + 微信/支付宝回调占位、权益 `/entitlement/*`、`/turn/config`。
结论：**可整体沿用**（改名、改文案即可），但它目前没有账号/群组/定位存储（见 4.5）。

**其他自研**：`.github/workflows/build-direct.yml`（39 行）可参考重写；
`.gitignore/.gitmodules` 的改动无版权问题，但自有版不需要子模块。

### 1.4 第三方库许可证核查清单（自有版引入前逐个确认，留档）

原则：优先 Apache-2.0 / MIT / BSD；MPL 可用但要履行文件级开源义务；LGPL/GPL/AGPL 默认不用。

| 类别 | 候选 | 许可证（需引入时复核版本） | 备注 |
|---|---|---|---|
| AndroidX / Compose / Material 3 | androidx.* | Apache-2.0 | 保留 NOTICE 即可 |
| Material Icons Extended | androidx.compose.material:material-icons-extended | Apache-2.0 | 替代上游 CoreAppIcons |
| Kotlin / kotlinx 协程与序列化 | org.jetbrains.kotlinx | Apache-2.0 | |
| OkHttp | com.squareup.okhttp3 | Apache-2.0 | interop 已在用 |
| Room / DataStore / WorkManager | androidx.* | Apache-2.0 | 自有数据库 |
| Coil（图片加载，相册功能） | io.coil-kt | Apache-2.0 | |
| CameraX | androidx.camera | Apache-2.0 | 替代手写 camera2 的部分可评估 |
| WebRTC | org.webrtc:google-webrtc | BSD-3-Clause（WebRTC 本体） | interop/webrtc 目前只是接口抽象，未真正引入；引入时核对该 AAR 的分发条款与体积 |
| 加密 | Android Keystore + JDK Ed25519；或 Lazysodium 原版 | Apache-2.0 / ISC（libsodium） | 替代 parasodium；核查清单单独留档 |
| 地图 | 高德/腾讯 SDK（商业条款，见 4.4）；或 MapLibre | MapLibre 为 BSD-2-Clause | 地图数据与审图号是另一层合规，见 4.4 |
| 推送 | 极光/个推 SDK、厂商推送 SDK | 各厂商商业协议 | 含个人信息收集，隐私政策要写明，应用商店会审 |
| 二维码 | ZXing | Apache-2.0 | 配对扫码 |
| 崩溃统计（可选） | Sentry / Bugly | 商业/开源混合 | 默认不加，减少合规面 |

fork 的 `gradle/libs.versions.toml` 里还有 RevenueCat、Firebase、Sentry、Google Maps、
MapLibre Compose、UnifiedPush、moko-resources、Koin 等上游选型——自有版不照单全收，
按上表重新选；版本号也重新核定，不抄上游的版本组合。

### 1.5 审计结论一句话

上游 AGPL 部分约 1,970 个文件（core-* + shared + androidApp 原有 + iosApp + 资源），
**全部重写**；自研 interop 约 3.1 万行 + 中继约 4,000 行**可带走**，
前提是切掉 28 个 UI 文件的上游主题/图标耦合、1 个文件的 parasodium 耦合、全部包名与文案。
真正要从零自研的是上游提供的那套"位置共享主体"：账号、群组、实时定位、地图、历史轨迹、
地理围栏、推送——这正是第 4 节的工作量主体。

---

## 2. 自有版定位

- **形态**：先做单 Android 应用（Kotlin + Jetpack Compose），iOS 以后再说（不做 KMP，避免一上来背双端）。
- **名称/包名占位**：应用名占位「互通定位」（正式名待 Young 定，发布前查商标与应用商店重名）；
  包名占位 `com.young.interop`（上架前一旦确定不可更改，需用自己能长期持有的域名反写；无域名时先占位、发布前再定）。
- **图标/文案**：全部自有——图标自己画或找设计师并签转让；文案自己写，不翻译上游字符串；
  商店截图、介绍页、隐私政策、用户协议全部自有文本。
- **与 fork 版的关系**：
  - fork 版（AGPL）= 功能验证场：interop 新功能先在 fork 上跑通、真机验证；
    若对外分发 fork 版，必须按 AGPL 提供源码，且不能冒用 Paralino 商标/图标对外宣传。
  - 自有版 = 收费发布版：只接收"已验证的功能概念 + 自研 interop 代码（切耦合后）"，
    主体功能独立实现。两版不共享上游代码，interop 代码从 fork 迁入时走第 3 节的搬运流程并留记录。
  - 注意：若 fork 版已对外分发过，自有版仍可独立存在；但不要把 fork 版用户数据/账号体系直接迁过去冒充同一产品。

---

## 3. 复用自研 interop 的接法

1. **搬运方式**：骨架里预留 `feature/interop` 模块与 `tools/import-interop.sh`（默认 dry-run）。
   脚本只从 fork 的 interop/ 目录复制，拒绝复制其他任何路径；复制后自动改包名
   `app.paralino.android.interop` → `com.young.interop.feature.interop`（含 Intent action 字符串）。
2. **切耦合（人工，搬运后逐项清零并 grep 验证）**：
   - `AppTheme/AppColors` → 自有 `core/designsystem` 的主题与色板（自己定色，不抄上游色值表）；
   - `CoreAppIcons.*`（44 个图标名）→ Material Icons Extended 对应图标，映射表自写；
   - `parasodium` → 自有签名验证（见 1.4）；
   - 注释/字符串中的 Paralino 字样、指向 paralino.app 的链接全部删除或改自有；
   - 收款码图单独放入自有 res，资源名自定。
3. **接口适配**：interop 原本靠上层把成员/设备 ID 映射进来（model 层无上游依赖，这是好设计，保留）。
   自有版定义自己的 `MemberId/DeviceId/GroupId` 与账号体系，在 `feature/interop` 边界做一层 Adapter，
   不让 interop 反向依赖账号/群组模块的实现细节。
4. **验收**：搬运后全仓 grep `paralino`（大小写不敏感）必须为零（历史文档除外）；
   依赖树里不得出现上游模块与 parasodium/appwrite（除非按 1.4 明确决定引入并留档）。

---

## 4. 架构与功能清单

### 4.1 模块划分（骨架已按此建目录）

```
own-app/
├─ app/                    # 入口、导航、依赖组装
├─ core/
│  ├─ common/              # 结果类型、时间、ID、日志
│  ├─ designsystem/        # 自有主题、色板、组件（替代上游 AppTheme/CoreAppIcons）
│  ├─ network/             # OkHttp 封装、与中继/后端的 API 客户端
│  └─ database/            # Room：本地缓存、轨迹、围栏
├─ feature/
│  ├─ auth/                # 账号：注册/登录/设备绑定
│  ├─ groups/              # 群组：创建/邀请/成员/权限
│  ├─ map/                 # 地图与实时定位展示
│  ├─ history/             # 历史轨迹
│  ├─ places/              # 地理围栏与地点提醒
│  ├─ notifications/       # 推送接入与本地通知
│  ├─ interop/             # 自研互通功能迁入区（相册/屏幕/摄像头/麦克风/应用使用/保存库/应用锁/长期授权/唤醒/遮蔽/付费）
│  └─ billing/             # 付费与激活码（与 interop/billing 对接）
└─ tools/import-interop.sh # interop 搬运脚本（dry-run 默认）
```

定位采集（前台服务、后台保活、省电策略）放在 `feature/map` 的 data 层或独立 `core/location`，
二期再拆；一期先保证"能采、能传、能在地图上看"。

### 4.2 核心功能自研清单（上游有、自有版必须自己写的）

1. 账号：手机号/邮箱注册登录、令牌刷新、多设备绑定与解绑、注销账号（应用商店强制要求）。
2. 设备配对：配对码/二维码（中继已有 pair 接口可复用协议概念，字段自定）。
3. 群组：一对一与一对多、邀请链接/邀请码、成员角色、退出/移除、共享开关（按群、按人、按时段）。
4. 实时定位：定位采集（GPS/网络/融合）、上报节流与省电档位、前台服务与通知、
   后台保活与各厂商省电白名单引导、位置平滑与过期标记、电量/速度/精度等设备状态。
5. 地图：地图 SDK 接入、成员标记与聚合、点击详情、坐标系处理（国内 GCJ-02）、
   隐私区（模糊位置）可二期。
6. 历史轨迹：本地+服务端存储、按日查询、轨迹线绘制、停留点、导出/删除、保留期策略。
7. 地理围栏：地点 CRUD、进出判定（端侧为主、服务端兜底）、提醒推送、防抖。
8. 通知：推送通道接入（见 4.4）、通知分类与开关、低电量/到离提醒、互通请求提醒。
9. 互通功能：迁入自研 interop（见第 3 节）+ 与账号/群组的适配 + WebRTC 真正接入
   （屏幕/摄像头实时流目前是接口抽象，未实现，这是隐藏的大头）。
10. 保存库：迁入 vault；与应用锁联动；备份/导出格式自定。
11. 付费：激活码路线沿用（¥50、个人收款码 + 服务器签发设备绑定激活码）；
    官方微信/支付宝商户支付等有营业执照后再接，接口预留。
12. 合规与发布：隐私政策/用户协议、权限说明与最小化、个人信息清单、第三方 SDK 清单、
    应用备案（ICP/APP 备案）、软著（可选但商店常用）、各商店上架材料。

### 4.3 分期与工作量估算（人日，单人全职、含自测，不含等审核）

诚实标注：这是量级估算，不是承诺。真机适配（各厂商后台杀进程、定位权限差异）
和 WebRTC 接入是最容易超支的两项；Young 本人真机测试与素材提供的时间不计在内。

| 期 | 内容 | 人日区间 |
|---|---|---:|
| 一期 MVP | 工程与设计系统、账号+设备配对、群组、实时定位上报/展示、地图接入、基础推送、后端账号/群组/定位接口（4.5）、隐私政策与上架材料 | 35–55 |
| 二期 | 历史轨迹、地理围栏与到离提醒、低电量提醒、共享精细控制（时段/模糊/按人开关）、省电档位与保活打磨 | 20–35 |
| 三期 | interop 迁入与切耦合（28 个 UI 文件换主题/图标 + parasodium 替换 + 适配层）、保存库/应用锁/长期授权联调、付费激活码全链路 | 15–25 |
| 四期 | WebRTC 真接入（屏幕/摄像头实时流、TURN 联调、弱网与重连）、遮蔽 OCR 引擎接入、真机矩阵测试与修 bug | 20–40 |
| 合计 | 到"可收费发布"（一至三期）约 70–115 人日；含四期约 90–155 人日 | — |

对照：fork 版因为站在上游肩膀上省掉了主体功能，所以快；自有版慢的正是这部分，没有捷径。
若只做"自用/小圈子分发"，可砍一期账号体系（只用配对码）、砍商店合规，约省 15–25 人日，
但收费对外卖时这些迟早要补。

### 4.4 地图与推送选型（国内可用）

**地图**（2026-12-14 查询，价格与配额以各平台控制台/商务报价为准，发布前复核）：

- 高德地图 Android SDK：功能最全、文档成熟。第三方报道称企业认证有免费月配额
  （基础 LBS 约 300 万次/月量级），但商业使用被要求购买「技术服务许可」
  （报道价基础版约 5 万元/年、高级版约 10 万元/年）。**对 ¥50 客单价的小应用，这是最大一笔固定成本，
  必须在立项时就决定是否承担，或先用非商用/个人开发者身份验证、收费前再办授权并确认追溯风险。**
- 腾讯位置服务：官方配额页（lbs.qq.com/quotaImprove，2025-11-13 更新）明确：
  个人开发者有免费额度；企业认证可获最长 180 天测试额度；**企业或非公益组织正式上线须办商业授权，
  不享受免费服务**，移动端地图/定位 SDK 同样如此。报道价商业授权约 5 万元/年，
  授权后加量包约 ¥300/十万次。结论与高德相同：商用授权费是门槛。
- MapLibre + 开源瓦片：SDK 本身 BSD 许可、无授权费；但国内地图数据合规（审图号、坐标偏移、
  瓦片服务可用性与流量成本）要自己扛，境内正式运营风险高，只适合自用/海外版。
- 建议：一期用高德或腾讯其一（个人开发者额度先跑通），代码里把地图封装在 `feature/map` 的
  抽象层后，保留可替换性；收费发布前把商用授权费计入定价，或评估"地图只做展示、
  逆地理等调用放服务端并做缓存"以压调用量。**不要**用抓取/盗用他人 Key 的方式绕过。

**推送**：

- 厂商通道（华为/小米/OPPO/vivo/荣耀）是国内安卓送达率的关键；逐个接工作量大，
  极光推送/个推等聚合 SDK 有免费版（极光免费版有广播条数、厂商通道比例等限制，
  付费版价格需联系商务），一期建议聚合 SDK 起步，量大再评估直连厂商。
- 推送 SDK 会收集设备标识等个人信息：隐私政策、第三方 SDK 清单、商店审核都要如实写；
  互通类敏感通知只发"有请求"这类无内容提醒，正文走自有中继拉取。
- FCM 在国内不可靠，不作为主通道；自有长连接（中继 WebSocket）作兜底，
  但后台保活受厂商省电策略限制，不能替代厂商推送。

### 4.5 服务器：沿用 ECS 中继需补的后端

现有中继只做信令/配对/票据/激活码/订单占位，**没有**账号、群组、定位存储。自有版要补：

1. 账号服务：注册/登录（短信验证码需另购短信服务并实名）、密码哈希、令牌签发与刷新、注销与数据删除。
2. 设备与群组：设备注册、群组 CRUD、邀请、成员关系、共享策略存储。
3. 定位存储：最新位置（高频写）、历史轨迹（按时间分区、保留期清理）、围栏与到离事件；
   ECS 2 核 2G 现规格只够小规模，轨迹量上来要加磁盘/升配，并做备份。
4. 推送网关：对接极光/厂商通道的服务端发送、设备 token 管理。
5. 安全与合规：全站 HTTPS（域名 + 证书 + APP 备案）、接口限流与防刷、日志脱敏、
   敏感数据加密存储；定位数据是敏感个人信息，存储与出境（如用境外服务）要合规。
6. 运维：数据库选型（SQLite 起步可，量大迁 PostgreSQL）、迁移脚本、监控告警、备份恢复演练。

中继现有接口可保留并改名复用；新增接口与旧接口分开版本（如 `/v2/...`），避免 fork 版与自有版互相干扰。

---

## 5. 法律与合规注意事项

1. **不复制**：代码、图标、图片、字体、文案、字符串、界面布局细节、数据库结构、协议字段——
   凡是上游的，一律不进自有版。功能概念可以参考，实现必须独立。
2. **clean-room 记录**：保留本审计、搬运脚本日志、grep 清零结果、第三方许可证清单、
   图标/文案来源凭证。将来若被质疑，这些记录就是"独立实现"的证据链。
   开发时尽量不打开上游源码对照着写主体功能；需要确认功能行为时看产品表现，不看实现。
3. **商标**：不用 Paralino 名称、logo、近似图标对外宣传；自有名称发布前查商标与商店重名。
4. **AGPL fork 版的义务**：只要分发 fork 版 APK 或用它对外提供网络服务，就要提供对应源码；
   内部自用测试不触发。收费与否不影响这一义务。
5. **收费与税务**：个人收款码 + 激活码是过渡方案；收入规模上来后涉及经营主体、发票与纳税，
   应办个体工商户/营业执照并接官方支付。无证照长期经营有被投诉与封号风险，定价时预留合规成本。
6. **个人信息保护**：定位、相册、屏幕、摄像头、麦克风都是敏感个人信息。
   互通功能必须坚持"明确同意、可撤销、有审计、分享时有可见提示"的现有设计；
   隐私政策要逐项写清收集目的、范围、保存期与删除方式，商店与监管都会查。
7. **地图与测绘**：境内地图展示与定位服务涉及测绘资质与审图号，
   用高德/腾讯等持证服务商的 SDK 是常规合规路径；自建瓦片服务境内运营风险高。
8. **应用商店**：国内商店普遍要求 APP 备案、隐私合规检测、权限说明；
   屏幕录制/无障碍/后台定位等敏感权限要有正当理由与演示视频，预留审核被拒的迭代时间。

---

## 6. 未验证项（诚实清单）

- 本审计基于本地工作树与 git 历史，未逐行比对上游每个文件是否被改过；
  interop 之外仅 3 个文件的改动结论来自 git diff，可信度高。
- interop 代码本身是否曾参考上游实现细节，未做逐行溯源；迁入前建议抽查 UI 层，
  确认布局与文案是自有表达（它用了上游主题/图标，换掉后风险显著下降）。
- 地图商用授权价格来自第三方报道与腾讯官方配额页，高德官方价格未在本次核实到一手页面，
  立项时以控制台与商务报价为准。
- 工作量为量级估算，未含商店审核、备案、软著的等待时间，也未含 iOS 版。
- 骨架未编译（按任务要求）；版本号为占位，首次同步前需核定 AGP/Kotlin/Compose 的兼容组合。
