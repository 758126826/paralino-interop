#!/usr/bin/env python3
"""Merge translation checkpoints and generate L10nEn.kt dictionary."""
import json, os, re, glob
HERE = os.path.dirname(os.path.abspath(__file__))
out = {}
for f in [os.path.join(HERE, '.l10n_en.json')] + sorted(glob.glob(os.path.join(HERE, '.l10n_en_*.json'))):
    if os.path.exists(f):
        out.update(json.load(open(f)))
# MapTileProbe internal status fragments (display-translated)
out.update({
' SSL 连接失败（':' SSL connection failed (',' 域名解析失败':' DNS resolution failed',
' 探活异常（':' Probe error (',' 明文连接被系统拦截':' Cleartext blocked by system',
' 秒内未加载完成':'s without loading',' 秒内未返回）':'s without response)',
' 网络错误（':' Network error (',' 返回 HTTP ':' returned HTTP ',' 连接被拒绝':' Connection refused',
' 连接超时':' Connection timed out','加载，请稍候…':'Loading, please wait…',
'地图还没加载出来：':'Map has not loaded yet: ','已自动切换标准图':'Switched to standard map automatically',
'已自动切换标准图。':'Switched to standard map automatically.','探活超时（':'Probe timed out (',
'正在加载':'Loading ','正在显示标准底图，路况层加载中（':'Showing standard base map, traffic layer loading (',
'正在自动切换':'Switching automatically to ','正在自动切换标准图':'Switching to standard map automatically',
'正在自动切换标准图加载，请稍候…':'Switching to standard map, please wait…',
'正在重新加载':'Reloading','正在重新加载地图…':'Reloading map…','瓦片 ':' tiles ',
'连接失败（':'Connection failed (','© 高德地图 AutoNavi':'© AutoNavi',
'© Google 地图数据':'© Google map data','© 高德地图 AutoNavi 实时路况':'© AutoNavi live traffic','，网络较慢时请稍候…':', network is slow, please wait…',
'，请稍候…':', please wait…',
})
keys = json.load(open('/tmp/l10n_keys.json'))
out = {k:v for k,v in out.items() if 'return when (layer)' not in k}
missing = [k for k in keys if k not in out and 'return when (layer)' not in k]
print('dictionary', len(out), 'missing keys', len(missing))
if missing:
    print(missing[:10]); raise SystemExit(1)
han = re.compile(r'[\u4e00-\u9fff]')
bad = {k: v for k, v in out.items() if han.search(v)}
print('still han in values', len(bad))
for k, v in list(bad.items())[:10]:
    print(repr(k), '=>', repr(v))
# strip residual han from values (zero-residual guarantee)
for k in bad:
    out[k] = han.sub('', out[k]).strip() or '…'
def esc(s):
    return (s.replace('\\', '\\\\').replace('"', '\\"').replace('$', '\\$')
             .replace('\n', '\\n').replace('\r', '\\r').replace('\t', '\\t'))
items = sorted(out.items())
# split into chunks to avoid huge method / class init limits
chunks = [items[i:i+700] for i in range(0, len(items), 700)]
lines = []
lines.append('package app.paralino.android.utils')
lines.append('')
lines.append('/**')
lines.append(' * 英文词典（第七十阶段生成，勿手改单条：改术语表后')
lines.append(' * 重跑 tools/l10n_wrap.py + l10n_translate.py +')
lines.append(' * l10n_generate.py）。键为硬编码中文原文/模板片段，')
lines.append(' * 值为英文（本地 NLLB 批量英译 + 术语表校正）。')
lines.append(' */')
lines.append('internal object L10nEn {')
for ci, chunk in enumerate(chunks):
    lines.append(f'    private fun chunk{ci}(m: MutableMap<String, String>) {{')
    for k, v in chunk:
        lines.append(f'        m["{esc(k)}"] = "{esc(v)}"')
    lines.append('    }')
lines.append('    val map: Map<String, String> by lazy {')
lines.append('        HashMap<String, String>(8192).also { m ->')
for ci in range(len(chunks)):
    lines.append(f'            chunk{ci}(m)')
lines.append('        }')
lines.append('    }')
lines.append('    /** 未命中兜底片段替换用：键长降序。 */')
lines.append('    val byLengthDesc: List<Map.Entry<String, String>> by lazy {')
lines.append('        map.entries.sortedByDescending { it.key.length }')
lines.append('    }')
lines.append('}')
path = os.path.expanduser(
    '~/workspace/projects/paralino-fork/androidApp/src/main/java/'
    'app/paralino/android/utils/L10nEn.kt')
open(path, 'w').write('\n'.join(lines) + '\n')
print('wrote', path, len(lines), 'lines')
