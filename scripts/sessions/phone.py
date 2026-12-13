"""Phone delivery. Only the desktop can issue or revoke a pairing code."""
import base64
from contextlib import closing
import hashlib
import hmac
import json
import re
import secrets
import sqlite3
import time
from urllib.parse import parse_qs

from inbox import ROOT, connect, spoken_parts


def prepare(db):
    with db:
        db.execute("""CREATE TABLE IF NOT EXISTS phone (
            id INTEGER PRIMARY KEY CHECK(id=1), code_hash BLOB, expires INTEGER, key_hash BLOB
        )""")
        db.execute("INSERT OR IGNORE INTO phone(id) VALUES(1)")


def digest(value):
    return hashlib.sha256(value.encode()).digest()


def issue(db):
    code = base64.b32encode(secrets.token_bytes(10)).decode()
    with db:
        db.execute("UPDATE phone SET code_hash=?, expires=?", (digest(code), int(time.time())+300))
    return "-".join(code[i:i+4] for i in range(0, len(code), 4))


def revoke(db):
    with db:
        db.execute("UPDATE phone SET code_hash=NULL, expires=NULL, key_hash=NULL")


def claim(db, code):
    key = secrets.token_urlsafe(32)
    with db:
        changed = db.execute("""UPDATE phone SET key_hash=?, code_hash=NULL, expires=NULL
            WHERE code_hash=? AND expires>?""",
            (digest(key), digest(code.replace("-", "").upper()), int(time.time())))
        if changed.rowcount:
            return key


def respond(start, status, content):
    data = json.dumps(content, ensure_ascii=False).encode()
    start(status, [("Content-Type","application/json; charset=utf-8"),
                   ("Content-Length",str(len(data))), ("Cache-Control","no-store"),
                   ("X-Content-Type-Options","nosniff")])
    return [data]


def application(env, start):
    path = env["PATH_INFO"]
    method = env["REQUEST_METHOD"]
    credential = env.get("HTTP_AUTHORIZATION", "")
    with closing(sqlite3.connect(ROOT / "inbox.sqlite", timeout=3)) as db:
        if path == "/desktop" and method == "POST":
            from sessions import desktop
            return desktop(db, env, start, respond)
        if path == "/listening/v1/replies" and method == "POST":
            from sessions import handle
            return handle(db, env, start, respond)
        if path == "/listening/v1/pair" and method == "POST":
            if credential.startswith("Pair "):
                key = claim(db, credential[5:])
                if key:
                    return respond(start, "200 OK", {"key":key})
            return respond(start, "401 Unauthorized", {})
        if path != "/listening/v1/replies" or method != "GET":
            return respond(start, "404 Not Found", {})
        saved = db.execute("SELECT key_hash FROM phone WHERE id=1").fetchone()[0]
        if not saved or not credential.startswith("Bearer ") or not hmac.compare_digest(
                saved, digest(credential[7:])):
            return respond(start, "401 Unauthorized", {})
        params = parse_qs(env.get("QUERY_STRING",""), keep_blank_values=True)
        after = params.get("after", ["0"])[0]
        if not re.fullmatch(r"[0-9]{1,18}", after):
            return respond(start, "400 Bad Request", {})
        rows = db.execute("""SELECT seq,name,finished,body,position FROM replies
            WHERE seq>? AND heard=0 ORDER BY seq LIMIT 10""", (int(after),))
        replies = [{"id":seq, "name":name, "finished":finished, "parts":spoken_parts(body),
                    "position":position} for seq,name,finished,body,position in rows]
        automatic = db.execute("SELECT automatic FROM preferences WHERE id=1").fetchone()[0]
        return respond(start, "200 OK", {"automatic":bool(automatic), "replies":replies})


if __name__ == "__main__":
    from waitress import serve
    import sessions
    with closing(connect()) as db:
        sessions.prepare(db)
        prepare(db)
    serve(application, host="127.0.0.1", port=43822, threads=3, connection_limit=32,
          max_request_body_size=262144, max_request_header_size=8192, channel_timeout=30)
