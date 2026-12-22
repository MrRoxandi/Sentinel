# Comparing login plugins

[English table](../../README.md#comparing-login-plugins) · [Russian table](../../README.ru.md#сравнение-плагинов-для-входа)

Sources checked on 2026-12-22. The versions below identify the releases reviewed;
the other projects' licenses are their Modrinth declarations. **Not documented**
means the cited sources do not establish a feature. No runtime tests are implied.

For a network, check where the jar goes and whether concurrent proxies coordinate.
Sharing sessions across backends or offering jars for different proxies does not
establish multi-proxy coordination. That coordination is **not documented** for
Login+, SyncShield, Discord2FA or Core2FA.

## Sentinel

**2.2 pending release · [GPL-3.0-or-later](../../LICENSE).** Keep your
[primary login](primary-auth.md). Sentinel adds [Discord, Telegram or VK](../configuration/messengers.md)
or the [TOTP add-on](../features/totp.md). Install on [standalone Paper or the Velocity proxy](installation.md),
not on each backend. [Velocity cluster mode](../features/cluster.md) uses a shared
database, one bot leader and session revocation events. The player's proxy handles
challenge decisions.

If a login needs confirmation but Sentinel can neither accept a code nor deliver a card,
[`session-only` (default) and `deny`](../configuration/config.md#authentication)
refuse that login; `allow` permits it. A valid session may already satisfy the check.
See [startup and recovery](installation.md#startup-and-recovery) for fresh setup and
startup failures. [Rule-based role sync](../configuration/roles.md) requires Velocity;
[Discord Linked Roles](../features/linked-roles.md) are expected on both platforms.

## Login+

**[1.0.2](https://modrinth.com/plugin/loginplus/version/WZGOmwbY) · [All Rights Reserved](https://modrinth.com/plugin/loginplus).**
The project describes offline-mode password registration with optional Discord,
Telegram or authenticator-app TOTP. The 1.0.2 release adds a native Velocity jar:
install on the proxy **and every backend**. The project also describes running
behind BungeeCord or Waterfall, not a native installation on those proxies.
Bot-outage policy and Discord roles: **not documented**.

## SyncShield

**[1.4.1](https://modrinth.com/plugin/syncshield/version/P4WLxRTu) · [GPL-3.0-or-later](https://modrinth.com/plugin/syncshield).**
The [2FA guide](https://github.com/MisterFenek/SyncShield/wiki/Two-Factor-Authentication-(2FA))
describes Telegram and/or Discord approval. Pending verification restricts movement,
commands and chat. This does not specify what happens if a bot goes offline.
[Admin roles](https://github.com/MisterFenek/SyncShield/blob/abc46db7ebe035681dc814e903f3b5e6149e47ab/src/main/resources/config.yml#L105-L109)
control RCON and 2FA management. Player role sync, password registration, native
proxy installation and bot-outage policy: **not documented**.

## Discord2FA

**[2.2.0](https://modrinth.com/plugin/discord2fa/version/2bAloq1W) · [MIT](https://modrinth.com/plugin/discord2fa).**
The [installation guide](https://github.com/sieadev/Discord2FA/blob/V2.2.0/README.md)
describes Discord DM verification on Paper/Spigot, Velocity or BungeeCord.
Setup mode restricts nobody. If the configured bot cannot connect, players who
need verification stay restricted. The optional verified role
([server](https://github.com/sieadev/Discord2FA/blob/V2.2.0/gameserver/src/main/resources/config.yml#L31-L37),
[proxy](https://github.com/sieadev/Discord2FA/blob/V2.2.0/proxyserver/src/main/resources/config.yml#L34-L40))
is [granted on link and revoked on unlink](https://github.com/sieadev/Discord2FA/blob/V2.2.0/common/src/main/java/dev/siea/discord2fa/common/server/BaseServer.java#L372-L422).
Broader rule-based role sync and password registration: **not documented**.

## Core2FA

**[1.0.0](https://modrinth.com/plugin/core2fa/version/DZ73Mq90) · [MIT](https://modrinth.com/plugin/core2fa).**
The [README](https://github.com/Cuptam4ik/Core2FA#readme) describes Telegram approval
or denial on Spigot, Paper and Folia. The project page also lists Purpur.
The [release metadata](https://api.modrinth.com/v2/version/DZ73Mq90) includes a
BungeeCord tag. Native BungeeCord installation, Velocity support, password registration,
bot-outage policy and Discord roles: **not documented**.
