# Sentinel design

Sentinel is a second factor for Minecraft logins. A player confirms a connection in a
messenger they already use — Discord, Telegram or VK — and Sentinel issues a trusted
session for the device, so the same network does not ask again until the session expires.

This document describes the target architecture. It is the reference for the code in this
repository, not an installation guide: the plugin is in early development, and the current
tree is the module skeleton described under [Architecture](#architecture).

## Goals

- Approve or deny a login with one button in a direct message, from any linked messenger.
- Several messengers per game account, with the first valid answer winning and the other
  cards being closed automatically.
- Fail closed: a database or messenger that cannot be reached denies the login unless the
  configuration says otherwise, and that exception is explicit.
- Deterministic core: one state machine per player, every transition covered by tests,
  no state that needs manual synchronization between maps.
- Everything that must survive a restart or be visible to another node lives in the
  database. Multiple proxies are supported.
- Discord as a first-class messenger: slash commands, context menus, buttons, modals,
  role and nickname synchronization, audit channel.
- Telegram and VK reach parity on the basic scenario: linking, approval, session
  management, recovery.

## Non-goals

- Replacing the primary authentication (LimboAuth, AuthMe, premium checks). Sentinel is a
  second factor on top of it.
- Moderation tools, tickets, or a chat bridge between Minecraft and messengers.
- Storing player passwords or any player secret beyond what a channel itself needs.

## Architecture

A Gradle multi-project builds one core and two platform plugins. The core knows only
interfaces; platforms and messengers are plugged into it.

```mermaid
graph TD
    core[sentinel-core] --> api[sentinel-api]
    storage[sentinel-storage] --> core
    discord[sentinel-messenger-discord] --> core
    telegram[sentinel-messenger-telegram] --> core
    vk[sentinel-messenger-vk] --> core
    velocity[sentinel-velocity] --> core
    velocity --> storage
    velocity --> discord
    velocity --> telegram
    velocity --> vk
    paper[sentinel-paper] --> core
    paper --> storage
    paper --> discord
    paper --> telegram
    paper --> vk
```

| Module | Responsibility |
| --- | --- |
| `sentinel-api` | Public API for other plugins and addon channels: ids, decisions, prompts, events |
| `sentinel-core` | State machine, policies, sessions, linking, roles, rate limits, audit, config, localization |
| `sentinel-storage` | Repositories, schema migrations and the connection pool |
| `sentinel-messenger-discord` | JDA client, slash commands, roles, nicknames |
| `sentinel-messenger-telegram` | Bot API client, inline keyboards |
| `sentinel-messenger-vk` | Community API client, callback keyboards |
| `sentinel-velocity` | Proxy gate, limbo waiting screen, commands, placeholders |
| `sentinel-paper` | Standalone gate, login dialog, commands, placeholders |

The build produces `Sentinel-Velocity-<version>.jar` and `Sentinel-Paper-<version>.jar`.
Both target Java 21.

## Login flow

1. A player connects. Sentinel loads the account, its links, the active sessions and the
   network bans in one database round trip.
2. If the player is not linked and 2FA is optional for them, the connection continues. If
   2FA is required for their group, the player is kicked with instructions.
3. If a valid session covers this network, the connection continues without a challenge.
4. Otherwise the player is held in limbo (Velocity) or in the configuration phase (Paper),
   and a card with the address, server, client and expiry time is sent to every linked
   channel that has notifications enabled.
5. The first valid decision closes the remaining cards and either releases the player or
   disconnects them. A deny can also ban the network.
6. An approval issues a session bound to the network prefix: `/32` for IPv4, `/64` for
   IPv6 by default. "Allow and trust" issues a longer session for the player's own
   network.

## State machine

Each player has one actor. Events reach it through a channel and are processed in order.
A transition is a pure function of the current state and the event; side effects are
executed after the new state is committed and report back as events. This removes the
shared-map synchronization of the previous implementation and makes every race a test
case.

```kotlin
sealed interface AuthState {
    data object Idle : AuthState
    data class Checking(val conn: ConnectionInfo) : AuthState
    data class Challenged(val challenge: Challenge) : AuthState
    data class Granting(val challenge: Challenge, val trust: Boolean) : AuthState
    data class Verified(val conn: ConnectionInfo, val since: Instant) : AuthState
    data class Closed(val reason: CloseReason) : AuthState
}
```

| From | Event | To | Effects |
| --- | --- | --- | --- |
| `Idle` | `Connect` | `Checking` | load account, links, session, ban |
| `Checking` | not linked, 2FA optional | `Verified` | release |
| `Checking` | not linked, 2FA required | `Closed` | kick with the linking hint |
| `Checking` | valid session | `Verified` | release, touch the session |
| `Checking` | network banned | `Closed` | kick |
| `Checking` | approval needed | `Challenged` | hold, send cards, schedule timeout |
| `Challenged` | approve | `Granting` | grant a session for the current epoch |
| `Granting` | granted | `Verified` | release, close cards, audit |
| `Challenged` | deny or ban | `Closed` | kick, persist ban, close cards, audit |
| any | decision with a stale challenge id | unchanged | ignore |
| any | disconnect | `Idle` | close cards, unload the actor |

Every account row carries an `epoch`. Revoking sessions increments it, which invalidates
all sessions and any grant that is in flight, without deleting rows in a race.

## Storage

All timestamps are `BIGINT` epoch milliseconds, which behaves the same on every supported
database and keeps deletes exact. Supported: SQLite (default, single server), H2,
MariaDB/MySQL, PostgreSQL (recommended for a network).

| Table | Purpose |
| --- | --- |
| `sentinel_accounts` | One row per game account: last name, epoch, locale |
| `sentinel_links` | Channel accounts: player, channel id, external id, display name, notifications |
| `sentinel_sessions` | Issued sessions: network prefix, epoch, trusted flag, expiry |
| `sentinel_link_codes` | Linking codes in both directions, stored as hashes with a TTL |
| `sentinel_bans` | Network bans with reason, author and optional expiry |
| `sentinel_prompts` | Delivered cards, so they can be closed after a restart |
| `sentinel_recovery_codes` | One-time recovery codes, stored as hashes |
| `sentinel_role_grants` | Roles granted by Sentinel, so it never removes foreign roles |
| `sentinel_audit` | Decisions and administrative actions, retained for a configured time |
| `sentinel_schema` | Applied migration versions |

Migrations are applied in order, each in its own transaction. PostgreSQL and
MariaDB/MySQL take an advisory lock so two nodes cannot migrate at once. A database newer
than the plugin refuses to start with a clear message.

A session is granted inside a transaction that updates the account only when its epoch has
not changed, which both locks the row and validates the grant. Unlinking and revocation
increment the epoch, so an approval that started earlier fails instead of recreating a
session.

## Channels

A channel is any way to confirm a login: a built-in messenger, a TOTP app, e-mail, or a
third-party addon. Built-in channels use the same public API as addons and have no extra
privileges.

```kotlin
interface AuthChannel {
    val id: ChannelId
    val capabilities: Set<Capability>

    suspend fun deliver(to: ChannelAccount, prompt: LoginPrompt): DeliveryRef?
    suspend fun conclude(ref: DeliveryRef, prompt: LoginPrompt, outcome: PromptOutcome)
    suspend fun verifyCode(account: ChannelAccount, code: String): Boolean
}
```

Capabilities decide what the core asks of a channel: `PUSH_APPROVAL` (the channel sends a
decision), `CODE_VERIFICATION` (the player types a code), `NOTIFICATIONS`,
`SELF_SERVICE`, `AUDIT_SINK`. A push and a code channel can be combined: the card goes to
Discord while the player may enter a TOTP code instead.

Addons are discovered through `ServiceLoader`, loaded in their own class loader and
declared with an API major version. A failing channel is isolated: it becomes degraded and
logins continue through the remaining channels.

## Platforms

Velocity is the main target for a network: Sentinel sits in front of the backends and only
lets a verified connection through. The gate checks once per connection, so switching
between servers afterwards does not touch the database.

Paper is for standalone servers without a proxy. The player is held in the connection
configuration phase with a dialog that explains where the request was sent and offers
"send again" and "disconnect". A fallback in-world mode exists for setups where another
plugin already owns that phase.

## Configuration and localization

Configuration is split by responsibility and validated before it is applied, so a broken
reload never changes the running behaviour:

| File | Contents |
| --- | --- |
| `config.yml` | Storage, policies, sessions, linking, rate limits, bans, localization, cluster |
| `messengers.yml` | Tokens and settings for Discord, Telegram, VK |
| `roles.yml` | Role and nickname synchronization rules |
| `lang/<locale>.yml` | All messages, in MiniMessage |

Messages are selected by the account locale, then the player's client locale, then
`localization.default-locale`. A translation may be partial: missing keys fall back to
`lang/en.yml`. Shipped locales are `en` and `ru`; a server can add its own file without a
code change, and players choose a locale with `/sentinel lang`.

```yaml
localization:
  default-locale: en
  use-client-locale: true
```

## Packaging

- **Velocity**: one shadow jar. Libraries are relocated under `dev.roxandi.sentinel.libs`
  except the proxy API, Kotlin and coroutines, which the proxy and addons must share as
  single classes. JDBC drivers are loaded on demand from `plugins/sentinel/libs`.
- **Paper**: a light jar with `paper-plugin.yml` and a library resolver that downloads the
  runtime dependencies at startup.

## Testing

The reducer is pure, so the whole state machine is tested without a server, database or
messenger. Storage and API clients are covered by integration tests (Testcontainers for
MariaDB and PostgreSQL, fake HTTP servers for Telegram and VK). Every locale file must
contain all keys of `en.yml`; a test enforces it.

## Roadmap

1. Skeleton, version catalog, CI, `sentinel-api`, configuration and localization.
2. Core and storage: reducer, actors, effects, schema, migrations, rate limits, bans.
3. Velocity and Discord: the MVP that replaces the previous plugin.
4. Roles and per-server access rules.
5. Telegram and VK.
6. Paper standalone.
7. Cluster mode, account freeze, "account stolen", second-admin approval, risk rules,
   metrics.
