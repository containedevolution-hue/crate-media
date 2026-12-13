import base64
import json
import os
from pathlib import Path
import re
import urllib.request
import win32crypt

ACTIONS = {"connections","configure","summary","speech","voices","proposals","decide","media","suggest","lyrics"}


def setting(db, name):
    row = db.execute("SELECT value FROM config WHERE name=?",(name,)).fetchone()
    return win32crypt.CryptUnprotectData(row[0],None,None,None,0)[1].decode() if row else ""


def request(url, headers, data=None, method=None):
    if isinstance(data,dict):
        headers["Content-Type"] = "application/json"
        data = json.dumps(data).encode()
    req = urllib.request.Request(url,data=data,headers=headers,method=method)
    class NoRedirect(urllib.request.HTTPRedirectHandler):
        def redirect_request(self, *args):
            return None

    with urllib.request.build_opener(NoRedirect).open(req,timeout=22) as response:
        return response.read()


def crate(path, data=None):
    directory = Path(os.environ["ProgramData"]) / "Crate media"
    key = (directory / "owner.key").read_text().strip()
    return request("http://127.0.0.1:43821/api/v1/"+path, {"x-crate-owner":key},
                   data, "PUT" if data is not None else "GET")


def items():
    fields = ("id","title","artist","album","series","artwork","description")
    return [{k:item.get(k) for k in fields} for item in json.loads(crate("library"))["items"]]


def setup(db):
    db.executescript("""
        CREATE TABLE IF NOT EXISTS proposals(id INTEGER PRIMARY KEY AUTOINCREMENT,
            item TEXT,title TEXT,field TEXT,content TEXT);
        CREATE TABLE IF NOT EXISTS lyrics(item TEXT PRIMARY KEY,body TEXT);
    """)


def propose(db,item,field,value):
    if field not in ("title","artist","series","album","description","lyrics","artwork"):
        raise ValueError
    row = next(i for i in items() if i["id"]==item)
    if field=="artwork":
        if len(base64.b64decode(value,validate=True))>8*1024*1024:
            raise ValueError
    elif not value.strip() or len(value)>50000:
        raise ValueError
    with db:
        db.execute("INSERT INTO proposals(item,title,field,content) VALUES(?,?,?,?)",
                   (item,row["title"],field,value))
    return {"message":"Awaiting owner review"}


def dispatch(db,data):
    op = data["op"]
    names = ["ElevenLabs","OpenRouter","MCP","Model"]
    if op=="configure":
        name = data["name"]
        if name not in names:
            raise ValueError
        value = data["value"].strip()
        with db:
            if value:
                encrypted = win32crypt.CryptProtectData(value.encode(),"Crate",None,None,None,0)
                db.execute("INSERT OR REPLACE INTO config VALUES(?,?)",(name,encrypted))
            else:
                db.execute("DELETE FROM config WHERE name=?",(name,))
        op = "connections"
    if op=="connections":
        return {n:bool(setting(db,n)) for n in names} | {"model":setting(db,"Model")}
    if op in ("speech","voices"):
        key = setting(db,"ElevenLabs")
        if not key:
            raise ValueError
        if op=="voices":
            rows = json.loads(request("https://api.elevenlabs.io/v2/voices",{"xi-api-key":key}))["voices"]
            return {"rows":[{"id":v["voice_id"],"name":v["name"]} for v in rows]}
        voice = data["voice"]
        if not re.fullmatch(r"[\w-]+",voice):
            raise ValueError
        audio = request("https://api.elevenlabs.io/v1/text-to-speech/"+voice,
                        {"xi-api-key":key,"Accept":"audio/mpeg"},
                        {"text":data["text"],"model_id":"eleven_multilingual_v2"})
        return {"audio":base64.b64encode(audio).decode()}
    if op in ("summary","suggest"):
        key = setting(db,"OpenRouter")
        if not key:
            raise ValueError
        prompt = ("Explain concisely in plain English. Keep decisions and define unfamiliar terms."
                  if op=="summary" else "Suggest a concise accurate media description. State uncertainty.")
        body = {"model":setting(db,"Model") or "openrouter/auto",
                "messages":[{"role":"system","content":prompt},{"role":"user","content":data["text"]}]}
        response = request("https://openrouter.ai/api/v1/chat/completions",{"Authorization":"Bearer "+key},body)
        text = json.loads(response)["choices"][0]["message"]["content"]
        if op=="suggest":
            return propose(db,data["id"],"description",text)
        return {"text":text}
    if op=="media":
        search = data.get("search","").lower()
        return {"rows":[i for i in items() if search in str(i).lower()][:50]}
    if op=="lyrics":
        row = db.execute("SELECT body FROM lyrics WHERE item=?",(data["id"],)).fetchone()
        return {"text":row[0] if row else "No lyrics saved."}
    if op=="proposals":
        return {"rows":[dict(id=i,title=t,field=f,value=v) for i,t,f,v in db.execute(
            "SELECT id,title,field,content FROM proposals ORDER BY id LIMIT 5")]}
    if op=="decide":
        item,field,value = db.execute("SELECT item,field,content FROM proposals WHERE id=?",(data["id"],)).fetchone()
        with db:
            if data["approve"] is True:
                if field=="lyrics":
                    db.execute("INSERT OR REPLACE INTO lyrics VALUES(?,?)",(item,value))
                elif field=="artwork":
                    crate("items/"+item+"/artwork",base64.b64decode(value))
                else:
                    crate("items/"+item,{field:value})
            db.execute("DELETE FROM proposals WHERE id=?",(data["id"],))
        return {}
    raise ValueError
