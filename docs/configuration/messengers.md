# messengers.yml

**Sentinel 2.2 (expected) · Paper or Velocity.** Have a bot and access to its settings.
After a restart, doctor should report the chosen channel connected.

Read at startup; restart to apply changes. Tokens and the client secret accept
`${ENVIRONMENT_VARIABLE}`. A messenger without a section is disabled.

> The shipped file enables Discord and Telegram with example ids. Replace the ids or remove
> the lines you do not need.

## discord

Create an application at <https://discord.com/developers/applications>, add a bot and invite
it with the `bot` and `applications.commands` scopes. Role sync needs *Manage Roles* (and
*Manage Nicknames*), with the bot role above the roles it grants. Players must allow direct
messages from the server.

| Key | Default | Meaning |
| --- | --- | --- |
| `enabled` | `false` | |
| `token` | | Bot token. |
| `command-scope` | `guilds` | `guilds` registers commands in `guilds` at once; `global` registers them everywhere. |
| `guilds` | `[]` | Server ids. |
| `allowed-guilds` | `[]` | Servers where account commands are accepted. Empty means `guilds`; both empty means any. |
| `activity.enabled`, `activity.type`, `activity.text` | `true`, `watching`, `logins` | Bot status: `watching`, `playing`, `listening`, `competing`. |
| `audit-channel` | | Text channel receiving audit events. |
| `service-channel` | | Channel for [second-admin](../features/four-eyes.md) cards. |
| `admin-roles` | `[]` | Role ids allowed to use `/sentinel`, the context menus and second-admin buttons. |
| `linked-roles.*` | disabled | See [Linked Roles](../features/linked-roles.md). |

## telegram

Create a bot with [@BotFather](https://t.me/BotFather).

| Key | Default | Meaning |
| --- | --- | --- |
| `enabled` | `false` | |
| `token` | | Bot token. |
| `bot-username` | | Used for the `/link` deep link, without `@`. |
| `audit-chat` | | Chat id receiving audit events. |
| `api-url` | `https://api.telegram.org` | A local Bot API server, if you run one. |

## vk

Use a community token with access to messages, and enable Bots Long Poll in the community.

| Key | Default | Meaning |
| --- | --- | --- |
| `enabled` | `false` | |
| `group-id` | `0` | Community id. |
| `token` | | Community token. |
| `api-version` | `5.199` | VK API version. |
| `audit-peer` | | Peer id receiving audit events. |

## Proxy

All messenger clients honour the `HTTP_PROXY` and `HTTPS_PROXY` environment variables.

Next: [finish platform setup and restart](../getting-started/installation.md#first-start).
