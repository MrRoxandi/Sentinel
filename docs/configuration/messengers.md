# messengers.yml

Sentinel 2.2, Paper and Velocity. Configure a provider account and its Java
service environment, then **restart** for every field. Expect `channel-ok`
in [doctor](../administration/runbooks.md#doctor-baseline) and test a private message.
Prefix each key with its section (`telegram.token`, for example). All presets
use the same missing-field defaults. Booleans are `true` or `false`. Use only
`${ENVIRONMENT_VARIABLE}` for tokens and the client secret; an unset variable
resolves to an empty string. A missing section disables that bot.

> The shipped file enables Discord and Telegram. Replace the example IDs before restarting:
> use your Discord server IDs in both `discord.guilds` and `discord.allowed-guilds`, and
> your VK community ID in `vk.group-id` if you enable VK. Replace or remove other example
> IDs and disable unused bots. [Check the bot and request a test](../administration/commands.md#messenger-setup).

## discord

Create an application at <https://discord.com/developers/applications>, add a bot and invite
it with the `bot` and `applications.commands` scopes. Role sync needs *Manage Roles* (and
*Manage Nicknames*), with the bot role above the roles it grants. Players must allow direct
messages from the server.

| Key | Default | Meaning |
| --- | --- | --- |
| `enabled` | `false` | Start the Discord bot. |
| `token` | empty | `${SENTINEL_DISCORD_TOKEN}` authenticates the bot. |
| `command-scope` | `guilds` | `guilds` registers commands in `guilds` at once; `global` registers them everywhere. |
| `guilds` | `[]` | List of guild IDs for command registration. Quote all Discord IDs as decimal strings. |
| `allowed-guilds` | `[]` | Servers where account commands are accepted. Empty means `guilds`; both empty means any. |
| `activity.enabled`, `activity.type`, `activity.text` | `true`, `watching`, `logins` | Show activity; choose `watching`, `playing`, `listening`, `competing` and a status string. |
| `audit-channel` | unset | Text channel ID receiving audit events; restrict readership. |
| `service-channel` | unset | Text channel ID for [second-admin](../features/four-eyes.md) cards. |
| `admin-roles` | `[]` | Role ids allowed to use `/sentinel`, the context menus and second-admin buttons. |
| `linked-roles.enabled` | `false` | Publish [Linked Roles](../features/linked-roles.md) metadata. |
| `linked-roles.client-secret` | empty | `${SENTINEL_DISCORD_CLIENT_SECRET}` for OAuth token exchange. |
| `linked-roles.redirect-uri` | empty | Absolute HTTPS callback URI; must match the Discord registration exactly. |
| `linked-roles.callback.enabled` | `false` | Start the OAuth HTTP listener. |
| `linked-roles.callback.bind` | `127.0.0.1` | Local address; use a TLS reverse proxy for public callbacks. |
| `linked-roles.callback.port` | `9200` | Free TCP port 1–65535 on the bind address. |

## telegram

Create a bot with [@BotFather](https://t.me/BotFather). For deep links, set
`telegram.bot-username` to your bot's username without `@`. Sentinel checks it
against the username returned by `getMe` at startup, ignoring case. If either
name is missing or they differ, `/link telegram` shows only the code. Send
`/link <code>` in a private chat with your bot.

| Key | Default | Meaning |
| --- | --- | --- |
| `enabled` | `false` | Start Telegram long polling. |
| `token` | empty | `${SENTINEL_TELEGRAM_TOKEN}` authenticates the bot. |
| `bot-username` | empty | Registered bot username without `@` for the `/link` deep link. |
| `audit-chat` | unset | Signed 64-bit chat ID receiving audit events. |
| `api-url` | `https://api.telegram.org` | Trusted Bot API base URL; this endpoint receives the token. |

## vk

Use a community token with access to messages, and enable Bots Long Poll in the community.

| Key | Default | Meaning |
| --- | --- | --- |
| `enabled` | `false` | Start community polling. |
| `group-id` | `0` | Set a positive 64-bit community ID before enabling. |
| `token` | empty | `${SENTINEL_VK_TOKEN}` authenticates the community. |
| `api-version` | `5.199` | Quoted VK API version string used for requests. |
| `audit-peer` | unset | Signed 64-bit peer ID receiving audit events. |

## Proxy

All messenger clients honour the `HTTP_PROXY` and `HTTPS_PROXY` environment variables.
