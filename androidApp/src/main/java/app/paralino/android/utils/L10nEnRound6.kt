package app.paralino.android.utils

/** 修复轮6（短视频发布页/作品可见范围）英文词条。 */
internal fun round6Chunk(m: MutableMap<String, String>) {
    m["仅自己可见"] = "Only me"
    m["隐藏"] = "Hidden"
    m["所有登录用户都能看"] = "Everyone signed in can watch"
    m["只有好友和你自己能看"] = "Only friends and you can watch"
    m["只有你自己能看"] = "Only you can watch"
    m["不在公开和好友列表里显示，只有你自己能看"] =
        "Not shown in public or friends lists; only you can watch"
    m["谁能看这条作品"] = "Who can watch this video"
    m["已改为"] = "Changed to "
    m["正在保存…"] = "Saving…"
    m["可见范围修改失败，请稍后重试"] =
        "Could not change visibility. Please try again later."
    m["已修改，但服务器返回不完整，请刷新确认"] =
        "Changed, but the server reply was incomplete; refresh to confirm"
    m["发布作品"] = "Post video"
    m["存草稿"] = "Save draft"
    m["已存草稿，下次点发布接着发"] =
        "Draft saved. Tap Post next time to continue."
    m["▶ 封面预览"] = "▶ Cover"
    m["添加位置"] = "Add location"
    m["可不填"] = "Optional"
    m["输入位置名称（可不填）"] = "Location name (optional)"
    m["加入合集"] = "Add to collection"
    m["不加入合集"] = "No collection"
    m[" 条"] = " videos"
    m["新建合集名"] = "New collection name"
    m["创建中…"] = "Creating…"
    m["新建并加入"] = "Create and add"
    m["默认公开。发布后还能在作品页或「我的作品」里改成好友可见、仅自己可见或隐藏。视频最长 10 分钟、不超过 100MB，每天最多发 10 条，封面自动截取。"] =
        "Public by default. After posting, you can change it to " +
            "friends-only, only-me or hidden from the video page or " +
            "My videos. Up to 10 minutes and 100 MB, 10 videos a day; " +
            "the cover is captured automatically."
    m["正在上传 "] = "Uploading "
    m["%，别关页面；失败会说明原因可重试"] =
        "%. Keep this page open; failures explain why and can retry."
    m["手动添加"] = "Add manually"
    m["手动添加地图源"] = "Add a map source manually"
    m["如 我的卫星图"] = "e.g. My satellite map"
    m["瓦片模板"] = "Tile template"
    m["保存并切换"] = "Save & switch"
    m["剪贴板是空的：先复制瓦片模板，再点一键粘贴添加；也可以点「手动添加」自己填。"] =
        "Clipboard is empty: copy a tile template first, or tap " +
            "Add manually to type it yourself."
    m["模板里要有 {z}、{x}、{y}（或奥维的 {\$z}、{\$x}、{\$y}），保存后立即切换到这个地图源。"] =
        "The template must contain {z}, {x} and {y} (or Ovital's " +
            "{\$z}, {\$x}, {\$y}). Saving switches to this source."
}
