"""Fill event_catalog.json from the game's own files: status, date, stop time and banners per region.

Status (CN and EN separately):
  Full        the event page and every stage file are installed
  Archive     no page, but the event is in Terminal's permanent list and its stage files are installed
  Story only  only its story files are installed
  Needs files none of the above

    python tools/event_status.py [--cn <Arknights folder>] [--en <Arknights_EN folder>]

A region whose game is not installed keeps what the catalog already says.
"""
import argparse, datetime as dt, glob, json, os, re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DATA = os.path.join(ROOT, "LocalArknights_rootlocation", "data")
CATALOG = os.path.join(DATA, "event_catalog.json")
GAMES = {"cn": "D:/Hypergryph Launcher/games/Arknights", "en": "D:/Games/YostarGames/Arknights_EN"}

# Event types whose page is one shared folder for every event of that type
SHARED_PAGE = {"APRIL_FOOL": "actfun", "MULTIPLAY_V3": "multiv3", "VEC_BREAK_V2": "vecbreakv2",
               "ARCADE": "actarcadev2"}
# Events the catalog did not list
EXTRA = {"act46sre": "unarchived", "act47sre": "unarchived", "act3autochess": "special_mode"}
# Wiki names that don't line up with the game's start date (None: the wiki list has no row for it)
WIKI_NAME = {"act17d0": "Operation Originium Dust", "act42d0": "Design of Strife", "act2switch": None}
# Il Siracusano's city map stops are talk only: no game ships a map file for them
NO_MAP = re.compile(r"^activities/act21side/mission/.*_m$")
BANNER_TYPES = {"SINGLE", "LIMITED", "LINKAGE", "ATTAIN", "CLASSIC_ATTAIN"}
DAY = 86400


def table(name):
    with open(os.path.join(DATA, "excel", name), encoding="utf-8") as f:
        return json.load(f)


def file_list(game):
    """Every asset name in the game's own file list (read only)."""
    found = glob.glob(os.path.join(game, "*_Data", "PersistentData", "Bundles", "*.idx"))
    if not found:
        return None
    with open(max(found, key=os.path.getmtime), "rb") as f:
        return {x.decode("latin1").lower() for x in re.findall(rb"[\x20-\x7e]{5,}", f.read())}


class Game:
    def __init__(self, names):
        self.pages, self.levels, self.stories = set(), set(), set()
        self.crisis = {"crisis": False, "crisisv2": False}
        for n in names:
            for m in re.finditer(r"(?:^|/)activity/(?:\[uc\])?(act[0-9a-z_]+|actfun|multiv3|vecbreakv2|actarcadev2)(?=[/.]|$)", n):
                self.pages.add(m.group(1))
            m = re.match(r"(?:dyn/)?gamedata/levels/(.+?)(?:\.[a-z0-9]+)?$", n)
            if m:
                self.levels.add(m.group(1))
            m = re.match(r"(?:dyn/)?gamedata/story/activities/([^/]+)/", n)
            if m:
                self.stories.add(m.group(1))
            for key in self.crisis:
                if "ui/[uc]%s/" % key in n:
                    self.crisis[key] = True


def stamp(date, hour):
    d = dt.datetime.strptime(date, "%Y-%m-%d").replace(hour=hour, tzinfo=dt.timezone.utc)
    return int(d.timestamp())


def cn_date(ts):
    return dt.datetime.fromtimestamp(ts + 8 * 3600, dt.timezone.utc).strftime("%Y-%m-%d")


def wiki_rows():
    rows = []
    with open(os.path.join(ROOT, "tools", "event_dates_wiki.tsv"), encoding="utf-8") as f:
        for line in f:
            p = line.rstrip("\r\n").split("\t")
            if not line.startswith("#") and len(p) >= 4:
                rows.append(dict(name=p[0], cn=p[1], start=p[2], end=p[3]))
    return rows


class Tables:
    def __init__(self):
        self.act = table("activity_table.json")
        self.stage = table("stage_table.json")["stages"]
        self.zone = table("zone_table.json").get("zoneValidInfo", {})
        self.pools = table("gacha_table.json")["gachaPoolClient"]
        retro = table("retro_table.json")
        self.basic = self.act["basicInfo"]
        self.zones = {}
        for zone, act in self.act["zoneToActivity"].items():
            self.zones.setdefault(act, set()).add(zone)
        # event id -> the stage files its permanent copy in Terminal uses
        self.retro = {}
        for retro_id, r in retro["retroActList"].items():
            levels = {s["levelId"].lower() for s in retro["stageList"].values()
                      if s.get("levelId") and not NO_MAP.match(s["levelId"].lower())
                      and retro["zoneToRetro"].get(s.get("zoneId")) == retro_id}
            for a in r.get("linkedActId") or []:
                self.retro[a] = sorted(levels)
        self.fun = self.act.get("actFunData", {}).get("stages", {})

    def stage_levels(self, act):
        zones = self.zones.get(act, set())
        stages = [s for s in self.stage.values() if s.get("zoneId") in zones]
        if not stages:  # an archived event's stages are listed under its rerun's zones
            stages = [s for k, s in self.stage.items() if k.startswith(act + "_")]
        stages += [s for k, s in self.fun.items() if k.startswith(act + "_")]
        return sorted({s["levelId"].lower() for s in stages if s.get("levelId")
                       and not NO_MAP.match(s["levelId"].lower())})

    def banners(self, start, end, collab):
        out = []
        for p in self.pools:
            opens = p.get("openTime", 0)
            linkage = p.get("gachaRuleType") == "LINKAGE"
            if p.get("gachaRuleType") not in BANNER_TYPES or (linkage and not collab):
                continue
            if start - DAY <= opens <= start + 3 * DAY or (linkage and start <= opens < end):
                out.append(p["gachaPoolId"])
        return out

    def last_unlock(self, act, start, end, banners):
        times = [start]
        times += [self.zone[z]["startTs"] for z in self.zones.get(act, ()) if z in self.zone]
        times += [p["openTime"] for p in self.pools if p["gachaPoolId"] in banners]
        return max(t for t in times if start <= t < end - 6 * 3600 or t == start)


def crisis_levels(entry):
    season = entry.get("crisisV2Season")
    if season:
        path = os.path.join(DATA, "crisisv2", season + ".json")
    else:
        path = os.path.join(DATA, "crisis", "cc%s.json" % re.sub(r"\D", "", entry["id"] if "beta" not in entry["id"] else "0"))
    if not os.path.exists(path):
        return []
    with open(path, encoding="utf-8") as f:
        return sorted({m.lower() for m in re.findall(r'"levelId"\s*:\s*"((?:Obt|obt)/[^"]+)"', f.read())})


def status(game, t, entry):
    """(status, missing) of one event in one installed game."""
    act, info = entry["id"], t.basic.get(entry["id"])
    if entry["category"] == "cc":
        levels = crisis_levels(entry)
        page = game.crisis["crisisv2" if entry.get("crisisV2Season") else "crisis"]
    else:
        levels = t.stage_levels(act)
        shared = SHARED_PAGE.get(info["type"])
        page = act in game.pages or (shared is not None and shared in game.pages)
    missing_levels = [x for x in levels if x not in game.levels]
    folders = {x.split("/")[1] for x in levels if x.startswith("activities/")} | {act}
    story = any(f in game.stories for f in folders)
    kind = info["type"] if info else ""
    # April Fools games have no stage list to check against, so none of them counts as playable without files
    needs_levels = kind != "SWITCH_ONLY"
    if kind == "APRIL_FOOL" and not levels:
        levels, missing_levels = ["?"], ["?"]
    if page and not missing_levels and (levels or not needs_levels):
        result = "Full"
    elif t.retro.get(act) and all(x in game.levels for x in t.retro[act]):
        result = "Archive"
    elif story:
        result = "Story only"
    else:
        result = "Needs files"
    missing = []
    if result != "Full":
        if not page:
            missing.append("event page")
        if missing_levels:
            missing.append("stage files" if missing_levels == ["?"] else "%d stage files" % len(missing_levels))
        if not missing:
            # the game has the page, but there is no stage list for this season in the server's data
            missing.append("stage list on the server")
    return result, missing


def dates(start, end, last, en_row):
    """CN (and, when the wiki has one, EN) date after the last part opens, plus when the clock stops."""
    forever = end - start > 3 * 365 * DAY
    ts = last + 7200 if forever else max(start + 60, min(last + 7200, end - 6 * 3600))
    cn = dict(ts=ts, start=start, end=end, stop_at=None if forever else max(ts, end - 3600))
    if not en_row:
        return cn, None
    en_start = stamp(en_row["start"], 17)  # 10:00 UTC-7
    en_end = stamp(en_row["end"], 10) + 59 * 60
    offset = last - start
    en_ts = en_start + 7200 if offset == 0 else en_start + offset + DAY
    en_ts = max(en_start + 60, min(en_ts, en_end - 6 * 3600))
    return cn, dict(ts=en_ts, start=en_start, end=en_end, stop_at=max(en_ts, en_end - 3600))


def new_entries(t, known):
    out = []
    for act, info in sorted(t.basic.items(), key=lambda kv: kv[1]["startTime"]):
        if act in known:
            continue
        if act in EXTRA:
            category = EXTRA[act]
        elif info["type"] == "SWITCH_ONLY":
            category = "collab"
        elif act in t.retro and not info.get("isReplicate") and t.stage_levels(act):
            category = "ministory" if info["type"] == "MINISTORY" else "side_story"
        else:
            continue
        out.append(dict(id=act, category=category, nameEn="", nameCn=info["name"].strip(), type=info["type"],
                        ts="", dateRange="%s ~ %s" % (cn_date(info["startTime"]), cn_date(info["endTime"])
                                                      if info["endTime"] < 4e9 else ""),
                        wikiTitle="", crisisV2Season=None, whyNotArchived=""))
    return out


def match_wiki(rows, entry, info):
    if entry["id"] in WIKI_NAME:
        name = WIKI_NAME[entry["id"]]
        return next((r for r in rows if r["name"] == name), None)
    start = info["startTime"]
    days = [cn_date(start), cn_date(start - DAY), cn_date(start + DAY)]
    rerun = bool(info.get("isReplicate"))
    for day in days:
        hits = [r for r in rows if r["cn"] == day and ("Rerun" in r["name"]) == rerun]
        # two events can start the same day: prefer the one whose name the catalog already uses
        hits.sort(key=lambda r: r["name"].split()[0].lower() not in (entry.get("nameEn") or "").lower())
        if hits:
            return hits[0]
    return None


def build(catalog, games):
    t, rows = Tables(), wiki_rows()
    catalog += new_entries(t, {e["id"] for e in catalog})
    for e in catalog:
        info = t.basic.get(e["id"])
        row = None
        if info and e["category"] != "cc":
            start, end = info["startTime"], info["endTime"]
            e["banners"] = [] if info["type"] in ("APRIL_FOOL", "AUTOCHESS") else t.banners(start, end, e["category"] == "collab")
            last = t.last_unlock(e["id"], start, end, e["banners"])
            row = match_wiki(rows, e, info)
            cn, en = dates(start, end, last, row)
        else:
            # Contingency Contract seasons before activity_table: keep the hand-picked date
            ts = int(e["ts"])
            cn = dict(ts=ts, start=ts, end=ts + 7 * DAY, stop_at=ts + 7 * DAY)
            en, e["banners"] = None, []
        if row:
            if not e["nameEn"]:
                e["nameEn"] = row["name"]
            e["wikiTitle"] = e["wikiTitle"] or row["name"]
        if not e["nameEn"] and info and info.get("isReplicate"):
            # a rerun without its own wiki row takes the name of the event whose stages it replays
            for level in t.stage_levels(e["id"]):
                base = level.split("/")[1] if level.startswith("activities/") else ""
                old = base != e["id"] and t.basic.get(base)
                hit = old and match_wiki(rows, dict(id=base), old)
                if hit:
                    e["nameEn"] = hit["name"] + " — Rerun"
                    break
        if not e["nameEn"]:
            e["nameEn"] = e["nameCn"]
        e["ts"] = str(cn["ts"])
        e["stop_at"] = cn["stop_at"]
        for region, when in (("cn", cn), ("en", en)):
            old = e.get(region) or {}
            new = dict(when or cn)
            new["dated"] = region == "cn" or en is not None
            if region in games:
                new["status"], new["missing"] = status(games[region], t, e)
            else:
                new["status"], new["missing"] = old.get("status", "Needs files"), old.get("missing", [])
            e[region] = new
    # an event that was taken out of the game may have a rerun that is still installed
    full = {(e["nameCn"], r) for e in catalog for r in ("cn", "en") if e[r]["status"] == "Full"}
    for e in catalog:
        for r in ("cn", "en"):
            if e[r]["status"] != "Full" and (e["nameCn"] + "·复刻", r) in full:
                e[r]["note"] = "rerun"
    newest = max(e["cn"]["start"] for e in catalog if e["en"]["dated"] and e["category"] != "collab")
    for e in catalog:
        if e["category"] != "cc" and not e["en"]["dated"] and e["cn"]["start"] > newest and e["en"]["status"] != "Full":
            e["en"]["note"] = "not on EN yet"
    what_is_on(catalog, t)
    return catalog


def what_is_on(catalog, t):
    """What opening the event really switches on, per region (the GM panel's checklist)."""
    def table(*path):
        with open(os.path.join(DATA, *path), encoding="utf-8-sig") as f:
            return json.load(f)
    act = table("excel", "activity_table.json")
    shops = {k for k, v in table("shop", "templateShop.json").items() if v.get("shopGroup")}
    packs = table("shop", "EventPacks.json")["events"]
    missions = {m.get("missionGroup") for m in act["missionData"]}
    gift_types = {"LOGIN_ONLY", "CHECKIN_ONLY"}
    for e in catalog:
        info = t.basic.get(e["id"])
        switch_only = bool(info) and info.get("type") == "SWITCH_ONLY"
        gifts = switch_only or bool(info) and any(
            o.get("type") in gift_types and info["startTime"] - DAY <= o["startTime"] < info["endTime"]
            for o in t.basic.values())
        for region in ("cn", "en"):
            v = e[region]
            page = v["status"] == "Full"
            v["on"] = dict(
                page=page,
                stages=v["status"] in ("Full", "Archive") and not switch_only,
                missions=page and e["id"] in missions,
                shop=page and "shop_" + e["id"] in shops,
                banner=bool(e.get("banners")),
                packs=e["id"] in packs and v.get("note") != "not on EN yet",
                skins=True,  # the outfit store always lists every outfit
                gifts=bool(gifts) and v["status"] != "Needs files",
                announcement=True)


def main():
    ap = argparse.ArgumentParser()
    for region, default in GAMES.items():
        ap.add_argument("--" + region, default=default)
    args = ap.parse_args()
    games = {}
    for region in GAMES:
        names = file_list(getattr(args, region))
        if names is None:
            print(region.upper(), "game not found: keeping the old status")
        else:
            games[region] = Game(names)
    with open(CATALOG, "rb") as f:
        raw = f.read()
    catalog = build(json.loads(raw.decode("utf-8")), games)
    text = json.dumps(catalog, ensure_ascii=False, indent=2) + "\n"
    if b"\r\n" in raw:
        text = text.replace("\n", "\r\n")
    with open(CATALOG, "wb") as f:
        f.write(text.encode("utf-8"))
    for region in ("cn", "en"):
        count = {}
        for e in catalog:
            count[e[region]["status"]] = count.get(e[region]["status"], 0) + 1
        print(region.upper(), count)
    print(len(catalog), "events")


if __name__ == "__main__":
    main()
