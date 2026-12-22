# Something is wrong

## Look here first (host)

**1. Open the GM panel** (the host's control page).

**2. On the Home page, look at Health check.**

**3. Press What went wrong.** It explains recent problems in simple words. Passwords, e-mails and numbers are hidden, so you can send it to whoever helps you.

![GM panel home](img/panel-home.png)

If you joined a friend, you have no GM panel. Press **Details** in LocalArknights and show your friend.

## Common problems

| Problem | What to do |
|---|---|
| Windows blocks the app | Press **More info**, then **Run anyway** |
| Setup stops | Open it again and press **Install**. It carries on |
| "Something is missing" | Run `LocalArknights-Setup.exe` again. It repairs this |
| "I can't find the game" | Install it from its official launcher and open it once. Then press **PLAY** and show LocalArknights the file `Arknights.exe` |
| Windows asks for permission | Press **Yes**. The game needs it |
| "The game is open, but not through LocalArknights" | Close the game. Then press **PLAY** |
| The game says "network error" | Close the game. Press **PLAY** and wait until it is ready |
| Loading reaches 100%, then goes back to the start | Press the game's start button once more. It can happen the first time |
| The game wants an update | Update it with its official launcher. Then press **PLAY** again |
| "The server is asleep" | Your friend's PC is off, or LocalArknights is closed there |
| The invite link does not work | The link changes when the host restarts. Ask for the new one |
| Wrong name or PIN | After 5 wrong tries, wait 10 minutes |
| I forgot my PIN | Ask the host. In the GM panel: **Players**, then **Sign-in and PIN** |
| I got logged out | The same account logged in somewhere else. The newest login wins |
| An event does not show | Close the game fully and press **PLAY** again. Check that its card says **Full** for your game |
| A stage will not start | Host: in the GM panel, open **Settings**, turn off **Stage level cap** and press **Save** |
| I want the official servers back | Close LocalArknights, then open the game |

Still stuck? Open an [issue](../../../issues) (a message to the makers on GitHub) and say what you pressed and what you saw. Never post your invite link, PIN, login card or log files.

## Removing LocalArknights

Close the game and LocalArknights first.

**Remove the certificate** (the small file that lets your PC answer the game):

**1. Press the Windows key, type `certlm.msc` and press Enter.**

**2. Press Yes** when Windows asks.

**3. Open Trusted Root Certification Authorities, then Certificates.**

**4. Right-click `mitmproxy` and press Delete.**

LocalArknights adds it again the next time you press PLAY.

**Remove the program:** delete its folder (usually `C:\LocalArknights`) and the desktop icon.

> **Careful, host:** your saves and your friends' saves are inside that folder. Deleting it deletes them.

---

[Front page](../README.md) · [Play by myself](play-alone.md) · [Join a friend](join.md) · [Host for friends](host.md) · [Switch events](events.md) · [Phones](phones.md) · [Something is wrong](fix.md) · [How it works](how-it-works.md) · [What we added](changes.md)
