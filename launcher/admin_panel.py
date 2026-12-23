"""
LocalArknights Unified Control Center & GM Admin Panel (http://127.0.0.1:10030).
Serves the single sleek Rhodes Island tabbed UI (LocalArknights_rootlocation/panel.html),
transparently proxies /admin/* to the Java server (127.0.0.1:10029) with GMKey injected,
queries accounts from portable MySQL 8.4, and provides status/logs, CN/EN client launch,
server settings hot-reload, and collab event time-travel — all in one tab.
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

from panel_home import foreign_request, home_routes, scrub

ROOT = pathlib.Path(__file__).resolve().parent.parent
SERVER_DIR = ROOT / "LocalArknights_rootlocation"
# the PANEL_* variables point a second panel at a test server; the launcher sets none of them
CONFIG_PATH = pathlib.Path(os.environ.get("PANEL_CONFIG") or SERVER_DIR / "config.json")
RUNTIME = pathlib.Path(os.environ.get("PANEL_RUNTIME") or ROOT / "runtime")
PANEL_PORT = int(os.environ.get("PANEL_PORT") or 10030)
SETTINGS_INI = ROOT / "launcher_settings.ini"
PANEL_HTML = SERVER_DIR / "panel.html"
DATA_DIR = SERVER_DIR / "data"
EVENT_CATALOG_PATH = DATA_DIR / "event_catalog.json"
BANNER_CACHE_DIR = SERVER_DIR / "cache" / "event_banners"
MYSQL_EXE = RUNTIME / "mysql" / "bin" / "mysql.exe"
SERVER_LOG = pathlib.Path(os.environ.get("PANEL_SERVER_LOG") or RUNTIME / "launcher_server.log")
PROXY_LOG = RUNTIME / "launcher_proxy.log"
TUNNEL_LOG = RUNTIME / "launcher_tunnel.log"

app = Flask(__name__)


@app.before_request
def only_own_page():
    if foreign_request(request):
        return jsonify({"code": 403, "msg": "The GM panel only answers its own page on this PC."}), 403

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

MAX_EVERYTHING = {"phase": 2, "level": 90, "skill": 7, "mastery": [3, 3, 3], "potential": 5, "trust": 200, "module": 3}


def read_cfg():
    return json.loads(CONFIG_PATH.read_text(encoding="utf-8"))


def write_cfg(cfg):
    CONFIG_PATH.write_text(json.dumps(cfg, ensure_ascii=False, indent=4), encoding="utf-8")


def read_launcher_clients():
    cn_path, en_path = "", ""
    try:
        if SETTINGS_INI.is_file():
            for raw in SETTINGS_INI.read_text(encoding="utf-8", errors="ignore").splitlines():
                line = raw.strip()
                if not line or line.startswith("#") or "=" not in line:
                    continue
                k, v = line.split("=", 1)
                k = k.strip().upper()
                v = v.strip()
                if k == "CN_GAME":
                    cn_path = v
                elif k == "EN_GAME":
                    en_path = v
    except Exception:
        pass
    return {
        "cn": cn_path,
        "en": en_path,
        "cnExists": bool(cn_path and pathlib.Path(cn_path).is_file()),
        "enExists": bool(en_path and pathlib.Path(en_path).is_file()),
    }


def server_base():
    cfg = read_cfg()
    port = cfg.get("server", {}).get("http", 10029)
    return f"http://127.0.0.1:{port}", cfg.get("server", {}).get("GMKey", "")


def call_admin(path, params=None, body=None):
    base, gmkey = server_base()
    url = base + path
    if params:
        url += "?" + urllib.parse.urlencode(params)
    req = urllib.request.Request(
        url,
        data=json.dumps(body or {}).encode("utf-8"),
        headers={"GMKey": gmkey, "Content-Type": "application/json"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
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
            "-e", "SELECT uid, JSON_UNQUOTE(JSON_EXTRACT(user, '$.status.nickName')), JSON_EXTRACT(user, '$.status.level') FROM account ORDER BY uid ASC;",
        ]
        env = dict(os.environ, MYSQL_PWD=str(cfg.get("password", "")))
        out = subprocess.check_output(cmd, stderr=subprocess.DEVNULL, env=env, creationflags=0x08000000).decode("utf-8", errors="replace")
        accs = []
        for line in out.splitlines():
            parts = line.split("\t")
            if parts and parts[0]:
                accs.append({
                    "uid": parts[0],
                    "nickName": parts[1] if len(parts) > 1 and parts[1] != "NULL" else "Doctor",
                    "level": parts[2] if len(parts) > 2 and parts[2] != "NULL" else "1",
                })
        return accs
    except Exception:
        return []


def tail_file(path, lines=120):
    try:
        if not path.exists():
            return "(log file not created yet)"
        data = path.read_text(encoding="utf-8", errors="replace").splitlines()
        return "\n".join(data[-lines:])
    except Exception as e:
        return f"(error reading log: {e})"


def running_programs():
    try:
        return subprocess.check_output(["tasklist", "/FO", "CSV", "/NH"], creationflags=0x08000000).decode("mbcs", errors="ignore").lower()
    except Exception:
        return ""


# ───────────────────────── Reverse Proxy to Java :10029/admin/* ─────────────────────────

@app.route("/admin/<path:subpath>", methods=["GET", "POST"])
def proxy_admin(subpath):
    base, gmkey = server_base()
    qs = request.query_string.decode("utf-8", errors="replace")
    url = f"{base}/admin/{subpath}" + (f"?{qs}" if qs else "")
    headers = {"GMKey": gmkey}
    data = None
    if request.method == "POST":
        data = request.get_data()
        headers["Content-Type"] = request.headers.get("Content-Type", "application/json")
    req = urllib.request.Request(url, data=data, headers=headers, method=request.method)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            content = resp.read()
            ctype = resp.headers.get("Content-Type", "application/octet-stream")
            out = Response(content, status=resp.status, content_type=ctype)
            if subpath in ("ops/avatar", "ops/icon"):
                out.headers["Cache-Control"] = "public, max-age=86400"
            return out
    except urllib.error.HTTPError as e:
        body = e.read()
        ctype = e.headers.get("Content-Type", "application/json")
        return Response(body, status=e.code, content_type=ctype)
    except Exception as e:
        return jsonify({"code": 503, "msg": f"Java server unreachable: {e}"}), 503


# ───────────────────────── Local Control Center APIs ─────────────────────────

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
    mysql_up = port_open(int(cfg.get("database", {}).get("port", 3306)))
    tasks = running_programs()
    return jsonify({
        "mysql": mysql_up,
        "server": port_open(http_port),
        "proxy": "windows-redirector.exe" in tasks,     # the part that catches this PC's game; phones have their own
        "game": "arknights.exe" in tasks,
        "tunnel": "cloudflared.exe" in tasks,
        "httpPort": http_port,
        "serverTime": ts_val,
        "serverTimeLabel": ts_label,
        "presets": EVENT_PRESETS,
        "clients": read_launcher_clients(),
        "accounts": query_accounts() if mysql_up else [],
        "settings": {
            "battleDebug": bool(cfg.get("battle", {}).get("debug", False)),
            "stageLevelCap": bool(cfg.get("battle", {}).get("stageLevelCap", True)),
            "dropRate": cfg.get("battle", {}).get("dropRate", 1),
            "recruitRobotsOnly": bool(cfg.get("gacha", {}).get("recruitRobotsOnly", True)),
            "force6StarPercent": cfg.get("gacha", {}).get("force6StarPercent"),
            "enableAllChar": bool(cfg.get("rogue", {}).get("enableAllChar", False)),
            "freeVehicle": bool(cfg.get("rogue", {}).get("freeVehicle", True)),
            "disableEquipUlk": bool(cfg.get("char", {}).get("disableEquipUlk", False)),
            "produceSpeed": cfg.get("basement", {}).get("produceSpeed", 1000),
            "skipTutorial": bool(cfg.get("server", {}).get("skipTutorial", False)),
            "storyAtlasUnlock": bool(cfg.get("server", {}).get("storyAtlasUnlock", True)),
            "allowRegister": bool(cfg.get("server", {}).get("allowRegister", True)),
            "marquee": cfg.get("server", {}).get("marquee", "") or "",
            "catalogMode": str(cfg.get("server", {}).get("catalogMode", "cn")).lower(),
            "publicUrl": cfg.get("server", {}).get("url", ""),
            "maxOnAcquire": bool(cfg.get("operators", {}).get("maxOnAcquire", False)),
            "defaultVoiceLan": cfg.get("operators", {}).get("defaultVoiceLan", "EN") or "EN",
        },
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
    set_server_clock(cfg, ts)
    write_cfg(cfg)
    st, reload_resp = call_admin("/admin/reload")
    return jsonify({"ok": True, "ts": ts, "reloadStatus": st, "reloadResp": reload_resp})


@app.route("/api/settings", methods=["POST"])
def api_settings():
    body = request.get_json(force=True, silent=True) or {}
    cfg = read_cfg()
    if "battleDebug" in body:
        cfg.setdefault("battle", {})["debug"] = bool(body["battleDebug"])
    for key in ("stageLevelCap",):
        if key in body:
            cfg.setdefault("battle", {})[key] = bool(body[key])
    if "dropRate" in body:
        cfg.setdefault("battle", {})["dropRate"] = max(1, int(body["dropRate"]))
    if "recruitRobotsOnly" in body:
        cfg.setdefault("gacha", {})["recruitRobotsOnly"] = bool(body["recruitRobotsOnly"])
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
    if "storyAtlasUnlock" in body:
        cfg.setdefault("server", {})["storyAtlasUnlock"] = bool(body["storyAtlasUnlock"])
    if "allowRegister" in body:
        cfg.setdefault("server", {})["allowRegister"] = bool(body["allowRegister"])
    if "marquee" in body:
        cfg.setdefault("server", {})["marquee"] = str(body["marquee"] or "")[:200]
    if "maxOnAcquire" in body:
        cfg.setdefault("operators", {})["maxOnAcquire"] = bool(body["maxOnAcquire"])
    if "defaultVoiceLan" in body:
        lan = str(body["defaultVoiceLan"] or "EN")
        if lan in ("EN", "JP", "CN_MANDARIN", "KR", "CN_TOPOLECT"):
            cfg.setdefault("operators", {})["defaultVoiceLan"] = lan
    write_cfg(cfg)
    st, reload_resp = call_admin("/admin/reload")
    return jsonify({"ok": True, "reloadStatus": st, "reloadResp": reload_resp})


@app.route("/api/launch_game", methods=["POST"])
def api_launch_game():
    body = request.get_json(force=True, silent=True) or {}
    region = str(body.get("region", "CN")).upper()
    clients = read_launcher_clients()
    path_str = clients["en"] if region == "EN" else clients["cn"]
    if not path_str or not pathlib.Path(path_str).is_file():
        return jsonify({"error": f"{region} client not configured or not found ({path_str or 'unset'}). Use the Launcher window to locate it first."}), 404
    tasks = running_programs()
    if "localarknightslauncher.exe" not in tasks:
        return jsonify({"error": "Open LocalArknights first. It connects the game to your server."}), 409
    if "arknights.exe" in [line.split('","')[0].strip('"') for line in tasks.splitlines()]:
        return jsonify({"error": "The game is already open. Close it first."}), 409
    # the launcher opens it: started from here the game would go to the official servers
    (RUNTIME / "play_request.txt").write_text(region, encoding="ascii")
    return jsonify({"success": True})


@app.route("/api/logs")
def api_logs():
    return jsonify({
        "server": scrub(tail_file(SERVER_LOG, 120)),
        "proxy": scrub(tail_file(PROXY_LOG, 120)),
    })


# ───────────────────────── Verified Event Selector & Banner Cache ─────────────────────────

def load_event_catalog():
    if not EVENT_CATALOG_PATH.is_file():
        return []
    try:
        return json.loads(EVENT_CATALOG_PATH.read_text(encoding="utf-8"))
    except Exception:
        return []


def _http_get_json(url, timeout=8):
    req = urllib.request.Request(url, headers={"User-Agent": "LocalArknights/1.0 (+https://localhost)"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8", errors="replace"))


def _http_get_bytes(url, timeout=12):
    req = urllib.request.Request(url, headers={"User-Agent": "LocalArknights/1.0 (+https://localhost)"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read(), resp.headers.get("Content-Type", "image/png")


def _pick_wiki_banner_url(wiki_title):
    if not wiki_title or wiki_title == "Arknights":
        return None
    try:
        q = urllib.parse.quote(wiki_title.replace(" ", "_"))
        d = _http_get_json(
            f"https://arknights.wiki.gg/api.php?action=query&redirects=1&titles={q}"
            "&generator=images&gimlimit=50&prop=imageinfo&iiprop=url|size&format=json"
        )
        pages = d.get("query", {}).get("pages", {})
        best_url = None
        best_score = -999
        for p in pages.values():
            f = p.get("title", "")
            ii = (p.get("imageinfo") or [{}])[0]
            url = ii.get("url")
            w, h = ii.get("width", 0), ii.get("height", 0)
            if not url or not w or not h:
                continue
            # Strictly require widescreen banner dimensions (never 64x64 icons or square portraits)
            if w < 400 or (w / h) < 1.35:
                continue
            fl = f.lower()
            if not (fl.endswith(".png") or fl.endswith(".jpg") or fl.endswith(".jpeg") or fl.endswith(".webp")):
                continue
            if any(bad in fl for bad in ("icon", "avatar", "skin", "token", "chip", "pack", "medal", "furniture", "ost", "soundtrack", "portrait", "selecting contracts", "risk and difficulty", "sites and ratings", "all supply operations", "joint operation")):
                continue
            score = 0
            if "banner" in fl:
                score += 120
            if "en " in fl or "_en" in fl:
                score += 15
            if "cn " in fl:
                score += 10
            if "archive" in fl or "promo" in fl or "key" in fl or "kv" in fl:
                score += 45
            if "logo" in fl:
                score += 20
            if w >= 900:
                score += 10
            if score > best_score:
                best_score = score
                best_url = url
        if best_url and best_score >= 20:
            return best_url
    except Exception:
        pass
    return None


def _pick_prts_banner_url(cn_name):
    if not cn_name:
        return None
    try:
        q = urllib.parse.quote(cn_name)
        d = _http_get_json(
            f"https://prts.wiki/api.php?action=query&redirects=1&titles={q}"
            "&generator=images&gimlimit=50&prop=imageinfo&iiprop=url|size&format=json"
        )
        pages = d.get("query", {}).get("pages", {})
        candidates = []
        for p in pages.values():
            f = p.get("title", "")
            ii = (p.get("imageinfo") or [{}])[0]
            url = ii.get("url")
            w, h = ii.get("width", 0), ii.get("height", 0)
            if not url or w < 400 or not h or (w / h) < 1.35:
                continue
            fl = f.lower()
            if not (fl.endswith(".jpg") or fl.endswith(".jpeg") or fl.endswith(".png") or fl.endswith(".webp")):
                continue
            score = 0
            if "活动预告" in f:
                score += 120
            if "头图" in f or "横幅" in f or "宣传" in f:
                score += 100
            if "危机合约 入口" in f:
                score += 90
            if "活动名称" in f:
                score += 60
            if w >= 900:
                score += 15
            candidates.append((score, url))
        if candidates:
            candidates.sort(key=lambda x: -x[0])
            return candidates[0][1]
    except Exception:
        pass
    return None


def _svg_fallback_banner(ev):
    cat_colors = {
        "collab": "#FF8A1F",
        "Collaboration": "#FF8A1F",
        "cc": "#E5383B",
        "april_fools": "#C9A6F5",
        "unarchived": "#4FB7F5",
        "Main Story": "#22b8cf",
        "Side Story": "#51cf66",
        "Intermezzo": "#be4bdb",
        "Vignette": "#ff922b",
        "Game Mode": "#ff6b6b",
        "special_mode": "#8CE03C",
        "ministory": "#FFD54A",
    }
    accent = cat_colors.get(ev.get("category", ""), "#FFFA00")
    en = (ev.get("nameEn") or ev.get("id") or "").replace("&", "&amp;").replace("<", "&lt;")
    cn = (ev.get("nameCn") or "").replace("&", "&amp;").replace("<", "&lt;")
    tag = (ev.get("type") or ev.get("category") or "").upper().replace("&", "&amp;")
    svg = f"""<svg xmlns="http://www.w3.org/2000/svg" width="1560" height="500" viewBox="0 0 1560 500">
<defs>
  <linearGradient id="bg" x1="0" y1="0" x2="1" y2="1">
    <stop offset="0%" stop-color="#1b1c1f"/><stop offset="100%" stop-color="#0d0e10"/>
  </linearGradient>
  <pattern id="grid" width="48" height="48" patternUnits="userSpaceOnUse">
    <path d="M 48 0 L 0 0 0 48" fill="none" stroke="#ffffff" stroke-opacity="0.035" stroke-width="1"/>
  </pattern>
</defs>
<rect width="1560" height="500" fill="url(#bg)"/>
<rect width="1560" height="500" fill="url(#grid)"/>
<polygon points="0,0 22,0 22,500 0,500" fill="{accent}"/>
<polygon points="1160,0 1560,0 1560,500 980,500" fill="{accent}" fill-opacity="0.11"/>
<polygon points="1280,0 1560,0 1560,500 1160,500" fill="{accent}" fill-opacity="0.06"/>
<text x="68" y="106" fill="{accent}" font-family="Segoe UI,sans-serif" font-size="26" font-weight="800" letter-spacing="5">{tag}</text>
<text x="68" y="232" fill="#F4F4F4" font-family="Segoe UI,sans-serif" font-size="56" font-weight="800">{en[:38]}</text>
<text x="68" y="302" fill="#A0A4AB" font-family="Segoe UI,Microsoft YaHei,sans-serif" font-size="34">{cn[:34]}</text>
<line x1="68" y1="364" x2="540" y2="364" stroke="{accent}" stroke-opacity="0.45" stroke-width="2"/>
<text x="68" y="424" fill="#6D727B" font-family="Consolas,monospace" font-size="22" letter-spacing="2">RHODES ISLAND ARCHIVE // {ev.get("id","")}</text>
</svg>"""
    return Response(svg, mimetype="image/svg+xml", headers={"Cache-Control": "no-store"})


def event_region(ev, mode):
    """Whose dates to use: the only region whose game can open the event, else the one the panel shows."""
    playable = [r for r in ("cn", "en") if (ev.get(r) or {}).get("status") in ("Full", "Archive")]
    if len(playable) == 1:
        return playable[0]
    return "en" if mode == "en" else "cn"


def set_server_clock(cfg, ts, event=None, region=None, stop_at=None):
    """Every change of date goes through here, so nothing of the previous event stays behind."""
    timer = cfg.setdefault("timer", {})
    timer["set_server_time"] = str(ts)
    for key, value in (("event_id", event), ("region", region), ("stop_at", stop_at)):
        if value is None:
            timer.pop(key, None)
        else:
            timer[key] = value


@app.route("/api/events")
def api_events():
    cfg = read_cfg()
    cur_ts = str(cfg.get("timer", {}).get("set_server_time", "-1"))
    cur_cc = str(cfg.get("crisisV2", {}).get("season", "") or "")
    items = load_event_catalog()
    active_id = None
    picked = cfg.get("timer", {}).get("event_id")
    region = cfg.get("timer", {}).get("region", "cn")
    for ev in items:
        if picked == ev["id"] and str((ev.get(region) or ev).get("ts")) == cur_ts:
            active_id = picked
    if cur_ts != "-1" and not active_id:
        for ev in items:
            if ev.get("crisisV2Season"):
                if cur_cc and ev["crisisV2Season"] == cur_cc and str(ev["ts"]) == cur_ts:
                    active_id = ev["id"]
                    break
            elif str(ev["ts"]) == cur_ts:
                active_id = ev["id"]
                break
    return jsonify({
        "events": items,
        "serverTime": cur_ts,
        "crisisV2Season": cur_cc,
        "activeEventId": active_id,
    })


@app.route("/api/activate_event", methods=["POST"])
def api_activate_event():
    body = request.get_json(force=True, silent=True) or {}
    event_id = str(body.get("id", "")).strip()
    cfg = read_cfg()
    if event_id in ("", "live", "-1"):
        set_server_clock(cfg, -1)
        if "crisisV2" in cfg and isinstance(cfg["crisisV2"], dict):
            cfg["crisisV2"].pop("season", None)
        write_cfg(cfg)
        st, resp = call_admin("/admin/reload")
        return jsonify({"ok": True, "activeEventId": None, "ts": "-1", "reloadStatus": st, "reloadResp": resp})

    ev = next((x for x in load_event_catalog() if x["id"] == event_id), None)
    if not ev:
        return jsonify({"error": f"Unknown event id: {event_id}"}), 404
    region = event_region(ev, cfg.get("server", {}).get("catalogMode", "cn"))
    dated = ev.get(region) or ev
    set_server_clock(cfg, dated["ts"], ev["id"], region, dated.get("stop_at"))
    if ev.get("crisisV2Season"):
        cfg.setdefault("crisisV2", {})["season"] = ev["crisisV2Season"]
    elif "crisisV2" in cfg and isinstance(cfg["crisisV2"], dict):
        cfg["crisisV2"].pop("season", None)
    write_cfg(cfg)
    st, resp = call_admin("/admin/reload")
    return jsonify({
        "ok": True,
        "activeEventId": ev["id"],
        "nameEn": ev["nameEn"],
        "ts": str(dated["ts"]),
        "region": region,
        "status": dated.get("status"),
        "crisisV2Season": ev.get("crisisV2Season"),
        "reloadStatus": st,
        "reloadResp": resp,
    })


@app.route("/api/event_banner/<event_id>")
def api_event_banner(event_id):
    ev = next((x for x in load_event_catalog() if x["id"] == event_id), None)
    if not ev:
        return Response("Not found", status=404)
    BANNER_CACHE_DIR.mkdir(parents=True, exist_ok=True)
    safe_id = "".join(ch for ch in event_id if ch.isalnum() or ch in ("_", "-"))
    for ext, mime in ((".png", "image/png"), (".jpg", "image/jpeg"), (".webp", "image/webp")):
        p = BANNER_CACHE_DIR / (safe_id + ext)
        if p.is_file() and p.stat().st_size > 2000:
            return Response(p.read_bytes(), mimetype=mime, headers={"Cache-Control": "public, max-age=86400"})

    # Direct exact PRTS file if specified in event_catalog.json
    url = None
    if ev.get("prtsFile"):
        try:
            fq = urllib.parse.quote("File:" + ev["prtsFile"])
            info = _http_get_json(f"https://prts.wiki/api.php?action=query&titles={fq}&prop=imageinfo&iiprop=url&format=json")
            for p in info.get("query", {}).get("pages", {}).values():
                ii = p.get("imageinfo") or []
                if ii and ii[0].get("url"):
                    url = ii[0]["url"]
                    break
        except Exception:
            pass
    # Fetch from arknights.wiki.gg, fallback to prts.wiki
    if not url:
        url = _pick_wiki_banner_url(ev.get("wikiTitle")) or _pick_prts_banner_url(ev.get("nameCn"))
    if url:
        try:
            data, ctype = _http_get_bytes(url)
            if len(data) > 2000:
                ext = ".jpg" if "jpeg" in ctype or url.lower().endswith((".jpg", ".jpeg")) else (".webp" if "webp" in ctype or url.lower().endswith(".webp") else ".png")
                (BANNER_CACHE_DIR / (safe_id + ext)).write_bytes(data)
                return Response(data, mimetype=ctype, headers={"Cache-Control": "public, max-age=86400"})
        except Exception:
            pass
    return _svg_fallback_banner(ev)


STORY_BANNER_OVERRIDES = {
    "story_EP00_01": "https://arknights.wiki.gg/images/Prologue_banner.png",
    "story_EP02": "https://arknights.wiki.gg/images/Episode_02_banner.png",
    "story_EP03": "https://arknights.wiki.gg/images/Episode_03_banner.png",
    "story_EP04": "https://arknights.wiki.gg/images/Episode_04_banner.png",
}


@app.route("/api/story_banner/<slug>")
def api_story_banner(slug):
    event_id = (request.args.get("eventId") or "").strip()
    if event_id:
        ev = next((x for x in load_event_catalog() if x["id"] == event_id), None)
        if ev:
            return api_event_banner(event_id)
    title = (request.args.get("title") or "").strip()
    cn = (request.args.get("cn") or "").strip()
    code = (request.args.get("code") or slug).strip()
    cat = (request.args.get("cat") or "story").strip()
    BANNER_CACHE_DIR.mkdir(parents=True, exist_ok=True)
    safe_slug = "story_" + "".join(ch for ch in slug if ch.isalnum() or ch in ("_", "-"))[:60]
    for ext, mime in ((".png", "image/png"), (".jpg", "image/jpeg"), (".webp", "image/webp")):
        p = BANNER_CACHE_DIR / (safe_slug + ext)
        if p.is_file() and p.stat().st_size > 2000:
            return Response(p.read_bytes(), mimetype=mime, headers={"Cache-Control": "public, max-age=86400"})
    url = STORY_BANNER_OVERRIDES.get(safe_slug) or _pick_wiki_banner_url(title) or _pick_prts_banner_url(cn)
    if url:
        try:
            data, ctype = _http_get_bytes(url)
            if len(data) > 2000:
                ext = ".jpg" if "jpeg" in ctype or url.lower().endswith((".jpg", ".jpeg")) else (".webp" if "webp" in ctype or url.lower().endswith(".webp") else ".png")
                (BANNER_CACHE_DIR / (safe_slug + ext)).write_bytes(data)
                return Response(data, mimetype=ctype, headers={"Cache-Control": "public, max-age=86400"})
        except Exception:
            pass
    return _svg_fallback_banner({
        "id": code,
        "nameEn": title or slug,
        "nameCn": cn,
        "category": cat.lower(),
        "dateRange": "",
    })


@app.route("/account/<path:filename>")
def account_pages(filename):
    if filename in ("login.html", "register.html", "user-center.html"):
        return send_from_directory(str(SERVER_DIR), filename)
    return "Not found", 404


@app.route("/")
def index():
    if not PANEL_HTML.is_file():
        return Response(f"panel.html not found at {PANEL_HTML}", status=404, mimetype="text/plain; charset=utf-8")
    return Response(PANEL_HTML.read_text(encoding="utf-8"), mimetype="text/html; charset=utf-8", headers={"Cache-Control": "no-cache"})


app.register_blueprint(home_routes({"server": SERVER_LOG, "proxy": PROXY_LOG, "tunnel": TUNNEL_LOG},
                                   read_cfg, port_open, running_programs, read_launcher_clients,
                                   lambda: load_event_catalog(), ROOT))


if __name__ == "__main__":
    app.run(host="127.0.0.1", port=PANEL_PORT, debug=False, threaded=True)
