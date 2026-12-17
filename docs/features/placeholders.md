# Placeholders (Paper)

**Sentinel 2.2 (expected) · Paper.** Install PlaceholderAPI to display a player's
link and session status in compatible plugins.

With [PlaceholderAPI](https://modrinth.com/plugin/placeholderapi) installed, Sentinel on Paper
registers these placeholders; no `/papi ecloud download` is needed.

| Placeholder | Value |
| --- | --- |
| `%sentinel_linked%` | `true` when the player has at least one linked channel. |
| `%sentinel_channels%` | Linked channels by display name, such as `Discord, Telegram`. |
| `%sentinel_session_expires%` | When the longest active session ends, `yyyy-MM-dd HH:mm` in the server time zone; empty without a session. |
| `%sentinel_verified%` | `true` when the current connection passed Sentinel. |

PlaceholderAPI asks on the main thread, so the first three come from a cache that is refreshed
in the background at most every 30 seconds and right after a link, unlink, login or revoke.
The very first request for a player returns an empty value.

On Velocity, Sentinel reads [MiniPlaceholders](https://modrinth.com/plugin/miniplaceholders)
in [role conditions](../configuration/roles.md) but does not publish placeholders of its own.

Next: [verify the player's status with `/2fa`](../administration/commands.md#players).
