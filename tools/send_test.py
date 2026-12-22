"""
Can this server send files to the real CN game? One start of the game answers it.

    python tools/send_test.py [--runtime path] [--jar path]      the real game
    python tools/send_test.py --rehearse ...                     a pretend game instead, nothing is opened

It starts a separate test server with a copy of the saves, lets the game run its own normal update from it, and
reads the answer from what the game asks for next. Two things are offered:
  1. one small, unchanged file from an old official version, which today's game no longer has;
  2. today's official file index with 16 unused bytes added at the end. Old events need an index that names their files,
     so this shows whether the game takes an index that is not byte for byte the official one.
If the game refuses 2, the index is protected: stop there. Nothing in the game folder is edited from outside.
The next normal PLAY offers the official version again and the game fetches the official index by itself.
"""
import argparse
import ctypes
import hashlib
import io
import json
import os
import pathlib
import re
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
import zipfile

from test_client import Client

HERE = pathlib.Path(__file__).resolve().parent.parent
CDN = "https://ak.hycdn.cn/assetbundle/official/Windows/assets/"
OLD = "26-06-23-12-11-53_eec0f9"
NAME, SLOT = "send", 5
HTTP = 10091 + 10 * SLOT
NO_WINDOW = 0x08000000
GAME_APPS = "local:Arknights.exe,PlatformProcess.exe,QtWebEngineProcess.exe,msedgewebview2.exe"


def get(url, timeout=60):
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "python"}), timeout=timeout) as r:
        return r.read()


def packed_name(name):
    return re.sub(r"\.[^./]+$", ".dat", name.replace("/", "_").replace("#", "__"))


def running(exe):
    out = subprocess.run(["tasklist", "/FI", f"IMAGENAME eq {exe}", "/FO", "CSV", "/NH"], capture_output=True, creationflags=NO_WINDOW)
    return exe.lower() in out.stdout.decode("mbcs", "ignore").lower()


def game_exe(runtime):
    for line in (runtime.parent / "launcher_settings.ini").read_text("utf-8-sig").splitlines():
        if line.startswith("CN_GAME="):
            return pathlib.Path(line.split("=", 1)[1].strip())
    sys.exit("The CN game's place is not in launcher_settings.ini.")


def make_offer(server, game):
    """Writes the offered version into the test server's own folder. Returns (version, extra entry, index entry)."""
    cfg_file = server / "config.json"
    cfg = json.loads(cfg_file.read_text("utf-8"))
    official = json.loads(get("https://ak-conf.hypergryph.com/config/prod/official/Windows/version"))["resVersion"]
    listing = json.loads(get(CDN + official + "/hot_update_list.json"))
    names = {x["name"] for x in listing["abInfos"]}
    index = next(x for x in listing["abInfos"] if x["name"] == listing["manifestName"])
    offered = official[:-4] + "0001"
    out = server / "assets" / offered / "direct"
    out.mkdir(parents=True, exist_ok=True)

    data = zipfile.ZipFile(io.BytesIO(get(CDN + official + "/" + packed_name(index["name"])))).read(index["name"])
    assert hashlib.md5(data).hexdigest() == index["md5"], "the official index arrived damaged"
    data += bytes(16)
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr(index["name"], data)
    index.update(hash=offered, md5=hashlib.md5(data).hexdigest(), abSize=len(data), totalSize=len(buf.getvalue()))
    (out / packed_name(index["name"])).write_bytes(buf.getvalue())

    # the maker's own old file, unchanged: small, from a finished event, not in today's list
    old = json.loads(get(CDN + OLD + "/hot_update_list.json"))["abInfos"]
    extra = min((x for x in old if x["name"] not in names and "act50side" in x["name"] and x.get("totalSize", 0) > 5000
                 and not x.get("pid")), key=lambda x: x["totalSize"])
    body = get(CDN + OLD + "/" + packed_name(extra["name"]))
    assert hashlib.md5(zipfile.ZipFile(io.BytesIO(body)).read(extra["name"])).hexdigest() == extra["md5"], "the old file arrived damaged"
    (out / packed_name(extra["name"])).write_bytes(body)
    extra = {**{k: v for k, v in extra.items() if k in ("name", "hash", "md5", "totalSize", "abSize", "type")}, "cid": max(x.get("cid", 0) for x in listing["abInfos"]) + 1, "cat": 1}
    listing["abInfos"].append(extra)
    listing["versionId"] = offered
    (out / "hot_update_list.json").write_text(json.dumps(listing, separators=(",", ":")), "utf-8")

    # anything else the game doesn't have yet would be asked for too, under the offered version
    have = set()
    for place in ("PersistentData/Bundles", "StreamingAssets/AB/Windows"):
        f = game.parent / "Arknights_Data" / place / "hot_update_list.json"
        if f.is_file():
            have |= {(x["name"], x["md5"]) for x in json.loads(f.read_text("utf-8"))["abInfos"]}
    missing = [x for x in listing["abInfos"] if (x["name"], x["md5"]) not in have and x not in (extra, index)]
    if missing:
        sys.exit(f"The game is not up to date: {len(missing)} official files are missing. Start it once with PLAY first, then test again.")

    cfg["version"]["Windows"]["resVersion"] = offered
    cfg["assets"]["enableRedirect"] = False
    cfg_file.write_text(json.dumps(cfg, ensure_ascii=False, indent=4), "utf-8")
    return offered, extra, index


def link(owner, runtime):
    """The part that needs the one Yes: catches the game's traffic, opens the game, and ends with the test."""
    runtime = pathlib.Path(runtime)
    test = runtime / "test" / NAME
    env = {**os.environ, "LARK_TARGET": f"http://127.0.0.1:{HTTP}", "LARK_HERE_FILE": str(test / "here_mark.txt"), "PYTHONUNBUFFERED": "1"}
    mitm = subprocess.Popen([str(runtime / "proxy_venv/Scripts/mitmdump.exe"), "--mode", GAME_APPS, "--set", "rawtcp=false",
                             "-s", str(runtime.parent / "proxy/proxy_redirect.py")], cwd=runtime.parent, env=env,
                            stdin=subprocess.DEVNULL, stdout=open(test / "proxy.log", "wb"), stderr=subprocess.STDOUT, creationflags=NO_WINDOW)
    try:
        time.sleep(3)
        if mitm.poll() is not None:             # without the link the game would go to the official servers
            (test / "link_failed").write_text("1")
            return
        exe = game_exe(runtime)
        os.startfile(str(exe), cwd=str(exe.parent))
        kernel = ctypes.windll.kernel32
        handle = kernel.OpenProcess(0x00100000, False, owner)
        while mitm.poll() is None and kernel.WaitForSingleObject(handle, 500) == 0x102:
            pass
    finally:
        subprocess.run(["taskkill", "/PID", str(mitm.pid), "/T", "/F"], capture_output=True, creationflags=NO_WINDOW)


def pretend(offered, refuse):
    """Asks for what the real game asks for, in its order. refuse: gives up after the index, like a protected game would."""
    base = f"http://127.0.0.1:{HTTP}"
    net = json.loads(get(base + "/api/remote_config/1/prod/default/Windows/network_config"))
    text = json.dumps(net)
    hu = re.search(r'\\?"hu\\?"\s*:\s*\\?"([^"\\]+)', text).group(1)
    hv = re.search(r'\\?"hv\\?"\s*:\s*\\?"([^"\\]+)', text).group(1)
    version = json.loads(get(hv.replace("{0}", "Windows")))["resVersion"]
    assert version == offered, (version, offered)
    listing = json.loads(get(f"{hu}/Windows/assets/{version}/hot_update_list.json"))
    for x in (listing["abInfos"][-1], next(x for x in listing["abInfos"] if x["name"] == listing["manifestName"])):
        body = get(f"{hu}/Windows/assets/{version}/{packed_name(x['name'])}")
        assert len(body) == x["totalSize"] and hashlib.md5(zipfile.ZipFile(io.BytesIO(body)).read(x["name"])).hexdigest() == x["md5"], x
    if refuse:
        return
    body = json.dumps({"uid": "10000002", "token": "x", "assetsVersion": version, "clientVersion": "2.8.01", "platform": 2, "networkVersion": "5"}).encode()
    try:
        urllib.request.urlopen(urllib.request.Request(base + "/account/login", data=body, headers={"Content-Type": "application/json"}), timeout=20).read()
    except urllib.error.HTTPError:
        pass


def watch(test, game, offered, extra, index, seconds, rehearse):
    """Follows the test server's log. Returns the answer."""
    seen = {}
    bundles = game.parent / "Arknights_Data/PersistentData/Bundles"
    marks = {"asked for the file list": f"{offered}/hot_update_list.json", "took the old official file": packed_name(extra["name"]),
             "took the changed index": packed_name(index["name"])}
    end = time.time() + seconds
    started = rehearse
    while time.time() < end:
        log = (test / "server.log").read_text("utf-8", "replace")
        for what, text in marks.items():
            sent = [l for l in log.splitlines() if text.split("/")[-1] in l and "sent=" in l]
            if sent and what not in seen:
                seen[what] = len(sent)
                print("  the game " + what, flush=True)
            elif sent:
                seen[what] = len(sent)
        if f"resVersion={offered}" in log:
            if "went on to the login with it" not in seen:
                seen["went on to the login with it"] = 1
                print("  the game went on to the login with it", flush=True)
            if rehearse or "syncData" in log.split(f"resVersion={offered}", 1)[1]:
                seen["loaded the account"] = 1
                time.sleep(0 if rehearse else 20)       # time to reach the main screen, or to stop with an error
                break
        if seen.get("took the changed index", 0) >= 3:      # it throws the index away and asks again
            break
        if (test / "link_failed").is_file():
            return seen, "the link to the game did not start, so nothing was tested"
        started = started or running("Arknights.exe")
        if started and not rehearse and not running("Arknights.exe"):
            break
        time.sleep(1)
    kept = (bundles / extra["name"]).is_file() if not rehearse else None
    seen["old file is in the game"] = kept
    if "went on to the login with it" in seen and "loaded the account" not in seen:
        return seen, "UNCLEAR: the game signed in with the changed index but did not load the account"
    if "loaded the account" in seen:
        return seen, "YES: the game takes files and a changed index from this server"
    if "took the changed index" in seen:
        return seen, "NO: the game downloaded the changed index but did not go on with it"
    if "asked for the file list" in seen:
        return seen, "UNCLEAR: the game read the file list and took nothing"
    return seen, "UNCLEAR: the game never asked this server for files"


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--runtime", default=str(HERE / "runtime"))
    p.add_argument("--jar")
    p.add_argument("--rehearse", choices=["accept", "refuse"])
    p.add_argument("--minutes", type=float, default=12)
    p.add_argument("--link", type=int, help=argparse.SUPPRESS)
    a = p.parse_args()
    if a.link:
        return link(a.link, a.runtime)
    runtime = pathlib.Path(a.runtime).resolve()
    test, game = runtime / "test" / NAME, game_exe(runtime)
    if not a.rehearse and (running("Arknights.exe") or running("LocalArknightsLauncher.exe")):
        sys.exit("Please close Arknights and LocalArknights first, then open this again.")
    (test / "link_failed").unlink(missing_ok=True)
    tool = [sys.executable, str(HERE / "tools/test_server.py")]
    where = ["--name", NAME, "--slot", str(SLOT), "--runtime", str(runtime)] + (["--jar", a.jar] if a.jar else [])
    print("Getting a test copy of the server ready (about half a minute)...", flush=True)
    try:
        subprocess.run(tool + ["reset"] + where, check=True, stdout=subprocess.DEVNULL)
        cfg = test / "server/config.json"
        cfg.unlink(missing_ok=True)                 # always today's settings
        subprocess.run(tool + ["up"] + where, check=True, stdout=subprocess.DEVNULL)
        offered, extra, index = make_offer(test / "server", game)
        Client(10000002, NAME, SLOT, runtime=runtime).admin("/admin/reload")
        print(f"Offering version {offered}: {(extra['totalSize'] + index['totalSize']) / 1e6:.1f} MB to download.", flush=True)
        if a.rehearse:
            threading.Thread(target=pretend, args=(offered, a.rehearse == "refuse"), daemon=True).start()
        else:
            print("Windows asks once: click Yes. Then sign in as usual and wait. Close the game when this window says it is done.", flush=True)
            args = subprocess.list2cmdline([str(pathlib.Path(__file__).resolve()), "--link", str(os.getpid()), "--runtime", str(runtime)])
            if ctypes.windll.shell32.ShellExecuteW(None, "runas", sys.executable, args, str(runtime.parent), 0) <= 32:
                sys.exit("Windows did not start it (No was clicked). Nothing was tested.")
        seen, answer = watch(test, game, offered, extra, index, 15 if a.rehearse == "refuse" else a.minutes * 60, bool(a.rehearse))
        (test / "result.json").write_text(json.dumps({"answer": answer, "seen": seen, "offered": offered, "extra": extra["name"],
                                                      "rehearsal": a.rehearse, "time": time.strftime("%Y-%m-%d %H:%M")}, indent=1), "utf-8")
        print("\n" + answer, flush=True)
        if not a.rehearse:
            print("Done. You can close the game now, then this window.", flush=True)
            while running("Arknights.exe"):
                time.sleep(1)
    finally:
        subprocess.run(tool + ["down"] + where, stdout=subprocess.DEVNULL)


if __name__ == "__main__":
    main()
