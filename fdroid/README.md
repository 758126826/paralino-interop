# My Love F-Droid 免费精简版

## 构建
`./gradlew :androidApp:assembleFdroidReleaseLocal`
（CI：workflow_dispatch 传 fdroid=true，含闭源残留检查）

## 与收费版区别（功能少一点，明示）
- 全免费：无 ¥50 分档、无个人收款码资源、无收费入口（storeFree）。
- 无 ML Kit 闭源 OCR：共享屏幕/截屏整屏屏蔽、不发送原文
  （敏感应用同样整屏，子开关不可关；主人仍可关总开关并二次确认）。
  位置/SOS/围栏/群组/相册/摄像头/麦克风/通话不受影响。
- 无 GMS/Firebase/RevenueCat（同 direct 去谷歌版），无自更新安装权限，
  不上报 Sentry。默认英文，可切换中文等语言。
- 包名 com.mylove.family。

## 提交 F-Droid 还缺
1. GitLab 账号（gitlab.com 注册）→ fork fdroiddata → 把
   `fdroid/com.mylove.family.yml` 复制为 `metadata/com.mylove.family.yml`，
   commit 换正式 tag → 提 Merge Request，等审核。
2. 正式发版 tag（如 v2.7.1-fdroid）与版本号递增规矩。
3. 审核可能卡：预编译原生库（WebRTC/MapLibre/libsodium.so/sqlite）、
   NonFreeNet（自有中继+地图瓦片）、敏感权限（位置/摄像头/麦克风/
   屏幕捕获/应用使用）需在 MR 说明互相同意、可见指示、可撤销。
4. 固定域名 HTTPS（现为临时隧道地址）——审核与长期可用都应先解决。
