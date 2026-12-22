"""Plays battles against a test server the way the game does, with the game's own checks. Nothing on screen, no clicks.

    python tools/pretend_game.py rules  <uid> [server options]           every real battle in the save must pass the checks
    python tools/pretend_game.py play   <uid> <stage> [server options]   one battle with the saved squad: start, win, sync
    python tools/pretend_game.py stages <uid> [server options]           every stage with a level cap, with awkward picks

Server options: --name main --slot 0 --region cn --runtime runtime. Only for servers made by tools/test_server.py.

How the real game starts a battle (seen in Player.log and in recorded battles): it sends its squad, puts the reply's
"modified" data into its own copy of the account, and then builds the battle from THAT account data and from the picks
it SENT. A squad in the reply changes nothing. What does not fit stops the battle with a GameDataException.
"""
import argparse
import json
import pathlib
import random
import sys

from replay_levels import squad_of
from test_client import Client

DATA = pathlib.Path(__file__).resolve().parent.parent / "LocalArknights_rootlocation" / "data" / "excel"


def table(name, region="cn"):
    return json.loads((DATA / f"{name}.json").read_text(encoding="utf-8"))


CHARS = table("character_table")
CHARS = CHARS.get("characters", CHARS)
FORMS = table("char_patch_table")["patchChars"]
EQUIPS = table("uniequip_table")["equipDict"]
STAGES = table("stage_table")["stages"]


class GameDataException(Exception):
    pass


def phase(value):
    return int(str(value)[-1])


def merge(mine, delta):
    for k, v in delta.items():
        if isinstance(v, dict) and isinstance(mine.get(k), dict):
            merge(mine[k], v)
        else:
            mine[k] = v


def check(char_id, form, elite, level, skill, skill_level, mastery, equip):
    """The game's checks for one operator of a battle (Torappu.Battle.BattleDataConverter)."""
    d = FORMS.get(form) or CHARS[char_id]
    who = f"Character {form or char_id}"
    if elite >= len(d["phases"]):
        raise GameDataException(f"{who} has no phase {elite}")
    if not 1 <= level <= d["phases"][elite]["maxLevel"]:
        raise GameDataException(f"{who} has no level {level} in phase {elite}")
    if 0 <= skill < len(d["skills"]) and d["skills"][skill].get("skillId"):
        s = d["skills"][skill]
        need = s.get("unlockCond") or {"phase": 0, "level": 1}
        if (elite, level) < (phase(need["phase"]), need["level"]):
            raise GameDataException(f"{who} does not satisfy the unlockCond of skill {s['skillId']}")
        if not 1 <= skill_level <= 7 or not 0 <= mastery <= len(s.get("levelUpCostCond") or []):
            raise GameDataException(f"{who} has no skill level {skill_level}+{mastery}")
    if equip:
        e = EQUIPS.get(equip)
        if e is None or e["charId"] not in (char_id, form):
            raise GameDataException(f"{who} has no module {equip}")
        if (elite, level) < (phase(e["unlockEvolvePhase"]), e["unlockLevel"]):
            raise GameDataException(f"{who} does not satisfy the unlock of module {equip}")


class Game:
    def __init__(self, client):
        self.c = client
        self.me = client.call("/account/syncData", {"platform": 2})["user"]

    def chars(self):
        return self.me["troop"]["chars"]

    def build(self, slots):
        for slot in slots:
            if not slot:
                continue
            ch = self.chars()[str(slot["charInstId"])]
            form = ch.get("currentTmpl")
            node = (ch.get("tmpl") or {}).get(form) or ch
            i = slot.get("skillIndex", -1)
            mastery = node["skills"][i].get("specializeLevel", 0) if 0 <= i < len(node["skills"]) else 0
            check(ch["charId"], form, ch["evolvePhase"], ch["level"], i, ch["mainSkillLvl"], mastery, slot.get("currentEquip"))

    def start(self, stage, slots, squad_id="0"):
        r = self.c.call("/quest/battleStart", {
            "squad": {"squadId": squad_id, "name": "", "slots": slots}, "pry": 0, "isReplay": 0, "isRetro": 0, "startTs": 1,
            "battleType": 0, "usePracticeTicket": 0, "stageId": stage})
        if r.get("result", 0) != 0:
            return r
        merge(self.me, r["playerDataDelta"].get("modified", {}))
        self.build(slots)
        return r

    def finish(self, stage, slots, state=3):
        r = self.c.finish(stage, state, [s["charInstId"] for s in slots if s])
        merge(self.me, r["playerDataDelta"].get("modified", {}))
        return r


def slots_of(squad):
    out = []
    for s in squad["slots"]:
        if s:
            one = {"charInstId": s["charInstId"], "skillIndex": s.get("skillIndex", -1)}
            if s.get("currentEquip"):
                one["currentEquip"] = s["currentEquip"]
            s = one
        out.append(s)
    return out


def rules(game):
    seen = bad = 0
    for sid, st in game.me["dungeon"]["stages"].items():
        if not st.get("battleReplay"):
            continue
        for x in squad_of(st["battleReplay"]).get("journal", {}).get("squad", []):
            ch = game.chars().get(str(x["charInstId"]))
            if x.get("isAssistChar") or not ch:
                continue
            seen += 1
            lvl = x["skillLvl"]
            try:
                check(ch["charId"], x.get("tmplId"), x["phase"], x["level"], x["skillIndex"], min(lvl, 7), max(0, lvl - 7), x.get("uniequipId"))
            except GameDataException as e:
                bad += 1
                print("  the real game accepted what these checks refuse:", sid, e)
    print(f"{seen} operators from real battles checked, {bad} refused")
    return bad == 0 and seen > 0


def play(game, stage, slots=None, quiet=False):
    slots = slots or slots_of(game.me["troop"]["squads"]["0"])
    real = {str(s["charInstId"]): json.dumps(game.chars()[str(s["charInstId"])], sort_keys=True) for s in slots if s}
    r = game.start(stage, slots)
    if r.get("result", 0) != 0:
        raise GameDataException(f"battleStart refused: {r}")
    shown = [f"{game.chars()[i]['charId'].split('_')[-1]} E{game.chars()[i]['evolvePhase']} Lv{game.chars()[i]['level']}" for i in real]
    f = game.finish(stage, slots)
    if f.get("result", 0) != 0:
        raise GameDataException(f"battleFinish refused: {f.get('result')}")
    for i, before in real.items():
        now, was = game.chars()[i], json.loads(before)
        if any(now[k] != was[k] for k in ("evolvePhase", "level", "mainSkillLvl")):
            raise GameDataException(f"{was['charId']} is still lowered after the battle")
    if not quiet:
        print("  in battle:", ", ".join(shown))
        print("  rewards:", [x["id"] for k in ("rewards", "firstRewards", "unusualRewards", "additionalRewards") for x in f.get(k) or []])
    return f


def open_all(game):
    """Every story stage cleared, on the test copy only: locked stages can't be started."""
    game.c.call("/account/syncData", {"platform": 2})
    save = game.c.save()
    done = save["dungeon"]["stages"]
    for sid, s in STAGES.items():
        if s.get("stageType") in ("MAIN", "SUB"):
            one = done.setdefault(sid, {"stageId": sid, "completeTimes": 1, "startTimes": 1, "practiceTimes": 0, "state": 3,
                                        "hasBattleReplay": 0, "noCostCnt": 0})
            one["state"] = 3
    text = json.dumps(done, ensure_ascii=True).replace("\\", "\\\\").replace("'", "''")
    game.c.sql(f"UPDATE account SET user=JSON_SET(user,'$.dungeon.stages',CAST('{text}' AS JSON)) WHERE uid={int(game.c.uid)}")
    game.me = game.c.call("/account/syncData", {"platform": 2})["user"]


def stages(game):
    open_all(game)
    rnd = random.Random(3)
    ids = [i for i, s in STAGES.items() if "V" in str(s.get("dangerLevel")).upper() and i.startswith(("main_", "sub_", "tough_", "hard_")) and "#f#" not in i]
    everyone = [i for i, c in game.chars().items() if c["charId"] in CHARS]
    ok, refused = 0, []
    for n, sid in enumerate(ids):
        slots = []
        for i in rnd.sample(everyone, min(12, len(everyone))):
            c = game.chars()[i]
            form = c.get("currentTmpl")
            d, node = FORMS.get(form) or CHARS[c["charId"]], (c.get("tmpl") or {}).get(form) or c
            can = [k for k, s in enumerate(d["skills"]) if s.get("skillId") and (c["evolvePhase"], c["level"]) >= (phase(s["unlockCond"]["phase"]), s["unlockCond"]["level"])]
            slot = {"charInstId": int(i), "skillIndex": can[-1] if can else -1}
            own = [e for e, v in (node.get("equip") or {}).items() if not v.get("locked", 0) and (c["evolvePhase"], c["level"]) >= (phase(EQUIPS[e]["unlockEvolvePhase"]), EQUIPS[e]["unlockLevel"])]
            if own and rnd.random() < .6:
                slot["currentEquip"] = own[-1]
            slots.append(slot)
        game.c.sql(f"UPDATE account SET user=JSON_SET(user,'$.status.ap',900) WHERE uid={int(game.c.uid)}") if n % 25 == 0 else None
        try:
            play(game, sid, slots, quiet=True)
            ok += 1
        except (GameDataException, RuntimeError) as e:
            refused.append((sid, str(e)[:200]))
    print(f"{ok} of {len(ids)} stages started, won and put back; problems: {len(refused)}")
    for r in refused[:12]:
        print("  ", *r)
    return not refused


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("what", choices=["rules", "play", "stages"])
    p.add_argument("uid", type=int)
    p.add_argument("stage", nargs="?")
    p.add_argument("--name", default="main")
    p.add_argument("--slot", type=int, default=0)
    p.add_argument("--region", default="cn")
    p.add_argument("--runtime")
    a = p.parse_args()
    g = Game(Client(a.uid, a.name, a.slot, a.region, a.runtime))
    try:
        good = rules(g) if a.what == "rules" else stages(g) if a.what == "stages" else bool(play(g, a.stage))
    except GameDataException as e:
        print("  THE GAME WOULD STOP:", e)
        good = False
    print("PASS" if good else "FAIL")
    sys.exit(0 if good else 1)
