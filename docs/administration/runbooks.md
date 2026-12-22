# Diagnose and restore login

**Sentinel 2.2, Paper or Velocity.** Requires trusted console access on the instance
handling the login, sanitized startup logs and two test accounts. Result: confirmed
staff enforcement and regular-player access before traffic resumes.

## Doctor baseline

Run `sentinel status` and `sentinel doctor` on the console (`/sentinel doctor` for
an admitted admin). If unavailable, check the first startup error before allowing
joins. These are **illustrative** English lines from the message templates, with
formatting removed, not captured results:

```text
OK Database sqlite answers.
OK telegram is connected.
OK LimboAPI holds challenged players inside the proxy.
OK Player info forwarding: modern.
Errors: 0, warnings: 0.
```

For Paper expect `OK Challenged players wait in the login dialog.` instead of the
proxy checks. For the backend alternative expect `OK Challenged players wait on waiting.`
The identifiers below are `doctor.*` message keys. A healthy channel is not proof
that a specific private chat receives cards.

## Missing card

1. Check `sentinel info StaffTest`, `sentinel audit StaffTest` and the player's
   `/2fa history`. No challenge? Check [selectors](#permission-not-matching),
   [sessions](#stale-trusted-session) and whether primary login finished.
2. Verify Telegram is linked to that account, the private bot responds to `/help`,
   and `/notifications on` is set in that chat. Check `channels.disabled` and
   `channels.required-capability` (`push` or `push-or-code` for Telegram).
3. During a challenge use dialog Resend or `/2fa resend` after 15 seconds. Use only
   the latest live card. For `four-eyes`, also verify Discord `service-channel`,
   `admin-roles` and an independent reviewer. If delivery still fails check the
   first channel error, then [bot setup](#invalid-bot-setup).

## Invalid bot setup

1. `token-missing`: verify `telegram.enabled: true`, literal
   `token: ${SENTINEL_TELEGRAM_TOKEN}` and a **nonempty service environment**
   (check presence without printing values). Disable unused sample sections.
2. `channel-down`: inspect startup and polling errors. Check DNS, TLS, outbound
   HTTPS and `telegram.api-url`. Unauthorized: [rotate the credential](maintenance.md#credential-rotation).
   Polling conflict: remove the previous webhook or stop the other bot process.
   For Discord check guild membership, Server Members intent and DM permissions.
3. If `/link telegram` shows only a code, check that `bot-username` matches the
   token's bot username without `@`. Restart after correcting it. You can also
   send `/link <code>` privately to your bot.

## Observation versus enforcement

1. `observation` is for fresh setup only. An unlinked required account can pass.
   Existing links may still trigger a challenge. A [configured deployment](../getting-started/installation.md#startup-and-recovery)
   keeps enforcing enrollment when bots are unavailable.
2. Restrict joins. Resolve `token-missing` or `channel-down`; check `auth-disabled`
   and `policy-allow`. Restore `authentication.enabled: true`, storage `deny` and
   messenger `session-only` or `deny`. Restart and confirm a required **unlinked**
   tester is refused and a linked one is challenged after revocation.

## Permission not matching

1. Test the effective node while online: `lp user StaffTest permission check sentinel.require`
   on Paper or `lpv user StaffTest permission check sentinel.require` on Velocity.
   Also check `lpv user StaffTest permission check group.staff` for the network recipe.
   Check contexts, inherited wildcards and negative nodes on the correct side.
2. Compare with `authentication.required-for.permissions` and `.groups` in **config.yml**.
   Either match suffices on both platforms. With
   `staff-only: true`, links alone do not qualify. Use the [Paper recipe](../getting-started/paper.md)
   for linked dialog logins where permissions are unavailable.
3. Enroll before granting the narrowest matching permission. Restart after selector
   changes, revoke test sessions and reconnect both accounts.

## Waiting backend unavailable

1. `hold-missing`: compare `authentication.waiting-server` with the exact
   `velocity.toml` server name, or check the LimboAPI startup error and version.
   `hold-server` verifies registration only. From the proxy host test the configured
   endpoint, e.g. `nc -vz 127.0.0.1 25568`, then inspect backend forwarding errors.
2. Restore the [isolated backend](../getting-started/velocity.md#dedicated-waiting-backend)
   first, then restart Velocity. Never substitute a gameplay lobby. Resolve
   `forwarding-none` before admission. Confirm no gameplay before approval and
   successful transfer afterwards.

## Stale trusted session

1. Check `/2fa`, Telegram `/sessions` and `sentinel audit StaffTest` for session
   reuse. Review `sessions.sliding`, `trusted-duration`, binding and prefix lengths.
   A `/24` can match multiple IPv4 addresses. Check `challenge-when.no-session`
   and `new-network` before testing.
2. For suspected compromise freeze first (`sentinel freeze StaffTest`), verify
   identity independently and secure the primary and bot accounts. Run
   `sentinel revoke StaffTest` or have the owner use `/logout_all` in Telegram.
   Confirm zero sessions on the serving node. Never delete session rows manually.
3. Unfreeze only after resolving the incident. Reconnect from scratch and verify a
   fresh card; a backend switch is not a new login.

## Failed migration

1. Stop admission. Distinguish startup schema errors or `database-failed` from a
   CLI copy failure. Capture the first sanitized error, engine/version, free
   space, filesystem ownership, DB reachability and schema privileges.
2. Data writes roll back together. Keep all writers stopped, check the target
   if commit status is unclear, correct the cause and repeat the
   [preflight and copy](commands.md#moving-to-another-database) into an empty database.
3. For a failed schema upgrade stop all writers and [roll back](maintenance.md#rollback)
   the JARs and snapshot together. Never edit `sentinel_schema` to skip a step.

## Locked-out admin

1. Verify ownership out of band. Restrict ingress to the operator, check primary
   authentication, `sentinel bans`, `sentinel audit StaffTest` and account identity.
   Do not clear a justified freeze or ban. Recovery codes revoke sessions; they do
   not substitute for the login card.
2. If the known owner needs emergency access, use the **serving console only**:
   `sentinel bypass StaffTest 2`. The window is local, in memory, in minutes
   (1–1440). It skips second-factor and access checks, not bans or freezes, and
   issues no session. Keep the route private for the whole window.
3. Restore bot delivery, confirm the link, disconnect, let the window expire or
   restart, then revoke and reconnect normally. Check `admin.bypass` and
   `login.bypass` in audit. Do not disable authentication globally.

## Restore service

1. Validate database and primary identity, then forwarding and isolation, then
   holding and channel readiness. Investigate every unexpected doctor warning.
2. Verify denial and approval on a session-free staff login, check RegularTest
   against the selected recipe and confirm no emergency bypass remains.
3. Restore other nodes one at a time, reopen traffic and watch audit and delivery
   failures. Redact names, IDs, addresses, tokens, codes and connection strings
   before sharing evidence.
