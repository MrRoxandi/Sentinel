# Installation

**Sentinel 2.2 (expected) · standalone Paper or Velocity.** Check [Java, server and integration versions](compatibility.md)
and have a bot and independent console access ready. Result: a running plugin ready for a test admin.

Check the runtime in the same service environment that launches the server or proxy:

```sh
java -version
```

## Paper

1. Stop the standalone server. Copy the `Sentinel-Paper` jar from the
   [matching release](https://github.com/MrRoxandi/Sentinel/releases) into `plugins/`.
2. Continue with [first start](#first-start). Edit files in `plugins/Sentinel/`.

## Velocity

1. Stop the proxy. Copy the `Sentinel-Velocity` jar from the
   [matching release](https://github.com/MrRoxandi/Sentinel/releases) into the proxy's `plugins/` only.
2. Restrict backend access to the proxy and verify forwarding. Choose LimboAPI or a dedicated
   waiting backend below. Continue with [first start](#first-start) in `plugins/sentinel/`.

## First start

1. Start the server once. Sentinel writes `config.yml`, `messengers.yml`, `roles.yml` and
   `lang/` into its data directory. Keep public joins closed during setup. On a fresh
   install, [stage the staff policy](staff-rollout.md#staff-policy) before any staff join.
2. Open [messengers.yml](../configuration/messengers.md), enable the bots you use and give
   them tokens. Disable the others: the shipped file has Discord and Telegram enabled with
   placeholder ids.
3. Velocity: give players a place to wait. Either install
   [LimboAPI](https://github.com/Elytrium/LimboAPI), which needs no configuration, or create
   a small backend and set `authentication.waiting-server` in
   [config.yml](../configuration/config.md) to its name.
   Check [LimboAPI compatibility](compatibility.md) before restarting: an incompatible
   build can shut down the proxy.
4. Restart. Check the log: Sentinel prints its setup and warns about missing tokens and other
   risky settings.
5. Run `sentinel doctor` in the console. Continue with [the first link](staff-rollout.md#first-link).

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

Next: [verify the channel and protect one staff account](staff-rollout.md#first-link).
For an authenticator instead of a bot, see [TOTP setup](../features/totp.md).
