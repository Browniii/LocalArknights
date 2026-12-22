# Phones and tablets

> **Not tested on any phone yet.** These steps are for people who like to try things. A Windows PC is much easier.

A phone cannot use the Windows app. It needs a **connection app** that sends the game to the host's PC. The **host** is the friend whose PC runs the game world.

## Before you start

The setup program does **not** prepare phones. Ask your host first whether they can give you phone settings. Setting this up needs technical skill.

> **Trust matters here.** You will install the host's **certificate** (a small file that lets their PC answer in place of a website). It is not limited to the game. While the connection app is on, their PC can read what your phone sends through it. Only do this with a friend you trust completely.

> **Never type your real Arknights password**, on any page or in the game.

## Steps

**1. Get the official game** from its store or website.

**2. Open the game once, and close it at the login screen.** Do not log in.

**3. Open your host's invite link on the phone.**

**4. Make your account** and save your **login card** (it shows what to type in the game).

**5. Ask your host for your phone settings.** Each person has their own.

**6. Put the settings in a connection app** (for example **Karing**).

**7. Install the certificate your host sends you.**

- **iPhone or iPad:** open **Settings > General > VPN & Device Management** and install it.
- **iPhone or iPad, second part:** open **Settings > General > About > Certificate Trust Settings** and turn it on.
- **Android:** many Android games ignore certificates that you add yourself. It may not work at all.

**8. Turn the connection app on.**

**9. Open the game and log in with your login card.**

## When you stop playing

- Turn the connection app off.
- If you stop for good, remove the certificate too.

## For the host

On your home Wi-Fi, a phone can use your PC as its proxy (port 8080). This starts after you have pressed **PLAY** once.

Away from home, phones need an extra "phone bridge" that you set up by hand. If you have it, each player's ID is in `runtime\sing-box\phone_ids.json`. Send each person only their own. When you remove a player, their ID stops working after you restart LocalArknights. Their account is blocked at once.

---

[Front page](../README.md) · [Play by myself](play-alone.md) · [Join a friend](join.md) · [Host for friends](host.md) · [Switch events](events.md) · [Phones](phones.md) · [Something is wrong](fix.md) · [How it works](how-it-works.md) · [What we added](changes.md)
