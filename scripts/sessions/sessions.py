"""Private owner actions behind the existing HTTPS bridge."""
import hashlib
import hmac
import json
import os
from pathlib import Path
import re
import secrets
import threading
import time
import uuid

from inbox import ROOT, follow, spoken_parts
from reader import Reader
import providers

lock = threading.RLock()
client = None
attached = set()


def prepare(db):
    providers.setup(db)
    db.executescript("""
        CREATE TABLE IF NOT EXISTS owners(hash TEXT PRIMARY KEY);
        CREATE TABLE IF NOT EXISTS invitation(id INTEGER PRIMARY KEY, hash TEXT, expires INTEGER);
        INSERT OR IGNORE INTO invitation VALUES(1,NULL,0);
        CREATE TABLE IF NOT EXISTS sent(id TEXT PRIMARY KEY, result TEXT);
        CREATE TABLE IF NOT EXISTS config(name TEXT PRIMARY KEY, value BLOB);
    """)


def digest(value):
    return hashlib.sha256(value.encode()).hexdigest()


def issue(db):
    code = "".join(secrets.choice("ABCDEFGHJKMNPRSTUVWXYZ") for _ in range(16))
    with db:
        db.execute("UPDATE invitation SET hash=?,expires=?", (digest(code), int(time.time())+300))
    return "-".join(code[i:i+4] for i in range(0,16,4))


def revoke(db):
    with db:
        db.execute("DELETE FROM owners")
        db.execute("UPDATE invitation SET hash=NULL")


def pair(db, code):
    with db:
        changed = db.execute("UPDATE invitation SET hash=NULL WHERE hash=? AND expires>?",
                             (digest(code.replace("-", "").upper()), int(time.time())))
        if not changed.rowcount:
            raise PermissionError
        token = secrets.token_urlsafe(32)
        db.execute("INSERT INTO owners VALUES(?)", (digest(token),))
        return {"token":token}


def dictionary(data):
    setting = ROOT / "dictionary-path.txt"
    path = Path(setting.read_text(encoding="utf-8-sig").strip()) if setting.exists() else ROOT / "Dictionary.md"
    original = path.read_text(encoding="utf-8") if path.exists() else "# Dictionary\n"
    entries = []
    for section in re.split(r"(?m)^## ", original)[1:]:
        term, details, meaning, source = [s.strip() for s in re.split(
            r"\n\n|\*\*What it means\*\*|\*\*Where we discussed it\*\*", section) if s.strip()]
        full, subject = details.split(" · ",1)
        entries.append(dict(term=term, full=full.strip("*"), subject=subject, meaning=meaning, source=source))
    if data["op"] == "define":
        record = {key:data[key].strip() for key in ("term","full","subject","meaning","source")}
        if any(not v or "\n" in v or "\r" in v or "**" in v or " · " in v for v in record.values()):
            raise ValueError("Use one line per field.")
        key = lambda e:(e["term"].casefold(),e["full"].casefold())
        entries = [e for e in entries if key(e)!=key(record)] + [record]
        entries.sort(key=key)
        index = " · ".join("[**{}**](#{})".format(e["term"],re.sub(r"[^\w -]", "",e["term"].lower()).replace(" ","-")) for e in entries)
        output = "# Dictionary\n\n"+index+"\n"
        for entry in entries:
            output += ("\n## {term}\n\n**{full}** · {subject}\n\n**What it means**\n\n"
                       "{meaning}\n\n**Where we discussed it**\n\n{source}\n").format(**entry)
        temp = path.with_suffix(".pending")
        temp.write_text(output, encoding="utf-8")
        if path.exists() and path.read_text(encoding="utf-8") != original:
            raise ValueError("Dictionary changed. Reopen it.")
        os.replace(temp,path)
    return {"entries": entries}


def codex():
    global client
    if client is None or client.process.poll() is not None:
        attached.clear()
        client = Reader()
    return client


def approvals():
    if not client or client.process.poll() is not None:
        return []
    result = []
    for request in client.pending.copy().values():
        p = request["params"]
        command = request["method"] == "item/commandExecution/requestApproval" and p.get("command")
        result.append(dict(id=str(request["id"]), thread=p.get("threadId"),
                           fingerprint=digest(json.dumps(request,sort_keys=True)),
                           text=command or "Review this request on the computer.",
                           detail=p.get("reason") or "", cwd=p.get("cwd") or "", supported=bool(command)))
    return result


def conversations(db, data):
    reader = codex()
    op = data["op"]
    thread = data.get("thread","")
    if op == "list":
        follows = dict(db.execute("SELECT id,name FROM follows"))
        page = reader.call("thread/list", limit=50, archived=False, sortKey="updated_at",
                           cursor=data.get("cursor"))
        rows = [dict(id=t["id"], name=t.get("name") or follows.get(t["id"]) or
                     " ".join((t.get("preview") or "Session").split())[:85],
                     followed=t["id"] in follows) for t in page["data"]]
        return {"rows":rows,"cursor":page.get("nextCursor"),"requests":approvals()}
    if op == "history":
        page = reader.call("thread/turns/list",threadId=thread,limit=8,sortDirection="desc",
                           itemsView="full",cursor=data.get("cursor"))
        messages = []
        for turn in reversed(page["data"]):
            for item in turn["items"]:
                if item["type"]=="userMessage":
                    text = "\n".join(i["text"] for i in item["content"] if i["type"]=="text")
                    if text:
                        messages.append({"role":"You","text":text})
                if item["type"]=="agentMessage" and item.get("phase")=="final_answer":
                    messages.append({"role":"Assistant","text":item["text"]})
        return {"rows":messages,"cursor":page.get("nextCursor"),"requests":approvals()}
    if op == "approval":
        req = reader.pending.get(data["id"])
        if not req or data["fingerprint"] != digest(json.dumps(req, sort_keys=True)) or req["method"]!="item/commandExecution/requestApproval" or not req["params"].get("command"):
            raise ValueError("Review on the computer.")
        reader.send({"id":req["id"],"result":{"decision":"accept" if data["approve"] is True else "decline"}})
        reader.pending.pop(data["id"],None)
    elif op == "follow":
        follow(db,thread,data["name"])
    elif op in ("unfollow","archive"):
        if op=="archive":
            reader.call("thread/archive",threadId=thread)
            attached.discard(thread)
        with db:
            db.execute("DELETE FROM follows WHERE id=?",(thread,))
    elif op=="rename":
        reader.call("thread/name/set",threadId=thread,name=data["name"])
        with db:
            db.execute("UPDATE follows SET name=? WHERE id=?",(data["name"],thread))
    elif op in ("create","send"):
        nonce = str(uuid.UUID(data["nonce"]))
        prior = db.execute("SELECT result FROM sent WHERE id=?",(nonce,)).fetchone()
        if prior:
            if prior[0]:
                return {"thread":prior[0]}
            raise ValueError("Check the session before resending.")
        if op=="create":
            workspace = ROOT / "workspace.txt"
            cwd = workspace.read_text(encoding="utf-8-sig").strip() if workspace.exists() else str(ROOT / "Workspace")
            if not workspace.exists():
                Path(cwd).mkdir(exist_ok=True)
            thread = reader.call("thread/start",cwd=cwd)["thread"]["id"]
            attached.add(thread)
        elif thread not in attached:
            reader.call("thread/resume",threadId=thread,excludeTurns=True)
            attached.add(thread)
        follow(db,thread,data["name"])
        with db:
            db.execute("INSERT INTO sent VALUES(?,NULL)",(nonce,))
        reader.call("turn/start",threadId=thread,input=[{"type":"text","text":data["text"]}])
        with db:
            db.execute("UPDATE sent SET result=? WHERE id=?",(thread,nonce))
        return {"thread":thread}
    else:
        raise ValueError("Unknown action")
    return {}


def action(db, data, token):
    op = data["op"]
    if op=="access":
        return {"owner":True}
    if op=="logout":
        with db:
            db.execute("DELETE FROM owners WHERE hash=?",(token,))
        return {}
    if op in ("dictionary","define"):
        return dictionary(data)
    if op=="progress":
        with db:
            db.execute("UPDATE replies SET position=?,heard=? WHERE seq=? AND heard=0",
                       (max(0,int(data["position"])),int(data["heard"] is True),int(data["seq"])))
        return {}
    if op in ("queue","recent"):
        order = "WHERE heard=0 AND seq>? ORDER BY seq LIMIT 20" if op=="queue" else "ORDER BY seq DESC LIMIT 100"
        rows = db.execute("SELECT seq,thread,name,body,position,heard,finished FROM replies "+order, (int(data.get("after",0)),) if op=="queue" else ())
        return {"rows":[dict(seq=i,thread=t,name=n,parts=spoken_parts(b),position=p,heard=h,finished=stamp)
                        for i,t,n,b,p,h,stamp in rows],"requests":approvals()}
    if op in providers.ACTIONS:
        return providers.dispatch(db,data)
    return conversations(db,data)


def handle(db, env, start, respond):
    try:
        auth = env.get("HTTP_AUTHORIZATION","")
        if env.get("HTTP_ORIGIN") or not env.get("CONTENT_TYPE","").startswith("application/json"):
            raise PermissionError
        if auth.startswith("OwnerCode "):
            return respond(start,"200 OK",pair(db,auth[10:]))
        token = digest(auth[6:])
        data = json.loads(env["wsgi.input"].read(262144))
        if not auth.startswith("Owner ") or not db.execute("SELECT 1 FROM owners WHERE hash=?",(token,)).fetchone():
            raise PermissionError
        if data["op"] in ("access","logout","queue","recent","progress","speech","summary","voices"):
            result = action(db,data,token)
        else:
            with lock:
                if not db.execute("SELECT 1 FROM owners WHERE hash=?",(token,)).fetchone():
                    raise PermissionError
                result = action(db,data,token)
        return respond(start,"200 OK",result)
    except PermissionError:
        return respond(start,"401 Unauthorized",{})
    except Exception:
        return respond(start,"400 Bad Request",{"error":"Action unavailable. Check the connection and session on the computer."})

def desktop(db, env, start, respond):
    try:
        if env.get("REMOTE_ADDR") != "127.0.0.1" or env.get("HTTP_ORIGIN") or env.get("HTTP_X_FORWARDED_FOR"):
            raise PermissionError
        stamp = int(env.get("HTTP_X_CRATE_TIME","0"))
        if abs(time.time()-stamp)>30:
            raise PermissionError
        directory = Path(os.getenv("CRATE_MEDIA_DATA") or Path(os.environ["ProgramData"])/"Crate media")
        key = (directory/"owner.key").read_text().strip()
        body = env["wsgi.input"].read(262144).decode()
        proof = digest(f"sessions:{key}:{stamp}:{digest(body)}")
        if not hmac.compare_digest(proof,env.get("HTTP_X_CRATE_PROOF","")):
            raise PermissionError
        data = json.loads(body)
        op = data["op"]
        if op in ("owner","issue","revoke"):
            if op == "revoke":
                revoke(db)
                with db:
                    db.execute("UPDATE phone SET code_hash=NULL, expires=NULL, key_hash=NULL")
            code = issue(db) if op=="issue" else None
            count = db.execute("SELECT count(*) FROM owners").fetchone()[0]
            expiry = db.execute("SELECT expires FROM invitation WHERE hash IS NOT NULL").fetchone()
            result = dict(count=count,code=code,expires=expiry[0] if expiry else 0,
                          enabled=(directory/"listening-inbox.enabled").is_file())
        elif op in ("settings","saveSettings"):
            workspace = ROOT / "workspace.txt"
            if op=="saveSettings":
                folder = data["workspace"].strip()
                if folder:
                    path = Path(folder.removeprefix("\\\\?\\"))
                    if not path.is_absolute() or path.drive.startswith(chr(92)) or not path.is_dir():
                        return respond(start,"400 Bad Request",{"error":"Choose an existing local folder."})
                    workspace.write_text(str(path),encoding="utf-8")
                with db:
                    db.execute("UPDATE preferences SET automatic=? WHERE id=1",(int(data["automatic"] is True),))
            result = dict(workspace=workspace.read_text(encoding="utf-8-sig").strip() if workspace.exists() else "",
                          automatic=bool(db.execute("SELECT automatic FROM preferences WHERE id=1").fetchone()[0]))
        elif op in ("queue","progress","recent","speech","summary"):
            result = action(db,data,None)
        else:
            with lock:
                result = action(db,data,None)
        return respond(start,"200 OK",result)
    except PermissionError:
        return respond(start,"403 Forbidden",{})
    except Exception:
        return respond(start,"400 Bad Request",{"error":"Could not complete this action. Check the session or provider connection."})
