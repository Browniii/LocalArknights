"""
A separate copy of the server for testing. It never touches the live database, settings or ports.

    python tools/test_server.py up      [--name main] [--slot 0] [--jar path]
    python tools/test_server.py down    [--name main]
    python tools/test_server.py reset   [--name main]    fresh database copy (server must be down)

Each name gets runtime/test/<name>/ with its own database copy (from the newest runtime/backups/*), its own
settings and its own ports: slot 0 = http 10091, https 10092, MySQL 3316; every next slot is +10.
Helpers in a git worktree pass --runtime with the main folder's runtime path; data/ and pages come from the worktree.
"""
import argparse
import json
import pathlib
import secrets
import shutil
import socket
import subprocess
import sys
import time

HERE = pathlib.Path(__file__).resolve().parent.parent
NO_WINDOW = 0x08000000


def port_open(port):
    with socket.socket() as s:
        s.settimeout(0.3)
        return s.connect_ex(("127.0.0.1", port)) == 0


def wait_port(port, seconds, proc):
    end = time.time() + seconds
    while time.time() < end:
        if port_open(port):
            return True
        if proc.poll() is not None:
            return False
        time.sleep(0.4)
    return False


class Env:
    def __init__(self, a):
        self.runtime = pathlib.Path(a.runtime or HERE / "runtime").resolve()
        self.root = HERE / "LocalArknights_rootlocation"
        self.dir = self.runtime / "test" / a.name
        self.server = self.dir / "server"
        self.http = 10091 + 10 * a.slot
        self.mysql = 3316 + 10 * a.slot
        self.slot = a.slot
        self.jar = pathlib.Path(a.jar) if a.jar else max((HERE / "target").glob("hypergryph-*.jar"), key=lambda p: p.stat().st_mtime)
        self.pids = self.dir / "pids.json"

    def prepare(self):
        self.server.mkdir(parents=True, exist_ok=True)
        if not (self.dir / "mysql_data").is_dir():
            src = sorted(p for p in (self.runtime / "backups").glob("*/mysql_data"))[-1]
            print("copying database from", src.parent.name)
            shutil.copytree(src, self.dir / "mysql_data")
        ini = (self.runtime / "mysql" / "my.ini").read_text(encoding="utf-8")
        ini = ini.replace("runtime/mysql_data", f"runtime/test/{self.dir.name}/mysql_data")
        ini = ini.replace("port=3306", f"port={self.mysql}").replace("[mysqld]", "[mysqld]\nmysqlx=OFF", 1)
        assert f"test/{self.dir.name}/mysql_data" in ini, "my.ini has an unexpected data folder"
        (self.dir / "my.ini").write_text(ini, encoding="utf-8")
        live = self.runtime.parent / "LocalArknights_rootlocation" / "config.json"
        cfg_file = self.server / "config.json"
        if not cfg_file.is_file():
            c = json.loads(live.read_text(encoding="utf-8"))
            c["server"].update(url="http://127.0.0.1", ip="127.0.0.1", http=self.http,
                               https=self.http + 1, port=str(self.http), GMKey="test-" + secrets.token_hex(12))
            c["server"].setdefault("autochess", {}).update(room=16001 + 10 * self.slot, multiServer=16101 + 10 * self.slot)
            c["database"].update(host="127.0.0.1", port=self.mysql)
            c["timer"] = {"set_server_time": "-1"}
            c["server"]["autoUpdate"] = False           # tests decide themselves which tables they use
            cfg_file.write_text(json.dumps(c, ensure_ascii=False, indent=4), encoding="utf-8")
        for page in self.root.glob("*.html"):
            shutil.copy2(page, self.server / page.name)
        data = self.server / "data"
        if data.is_dir():  # only the changed files
            subprocess.run(["robocopy", str(self.root / "data"), str(data), "/MIR", "/NFL", "/NDL", "/NJH", "/NJS", "/NP", "/MT:8"],
                           stdout=subprocess.DEVNULL)
        else:
            shutil.copytree(self.root / "data", data)

    def up(self):
        self.down()
        self.prepare()
        for p in (self.mysql, self.http):
            if port_open(p):
                sys.exit(f"port {p} is already used by something else")
        db = subprocess.Popen([str(self.runtime / "mysql/bin/mysqld.exe"), f"--defaults-file={self.dir / 'my.ini'}"],
                              stdout=open(self.dir / "mysql.log", "wb"), stderr=subprocess.STDOUT, creationflags=NO_WINDOW)
        self.pids.write_text(json.dumps({"mysqld": db.pid}))
        if not wait_port(self.mysql, 60, db):
            sys.exit("test MySQL did not start, see " + str(self.dir / "mysql.log"))
        shutil.copy2(self.jar, self.server / "server.jar")  # so a rebuild never swaps a running file
        java = subprocess.Popen([str(self.runtime / "jdk21/bin/java.exe"), "-Dfile.encoding=UTF-8",
                                 f"-Dserver.hereFile={self.dir / 'here_mark.txt'}", "-jar", "server.jar"],
                                cwd=self.server, stdin=subprocess.PIPE, stdout=open(self.dir / "server.log", "wb"),
                                stderr=subprocess.STDOUT, creationflags=NO_WINDOW)
        self.pids.write_text(json.dumps({"mysqld": db.pid, "java": java.pid}))
        if not wait_port(self.http, 90, java):
            sys.exit("test server did not start, see " + str(self.dir / "server.log"))
        end = time.time() + 60
        while time.time() < end and "启动完成" not in (self.dir / "server.log").read_text(encoding="utf-8", errors="replace"):
            time.sleep(0.4)
        print(f"test server '{self.dir.name}' ready: http://127.0.0.1:{self.http}  (MySQL {self.mysql}, log {self.dir / 'server.log'})")

    def down(self):
        """Stops only the processes this script started for this name."""
        if not self.pids.is_file():
            return
        pids = json.loads(self.pids.read_text())
        for name, exe in (("java", "java.exe"), ("mysqld", "mysqld.exe")):
            pid = pids.get(name)
            listed = subprocess.run(["tasklist", "/FI", f"PID eq {pid}", "/FO", "CSV", "/NH"], capture_output=True).stdout.decode("mbcs", "ignore")
            if not pid or exe not in listed.lower():
                continue
            if name == "mysqld":
                subprocess.run([str(self.runtime / "mysql/bin/mysqladmin.exe"), "-u", "root", "-h", "127.0.0.1", "-P",
                                str(self.mysql), "shutdown"], capture_output=True, creationflags=NO_WINDOW)
                for _ in range(40):
                    if not port_open(self.mysql):
                        break
                    time.sleep(0.5)
            else:
                subprocess.run(["taskkill", "/PID", str(pid), "/F"], capture_output=True)
        self.pids.unlink()

    def reset(self):
        self.down()
        for wait in range(30):          # MySQL closes its files a moment after its port
            try:
                if (self.dir / "mysql_data").is_dir():
                    shutil.rmtree(self.dir / "mysql_data")
                break
            except PermissionError:
                if wait == 29:
                    raise
                time.sleep(0.5)
        print("the next 'up' starts from a fresh database copy")


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("action", choices=["up", "down", "reset"])
    ap.add_argument("--name", default="main")
    ap.add_argument("--slot", type=int, default=0)
    ap.add_argument("--jar")
    ap.add_argument("--runtime")
    env = Env(ap.parse_args())
    getattr(env, ap.parse_args().action)()
