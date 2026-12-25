#!/usr/bin/env python3
"""Translate Android values XML and conservative human-readable Smali strings."""
import os, re, sys, json, pathlib, urllib.request, urllib.error, xml.etree.ElementTree as ET

ENDPOINT=os.environ["TRANSLATE_URL"].rstrip("/")
TARGET=os.environ["TARGET_LANGUAGE"]
API_KEY=os.environ.get("TRANSLATE_API_KEY","")
CACHE={}
PLACEHOLDER=re.compile(r'(%(?:\d+\$)?[-+#0-9.]*[a-zA-Z]|\\n|\\t|\\r|\$\{[^}]+\}|\{[A-Za-z0-9_.-]+\}|<[^>]+>|https?://\S+|@[A-Za-z0-9_./]+)')
def translate(s):
    if not s or not s.strip() or s in CACHE: return CACHE.get(s,s)
    if not re.search(r'[A-Za-zА-Яа-я]',s) or len(s.strip())<2: return s
    if re.fullmatch(r'[\w./:$-]+',s.strip()): return s
    parts=[]; last=0; protected=[]
    for m in PLACEHOLDER.finditer(s):
        parts.append(s[last:m.start()])
        token=f"ZXQPH{len(protected)}QXZ"
        protected.append((token,m.group(0))); parts.append(token); last=m.end()
    parts.append(s[last:])
    q="".join(parts)
    data={"q":q,"source":"auto","target":TARGET,"format":"text"}
    if API_KEY: data["api_key"]=API_KEY
    api_endpoint=ENDPOINT if ENDPOINT.endswith("/translate") else ENDPOINT+"/translate"
    req=urllib.request.Request(api_endpoint,data=json.dumps(data).encode(),headers={"Content-Type":"application/json"})
    try:
        with urllib.request.urlopen(req,timeout=45) as r: out=json.loads(r.read().decode())["translatedText"]
        for token,value in protected: out=out.replace(token,value)
        CACHE[s]=out
        return out
    except Exception as e:
        print(f"Translation skipped: {e}",file=sys.stderr)
        CACHE[s]=s
        return s

def xml_translate(root):
    count=0
    for p in root.glob("res/values*/*.xml"):
        try: tree=ET.parse(p)
        except Exception: continue
        changed=False
        for el in tree.iter():
            if el.tag in ("string","item") and el.text and el.get("translatable","true")!="false":
                new=translate(el.text)
                if new!=el.text: el.text=new; changed=True; count+=1
            elif el.tag=="item" and el.text and el.get("type")=="string":
                new=translate(el.text)
                if new!=el.text: el.text=new; changed=True; count+=1
        if changed: tree.write(p,encoding="utf-8",xml_declaration=True)
    return count

def smali_unescape(s):
    return re.sub(r'\\(["\\nrt])',lambda m: {'n':'\n','r':'\r','t':'\t'}.get(m.group(1),m.group(1)),s)
def smali_escape(s):
    return s.replace('\\','\\\\').replace('"','\\"').replace('\n',r'\n').replace('\r',r'\r').replace('\t',r'\t')
def smali_translate(root):
    count=0
    pat=re.compile(r'(\bconst-string(?:/jumbo)?\s+v\d+,\s*")((?:\\.|[^"\\])*)(")')
    for p in root.glob("smali*/**/*.smali"):
        try: text=p.read_text(encoding="utf-8")
        except Exception: continue
        def sub(m):
            nonlocal count
            raw=smali_unescape(m.group(2))
            if not re.search(r'[A-Za-zА-Яа-я]',raw) or len(raw.strip())<3: return m.group(0)
            if raw.startswith(("http://","https://","L","android.","java.","com.")): return m.group(0)
            new=translate(raw)
            if new!=raw: count+=1
            return m.group(1)+smali_escape(new)+m.group(3)
        new=pat.sub(sub,text)
        if new!=text: p.write_text(new,encoding="utf-8")
    return count

root=pathlib.Path(sys.argv[1])
x=xml_translate(root); s=smali_translate(root)
print(json.dumps({"xml_translated":x,"smali_translated":s,"target":TARGET},ensure_ascii=False))
