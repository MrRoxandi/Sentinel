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
   `lang/` into its data directory. Without a bot token it runs in **observation mode**: it
   holds nobody and says in the log what is missing, so installing it never locks anyone out.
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
`sentinel.require` or a listed group permission such as `group.admin` on the login platform. A player who must use
2FA and has no link is disconnected with instructions, so link staff accounts **before**
granting the permission.

While no channel is loaded at all (no bot with a token and no addon channel), nobody can link,
so such a player is let in and the log names them instead. A player who already has a link is
still asked, and `failure-policy.messengers` applies when no card can be delivered.

## Secrets

Tokens and the database password may be written as `${ENVIRONMENT_VARIABLE}`. Keep
`secret.key` from the data directory in your backups and out of version control: TOTP and
Linked Roles secrets cannot be read without it.
