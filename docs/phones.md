# Phones and tablets

> **This part is for people who like to try things.** It is not tested on every phone. Playing on a Windows PC is much easier.

A phone cannot use the Windows app. It needs a small connection app instead, and the host has to help.

**What you do**
1. Get the official game from its store or website. Open it once, wait for the login screen, and close it.
2. Open your friend's invite link on the phone. Make your account and save your login card.
3. Ask your friend for your **phone settings**. Each person has their own.
4. Put the settings in the connection app (for example **Karing**) and turn it on.
5. Install the certificate your friend sends you. It lets their PC answer the game.
   - **iPhone:** Settings > General > VPN & Device Management > install it. Then Settings > General > About > Certificate Trust Settings > turn it on.
   - **Android:** many Android games ignore certificates that you add yourself. It may not work without extra steps.
6. Open the game and log in with your card.

**When you stop playing,** turn the connection app off. If you stop for good, remove the certificate too.

Only do this with a friend you trust. The certificate lets their PC read what the phone sends through this connection.

**What the host does:** each player's ID is in `runtime\sing-box\phone_ids.json`. Send each person only their own. When you remove a player, their ID stops working.
