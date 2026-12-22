"""
Works out what the CN game has and the EN game does not have yet, so one account can be used in both.

    python tools/build_region_ids.py [--en folder with the EN excel tables]     (downloads them when left out)

Writes LocalArknights_rootlocation/data/excel_en/cn_only.json, read by the server (RegionIds.java), and refreshes the
EN tables the server keeps (names and what exists). Run it after every update of the CN or EN tables.
The EN tables come from the public mirror github.com/ArknightsAssets/ArknightsGamedata.
"""
import argparse
import concurrent.futures
import json
import pathlib
import re
import shutil
import tempfile
import urllib.request

HERE = pathlib.Path(__file__).resolve().parent.parent
DATA = HERE / "LocalArknights_rootlocation" / "data"
MIRROR = "https://raw.githubusercontent.com/ArknightsAssets/ArknightsGamedata/master/en/gamedata/excel/"
KEPT = ["character_table", "item_table", "skin_table", "uniequip_table"]
TABLES = ["activity_table", "audio_data", "building_data", "campaign_table", "char_meta_table", "char_patch_table", "character_table",
          "charm_table", "charword_table", "checkin_table", "climb_tower_table", "crisis_table", "crisis_v2_table",
          "display_meta_table", "enemy_handbook_table", "gacha_table", "gamedata_const", "handbook_info_table",
          "handbook_team_table", "hotupdate_meta_table", "item_table", "medal_table", "meta_ui_table", "mission_table",
          "open_server_table", "replicate_table", "retro_table", "roguelike_table", "roguelike_topic_table",
          "sandbox_perm_table", "sandbox_table", "shop_client_table", "skill_table", "skin_table", "special_operator_table",
          "stage_table", "story_review_meta_table", "story_review_table", "story_table", "tip_table", "uniequip_table", "zone_table"]
# where being mentioned somewhere is not enough: the entry itself must exist
EXACT = {"character_table": [""], "item_table": ["items"], "skin_table": ["charSkins"], "uniequip_table": ["equipDict"],
         "stage_table": ["stages"], "roguelike_topic_table": ["topics"], "activity_table": ["basicInfo"],
         "building_data": ["customData.furnitures"], "story_review_table": [""], "climb_tower_table": ["towers"]}
ID = re.compile(r"^[A-Za-z0-9_@#+\[\]\-./]{4,90}$")


def looks_like_id(s):
    """Plain words such as "state" or "FURNI" are field names in a save as well, so they never count."""
    if s.startswith("GP_"):          # packs come from the server with everything the game needs to show them
        return False
    return bool(ID.match(s)) and ("_" in s or "#" in s or any(c.isdigit() for c in s)) and not re.fullmatch(r"[\d.\-+/]+", s)


def collect(node, out):
    if isinstance(node, dict):
        for k, v in node.items():
            out.add(k)
            collect(v, out)
    elif isinstance(node, list):
        for v in node:
            collect(v, out)
    elif isinstance(node, str) and len(node) <= 90:
        out.add(node)


def load(folder, name):
    f = folder / (name + ".json")
    return json.loads(f.read_text(encoding="utf-8")) if f.is_file() else None


def at(table, path):
    for part in filter(None, path.split(".")):
        table = (table or {}).get(part)
    return set(table or {})


def download(folder):
    def one(name):
        with urllib.request.urlopen(MIRROR + name + ".json", timeout=120) as r:
            (folder / (name + ".json")).write_bytes(r.read())
    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        list(pool.map(one, TABLES))


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--en")
    a = p.parse_args()
    temp = None
    en_dir = pathlib.Path(a.en) if a.en else pathlib.Path(temp := tempfile.mkdtemp())
    try:
        if temp:
            download(en_dir)
        cn_all, en_all, exact = set(), set(), set()
        for f in sorted((DATA / "excel").glob("*.json")):
            collect(json.loads(f.read_text(encoding="utf-8")), cn_all)
        for name in TABLES:
            table = load(en_dir, name)
            if table is None:
                raise SystemExit(f"EN table missing: {name}")
            collect(table, en_all)
        for name, paths in EXACT.items():
            cn, en = load(DATA / "excel", name), load(en_dir, name)
            for path in paths:
                assert at(en, path), f"{name}:{path} is empty on EN, the table format changed"
                exact |= at(cn, path) - at(en, path)
        ids = sorted(i for i in (cn_all - en_all) | exact if looks_like_id(i))
        seasons = load(en_dir, "climb_tower_table")["seasonInfos"]
        out = {"seasons": {"tower": [[s["id"], s["startTs"]] for s in sorted(seasons.values(), key=lambda s: s["startTs"])]},
               "ids": ids}
        for name in KEPT:
            shutil.copyfile(en_dir / (name + ".json"), DATA / "excel_en" / (name + ".json"))
        (DATA / "excel_en" / "cn_only.json").write_text(json.dumps(out, separators=(",", ":")), encoding="utf-8")
        print(f"{len(ids)} things exist only on CN ({len(exact)} checked one by one)")
    finally:
        if temp:
            shutil.rmtree(temp, ignore_errors=True)


if __name__ == "__main__":
    main()
