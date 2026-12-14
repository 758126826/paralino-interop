# 中国地图方案（第十八阶段）

## 图源切换：谷歌卫星混合 + 高德大字体（2026-12-15，Young 指定）
- 卫星主源：谷歌卫星混合图大字体 512px，国内镜像
  `http://ggmap01.bosim.top:8880/vt/lyrs=s,h@900000000&hl=zh-CN&gl=CN&src=app&x={x}&y={y}&z={z}&s=Galileo&scale=2`，
  样式 tileSize=512。用户原模板的 `x={$x/2}&y={$y/2}&z={$z-1}` 正是
  MapLibre tileSize=512 时请求的坐标级，故模板直写 {x}/{y}/{z} 等价；
  512px 图覆盖 2x2 个 256 瓦片范围，标注字号约为普通瓦片两倍。
  影像与中文标注已混合，不叠标注层。https 同端口实测空回复，只能
  http 明文，靠 `res/xml/network_security_config.xml` 只放行
  ggmap01.bosim.top 与 wprd01-04.is.autonavi.com，其余仍禁明文。
- 标准主源（及路况底图）：高德大字体
  `http://wprd0{1-4}.is.autonavi.com/appmaptile?lang=zh_cn&size=1&style=7&x={x}&y={y}&z={z}&scl=1&ltype=7`，
  tileSize=256。ltype=7 为大字体渲染（同瓦片 36855 字节，不带 ltype
  只有 13072 字节）；scl=2 时 ltype 被忽略，故必须 scl=1。https 同
  模板返回同字节图，按用户模板保留 http。
- 备用源（探活失败自动互切，MapTileProbe）：卫星切高德 webst 影像
  style=6 + 标注 style=8 scl=2，标准切 webrd style=7 scale=1；
  卫星两源都失败落标准图，全部失败中文重试。谷歌镜像单瓦片实测
  3.3-8.2 秒（本机网络），探活超时对谷歌源放宽到 12 秒防误判；
  等 Idle 10 秒超时仍会切备用源并中文说明。
- 2026-12-15 curl 实测：北京、延津 z4/z10/z16 两源全部 200，谷歌
  512x512 JPEG、高德 256x256 PNG，中文大字标注目视确认；谷歌
  canonical z2、z19 同样 200；备用高德卫星/标注、路况同日 200。
- 坐标系：谷歌中国（gl=CN）与高德均为 GCJ-02，同一地标在两源瓦片
  相对位置对应；显示层 WGS-84 转 GCJ-02（Gcj02）不变，切源不换
  坐标口径，标记不偏移。
- 风险：谷歌镜像为第三方转发源，稳定性与授权无保证（可能随时停服
  或被封），故高德卫星备用与自动切换必须保留；正式商用仍须换官方
  SDK/Key（见下）。Young 手机国内网络下镜像耗时未验证。

## 现状（验证期）
- 瓦片：高德公开栅格瓦片 webrd01-04.is.autonavi.com（路网+中文标注 style=7）、
  webst01-04.is.autonavi.com（卫星 style=6 + 标注 style=8），国内直连不用 VPN。
- 坐标：存储/传输 WGS-84，上图前转 GCJ-02（Gcj02 自研实现，境外原样），
  点选回传转回 WGS-84。默认视角中国全境 104E/35N zoom 3.8，有定位后定位到本人。
- 主题：白玉背景 #FAF7F2 + 嫩粉/嫩红标记（本人嫩红、对方嫩粉），标注中文。
- 境外瓦片域名 openfreemap/maptiler 等已从样式口径清除；卫星主源
  改用国内镜像域名（见上节），不直连谷歌境外域名。

## 高清瓦片与默认图层（2026-12-14 curl 实测修正）
- 旧说法纠正：`size=1&scale=2` 不是高清。webrd 标准图 style=7 带
  scale=2、size=2、缺 size、缺 scale 一律 404（底图空白）；webst
  卫星 style=6 与标注 style=8 任何 size、scale 组合都返回同一张
  256px 图。MapsSDKProvider 里旧的 scale=2 模板已同步改掉，且
  MAPLIBRE_FREE 的 hasSatelliteMaps 改为 true（此前 false 让主页
  默认卫星与卫星开关被整体关掉，是主界面地图问题根因之一）。
- 高清正确参数：wprd 域名族 `scl=2`。标准图主源
  `https://wprd0{1-4}.is.autonavi.com/appmaptile?x={x}&y={y}&z={z}&lang=zh_cn&size=1&scl=2&style=7`
  实测 512px；卫星标注 `webst style=8 scl=2` 实测 512px；卫星影像
  style=6 只有 256px（无高清影像源）。512px 图填入 tileSize 256。
- 默认图层：卫星图（影像加高清标注），主页可切标准图，共享位置
  地图标准、卫星、路况三选一并持久化。谷歌卫星国内直连不可靠，
  不采用；腾讯、天地图官方瓦片需 key，不采用。
- 探活与备用源（主页与共享位置地图共用 MapTileProbe）：加载时并行
  探两个子域，失败自动换域名族（标准 wprd 与 webrd 互换、卫星
  webst 与 wprd 互换），卫星仍失败自动落标准图，全部失败显示中文
  重试；等 Idle 超时同样触发切源。MapLibre 每瓦片只选一个模板
  域名且失败不换域名，故必须整源切换，不能只靠四个子域。
- 我的位置图标：嫩红导航箭头加精度圈；默认视角中国全境、GCJ-02
  转换不变。

## 图层切换：标准 / 卫星 / 路况（共享位置地图）
- 入口：共享位置地图顶部三段按钮组「标准 | 卫星 | 路况」，用户主动选择，
  点选即时换底图（相机/标记不动），选中高亮；选择持久化在本机
  SharedPreferences `mylove_map/map_layer`（standard/satellite/traffic），
  下次进地图恢复；从没选过默认卫星。主页/选点等旧页面仍是卫星/标准
  二选一，未接三图层与持久化。
- 标准：wprd `style=7 scl=2` 高清；卫星：webst `style=6` 影像 +
  `style=8 scl=2` 高清标注。
- 路况：appmaptile 的 style 只有 6 影像 / 7 街道 / 8 标注，**没有路况
  style**；路况是独立透明瓦片层，必须叠在底图上（本实现叠标准图）：
  `https://tm.amap.com/trafficengine/mapabc/traffictile?v=1.0&t=1&x={x}&y={y}&z={z}&t={毫秒时间戳}`
  绿畅通 / 黄缓行 / 红拥堵 / 深红严重拥堵。末尾 `t=` 时间戳防缓存：
  每次切到路况（或在路况时再点一次「路况」）传入新时间戳绕过瓦片缓存
  拿最新路况；停留在路况期间不自动定时刷新。路况瓦片无 `scale=2`
  高清参数，tileSize 256；深色模式不给路况层降色，保证红绿可辨。
- 2026-12-14 实测：路况瓦片 z6 起 200、z4 与 z5 为 404，路况源
  minzoom=6，避免中国全境视角刷 404；探活路况层用北京 z12 瓦片，
  失败只提示并显示标准底图。
- 正式商用换官方 SDK 时路况对应 `AMap.setTrafficEnabled(true)`，
  不再直连 tm.amap.com 瓦片。

## 正式商用前必须办（Young）
1. 高德开放平台 lbs.amap.com 注册开发者账号（个人/企业实名）。
2. 创建「Android 平台」应用，填包名与签名 SHA1，申请 Key。
3. 替换为官方高德地图 SDK（3D 地图 SDK），Key 只放本机配置/服务器下发，不进仓库明文；
   保留审图号、版权标注与高德服务条款要求的归属信息。
4. 百度地图备选同理：lbsyun.baidu.com 申请 AK 后用官方 SDK，禁止直连抓瓦片。
5. 栅格瓦片直连仅作验证过渡，商用分发前完成 SDK 替换与授权确认。

## 未验证
- 未编译、未真机：512px 高清标准图与标注在真机清晰度、探活切备用源
  与卫星落标准图的实际触发、状态提示位置、路况层与底图对齐、
  GCJ-02 标记落点、深色栅格调色，待真机截图确认。curl 实测在
  本机网络完成，Young 手机运营商网络下各域名族连通性未验证。
