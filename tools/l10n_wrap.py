#!/usr/bin/env python3
"""Wrap hardcoded Chinese string literals with L10n.t/tp (phase 70).

Dry-run by default: extracts unique keys to /tmp/l10n_keys.json.
--apply rewrites sources. Logic-type Chinese (masking keywords,
coordinate labels, comparison/matching arguments, const values
agreed with the server, date patterns, regex) is left untouched.
"""
import os, re, json, sys
ROOT = os.path.expanduser('~/workspace/projects/paralino-fork/androidApp/src/main/java')
HAN = re.compile(r'[\u4e00-\u9fff]')
APPLY = '--apply' in sys.argv
keys = {}
stats = {'wrapped':0,'template':0,'excluded':0,'files':0}
excluded_samples=[]

def decode(s):
    out=''; i=0
    while i < len(s):
        c=s[i]
        if c=='\\' and i+1<len(s):
            n=s[i+1]
            mp={'n':'\n','t':'\t','r':'\r','\\':'\\','"':'"',"'":"'",'$':'$','b':'\b'}
            if n=='u' and re.match(r'[0-9a-fA-F]{4}',s[i+2:i+6] or ''):
                out+=chr(int(s[i+2:i+6],16)); i+=6; continue
            out+=mp.get(n,n); i+=2; continue
        out+=c; i+=1
    return out

def parse_string(t, i):
    parts=[]; buf=''; j=i+1
    while j < len(t):
        c=t[j]
        if c=='\\':
            buf+=t[j:j+2]; j+=2; continue
        if c=='"':
            parts.append(('lit',buf)); return j+1, parts
        if c=='$' and j+1<len(t) and (t[j+1].isalpha() or t[j+1]=='_'):
            m=re.match(r'[A-Za-z_][A-Za-z0-9_]*', t[j+1:])
            parts.append(('lit',buf)); buf=''
            parts.append(('expr', m.group(0))); j+=1+len(m.group(0)); continue
        if c=='$' and j+1<len(t) and t[j+1]=='{':
            depth=1; k=j+2
            while k<len(t) and depth>0:
                ch=t[k]
                if ch=='"':
                    if t.startswith('"""',k):
                        e=t.find('"""',k+3); k=(e+3 if e>=0 else len(t)); continue
                    e,_=parse_string(t,k); k=e; continue
                if ch=="'":
                    k+=1
                    while k<len(t):
                        if t[k]=='\\': k+=2; continue
                        if t[k]=="'": k+=1; break
                        k+=1
                    continue
                if t.startswith('//',k):
                    e=t.find('\n',k); k=len(t) if e<0 else e; continue
                if t.startswith('/*',k):
                    d=1;k+=2
                    while k<len(t) and d:
                        if t.startswith('/*',k): d+=1;k+=2
                        elif t.startswith('*/',k): d-=1;k+=2
                        else: k+=1
                    continue
                if ch=='{': depth+=1
                elif ch=='}': depth-=1
                k+=1
            parts.append(('lit',buf)); buf=''
            parts.append(('expr', t[j+2:k-1])); j=k; continue
        buf+=c; j+=1
    return j, parts

LOGIC_FUNCS = r'(t|tp|contains|startsWith|endsWith|equals|equalsIgnoreCase|indexOf|lastIndexOf|removePrefix|removeSuffix|substringBefore|substringAfter|substringBeforeLast|substringAfterLast|split|replace|Regex|matches|containsMatchIn|find|splitToSequence)'
def excluded(t, start, end, fname, content):
    before = t[max(0,start-120):start]
    after = t[end:end+30]
    if fname in ('CodePatternDetector.kt','L10nEn.kt','L10n.kt'): return 'detector'
    if fname=='MapTileProbe.kt': return 'map-status-internal'
    if re.search(r'const\s+val\s+[A-Za-z0-9_]+\s*(:[^=]*)?=\s*$', before): return 'const'
    if re.search(LOGIC_FUNCS+r'\s*\(\s*$', before): return 'logic-arg'
    if re.search(r'(==|!=)\s*$', before): return 'compare-before'
    if re.match(r'\s*(==|!=)', after): return 'compare-after'
    if re.match(r'\s*->', after): return 'when-branch'
    if re.search(r'@\w+(\.\w+)*\s*\(\s*$', before): return 'annotation'
    if fname=='HomeMapSearch.kt' and content in ('坐标','北纬','南纬','东经','西经','纬度','经度'): return 'coord-label'
    if re.fullmatch(r'[yMdHhmsSaEwWDdFzZ年月日时分秒\s\-/:.]+', content) and re.search(r'[yMdHms]',content) and HAN.search(content): return 'date-pattern'
    if content.startswith('(?') or (content.startswith('^') and '\\' in content): return 'regex'
    return None

def process_text(t,fname):
    out=[]; i=0
    while i < len(t):
        if t.startswith('//',i):
            e=t.find('\n',i); e=len(t) if e<0 else e
            out.append(t[i:e]); i=e; continue
        if t.startswith('/*',i):
            d=1;j=i+2
            while j<len(t) and d:
                if t.startswith('/*',j): d+=1;j+=2
                elif t.startswith('*/',j): d-=1;j+=2
                else: j+=1
            out.append(t[i:j]); i=j; continue
        if t.startswith('"""',i):
            e=t.find('"""',i+3); e=len(t) if e<0 else e+3
            out.append(t[i:e]); i=e; continue
        if t[i]=="'":
            j=i+1
            while j<len(t):
                if t[j]=='\\': j+=2; continue
                if t[j]=="'": j+=1; break
                if t[j]=='\n': break
                j+=1
            out.append(t[i:j]); i=j; continue
        if t[i]=='"':
            end,parts=parse_string(t,i)
            lit_text=''.join(decode(p[1]) for p in parts if p[0]=='lit')
            if not HAN.search(lit_text):
                out.append(t[i:end]); i=end; continue
            reason=excluded(t,i,end,fname,lit_text)
            if reason:
                stats['excluded']+=1
                if len(excluded_samples)<40: excluded_samples.append((reason,fname,lit_text[:60]))
                out.append(t[i:end]); i=end; continue
            has_expr=any(p[0]=='expr' for p in parts)
            if not has_expr:
                keys[lit_text]=keys.get(lit_text,0)+1
                out.append('L10n.t('+t[i:end]+')'); stats['wrapped']+=1
            else:
                args=[]
                for kind,val in parts:
                    if kind=='lit':
                        if val=='': continue
                        dec=decode(val)
                        if HAN.search(dec):
                            keys[dec]=keys.get(dec,0)+1
                            args.append('L10n.t("'+val+'")')
                        else:
                            args.append('"'+val+'"')
                    else:
                        args.append('('+process_text(val,fname)+')')
                out.append('L10n.tp('+', '.join(args)+')'); stats['template']+=1
            i=end; continue
        out.append(t[i]); i+=1
    return ''.join(out)

def process(path):
    t=open(path,encoding='utf-8').read()
    fname=os.path.basename(path)
    new=process_text(t,fname)
    if new!=t:
        stats['files']+=1
        pkg=re.search(r'^package\s+([\w.]+)',new,re.M)
        if pkg and pkg.group(1)!='app.paralino.android.utils' and 'import app.paralino.android.utils.L10n' not in new:
            new=new[:pkg.end()]+'\n\nimport app.paralino.android.utils.L10n'+new[pkg.end():]
        if APPLY:
            open(path,'w',encoding='utf-8').write(new)
    return new!=t

for dp,_,fs in os.walk(ROOT):
    for f in sorted(fs):
        if f.endswith('.kt'):
            process(os.path.join(dp,f))
print(stats)
print('unique keys',len(keys))
for s in excluded_samples: print(s)
json.dump(keys,open('/tmp/l10n_keys.json','w'),ensure_ascii=False,indent=0)
