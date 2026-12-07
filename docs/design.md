# Sentinel design

Sentinel is a second factor for Minecraft logins. A player confirms a connection in a
messenger they already use — Discord, Telegram or VK — and Sentinel issues a trusted
session for the device, so the same network does not ask again until the session expires.

This document describes the architecture. It is the reference for the code in this
repository, not an installation guide.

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
| `sentinel-velocity` | Proxy gate, waiting backend, commands, placeholders |
| `sentinel-paper` | Standalone gate, login dialog, commands, placeholders |

The build produces `Sentinel-Velocity-<version>.jar` and `Sentinel-Paper-<version>.jar`.
Both target Java 21.

## Login flow

1. A player connects. Sentinel loads the account, its links, the active sessions and the
   network bans in one database round trip.
2. If the player is not linked and 2FA is optional for them, the connection continues. If
   2FA is required for their group, the player is kicked with instructions.
3. If a valid session covers this network, the connection continues without a challenge.
4. Otherwise the player is moved to the configured waiting backend (Velocity) or held in
   the connection configuration phase (Paper), and a card with the address, server, client
   and expiry time is sent to every linked channel that has notifications enabled.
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

## Paper (standalone)

Paper is for standalone servers without a proxy. The plugin joins the player normally and
holds them in a sky hold: adventure mode, flight, blindness, movement/chat/commands blocked,
with the card sent to every linked channel. After approval the saved location, game mode and
flight state are restored. This is the in-world fallback from the design; the
configuration-phase dialog adapter is the next Paper iteration. The Paper jar is
self-contained (Kotlin, coroutines, Exposed and drivers are shaded) and reads the same
`config.yml`, `messengers.yml`, `roles.yml` and `lang/` files.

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

While a login is waiting for confirmation, the player is moved to the backend named by
`authentication.waiting-server`; the target server is remembered and joined after approval.
The waiting room never goes through the gate itself.

Paper is for standalone servers without a proxy. The current implementation uses the
in-world hold described above; the configuration-phase dialog is the next iteration for
servers that want the player to stay out of the world.

## Country risk

Before the state machine runs, `AuthInspector` asks the optional local GeoLite2 lookup for
the country of the connection. The granted session stores that two-letter code
(`sentinel_sessions.country`, schema v6). With `authentication.challenge-when.new-country`
enabled, a valid session from a different country produces the usual `ChallengeNeeded`
verdict instead of a silent pass; the prompt and the `login.challenge` audit row carry the
country, never the address. The check fails open when either side of the comparison is
unknown. See [geoip.md](geoip.md).

## Per-server access rules

`config.yml` can restrict a backend beyond 2FA. The rule is checked before the session and
before the challenge, so a player who does not satisfy it is refused with the configured
message instead of being asked for a button press:

```yaml
access:
  servers:
    rp-main:
      require-link: discord
      require-discord-role: { guild: "123456789012345678", role: "555555555555555555" }
      deny-message-key: access.interview-required
    lobby:
      require-link: none
```

`require-link` names a channel that must be linked; `require-discord-role` asks the Discord
gateway whether the linked Discord account is a member with that role. `default` is used
when the target server has no entry. The message key is arbitrary and lives in
`lang/<locale>.yml`; `access.interview-required` is the default.

Discord account changes are restricted separately. `messengers.yml` has both `guilds`
(where slash commands are registered in guild scope) and `allowed-guilds` (from which
guilds `/link`, `/unlink`, `/recovery`, `/notifications` and `/sentinel` are accepted).
When `allowed-guilds` is empty it falls back to `guilds`; when both are empty there is no
restriction. DM cards and buttons still work after linking, because the decision is tied to
the delivered card, not to a guild.

## Roles and groups

`roles.yml` maps player facts to Discord roles. Rules can use `linked`, `2fa-active`,
`group:<name>`, `permission:<node>`, `recent-login:<duration>` and `placeholder:<expr>`,
composed with `any`/`all`/`not`. Reusable `groups` with `inherit` keep a network's file
readable, and `give`/`take` accept a role, a group or a list.

Sentinel only removes roles listed in `sentinel_role_grants`, so a moderator's manual role
survives. A failed add is not recorded and is retried on the next run. Reconciliation runs
on link, on an approved login, on `/sentinel roles sync [player]` and every
`sync-interval`; runs for one player are serialized.

With `direction: both` a role granted manually in Discord grants a LuckPerms group through
the `reverse` list, which is how an interview role opens a backend. Sentinel skips roles it
granted itself in that direction, so a game-side group never becomes permanent. Groups and
permissions come from the LuckPerms bridge, placeholders from MiniPlaceholders on Velocity.
The full syntax, semantics and the open review points are in
[roles-syntax.md](roles-syntax.md).

## Observability and safety

- Rate limits from `config.yml` are enforced at the gate (`per-player`, `per-network`),
  for channel decisions (`per-channel-account`) and for `/2fa resend`
  (`prompt-cooldown`). A refusal does not spend another limiter's token.
- `sessions.sliding` extends a session on every successful login; the session is still
  bound to its network prefix.
- Audit rows older than `audit.retention` are pruned in the background.
- Every audit action is also sent to channels that declare `AUDIT_SINK` and have an audit
  destination configured (`audit-channel`, `audit-chat`, `audit-peer`).
- `channels.disabled` skips a channel at startup and `channels.required-capability`
  decides whether a link counts as 2FA for `required-for`.
- The account locale is stored by `/sentinel lang`; messages fall back to the client locale
  when `localization.use-client-locale` is true.

## Discord Linked Roles

`discord.linked-roles` publishes `sentinel_linked`, `sentinel_linked_since`,
`sentinel_sessions` and `sentinel_frozen` as role connection metadata. Values are written only
with a member's OAuth2 token from `/linked-roles`; the token is stored encrypted and reused on
link, approval, freeze, revoke and unlink. Registration and pushes are best-effort and never
block a login. See [linked-roles.md](linked-roles.md).

## Metrics

`Metrics` counts challenges, decisions, grants, prompt delivery time and the time to confirm,
plus the number of tracked player actors. `metrics.enabled` starts a small Prometheus
endpoint on the configured loopback address. No player labels are exported. See
[metrics.md](metrics.md).

## Login history

`/2fa history` and the channel `/history` command read the last 20 rows of
`sentinel_audit`. Addresses are masked before they are written; no full IP is stored in a
history row. See [history.md](history.md).

## Second-admin approval

For groups in `authentication.four-eyes.groups` a new-network login needs the player and a
second admin. The player card moves to `AwaitingApproval`; a service card in
`messengers.yml` `discord.service-channel` is approved by a member with an `admin-roles`
role. `sentinel_pending_approvals` stores the request. See [four-eyes.md](four-eyes.md).

## Account freeze and stolen account

A frozen account is refused before the session and before the card, even with a valid
session. The flag lives in `sentinel_account_flags` with the reason and the actor that set
it.

- `/sentinel freeze <player> [reason]` — admin freeze plus audit.
- `/sentinel unfreeze <player>`.
- `/sentinel stolen <player>` — freeze, revoke every session, ban the current network if the
  player is online, write `account.stolen` to audit and publish the revocation to the
  cluster.
- Self-service in Discord/Telegram/VK: `/freeze`, `/unfreeze`; the same action through
  `ChannelContext.setFrozen`.
- The login kick uses `auth.frozen` with the stored reason.

## Primary authentication

Sentinel never owns the primary password. An `AuthIntegration` (built-in AuthMe on Paper,
LimboAuth on Velocity, or an addon) reports whether the player finished the primary login
and exposes a password change through its API. The gate starts only after that answer is
true, and no password is ever sent as a command string. See
[auth-integrations.md](auth-integrations.md).

## Cluster

`cluster.enabled` turns on lease-based leader election and a cross-node event queue.
`sentinel_leases` elects one messenger node; `sentinel_events` plus
`sentinel_event_acks` fan out session revocations to every proxy exactly once. Channels
start only while this node holds the lease. See [cluster.md](cluster.md) for the protocol
and limitations.

## Configuration and localization

Configuration is split by responsibility and validated before it is applied, so a broken
reload never changes the running behaviour:

| File | Contents |
| --- | --- |
| `config.yml` | Storage, policies, sessions, linking, rate limits, bans, localization, cluster |
| `messengers.yml` | Tokens, Discord `guilds`/`allowed-guilds`, Telegram and VK settings |
| `roles.yml` | Role and nickname synchronization rules |
| `lang/<locale>.yml` | All messages, in MiniMessage; see [messages.md](messages.md) |

Messages are selected by the account locale, then the player's client locale, then
`localization.default-locale`. A translation may be partial: missing keys fall back to
`lang/en.yml`. Shipped locales are `en` and `ru`; a server can add its own file without a
code change, and players choose a locale with `/sentinel lang`. The full key reference is
in [messages.md](messages.md).

```yaml
localization:
  default-locale: en
  use-client-locale: true
```

## Packaging

- **Velocity**: one self-contained shadow jar with the JDBC drivers. Cloud, Caffeine,
  Configurate, Exposed and HikariCP are relocated under `dev.roxandi.sentinel.libs`.
  LuckPerms, MiniPlaceholders and LimboAuth are optional dependencies.
- **Paper**: one self-contained shadow jar with `plugin.yml`; Cloud and MCCoroutine are
  relocated. AuthMe is a soft dependency.

## Testing

The reducer is pure, so the whole state machine is tested without a server, database or
messenger. Storage is covered by integration tests on SQLite and H2. Every locale file must
contain all keys of `en.yml`; a test enforces it.
