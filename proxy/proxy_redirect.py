"""
LocalArknights traffic redirector for mitmproxy (CN + Global/EN, Windows / Android / iOS).

Sends the game's login/game API requests to a LocalArknights server and lets everything else
(official asset CDNs, YoStar's signed network config) pass through untouched.

Target server: runtime/proxy_target.txt (one line), or env LARK_TARGET:
    http://127.0.0.1:10029         host mode: your own server on this PC (default)
    https://ak.example.com         join mode: a friend's server through their Cloudflare tunnel
"""

import ipaddress
import asyncio
import json
import re
import os
import pathlib
import secrets
import urllib.request
from urllib.parse import urlsplit

from mitmproxy import ctx, http

ROOT = pathlib.Path(__file__).resolve().parent.parent
TARGET_FILE = ROOT / "runtime" / "proxy_target.txt"
DEFAULT_TARGET = "http://127.0.0.1:10029"

# Domains that must NOT be redirected (official asset CDN & marketing websites)
BYPASS_HOSTS = {
    "ak.hypergryph.com",
    "ak-webview.hypergryph.com",
    "www.hypergryph.com",
    "hypergryph.com",
}

BYPASS_SUFFIXES = (
    ".hycdn.cn",
    "hycdn.cn",
)

# Game API domains to redirect
REDIRECT_EXACT_HOSTS = {
    # CN (Hypergryph)
    "ak-conf.hypergryph.com",
    "ak-gs-gf.hypergryph.com",
    "ak-gs-b.hypergryph.com",
    "ak-as.hypergryph.com",
    "ak-fs.hypergryph.com",
    "ak-log.hypergryph.com",
    "as.hypergryph.com",
    "gs.hypergryph.com",
    "u8.hypergryph.com",
    "launcher.hypergryph.com",
    "passport.hypergryph.com",
    "user.hypergryph.com",
    "game-config.hypergryph.com",
    "log-upload.hypergryph.com",
    "analytics.hypergryph.com",
    "zonai.skland.com",
    # Global / EN (YoStar) game + login domains, Android and Windows.
    # ak-conf.arknights.global is deliberately NOT here: its network_config is RSA-signed by
    # YoStar and already points at the hosts below, so passing it through untouched is what
    # lets the EN client accept it. Assets stay on ark-us-static-online.yo-star.com (direct).
    "gs.arknights.global",
    "as.arknights.global",
    "passport.arknights.global",
    "en-sdk-api.yostarplat.com",
}

# Hosts that always go to the official servers, even if a rule above would match.
GLOBAL_PASSTHROUGH = {
    "ak-conf.arknights.global",
    "ak-webview.arknights.global",
    "ark-us-static-online.yo-star.com",
}

# Path-selective webview overrides: keep official bulletins & CN's /gacha React shell
# untouched while routing pull-history APIs (and Global's empty /gacha shell) to LocalArknights.
WEBVIEW_REDIRECT_PREFIXES = {
    "ak-webview.hypergryph.com": (
        "/lark/",
        "/api/gacha/",
        "/api/gacha",
        "/analytics/collect",
        "/page/communication-channel",
        "/sub-server/communication-channel/",
        "/sub-server/communication-channel",
        "/loongling/",
    ),
    "ak-webview.arknights.global": (
        "/gacha",
        "/lark/",
        "/api/gacha/",
        "/api/gacha",
        "/analytics/collect",
        "/page/communication-channel",
        "/sub-server/communication-channel/",
        "/sub-server/communication-channel",
        "/loongling/",
    ),
}


# Notices made by LocalArknights have ids starting 90/91 (see Notices.java); official ids are shorter.
OWN_BULLETIN = re.compile(r"^/api/game/bulletin/9[01]\d{7}/?$")


def load_target():
    raw = os.environ.get("LARK_TARGET", "").strip()
    if not raw and TARGET_FILE.is_file():
        raw = TARGET_FILE.read_text(encoding="utf-8").strip()
    raw = raw or DEFAULT_TARGET
    if "://" not in raw:
        raw = "https://" + raw
    u = urlsplit(raw)
    scheme = u.scheme or "https"
    port = u.port or (443 if scheme == "https" else 80)
    return scheme, u.hostname, port


def is_webview_redirect(host: str, path: str = "") -> bool:
    h = host.lower().strip()
    prefixes = WEBVIEW_REDIRECT_PREFIXES.get(h)
    if not prefixes or not path:
        return False
    clean_path = path.split("?", 1)[0]
    if OWN_BULLETIN.match(clean_path):
        return True
    for prefix in prefixes:
        if prefix.endswith("/"):
            if clean_path.startswith(prefix):
                return True
        else:
            if clean_path == prefix or clean_path.startswith(prefix + "/"):
                return True
    return False


def should_redirect(host: str, path: str = "") -> bool:
    h = host.lower().strip()
    if not h or h in ("127.0.0.1", "localhost"):
        return False
    if is_webview_redirect(h, path):
        return True
    if h in BYPASS_HOSTS or h in GLOBAL_PASSTHROUGH or h.endswith(BYPASS_SUFFIXES):
        return False
    if h in REDIRECT_EXACT_HOSTS:
        return True
    # Catch any other Hypergryph CN API subdomain (e.g. *-ak*.hypergryph.com)
    if h.endswith(".hypergryph.com"):
        return True
    return False


def is_this_pc_or_lan(host: str) -> bool:
    """Requests a phone/friend sends through the proxy straight at this PC or the LAN."""
    h = host.lower().strip().strip("[]")
    if h in ("localhost",) or h.endswith(".localhost"):
        return True
    try:
        ip = ipaddress.ip_address(h)
    except ValueError:
        return False
    return ip.is_loopback or ip.is_private or ip.is_link_local or ip.is_unspecified


BULLETIN_HOSTS = {
    "ak-webview.hypergryph.com",
    "ak-webview.arknights.global",
}

# Permanent client system notices (CN Windows/Android & Global/EN)
PERMANENT_BULLETIN_CIDS = {
    "5686",  # PC端一键截图功能使用声明
    "2087",  # 生息演算使用声明
    "2037",  # 个人信息保护双清单查询指引
    "7758",  # 《明日方舟》未成年护航指引
    "7738",  # 《明日方舟》公平运营申明
    "8316",  # Official Statement on Reclamation Algorithm (EN)
    "4901",  # Official Statement on Fair Play (EN)
}

PERMANENT_BULLETIN_KEYWORDS = (
    "使用声明",
    "公平运营",
    "个人信息保护",
    "未成年护航",
    "official statement",
    "fair play",
    "privacy",
)

TEMP_BULLETIN_KEYWORDS = (
    "制作组通讯",
    "维护",
    "更新",
    "dev news",
    "maintenance",
    "patch",
)


def is_bulletin_list_request(host: str, path: str = "") -> bool:
    h = (host or "").lower().strip()
    if h not in BULLETIN_HOSTS or not path:
        return False
    clean_path = path.split("?", 1)[0].rstrip("/")
    return clean_path == "/api/game/bulletinList"


def is_permanent_bulletin(item: dict) -> bool:
    if not isinstance(item, dict):
        return False
    if item.get("category") != 2:
        return False
    cid = str(item.get("cid", "")).strip()
    if cid in PERMANENT_BULLETIN_CIDS:
        return True
    title = str(item.get("title", "")).replace("\\n", " ").replace("\n", " ").lower()
    if any(bad in title for bad in TEMP_BULLETIN_KEYWORDS):
        return False
    return any(kw in title for kw in PERMANENT_BULLETIN_KEYWORDS)


def filter_bulletin_list_payload(raw_bytes: bytes) -> bytes | None:
    try:
        payload = json.loads(raw_bytes.decode("utf-8"))
    except Exception:
        return None
    data = payload.get("data") if isinstance(payload, dict) else None
    if not isinstance(data, dict) or not isinstance(data.get("list"), list):
        return None
    data["list"] = [item for item in data["list"] if is_permanent_bulletin(item)]
    if isinstance(data.get("popup"), dict):
        data["popup"]["popupList"] = []
        data["popup"]["defaultPopup"] = None
    return json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")


def merge_bulletins(official: bytes, ours: bytes) -> bytes:
    """Put the server's own notices in front of the official list. Any surprise keeps the official one."""
    try:
        payload = json.loads(official.decode("utf-8"))
        add = json.loads(ours.decode("utf-8"))["data"]
        data = payload["data"]
        data["list"] = add["list"] + data["list"]
        popup = data.setdefault("popup", {"popupList": [], "defaultPopup": None})
        popup["popupList"] = add["popup"]["popupList"] + (popup.get("popupList") or [])
    except (ValueError, KeyError, TypeError):
        return official
    return json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")


def without_query(url: str) -> str:
    """Addresses for the log: the part after "?" can hold a player's login token."""
    return url.split("?", 1)[0]


HERE_FILE = pathlib.Path(os.environ.get("LARK_HERE_FILE") or ROOT / "runtime" / "here_mark.txt")


class LocalArknightsRedirector:
    def __init__(self):
        self.scheme, self.host, self.port = load_target()
        self.here = None

    def running(self):
        # A word only this proxy and the server on this PC know. It marks requests of a game that runs on this
        # PC itself, so the server can tell the host from friends, whose requests also arrive from this PC.
        # Only the proxy that catches this PC's own game writes it: the one for phones runs beside it and must not replace it.
        local = any(str(m).startswith("local") for m in ctx.options.mode)
        if local and self.host in ("127.0.0.1", "localhost", "::1"):
            self.here = secrets.token_hex(24)
            HERE_FILE.write_text(self.here, encoding="utf-8")
        # mitmdump's own flow lines print full addresses, login tokens included; ours below don't
        ctx.options.update(flow_detail=0)
        ctx.log.info(f"[LocalArknights] game traffic -> {self.scheme}://{self.host}:{self.port}")

    def request(self, flow: http.HTTPFlow) -> None:
        orig_host = flow.request.pretty_host
        req_path = flow.request.path or ""

        if is_bulletin_list_request(orig_host, req_path):
            # Force fresh 200 JSON from upstream so response() can filter out non-permanent notices
            flow.request.headers.pop("If-None-Match", None)
            flow.request.headers.pop("If-Modified-Since", None)
            flow.metadata["lark_filter_bulletin"] = True
            flow.metadata["lark_bulletin_host"] = orig_host

        if should_redirect(orig_host, req_path):
            orig_url = without_query(flow.request.pretty_url)
            if is_webview_redirect(orig_host, req_path):
                # Prevent Chromium WebView from serving stale 304 cached official error/history responses
                flow.request.headers.pop("If-None-Match", None)
                flow.request.headers.pop("If-Modified-Since", None)
            flow.request.scheme = self.scheme
            flow.request.host = self.host
            flow.request.port = self.port
            # The server tells Global from CN by the original host (it looks for "global").
            # X-Lark-Host survives Cloudflare; X-Forwarded-Host is kept for older servers.
            flow.request.headers["X-Lark-Host"] = orig_host
            flow.request.headers.pop("X-Lark-Here", None)       # nobody can bring their own
            mode = getattr(flow.client_conn, "proxy_mode", None)
            if self.here and mode is not None and mode.type_name == "local":
                flow.request.headers["X-Lark-Here"] = self.here
            flow.request.headers["X-Forwarded-Host"] = orig_host
            default_port = (self.scheme == "https" and self.port == 443) or (self.scheme == "http" and self.port == 80)
            flow.request.headers["Host"] = self.host if default_port else f"{self.host}:{self.port}"
            ctx.log.info(f"[LocalArknights] {flow.request.method} {orig_url} -> {self.scheme}://{self.host}:{self.port}{without_query(flow.request.path)}")
            return

        # Nobody going through this proxy may reach this PC's own services (server :10029,
        # GM panel :10030, MySQL, ...) or the LAN directly. The game never needs that.
        if is_this_pc_or_lan(orig_host):
            ctx.log.warn(f"[LocalArknights] blocked direct request to {without_query(flow.request.pretty_url)}")
            flow.response = http.Response.make(403, b"blocked by LocalArknights proxy", {"Content-Type": "text/plain"})

    def own_bulletins(self, orig_host: str) -> bytes:
        req = urllib.request.Request(
            f"{self.scheme}://{self.host}:{self.port}/api/game/bulletinList",
            headers={"X-Lark-Host": orig_host, "User-Agent": "LocalArknights-proxy"},
        )
        # no system proxy: that is this proxy
        with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(req, timeout=5) as r:
            return r.read()

    async def response(self, flow: http.HTTPFlow) -> None:
        if not flow.metadata.get("lark_filter_bulletin") or flow.response is None:
            return
        if flow.response.status_code != 200 or not flow.response.content:
            return
        filtered = filter_bulletin_list_payload(flow.response.content)
        if filtered is not None:
            try:
                ours = await asyncio.to_thread(self.own_bulletins, flow.metadata["lark_bulletin_host"])
                filtered = merge_bulletins(filtered, ours)
            except OSError as e:
                ctx.log.warn(f"[LocalArknights] server notices not added: {e}")
            flow.response.content = filtered
            flow.response.headers.pop("ETag", None)
            flow.response.headers.pop("Last-Modified", None)
            flow.response.headers["Cache-Control"] = "no-store"
            ctx.log.info(f"[LocalArknights] filtered {without_query(flow.request.pretty_url)} to permanent client notices only")


class RawTcpOff:
    """The EN Windows client's U8 SDK writes the HTTP request line ("POST /u8/user/v1/getToken
    HTTP/1.1") as its own TLS record, with no line break yet. mitmproxy's raw-TCP guess
    (next_layer.py: find(" ") > find("\\n") with find("\\n") == -1) then calls it "not HTTP" and
    forwards it untouched to the official server, which answers 400 ("Verification system
    service failed"). Everything the game speaks is HTTP, so turn the guess off."""

    def running(self):
        if ctx.options.rawtcp:
            ctx.options.update(rawtcp=False)
            ctx.log.info("[LocalArknights] rawtcp off: decrypted connections are always parsed as HTTP")


addons = [RawTcpOff(), LocalArknightsRedirector()]
