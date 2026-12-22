"""
What friends' phones may reach through this PC, and the proxy's side of that rule.

The phone bridge (sing-box, settings made by launcher/phone_bridge.py) only opens game addresses. Inside such a
tunnel a client could still ask mitmproxy for another website, so this refuses that too.
Load it BEFORE proxy_redirect.py, so it sees the address the client really asked for.
Only requests from this PC itself (the bridge) are checked: phones on the home Wi-Fi keep their normal internet.
"""
import ipaddress
import json
import os
import pathlib
from urllib.parse import urlsplit

from mitmproxy import http

CONFIG = pathlib.Path(os.environ.get("LARK_CONFIG")
                      or pathlib.Path(__file__).resolve().parent.parent / "LocalArknights_rootlocation" / "config.json")

# game addresses that go through the proxy
GAME_DOMAINS = (
    "mitm.it",                      # the certificate page
    "hypergryph.com",
    "zonai.skland.com",
    "ak-conf.arknights.global",
    "ak-webview.arknights.global",
    "gs.arknights.global",
    "as.arknights.global",
    "passport.arknights.global",
    "en-sdk-api.yostarplat.com",
)
GAME_SUFFIXES = (".hypergryph.com",)
# game files, straight from the official download servers
FILE_DOMAINS = ("hycdn.cn", "ark-us-static-online.yo-star.com")
FILE_SUFFIXES = (".hycdn.cn",)
GAME_PORTS = (80, 443, 8443, 9443)


def public_server():
    """(host, port) of this server's public address, which the China game talks to. None if it has none."""
    try:
        u = urlsplit(json.loads(CONFIG.read_text(encoding="utf-8"))["server"]["url"])
        host = (u.hostname or "").lower()
        port = u.port or (443 if u.scheme == "https" else 80)
    except (OSError, ValueError, KeyError, TypeError):
        return None
    if "." not in host or host.endswith(".localhost"):
        return None
    try:
        ipaddress.ip_address(host)
        return None                 # a bare number address is never opened: it could be this PC or the home network
    except ValueError:
        return host, port


def allowed(host, port):
    h = host.lower()
    if port in GAME_PORTS and (h in GAME_DOMAINS or h.endswith(GAME_SUFFIXES)
                               or h in FILE_DOMAINS or h.endswith(FILE_SUFFIXES)):
        return True
    return (h, port) == public_server()


def from_bridge(flow):
    if flow.client_conn.proxy_mode.type_name != "regular":
        return False
    peer = ipaddress.ip_address(flow.client_conn.peername[0])
    return (getattr(peer, "ipv4_mapped", None) or peer).is_loopback


class PhoneGuard:
    def http_connect(self, flow: http.HTTPFlow):
        self.check(flow)

    def request(self, flow: http.HTTPFlow):
        self.check(flow)

    def check(self, flow):
        if flow.response is None and from_bridge(flow) and not allowed(flow.request.host, flow.request.port):
            flow.response = http.Response.make(403, b"not a game address", {"Content-Type": "text/plain"})


addons = [PhoneGuard()]
