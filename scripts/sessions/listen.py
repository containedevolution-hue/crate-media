import datetime
import queue
import subprocess
import sys
import threading
import time
import tkinter as tk
from tkinter import ttk, messagebox, filedialog
from pathlib import Path

import win32api
import win32event
import win32com.client

from inbox import connect, follow, spoken_parts
from reader import Reader
import phone
import sessions


def recent(results):
    reader = None
    try:
        reader = Reader()
        cursor = None
        names = []
        while True:
            page = reader.call("thread/list", limit=50, cursor=cursor, archived=False,
                               sortKey="updated_at")
            for thread in page["data"]:
                label = thread.get("name") or thread.get("preview") or "Conversation"
                names.append((thread["id"], " ".join(label.split())[:85]))
            cursor = page.get("nextCursor")
            if not cursor:
                break
        results.put(names)
    except Exception as error:
        results.put(str(error))
    finally:
        if reader:
            reader.close()


class Inbox:
    def __init__(self, root):
        self.root = root
        root.title("Crate Sessions")
        root.geometry("790x540")
        root.minsize(680, 420)
        root.protocol("WM_DELETE_WINDOW", self.close)
        self.db = connect()
        self.voice = None
        self.listening = False
        self.current = None
        self.speaking = False
        self.waiting = False
        self.announcing = False
        self.automatic = tk.BooleanVar(value=bool(self.db.execute(
            "SELECT automatic FROM preferences").fetchone()[0]))
        self.status = tk.StringVar(value="Listening is off. Playback uses this computer’s audio.")
        self.health = tk.StringVar()
        frame = ttk.Frame(root, padding=18)
        frame.pack(fill="both", expand=True)
        header = ttk.Frame(frame)
        header.pack(fill="x")
        ttk.Label(header, text="Sessions", font=("Segoe UI", 19, "bold")).pack(side="left")
        ttk.Button(header, text="Conversations", command=self.choose).pack(side="right")
        ttk.Button(header, text="Owner access", command=self.phone_access).pack(side="right", padx=6)
        ttk.Button(header, text="Workspace", command=self.workspace).pack(side="right")
        ttk.Label(frame, textvariable=self.health).pack(anchor="w", pady=8)
        modes = ttk.Frame(frame)
        modes.pack(fill="x", pady=6)
        for label, value in [("Read automatically", True), ("Announce and wait", False)]:
            ttk.Radiobutton(modes, text=label, variable=self.automatic,
                            value=value, command=self.mode).pack(side="left", padx=6)
        self.rows = ttk.Treeview(frame, columns=("chat","time","state"), show="headings", selectmode="browse")
        for key, label, width in [("chat","Conversation",340),("time","Received",145),("state","Playback",115)]:
            self.rows.heading(key, text=label)
            self.rows.column(key, width=width)
        scroll = ttk.Scrollbar(frame, command=self.rows.yview)
        self.rows.configure(yscrollcommand=scroll.set)
        controls = ttk.Frame(frame)
        controls.pack(side="bottom", fill="x")
        ttk.Label(frame, textvariable=self.status, wraplength=620).pack(side="bottom", anchor="w", pady=12)
        for label, action in [("Start listening",self.start),("Play selected",self.selected),
                              ("Pause",self.stop),("Repeat",self.repeat),("Next",self.skip)]:
            ttk.Button(controls, text=label, command=action).pack(side="left", padx=3)
        scroll.pack(side="right", fill="y")
        self.rows.pack(fill="both", expand=True)
        self.refresh()
        self.tick()

    def workspace(self):
        directory = filedialog.askdirectory(title="Folder for new Codex sessions")
        if directory:
            (sessions.ROOT / "workspace.txt").write_text(directory, encoding="utf-8")

    def phone_access(self):
        phone.prepare(self.db)
        sessions.prepare(self.db)
        window = tk.Toplevel(self.root)
        window.title("Phone access")
        window.transient(self.root)
        window.grab_set()
        status = tk.StringVar()
        code = tk.StringVar()

        def update():
            paired, expires = self.db.execute(
                "SELECT (SELECT count(*) FROM owners), expires FROM invitation").fetchone()
            state = f"{paired} owner devices" if paired else "No phone paired"
            if expires and expires > time.time():
                state += " · Code expires in " + str(int(expires-time.time())+1) + " seconds"
            else:
                code.set("")
            status.set(state)
            window.after(1000, update)

        def disconnect():
            phone.revoke(self.db)
            sessions.revoke(self.db)
            code.set("")
            status.set("Phone access revoked")

        ttk.Label(window, textvariable=status).pack(pady=12)
        ttk.Label(window, text="Use Crate media > Connection > Owner access. "
                  "Only pair your own device. This grants access to all Codex sessions, sending instructions and reviewing approvals. Revoke access disconnects every owner device.",
                  wraplength=360).pack(padx=18)
        ttk.Label(window, textvariable=code, font=("Consolas",18)).pack(pady=14)
        ttk.Button(window, text="Create code", command=lambda: code.set(sessions.issue(self.db))).pack(pady=4)
        ttk.Button(window, text="Revoke access", command=disconnect).pack(pady=10)
        update()

    def choose(self):
        window = tk.Toplevel(self.root)
        window.title("Follow conversations")
        window.geometry("690x480")
        window.transient(self.root)
        window.grab_set()
        note = ttk.Label(window, text="Getting conversation names from Codex…")
        note.pack(anchor="w", padx=12, pady=10)
        search = ttk.Entry(window)
        search.pack(fill="x", padx=12)
        rows = tk.Listbox(window, font=("Segoe UI",10), exportselection=False)
        rows.pack(fill="both", expand=True, padx=12, pady=8)
        names = dict(self.db.execute("SELECT id,name FROM follows"))
        visible = []
        results = queue.Queue()

        def display(event=None):
            active = {row[0] for row in self.db.execute("SELECT id FROM follows")}
            rows.delete(0, "end")
            visible.clear()
            for key, label in names.items():
                if search.get().casefold() in label.casefold():
                    visible.append(key)
                    rows.insert("end", ("Following   " if key in active else "                    ") + label)

        def toggle(event=None):
            if not rows.curselection():
                return
            key = visible[rows.curselection()[0]]
            with self.db:
                if not self.db.execute("DELETE FROM follows WHERE id=?", (key,)).rowcount:
                    follow(self.db, key, names[key])
            display()

        def receive():
            if results.empty():
                window.after(150, receive)
                return
            data = results.get()
            if isinstance(data, str):
                note.config(text="Could not load conversations. " + data[:95])
            else:
                note.config(text="Select a conversation to follow new replies or stop following it.")
                for key, label in data:
                    names.setdefault(key, label)
                display()

        ttk.Button(window, text="Follow / Stop following", command=toggle).pack(pady=8)
        search.bind("<KeyRelease>", display)
        rows.bind("<Double-1>", toggle)
        display()
        threading.Thread(target=recent, args=(results,), daemon=True).start()
        receive()

    def refresh(self):
        sources = self.db.execute("SELECT * FROM follows").fetchall()
        problem = next((s["name"] + " — " + s["problem"] for s in sources if s["problem"]), "")
        if any((s["checked"] or 0) < time.time()-90 for s in sources):
            problem = problem or "Waiting for the collector"
        self.health.set(f"Following {len(sources)} conversations    {problem}")
        for row in self.db.execute("SELECT seq,name,finished,heard,position FROM replies ORDER BY seq"):
            key = str(row["seq"])
            state = "Heard" if row["heard"] else ("Started" if row["position"] else "Waiting")
            if self.current == row["seq"]:
                state = "Press Play" if self.waiting else "Playing"
            stamp = datetime.datetime.fromtimestamp(row["finished"]).strftime("%b %d  %I:%M %p")
            values = (row["name"], stamp, state)
            if self.rows.exists(key):
                self.rows.item(key, values=values)
            else:
                self.rows.insert("", "end", iid=key, values=values)
        self.root.after(1500, self.refresh)

    def mode(self):
        with self.db:
            self.db.execute("UPDATE preferences SET automatic=?", (int(self.automatic.get()),))
        if self.automatic.get() and self.waiting:
            self.start()

    def start(self):
        self.listening = True
        self.waiting = False
        self.status.set("Listening on this computer. Waiting for a reply…")

    def stop(self):
        if self.voice and self.speaking:
            self.voice.Speak("", 3)
        self.listening = self.speaking = self.waiting = False
        self.current = None
        self.status.set("Paused. Start listening to resume the queue.")

    def selected(self):
        if self.rows.selection():
            self.stop()
            self.start()
            self.load(int(self.rows.selection()[0]), explicit=True)

    def repeat(self):
        key = self.current or (int(self.rows.selection()[0]) if self.rows.selection() else None)
        if key:
            self.stop()
            self.start()
            self.load(key, explicit=True, restart=True)

    def load(self, key, explicit=False, restart=False):
        row = self.db.execute("SELECT * FROM replies WHERE seq=?", (key,)).fetchone()
        self.current = key
        self.name = row["name"]
        self.parts = spoken_parts(row["body"])
        self.position = 0 if restart or row["heard"] else row["position"]
        self.announcing = not explicit
        self.rows.selection_set(str(key))
        self.rows.see(str(key))

    def skip(self):
        if self.current:
            key = self.current
            self.stop()
            with self.db:
                self.db.execute("UPDATE replies SET heard=1, position=0 WHERE seq=?", (key,))
            self.start()

    def advance(self):
        if not self.listening or self.waiting:
            return
        if self.speaking:
            if not self.voice.WaitUntilDone(0):
                return
            self.speaking = False
            if self.announcing:
                self.announcing = False
                if not self.automatic.get():
                    self.waiting = True
                    self.status.set(self.name + " — Press Play selected to hear the reply.")
                    return
            else:
                self.position += 1
                with self.db:
                    self.db.execute("UPDATE replies SET position=? WHERE seq=?", (self.position,self.current))
        if self.current is None:
            row = self.db.execute("SELECT seq FROM replies WHERE heard=0 ORDER BY seq LIMIT 1").fetchone()
            if not row:
                return
            self.load(row[0])
        if self.announcing:
            text = self.name + ". New reply."
        elif self.position < len(self.parts):
            text = self.parts[self.position]
        else:
            self.skip()
            return
        self.status.set(self.name)
        if self.voice is None:
            self.voice = win32com.client.Dispatch("SAPI.SpVoice")
        self.voice.Speak(text, 17)  # Asynchronous, literal text only.
        self.speaking = True

    def tick(self):
        try:
            self.advance()
        except Exception as error:
            self.stop()
            self.status.set("Playback paused. " + str(error)[:130])
        self.root.after(120 if self.current else 600, self.tick)

    def close(self):
        self.stop()
        self.root.destroy()


if __name__ == "__main__":
    lock = win32event.CreateMutex(None, False, "Local\\ListeningInboxWindow")
    if win32api.GetLastError() == 183:
        messagebox.showinfo("Listening Inbox", "Listening Inbox is already open.")
    else:
        subprocess.Popen([sys.executable, str(Path(__file__).with_name("inbox.py"))],
                         creationflags=subprocess.CREATE_NO_WINDOW)
        root = tk.Tk()
        inbox = Inbox(root)
        root.mainloop()
