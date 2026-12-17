# Troubleshooting by symptom and doctor key

**Sentinel 2.2 (expected) · Paper or Velocity.** With console access, run `sentinel doctor`
and `sentinel status` where Sentinel is installed. Use the tables to identify the next
safe change. If startup failed, begin with the first Sentinel error in the log.

## Symptoms

| What happened | Probable cause | Verify | Smallest safe fix |
| --- | --- | --- | --- |
| Waiting, but no card | Bot cannot send private messages | Check `/2fa` links and [prompt logs](logging.md#debug-mode) for the channel | Open the bot chat, allow DMs and use `/2fa resend` where available |
| Staff bypass the prompt | Existing trusted session | Check `sentinel info <player>` and `ValidSession` in the gate log | Run `/2fa logout-all` on the test account and reconnect |
| Still no prompt | Permission or group mismatch | Check `NotRequired` and effective `sentinel.require` on Paper or the proxy, not a backend | [Link first](../getting-started/staff-rollout.md#first-link), then grant the node there |
| Admin locked out | No usable factor | Verify identity independently and check `sentinel audit <player>` for a freeze or ban | For an outage, use [brief console access](commands.md#emergency-access) and restore the channel |
| Velocity drops players despite `hold-server` | Registered backend is offline | Test reachability from the proxy; registration alone is insufficient | Restore the isolated waiting backend |
| Startup stops during migration | Wrong DB privileges or incompatible schema | Check the first migration error against the target release notes | Stop writers, preserve the database and [follow rollback steps](upgrade.md) |

## Doctor findings

These are the keys under `doctor` in `lang/en.yml`. Match the translated message
if your build prints only the text. Recheck after each change; restart for bot or
waiting location changes.

| Key and symptom | Probable cause | Verify | Smallest safe fix |
| --- | --- | --- | --- |
| `database-failed` · query failed | Storage unavailable | Compare `config.yml` → `storage` with the service or file permissions | Restore access to the existing database |
| `token-missing` · enabled bot has no token | Empty environment variable | Check variable presence in the service environment without printing it | Set the referenced variable or disable the unused bot in [messengers.yml](../configuration/messengers.md) |
| `channel-down` · bot offline | Rejected credentials or missing bot permissions | Check the channel startup error | Correct the rejected setting or missing permission |
| `observation` · required unlinked players pass | Fresh setup | Check [deployment mode](../getting-started/installation.md#startup-and-recovery) | Configure a working bot and restart before requiring links |
| `auth-disabled` · nobody challenged | Gate switched off | Check `authentication.enabled` | After enrollment, set it to `true` |
| `policy-allow` · login during outage | Fail-open policy | Check the reported `authentication.failure-policy` path | Restore the dependency, then review [failure behavior](../configuration/config.md#authentication) before tightening |
| `four-eyes` · second approval fails | Missing Discord channel or roles | Check `discord.service-channel` and `discord.admin-roles` | Set the missing [channel or role IDs](../features/four-eyes.md#configuration) |
| `hold-missing` · no Velocity waiting location | No LimboAPI or unknown backend | Compare `authentication.waiting-server` with `velocity.toml` | Set the registered isolated backend name or install compatible LimboAPI |
| `forwarding-none` · wrong backend identity | Velocity forwarding disabled | Check `player-info-forwarding-mode` and backend settings | Configure matching modern forwarding on both sides before reopening |
| `offline-unprotected` · no primary login | Missing password integration | Check [AuthMe or LimboAuth](../features/auth-integrations.md) detection | Restore primary authentication before admitting players |
| `dialog-fallback` · Paper holds in world | Dialog API unavailable | Check [Paper version](../getting-started/compatibility.md) | Verify the in-world hold or upgrade if dialogs are required |

## Report a missing card

1. Reproduce once with a test account. Note whether the player waited or entered directly.
2. Share only the Sentinel, Java and platform versions, messenger type, doctor key and
   severity, and whether a retry worked. Omit raw logs, IDs, IPs, tokens and codes.
3. Use [issues](https://github.com/MrRoxandi/Sentinel/issues/new/choose) for delivery
   problems or the [security policy](../../SECURITY.md) for suspected bypasses.

Next: [repeat the two-account check](../getting-started/staff-rollout.md#check-enforcement).
