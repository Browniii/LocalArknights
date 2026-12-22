"""
Stage 3B, first question: does the game accept a file index that is not byte-for-byte the official one?

    python tools/old_events_probe.py on   [--name main]    offer today's official list, with 16 unused zero bytes after the index
    python tools/old_events_probe.py off  [--name main]    offer the untouched official version again

Only for a test server made by tools/test_server.py. The game downloads the index by itself, as in any update.
If the game refuses it, the index is protected and removed events can't come back this way: stop there.
After "off" the next start of the game downloads the official index again.
"""
import argparse
import hashlib
import io
import json
import pathlib
import urllib.request
import zipfile

CDN = "https://ak.hycdn.cn/assetbundle/official/Windows/assets/"
HERE = pathlib.Path(__file__).resolve().parent.parent


def get(url):
    with urllib.request.urlopen(url, timeout=60) as r:
        return r.read()


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("what", choices=["on", "off"])
    p.add_argument("--name", default="main")
    p.add_argument("--runtime", default=str(HERE / "runtime"))
    a = p.parse_args()
    server = pathlib.Path(a.runtime) / "test" / a.name / "server"
    config = server / "config.json"
    official = json.loads((HERE / "LocalArknights_rootlocation" / "config.json").read_text("utf-8"))["version"]["Windows"]["resVersion"]
    offered = official
    if a.what == "on":
        offered = official.rsplit("-", 1)[0] + "-00000001"
        listing = json.loads(get(CDN + official + "/hot_update_list.json"))
        name = listing["manifestName"]
        entry = next(x for x in listing["abInfos"] if x["name"] == name)
        index = zipfile.ZipFile(io.BytesIO(get(CDN + official + "/" + name[:-4] + ".dat"))).read(name)
        assert hashlib.md5(index).hexdigest() == entry["md5"], "official index is damaged"
        index += bytes(16)
        packed = io.BytesIO()
        with zipfile.ZipFile(packed, "w", zipfile.ZIP_DEFLATED) as z:
            z.writestr(name, index)
        entry.update(hash=offered, md5=hashlib.md5(index).hexdigest(), abSize=len(index), totalSize=len(packed.getvalue()))
        listing["versionId"] = offered
        out = server / "assets" / offered / "direct"
        out.mkdir(parents=True, exist_ok=True)
        (out / (name[:-4] + ".dat")).write_bytes(packed.getvalue())
        (out / "hot_update_list.json").write_text(json.dumps(listing, separators=(",", ":")), "utf-8")
    cfg = json.loads(config.read_text("utf-8"))
    cfg["version"]["Windows"]["resVersion"] = offered
    config.write_text(json.dumps(cfg, ensure_ascii=False, indent=4), "utf-8")
    print("the test server now offers", offered, "- reload its settings or restart it")


if __name__ == "__main__":
    main()
