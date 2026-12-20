"""
LocalArknights Control Center & GM Admin Panel (http://127.0.0.1:10030).
Talks directly to LocalArknights (127.0.0.1:10029) using GMKey from config.json,
queries accounts from portable MySQL 8.4, and provides one-click collab time-travel,
operator/item spawning, max-out presets, server settings, and live logs.
"""

import datetime
import json
import os
import pathlib
import socket
import subprocess
import urllib.error
import urllib.parse
import urllib.request
from flask import Flask, jsonify, request, Response, send_from_directory

ROOT = pathlib.Path(__file__).resolve().parent.parent
SERVER_DIR = ROOT / "LocalArknights_rootlocation"
CONFIG_PATH = SERVER_DIR / "config.json"
DATA_DIR = SERVER_DIR / "data"
MYSQL_EXE = ROOT / "runtime" / "mysql" / "bin" / "mysql.exe"
SERVER_LOG = ROOT / "runtime" / "launcher_server.log"
PROXY_LOG = ROOT / "runtime" / "launcher_proxy.log"
GAME_EXE = pathlib.Path(r"D:\Hypergryph Launcher\games\Arknights\Arknights.exe")

app = Flask(__name__)

# Preload operator & item catalogs from local excel data (CN) and data/excel_en (Global)
OPERATORS = []
ITEMS = []
EN_CHARS = {}
EN_ITEMS = {}


def load_en():
    """EN tables (data/excel_en): what exists on Global, with English names."""
    global EN_CHARS, EN_ITEMS
    try:
        EN_CHARS = json.loads((DATA_DIR / "excel_en" / "character_table.json").read_text(encoding="utf-8"))
        it = json.loads((DATA_DIR / "excel_en" / "item_table.json").read_text(encoding="utf-8"))
        EN_ITEMS = it.get("items", it)
    except Exception as e:
        EN_CHARS, EN_ITEMS = {}, {}
        print(f"[admin_panel] EN tables not loaded ({e}); EN mode shows the CN list")


def catalog_mode():
    return str(read_cfg().get("server", {}).get("catalogMode", "cn")).lower()


def load_catalogs():
    global OPERATORS, ITEMS
    try:
        ct = json.loads((DATA_DIR / "excel" / "character_table.json").read_text(encoding="utf-8"))
        ops = []
        for cid, c in ct.items():
            if not cid.startswith("char_"):
                continue
            if c.get("isNotObtainable"):
                continue
            rarity_raw = c.get("rarity", "TIER_1")
            try:
                stars = int(str(rarity_raw).replace("TIER_", ""))
            except Exception:
                stars = 1
            ops.append({
                "id": cid,
                "name": c.get("name", cid),
                "appellation": c.get("appellation", ""),
                "rarity": stars,
                "profession": c.get("profession", ""),
            })
        ops.sort(key=lambda x: (-x["rarity"], x["id"]))
        OPERATORS = ops
    except Exception as e:
        print(f"[admin_panel] Failed loading character_table.json: {e}")

    try:
        it = json.loads((DATA_DIR / "excel" / "item_table.json").read_text(encoding="utf-8")).get("items", {})
        items = []
        for iid, v in it.items():
            itype = v.get("itemType", "MATERIAL")
            if itype in ("NONE",):
                continue
            items.append({
                "id": iid,
                "name": v.get("name", iid),
                "type": itype,
                "rarity": v.get("rarity", ""),
            })
        items.sort(key=lambda x: (x["type"], x["name"]))
        ITEMS = items
    except Exception as e:
        print(f"[admin_panel] Failed loading item_table.json: {e}")


EVENT_PRESETS = [
    {"id": "live", "name": "Live Real Time (Default)", "ts": "-1", "tag": "Current"},
    {"id": "r6s1", "name": "Rainbow Six Siege 1 (Originium Dust)", "ts": "1615464000", "tag": "2021-03"},
    {"id": "r6s1re", "name": "Rainbow Six Siege 1 Rerun", "ts": "1711180800", "tag": "2024-03"},
    {"id": "r6s2", "name": "Rainbow Six Siege 2 (Lucent Arrowhead)", "ts": "1709971200", "tag": "2024-03"},
    {"id": "mh1", "name": "Monster Hunter 1 (A Flurry to the Flame)", "ts": "1678348800", "tag": "2023-03"},
    {"id": "mh1re", "name": "Monster Hunter 1 Rerun (act24sre)", "ts": "1781683200", "tag": "2026-06"},
    {"id": "mh2", "name": "Monster Hunter 2 (act50side)", "ts": "1780444800", "tag": "2026-06"},
    {"id": "meshi", "name": "Dungeon Meshi (Delicious on Terra)", "ts": "1725436800", "tag": "2024-09"},
    {"id": "mujica", "name": "BanG Dream! Ave Mujica (act45side)", "ts": "1757145600", "tag": "2025-09"},
    {"id": "act54", "name": "2026 Collab (act54side)", "ts": "1788652800", "tag": "2026-09"},
]


def read_cfg():
    return json.loads(CONFIG_PATH.read_text(encoding="utf-8"))


def write_cfg(cfg):
    CONFIG_PATH.write_text(json.dumps(cfg, ensure_ascii=False, indent=4), encoding="utf-8")


def server_base():
    cfg = read_cfg()
    port = cfg.get("server", {}).get("http", 10029)
    return f"http://127.0.0.1:{port}", cfg.get("server", {}).get("GMKey", "")


MAX_EVERYTHING = {"phase": 2, "level": 90, "skill": 7, "mastery": [3, 3, 3], "potential": 5, "trust": 200, "module": 3}


def call_admin(path, params=None, body=None):
    base, gmkey = server_base()
    url = base + path
    if params:
        url += "?" + urllib.parse.urlencode(params)
    req = urllib.request.Request(url, data=json.dumps(body or {}).encode("utf-8"), headers={"GMKey": gmkey, "Content-Type": "application/json"}, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            try:
                return resp.status, json.loads(raw)
            except Exception:
                return resp.status, {"raw": raw}
    except urllib.error.HTTPError as e:
        return e.code, {"error": e.read().decode("utf-8", errors="replace")[:500]}
    except Exception as e:
        return 503, {"error": str(e)}


def port_open(port):
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=0.5):
            return True
    except Exception:
        return False


def proc_running(name_substr):
    try:
        out = subprocess.check_output(["tasklist", "/FO", "CSV", "/NH"], creationflags=0x08000000).decode("mbcs", errors="ignore")
        return name_substr.lower() in out.lower()
    except Exception:
        return False


def query_accounts():
    try:
        cfg = read_cfg().get("database", {})
        cmd = [
            str(MYSQL_EXE),
            "-h", str(cfg.get("host", "127.0.0.1")),
            "-P", str(cfg.get("port", 3306)),
            "-u", str(cfg.get("user", "ark")),
            str(cfg.get("dbname", "arknights")),
            "-N", "-B",
            "-e", "SELECT uid, phone, JSON_UNQUOTE(JSON_EXTRACT(user, '$.status.nickName')), JSON_EXTRACT(user, '$.status.level') FROM account ORDER BY uid ASC;"
        ]
        env = dict(os.environ, MYSQL_PWD=str(cfg.get("password", "")))  # not on the command line
        out = subprocess.check_output(cmd, stderr=subprocess.DEVNULL, env=env, creationflags=0x08000000).decode("utf-8", errors="replace")
        accs = []
        for line in out.splitlines():
            parts = line.split("\t")
            if len(parts) >= 2:
                accs.append({
                    "uid": parts[0],
                    "phone": parts[1],
                    "nickName": parts[2] if len(parts) > 2 and parts[2] != "NULL" else "Doctor",
                    "level": parts[3] if len(parts) > 3 and parts[3] != "NULL" else "1",
                })
        return accs
    except Exception:
        return []


def tail_file(path, lines=80):
    try:
        if not path.exists():
            return "(log file not created yet)"
        data = path.read_text(encoding="utf-8", errors="replace").splitlines()
        return "\n".join(data[-lines:])
    except Exception as e:
        return f"(error reading log: {e})"


@app.route("/api/status")
def api_status():
    cfg = read_cfg()
    http_port = int(cfg.get("server", {}).get("http", 10029))
    ts_val = str(cfg.get("timer", {}).get("set_server_time", "-1"))
    ts_label = "Real Time"
    if ts_val != "-1":
        try:
            ts_label = datetime.datetime.fromtimestamp(int(ts_val), datetime.timezone.utc).strftime("%Y-%m-%d %H:%M UTC")
        except Exception:
            ts_label = ts_val
    mysql_up = port_open(3306)
    try:
        tasks = subprocess.check_output(["tasklist", "/FO", "CSV", "/NH"], creationflags=0x08000000).decode("mbcs", errors="ignore").lower()
    except Exception:
        tasks = ""
    return jsonify({
        "mysql": mysql_up,
        "server": port_open(http_port),
        "proxy": "mitmdump.exe" in tasks,
        "game": "arknights.exe" in tasks,
        "httpPort": http_port,
        "serverTime": ts_val,
        "serverTimeLabel": ts_label,
        "accounts": query_accounts() if mysql_up else [],
        "settings": {
            "battleDebug": bool(cfg.get("battle", {}).get("debug", False)),
            "dropRate": cfg.get("battle", {}).get("dropRate", 1),
            "force6StarPercent": cfg.get("gacha", {}).get("force6StarPercent"),
            "enableAllChar": bool(cfg.get("rogue", {}).get("enableAllChar", False)),
            "freeVehicle": bool(cfg.get("rogue", {}).get("freeVehicle", True)),
            "disableEquipUlk": bool(cfg.get("char", {}).get("disableEquipUlk", False)),
            "produceSpeed": cfg.get("basement", {}).get("produceSpeed", 1000),
            "skipTutorial": bool(cfg.get("server", {}).get("skipTutorial", False)),
            "allowRegister": bool(cfg.get("server", {}).get("allowRegister", True)),
            "marquee": cfg.get("server", {}).get("marquee", "") or "",
            "catalogMode": str(cfg.get("server", {}).get("catalogMode", "cn")).lower(),
            "publicUrl": cfg.get("server", {}).get("url", ""),
        }
    })


@app.route("/api/catalog")
def api_catalog():
    mode = catalog_mode()
    ops, items = OPERATORS, ITEMS
    if mode == "en" and EN_CHARS:
        ops = [dict(o, name=EN_CHARS[o["id"]].get("name", o["name"]), appellation=o["name"])
               for o in OPERATORS if o["id"] in EN_CHARS]
        items = [dict(i, name=EN_ITEMS[i["id"]].get("name", i["name"])) for i in ITEMS if i["id"] in EN_ITEMS]
    return jsonify({
        "mode": mode,
        "operators": ops,
        "items": items,
        "presets": EVENT_PRESETS,
    })


@app.route("/api/mode", methods=["POST"])
def api_mode():
    mode = "en" if (request.get_json(force=True, silent=True) or {}).get("mode") == "en" else "cn"
    cfg = read_cfg()
    cfg.setdefault("server", {})["catalogMode"] = mode
    write_cfg(cfg)
    st, _ = call_admin("/admin/reload")
    return jsonify({"ok": True, "mode": mode, "reloadStatus": st})


@app.route("/api/skip_tutorial", methods=["POST"])
def api_skip_tutorial():
    uid = (request.get_json(force=True, silent=True) or {}).get("uid")
    if not uid:
        return jsonify({"error": "uid required"}), 400
    st, got = call_admin("/admin/account/skipTutorial", params={"uid": uid})
    return jsonify({"ok": st == 200 and got.get("code") == 200, "response": got})


@app.route("/api/gm", methods=["POST"])
def api_gm():
    body = request.get_json(force=True, silent=True) or {}
    path = body.get("path", "")
    params = body.get("params", {})
    if not path.startswith("/admin/"):
        return jsonify({"error": "Only /admin/* paths allowed"}), 400
    st, data = call_admin(path, params)
    return jsonify({"httpStatus": st, "response": data})


@app.route("/api/max_operator", methods=["POST"])
def api_max_operator():
    body = request.get_json(force=True, silent=True) or {}
    uid = body.get("uid")
    char_id = body.get("charId")
    if not uid or not char_id:
        return jsonify({"error": "uid and charId required"}), 400
    # the server knows every operator's own limits, so nobody goes past their max level
    st, got = call_admin("/admin/ops/recruit", body={"uid": uid, "charIds": [char_id]})
    if st == 200 and got.get("code") == 200:
        st, got = call_admin("/admin/ops/train", body={"uid": uid, "charIds": [char_id], "set": MAX_EVERYTHING})
    return jsonify({"ok": st == 200 and got.get("code") == 200, "response": got})


@app.route("/api/train", methods=["POST"])
def api_train():
    body = request.get_json(force=True, silent=True) or {}
    wanted = MAX_EVERYTHING if body.get("set") == "max" else body.get("set")
    st, got = call_admin("/admin/ops/train", body={"uid": body.get("uid"), "charIds": body.get("charIds"), "set": wanted,
                                                   "onlyRaise": body.get("onlyRaise", True)})
    return jsonify({"ok": st == 200 and got.get("code") == 200, "response": got})


@app.route("/api/set_time", methods=["POST"])
def api_set_time():
    body = request.get_json(force=True, silent=True) or {}
    ts = str(body.get("ts", "-1")).strip()
    date_str = (body.get("date") or "").strip()
    if date_str:
        try:
            dt = datetime.datetime.strptime(date_str, "%Y-%m-%d").replace(hour=12, tzinfo=datetime.timezone.utc)
            ts = str(int(dt.timestamp()))
        except ValueError:
            return jsonify({"error": "Invalid date format (use YYYY-MM-DD)"}), 400
    cfg = read_cfg()
    cfg.setdefault("timer", {})["set_server_time"] = ts
    write_cfg(cfg)
    st, reload_resp = call_admin("/admin/reload")
    return jsonify({"ok": True, "ts": ts, "reloadStatus": st, "reloadResp": reload_resp})


@app.route("/api/settings", methods=["POST"])
def api_settings():
    body = request.get_json(force=True, silent=True) or {}
    cfg = read_cfg()
    if "battleDebug" in body:
        cfg.setdefault("battle", {})["debug"] = bool(body["battleDebug"])
    if "dropRate" in body:
        cfg.setdefault("battle", {})["dropRate"] = max(1, int(body["dropRate"]))
    if "force6StarPercent" in body:
        v = body["force6StarPercent"]
        cfg.setdefault("gacha", {})["force6StarPercent"] = None if v in (None, "", "null") else float(v)
    if "enableAllChar" in body:
        cfg.setdefault("rogue", {})["enableAllChar"] = bool(body["enableAllChar"])
    if "freeVehicle" in body:
        cfg.setdefault("rogue", {})["freeVehicle"] = bool(body["freeVehicle"])
    if "disableEquipUlk" in body:
        cfg.setdefault("char", {})["disableEquipUlk"] = bool(body["disableEquipUlk"])
    if "produceSpeed" in body:
        cfg.setdefault("basement", {})["produceSpeed"] = max(1, int(body["produceSpeed"]))
    if "skipTutorial" in body:
        cfg.setdefault("server", {})["skipTutorial"] = bool(body["skipTutorial"])
    if "allowRegister" in body:
        cfg.setdefault("server", {})["allowRegister"] = bool(body["allowRegister"])
    if "marquee" in body:
        cfg.setdefault("server", {})["marquee"] = str(body["marquee"] or "")[:200]
    write_cfg(cfg)
    st, reload_resp = call_admin("/admin/reload")
    return jsonify({"ok": True, "reloadStatus": st, "reloadResp": reload_resp})


@app.route("/api/launch_game", methods=["POST"])
def api_launch_game():
    if not GAME_EXE.exists():
        return jsonify({"error": f"Game not found at {GAME_EXE}"}), 404
    subprocess.Popen([str(GAME_EXE)], cwd=str(GAME_EXE.parent))
    return jsonify({"ok": True})


@app.route("/api/logs")
def api_logs():
    return jsonify({
        "server": tail_file(SERVER_LOG, 100),
        "proxy": tail_file(PROXY_LOG, 100),
    })


@app.route("/account/<path:filename>")
def account_pages(filename):
    if filename in ("login.html", "register.html", "user-center.html"):
        return send_from_directory(str(SERVER_DIR), filename)
    return "Not found", 404


@app.route("/")
def index():
    return Response(HTML_PAGE.replace("__SERVER__", server_base()[0]), mimetype="text/html; charset=utf-8")


HTML_PAGE = r"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<meta name="color-scheme" content="dark">
<title>LocalArknights Control Center & Admin Panel</title>
<style>
  :root {
    --bg: #0f131a;
    --surface: #171d27;
    --surface2: #1f2735;
    --border: #2c3648;
    --text: #e8edf5;
    --muted: #8f9bb3;
    --accent: #22b8cf;
    --accent-hover: #15aabf;
    --ok: #40c057;
    --warn: #fab005;
    --err: #fa5252;
    --radius: 10px;
  }
  * { box-sizing: border-box; }
  body {
    margin: 0;
    font-family: "Segoe UI", system-ui, -apple-system, sans-serif;
    background: var(--bg);
    color: var(--text);
    line-height: 1.45;
  }
  header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 16px 24px;
    background: var(--surface);
    border-bottom: 1px solid var(--border);
    flex-wrap: wrap;
    gap: 12px;
  }
  .brand h1 { margin: 0; font-size: 18px; letter-spacing: .5px; }
  .brand small { color: var(--muted); }
  .pills { display: flex; gap: 10px; flex-wrap: wrap; align-items: center; }
  .pill {
    display: inline-flex; align-items: center; gap: 6px;
    padding: 5px 11px; border-radius: 999px;
    background: var(--surface2); border: 1px solid var(--border);
    font-size: 12px; font-weight: 600;
  }
  .dot { width: 8px; height: 8px; border-radius: 50%; background: var(--err); }
  .dot.on { background: var(--ok); box-shadow: 0 0 8px var(--ok); }
  main { max-width: 1260px; margin: 20px auto; padding: 0 20px 40px; display: grid; gap: 18px; }
  .top-bar {
    display: flex; gap: 10px; flex-wrap: wrap; align-items: center;
    background: var(--surface); padding: 14px 16px;
    border-radius: var(--radius); border: 1px solid var(--border);
  }
  .grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(360px, 1fr)); gap: 18px; }
  .card {
    background: var(--surface); border: 1px solid var(--border);
    border-radius: var(--radius); padding: 18px;
    display: flex; flex-direction: column; gap: 12px;
  }
  .card h2 { margin: 0; font-size: 15px; color: var(--accent); border-bottom: 1px solid var(--border); padding-bottom: 8px; }
  label { font-size: 12px; color: var(--muted); display: block; margin-bottom: 4px; }
  input, select {
    width: 100%; padding: 8px 10px; border-radius: 7px;
    border: 1px solid var(--border); background: var(--surface2);
    color: var(--text); font-size: 13px;
  }
  .row { display: flex; gap: 8px; align-items: end; flex-wrap: wrap; }
  .row > * { flex: 1; min-width: 100px; }
  button, a.btn {
    display: inline-flex; align-items: center; justify-content: center; gap: 6px;
    padding: 8px 14px; border-radius: 7px; border: 1px solid var(--border);
    background: var(--surface2); color: var(--text); font-size: 13px; font-weight: 600;
    cursor: pointer; text-decoration: none; transition: .15s;
  }
  button:hover, a.btn:hover { border-color: var(--accent); background: #263143; }
  button.primary, a.btn.primary { background: var(--accent); color: #091017; border-color: var(--accent); }
  button.primary:hover, a.btn.primary:hover { background: var(--accent-hover); }
  button.ok { background: #2b8a3e; border-color: #37b24d; color: #fff; }
  button.ok:hover { background: #2f9e44; }
  .preset-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(175px, 1fr)); gap: 8px; }
  .preset-btn { text-align: left; flex-direction: column; align-items: flex-start; padding: 9px 11px; }
  .preset-btn span { font-size: 11px; color: var(--muted); font-weight: 400; }
  .quick-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(145px, 1fr)); gap: 8px; }
  .toggle-row { display: flex; align-items: center; justify-content: space-between; padding: 6px 0; border-bottom: 1px solid #222a38; font-size: 13px; }
  .toggle-row input[type=checkbox] { width: 18px; height: 18px; cursor: pointer; }
  pre.log {
    margin: 0; padding: 12px; background: #090c11; border: 1px solid var(--border);
    border-radius: 8px; font-size: 11.5px; color: #b9c5d9;
    max-height: 280px; overflow: auto; white-space: pre-wrap; word-break: break-word;
  }
  #toast {
    position: fixed; bottom: 20px; right: 20px; z-index: 999;
    padding: 11px 16px; border-radius: 8px; font-size: 13px; font-weight: 600;
    background: #1b2838; border: 1px solid var(--accent); color: #fff;
    box-shadow: 0 8px 24px rgba(0,0,0,.45); display: none; max-width: 460px;
  }
  .seg { display:inline-flex; border:1px solid #2c3648; }
  .seg button { border:0; margin:0; min-width:44px; }
  .seg button.active { background:#22b8cf; color:#091017; }
</style>
</head>
<body>
<header>
  <div class="brand">
    <h1>LOCAL ARKNIGHTS // RHODES ISLAND CONTROL CENTER</h1>
    <small>CN + Global (EN) &bull; Clock: <strong id="clockLabel">...</strong></small>
  </div>
  <div class="pills">
    <span class="pill"><span id="dMysql" class="dot"></span>MySQL 8.4</span>
    <span class="pill"><span id="dServer" class="dot"></span>Server :10029</span>
    <span class="pill"><span id="dProxy" class="dot"></span>Proxy</span>
    <span class="pill"><span id="dGame" class="dot"></span>Arknights.exe</span>
  </div>
</header>

<main>
  <div class="top-bar">
    <div style="min-width:260px; flex:1;">
      <label for="uidSelect">Active Player Account (UID)</label>
      <select id="uidSelect"></select>
    </div>
    <div style="width:140px;">
      <label for="uidManual">Or Manual UID</label>
      <input id="uidManual" placeholder="10000000">
    </div>
    <button class="primary" onclick="launchGame()">Launch Arknights.exe</button>
    <a class="btn" href="/account/register.html" target="_blank">Register Account</a>
    <a class="btn" href="/account/login.html" target="_blank">Web Login / Password</a>
    <div class="seg" title="EN: only operators, skins and items that exist on Global, with English names">
      <button id="modeCn" onclick="setMode('cn')">CN</button><button id="modeEn" onclick="setMode('en')">EN</button>
    </div>
    <button onclick="skipTutorial()">Skip Tutorial</button>
    <button onclick="gmCall('/admin/reload', {})">Hot-Reload Server</button>
    <button onclick="refreshStatus()">Refresh</button>
  </div>

  <div class="grid">
    <!-- Quick Currencies -->
    <div class="card">
      <h2>Quick Currency &amp; Tickets</h2>
      <div class="quick-grid">
        <button onclick="sendItem('DIAMOND','4002',1000)">+1,000 Originite Prime</button>
        <button onclick="sendItem('DIAMOND_SHD','4003',60000)">+60,000 Orundum</button>
        <button onclick="sendItem('GOLD','4001',1000000)">+1,000,000 LMD</button>
        <button onclick="sendItem('AP_GAMEPLAY','AP_GAMEPLAY',500)">+500 Sanity</button>
        <button onclick="sendItem('TKT_GACHA_10','7004',10)">+10 Ten-Roll Permits</button>
        <button onclick="sendItem('TKT_GACHA','7003',20)">+20 Headhunting Permits</button>
        <button onclick="sendItem('HGG_SHD','4004',500)">+500 Yellow Certs</button>
        <button onclick="sendItem('LGG_SHD','4005',5000)">+5,000 Green Certs</button>
        <button onclick="sendItem('MATERIAL','mod_unlock_token',50)">+50 Module Blocks</button>
        <button onclick="sendItem('MATERIAL','2004',200)">+200 Gold Battle Records</button>
      </div>
      <div class="row">
        <div>
          <label>Base &amp; Reset Shortcuts</label>
          <div class="row">
            <button onclick="gmUid('/admin/building/fastForward', {hours: 24})">Base +24h</button>
            <button onclick="gmUid('/admin/building/resetAp', {ap: 86400})">Full Morale</button>
            <button onclick="gmUid('/admin/campaign/resetWeek', {})">Reset Annihilation</button>
            <button onclick="gmUid('/admin/mission/resetNow', {type: 'DAILY'})">Reset Dailies</button>
          </div>
        </div>
      </div>
    </div>

    <!-- Operator Manager -->
    <div class="card">
      <h2>Operator Manager (Incl. Collab Ops)</h2>
      <div class="row">
        <button class="primary" onclick="openPage('train')">Open picture list (train, recruit, items, outfits)</button>
      </div>
      <div class="row">
        <button class="ok" onclick="trainAll({potential: 5}, 'Max potential')">Max potential: all my operators</button>
        <button class="ok" onclick="trainAll('max', 'Max everything')">Max everything: all my operators</button>
      </div>
      <div>
        <label for="opSearch">Search Operator (CN / English / ID)</label>
        <input id="opSearch" placeholder="e.g. Ash, Ela, Yato, Marcille, Wis'adel, char_..." oninput="filterOps()">
      </div>
      <div>
        <label for="opSelect">Select Operator</label>
        <select id="opSelect"></select>
      </div>
      <div class="row">
        <button class="primary" onclick="sendOp()">Send Operator</button>
        <button class="ok" onclick="maxOp()">Send &amp; Max Out (each to its own limit)</button>
      </div>
      <div class="row">
        <div>
          <label>Level</label>
          <input id="opLv" type="number" value="90" min="1" max="90">
        </div>
        <div>
          <label>Evolve (0-2)</label>
          <input id="opEvolve" type="number" value="2" min="0" max="2">
        </div>
        <div>
          <label>Pot (0-5)</label>
          <input id="opPot" type="number" value="5" min="0" max="5">
        </div>
        <div>
          <label>Mastery (0-3)</label>
          <input id="opSpec" type="number" value="3" min="0" max="3">
        </div>
      </div>
      <div class="row">
        <button onclick="applyOpCustom()">Apply Custom Stats</button>
        <button onclick="gmUid('/admin/charBuild/unlockAllSkills', {charId: curOp()})">Unlock All Skills</button>
      </div>
    </div>

    <!-- Item Spawner -->
    <div class="card">
      <h2>Any Item / Material Spawner</h2>
      <div class="row"><button class="primary" onclick="openPage('items')">Pick items from pictures</button></div>
      <div>
        <label for="itemSearch">Search Item (Name / ID / Type)</label>
        <input id="itemSearch" placeholder="Search materials, chips, tokens, tickets..." oninput="filterItems()">
      </div>
      <div>
        <label for="itemSelect">Select Item</label>
        <select id="itemSelect"></select>
      </div>
      <div class="row">
        <div>
          <label for="itemCount">Count</label>
          <input id="itemCount" type="number" value="100" min="1">
        </div>
        <button class="primary" onclick="sendSelectedItem()">Grant Item</button>
      </div>
      <div class="row">
        <div>
          <label for="furniId">Or Send Furniture ID</label>
          <input id="furniId" placeholder="furni_act36d0_grill_01">
        </div>
        <button onclick="gmUid('/admin/send/furniture', {furniId: val('furniId'), count: 1})">Send Furniture</button>
      </div>
    </div>

    <!-- Server Config Toggles -->
    <div class="card">
      <h2>Server Settings &amp; Cheats (config.json)</h2>
      <div class="toggle-row">
        <span>Battle Debug Mode (Auto 3★ Win)</span>
        <input id="cfgBattleDebug" type="checkbox">
      </div>
      <div class="toggle-row">
        <span>Integrated Strategies: Unlock All Operators</span>
        <input id="cfgAllChar" type="checkbox">
      </div>
      <div class="toggle-row">
        <span>Integrated Strategies: Free Vehicle</span>
        <input id="cfgFreeVehicle" type="checkbox">
      </div>
      <div class="toggle-row">
        <span>Unlock All Modules Without Missions</span>
        <input id="cfgUnlockEquip" type="checkbox">
      </div>
      <div class="row">
        <div>
          <label>Drop Rate Multiplier</label>
          <input id="cfgDropRate" type="number" value="1" min="1" max="100">
        </div>
        <div>
          <label>Force 6★ Rate % (empty = normal)</label>
          <input id="cfgForce6" type="number" placeholder="null" min="0" max="100">
        </div>
        <div>
          <label>Base Speed</label>
          <input id="cfgBaseSpeed" type="number" value="1000" min="1">
        </div>
      </div>
      <button class="primary" onclick="saveSettings()">Save &amp; Hot-Reload Config</button>
    </div>

    <!-- Friends & server -->
    <div class="card">
      <h2>Friends &amp; Server</h2>
      <div class="toggle-row">
        <span>Skip tutorial automatically for new accounts</span>
        <input id="cfgSkipTut" type="checkbox">
      </div>
      <div class="toggle-row">
        <span>Allow new accounts (friends can sign up)</span>
        <input id="cfgAllowReg" type="checkbox">
      </div>
      <div>
        <label for="cfgMarquee">Top-of-screen message at login (empty = none)</label>
        <input id="cfgMarquee" maxlength="200" placeholder="(none)">
      </div>
      <div class="row">
        <button class="primary" onclick="saveFriends()">Save</button>
        <a class="btn" id="playerLink" href="#" target="_blank">Open player panel</a>
      </div>
      <p style="color:#8f9bb3;font-size:12px;margin:8px 0 0">Friends sign in to the player panel with their game e-mail and PIN (the code they typed the first time they logged in). They can only change their own account. This GM panel only works on this PC.</p>
    </div>
  </div>

  <!-- Time-Travel Card -->
  <div class="card">
    <h2>Collab Event &amp; Banner Time-Travel (Reloads Live — Re-login In-Game After Switching)</h2>
    <div id="presetGrid" class="preset-grid"></div>
    <div class="row" style="max-width:420px;">
      <div>
        <label for="customDate">Or Any Custom Date (UTC YYYY-MM-DD)</label>
        <input id="customDate" type="date">
      </div>
      <button class="primary" onclick="setCustomDate()">Time-Travel to Date</button>
    </div>
  </div>

  <!-- Live Logs -->
  <div class="grid">
    <div class="card">
      <h2>LocalArknights Server Log</h2>
      <pre id="srvLog" class="log">Loading...</pre>
    </div>
    <div class="card">
      <h2>Transparent Proxy Log (mitmproxy)</h2>
      <pre id="proxyLog" class="log">Loading...</pre>
    </div>
  </div>
</main>

<div id="toast"></div>

<script>
const SERVER = "__SERVER__";
let CATALOG = { operators: [], items: [], presets: [] };
let toastTimer = null;

function val(id) { return document.getElementById(id).value.trim(); }
function curUid() { return val('uidManual') || val('uidSelect'); }
function curOp() { return val('opSelect'); }

function toast(msg, isErr=false) {
  const el = document.getElementById('toast');
  el.textContent = msg;
  el.style.borderColor = isErr ? '#fa5252' : '#22b8cf';
  el.style.display = 'block';
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { el.style.display = 'none'; }, 4200);
}

async function api(url, opts={}) {
  const r = await fetch(url, opts);
  return await r.json();
}

async function refreshStatus() {
  try {
    const s = await api('/api/status');
    document.getElementById('dMysql').className = 'dot' + (s.mysql ? ' on' : '');
    document.getElementById('dServer').className = 'dot' + (s.server ? ' on' : '');
    document.getElementById('dProxy').className = 'dot' + (s.proxy ? ' on' : '');
    document.getElementById('dGame').className = 'dot' + (s.game ? ' on' : '');
    document.getElementById('clockLabel').textContent = s.serverTimeLabel + ' (' + s.serverTime + ')';

    const sel = document.getElementById('uidSelect');
    const prev = sel.value;
    sel.innerHTML = '';
    if (s.accounts && s.accounts.length) {
      s.accounts.forEach(a => {
        const o = document.createElement('option');
        o.value = a.uid;
        o.textContent = `UID ${a.uid} — ${a.nickName} (Lv.${a.level}, ${a.phone})`;
        sel.appendChild(o);
      });
      if (prev && [...sel.options].some(o => o.value === prev)) sel.value = prev;
    } else {
      const o = document.createElement('option');
      o.value = '';
      o.textContent = '(No accounts yet — click Register Account)';
      sel.appendChild(o);
    }

    if (s.settings && !window._settingsLoaded) {
      window._settingsLoaded = true;
      document.getElementById('cfgSkipTut').checked = s.settings.skipTutorial;
      document.getElementById('cfgAllowReg').checked = s.settings.allowRegister;
      document.getElementById('cfgMarquee').value = s.settings.marquee;
      document.getElementById('playerLink').href = (s.settings.publicUrl || SERVER).replace(/\/$/, '') + '/player';
      showMode(s.settings.catalogMode);
      document.getElementById('cfgBattleDebug').checked = s.settings.battleDebug;
      document.getElementById('cfgAllChar').checked = s.settings.enableAllChar;
      document.getElementById('cfgFreeVehicle').checked = s.settings.freeVehicle;
      document.getElementById('cfgUnlockEquip').checked = s.settings.disableEquipUlk;
      document.getElementById('cfgDropRate').value = s.settings.dropRate;
      document.getElementById('cfgForce6').value = s.settings.force6StarPercent ?? '';
      document.getElementById('cfgBaseSpeed').value = s.settings.produceSpeed;
    }
  } catch (e) {}
}

async function loadCatalog() {
  CATALOG = await api('/api/catalog');
  filterOps();
  filterItems();
  const pg = document.getElementById('presetGrid');
  pg.innerHTML = '';
  CATALOG.presets.forEach(p => {
    const b = document.createElement('button');
    b.className = 'preset-btn';
    b.innerHTML = `<strong>${p.name}</strong><span>${p.tag}</span>`;
    b.onclick = () => setTime(p.ts, p.name);
    pg.appendChild(b);
  });
}

function filterOps() {
  const q = val('opSearch').toLowerCase();
  const sel = document.getElementById('opSelect');
  sel.innerHTML = '';
  CATALOG.operators
    .filter(o => !q || o.name.toLowerCase().includes(q) || o.appellation.toLowerCase().includes(q) || o.id.toLowerCase().includes(q))
    .slice(0, 120)
    .forEach(o => {
      const opt = document.createElement('option');
      opt.value = o.id;
      opt.textContent = `[${o.rarity}★] ${o.name} / ${o.appellation} (${o.id})`;
      sel.appendChild(opt);
    });
}

function filterItems() {
  const q = val('itemSearch').toLowerCase();
  const sel = document.getElementById('itemSelect');
  sel.innerHTML = '';
  CATALOG.items
    .filter(i => !q || i.name.toLowerCase().includes(q) || i.id.toLowerCase().includes(q) || i.type.toLowerCase().includes(q))
    .slice(0, 120)
    .forEach(i => {
      const opt = document.createElement('option');
      opt.value = i.type + '::' + i.id;
      opt.textContent = `[${i.type}] ${i.name} (${i.id})`;
      sel.appendChild(opt);
    });
}

async function gmCall(path, params) {
  const r = await api('/api/gm', {
    method: 'POST', headers: {'Content-Type':'application/json'},
    body: JSON.stringify({ path, params })
  });
  const ok = r.httpStatus === 200 && !(r.response && r.response.code === 401);
  toast((ok ? 'OK: ' : 'ERR: ') + path + ' -> ' + JSON.stringify(r.response).slice(0, 140), !ok);
}

function gmUid(path, extra) {
  const uid = curUid();
  if (!uid) { toast('Select or enter a player UID first!', true); return; }
  gmCall(path, Object.assign({ uid }, extra));
}

function sendItem(itemType, itemId, count) {
  gmUid('/admin/send/item', { itemType, itemId, count });
}

function sendSelectedItem() {
  const raw = val('itemSelect');
  if (!raw) return;
  const [itemType, itemId] = raw.split('::');
  sendItem(itemType, itemId, parseInt(val('itemCount') || '1', 10));
}

function sendOp() {
  if (!curOp()) return;
  gmUid('/admin/send/character', { charId: curOp() });
}

async function maxOp() {
  const uid = curUid(), charId = curOp();
  if (!uid || !charId) { toast('Select a UID and operator first!', true); return; }
  toast('Maxing out ' + charId + '...');
  const r = await api('/api/max_operator', {
    method: 'POST', headers: {'Content-Type':'application/json'},
    body: JSON.stringify({ uid, charId })
  });
  done(r, charId + ' is at its own maximum.');
}

async function applyOpCustom() {
  const uid = curUid(), charId = curOp();
  if (!uid || !charId) { toast('Select a UID and operator first!', true); return; }
  const m = +val('opSpec');
  const set = { phase: +val('opEvolve'), level: +val('opLv'), potential: +val('opPot'), mastery: [m, m, m] };
  if (m > 0) set.skill = 7;
  done(await train(uid, [charId], set, false), charId + ' changed.');
}

function train(uid, charIds, set, onlyRaise) {
  return api('/api/train', { method: 'POST', headers: {'Content-Type':'application/json'}, body: JSON.stringify({ uid: +uid, charIds, set, onlyRaise }) });
}

async function trainAll(set, name) {
  const uid = curUid();
  if (!uid) { toast('Select or enter a player UID first!', true); return; }
  const r = await train(uid, 'owned', set, true);
  done(r, r.ok ? name + ': ' + r.response.changed + ' operators changed.' : '');
}

function done(r, text) {
  const d = r.response || {};
  toast(r.ok ? text + (d.live ? ' The game shows it within a few seconds.' : ' You will see it at your next login.') : 'Error: ' + (d.msg || d.error || 'the server did not answer'), !r.ok);
}

function openPage(view) {
  window.open(SERVER + '/admin/operators#' + view, '_blank');
}

async function setTime(ts, label) {
  const r = await api('/api/set_time', {
    method: 'POST', headers: {'Content-Type':'application/json'},
    body: JSON.stringify({ ts })
  });
  toast(r.ok ? `Time set to: ${label}. Re-login in Arknights to load event/banners!` : (r.error || 'Failed'), !r.ok);
  refreshStatus();
}

async function setCustomDate() {
  const d = val('customDate');
  if (!d) { toast('Pick a date first!', true); return; }
  const r = await api('/api/set_time', {
    method: 'POST', headers: {'Content-Type':'application/json'},
    body: JSON.stringify({ date: d })
  });
  toast(r.ok ? `Time set to ${d} UTC. Re-login in Arknights!` : (r.error || 'Failed'), !r.ok);
  refreshStatus();
}

async function saveSettings() {
  const payload = {
    battleDebug: document.getElementById('cfgBattleDebug').checked,
    enableAllChar: document.getElementById('cfgAllChar').checked,
    freeVehicle: document.getElementById('cfgFreeVehicle').checked,
    disableEquipUlk: document.getElementById('cfgUnlockEquip').checked,
    dropRate: parseInt(val('cfgDropRate') || '1', 10),
    force6StarPercent: val('cfgForce6') === '' ? null : parseFloat(val('cfgForce6')),
    produceSpeed: parseInt(val('cfgBaseSpeed') || '1000', 10),
  };
  const r = await api('/api/settings', {
    method: 'POST', headers: {'Content-Type':'application/json'},
    body: JSON.stringify(payload)
  });
  toast(r.ok ? 'Settings saved & hot-reloaded!' : 'Failed saving settings', !r.ok);
}

function showMode(mode) {
  document.getElementById('modeCn').className = mode === 'en' ? '' : 'active';
  document.getElementById('modeEn').className = mode === 'en' ? 'active' : '';
}

async function setMode(mode) {
  const r = await api('/api/mode', { method: 'POST', headers: {'Content-Type':'application/json'}, body: JSON.stringify({ mode }) });
  showMode(r.mode);
  await loadCatalog();
  toast(r.mode === 'en' ? 'EN mode: only Global operators, skins and items.' : 'CN mode: everything.');
}

async function skipTutorial() {
  const uid = curUid();
  if (!uid) { toast('Select or enter a player UID first!', true); return; }
  const r = await api('/api/skip_tutorial', { method: 'POST', headers: {'Content-Type':'application/json'}, body: JSON.stringify({ uid }) });
  toast(r.ok ? 'Tutorial skipped for UID ' + uid + '. Restart the game to see it.' : 'Error: ' + ((r.response || {}).msg || r.error || 'no answer'), !r.ok);
}

async function saveFriends() {
  const payload = {
    skipTutorial: document.getElementById('cfgSkipTut').checked,
    allowRegister: document.getElementById('cfgAllowReg').checked,
    marquee: val('cfgMarquee'),
  };
  const r = await api('/api/settings', { method: 'POST', headers: {'Content-Type':'application/json'}, body: JSON.stringify(payload) });
  toast(r.ok ? 'Saved.' : 'Failed saving', !r.ok);
}

async function launchGame() {
  const r = await api('/api/launch_game', { method: 'POST' });
  toast(r.ok ? 'Launching Arknights.exe...' : (r.error || 'Launch failed'), !r.ok);
}

async function refreshLogs() {
  try {
    const l = await api('/api/logs');
    const s = document.getElementById('srvLog');
    const p = document.getElementById('proxyLog');
    s.textContent = l.server; s.scrollTop = s.scrollHeight;
    p.textContent = l.proxy; p.scrollTop = p.scrollHeight;
  } catch (e) {}
}

loadCatalog();
refreshStatus();
refreshLogs();
setInterval(refreshStatus, 4000);
setInterval(refreshLogs, 3500);
</script>
</body>
</html>
"""


if __name__ == "__main__":
    load_catalogs()
    load_en()
    print(f"[admin_panel] Loaded {len(OPERATORS)} operators and {len(ITEMS)} items.")
    print("[admin_panel] Control Center running at http://127.0.0.1:10030")
    app.run(host="127.0.0.1", port=10030, debug=False, use_reloader=False, threaded=True)
