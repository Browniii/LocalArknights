"""Builds data/story_cast.json: which operators appear in the story of each stage.

Reads the game's own story scripts and level files from a copy of the public game data
(github.com/Kengxxiao/ArknightsGameData, folder zh_CN/gamedata with story/ and levels/).

    python tools/build_story_cast.py <that gamedata folder>

Result: {"stages": {stageId: [charId, ...]}}, the ones who are on screen most come first. Operators the
stage hands out by itself, or does not allow, are left out.
"""
import collections, json, pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parent.parent / "LocalArknights_rootlocation" / "data"
SRC = pathlib.Path(sys.argv[1])
SPRITE = re.compile(r"\b(?:char|avg)_(\d+)_([a-z0-9]+)")
SPEAKER = re.compile(r'^\[name="([^"]+)"', re.M)


def load(p):
    return json.loads(pathlib.Path(p).read_text(encoding="utf-8"))


chars = {k: v for k, v in load(ROOT / "excel/character_table.json").items()
         if k.startswith("char_") and v["profession"] not in ("TOKEN", "TRAP") and not v.get("isNotObtainable")}
by_number = collections.defaultdict(list)
by_name = {}
for cid, c in chars.items():
    by_number[cid.split("_")[1]].append(cid)
    by_name.setdefault(c["name"], cid)
AMIYA = {"1001": "char_002_amiya", "1037": "char_002_amiya"}        # her other classes are the same operator
person = {}                                                          # charId -> one id for all forms of a person
for first, group in load(ROOT / "excel/char_meta_table.json")["spCharGroups"].items():
    for cid in group:
        person[cid] = first


def cast(text):
    """Counter of charIds: drawn pictures and speaking lines."""
    seen = collections.Counter()
    for num, name in SPRITE.findall(text):
        cid = f"char_{num}_{name}"
        if num in AMIYA:
            cid = AMIYA[num]
        elif cid not in chars:
            cid = by_number[num][0] if len(by_number.get(num, ())) == 1 else None
        if cid:
            seen[cid] += 1
    for name in SPEAKER.findall(text):
        if name.strip() in by_name:
            seen[by_name[name.strip()]] += 1
    return seen


stages = load(ROOT / "excel/stage_table.json")["stages"]
scripts = collections.defaultdict(set)
for s in load(ROOT / "excel/story_table.json").values():
    t = s.get("trigger") or {}
    if t.get("type") in ("BEFORE_BATTLE", "AFTER_BATTLE") and t.get("key") in stages:
        scripts[t["key"]].add(s["id"])
for group in load(ROOT / "excel/story_review_table.json").values():
    for d in group["infoUnlockDatas"]:
        need = d.get("requiredStages") or []
        # a story shown around one battle carries that battle's code
        if len(need) == 1 and need[0]["stageId"] in stages and stages[need[0]["stageId"]]["code"] == d["storyCode"]:
            scripts[need[0]["stageId"]].add(d["storyTxt"])

out, missing, no_level = {}, 0, 0
for sid, paths in sorted(scripts.items()):
    st = stages[sid]
    if st.get("isStoryOnly") or not st.get("levelId"):
        continue
    seen = collections.Counter()
    for p in sorted(paths):
        f = SRC / "story" / (p.lower() + ".txt")
        if not f.exists():
            missing += 1
            continue
        seen += cast(f.read_text(encoding="utf-8"))
    lv = SRC / "levels" / (st["levelId"].lower() + ".json")
    if not lv.exists():
        no_level += 1
        continue
    level = load(lv)
    opt = level["options"]
    if opt.get("isTrainingLevel") or opt.get("isPredefinedCardsSelectable") or st.get("isPredefined"):
        continue                                                     # the stage brings its own squad
    pre = level.get("predefines") or {}
    given = {i["inst"]["characterKey"] for k in ("characterInsts", "characterCards") for i in pre.get(k) or []}
    given |= set(level.get("excludeCharIdList") or [])
    given = {person.get(c, c) for c in given}
    people, ids = set(), []
    for cid, _ in seen.most_common():
        who = person.get(cid, cid)
        if who not in people and who not in given:
            people.add(who)
            ids.append(cid)
    if ids:
        out[sid] = ids
(ROOT / "story_cast.json").write_text(json.dumps({"stages": out}, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
print(len(out), "stages;", len({c for v in out.values() for c in v}), "operators; scripts not found:", missing,
      "; levels not found:", no_level, "; more than 12:", sum(len(v) > 12 for v in out.values()))
if "-v" in sys.argv:
    for s in ("main_00-01", "main_01-07", "main_03-01", "main_05-10", "main_08-16", "a001_03", "act12side_08", "main_12-10"):
        print(s, [chars[c]["appellation"] for c in out.get(s, [])])
