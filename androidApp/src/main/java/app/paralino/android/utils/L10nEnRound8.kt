package app.paralino.android.utils

/** 修复轮8（头像/续传/@跳转/E2E核验轮换备份/位置加密/推送）英文词条。 */
internal fun round8Chunk(m: MutableMap<String, String>) {
    m[" @了你："] = " mentioned you: "
    m[" 位好友。"] = " friends verified."
    m[" 把旧钥解旧消息，已核验 "] =
        " old keys kept for old messages, "
    m[" 的公钥指纹"] = "'s public key fingerprint"
    m["FCM token 没拿到（网络或谷歌服务问题），稍后再试"] =
        "Could not get the FCM token (network or Google services " +
            "issue). Try again later."
    m["FCM 推送已注册到服务器"] = "FCM push registered with the server"
    m["FCM 暂时不可用，请稍后重试"] =
        "FCM is temporarily unavailable. Please try again later."
    m["FCM 还没配置（缺 google-services.json），配置好后这里就能注册"] =
        "FCM is not configured yet (google-services.json missing). " +
            "Once configured, you can register here."
    m["FCM（谷歌）"] = "FCM (Google)"
    m["⚠ 指纹和上次核验时不一样了：对方可能换了手机或密钥轮换，也可能是公钥被偷换。请当面或打电话重新对一遍再标记。"] =
        "⚠ The fingerprint differs from when you verified it: they " +
            "may have changed phones or rotated keys, or the key " +
            "may have been swapped. Compare again in person or by " +
            "phone before marking verified."
    m["✓ 已核验：这串指纹和你核对过的一致。"] =
        "✓ Verified: this fingerprint matches the one you checked."
    m["公钥指纹核验、密钥轮换、换机备份码"] =
        "Key fingerprint check, key rotation, backup code"
    m["关闭"] = "Close"
    m["刷新"] = "Refresh"
    m["加密与密钥"] = "Encryption & keys"
    m["动态里 @你 · 点开看原动态 ›"] =
        "Mentioned in a post · tap to open ›"
    m["华为"] = "Huawei"
    m["华为/小米/OPPO/vivo/荣耀/魅族推送需要各自的 SDK 和服务器密钥，配好后这里会显示已配置。在那之前，应用靠保活和打开时补拉消息，请把应用加入电池白名单。"] =
        "Huawei/Xiaomi/OPPO/vivo/Honor/Meizu push each need their " +
            "SDK and server keys; once configured they will show " +
            "as configured here. Until then the app relies on " +
            "staying alive and catching up when opened, so add it " +
            "to the battery whitelist."
    m["原视频找不到了，可能已被删除或改成仅自己可见"] =
        "The original video was not found; it may have been " +
            "deleted or set to only-me"
    m["取消"] = "Cancel"
    m["取消核验"] = "Remove verification"
    m["各厂商推送通道状态、注册推送"] =
        "Push channel status and registration"
    m["备份密码"] = "Backup password"
    m["备份密码（至少 8 位）"] = "Backup password (at least 8 chars)"
    m["备份码导出失败，请重试"] =
        "Could not export the backup code. Please try again."
    m["备份码已复制，粘贴保存到安全的地方"] =
        "Backup code copied. Paste it somewhere safe."
    m["备份码已生成，复制保存好，不要发给别人"] =
        "Backup code created. Copy and keep it safe; do not send " +
            "it to anyone."
    m["复制备份码"] = "Copy backup code"
    m["复制指纹"] = "Copy fingerprint"
    m["头像上传失败，请检查网络后重试"] =
        "Avatar upload failed. Check your network and try again."
    m["头像已换好，好友在列表和动态里都能看到"] =
        "Avatar updated. Friends will see it in lists and posts."
    m["好友"] = "Friend"
    m["好友在和你的聊天里点 🔒 能看到这串指纹。你们当面或打电话对一遍，完全一致就说明服务器没偷换公钥，可以标记已核验。"] =
        "Friends can see this fingerprint by tapping 🔒 in your " +
            "chat. Compare it in person or by phone; if it matches " +
            "exactly, the server has not swapped the key and they " +
            "can mark it verified."
    m["密钥已恢复，旧加密消息可以解开了"] =
        "Key restored. Old encrypted messages can be read again."
    m["密钥轮换（前向保密）"] = "Key rotation (forward secrecy)"
    m["对方还没开通加密（旧版本或未登记），纯文字按普通消息发。"] =
        "They have not enabled encryption yet (old version or not " +
            "registered), so plain text is sent as a normal message."
    m["导入失败：备份码不对或密码错了，本机密钥没有改动"] =
        "Import failed: wrong backup code or password. This " +
            "phone's key was not changed."
    m["导入并恢复密钥"] = "Import and restore key"
    m["小米"] = "Xiaomi"
    m["已换上新密钥并通知服务器"] =
        "New key is active and the server has been told"
    m["已标记核验"] = "Marked as verified"
    m["已配置"] = "Configured"
    m["当前密钥生成于 "] = "Current key created "
    m["我"] = "Me"
    m["我的公钥指纹"] = "My public key fingerprint"
    m["指纹已复制"] = "Fingerprint copied"
    m["换新手机前先导出备份码保存好（截图/记事本都行），新手机导入后旧加密消息还能解。备份码用你设的密码加密，没有密码谁都解不开；密码忘了备份码就作废，服务器也找不回。"] =
        "Export and save a backup code before switching phones " +
            "(screenshot or notes app is fine). Importing it on " +
            "the new phone lets you read old encrypted messages. " +
            "The code is encrypted with your password; without it " +
            "nobody can open it, and if you forget the password " +
            "the code is useless and the server cannot recover it."
    m["换机恢复：导入密钥备份码"] =
        "New phone: import key backup code"
    m["换机恢复：导出密钥备份码"] =
        "New phone: export key backup code"
    m["换钥"] = "Rotate"
    m["换钥后新消息用新钥加密，旧消息仍能解。好友看到的你的指纹会变，已核验标记会提示重新核对。建议先导出一份备份码再换。"] =
        "After rotating, new messages use the new key and old " +
            "ones still decrypt. Friends will see a new " +
            "fingerprint for you and verified marks will ask to " +
            "re-check. Export a backup code first."
    m["换钥失败，请重试"] = "Key rotation failed. Please try again."
    m["推送注册失败，请稍后重试"] =
        "Push registration failed. Please try again later."
    m["推送状态加载失败，请检查网络后重试"] =
        "Could not load push status. Check your network and retry."
    m["推送的作用：应用被系统杀掉后，家人请求、SOS、消息还能通过厂商通道叫醒应用。通道要在服务器上配好密钥才能真推，下面是服务器的真实配置状态。"] =
        "Push lets family requests, SOS and messages wake the app " +
            "through vendor channels after the system kills it. " +
            "A channel only really pushes once its keys are " +
            "configured on the server; below is the server's " +
            "actual configuration."
    m["推送设置"] = "Push settings"
    m["新密钥已在本机生效，但发给服务器失败（"] =
        "The new key is active on this phone, but sending it to " +
            "the server failed ("
    m["旧版本（没记录）"] = "old version (not recorded)"
    m["暂时读不到本机密钥"] = "Cannot read this phone's key right now"
    m["服务器已配置这个通道"] =
        "The server has this channel configured"
    m["服务器未配置，暂时推不了"] =
        "Not configured on the server; cannot push yet"
    m["服务器还不支持换头像（旧版本），头像先只存这台手机"] =
        "The server does not support avatars yet (old version); " +
            "the avatar stays on this phone for now"
    m["服务器还没开通推送注册（旧版本），暂时注册不了"] =
        "The server has not enabled push registration yet (old " +
            "version), so registration is unavailable"
    m["服务器还没开通推送状态接口（旧版本）"] =
        "The server has not enabled the push status API yet " +
            "(old version)"
    m["未配置"] = "Not configured"
    m["本机加密密钥已按周期换新，旧消息仍能解；好友那边会看到新指纹"] =
        "This phone's encryption key was rotated on schedule; " +
            "old messages still decrypt and friends will see a " +
            "new fingerprint"
    m["本机已注册，服务器可以推到这台手机"] =
        "This phone is registered; the server can push to it"
    m["标记已核验"] = "Mark as verified"
    m["每 30 天自动换一把新密钥，旧钥只留本机解旧消息。换钥之后的新消息，就算旧钥日后泄露也解不开。换钥后好友那边看到的指纹会变，需要重新核对一次。"] =
        "A new key is generated every 30 days; old keys stay on " +
            "this phone only to read old messages. Messages sent " +
            "after rotation cannot be opened even if an old key " +
            "later leaks. Friends will see a new fingerprint and " +
            "should re-check it once."
    m["注册 FCM 推送"] = "Register FCM push"
    m["注册中…"] = "Registering…"
    m["注册本机 FCM 推送"] = "Register this phone for FCM push"
    m["点一条通知，跳到 @你的原处"] =
        "Tap a notification to jump to where you were mentioned"
    m["点下面按钮取这台手机的 FCM token 并注册到服务器。直装版没带 FCM、或还没配 google-services.json 时，会明示原因，不影响其它功能。"] =
        "Tap below to get this phone's FCM token and register it " +
            "with the server. If this build has no FCM or " +
            "google-services.json is not configured, the reason " +
            "is shown and other features are unaffected."
    m["点头像换头像，好友都能看到"] =
        "Tap the avatar to change it; friends will see it"
    m["生成备份码"] = "Create backup code"
    m["的头像"] = "'s avatar"
    m["短视频评论 · 点开看原视频 ›"] =
        "Video comment · tap to open the video ›"
    m["私聊里 @你 · 点开进聊天 ›"] =
        "Mentioned in a DM · tap to open the chat ›"
    m["立即换一把新密钥"] = "Rotate to a new key now"
    m["立即换一把新密钥？"] = "Rotate to a new key now?"
    m["粘贴备份码（MLKEY1: 开头）"] =
        "Paste the backup code (starts with MLKEY1:)"
    m["纯文字消息端到端加密，服务器只能看到密文。图片、文件、语音还没加密。"] =
        "Plain-text messages are end-to-end encrypted; the " +
            "server only sees ciphertext. Images, files and " +
            "voice are not encrypted yet."
    m["群头像已保存到这台手机"] = "Group avatar saved on this phone"
    m["群头像已换好，家人手机上也能看到"] =
        "Group avatar updated; family will see it on their phones"
    m["荣耀"] = "Honor"
    m["评论里 @你 · 点开看原动态 ›"] =
        "Mentioned in a comment · tap to open the post ›"
    m["还没核验：当面或打电话和对方对一遍指纹，完全一致再点「标记已核验」。"] =
        "Not verified yet: compare the fingerprint in person or " +
            "by phone, and only tap Mark as verified if it " +
            "matches exactly."
    m["这个版本没带 FCM（直装版），推送靠应用保活和打开时补拉"] =
        "This build has no FCM (direct build); push relies on " +
            "the app staying alive and catching up when opened"
    m["这张图片读不了或太大了，换一张"] =
        "That image cannot be read or is too large. Try another."
    m["这条通知的原内容找不到了，可能已被删除"] =
        "The original content was not found; it may have been deleted"
    m["频道"] = "Channel"
    m["频道里 @你 · 点开进频道 ›"] =
        "Mentioned in a channel · tap to open it ›"
    m["魅族"] = "Meizu"
    m["（暂无）"] = "(none yet)"
    m["），联网后打开应用会自动补发"] =
        "); it will be sent automatically when the app is opened " +
            "online"
    m["，本机保留了 "] = ", this phone keeps "
    m["🔒 加密与密钥"] = "🔒 Encryption & keys"
    m["🔒 加密核验"] = "🔒 Encryption check"
    m["🔔 推送设置"] = "🔔 Push settings"
}
