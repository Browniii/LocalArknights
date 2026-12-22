"""Plays every event against a test server the way the game does. Nothing on screen, no clicks.

    python tools/pretend_events.py <uid> [--region cn] [--part 0/2] [--only act55side,...] [--out file.json] [server options]

For each event it does what the GM panel's "Start event" does, logs in, and then:
  every event      the login works, the announcement is there, each banner can be pulled, the packs are listed, gifts are claimed
  Full             the event is in the account, every stage opens in order and can be started and won, missions pay,
                   the shop lists its goods and sells the first of each
  Archive          the event is unlocked in Terminal and every stage opens in order and can be started and won
  Contingency Contract   the season's maps are offered and can be started and won
It cannot see the screen: whether the page looks right is for the real game to show.
"""
import argparse
import json
import pathlib
import time
import traceback

from pretend_game import DATA, Game, GameDataException, merge, slots_of, table
from test_client import Client

CATALOG = json.loads((DATA.parent / "event_catalog.json").read_text(encoding="utf-8"))
ACT = table("activity_table")
STAGES = table("stage_table")["stages"]
RETRO = table("retro_table")
SHOPS = json.loads((DATA.parent / "shop" / "templateShop.json").read_text(encoding="utf-8"))
MISSIONS = {}
for m in ACT["missionData"]:
    MISSIONS.setdefault(m["missionGroup"], []).append(m["id"])
ZONES = {}
for zone, act in ACT["zoneToActivity"].items():
    ZONES.setdefault(act, set()).add(zone)


def ok(reply):
    return isinstance(reply, dict) and reply.get("result", 0) == 0 and "statusCode" not in reply


def why(reply):
    return str(reply.get("error") or reply.get("message") or reply.get("result") if isinstance(reply, dict) else reply)[:120]


class Player:
    def __init__(self, client):
        self.c = client
        self.config = client.config
        self.out = None

    def bad(self, what):
        self.out["problems"].append(what)

    def switch(self, ev):
        """The same settings the GM panel writes."""
        cfg = json.loads(self.config.read_text(encoding="utf-8"))
        timer = cfg.setdefault("timer", {})
        for k in ("event_id", "region", "stop_at"):
            timer.pop(k, None)
        cfg.setdefault("crisisV2", {}).pop("season", None)
        if ev is None:
            timer["set_server_time"] = "-1"
        else:
            dated = ev[self.c.region]
            timer.update(set_server_time=str(dated["ts"]), event_id=ev["id"], region=self.c.region)
            if dated.get("stop_at"):
                timer["stop_at"] = dated["stop_at"]
            if ev.get("crisisV2Season"):
                cfg["crisisV2"]["season"] = ev["crisisV2Season"]
        self.config.write_text(json.dumps(cfg, ensure_ascii=False, indent=4), encoding="utf-8")
        self.c.admin("/admin/reload")
        self.refill()
        self.g = Game(self.c)

    def refill(self):
        self.c.sql(f"UPDATE account SET user=JSON_SET(user,'$.status.ap',900,'$.status.diamondShard',900000,'$.status.gold',9000000) WHERE uid={int(self.c.uid)}")

    def play_all(self, wanted, opening):
        """Plays what is open until nothing new opens, like a player working through the event."""
        left, done = dict(wanted), 0
        squad = slots_of(self.g.me["troop"]["squads"]["0"])
        while True:
            have = self.g.me["dungeon"]["stages"]
            ready = [s for s in left if s in have]
            if not ready:
                break
            for sid in ready:
                left.pop(sid)
                if done % 12 == 0:
                    self.refill()
                try:
                    if not wanted[sid].get("levelId"):      # a story: watched, not fought
                        r = self.c.call("/quest/finishStoryStage", {"stageId": sid})
                        if ok(r):
                            merge(self.g.me, r["playerDataDelta"].get("modified", {}))
                            done += 1
                        else:
                            self.bad(f"story {sid} can't be finished: {why(r)}")
                        continue
                    r = self.g.start(sid, squad)
                    if not ok(r):
                        self.bad(f"{sid} does not start: {why(r)}")
                        continue
                    r = self.g.finish(sid, squad)
                    if not ok(r):
                        self.bad(f"{sid} can't be won: {why(r)}")
                        continue
                    done += 1
                except GameDataException as e:
                    self.bad(f"{sid}: the game would stop: {e}")
                except RuntimeError as e:
                    self.bad(f"{sid}: {e}"[:200])
        for sid in left:
            self.bad(f"{sid} never opened (needs {[(x['stageId'], x['completeState']) for x in left[sid].get('unlockCondition') or []]})")
        self.out["stages"] = f"{done}/{len(wanted)}"
        return done

    def announcement(self, ev):
        host = "ak-webview.hypergryph.com" if self.c.region == "cn" else "ark-us-announce-api.arknights.global"
        r = self.c.call("/api/game/bulletinList?target=Windows", method="GET", headers={"X-Lark-Host": host})
        name = ev["nameEn"] if self.c.region == "en" else ev["nameCn"]
        if name and name not in json.dumps(r, ensure_ascii=False):
            self.bad("no announcement")

    def banners(self, ev):
        for pool in ev["banners"]:
            try:
                r = self.c.call("/gacha/getPoolDetail", {"poolId": pool})
                if not (r.get("detailInfo") or {}).get("availCharInfo"):
                    self.bad(f"banner {pool} has no operators")
                r = self.c.call("/gacha/advancedGacha", {"poolId": pool, "useTkt": 0, "itemId": None})
                if not ok(r) or not r.get("charGet"):
                    self.bad(f"banner {pool} can't be pulled: {why(r)}")
            except RuntimeError as e:
                self.bad(f"banner {pool}: {e}"[:200])

    def packs(self, ev):
        r = self.c.call("/shop/getGPGoodList", {})
        n = sum(1 for g in json.dumps(r).split('"goodId"')) - 1
        self.out["packs listed"] = n
        if n <= 0:
            self.bad("pack shop is empty")

    def gifts(self, ev):
        now = ev[self.c.region]["ts"]
        for act, info in ACT["basicInfo"].items():
            if act != ev["id"] and not info["startTime"] <= now < info["endTime"]:
                continue
            node = (self.g.me["activity"].get(info["type"]) or {}).get(act)
            if node is None:
                continue
            if info["type"] == "CHECKIN_ONLY":
                r = self.c.call("/activity/getActivityCheckInReward", {"activityId": act, "index": 0})
            elif info["type"] == "LOGIN_ONLY":
                r = self.c.call("/activity/loginOnly/getReward", {"activityId": act})
            else:
                continue
            state = node.get("history") or node.get("reward")
            if not ok(r) and state not in (0, [0]) and r.get("error") is None:
                self.bad(f"gift {act}: {why(r)}")
            self.out.setdefault("gifts", []).append(f"{act}: {'ok' if ok(r) else why(r)}")

    def missions(self, act):
        ids = MISSIONS.get(act)
        if not ids:
            return
        self.g = Game(self.c)
        have = (self.g.me["mission"]["missions"].get("ACTIVITY") or {})
        missing = [m for m in ids if m not in have]
        if missing:
            self.bad(f"{len(missing)} of {len(ids)} missions are not in the account")
        full = [m for m in ids if m in have and have[m].get("state") != 3 and have[m].get("progress")
                and all(p["value"] >= p["target"] for p in have[m]["progress"])]
        if full:
            r = self.c.call("/activity/confirmActivityMissionList", {"actId": act, "missionIds": full})
            if not ok(r):
                self.bad(f"missions don't pay: {why(r)}")
        self.out["missions"] = f"{len(have.keys() & set(ids))}/{len(ids)} listed, {len(full)} finished and paid"

    def shop(self, act, kind):
        sid = "shop_" + act
        if sid not in SHOPS:
            self.out["shop"] = "no goods list"
            return
        self.c.sql(f"UPDATE account SET user=JSON_SET(user,'$.activity.{kind}.{act}.coin',99999) WHERE uid={int(self.c.uid)}")
        r = self.c.call("/templateShop/getGoodList", {"shopId": sid})
        goods = [x for g in ((r.get("data") or {}).get("shopGroup") or {}).values() for x in g["shopGood"].values()]
        bought = 0
        for x in goods:
            r = self.c.call("/templateShop/buyGood", {"shopId": sid, "goodId": x["goodId"], "count": 1})
            if r.get("error"):
                self.bad(f"shop {x['goodId']}: {why(r)}")
            else:
                bought += 1
        if not goods:
            self.bad("event shop is empty")
        self.out["shop"] = f"{bought}/{len(goods)} goods bought"

    def crisis(self, ev):
        info = self.c.call("/crisisV2/getInfo", {})
        season = (info.get("info") or {}) if isinstance(info, dict) else {}
        maps = season.get("mapStageDataMap") or {}
        if not maps:
            self.bad(f"the season offers no maps: {str(info)[:120]}")
            return
        won = 0
        squad = {"squadId": "0", "name": "", "slots": slots_of(self.g.me["troop"]["squads"]["0"])}
        for m in maps:
            r = self.c.call("/crisisV2/battleStart", {"mapId": m, "runeSlots": [], "squad": squad, "assistFriend": None})
            if not ok(r):
                self.bad(f"{m} does not start: {why(r)}")
                continue
            data = {"battleId": r["battleId"], "completeState": 3, "killCnt": 5, "battleData": {"stats": {"charList": {}, "killedEnemiesCnt": 1}}}
            r = self.c.call("/crisisV2/battleFinish", {"mapId": m, "data": self.c.battle_data(data), "battleData": {"isCheat": "", "completeTime": 60, "stats": {}}})
            if not ok(r):
                self.bad(f"{m} can't be won: {why(r)}")
                continue
            won += 1
        self.out["stages"] = f"{won}/{len(maps)}"

    def archive(self, ev):
        act = ev["id"]
        blocks = [k for k, r in RETRO["retroActList"].items() if act in (r.get("linkedActId") or [])]
        for b in blocks:
            r = self.c.call("/retro/unlockRetroBlock", {"retroId": b})
            if not ok(r) and not (self.g.me["retro"]["block"].get(b) or {}).get("open"):
                self.bad(f"{b} does not unlock: {why(r)}")
        self.g = Game(self.c)
        self.play_all({k: s for k, s in RETRO["stageList"].items() if RETRO["zoneToRetro"].get(s["zoneId"]) in blocks}, True)

    def event(self, ev):
        dated, act = ev[self.c.region], ev["id"]
        self.out = {"id": act, "name": ev["nameEn"], "region": self.c.region, "status": dated["status"], "problems": []}
        began = time.time()
        steps = [lambda: self.switch(ev), lambda: self.announcement(ev), lambda: self.banners(ev), lambda: self.packs(ev), lambda: self.gifts(ev)]
        kind = (ACT["basicInfo"].get(act) or {}).get("type")
        if dated["status"] == "Archive":
            steps.append(lambda: self.archive(ev))
        elif dated["status"] == "Full" and ev["category"] == "cc":
            steps.append(lambda: self.crisis(ev))
        elif dated["status"] == "Full":
            if kind != "SWITCH_ONLY":
                steps.append(lambda: act in (self.g.me["activity"].get(kind) or {}) or self.bad("the event is not in the account"))
                steps.append(lambda: self.play_all({k: s for k, s in STAGES.items() if s.get("zoneId") in ZONES.get(act, ())}, True))
                steps.append(lambda: self.missions(act))
                steps.append(lambda: self.shop(act, kind))
        for step in steps:
            try:
                step()
            except Exception as e:
                self.bad(f"{type(e).__name__}: {e} at line {traceback.extract_tb(e.__traceback__)[-1].lineno}"[:260])
        self.out["seconds"] = round(time.time() - began)
        return self.out


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("uid", type=int)
    p.add_argument("--region", default="cn")
    p.add_argument("--part", default="0/1")
    p.add_argument("--only")
    p.add_argument("--out")
    p.add_argument("--name", default="main")
    p.add_argument("--slot", type=int, default=0)
    p.add_argument("--runtime")
    a = p.parse_args()
    client = Client(a.uid, a.name, a.slot, a.region, a.runtime)
    client.region = a.region
    client.config = pathlib.Path(a.runtime or "runtime") / "test" / a.name / "server" / "config.json"
    player = Player(client)
    k, n = map(int, a.part.split("/"))
    picked = [e for e in CATALOG if not a.only or e["id"] in a.only.split(",")][k::n]
    results = []
    for e in picked:
        r = player.event(e)
        results.append(r)
        print(("ok   " if not r["problems"] else "BAD  ") + " | ".join(f"{x}: {y}" for x, y in r.items() if x not in ("problems", "name")), flush=True)
        for x in r["problems"][:8]:
            print("       -", x, flush=True)
        if a.out:
            pathlib.Path(a.out).write_text(json.dumps(results, ensure_ascii=False, indent=1), encoding="utf-8")
    player.switch(None)
    print(f"{sum(not r['problems'] for r in results)} of {len(results)} events without a problem")
