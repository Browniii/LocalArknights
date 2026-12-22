"""One account, two games: buys packs and changes small things in one game and checks them in the other.

    python tools/test_server.py reset && python tools/test_server.py up && python tools/test_sync.py [runtime path]

Runs against the test copy only. Uses the two real saves that are in it, so nothing private is printed.
"""
import json
import pathlib
import re
import sys
import urllib.request

from test_client import CN_HOST, EN_HOST, Client

sys.stdout.reconfigure(encoding="utf-8")
CN, EN = 10000002, 10000004
PIN = "482915"
failed = []


def check(what, ok, extra=""):
    print(("  ok    " if ok else "  WRONG ") + what + ("" if ok else f"   {str(extra)[:300]}"))
    if not ok:
        failed.append(what)


def refused(client, path, body=None):
    try:
        client.call(path, body)
        return False
    except RuntimeError as e:
        return "HTTP 401" in str(e)


RUNTIME = sys.argv[1] if len(sys.argv) > 1 else None
here = Client(CN, runtime=RUNTIME)
mark = "test-mark-" + "0123456789abcdef" * 2
(here.runtime / "test/main/here_mark.txt").write_text(mark)
HOME = {"X-Lark-Here": mark}
names = dict(line.split("\t") for line in here.sql("SELECT uid, name FROM account_login").splitlines())
check("the e-mail leads to the account with the save", str(EN) in names, list(names))
tokens = dict(line.split("\t") for line in here.sql("SELECT uid, token FROM account_login").splitlines())


class Game(Client):
    """A game that signs in the way the real ones do."""
    def __init__(self, region):
        super().__init__(CN, region=region, runtime=RUNTIME)
        self.region = region

    def sign_in(self, name, pin, headers=None):
        self.secret = None
        if self.region == "cn":
            r = self.call("/user/auth/v1/token_by_phone_password", {"phone": name, "password": pin}, headers=headers)
            token = (r.get("data") or {}).get("token")
        else:
            r = self.call("/yostar/get-auth", {"Account": name, "Code": pin}, headers=headers)
            token = (r.get("Data") or {}).get("Token")
        if not token:
            return None
        return self.start(token, headers)

    def start(self, token, headers=None):
        self.secret = None
        g = self.call("/u8/user/v1/getToken", {"extension": {"code": token}}, headers=headers)
        if g.get("result") != 0:
            return None
        r = self.call("/account/login", {"token": g["token"], "platform": 2, "networkVersion": "5", "assetsVersion": "", "clientVersion": ""}, headers=headers)
        self.secret, self.uid = r["secret"], r["uid"]
        return self.call("/account/syncData", {"platform": 2})["user"]

    def buy_pack(self, store_id, good_id):
        o = self.call("/pay/createOrder", {"goodId": good_id, "storeId": store_id})["orderId"]
        for _ in range(8):
            if self.call(f"/pay/order/v1/state?orderId={o}", method="GET").get("status") == 0:
                break
        return self.call("/pay/confirmOrder", {"orderId": o})

    def left(self, good_id):
        return self.call("/shop/getGoodPurchaseState", {"goodIdMap": {"GP": [good_id]}})["result"].get(good_id)


def bought(user, kind):
    return {i["id"]: i["count"] for i in user["shop"]["GP"][kind]["info"]}


cn, en = Game("cn"), Game("en")

print("signing in")
check("an old token does not work from outside", cn.start(tokens[str(CN)]) is None)
check("an old token still works on the host PC", bool(cn.start(tokens[str(CN)], HOME)))
check("no PIN yet: refused from outside", cn.sign_in(names[str(CN)], PIN) is None)
check("the host PC sets the first PIN", bool(cn.sign_in(names[str(CN)], PIN, HOME)))
check("the PIN works from outside", bool(cn.sign_in(names[str(CN)], PIN)))
check("a wrong PIN is refused", cn.sign_in(names[str(CN)], "000000") is None)
check("EN sets its PIN too", bool(en.sign_in(names[str(EN)], PIN, HOME)) and int(en.uid) == EN)

print("combining the two (test copy)")
before = {u: json.loads(here.sql(f"SELECT user FROM account WHERE uid={u}")) for u in (CN, EN)}
p = here.admin("/admin/account/combine-preview", body={"keep": CN, "other": EN})
check("preview", p["code"] == 200, p)
print("        ", {k: v for k, v in p["preview"]["combined"].items() if k != "name"})
m = here.admin("/admin/account/combine", body={"keep": CN, "other": EN})
check("combined", m["code"] == 200, m)
u = here.admin("/admin/account/combine-undo", body={"id": m.get("id")})
after = {u: json.loads(here.sql(f"SELECT user FROM account WHERE uid={u}")) for u in (CN, EN)}
check("undo puts both back exactly", u["code"] == 200 and before == after, u)
m = here.admin("/admin/account/combine", body={"keep": CN, "other": EN})
check("combined again", m["code"] == 200, m)

GP = [g["goodId"] for g in json.loads((pathlib.Path(__file__).parent.parent / "LocalArknights_rootlocation/data/shop/GPGoodList.json")
      .read_text(encoding="utf-8"))["oneTimeGP"]][:2]          # this save has bought them all, so two become free again
left = [i for i in here.save()["shop"]["GP"]["oneTime"]["info"] if i["id"] not in GP]
here.sql(f"UPDATE account SET user = JSON_SET(user, '$.shop.GP.oneTime.info', CAST('{json.dumps(left)}' AS JSON)) WHERE uid={CN}")

print("same save in both games")
c = cn.sign_in(names[str(CN)], PIN)
check("CN signs in", bool(c) and int(cn.uid) == CN)
old = cn.secret
e = en.sign_in(names[str(EN)], PIN)
check("EN opens the same account", bool(e) and int(en.uid) == CN)
check("the CN game is asked to sign in again", refused(cn, "/user/changeResume", {"resume": "late"}))
check("a late save from it changes nothing", here.save()["status"].get("resume") != "late")
cn_only = set(json.loads((pathlib.Path(__file__).parent.parent / "LocalArknights_rootlocation/data/excel_en/cn_only.json").read_text(encoding="utf-8"))["ids"])
seen = {x["charId"] for x in e["troop"]["chars"].values()}
check("EN sees no CN-only operator", not seen & cn_only, seen & cn_only)
check("CN keeps them all", len(here.save()["troop"]["chars"]) >= len(c["troop"]["chars"]))
for k in ("gold", "androidDiamond", "diamondShard", "level", "nickName", "gachaTicket"):
    check(f"same {k}", c["status"].get(k) == e["status"].get(k), (c["status"].get(k), e["status"].get(k)))

print("bought in EN, seen in CN, and the other way round")
goods = {g["product_id"]: g["store_id"] for g in json.loads((pathlib.Path(__file__).parent.parent
         / "LocalArknights_rootlocation/data/shop/AllProductList.json").read_text(encoding="utf-8"))["productList"]}
free = [g for g in GP if g in goods and g not in bought(c, "oneTime")]
print("         packs:", free)
r = en.buy_pack(goods[free[0]], free[0])
check("EN buys a pack", r.get("result") == 0, r)
gold_en = here.save()["status"]["gold"]
r2 = en.call("/user/changeResume", {"resume": "written in EN"})
c = cn.sign_in(names[str(CN)], PIN)
check("CN shows the pack as bought", bought(c, "oneTime").get(free[0]) == 1, bought(c, "oneTime"))
check("CN has nothing left of it", cn.left(free[0]) in (0, None), cn.left(free[0]))
check("buying it again in CN gives nothing", cn.buy_pack(goods[free[0]], free[0]).get("result") != 0)
check("CN has the rewards", c["status"]["gold"] == gold_en)
check("CN shows the text written in EN", c["status"].get("resume") == "written in EN", c["status"].get("resume"))
monthly = "GP_gM_97_M_2"
if monthly in goods and monthly not in bought(c, "monthly"):
    r = cn.buy_pack(goods[monthly], monthly)
    check("CN buys a monthly pack", r.get("result") == 0, r)
r = cn.buy_pack(goods[free[1]], free[1]) if len(free) > 1 else {"result": 0}
check("CN buys another pack", r.get("result") == 0, r)
cn_save = here.save()
e = en.sign_in(names[str(EN)], PIN)
check("EN shows every pack as bought", all(bought(e, k) == bought(cn_save, k) for k in ("oneTime", "monthly", "weekly")),
      [bought(e, k) for k in ("oneTime", "monthly", "weekly")])

print("small things")
squad = e["troop"]["squads"]["0"]
en.call("/quest/squadFormation", {"squadId": "0", "slots": squad["slots"], "changeSkill": 0})
now = here.save()
check("saving a squad in EN keeps CN-only operators in it", now["troop"]["squads"]["0"]["slots"] == cn_save["troop"]["squads"]["0"]["slots"],
      (now["troop"]["squads"]["0"]["slots"], squad["slots"]))
same = [k for k in now if k not in ("troop", "status", "pushFlags", "event", "mission", "building") and now[k] != cn_save.get(k)]
check("nothing else changed by signing in to EN", not same, same)
check("no operator lost", set(cn_save["troop"]["chars"]) == set(now["troop"]["chars"]))
mails = en.call("/mail/getMetaInfoList", {"from": 0})["result"]
check("EN reads its mail list", isinstance(mails, list))

# the social tab: the game trades its sign-in for a one-day pass, and the page signs in with that
SOCIAL = "/sub-server/communication-channel/api"
here.secret = None                  # the page is a web page: it has no game session
check("CN signs in again", bool(cn.sign_in(names[str(CN)], PIN)))      # the newest sign-in wins, and that was EN
login = here.sql(f"SELECT token FROM account_login WHERE uid={CN} AND LOWER(region)='cn' LIMIT 1").strip()
code = here.call("/user/oauth2/v2/grant", {"token": login, "type": 0}, headers=HOME)["data"]["code"]
day_pass = here.call("/u8/user/v1/getToken", {"extension": {"code": code}}, headers=HOME)["token"]
r = here.call(SOCIAL + "/auth/token", {"token": day_pass}, headers=HOME)
check("the social tab signs in", r.get("code") == 0 and str(r["data"]["uid"]) == str(CN), r.get("code"))
r = here.call(SOCIAL + "/auth/token", {"token": "0" * 32}, headers=HOME)
check("the social tab refuses a made-up pass", r.get("code") != 0, r)
page = urllib.request.urlopen(f"http://127.0.0.1:{here.http}/page/communication-channel", timeout=20).read().decode("utf-8", "replace")
files = re.findall(r'(?:src|href)="([^"]+\.(?:js|css))"', page)
broken = []
for f in files:
    try:
        f = f if f.startswith("http") else f"http://127.0.0.1:{here.http}{f}"
        if len(urllib.request.urlopen(f, timeout=30).read()) < 100:
            broken.append(f)
    except OSError as e:
        broken.append(f"{f} {e}")
check(f"the social page loads its {len(files)} files", files and not broken, broken)

print("\nALL GOOD" if not failed else f"\n{len(failed)} WRONG: {failed}")
sys.exit(bool(failed))
