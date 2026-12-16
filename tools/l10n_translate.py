#!/usr/bin/env python3
"""Translate extracted Chinese keys to English with local NLLB.

Run with the mylove-i18n venv python. Checkpoint:
tools/.l10n_en.json (resume-safe). Overrides below are the
glossary for frequent/core terms; the rest is machine
translation (quality boundary noted in checklist).
"""
import json, os, re
import ctranslate2, sentencepiece as spm

HERE = os.path.dirname(os.path.abspath(__file__))
SHARD=int(os.environ.get('SHARD','0')); NSHARD=int(os.environ.get('NSHARD','1'))
CKPT = os.path.join(HERE, '.l10n_en.json' if NSHARD==1 else f'.l10n_en_{SHARD}.json')
BASE_CKPT = os.path.join(HERE, '.l10n_en.json')
keys = json.load(open('/tmp/l10n_keys.json'))
OVERRIDES = {
'取消':'Cancel','未知':'Unknown','妈妈':'Mom','爸爸':'Dad','返回':'Back','← 返回':'← Back','对方':'the other person',
'未知错误':'Unknown error','网络连接失败，请检查网络后重试':'Network connection failed. Check your network and try again',
'（已通知对方）':'(the other person has been notified)','知道了':'Got it','删除':'Delete',' 项':' items','家人':'family',
' 个点':' points','较低':'Low','的':'',' 秒后再试':'s before retrying',' 人':' people','共 ':'Total ',' 秒':'s',
'中等':'Medium','未命名设备':'Unnamed device','截屏':'Screenshot','已发送':'Sent','查看':'View','手机静止':'Phone stationary',
'保存':'Save',' 分钟':' min','根据速度约 ':'Based on speed, about ','经纬度':'Coordinates','已停止':'Stopped','失败':'Failed',
'群组':'Group','拒绝':'Decline','关闭':'Close','互通':'Interop','群成员':'Group members','请求':'Request','复制':'Copy',
'已过期':'Expired','位置':'Location','文件':'File','移动中':'Moving',' 米':' m','已保存':'Saved','好友':'Friends',
'停止':'Stop','手机号':'Mobile number','确定删除':'Delete for sure','所选群组':'Selected group','地点':'Place',
'刷新':'Refresh','成员':'Member','相册':'Album','麦克风':'Microphone','应用情况':'App usage','更多功能':'More features',
'前置摄像头':'Front camera','后置摄像头':'Rear camera','语音通话':'Voice call','视频通话':'Video call','已复制':'Copied',
'已拒绝':'Declined','长期授权':'Long-term authorization','同意':'Agree','不同意':'Disagree','确认':'Confirm','确定':'OK',
'设置':'Settings','登录':'Log in','注册':'Register','退出登录':'Log out','账号':'Account','密码':'Password','邮箱':'Email',
'验证码':'Verification code','发送':'Send','共享':'Share','正在共享':'Sharing','停止共享':'Stop sharing',
'点击关闭共享':'Tap to stop sharing','点击停止查看':'Tap to stop viewing','暂未同意，请等待':'Not agreed yet, please wait',
'群主':'Group owner','我是群主':'I am the group owner','邀请':'Invite','邀请码':'Invite code','围栏':'Fence','地图':'Map',
'导航':'Navigate','我的位置':'My location','对方当前状态':"Other person's current status",'保险库':'Vault','录制':'Record',
'正在录制':'Recording','停录':'Stop recording','摄像头':'Camera','屏幕':'Screen','实时屏幕':'Live screen','剪贴板':'Clipboard',
'设备状态':'Device status','电量':'Battery','速度':'Speed','海拔':'Altitude','静止':'Stationary','走路':'Walking','跑步':'Running',
'骑车':'Cycling','开车':'Driving','高铁':'High-speed rail','飞机':'Plane','上楼':'Going upstairs','下楼':'Going downstairs',
'爬山':'Climbing','下山':'Descending','推测，不是确定':'estimate, not certain',' km/h 推测，不是确定':' km/h (estimate, not certain)',
'简体中文':'Simplified Chinese','跟随系统 / Follow system':'Follow system','注销账号':'Delete account',
'完整功能解锁（一次性）':'Full feature unlock (one-time)','查看一下':'Take a look','至少 ':'At least ','指定群组「':'Selected group "',
'最后活跃约 ':'Last active about ',' · 时长 ':' · Duration ','刷新中…':'Refreshing…','重试加载地图':'Retry loading map',
'先注册/登录':'Register/log in first','去注册/登录':'Go to register/log in','未提供（对方旧版本未回传）':'Not provided (older version)',
'设备登录状态失效，请重试':'Device login expired, please try again','请求失败，请检查网络后重试':'Request failed. Check your network and try again',
'登录状态已失效，请重新登录后重试':'Login expired, please log in again','回到本页点「重新检测状态」确认。':'Return to this page and tap "Recheck status" to confirm.',
'是':'Yes','否':'No','开启':'Turn on','已开启':'On','已关闭':'Off','允许':'Allow','全部':'All','其他':'Other','更多':'More',
'详情':'Details','历史':'History','记录':'Records','通知':'Notifications','提醒':'Reminder','警报':'Alert','结束':'End',
'开始':'Start','继续':'Continue','下一步':'Next','上一步':'Previous','跳过':'Skip','完成':'Done','提交':'Submit','搜索':'Search',
'添加':'Add','编辑':'Edit','修改':'Edit','更新':'Update','检查更新':'Check for updates','版本':'Version','关于':'About','帮助':'Help',
'男':'Male','女':'Female','未设置':'Not set','性别':'Gender','备注':'Remark','头像':'Avatar','昵称':'Nickname','名称':'Name',
'时间':'Time','日期':'Date','今天':'Today','昨天':'Yesterday','刚刚':'Just now','微信':'WeChat','支付宝':'Alipay','高德地图':'Amap',
'谷歌':'Google','卫星图':'Satellite','标准图':'Standard map','路况':'Traffic','加载中':'Loading','加载失败':'Failed to load',
'正在加载':'Loading','请稍候':'please wait','请稍候…':'please wait…','成功':'Success','错误':'Error','提示':'Notice','警告':'Warning',
'个人账户':'Personal account','个人授权信息':'Personal authorization info','分享':'Share','下载':'Download','安装':'Install',
'权限':'Permission','授权':'Authorization','已授权':'Authorized','未授权':'Not authorized','撤销':'Revoke','已撤销':'Revoked',
'保存成功':'Saved','删除成功':'Deleted','发送成功':'Sent','操作失败':'Operation failed','操作成功':'Done',
}
out = dict(OVERRIDES)
if os.path.exists(BASE_CKPT):
    out.update(json.load(open(BASE_CKPT)))
if CKPT!=BASE_CKPT and os.path.exists(CKPT):
    out.update(json.load(open(CKPT)))
todo = sorted([k for k in keys if k not in out], key=len)[SHARD::NSHARD]
print('todo', len(todo), flush=True)

TOKEN_RE = re.compile(r'(https?://[^\s，。；、）)]+|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}|JL39023|%\d+\$[a-zA-Z]|%%|%[a-zA-Z]|¥\d+(?:\.\d+)?|\b[A-Za-z]+[0-9][A-Za-z0-9_-]*\b)')
def protect(s):
    toks = []
    def rep(m):
        toks.append(m.group(0)); return f' ZXQ{len(toks)-1}QXZ '
    return TOKEN_RE.sub(rep, s), toks
def restore(s, toks):
    for i, t in enumerate(toks):
        s = re.sub(r'ZXQ\s*%d\s*QXZ' % i, t.replace('\\', '\\\\'), s)
    return s

# split long strings into <=80-char segments on sentence ends
plan = {}; seg_set = set()
for s in todo:
    if len(s) <= 80:
        plan[s] = [s]; seg_set.add(s)
    else:
        parts = re.split(r'(?<=[。；！？\n])', s)
        segs = []; buf = ''
        for p in parts:
            if len(buf) + len(p) > 80 and buf:
                segs.append(buf); buf = p
            else:
                buf += p
        if buf: segs.append(buf)
        plan[s] = segs; seg_set.update(segs)
segs = sorted([g for g in seg_set if re.search(r'[\u4e00-\u9fff]', g)], key=len)
print('segments', len(segs), flush=True)

d = os.path.expanduser('~/.cache/mylove-i18n/nllb-ct2-int8')
sp = spm.SentencePieceProcessor(model_file=os.path.join(d, 'sentencepiece.bpe.model'))
tr = ctranslate2.Translator(d, device='cpu', inter_threads=1, intra_threads=2)
seg_en = {}
B = 64
for start in range(0, len(segs), B):
    batch = segs[start:start+B]; srcs = []; metas = []
    for s in batch:
        p, toks = protect(s); metas.append(toks)
        srcs.append(['zho_Hans'] + sp.encode(p.replace('\n', ' '), out_type=str) + ['</s>'])
    res = tr.translate_batch(srcs, target_prefix=[['eng_Latn']] * len(batch),
                             beam_size=1, max_batch_size=8,
                             max_decoding_length=160, repetition_penalty=1.3)
    for s, r, toks in zip(batch, res, metas):
        seg_en[s] = restore(sp.decode([x for x in r.hypotheses[0]
                                       if x not in ('eng_Latn', '</s>')]), toks).strip()
    # checkpoint finished whole keys
    for s in todo:
        if s not in out and all(g in seg_en or not re.search(r'[\u4e00-\u9fff]', g) for g in plan[s]):
            en = ' '.join(seg_en.get(g, g) for g in plan[s]).strip()
            if s.startswith(' ') and not en.startswith(' '): en = ' ' + en
            if s.endswith(' ') and not en.endswith(' '): en = en + ' '
            out[s] = en
    json.dump(out, open(CKPT, 'w'), ensure_ascii=False, indent=0)
    print(start, '/', len(segs), 'keys done', len(out), flush=True)

han = re.compile(r'[\u4e00-\u9fff]')
bad = {k: v for k, v in out.items() if han.search(v)}
print('done', len(out), 'still han', len(bad))
for k, v in list(bad.items())[:20]:
    print(repr(k), '=>', repr(v))
print('empty', [k for k, v in out.items() if not v.strip() and k.strip()][:10])
