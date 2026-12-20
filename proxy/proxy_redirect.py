"""
LocalArknights traffic redirector for mitmproxy (CN + Global/EN, Windows / Android / iOS).

Sends the game's login/game API requests to a LocalArknights server and lets everything else
(official asset CDNs, YoStar's signed network config) pass through untouched.

Target server: runtime/proxy_target.txt (one line), or env LARK_TARGET:
    http://127.0.0.1:10029         host mode: your own server on this PC (default)
    https://ak.example.com         join mode: a friend's server through their Cloudflare tunnel
"""

import ipaddress
import os
import pathlib
from urllib.parse import urlsplit

from mitmproxy import ctx, http

ROOT = pathlib.Path(__file__).resolve().parent.parent
TARGET_FILE = ROOT / "runtime" / "proxy_target.txt"
DEFAULT_TARGET = "http://127.0.0.1:10029"

# Domains that must NOT be redirected (official asset CDN & marketing websites)
BYPASS_HOSTS = {
    "ak.hypergryph.com",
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
    "ak-webview.hypergryph.com",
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


def should_redirect(host: str) -> bool:
    h = host.lower().strip()
    if not h or h in ("127.0.0.1", "localhost"):
        return False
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


class LocalArknightsRedirector:
    def __init__(self):
        self.scheme, self.host, self.port = load_target()

    def running(self):
        ctx.log.info(f"[LocalArknights] game traffic -> {self.scheme}://{self.host}:{self.port}")

    def request(self, flow: http.HTTPFlow) -> None:
        orig_host = flow.request.pretty_host

        if should_redirect(orig_host):
            orig_url = flow.request.pretty_url
            flow.request.scheme = self.scheme
            flow.request.host = self.host
            flow.request.port = self.port
            # The server tells Global from CN by the original host (it looks for "global").
            # X-Lark-Host survives Cloudflare; X-Forwarded-Host is kept for older servers.
            flow.request.headers["X-Lark-Host"] = orig_host
            flow.request.headers["X-Forwarded-Host"] = orig_host
            default_port = (self.scheme == "https" and self.port == 443) or (self.scheme == "http" and self.port == 80)
            flow.request.headers["Host"] = self.host if default_port else f"{self.host}:{self.port}"
            ctx.log.info(f"[LocalArknights] {flow.request.method} {orig_url} -> {self.scheme}://{self.host}:{self.port}{flow.request.path}")
            return

        # Nobody going through this proxy may reach this PC's own services (server :10029,
        # GM panel :10030, MySQL, ...) or the LAN directly. The game never needs that.
        if is_this_pc_or_lan(orig_host):
            ctx.log.warn(f"[LocalArknights] blocked direct request to {flow.request.pretty_url}")
            flow.response = http.Response.make(403, b"blocked by LocalArknights proxy", {"Content-Type": "text/plain"})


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
