"""
Builds dist/LocalArknights-core.zip: what LocalArknights-Setup.exe downloads.

Only files on the list below go in. Secrets are blanked in the copy of config.json
(GM key, database login, mail login, LAN IP, public address); every install makes its own.
Never added: runtime/ (MySQL data, tunnel token, logs), backups, picture cache, old jars.

    python tools/make_release.py
"""

import json
import pathlib
import zipfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRV = ROOT / "LocalArknights_rootlocation"
OUT = ROOT / "dist" / "LocalArknights-core.zip"

FILES = [
    "LocalArknightsLauncher.exe",
    "LICENSE",
    "README.md",
    "launcher/admin_panel.py",
    "launcher/first_run.py",
    "launcher/phone_bridge.py",
    "launcher/Launcher.cs",
    "launcher/Setup.cs",
    "launcher/app.manifest",
    "proxy/proxy_redirect.py",
    "proxy/phone_guard.py",
    "LocalArknights_rootlocation/hypergryph-latest.jar",
    "LocalArknights_rootlocation/admin.html",
    "LocalArknights_rootlocation/login.html",
    "LocalArknights_rootlocation/operators.html",
    "LocalArknights_rootlocation/panel.html",
    "LocalArknights_rootlocation/player.html",
    "LocalArknights_rootlocation/join.html",
    "LocalArknights_rootlocation/register.html",
    "LocalArknights_rootlocation/user-center.html",
]
TREES = ["LocalArknights_rootlocation/data", "LocalArknights_rootlocation/assets"]
SKIP_PARTS = (".bak", ".before", ".prev", ".log")


def clean_config():
    cfg = json.loads((SRV / "config.json").read_text(encoding="utf-8"))
    s = cfg["server"]
    s["GMKey"] = ""
    s["url"] = "http://127.0.0.1:10029"
    s["ip"] = "127.0.0.1"
    s.pop("marquee", None)
    s.setdefault("skipTutorial", False)
    s.setdefault("allowRegister", True)
    s.setdefault("catalogMode", "cn")
    db = cfg["database"]
    db.update({"host": "127.0.0.1", "port": 3306, "dbname": "arknights", "user": "ark", "password": ""})
    mailer = cfg.get("yostar", {}).get("mailer", {})
    if mailer:
        mailer.update({"enable": False, "account": "", "password": ""})
    return json.dumps(cfg, ensure_ascii=False, indent=4)


def main():
    OUT.parent.mkdir(exist_ok=True)
    tmp = OUT.with_suffix(".zip.part")
    n = 0
    with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for rel in FILES:
            p = ROOT / rel
            if not p.is_file():
                raise SystemExit(f"missing: {rel}")
            z.write(p, rel)
            n += 1
        for tree in TREES:
            for p in sorted((ROOT / tree).rglob("*")):
                if p.is_file() and not any(x in p.name for x in SKIP_PARTS):
                    z.write(p, p.relative_to(ROOT).as_posix())
                    n += 1
        z.writestr("LocalArknights_rootlocation/config.json", clean_config())
        n += 1
    tmp.replace(OUT)

    # last check: nothing secret slipped in
    secrets = []
    live = json.loads((SRV / "config.json").read_text(encoding="utf-8"))
    for v in (live["server"].get("GMKey"), live["database"].get("password")):
        if v:
            secrets.append(v.encode())
    token = ROOT / "runtime" / "cloudflared_token.txt"
    if token.is_file() and token.read_text().strip():
        secrets.append(token.read_text().strip().encode())
    with zipfile.ZipFile(OUT) as z:
        for info in z.infolist():
            if info.filename.startswith("runtime/"):
                raise SystemExit(f"runtime file in zip: {info.filename}")
            if info.filename.endswith((".json", ".py", ".html", ".md", ".txt", ".ini", ".cs")):
                data = z.read(info)
                for s in secrets:
                    if s in data:
                        raise SystemExit(f"SECRET found in {info.filename}")
    print(f"{OUT}  {OUT.stat().st_size / 1e6:.1f} MB, {n} files, secret check passed")


if __name__ == "__main__":
    main()
