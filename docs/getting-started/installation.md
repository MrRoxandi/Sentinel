# Installation

## Requirements

- Java 21 (Paper 26.x servers need Java 25).
- Velocity 3.4+ for a network, or Paper 1.21.x / 26.x for a single server.
- At least one bot (Discord, Telegram or VK), or the TOTP addon.

Which versions were tested by hand is listed in [supported versions](compatibility.md).

## Which jar

| Jar | Where |
| --- | --- |
| `Sentinel-Velocity` | `plugins/` of the proxy. Install nothing on the backends. |
| `Sentinel-Paper` | `plugins/` of a server without a proxy. |
| `Sentinel-TOTP` | Optional, into `plugins/sentinel/addons/` (Velocity) or `plugins/Sentinel/addons/` (Paper). |

## First start

1. Start the server once. Sentinel writes `config.yml`, `messengers.yml`, `roles.yml` and
   `lang/` into its data directory. An empty directory with the shipped defaults and no
   tokens starts in **observation mode**. Check the mode before opening the server.
2. Open [messengers.yml](../configuration/messengers.md), enable the bots you use and give
   them tokens. Disable the others: the shipped file has Discord and Telegram enabled with
   placeholder ids.
3. Velocity: give players a place to wait. Either install
   [LimboAPI](https://github.com/Elytrium/LimboAPI), which needs no configuration, or create
   a small backend and set `authentication.waiting-server` in
   [config.yml](../configuration/config.md) to its name.
   Pick the LimboAPI release that matches your proxy: 1.2.0 needs Java 25 and a recent
   Velocity, and shuts an older proxy down.
4. Restart. Check the log: Sentinel prints its setup and warns about missing tokens and other
   risky settings.
5. Join and run `/link`. Send the shown code to the bot.

## Making 2FA mandatory

Players link voluntarily unless they match `authentication.required-for`: the permission
`sentinel.require`, or on Velocity one of the listed LuckPerms groups. A player who must use
2FA and has no link is disconnected with instructions, so link staff accounts **before**
granting the permission.

## Startup and recovery

Only an empty data directory gets a `fresh-setup` marker. Sentinel removes it before opening
storage when it finds a bot token (even invalid or disabled), an addon jar, custom storage
or cluster mode, and before registering an API channel. Keep the data directory across
deployments. Never restore an old setup marker onto a production node. Upgrades without a
marker enforce immediately, even if credentials are missing.

| Log / `sentinel doctor` | What happens and what to do |
| --- | --- |
| `OBSERVATION` | Fresh setup only. Required unlinked players pass and are logged. Configure channels and restart. |
| `CONFIGURED` / `STARTING` | Registration pending or gateway connecting. Required unlinked players are refused. Wait for `READY`; check connectivity if it persists. |
| `READY` | At least one eligible channel is ready. Required unlinked players must link. |
| `UNAVAILABLE` | No eligible channel started. Check failed channel names, rejected credentials, missing environment variables, permissions and disabled channels. Correct and restart. |
| `LOST` | The last ready channel went offline. Enforcement continues. Check network and bot status; recovery returns to `READY`. After restart an ongoing outage shows as `UNAVAILABLE`. |
| `CONFIGURATION_FAILED` / `STORAGE_FAILED` / `STARTUP_FAILED` | The pre-login gate blocks everyone. Use the server console log; commands including doctor and bypass may not be installed. Fix YAML, database connectivity, permissions or migration errors and restart. Runtime `failure-policy.storage: allow` does not open this gate. |

With the normal gate running, optional unlinked players still pass. Linked accounts follow
the configured scope and session checks even in observation. If a challenge is needed and
neither a ready code channel nor a delivered card is available, `failure-policy.messengers`
applies (`session-only` by default; `allow` permits entry). From the server console use
`sentinel bypass <name> <minutes>` for short, audited access with working storage.

For emergency **maintenance** access without storage, first restrict connections to trusted
addresses outside Sentinel. Stop the server, fix any invalid configuration, set
`authentication.enabled: false` in `config.yml` and restart. This disables the gate for
**everyone**, including during database startup failure. Restore `true`, restart, check
`sentinel doctor` and verify a protected login before reopening access.

## Secrets

Tokens and the database password may be written as `${ENVIRONMENT_VARIABLE}`. Keep
`secret.key` from the data directory in your backups and out of version control: TOTP and
Linked Roles secrets cannot be read without it.
