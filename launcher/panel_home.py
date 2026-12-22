"""The GM panel's Home helpers: health check, "What went wrong" in plain words, and invite QR codes."""

import pathlib
import re
import shutil

from flask import Blueprint, jsonify, request

import qr

# ───────────────────────── hiding private things ─────────────────────────

_SCRUB = [
    (re.compile(r"[\w.+-]+@[\w-]+(?:\.[\w-]+)+"), "[e-mail]"),
    (re.compile(r"(?i)((?:[\w-]*token|secret|password|passwd|pwd|pin|gmkey|authorization|cookie|code|key)[\"']?\s*[:=]\s*[\"']?)"
                r"(?:bearer\s+)?[^\s\"'&,}\]]+"), r"\1[hidden]"),
    (re.compile(r"/join/[^\s\"']+"), "/join/[hidden]"),
    (re.compile(r"[\w-]+\.trycloudflare\.com"), "[tunnel address]"),
    (re.compile(r"\b(?=[\w+/=-]*\d)(?=[\w+/=-]*[A-Za-z])[A-Za-z0-9+/=_-]{24,}"), "[code]"),
    (re.compile(r"\b(?!127\.0\.0\.1\b)(?:\d{1,3}\.){3}\d{1,3}\b"), "[address]"),
    (re.compile(r"(?<![\d.])(?!127\.0\.0\.1)\d{5,}"), "[number]"),
    (re.compile(r"(?i)([A-Z]:[\\/]+Users[\\/]+)[^\\/\s\"']+"), r"\1[you]"),
]


def scrub(text):
    """Takes e-mails, keys, codes, addresses and long numbers out of anything shown on the page."""
    for pattern, put in _SCRUB:
        text = pattern.sub(put, text)
    return text


# ───────────────────────── log lines in plain words ─────────────────────────

# (which log, pattern, how bad, what happened, what to do)
PROBLEMS = [
    ("server", r"Port \d+ (?:was|is) already in use|Address already in use|BindException", "bad",
     "Another program is using a port the server needs.", "Close other copies of the server, then close and open LocalArknights again."),
    ("server", r"Communications link failure|CannotGetJdbcConnection|Access denied for user", "bad",
     "The server cannot reach its database.", "Close and open LocalArknights again."),
    ("server", r"OutOfMemoryError", "bad", "The server ran out of memory.", "Restart it from the launcher."),
    ("server", r"Save backup failed|No space left|not enough space", "bad",
     "A save backup could not be written.", "Make room on the disk. Nothing was changed."),
    ("server", r"未实现的游戏", "warn", "The game asked for something this server cannot answer yet.",
     "If a screen looked empty or stuck, this is why. Tell the person who updates the server."),
    ("server", r"404 未匹配路由", "info", "Something asked for a page the server does not have.", "Usually harmless."),
    ("server", r"wrong PIN", "info", "Someone typed a wrong PIN.", "If they forgot it, set a new one: Players, Sign-in."),
    ("server", r"too many wrong PINs", "warn", "A player is locked out for 10 minutes.", "Wait, or set a new PIN: Players, Sign-in."),
    ("server", r"\[admin-guard\] refused", "info", "Someone outside this PC tried to open a GM page.", "It was blocked. Nothing to do."),
    ("server", r"cannot read event_catalog|\[event\].*(?:fail|cannot)", "warn", "The event list could not be read.",
     "Update the server files again."),
    ("server", r"\[pictures\]", "info", "Some pictures could not be downloaded.", "They load later when you are online."),
    ("server", r" (?:ERROR|FATAL) |Exception:", "warn", "The server hit an error.",
     "If something in the game did not work, this is the likely reason."),
    ("proxy", r"(?i)client does not trust|certificate unknown|TLS handshake failed", "warn",
     "A device does not trust the server's certificate.", "Install the certificate on that device again."),
    ("proxy", r"(?i)address already in use|error while attempting to bind", "bad",
     "The local proxy could not start: its port is taken.", "Close other copies, then close and open LocalArknights again."),
    ("proxy", r"(?i)Traceback|Addon error", "warn", "The local proxy hit an error.",
     "If the game cannot connect, restart from the launcher."),
    ("tunnel", r"(?i)\bERR\b.*(?:connection|register|dial)", "warn", "The friends tunnel lost its connection.",
     "It retries by itself. If friends cannot join, restart the launcher."),
]
_PROBLEMS = [(src, re.compile(rx), level, title, help_) for src, rx, level, title, help_ in PROBLEMS]
_WHEN = re.compile(r"(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)|\[(\d\d:\d\d:\d\d)")


def read_tail(path, lines):
    try:
        with open(path, "rb") as f:
            f.seek(0, 2)
            f.seek(max(0, f.tell() - 400_000))
            return f.read().decode("utf-8", errors="replace").splitlines()[-lines:]
    except OSError:
        return []


def problems(logs, lines=3000):
    """logs: {"server": path, ...}. One row per kind of problem, the worst first."""
    found = {}
    for source, path in logs.items():
        for line in read_tail(path, lines):
            for i, (src, pattern, level, title, help_) in enumerate(_PROBLEMS):
                if src != source or not pattern.search(line):
                    continue
                row = found.setdefault(i, {"level": level, "title": title, "help": help_, "count": 0})
                row["count"] += 1
                when = _WHEN.search(line)
                if when:
                    row["last"] = when.group(1) or when.group(2)
                row["line"] = scrub(line.strip())[:300]
                break
    order = {"bad": 0, "warn": 1, "info": 2}
    return sorted(found.values(), key=lambda r: (order[r["level"]], -r["count"]))


# ───────────────────────── routes ─────────────────────────


def home_routes(logs, read_cfg, port_open, running_programs, read_clients, load_events, root):
    bp = Blueprint("home", __name__)

    @bp.route("/api/health")
    def health():
        checks = []

        def add(ident, name, state, text, fix=None):
            checks.append({"id": ident, "name": name, "state": state, "text": text, "fix": fix})

        try:
            cfg = read_cfg()
        except Exception:
            add("settings", "Settings file", "bad", "config.json cannot be read. Run Setup again.")
            return jsonify({"checks": checks})
        server = cfg.get("server", {})
        programs = running_programs()
        db = port_open(int(cfg.get("database", {}).get("port", 3306)))
        add("database", "MySQL database", "ok" if db else "bad", "Running." if db else "Off. Open LocalArknights and wait for Ready.")
        up = port_open(int(server.get("http", 10029)))
        add("server", "Game server", "ok" if up else "bad", "Running." if up else "Off. Open LocalArknights and wait for Ready.")
        linked = "windows-redirector.exe" in programs
        playing = "arknights.exe" in programs
        add("proxy", "Local proxy", "bad" if playing and not linked else "ok",
            "Running." if linked else "The game is open without it. Close the game and press PLAY in LocalArknights." if playing
            else "Starts when you press PLAY.")
        clients = read_clients()
        has_game = clients["cnExists"] or clients["enExists"]
        add("game", "Game on this PC", "ok" if has_game else "warn",
            "Found." if has_game else "Not found. Open the launcher and pick your Arknights folder.")
        timer = cfg.get("timer", {})
        ts = str(timer.get("set_server_time", "-1"))
        if ts == "-1":
            add("clock", "Server time", "ok", "Real time.")
        else:
            events = load_events()
            event = next((e for e in events if e.get("id") == timer.get("event_id")), None) or next(
                (e for e in events if str(e.get("ts")) == ts), None)
            if event:
                add("clock", "Server time", "ok", f"Set for the event: {event.get('nameEn', event['id'])}.")
            else:
                add("clock", "Server time", "warn", "Set to a date by hand. Daily things may look odd.", "clock")
        if not server.get("storyAtlasUnlock", True):
            add("story", "Story operators", "warn", "Clearing stories gives no operators right now.", "story")
        free = shutil.disk_usage(root).free / 1e9
        add("disk", "Free disk space", "ok" if free >= 5 else "warn",
            f"{free:.0f} GB free." if free >= 5 else f"Only {free:.1f} GB free. Make room for backups.")
        bad = [p for p in problems(logs, 600) if p["level"] != "info"]
        add("log", "Recent problems", "warn" if bad else "ok",
            f"{len(bad)} kind(s) of problem in the recent log." if bad else "Nothing wrong in the recent log.",
            "problems" if bad else None)
        return jsonify({"checks": checks})

    @bp.route("/api/problems")
    def what_went_wrong():
        return jsonify({"problems": problems(logs)})

    @bp.route("/api/qr", methods=["POST"])
    def qr_code():
        # the text comes in the body: an invite link must not end up in a request log
        text = str((request.get_json(force=True, silent=True) or {}).get("text", ""))
        try:
            if not text:
                raise ValueError("nothing to draw")
            return jsonify({"rows": qr.matrix(text)})
        except ValueError as e:
            return jsonify({"error": str(e)}), 400

    return bp


# ───────────────────────── only this PC's own page ─────────────────────────


def foreign_request(req):
    """True for a request some other web site made the browser send: the panel adds the GM key, so those are refused."""
    host = (req.host or "").rsplit(":", 1)[0]
    if host not in ("127.0.0.1", "localhost"):
        return True
    origin = req.headers.get("Origin")
    if origin and not re.match(r"^http://(127\.0\.0\.1|localhost)(:\d+)?$", origin):
        return True
    return req.headers.get("Sec-Fetch-Site") == "cross-site" and pathlib.PurePosixPath(req.path).parts[1:2] in (("admin",), ("api",))
