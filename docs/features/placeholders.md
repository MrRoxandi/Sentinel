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
| `%sentinel_verified%` | Sentinel admitted this connection, including session reuse, exemption, emergency bypass or fail-open policy. |
| `%sentinel_completed_2fa%` | A fresh challenge was approved and a session granted on this connection, including any required second approval. |

The first three read a cache of at most 4,096 entries with a 30-second lifetime and at
most 32 concurrent loads. Missing, invalidated or expired entries return an empty string
while a background read runs. A busy cache retries on a later request. Link, unlink,
approval and revocation events invalidate snapshots.

**Use placeholders for display only.** Never use them to grant permissions, authorize
commands or release a connection. Integrators can read `SentinelApi.isVerified(UUID)` and
`SentinelApi.completedTwoFactor(UUID)` without database access. These reflect Sentinel's
current connection state, not primary authentication. Both are false without a recorded
admission, including when the gate is disabled and skipped.

On Velocity, Sentinel reads [MiniPlaceholders](https://modrinth.com/plugin/miniplaceholders)
in [role conditions](../configuration/roles.md) but does not publish placeholders of its own.

Next: [verify the player's status with `/2fa`](../administration/commands.md#players).
