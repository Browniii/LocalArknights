# Test everything — a checklist for the host

This is the list to run in the **real games** on this PC after a big update. It is in plain words. Tick each box.
After each game test, if something looks wrong, say what you saw and I'll read the logs.

Rules while testing:
- The launcher may be closed between tests, but the game and launcher should not both be open on two versions at once.
- Nothing here can hurt your real Arknights account; it never touches the official servers while the proxy is on.
- "Open the GM panel" means the **GM panel** button on the launcher.

---

## 0. Get ready
- [ ] Close Arknights and LocalArknights.
- [ ] Open LocalArknights. The bottom line should read: MySQL **on**, Game server **on**, Local proxy **on**.
- [ ] Press **PLAY**, click **Yes** once. Let the small download finish. The game reaches the title screen.

## 1. The things that broke before
- [ ] **3-1 (China):** start stage 3-1 with Amiya in the squad. The battle starts (no error).
- [ ] **3-1 again, with the level cap on:** GM panel → Settings → make sure the strict level cap is on → start 3-1. It still starts.
- [ ] **Social tab:** open the social media tab in the game. It loads, and shows only the game's own posts.
- [ ] **Clock:** check the time in the base is today's time, and sanity is refilling.

## 2. One account on China and Global
- [ ] Sign in to **China (CN)**, note your level, gold, and a few operators.
- [ ] Close it, sign in to **Global (EN)**. Same save: same level, gold, operators (minus any China-only ones).
- [ ] Buy a free pack in EN. Close, open CN: the pack shows as already bought.
- [ ] Change a squad in EN, then open CN: the squad is the same, and China-only operators kept their slots.

## 3. Events (do a few from each kind)
Open the **GM panel → Events**. Pick one card of each colour and press **Start event**, restart the game, look at it, then **Back to live time**.
- [ ] A **Full** event (e.g. act55side): its page, stages, shop and banner all show.
- [ ] An **Archive** event: its stages are reachable from the archive.
- [ ] A **Story only** event: you can read the story.
- [ ] A **Needs files** event: the panel warns it can't fully open (this is expected — see events guide).
- [ ] After **Back to live time**: your progress and items are unchanged.

## 4. Operators from stories
- [ ] Clear a story stage whose operator you don't own yet: the operator drops on the results screen.
- [ ] Read a story in the Archive for an operator you don't own: you get the operator (popup or mail).
- [ ] The same operator is never given twice.

## 5. Recruitment
- [ ] GM panel → Settings → "recruitment gives a robot" on. Do a recruitment: you get a random 1-star robot.
- [ ] Turn it off: recruitment behaves normally again.

## 6. The main menus (open each, look for errors)
- [ ] Base, shop, gacha banner, missions, mail, Integrated Strategies, Reclamation Algorithm, Stronghold Protocol, Contingency Contract.

## 7. Updates and the "what's new" notice
- [ ] On first launch of a new version, the "What's new" notice pops up once (English on EN, Chinese on CN).
- [ ] GM panel → Home: the health check is green, or lists what's wrong in plain words.

## 8. Joining (needs a second PC and a phone — do when you can)
- [ ] From another PC, open the invite link and follow the steps with nothing but the link.
- [ ] A phone on mobile data signs in and plays.

## 9. Before combining your two real accounts
- [ ] GM panel → merge: look at the **preview** first. Only confirm it after you're happy.

---

When all of section 0–7 pass on both China and Global, the big update is good to go live.
