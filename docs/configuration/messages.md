# Message files

Sentinel 2.2, Paper and Velocity. Requires access to the data directory. Every
`lang/<locale>.yml` leaf takes a quoted YAML string, has the same default across
presets and needs a **restart**. Use the complete [English key and default
catalog](../../sentinel-core/src/main/resources/lang/en.yml) and [Russian values](../../sentinel-core/src/main/resources/lang/ru.yml)
for the exact text, nesting and placeholders per field. For example:

```yaml
waiting:
  dialog-title: "Approve this sign-in"
```

In `lang/en.yml` this overrides `waiting.dialog-title` (default `Confirm your login`).
Restart and check a new Paper dialog. Keep the existing keys when merging edits.

## Files and fallback

| File | Purpose |
| --- | --- |
| `lang/en.yml` | Canonical file. Every key exists here and defines the shape of the tree. |
| `lang/ru.yml` | Complete Russian translation. |
| `lang/<locale>.yml` | Optional server file. It may contain only the keys you want to change. |

Files in `plugins/sentinel/lang/` (Velocity) or `plugins/Sentinel/lang/` (Paper)
are merged over the bundled files, key by key:

1. bundled `en.yml`;
2. bundled locale, if shipped;
3. your `lang/en.yml` overrides;
4. your `lang/<locale>.yml` overrides.

A partial translation is valid. An English override can replace a bundled translation
unless the local translation overrides it again. Existing local files survive upgrades;
diff them against the matching JAR. Requests use the base language (`ru_RU` → `ru`).
Unknown locales use the configured default; unresolved keys display their name.
The locale is chosen from the account locale (`/2fa lang`), then the Minecraft
client locale, then `localization.default-locale` from `config.yml`. Channel messages use
the language of the user (Telegram `language_code`, or the default).

Shipped locales are guaranteed to contain every key of `en.yml`; a unit test fails the
build otherwise.

## Format

* In-game messages are [MiniMessage](https://docs.advntr.dev/minimessage/format.html).
* `<prefix>` is replaced with the `prefix` key.
* Placeholders are written as `<name>` and are inserted as plain text, never parsed as
  MiniMessage. A player name containing `<red>` cannot change formatting.
* Discord and Telegram render plain text: tags are stripped, `<newline>` and line breaks
  are kept as line breaks. Emoji and Markdown are not interpreted.
* Discord slash command descriptions live under `discord.command.*` because Discord does
  not accept MiniMessage there.

Available placeholders: `<prefix>`, `<player>`, `<channel>`, `<channels>`, `<code>`,
`<url>`, `<name>`, `<seconds>`, `<minutes>`, `<count>`, `<network>`, `<server>`,
`<client>`, `<date>`, `<reason>`, `<input>`, `<usage>`, `<applied>`, `<pending>`,
`<path>`, `<problem>`, `<storage>`, `<actors>`.

## Key tree

### Top level

| Key | Used by |
| --- | --- |
| `prefix` | Prepended to chat and command replies. |
| `channel.discord`, `channel.telegram`, `channel.vk`, `channel.totp` | Channel names in `/link`, cards and admin output. Rename a channel here without touching code. |

### `command.*`

| Key | Meaning |
| --- | --- |
| `command.player-only`, `command.console-only` | Wrong command sender. |
| `command.no-permission` | The sender lacks the node. |
| `command.guild-not-allowed` | A Discord account change came from a guild outside `allowed-guilds`. |
| `command.unknown-subcommand` | `/sentinel` or `/2fa` got an unknown argument. Placeholder `<input>`. |
| `command.invalid-usage` | Wrong arguments. Placeholder `<usage>`. |
| `command.player-not-found` | The name is not in the database. Placeholder `<player>`. |
| `command.internal-error` | An unexpected exception; the details go to the log. |
| `command.lang.set`, `command.lang.unknown` | `/2fa lang` result. `<locale>`. |
| `command.usage.*` | The `<usage>` strings: `recover`, `resend`, `admin`, `revoke`, `info`, `ban`, `unban`, `network`. |
| `command.reload.*` | Reload result, the list of applied fields and the list of problems. |

### `link.*`

| Key | Meaning |
| --- | --- |
| `link.code` | Code from the game. Placeholders `<channel>`, `<minutes>`, `<code>`. |
| `link.open` | Clickable bot link. Placeholder `<url>`. |
| `link.minecraft-code` | Code for the game created inside a channel. `<player>`, `<minutes>`, `<code>`. |
| `link.minecraft-unknown` | No account with that name. `<player>`. |
| `link.discord-usage`, `link.telegram-usage`, `link.telegram-welcome`, `link.telegram-help` | Channel help texts. |
| `link.vk-usage`, `link.vk-help` | VK help texts. |
| `link.already-linked` | Channel already linked. `<channel>`. |
| `link.channel-occupied` | External account already belongs to another player. `<channel>`. |
| `link.busy` | Parallel link attempt with the same account. |
| `link.success` | Link completed. `<channel>`, `<name>`. |
| `link.invalid-code` | Unknown, used or expired code. |
| `link.not-linked` | The channel account has no game account. |
| `link.unlink-requested`, `link.unlinked`, `link.last-channel`, `link.unknown-channel` | Unlinking. `<channel>`. |

### `auth.*` and `waiting.*`

`auth.rate-limited` is the kick for a blocked login attempt. `auth.frozen` is the kick for a
frozen account, with `<reason>`. `auth.link-required`,
`auth.banned` (`<reason>`, `<network>`, `<date>`), `auth.denied`,
`auth.timeout`, `auth.unavailable`, `auth.revoked`, `auth.no-channel`, `auth.grant-failed`
are the kick reasons. `waiting.title`, `waiting.subtitle`, `waiting.actionbar`,
`waiting.bossbar`, `waiting.resend`, `waiting.resend-cooldown`,
`waiting.dialog-title`, `waiting.dialog-body` are the waiting screen and `/2fa resend`.
`waiting.dialog-*` also label the Paper dialog; `waiting.code-*`, `link.setup-*` cover code
channels, and `discord.command.*-context` / `*-modal` name the Discord menus and forms.
`waiting.command-blocked` and `waiting.channel-unavailable` explain restricted
commands and partial delivery. Access rules default to `access.interview-required`.

### `prompt.*`

Login card texts: `title`, `player`, `address`, `geo`, `server`, `client`, `expires`, the button
labels `approve`, `trust`, `deny`, `ban`, and the outcomes `approved`, `denied`, `banned`,
`expired`, `cancelled`, `disconnected`, `decided-elsewhere`, `invalid`.

The button label is `prompt.<wire>` where wire is `a` (approve), `t` (trust), `d` (deny)
or `b` (ban); the keys are the words above.

`prompt.second-*` labels the independent admin review.

### `notice.*`, `account.*`, `notify.*`

New-address alerts and their freeze action, self-freeze state and notification settings.

### `doctor.*`

`header`, `summary` and the [diagnostic findings](../administration/runbooks.md).
Keep severity labels and remediation details visible.

### `history.*`

`header` (`<player>`), `entry` (`<date>`, `<action>`, `<address>`), `empty`, and
`history.action.*` labels for login outcomes, bypass, freezes and revocations.

### `session.*`

`header`, `entry` (`<network>`, `<client>`, `<date>`), `none`, `revoked-all`,
`revoked-current`. `session.trusted` and `session.device` are the values substituted for
`<client>`.

### `recovery.*`

`issued`, `code-line` (`<code>`), `remaining` (`<count>`), `invalid`, `used`.

### `status.*`

The `/2fa` and admin lookup output: `header`, `required`, `linked`, `not-linked`,
`sessions`, `recovery`, `last-login`.

### `access.*`

Deny messages for per-server access rules, for example `access.interview-required`.

### `linked-roles.*`

`authorize` (`<url>`), `unavailable`, `done` and `failed` for the `/linked-roles` command and
the OAuth2 callback page.
Any key can be named by `access.servers.<name>.deny-message-key`.

### `admin.*`

`status` (`<storage>`, `<channels>`, `<actors>`), `revoke-done`, `unlink-done`,
`freeze-done`, `unfreeze-done`, `stolen-done`, `ban-done`, `unban-done`, `bans-header`,
`bans-entry` (`<network>`, `<date>`, `<actor>`), `bans-none`, `audit-header`, `audit-entry`,
`never`, `roles-synced` (`<player>`, `<added>`, `<removed>`), `addons-header`,
`addons-entry`, `addons-none`.

### `ban.reason.*`

Reasons written into `sentinel_bans` and shown by `/sentinel bans`:
`login-denied` (`<channel>`) and `admin` (the default for a manual ban without a reason).

### `audit.event`

The line sent to a channel audit destination: `<action>`, `<player>`, `<actor>`,
`<details>`.

### `discord.command.*` and `telegram.command.*`

Slash command descriptions. Change them here; they are read when the bot registers its
commands, so restart the proxy to apply.

## Adding a language

1. Copy `lang/en.yml` to `lang/<locale>.yml` in the Sentinel data directory.
2. Translate the values, keep the keys and placeholders.
3. Set `localization.default-locale: <locale>` or give players the locale through their
   client/account.
4. Restart and verify `/2fa lang <locale>` and `/2fa` show the expected translation.

Keep `<prefix>` only where you want the server prefix; card fields and button labels
usually do not need it.


