import json
import os
from pathlib import Path
import queue
import shutil
import subprocess
import threading


def executable():
    path = shutil.which("codex.exe")
    if path:
        return path
    # Windows shortcuts can inherit a different PATH than Codex itself.
    command = "(Get-AppxPackage OpenAI.Codex).InstallLocation"
    location = subprocess.check_output(
        ["powershell.exe", "-NoProfile", "-Command", command],
        creationflags=subprocess.CREATE_NO_WINDOW, timeout=15, text=True
    ).strip()
    if not location:
        raise FileNotFoundError("Open Codex on this computer.")
    return Path(location) / "app/resources/codex.exe"


def receive(stream, messages, pending):
    try:
        for line in stream:
            message = json.loads(line)
            if "id" in message and "method" in message:
                pending[str(message["id"])] = message
            elif message.get("method") == "serverRequest/resolved":
                pending.pop(str(message["params"].get("requestId")), None)
            elif "id" in message:
                messages.put(message)
    finally:
        messages.put(None)


class Reader:
    def __init__(self):
        self.process = subprocess.Popen(
            [executable(), "app-server"], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
            stderr=subprocess.DEVNULL, encoding="utf-8", creationflags=subprocess.CREATE_NO_WINDOW,
            env={k:v for k,v in os.environ.items() if k != "CODEX_THREAD_ID"}
        )
        self.pending = {}
        self.messages = queue.Queue()
        self.sequence = 0
        threading.Thread(target=receive, args=(self.process.stdout, self.messages, self.pending), daemon=True).start()
        try:
            self.call("initialize", clientInfo={"name":"listening_inbox", "version":"1.0"},
                      capabilities={"experimentalApi":True})
            self.send({"method":"initialized"})
        except Exception:
            self.close()
            raise

    def send(self, message):
        self.process.stdin.write(json.dumps(message) + "\n")
        self.process.stdin.flush()

    def call(self, method, **params):
        self.sequence += 1
        self.send({"id":self.sequence, "method":method, "params":params})
        while True:
            response = self.messages.get(timeout=45)
            if response is None:
                raise ConnectionError("Codex reader closed.")
            if response.get("id") == self.sequence:
                if "error" in response:
                    raise ValueError(response["error"]["message"])
                return response["result"]

    def close(self):
        self.process.stdin.close()
        try:
            self.process.wait(timeout=3)
        except subprocess.TimeoutExpired:
            self.process.kill()
            self.process.wait()

    def turns(self, thread, cursor=None):
        return self.call("thread/turns/list", threadId=thread, sortDirection="desc",
                         limit=3, cursor=cursor, itemsView="full")
