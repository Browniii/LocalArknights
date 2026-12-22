# How it works

**The short version:** the game normally talks to the official servers. While LocalArknights is open, it talks to a program on your PC (or your friend's PC) instead. The game itself is not changed.

```mermaid
flowchart LR
  G[Official game] --> P[Connection helper on your PC]
  P -->|game requests| S[LocalArknights server]
  P -->|game files| O[Official download servers]
  S --> D[(Your saves)]
```

## The parts
- **The game** comes from its official launcher or store. Nothing in its folder is edited.
- **The connection helper** (a proxy) sends the game's requests to the server. Files still come from the official servers.
- **The server** (Java) answers like the real one: battles, base, headhunting, shop, mail.
- **The database** (MySQL) keeps the saves. It answers only to this PC.
- **The GM panel** is the host's control page. It answers only to this PC.
- **The tunnel** (Cloudflare) lets friends reach the server without opening ports on your router.

## One account, two games
The China and Global games use the same save. Some things exist only in the China game. The server keeps them in your save but does not show them to the Global game, so nothing is lost when you switch. Packs you bought count in both.

## Stage level limits
A stage can have a highest level, like in the real game. The server sends lower levels for that battle only, and your real levels come back afterwards. Your save is never lowered. A friend's support unit cannot be lowered.

If a chosen skill or module needs a higher level than the stage allows, there are two ways, and the host picks one in **Settings > Strict level limits**: the operator uses a skill that fits (strict), or keeps the level the skill needs.

## Operators from stories
When you clear certain stages, you get the operator from that story. You see it on the results screen as a drop. Stories without a battle send it by mail.

![Story operators](img/panel-story.png)

## Events
Switching an event moves the server's clock to that event's days, and opens its page, banner and packs. Timers such as sanity and the base keep using the real time.

## Updates
- **The game** updates itself through its official launcher.
- **Game data** on the server (names, stages, items) can follow by itself. If new data is broken, the old data stays.
- **LocalArknights** updates itself when you open it, never while you play. It checks each download first.
- A big game update can change how the game talks to its server. Then LocalArknights needs a new version too.

## Does it work without the internet?
Partly. The server and saves are on your PC. But the game still checks its files with the official download servers when it starts, so plan on having the internet.
