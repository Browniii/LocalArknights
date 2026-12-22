"""Talks to a test server (tools/test_server.py) the way the game does. Only for test copies, never the live server."""
import hashlib
import json
import os
import pathlib
import subprocess
import urllib.error
import urllib.request

HERE = pathlib.Path(__file__).resolve().parent.parent
CN_HOST, EN_HOST = "ak-gs-gf.hypergryph.com", "gs.arknights.global"


class Client:
    def __init__(self, uid, name="main", slot=0, region="cn", runtime=None):
        self.runtime = pathlib.Path(runtime or HERE / "runtime")
        self.http, self.mysql = 10091 + 10 * slot, 3316 + 10 * slot
        self.uid, self.host = uid, EN_HOST if region == "en" else CN_HOST
        cfg = json.loads((self.runtime / "test" / name / "server/config.json").read_text(encoding="utf-8"))
        self.gm_key = cfg["server"]["GMKey"]
        self.secret = self.sql(f"SELECT secret FROM account WHERE uid={int(uid)}").strip()
        assert self.secret, f"no account {uid} on the test server"

    def sql(self, query):
        r = subprocess.run([str(self.runtime / "mysql/bin/mysql.exe"), "-u", "root", "-h", "127.0.0.1", "-P", str(self.mysql),
                            "--default-character-set=utf8mb4", "-N", "-r", "arknights"], input=query.encode(), capture_output=True)
        if r.returncode:
            raise RuntimeError(r.stderr.decode("utf-8", "replace"))
        return r.stdout.decode("utf-8")

    def save(self):
        """The account's save as it is in the test database."""
        return json.loads(self.sql(f"SELECT user FROM account WHERE uid={int(self.uid)}"))

    def call(self, path, body=None, method="POST", headers=None):
        h = {"Content-Type": "application/json", "secret": self.secret, "uid": str(self.uid), "X-Lark-Host": self.host}
        h.update(headers or {})
        h = {k: v for k, v in h.items() if v is not None}
        req = urllib.request.Request(f"http://127.0.0.1:{self.http}{path}", method=method, headers=h,
                                     data=None if method == "GET" else json.dumps(body or {}).encode())
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                raw = r.read()
        except urllib.error.HTTPError as e:
            raise RuntimeError(f"{path}: HTTP {e.code} {e.read()[:300]!r}") from None
        return json.loads(raw) if raw else None

    def admin(self, path, method="POST", body=None):
        return self.call(path, body, method, {"GMKey": self.gm_key, "X-Lark-Host": None})

    def battle_data(self, data):
        """Encrypts battle results the way the game does."""
        from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
        login_time = str(json.loads(self.sql(f"SELECT JSON_EXTRACT(user,'$.pushFlags.status') FROM account WHERE uid={int(self.uid)}")))
        key = hashlib.md5(("pM6Umv*^hVQuB6t&" + login_time).encode()).digest()
        raw = json.dumps(data).encode()
        pad = 16 - len(raw) % 16
        iv = os.urandom(16)
        enc = Cipher(algorithms.AES(key), modes.CBC(iv)).encryptor()
        return (enc.update(raw + bytes([pad]) * pad) + enc.finalize() + iv).hex()

    def finish(self, stage, state=3, chars=()):
        stats = {"charList": {str(c): {} for c in chars}, "killedEnemiesCnt": 1}
        return self.call("/quest/battleFinish", {"data": self.battle_data(
            {"battleId": stage, "completeState": state, "killCnt": 5, "battleData": {"stats": stats}}),
            "battleData": {"stats": stats, "isCheat": "", "completeTime": 60}})
