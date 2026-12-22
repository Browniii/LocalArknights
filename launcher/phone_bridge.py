"""
Writes the safe settings of the phone bridge: runtime/sing-box/config.safe.json

It reads your own runtime/sing-box/config.json (port, path, ID) and never changes it. The new settings let the
bridge open game addresses only, and give every player their own ID (runtime/sing-box/phone_ids.json).
A removed player's ID is left out. The launcher runs this each time before it starts the bridge.

    python phone_bridge.py [--dir <sing-box folder>] [--config <server config.json>]
"""
import argparse
import json
import os
import pathlib
import sys
import urllib.request
import uuid

ROOT = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "proxy"))
import phone_guard  # noqa: E402  (one list of game addresses for the bridge and the proxy)


def players(server):
    """The accounts on this server: [{uid, nick, removed}]."""
    req = urllib.request.Request("http://127.0.0.1:%s/admin/invite" % server["http"],
                                 headers={"GMKey": server["GMKey"]})
    with urllib.request.urlopen(req, timeout=15) as r:
        got = json.load(r)
    if got.get("code") != 200:
        raise OSError("the server refused the player list: %s" % got.get("msg"))
    return got["players"]


def give_ids(ids, who):
    """Keeps every player's ID from the last run and makes one for a new player."""
    for p in who:
        one = ids.setdefault(str(p["uid"]), {"id": str(uuid.uuid4())})
        one["name"] = p.get("nick") or ""
        one["removed"] = bool(p.get("removed"))
    return ids


def build(old, ids, public):
    vless = next(i for i in old["inbounds"] if i.get("type") == "vless")
    mitm = next((o for o in old.get("outbounds", []) if o.get("type") == "http"),
                {"server": "127.0.0.2", "server_port": 8080})
    inbound = {k: v for k, v in vless.items() if not k.startswith("sniff")}
    inbound["listen"] = "127.0.0.1"     # only the tunnel on this PC may reach it
    inbound["users"] = [dict(u, name=u.get("name") or "host") for u in vless["users"]] + [
        {"name": "player-" + uid, "uuid": p["id"]} for uid, p in ids.items() if not p.get("removed")]

    ports = list(phone_guard.GAME_PORTS)
    # No "sniff": rules match only the name the phone asks to open. A number address matches nothing, so nobody can
    # send a game name along and then open another place, this PC or the home network.
    rules = [
        {"network": "udp", "action": "reject"},
        {"domain": list(phone_guard.FILE_DOMAINS), "domain_suffix": list(phone_guard.FILE_SUFFIXES),
         "port": ports, "action": "route", "outbound": "direct"},
    ]
    if public:
        rules.append({"domain": [public[0]], "port": [public[1]], "action": "route", "outbound": "direct"})
    rules += [
        {"domain": list(phone_guard.GAME_DOMAINS), "domain_suffix": list(phone_guard.GAME_SUFFIXES),
         "port": ports, "action": "route", "outbound": "mitmproxy-out"},
        {"network": ["tcp", "udp"], "action": "reject"},        # everything else
    ]
    return {
        "log": old.get("log", {"level": "info"}),
        "dns": {"servers": [{"type": "local", "tag": "local"}]},
        "inbounds": [inbound],
        "outbounds": [
            {"type": "http", "tag": "mitmproxy-out", "server": mitm["server"], "server_port": mitm["server_port"]},
            {"type": "direct", "tag": "direct"},
        ],
        "route": {"rules": rules, "final": "mitmproxy-out", "default_domain_resolver": "local"},
    }


def save(path, data):
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(data, indent=2, ensure_ascii=False), encoding="utf-8")
    os.replace(tmp, path)


def main():
    ap = argparse.ArgumentParser(description="make the safe phone bridge settings")
    ap.add_argument("--dir", type=pathlib.Path, default=ROOT / "runtime" / "sing-box")
    ap.add_argument("--config", type=pathlib.Path, default=phone_guard.CONFIG)
    a = ap.parse_args()
    safe, ids_file = a.dir / "config.safe.json", a.dir / "phone_ids.json"
    try:
        safe.unlink(missing_ok=True)        # a failure must not leave an old list of IDs in use
        old = json.loads((a.dir / "config.json").read_text(encoding="utf-8"))
        server = json.loads(a.config.read_text(encoding="utf-8"))["server"]
        ids = json.loads(ids_file.read_text(encoding="utf-8")) if ids_file.is_file() else {}
        ids = give_ids(ids, players(server))
        phone_guard.CONFIG = a.config
        public = phone_guard.public_server()
        save(ids_file, ids)
        save(safe, build(old, ids, public))
    except (OSError, ValueError, KeyError, StopIteration) as e:
        print("Phone bridge settings not made: %r" % e)
        return 1
    print("Phone bridge: game addresses only, %d player IDs in %s"
          % (sum(not p["removed"] for p in ids.values()), ids_file))
    if not public:
        print("Note: the China game on a phone needs your public address. Turn on \"Let friends join\".")
    return 0


if __name__ == "__main__":
    sys.exit(main())
