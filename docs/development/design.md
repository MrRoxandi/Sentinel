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
| `sentinel-api-testkit` | In-memory `ChannelContext` and setup scope for addon unit tests |
| `sentinel-addon-totp` | TOTP code channel, shipped as an addon jar |
| `sentinel-core` | State machine, policies, sessions, linking, roles, rate limits, audit, config, localization |
| `sentinel-storage` | Repositories, schema migrations and the connection pool |
| `sentinel-messenger-discord` | JDA client, slash commands, roles, nicknames |
| `sentinel-messenger-telegram` | Bot API client, inline keyboards |
| `sentinel-messenger-vk` | Community API client, callback keyboards |
| `sentinel-velocity` | Proxy gate, waiting backend, commands, placeholders |
| `sentinel-paper` | Standalone gate, login dialog, commands, placeholders |

The build produces `Sentinel-Velocity-<version>.jar`, `Sentinel-Paper-<version>.jar` and the
optional `Sentinel-TOTP-<version>.jar` addon. All target Java 21.

## Login flow

1. A player connects. Sentinel loads the account, its links, the active sessions and the
   network bans in one database round trip.
2. A banned network or a frozen account is refused. An emergency bypass from the console
   (`sentinel bypass`) lets the player in without a challenge or a session.
3. With `staff-only`, a player outside `required-for` continues whatever links they have.
   The gate snapshots the policy once and checks permissions and `group.<name>` nodes
   together for both staff and four-eyes rules. An unavailable live check denies entry;
   it is neither a negative match nor a storage failure.
   If the player is not linked and 2FA is optional for them, the connection continues. If
   2FA is required for them, only fresh observation admits them. `Deployment` owns the
   pre-login block, one-way setup marker and mode shared by the inspector, log and doctor.
   Platforms install the block before loading configuration and release it after normal
   gate installation or explicit maintenance. Registration alone does not make a channel
   ready. See [startup and recovery](../getting-started/installation.md#startup-and-recovery).
4. If a valid session covers this network, the connection continues without a challenge.
   When the session was last used from another exact address (a wider prefix, or
   `bind-to-network: false`), every linked channel with notifications gets a
   [login notice](../features/login-notices.md) with an "It wasn't me" button. Nothing
   waits for it; the button freezes the account.
5. Otherwise the player is moved to the configured waiting backend (Velocity) or held in
   the connection configuration phase (Paper), and a card with the address, server, client
   and expiry time is sent to every linked channel that has notifications enabled. A
   channel that throws is retried twice; the player is told which channels got no card.
6. The reducer accepts the first valid decision at each stage. It carries the player's
   factor and optional second approver's channel through `Granting`. Only a committed
   denial or a stored session accepted into `Verified` produces a [login event](addons.md#events-for-other-plugins).
   Publication and platform release or kick are independent effects; listeners have no veto.
7. An approval issues a session bound to the network prefix: `/32` for IPv4, `/64` for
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
    data class Verified(val conn: ConnectionInfo, val since: Instant, val completedTwoFactor: Boolean = false) : AuthState
    data class Closed(val reason: CloseReason) : AuthState
}
```

| From | Event | To | Effects |
| --- | --- | --- | --- |
| `Idle` | `Connect` | `Checking` | load account, links, session, ban |
| `Checking` | not linked, 2FA optional | `Verified` | release |
| `Checking` | not linked, 2FA required | `Closed` | kick with the linking hint |
| `Checking` | console bypass active | `Verified` | release, audit `login.bypass` |
| `Checking` | valid session | `Verified` | release, touch the session with the address, notice if the address is new |
| `Checking` | network banned | `Closed` | kick |
| `Checking` | approval needed | `Challenged` | hold, send cards, schedule timeout |
| `Challenged` | approve | `Granting` | grant a session for the current epoch |
| `Granting` | granted | `Verified` | release, close cards, audit |
| `Challenged` | deny or ban | `Closed` | kick, persist ban, close cards, audit |
| any | decision with a stale challenge id | unchanged | ignore |
| any | disconnect | `Idle` | close cards, unload the actor |

`Verified` means admitted by Sentinel. Only `Granted` sets `completedTwoFactor`; exemptions,
bypasses, fail-open decisions and reused sessions do not. Platform bindings associate the
player object with a connection UUID. Replacing a generation cancels its gate, code wait
and pending actor effects. Platform callbacks recheck ownership before acting; audit,
revocation and prompt cleanup survive replacement. Player and network token buckets are
checked and charged together, without holding the lock during I/O.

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
| `sentinel_sessions` | Issued sessions: network prefix, last exact address (schema v7), epoch, trusted flag, expiry |
| `sentinel_link_codes` | Linking codes in both directions, stored as hashes with a TTL |
| `sentinel_bans` | Network bans with reason, author and optional expiry |
| `sentinel_prompts` | Legacy journal; migration 8 copies open refs into the delivery journal |
| `sentinel_prompt_deliveries` | One pending card per delivery UUID, including its owner, provider ref, challenge, expiry and settlement outcome |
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

Paper is for standalone servers without a proxy. A linked player is asked for the second factor
in the connection configuration phase, before entering the world: a dialog names the channels the
card went to, offers "send again" and "disconnect", and has a code field when a code channel is
linked. Nothing about the world is loaded or changed while they wait.

The dialog needs Minecraft 1.21.7 or newer. The player instead joins and waits in place when:

- the server is older than 1.21.7;
- a primary login plugin such as AuthMe is registered, because it authenticates in the world;
- `authentication.staff-only` is true or `authentication.four-eyes.groups` is not empty:
  the dialog has no live permissions and defers the decision until join;
- the player has no qualifying link, so that `required-for` is evaluated with their permissions.

The in-world gate blocks movement, interaction, inventory changes, damage, chat and commands
other than `/2fa` and `/link`. It starts at join, or after primary authentication. Sentinel
never teleports the player or writes game mode, flight, invulnerability or potion effects.
Existing blindness ticks normally. A pending, failed or cancelled external teleport has its
normal server result; approval never moves the player back. The world remains visible.

Each gate belongs to a connection ID and the exact joining player entity. Approval opens it
even if the hold notification arrives later. Denial and timeout kick the player; a cancelled
kick leaves the gate closed. Quit and disable discard the gate with no player state to restore.
The configuration dialog hands approval to the same channel only, once. A missing or expired
handoff falls back to the world gate. A UUID-only close event cannot identify that channel,
so abandoned dialogs expire at the challenge timeout plus grace, approved handoffs after 10 s.

The Paper jar declares `folia-supported: true`. Database, messenger and state machine work
runs off the server thread. World gate effects recheck ownership on the player's
`EntityScheduler` (main thread on Paper, owning region on Folia). The configuration dialog
uses the connection directly. Live Folia verification still requires a region transition:
repeat approval, denial, timeout, immediate reconnect and disable while an external teleport
is pending, then with it cancelled. Check both players' gate state and the properties above.

The Paper jar is self-contained (Kotlin, coroutines, Exposed and drivers are shaded) and reads the
same `config.yml`, `messengers.yml`, `roles.yml` and `lang/` files.

## Discord interactions

- Slash commands for self-service; `/link` without options opens a modal asking for the code.
- Buttons on login and second-approval cards.
- User context menus for members with an `admin-roles` role, in allowed guilds only:
  "Sentinel: account status" and "Sentinel: freeze account", which asks for the reason in a modal
  and records the admin as the actor.

## Code channels

A channel with `CODE_VERIFICATION` has no card. A linked one counts as reachable, so the login
waits for `/2fa code <digits>` (or the Paper dialog field) next to any push cards. Wrong codes are
limited by `security.rate-limits.per-channel-account`. A channel with in-game setup is linked with
`/link <channel>` and removed with `/2fa unlink <channel>`.

An account that already has a link can add or remove links only after the current login passed 2FA.
A held player cannot run administrative commands.

## Channels

A channel is any way to confirm a login: a built-in messenger, a TOTP app, e-mail, or a
third-party addon. Built-in channels use the same public API as addons and have no extra
privileges.

```kotlin
interface AuthChannel {
    val id: ChannelId
    val capabilities: Set<Capability>

    suspend fun deliver(to: ChannelAccount, prompt: LoginPrompt): DeliveryRef?
    suspend fun deliverCard(to: ChannelAccount, prompt: LoginPrompt): DeliveryResult
    suspend fun refresh(ref: DeliveryRef, prompt: LoginPrompt): Boolean
    suspend fun conclude(ref: DeliveryRef, prompt: LoginPrompt, outcome: PromptOutcome)
    suspend fun verifyCode(account: ChannelAccount, code: String): Boolean
}
```

Capabilities decide what the core asks of a channel: `PUSH_APPROVAL` (the channel sends a
decision), `CODE_VERIFICATION` (the player types a code), `NOTIFICATIONS`,
`SELF_SERVICE`, `AUDIT_SINK`. A push and a code channel can be combined: the card goes to
Discord while the player may enter a TOTP code instead.

`deliverCard` adapts the legacy `deliver` method by default. Only `Temporary` means
the provider definitely rejected the request and a retry is safe. The core allows
three attempts within ten seconds, respecting provider backoff. `Permanent`,
`Unknown` and timeouts stop automatic retries. If a provider accepted a request
but never returned a ref, Sentinel cannot edit the remote message; its buttons
still require a live challenge.

Each accepted ref is journaled immediately. Resend first calls `refresh`; `false`
means the card needs replacing, while an ambiguous edit keeps the original ref.
Superseded refs are concluded separately. A decision closes available cards
without waiting for slower providers, whose late replies inherit the decision.
`conclude` must be idempotent and throw on failure. Missing adapters, errors and
five-second timeouts leave work for recovery on channel startup and every 30 seconds.
Successful cleanup removes only that delivery.

Use distinct, stable `cluster.node-id` values. Recovery skips locally active refs
and only takes another node's rows after expiry or explicit settlement. Standalone
processes use random owner IDs, so crash recovery there and for legacy rows waits
until expiry. Graceful shutdown settles the local attempts immediately.

Addons are discovered through `ServiceLoader`, loaded in their own class loader and
declared with an API major version. A failing channel is isolated: it becomes degraded and
logins continue through the remaining channels.

## Platforms

Velocity is the main target for a network: Sentinel sits in front of the backends and only
lets a verified connection through. The gate checks once per connection, so switching
between servers afterwards does not touch the database.

While a login is waiting for confirmation, the player is held in a waiting room; the target
server is remembered and joined after approval.

- With LimboAPI installed, the room is a virtual world inside the proxy. Only `/link` and
  `/2fa` typed there are passed to the proxy.
- Otherwise it is the backend named by `authentication.waiting-server`, which never goes
  through the gate itself.

Paper is for standalone servers without a proxy and uses the configuration-phase dialog or the
in-world hold described above.

## Country risk

Before the state machine runs, `AuthInspector` asks the optional local GeoLite2 lookup for
the country of the connection. The granted session stores that two-letter code
(`sentinel_sessions.country`, schema v6). With `authentication.challenge-when.new-country`
enabled, a valid session from a different country produces the usual `ChallengeNeeded`
verdict instead of a silent pass; the prompt and the `login.challenge` audit row carry the
country, never the address. The check fails open when either side of the comparison is
unknown. See [geoip.md](../features/geoip.md).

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
[roles.yml](../configuration/roles.md).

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
- `/sentinel doctor` runs the shared checks of `core.doctor.Doctor` (database round trip,
  tokens, channel states, risky policies) plus the platform's own (where players wait,
  forwarding, login dialog, primary auth) and prints each with a stable `SEN_` code and
  severity. `doctor export` only includes codes, severity and numeric outcome/timeout fields.
- The account locale is stored by `/2fa lang`; messages fall back to the client locale
  when `localization.use-client-locale` is true.

## Discord Linked Roles

`discord.linked-roles` publishes `sentinel_linked`, `sentinel_linked_since`,
`sentinel_sessions` and `sentinel_frozen` as role connection metadata. Values are written only
with a member's OAuth2 token from `/linked-roles`; the token is stored encrypted and reused on
link, approval, freeze, revoke and unlink. Registration and pushes are best-effort and never
block a login. See [linked-roles.md](../features/linked-roles.md).

## Metrics

`Metrics` counts challenges, decisions, timeout stages, grants, prompt delivery time and the time to confirm,
plus the number of tracked player actors. `metrics.enabled` starts a small Prometheus
endpoint on the configured loopback address. No player labels are exported. See
[metrics.md](../features/metrics.md).

## Login history

`/2fa history` and the channel `/history` command read the last 20 rows of
`sentinel_audit`. Addresses are masked before they are written; no full IP is stored in a
history row. See [history.md](../features/history.md).

## Second-admin approval

For groups in `authentication.four-eyes.groups` a new-network login needs the player and a
second admin. The player card moves to `AwaitingApproval`; a service card in
`messengers.yml` `discord.service-channel` is approved by a member with an `admin-roles`
role. `sentinel_pending_approvals` stores the request. See [four-eyes.md](../features/four-eyes.md).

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
[auth-integrations.md](../features/auth-integrations.md).

## Cluster

`cluster.enabled` turns on lease-based leader election and a cross-node event queue.
`sentinel_leases` elects one messenger node; `sentinel_events` plus
`sentinel_event_acks` fan out session revocations to every proxy exactly once. Channels
start only while this node holds the lease. See [cluster.md](../features/cluster.md) for the protocol
and limitations.

## Configuration and localization

Configuration is split by responsibility and validated before it is applied, so a broken
reload never changes the running behaviour:

| File | Contents |
| --- | --- |
| `config.yml` | The essentials and a `preset`; `config.reference.yml` lists every key with its default |
| `messengers.yml` | Tokens, Discord `guilds`/`allowed-guilds`, Telegram and VK settings |
| `roles.yml` | Role and nickname synchronization rules |
| `lang/<locale>.yml` | All messages, in MiniMessage; see [messages](../configuration/messages.md) |

Defaults come from the data classes, or from `Presets.base(name)` when `config.yml` names a
`preset`; a key in the file always wins. `config.reference.yml` is rewritten on each start
and never read.

`ConfigLoader.reload` validates the requested files, preserves startup-bound values in the
active snapshot and reports pending paths. The adapters and doctor read the same snapshot.
See [reload semantics](../configuration/config.md#what-a-reload-applies).

Messages are selected by the account locale, then the player's client locale, then
`localization.default-locale`. A translation may be partial: missing keys fall back to
`lang/en.yml`. Shipped locales are `en` and `ru`; a server can add its own file without a
code change, and players choose a locale with `/2fa lang`. The full key reference is
in [messages](../configuration/messages.md).

```yaml
localization:
  default-locale: en
  use-client-locale: true
```

## Packaging

- **Velocity**: one self-contained shadow jar with the JDBC drivers. Caffeine,
  Configurate, Exposed and HikariCP are relocated under `dev.roxandi.sentinel.libs`.
  LuckPerms, MiniPlaceholders and LimboAuth are optional dependencies.
- **Paper**: one self-contained shadow jar with `plugin.yml`. AuthMe
  and PlaceholderAPI are soft dependencies.
- bStats is relocated in both jars and switched off by `metrics.bstats: false`.
- [DatabaseCopy](../administration/commands.md#moving-to-another-database) runs outside the server.
  It rejects occupied targets before schema setup, reads pages in a serializable source
  transaction and verifies counts inside one target data transaction. The target owns
  its schema history and acquires fresh cluster leases.
- Archives use fixed timestamps and ordering. The tag `vX.Y.Z-rc.N` selects GitHub
  prerelease and Modrinth beta; `vX.Y.Z` selects stable. Both require `sentinelVersion=X.Y.Z-SNAPSHOT`
  in `gradle.properties`. The version without `v` overrides
  `sentinelVersion` for archive names, manifests, descriptors and annotations. To rehearse
  locally with Docker, Python 3.11+ and JDK 21, run `python scripts/release.py plan v2.2.0-rc.1`,
  `./gradlew build --max-workers=1 --no-build-cache -PsentinelVersion=2.2.0-rc.1` and
  `python scripts/release.py stage 2.2.0-rc.1`. Verify `build/release/SHA256SUMS.txt`
  from that directory. Only the two platform jars, TOTP and the checksum file ship.
- Modrinth uses `MODRINTH_PROJECT_ID` (repository variable) and `MODRINTH_TOKEN` (secret).
  Set `SENTINEL_LOGIN_TESTS` to a JSON array of accepted [compatibility](../getting-started/compatibility.md)
  rows, e.g. `{"platform":"Paper","sha":"<full commit SHA>","status":"login-tested","server":"<exact build>","jdk":"<exact build>","client":"1.21.11","evidence":"<run URL>"}`.
  Use `Velocity` for the proxy and include LimboAPI and backend builds in its evidence.
  Missing rows for the tagged commit skip that platform's upload. Record each client separately.

## Testing

The reducer is pure, so the whole state machine is tested without a server, database or
messenger. Storage is covered by integration tests on SQLite and H2, and on PostgreSQL and
MariaDB in Testcontainers: the repository flow, concurrent migrations behind the advisory
lock and `DatabaseCopy` from SQLite. Local builds can skip container tests without Docker.
CI rehearses RC and stable packaging on JDK 21 and 25 respectively, requires both database
runs and retains test reports on failure. Every locale file must contain all keys of `en.yml`; a
test enforces it.
