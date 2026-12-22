# Paper with SQLite and Telegram

**Expected:** standalone Paper 1.21.11, JDK 21, Sentinel 2.2. **Requires:** online mode,
console, LuckPerms for Bukkit, two non-op accounts and a private test server.
**Result:** staff must link; other players can opt in. SQLite stays on this host.

1. Stop Paper. Put the packaged `Sentinel-Paper-<version>.jar` in `plugins/` alongside
   LuckPerms. Replace `<version>` with the exact candidate version including any suffix;
   for example a build tagged `2.2.0-rc.1` would use `Sentinel-Paper-2.2.0-rc.1.jar`.
   Use one platform JAR, never a `-plain` build.
2. Follow [Telegram and files](../../examples/2.2/README.md#telegram-and-files) with
   `recipe=paper`, `data=plugins/Sentinel`. The [live config](../../examples/2.2/paper/config.yml)
   deliberately uses `staff-only: false` so voluntary links also get a challenge.
3. Start Paper. Check `plugins/Sentinel/sentinel.db`, then run `sentinel doctor`
   in the console. Expect SQLite, Telegram and dialog OK. Confirm `/help` in Telegram.
   [Resolve any discrepancies](../administration/runbooks.md) before granting permissions.
4. Join as RegularTest without a link: expect ordinary play. Join as StaffTest
   **before** assigning `sentinel.require`. If already required, use a fresh staging
   account. Follow [first link](#first-link), then disconnect.
5. In the Paper console:

   ```text
   lp user StaffTest permission set sentinel.require true
   lp user StaffTest permission check sentinel.require
   lp user RegularTest permission check sentinel.require
   sentinel revoke StaffTest
   ```

   Expect true only for StaffTest. This recipe leaves `required-for.groups` empty.
   An unlinked required account should be refused while Telegram is available.
6. Reconnect StaffTest. Deny the first card: expect disconnection. Reconnect and approve
   a fresh card within 90 seconds: expect entry. Reconnect from the same IP: expect no
   card while the session is valid. Space attempts across minutes to avoid rate limits.
   Repeat with a voluntarily linked RegularTest using a **different Telegram account**:
   expect a challenge after revocation, despite the missing permission.
7. Run the [recovery drill](#recovery-drill) and record the [release checks](../../examples/2.2/README.md#release-check).

## First link

1. In Minecraft run `/link telegram`. In the private chat with your own bot send
   `/link <code>` using the displayed code within five minutes. If a deep link is
   available, you can open it and tap Start instead. Never share the code.
2. Check the success reply and `/2fa` in game. Store the six one-use recovery codes
   offline. Do not include them in logs or screenshots.

## Where the player waits

On dialog-capable Paper (1.21.7+) linked accounts can wait before entering the world.
Permissions are unavailable there. Unlinked accounts are checked on join; older builds,
registered primary authentication and four-eyes use the in-world path. During an
in-world challenge verify that movement, chat, interaction and ordinary commands are
blocked. A dialog capability reported by doctor does not guarantee every join uses it.

## Recovery drill

1. On a disposable **already admitted** account with private command logging disabled
   or redacted, run `/2fa recover <unused-code>` in game. This consumes one code and
   revokes sessions; it does **not** approve a pending login or remove the link.
2. Reconnect and approve a fresh card. Check `/2fa` for one fewer code. Reuse should
   fail. Replace the test set with `/recovery` in the private bot chat and store it.
   If unable to enter, use [console recovery](../administration/runbooks.md#locked-out-admin).
