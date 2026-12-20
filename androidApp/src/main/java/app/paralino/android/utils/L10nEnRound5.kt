package app.paralino.android.utils

/** 第5轮（草稿定时/背景图/消息搜索/导出/倍速静音/文件预览）英文词条。 */
internal fun round5Chunk(m: MutableMap<String, String>) {
    m[" · "] = " · "
    m[" · 点这里打开"] = " · tap to open"
    m[" 条 · 本机 "] = " on server · "
    m["Word 文档"] = "Word document"
    m["⚠ 发布失败（被限制或含违规词）"] =
        "⚠ Publishing failed (restricted or blocked word)"
    m["✅ 已发布"] = "✅ Published"
    m["个人主页加载失败"] = "Could not load the profile"
    m["主页背景图已换好"] = "Profile background updated"
    m["到点服务器自动发布，关掉应用也会发；图片和投票不能定时。"] =
        "The server posts it at that time, even if the app is " +
            "closed. Photos and polls cannot be scheduled."
    m["动态/草稿/聊天记录存成一个文件（图片视频只列名字）"] =
        "Save posts, drafts and chats to one file " +
            "(media listed by name only)"
    m["压缩包"] = "Archive"
    m["去掉背景图"] = "Remove background"
    m["只搜你自己的聊天，撤回和已删除的不会出现。"] =
        "Searches only your own chats; recalled and deleted " +
            "messages never show up."
    m["安装包（谨慎打开）"] = "App package (open with care)"
    m["定时发布"] = "Schedule post"
    m["定时发布只存文字，图片和投票请立即发布"] =
        "Scheduled posts are text only; post photos and polls now"
    m["导出我的社交数据"] = "Export my social data"
    m["已保存，但服务器返回不完整，请刷新确认"] =
        "Saved, but the server reply was incomplete. Refresh to check."
    m["已取消静音"] = "Sound back on"
    m["已存进草稿箱（服务器，换手机还在），在「我 → 草稿箱」里发"] =
        "Saved to drafts on the server (kept across phones). " +
            "Post it from Me → Drafts."
    m["已定时，到点自动发布（关掉应用也会发）"] =
        "Scheduled. It will post automatically, even if the app is closed."
    m["已静音，下次打开还是静音"] =
        "Muted. It stays muted next time you open videos."
    m["幻灯片"] = "Slides"
    m["按关键词搜你和所有好友的聊天（只搜你自己的）"] =
        "Search all your chats by keyword (only your own)"
    m["搜聊天记录"] = "Search chats"
    m["播放速度 "] = "Playback speed "
    m["数据导出失败，请稍后重试"] =
        "Export failed. Please try again later."
    m["文件写不进去，换个位置再试"] =
        "Could not write that file. Try another location."
    m["文本"] = "Text"
    m["明天 9:00"] = "Tomorrow 9:00"
    m["服务器 "] = "Server "
    m["服务器草稿（换手机还在，可定时发布）"] =
        "Server drafts (kept across phones, can be scheduled)"
    m["本机草稿（只在这台手机）"] = "On-device drafts (this phone only)"
    m["正在导出…"] = "Exporting…"
    m["没搜到。换个关键词试试。"] = "Nothing found. Try another keyword."
    m["消息搜索失败，请稍后重试"] =
        "Message search failed. Please try again later."
    m["社交数据已导出到你选的文件里"] =
        "Social data exported to the file you picked"
    m["背景图保存失败，请稍后重试"] =
        "Could not save the background. Please try again later."
    m["背景图已去掉"] = "Background removed"
    m["草稿/定时只存文字"] = "Drafts/scheduled posts are text only"
    m["草稿保存失败，请稍后重试"] =
        "Could not save the draft. Please try again later."
    m["草稿已发布"] = "Draft published"
    m["草稿箱加载失败"] = "Could not load drafts"
    m["草稿箱只存文字，图片和投票请直接发布"] =
        "Drafts are text only; post photos and polls directly"
    m["表格"] = "Spreadsheet"
    m["转文字：还没开通，点上面听语音"] =
        "Transcript: not available yet. Tap above to listen."
    m["输入关键词，如：地址、发票"] = "Keyword, e.g. address, invoice"
    m["还没有主页背景图"] = "No profile background yet"
    m["这张图片读不了或太大了，换一张"] =
        "That image could not be read or is too large. Pick another."
    m["，下次打开还用这个速度"] = ", kept for next time"
    m["📝 存草稿箱"] = "📝 Save to drafts"
    m["📝 草稿"] = "📝 Draft"
    m["🕐 定时发布 · "] = "🕐 Scheduled · "
    m["🕐 定时发布："] = "🕐 Schedule: "
    m["🖼 换背景图"] = "🖼 Change background"
    m["已静音"] = "Muted"
    m["静音"] = "Mute"
    m["立即"] = "Now"
}

/** 修复轮2英文词条。 */
internal fun fixRound2Chunk(m: MutableMap<String, String>) {
    m["关注"] = "Following"
    m["推荐"] = "For You"
    m["还没关注任何人，先在推荐里关注作者"] =
        "You follow nobody yet. Follow authors in For You first."
    m["没有拍成：相机没写入视频，可重试或从相册选"] =
        "Recording failed: the camera wrote no video. Retry or pick from album."
    m["视频最长 10 分钟、不超过 100MB，每天最多发 10 条，封面自动截取。好友可见：只有好友和你自己能看；公开：所有登录用户都能看。"] =
        "Up to 10 minutes and 100MB, 10 per day, cover auto-captured. Friends only or public."
    m["视频太长了，最长 10 分钟，剪短一点再发"] =
        "Too long: max 10 minutes. Trim it first."
    m["选的不是视频文件，换一个视频"] = "That is not a video file."
    m["视频读不了：文件可能已被删除，重新选一个"] =
        "Cannot read the video; it may have been deleted. Pick again."
    m["视频超过 100MB（约 "] = "Video over 100MB (about "
    m["MB），剪短或压缩后再发"] = "MB). Trim or compress it first."
    m["视频是空文件，换一个"] = "The video file is empty."
    m["视频读取失败，重新选一个再试"] = "Reading the video failed. Pick again."
    m["视频读不了，换一个试试"] = "Cannot read the video. Try another."
}

/** 修复轮5英文词条（内置 CameraX 录制）。 */
internal fun fixRound5Chunk(m: MutableMap<String, String>) {
    m["没给相机权限，拍不了。点圆钮可再申请，或从相册选视频；也可在系统设置里给本应用打开相机权限。"] =
        "No camera permission, so recording is off. Tap the round " +
            "button to ask again, pick a video from your album, or " +
            "allow camera access for this app in system settings."
    m["没给麦克风权限，录的视频没有声音，可继续拍或从相册选"] =
        "No microphone permission: recordings will have no sound. " +
            "You can still record or pick from your album."
    m["相机打开失败（可能被其他应用占用，或这个摄像头不可用）。关掉其他相机应用后点翻转重试，或从相册选视频。"] =
        "Could not open the camera (another app may be using it, or " +
            "this camera is unavailable). Close other camera apps, " +
            "tap Flip to retry, or pick a video from your album."
    m["相机还在准备，稍等一下再点；一直打不开就从相册选视频"] =
        "The camera is still starting. Wait a moment and tap again; " +
            "if it never opens, pick a video from your album."
    m["录得太短，没有保存。再拍一次，或从相册选视频"] =
        "Too short, nothing was saved. Record again or pick from " +
            "your album."
    m["手机存储空间不够，清理后再拍，或从相册选视频"] =
        "Not enough storage on this phone. Free up space and record " +
            "again, or pick from your album."
    m["没有拍成：录制失败，可重试或从相册选视频"] =
        "Recording failed. Retry or pick a video from your album."
    m["没有拍成：录制启动失败，可重试或从相册选视频"] =
        "Recording could not start. Retry or pick a video from " +
            "your album."
    m["需要相机权限才能拍摄，点下方圆钮申请，或从相册选视频"] =
        "Camera permission is needed to record. Tap the round button " +
            "below to ask, or pick a video from your album."
    m["录制中不能翻转，先点圆钮停止"] =
        "Cannot flip while recording. Tap the round button to stop first."
    m["·前"] = " · front"
    m["·开"] = " · on"
    m["点圆钮开始录制，再点一次停止，最长 10 分钟"] =
        "Tap the round button to start, tap again to stop. " +
            "Up to 10 minutes."
    m["录制中，先点圆钮停止再选相册"] =
        "Recording: tap the round button to stop before picking " +
            "from your album."
}
