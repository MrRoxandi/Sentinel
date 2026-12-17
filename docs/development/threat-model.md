# Threat model

Sentinel is a **second factor**. It decides whether a connection that already passed the
platform (an online-mode Mojang login, or a password plugin such as LimboAuth or AuthMe) may
enter, by asking a messenger account or an authenticator app the player linked earlier.

## What it protects against

| Threat | How |
| --- | --- |
| A leaked or guessed password on an offline-mode server | The login also needs a confirmation from the linked channel. |
| A stolen Minecraft account on an online-mode server, for example a staff account | Same: the attacker does not hold the linked messenger account. |
| An attacker who knows the password linking their own messenger | An account that already has a link can change links only after a confirmed login. |
| Replay of a link or recovery code | Codes are single-use, short-lived and stored only as SHA-256 hashes. TOTP codes are spent with every older code. |
| A decision from someone else's messenger account | A decision is accepted only from an account linked to that player. |
| Brute force of codes and login spam | Rate limits per player, network and channel account. |
| A compromised staff account approving its own login | [Four-eyes](../features/four-eyes.md) requires a second admin for chosen groups. |
| Sessions outliving a revoke | Sessions are bound to an account epoch; a revoke bumps it, so every old session is dead at once, across proxies. |
| A restart or outage silently opening the server | Fail-closed by default: `failure-policy.storage: deny`, `failure-policy.messengers: session-only`. |

## What it does not protect against

- **A stolen messenger account.** Whoever controls the linked Discord, Telegram or VK account
  can approve logins. Protect it with its own 2FA; TOTP or a second channel helps.
- **Primary authentication.** On an offline-mode server Sentinel does not replace a password
  plugin: an unlinked, non-required player still enters with any name.
- **A compromised server or database.** Whoever can write to the database or the plugin
  folder can do anything Sentinel can.
- **Players who approve a request they did not make.** The card shows the masked address,
  country, server and client; reading it is up to the player.
- **Observation mode and emergency bypass.** Fresh setup admits required unlinked players;
  `sentinel bypass` temporarily exempts an individual. Both are logged. Preserve the data
  directory and never recreate `fresh-setup` after rollout.
- **Network attacks on the server itself**, such as DDoS or a proxy without forwarding
  security.

## What is stored

| Data | Where | Notes |
| --- | --- | --- |
| Minecraft UUID, last name, chosen language | `sentinel_accounts` | |
| Messenger account id and display name per link | `sentinel_links` | Needed to send cards. |
| Session network, last address, client brand, country, times | `sentinel_sessions` | The network is the address prefix from `sessions.ipv4-prefix`; with the default `32` that is the full IPv4 address. The last address is the full address of the last login through the session, kept for [login notices](../features/login-notices.md) and deleted with the session. |
| Banned networks with reason and author | `sentinel_bans` | |
| Audit events | `sentinel_audit` | Addresses are masked (`203.0.113.x`). Pruned after `audit.retention` (90 days). |
| Link and recovery codes | `sentinel_link_codes`, `sentinel_recovery_codes` | SHA-256 hashes only. |
| TOTP secrets, Discord Linked Roles tokens | `sentinel_channel_data` | AES-encrypted with `secret.key` from the data directory. |
| Bot tokens, database password | `messengers.yml`, `config.yml` | Can be `${ENVIRONMENT_VARIABLE}`. Never stored in the database. |

Keep `secret.key` in backups and out of version control: without it TOTP links cannot be
used. Sentinel sends nothing about players outside the server except the login cards to the
messengers players linked themselves; [bStats](../features/metrics.md#bstats) receives only
anonymous server counts.
