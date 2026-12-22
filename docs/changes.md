# What we added

The original project is [loongling/LocalArknights](https://github.com/loongling/LocalArknights). loongling made the server. This list is what this copy (a "fork") adds or changes.

## What the marks mean

| Mark | Meaning |
|---|---|
| **Works** | It passed our checks on a test server |
| **Partly** | Something is missing or not yet tried. Read the note |
| **CN only** | Only in the China (Chinese) game |
| **Not possible** | We tried, and it cannot be done |

> **Please know:** most of this has **not yet been tried in the real game**, only on a test server. Tell us if something does not match.

## Playing and joining

| Feature | Mark | Note |
|---|---|---|
| Global (English) Windows game | Works | |
| One save for the China and Global games | Works | Things that exist only in China stay hidden in Global, and are not lost |
| One setup program and one PLAY button | Partly | Not yet tried on a brand new PC |
| App updates itself | Partly | Not yet tried with a real download from GitHub |
| Invite links, accounts with a PIN | Partly | Not yet tried from a second PC |
| Player page (friends manage only their own account) | Works | |
| Combine two accounts | Works | Shows a preview first. The host can undo it. Long lists, such as old run history, are not joined |
| Phones and tablets | Partly | Not tried on a real phone. See [phones](phones.md) |

## The host's control page (GM panel)

| Feature | Mark | Note |
|---|---|---|
| New design: events, players, operators, items, story, friends, settings | Works | Opens only on the host's PC |
| Health check and "What went wrong" page | Works | |
| Save backups, mail to players, undo | Works | |

## The game world

| Feature | Mark | Note |
|---|---|---|
| Switch events | Partly | Of 142 events: in the China game 23 are Full and 44 are in the Archive. In the Global game 22 are Full and 40 are in the Archive. See [switch events](events.md) |
| Event banners, free packs and announcements | Partly | Some events lack a few parts. Packs from before October 2024 may not show |
| Operators from stories | Works | Kestrel cannot be earned by playing yet. The host can give Kestrel in the GM panel. Operators from Reclamation Algorithm endings are not yet tried in real play |
| Recruitment gives only 1-star robots | Works | The host can turn it off in Settings. Other operators come from stories and banners |
| Stage level cap (level limit for a battle) | Works | Not for a friend's support unit. The host can turn it off |
| Game data follows game updates | Works | A big game update can still need a new LocalArknights version |
| "What's new" notice in the game | Partly | Not yet seen in the real game |
| More menus answer properly: extra stories, extra-hard stage rewards, event maps | Partly | Some of these have only been checked without the game |
| Old events whose files are gone | Not possible | The real game only takes a file list signed by the game's maker. Their stories stay readable |

## Fixes

| Fix | Mark | Note |
|---|---|---|
| Stage crash with the level cap on | Partly | Not yet confirmed in the real game |
| Frozen clock when an event was selected | Works | |
| Three-star reward could be paid more than once | Works | |
| Social page showed a post that was not from the game | Works | |
| Passwords and PINs were written into log files | Works | |

## Big game modes

These come mostly from loongling's project.

| Mode | Mark | Note |
|---|---|---|
| Integrated Strategies (a run-based mode with random maps) | Partly | Chances and maps may differ from the official game. The sixth theme is hidden in Global until Global has it |
| Reclamation Algorithm (a survival and base-building mode) | Partly | Both versions answer the game, but have not been played through. The newer one is in the China game only |
| Stronghold Protocol (a team strategy mode) | CN only | Made by the original author. Not tried by us |

## Not included

- Weekly missions in the Global game.
- The Monster Hunter crafting exchange.
- Some mini-games of old events.
- A shop and missions for Contingency Contract seasons.

---

[Front page](../README.md) · [Play by myself](play-alone.md) · [Join a friend](join.md) · [Host for friends](host.md) · [Switch events](events.md) · [Phones](phones.md) · [Something is wrong](fix.md) · [How it works](how-it-works.md) · [What we added](changes.md)
