package app.paralino.core.utils

import androidx.compose.ui.text.intl.Locale

// My Love 对外分享的统一口径（任务 H）：所有邀请分享、分享应用、
// 个人码分享的文案都带同一个国内可打开的下载链接，链接只在这里
// 定义一处，改地址只改这一行，各分享入口不得再各写一份。
// 链接指向杭州 ECS 的下载页，国内直连、无需 VPN（任务 46-A
// 已用 curl 核查页面与 APK 均返回 200）；分享文案明示这一点，
// 对方不用猜要不要开 VPN。
const val MY_LOVE_DOWNLOAD_URL: String = "http://121.43.61.114/mylove/"

// 给分享文案补上下载链接：文案已含链接时原样返回，防重复拼接；
// 正文为空时只给下载行。纯复制邀请码不走这里，保持纯码方便粘贴。
fun myLoveShareText(body: String): String {
    val text = body.trim()
    if (text.contains(MY_LOVE_DOWNLOAD_URL)) {
        return text
    }
    val downloadLine = if (Locale.current.language == "zh") {
        "下载 My Love：" + MY_LOVE_DOWNLOAD_URL + "（国内直连，无需VPN）"
    } else {
        "Download My Love: " + MY_LOVE_DOWNLOAD_URL
    }
    return if (text.isEmpty()) downloadLine else text + "\n" + downloadLine
}
