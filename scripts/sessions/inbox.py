import os
from pathlib import Path
import re
import sqlite3
import time

from reader import Reader

ROOT = Path(os.environ["LOCALAPPDATA"]) / "Listening Inbox"


def connect():
    ROOT.mkdir(exist_ok=True)
    db = sqlite3.connect(ROOT / "inbox.sqlite", timeout=10)
    db.row_factory = sqlite3.Row
    db.executescript("""
        PRAGMA journal_mode=WAL;
        CREATE TABLE IF NOT EXISTS follows(
            id TEXT PRIMARY KEY, name TEXT, since INTEGER, checkpoint TEXT,
            checked INTEGER, problem TEXT
        );
        CREATE TABLE IF NOT EXISTS replies(
            seq INTEGER PRIMARY KEY, thread TEXT, turn TEXT, name TEXT,
            finished INTEGER, body TEXT, position INTEGER DEFAULT 0,
            heard INTEGER DEFAULT 0, UNIQUE(thread, turn)
        );
        CREATE TABLE IF NOT EXISTS preferences(id INTEGER PRIMARY KEY, automatic INTEGER);
        INSERT OR IGNORE INTO preferences VALUES(1,1);
    """)
    return db


def follow(db, thread, name):
    with db:
        db.execute("INSERT OR IGNORE INTO follows(id,name,since) VALUES(?,?,?)",
                   (thread, name, int(time.time())))


def completed(reader, source):
    cursor = None
    while True:
        page = reader.turns(source["id"], cursor)
        for turn in page["data"]:
            if turn["id"] == source["checkpoint"]:
                return
            stamp = turn.get("completedAt")
            if turn["status"] != "completed" or not stamp:
                continue
            if stamp < source["since"]:
                return
            text = "\n\n".join(item["text"] for item in turn["items"]
                               if item["type"] == "agentMessage"
                               and item.get("phase") == "final_answer").strip()
            if text:
                yield (source["id"], turn["id"], source["name"], stamp, text)
        cursor = page.get("nextCursor")
        if not cursor:
            return


def collect(db, reader):
    batch = []
    for source in db.execute("SELECT * FROM follows").fetchall():
        try:
            replies = list(completed(reader, source))
            batch.append((source, replies, None))
        except ValueError:
            batch.append((source, [], "Conversation unavailable"))
    with db:
        pending = []
        for source, replies, problem in batch:
            checkpoint = replies[0][1] if replies else source["checkpoint"]
            updated = db.execute("""UPDATE follows SET checkpoint=?, checked=?, problem=?
                                    WHERE id=? AND since=?""",
                                 (checkpoint, int(time.time()), problem, source["id"], source["since"]))
            if updated.rowcount:
                pending.extend(reversed(replies))
        db.executemany("""INSERT OR IGNORE INTO replies(thread,turn,name,finished,body)
                          VALUES(?,?,?,?,?)""", sorted(pending, key=lambda reply: reply[3]))


def spoken_parts(body):
    text = re.sub(r"<oai-mem-citation>.*?</oai-mem-citation>", "", body, flags=re.S)
    text = re.sub(r"\[([^\]]+)\]\((?:<[^>]+>|[^)]*)\)", r"\1", text)
    text = re.sub(r"https?://\S+|[*#\x60]", "", text)
    return [part.strip() for part in re.split(r"(?<=[.!?])\s+|\n+", text) if part.strip()]


def run():
    import win32api
    import win32event
    lock = win32event.CreateMutex(None, False, "Local\\ListeningInboxCollector")
    if win32api.GetLastError() == 183:
        return
    db = connect()
    reader = None
    try:
        while True:
            try:
                if reader is None:
                    reader = Reader()
                collect(db, reader)
            except Exception as error:
                with db:
                    db.execute("UPDATE follows SET problem=?", ("Reader reconnecting: " + type(error).__name__,))
                if reader:
                    reader.close()
                    reader = None
                time.sleep(10)
            time.sleep(5)
    finally:
        if reader:
            reader.close()
        lock.Close()


if __name__ == "__main__":
    run()
