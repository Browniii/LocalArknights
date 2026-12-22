# How it works

## The short version

The game normally talks to the official servers. While LocalArknights is open, the game talks to a program on your PC (or your friend's PC) instead. The files in the game's folder are not changed.

```mermaid
flowchart LR
  G[Official game] --> P[Local proxy on your PC]
  P -->|game requests| S[LocalArknights server]
  P -->|game files| O[Official download servers]
  S --> D[(Your saves)]
```

## The parts

- **The game** comes from its official launcher or store.
- **The local proxy** is a small helper program. It sends the game's requests to the server. Game files still come from the official servers.
- **The certificate** is a small file made on your PC. Windows has to trust it so the proxy can read the game's requests.
- **The server** answers like the official one: battles, base (your building where operators work), headhunting (the random draw for new operators), shop and mail. An **operator** is a playable character.
- **The database** keeps the saves. It answers only to the PC it runs on.
- **The GM panel** is the host's control page. It answers only to the host's PC.
- **The tunnel** (Cloudflare) lets friends reach the server without changing router settings.

## One account, two games

The China and Global games use the same save. Some things exist only in the China game. The server keeps them in your save and hides them from the Global game, so nothing is lost when you switch. Packs you got count in both.

If both games are open, the newest login wins.

## Stage level cap

A **stage** is one battle level. It can have a highest operator level, like in the real game. The server sends lower levels for that battle only. Your saved levels do not change.

If your chosen skill or module (an extra upgrade) needs a higher level than the stage allows, the operator keeps the level it needs. Example: an operator using their third skill fights at Elite 2 (their second promotion), level 1.

A friend's support unit (an operator you borrow for a battle) is not lowered.

## Operators from stories

When you clear certain stages, you get the operators who appear in that story. You see them on the results screen, like item drops. Stories without a battle send them by mail.

![Story operators](img/panel-story.png)

## Events

Switching an event moves the server's date to that event's days, and opens its page, banner and packs. It does not break sanity (your energy for playing), base timers or daily resets. See [switch events](events.md).

## Updates

- **The game** updates through its official launcher.
- **Game data** on the server (names, stages, items) can update by itself. If new data is broken, the old data stays.
- **LocalArknights** updates itself when you open it, never while you play. It checks each download first.
- A big game update can change how the game talks to its server. Then LocalArknights needs a new version too.

## Does it work without the internet?

Do not count on it. The server and your saves are on your PC (or your friend's). But the game still checks its files with the official download servers when it starts, so have the internet on.

---

[Front page](../README.md) · [Play by myself](play-alone.md) · [Join a friend](join.md) · [Host for friends](host.md) · [Switch events](events.md) · [Phones](phones.md) · [Something is wrong](fix.md) · [How it works](how-it-works.md) · [What we added](changes.md)
