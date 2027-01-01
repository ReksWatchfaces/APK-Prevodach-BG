#!/usr/bin/env python3
"""Translate decoded APK XML and Smali strings through the authenticated OPUS Worker API."""
import concurrent.futures, json, os, pathlib, re, sys, time, urllib.error, urllib.request
import xml.etree.ElementTree as ET

WORKER=os.environ["OPUS_WORKER_URL"].rstrip("/")
TOKEN=os.environ["OPUS_AUTH_TOKEN"]
TARGET=os.environ["TARGET_LANGUAGE"]
WORKERS=max(1,min(int(os.environ.get("TRANSLATE_WORKERS","4")),8))
BATCH=32
PLACEHOLDER=re.compile(r'(%(?:\d+\$)?[-+#0-9.]*[a-zA-Z]|\\n|\\t|\\r|\$\{[^}]+\}|\{[A-Za-z0-9_.-]+\}|<[^>]+>|https?://\S+|@[A-Za-z0-9_./]+)')
SMALI=re.compile(r'(\bconst-string(?:/jumbo)?\s+v\d+,\s*")((?:\\.|[^"\\])*)(")')
TOKEN_RE=re.compile(r'^[\w./:$-]+$')

def eligible(s):
    return bool(s and s.strip() and len(s.strip())>=2 and re.search(r'[A-Za-zА-Яа-я]',s) and not TOKEN_RE.fullmatch(s.strip()))

def protect(s):
    parts=[]; saved=[]; last=0
    for m in PLACEHOLDER.finditer(s):
        parts.append(s[last:m.start()])
        token=f"ZXQPH{len(saved)}QXZ"
        saved.append((token,m.group(0))); parts.append(token); last=m.end()
    parts.append(s[last:])
    return "".join(parts),saved

def restore(s,saved):
    for token,value in saved:
        if s.count(token)!=1: raise RuntimeError(f"OPUS повреди защитен низ {token}")
        s=s.replace(token,value)
    return s

def api_batch(texts,source,target):
    payload=json.dumps({"source_language":source,"target_language":target,"texts":texts},ensure_ascii=False).encode()
    req=urllib.request.Request(WORKER+"/api/opus/translate",data=payload,headers={
        "Authorization":"Bearer "+TOKEN,"Content-Type":"application/json","Accept":"application/json"})
    last=None
    for attempt in range(3):
        try:
            with urllib.request.urlopen(req,timeout=240) as response:
                data=json.loads(response.read().decode("utf-8"))
            out=data.get("translations")
            if not isinstance(out,list) or len(out)!=len(texts) or any(not isinstance(x,str) or not x.strip() for x in out):
                raise RuntimeError("OPUS върна непълен или празен пакет.")
            return out
        except Exception as exc:
            last=exc
            if attempt<2: time.sleep(2**attempt)
    raise RuntimeError(f"OPUS API неуспешен след 3 опита: {last}")

def translate_all(values,source,target):
    if target==source: return list(values)
    unique=list(dict.fromkeys(values))
    prepared=[protect(x) for x in unique]
    batches=[prepared[i:i+BATCH] for i in range(0,len(prepared),BATCH)]
    results={}
    def work(batch):
        raw=[x[0] for x in batch]
        translated=api_batch(raw,source,target)
        return [restore(out,saved) for out,(_,saved) in zip(translated,batch)]
    with concurrent.futures.ThreadPoolExecutor(max_workers=WORKERS) as pool:
        futures={pool.submit(work,b):b for b in batches}
        done=0
        for future in concurrent.futures.as_completed(futures):
            batch=futures[future]
            translated=future.result()
            results.update((original,out) for (original,_),out in zip(batch,translated))
            done+=len(batch)
            print(f"OPUS {source}->{target}: {done}/{len(unique)}",flush=True)
    return [results[x] for x in values]

def translate_values(values):
    if TARGET=="ru": return list(values)
    stage1=translate_all(values,"ru","en")
    if TARGET=="en": return stage1
    return translate_all(stage1,"en",TARGET)

def smali_unescape(s):
    return re.sub(r'\\(["\\nrt])',lambda m:{"n":"\n","r":"\r","t":"\t"}.get(m.group(1),m.group(1)),s)
def smali_escape(s):
    return s.replace("\\","\\\\").replace('"','\\"').replace("\n",r"\n").replace("\r",r"\r").replace("\t",r"\t")

def android_escape(value):
    out=[]; slashes=0
    for ch in value:
        if ch in ("'",'"') and slashes%2==0: out.append("\\")
        out.append(ch)
        slashes=slashes+1 if ch=="\\" else 0
    return "".join(out)

root=pathlib.Path(sys.argv[1])
xml_items=[]
for path in root.glob("res/values*/*.xml"):
    try: tree=ET.parse(path)
    except Exception: continue
    for el in tree.iter():
        if el.tag in ("string","item") and el.text and el.get("translatable","true")!="false":
            if el.tag!="item" or el.get("type") in (None,"string"):
                if eligible(el.text): xml_items.append((path,tree,el,el.text))

smali_items=[]
for path in root.glob("smali*/**/*.smali"):
    try: content=path.read_text(encoding="utf-8")
    except Exception: continue
    for match in SMALI.finditer(content):
        value=smali_unescape(match.group(2))
        if eligible(value) and not value.startswith(("http://","https://","L","android.","java.","com.")):
            smali_items.append((path,match.start(2),match.end(2),value))

values=list(dict.fromkeys([x[3] for x in xml_items]+[x[3] for x in smali_items]))
print(f"Извлечени {len(values)} уникални текста; целеви език: {TARGET}.",flush=True)
translated=translate_values(values)
mapping=dict(zip(values,translated))
changed_xml={}
for path,tree,el,old in xml_items:
    new=android_escape(mapping.get(old,old))
    if new!=old: el.text=new; changed_xml[path]=tree
for path,tree in changed_xml.items(): tree.write(path,encoding="utf-8",xml_declaration=True)

changed_smali={}
for path,start,end,old in smali_items:
    changed_smali.setdefault(path,[]).append((start,end,smali_escape(mapping.get(old,old))))
for path,replacements in changed_smali.items():
    content=path.read_text(encoding="utf-8")
    for start,end,value in sorted(replacements,reverse=True): content=content[:start]+value+content[end:]
    path.write_text(content,encoding="utf-8")

print(json.dumps({"target":TARGET,"unique_strings":len(values),"xml_changed":sum(1 for x in xml_items if mapping.get(x[3],x[3])!=x[3]),"smali_changed":sum(1 for x in smali_items if mapping.get(x[3],x[3])!=x[3])},ensure_ascii=False),flush=True)
