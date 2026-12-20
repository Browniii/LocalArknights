"""
First-run setup for a fresh LocalArknights install (host mode). Safe to run every start.

    python first_run.py mysql-files   write runtime/mysql/my.ini for this folder, create the data dir
    python first_run.py database      (MySQL running) create database + user, write config.json

Everything secret is generated on this PC: database password and GM key. Nothing from the
machine the release was built on is reused.
"""

import json
import pathlib
import secrets
import string
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
RUNTIME = ROOT / "runtime"
MYSQL = RUNTIME / "mysql"
MYSQL_DATA = RUNTIME / "mysql_data"
MY_INI = MYSQL / "my.ini"
CONFIG = ROOT / "LocalArknights_rootlocation" / "config.json"
DB_READY = RUNTIME / "db_ready.txt"
NO_WINDOW = 0x08000000


def say(msg):
    print(msg, flush=True)


def write_my_ini():
    base = MYSQL.as_posix()
    data = MYSQL_DATA.as_posix()
    MY_INI.write_text(
        "[mysqld]\n"
        f'basedir="{base}"\n'
        f'datadir="{data}"\n'
        "port=3306\n"
        "bind-address=127.0.0.1\n"
        "character-set-server=utf8mb4\n"
        "collation-server=utf8mb4_unicode_ci\n"
        "default_storage_engine=INNODB\n"
        "max_allowed_packet=64M\n"
        "console=1\n"
        "disable-log-bin\n"
        "\n[client]\nport=3306\ndefault-character-set=utf8mb4\n",
        encoding="utf-8",
    )


def mysql_files():
    write_my_ini()
    if MYSQL_DATA.is_dir() and any(MYSQL_DATA.iterdir()):
        say("[setup] MySQL data folder already exists")
        return 0
    say("[setup] creating the MySQL data folder (first start, takes up to a minute)...")
    r = subprocess.run([str(MYSQL / "bin" / "mysqld.exe"), f"--defaults-file={MY_INI}", "--initialize-insecure"],
                       capture_output=True, text=True, creationflags=NO_WINDOW)
    if r.returncode != 0:
        say("[setup] MySQL init failed:\n" + (r.stderr or r.stdout)[-2000:])
        return 1
    say("[setup] MySQL data folder ready")
    return 0


def random_text(n, alphabet=string.ascii_letters + string.digits):
    return "".join(secrets.choice(alphabet) for _ in range(n))


def database():
    cfg = json.loads(CONFIG.read_text(encoding="utf-8"))
    server = cfg.setdefault("server", {})
    db = cfg.setdefault("database", {})
    changed = False

    if not server.get("GMKey") or server.get("GMKey") == "CHANGE_ME":
        server["GMKey"] = random_text(48)
        changed = True
        say("[setup] new GM key generated")

    if not DB_READY.is_file() and db.get("password"):
        # an install that was already set up by hand: keep its database settings
        DB_READY.write_text("database configured before first_run\n", encoding="utf-8")

    if not DB_READY.is_file():
        password = random_text(24)
        sql = (
            "CREATE DATABASE IF NOT EXISTS arknights CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
            f"CREATE USER IF NOT EXISTS 'ark'@'localhost' IDENTIFIED BY '{password}';"
            f"CREATE USER IF NOT EXISTS 'ark'@'127.0.0.1' IDENTIFIED BY '{password}';"
            f"ALTER USER 'ark'@'localhost' IDENTIFIED BY '{password}';"
            f"ALTER USER 'ark'@'127.0.0.1' IDENTIFIED BY '{password}';"
            "GRANT ALL PRIVILEGES ON arknights.* TO 'ark'@'localhost';"
            "GRANT ALL PRIVILEGES ON arknights.* TO 'ark'@'127.0.0.1';"
            "FLUSH PRIVILEGES;"
        )
        r = subprocess.run([str(MYSQL / "bin" / "mysql.exe"), "-u", "root", "-h", "127.0.0.1", "-P", "3306", "-e", sql],
                           capture_output=True, text=True, creationflags=NO_WINDOW)
        if r.returncode != 0:
            say("[setup] could not create the database:\n" + (r.stderr or r.stdout)[-2000:])
            return 1
        db.update({"host": "127.0.0.1", "port": 3306, "dbname": "arknights", "user": "ark", "password": password})
        DB_READY.write_text("database created\n", encoding="utf-8")
        changed = True
        say("[setup] database and user created")

    if changed:
        CONFIG.write_text(json.dumps(cfg, ensure_ascii=False, indent=4), encoding="utf-8")
    return 0


def set_url(url):
    """server.url = the address friends reach this server at (CN clients get it in network_config)."""
    cfg = json.loads(CONFIG.read_text(encoding="utf-8"))
    cfg.setdefault("server", {})["url"] = url.rstrip("/")
    CONFIG.write_text(json.dumps(cfg, ensure_ascii=False, indent=4), encoding="utf-8")
    say(f"[setup] server address set to {url}")
    return 0


if __name__ == "__main__":
    step = sys.argv[1] if len(sys.argv) > 1 else ""
    if step == "set-url" and len(sys.argv) > 2:
        sys.exit(set_url(sys.argv[2]))
    if step == "mysql-files":
        sys.exit(mysql_files())
    if step == "database":
        sys.exit(database())
    say(__doc__)
    sys.exit(2)
