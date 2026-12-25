#!/usr/bin/env python3
"""Fast Android resource/Smali translator using bounded parallel LibreTranslate requests."""
import os, re, sys, json, pathlib, urllib.request, urllib.error, time
from concurrent.futures import ThreadPoolExecutor, as_completed

ENDPOINT=os.environ["TRANSLATE_URL"].rstrip("/")
TARGET=os.environ["TARGET_LANGUAGE"]
API_KEY=os.environ.get("TRANSLATE_API_KEY","")
WORKERS=max(1,min(int(os.environ.get("TRANSLATE_WORKERS","4")),8))
BATCH_SIZE=max(5,min(int(os.environ.get("TRANSLATE_BATCH_SIZE","20")),40))
TIMEOUT=max(5,int(os.environ.get("TRANSLATE_TIMEOUT","25")))
PLACEHOLDER=re.compile(r'(%(?:\d+\$)?[-+#0-9.]*[a-zA-Z]|\\n|\\t|\\r|\$\{[^}]+\}|\{[A-Za-z0-9_.-]+\}|<[^>]+>|https?://\S+|@[A-Za-z0-9_./]+)')
TOKEN_RE=re.compile(r'^[\w./:$-]+$')
CACHE={}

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

def restore_protected(text,saved):
    # Never accept a translation if LibreTranslate altered or dropped a token.
    for token,value in saved:
        if text.count(token) != 1:
            raise ValueError(f"Translation engine changed protected token {token}")
        text=text.replace(token,value)
    return text

def translate_one(s):
    if not eligible(s): return s
    q,saved=protect(s)
    data={"q":q,"source":"auto","target":TARGET,"format":"text"}
    if API_KEY: data["api_key"]=API_KEY
    url=ENDPOINT if ENDPOINT.endswith("/translate") else ENDPOINT+"/translate"
    for attempt in range(3):
        try:
            req=urllib.request.Request(url,data=json.dumps(data,ensure_ascii=False).encode(),headers={"Content-Type":"application/json"})
            with urllib.request.urlopen(req,timeout=TIMEOUT) as r:
                out=json.loads(r.read().decode())["translatedText"]
            out=restore_protected(out,saved)
            return out
        except Exception as e:
            if attempt==2:
                print(f"WARNING: keeping source text after translation error: {e}",file=sys.stderr,flush=True)
                return s
            time.sleep(0.5*(attempt+1))
    return s

def translate_batch(batch):
    active=[(i,s) for i,s in enumerate(batch) if eligible(s)]
    output=list(batch)
    if not active: return output
    prepared=[protect(s) for _,s in active]
    data={"q":[item[0] for item in prepared],"source":"auto","target":TARGET,"format":"text"}
    if API_KEY: data["api_key"]=API_KEY
    url=ENDPOINT if ENDPOINT.endswith("/translate") else ENDPOINT+"/translate"
    for attempt in range(3):
        try:
            req=urllib.request.Request(url,data=json.dumps(data,ensure_ascii=False).encode(),headers={"Content-Type":"application/json"})
            with urllib.request.urlopen(req,timeout=TIMEOUT*2) as r:
                payload=json.loads(r.read().decode())
            translated=payload.get("translatedText")
            if not isinstance(translated,list) or len(translated)!=len(active):
                raise ValueError("Translation engine returned an unexpected batch response")
            for (index,_),(out,(_,saved)) in zip(active,zip(translated,prepared)):
                output[index]=restore_protected(out,saved)
            return output
        except Exception as e:
            if attempt==2:
                print(f"WARNING: batch failed; retrying {len(active)} eligible strings individually: {e}",file=sys.stderr,flush=True)
                for index,source in active: output[index]=translate_one(source)
                return output
            time.sleep(0.75*(attempt+1))
    return output

def smali_unescape(s):
    return re.sub(r'\\(["\\nrt])',lambda m:{'n':'\n','r':'\r','t':'\t'}.get(m.group(1),m.group(1)),s)
def smali_escape(s):
    return s.replace('\\','\\\\').replace('"','\\"').replace('\n',r'\n').replace('\r',r'\r').replace('\t',r'\t')

root=pathlib.Path(sys.argv[1])
xml_items=[]
for p in root.glob("res/values*/*.xml"):
    try:
        tree=__import__("xml.etree.ElementTree",fromlist=["ElementTree"]).parse(p)
    except Exception:
        continue
    for el in tree.iter():
        if el.tag in ("string","item") and el.text and el.get("translatable","true")!="false":
            if el.tag!="item" or el.get("type") in (None,"string"):
                xml_items.append((p,tree,el,el.text))

smali_pat=re.compile(r'(\bconst-string(?:/jumbo)?\s+v\d+,\s*")((?:\\.|[^"\\])*)(")')
smali_items=[]
for p in root.glob("smali*/**/*.smali"):
    try: content=p.read_text(encoding="utf-8")
    except Exception: continue
    for m in smali_pat.finditer(content):
        raw=smali_unescape(m.group(2))
        if eligible(raw) and not raw.startswith(("http://","https://","L","android.","java.","com.")):
            smali_items.append((p,content,m.start(2),m.end(2),raw))

unique=list(dict.fromkeys([x[3] for x in xml_items]+[x[4] for x in smali_items]))
print(f"Collected {len(unique)} unique translatable strings; batching {BATCH_SIZE} strings across {WORKERS} parallel workers.",flush=True)
results={}
batches=[unique[i:i+BATCH_SIZE] for i in range(0,len(unique),BATCH_SIZE)]
with ThreadPoolExecutor(max_workers=WORKERS) as pool:
    futures={pool.submit(translate_batch,batch):batch for batch in batches}
    done=0
    for future in as_completed(futures):
        batch=futures[future]
        try:
            translated=future.result()
            results.update(zip(batch,translated))
        except Exception as e:
            print(f"WARNING: batch processing failed: {e}",file=sys.stderr,flush=True)
            results.update((source,source) for source in batch)
        done+=len(batch)
        if done%250<BATCH_SIZE or done==len(unique):
            print(f"Translation progress: {done}/{len(unique)}",flush=True)

import xml.etree.ElementTree as ET

# Android's aapt parser is stricter than XML: apostrophes and double quotes
# in string resource text must be escaped even though they are valid XML.
def android_escape_resource_text(value):
    # Escape Android string-resource quotes without altering printf tokens.
    # Placeholders such as %1$s, %d and %s are already protected during
    # translation and must remain byte-for-byte unchanged.
    out=[]
    backslashes=0
    for ch in value:
        if ch in ("'", '"') and backslashes % 2 == 0:
            out.append("\\")
        out.append(ch)
        if ch == "\\":
            backslashes += 1
        else:
            backslashes = 0
    return "".join(out)

xml_changed={}
for p,tree,el,old in xml_items:
    new=results.get(old,old)
    escaped=android_escape_resource_text(new)
    if escaped!=old:
        el.text=escaped
        xml_changed[p]=tree
for p,tree in xml_changed.items():
    tree.write(p,encoding="utf-8",xml_declaration=True)

smali_changed={}
for p,content,start,end,old in smali_items:
    smali_changed.setdefault(p,[]).append((start,end,smali_escape(results.get(old,old))))
for p,replacements in smali_changed.items():
    content=p.read_text(encoding="utf-8")
    for start,end,new in sorted(replacements,reverse=True):
        content=content[:start]+new+content[end:]
    p.write_text(content,encoding="utf-8")

xml_count=sum(1 for _,_,_,old in xml_items if results.get(old,old)!=old)
smali_count=sum(1 for *_,old in smali_items if results.get(old,old)!=old)
print(json.dumps({"xml_translated":xml_count,"smali_translated":smali_count,"unique_strings":len(unique),"workers":WORKERS,"batch_size":BATCH_SIZE,"target":TARGET},ensure_ascii=False),flush=True)
