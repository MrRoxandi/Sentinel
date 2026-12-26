# Addons

**Sentinel 2.2 (expected) · Paper or Velocity.** With JDK 21 and the matching
`sentinel-api`, build and test a channel or primary-auth integration.

Sentinel discovers channels and primary-auth integrations from jars in
`plugins/sentinel/addons/` (Velocity) or `plugins/Sentinel/addons/` (Paper).
The built-in Discord, Telegram and VK channels use the same
contract; an addon has no extra privileges.

## Jar

```
my-addon.jar
  META-INF/services/dev.roxandi.sentinel.api.addon.SentinelAddon
  com/example/MyAddon.class
```

The service file contains one line with the implementation class:

```
com.example.MyAddon
```

The addon is loaded in its own `URLClassLoader` whose parent is Sentinel's loader. It sees
`sentinel-api`, Kotlin, coroutines and Adventure; everything else it must ship and relocate
itself.

## Entry point

```kotlin
@AddonInfo(id = "acme:matrix", version = "1.0.0", apiVersion = 1, authors = ["Acme"])
class MatrixAddon : SentinelAddon {
    override fun channels(): List<AuthChannel> = listOf(MatrixChannel())
    override fun authIntegrations(): List<AuthIntegration> = emptyList()
}
```

`apiVersion` is the major API version; a mismatch refuses the addon with a clear log line
and does not half-register it. Ids must be namespaced with `namespace:` for third-party
addons; `discord`, `telegram`, `vk`, `totp` are reserved.

## Channel contract

Implement `AuthChannel` from `sentinel-api`:

- `id`, `capabilities`, `linking`;
- `start(ctx)`: connect, create clients, launch pollers in `ctx.scope`;
- `stop()`: cancel everything;
- `deliver/conclude`: login cards;
- `verifyCode`: code channels (TOTP, e-mail OTP); the player types `/2fa code <digits>`;
- `LinkingFlow.InGameSetup`: `/link <id>` runs your setup. `showQr` is shown as a
  click-to-copy line, and `askCode("")` uses the built-in localized question;
- `notify/audit`: notifications and audit sinks;
- `deliverNotice`: a [login notice](../features/login-notices.md), asked only of channels
  with `Capability.NOTIFICATIONS`. Offer an "It wasn't me" action that calls
  `ctx.reportUnrecognizedLogin(notice.player.player, from)`; it returns false when `from`
  is not linked to that player. The default does nothing.

`ChannelContext` gives the addon its own data directory (`addons/<id>/`), shared
`ChannelStorage`, `SecretBox`, HTTP client, account lookup, linking and session
self-service. All decisions go through `ctx.submitDecision`; the core still validates that
the sender is linked to the player of that challenge.

## Storage

`ChannelStorage` is backed by `sentinel_channel_data` (channel, external id, key, value).
`markUsedOnce` is the one-time-code guard for TOTP steps. Secrets should be encrypted with
`ctx.secrets` before storing.

## Auth integrations

An addon can provide a primary-auth bridge (LimboAuth, AuthMe, a fork) through
`AuthIntegration`:

```kotlin
class LimboAuthIntegration : AuthIntegration {
    override val id = "limboa:auth"
    override suspend fun isAuthenticated(player: UUID) = /* plugin API */
    override suspend fun changePassword(player: UUID, current: String, new: String) = /* API */
}
```

No command string, password never reaches a command logger. The integration is registered
when the addon loads and is available to the core and the platform adapters.

## Lifecycle

- Addons load in `onEnable`; a broken jar is reported and skipped.
- Addon channels start asynchronously and are part of `core.channelStatuses()`.
- `/sentinel addons` lists id, version and channels on Velocity.
- Both platforms load addons; the directory is `addons/` inside the plugin data directory.
- Addon class loaders are closed on shutdown.

## TOTP

`Sentinel-TOTP-<version>.jar` is the built-in example of a code channel (RFC 6238, SHA-1,
6 digits, 30 seconds). Put it into `addons/`, then `/link totp`, add the key to an authenticator
app and confirm with `/2fa code`. The secret is stored encrypted with `secret.key`, one step of
clock drift is accepted and a used code never works again. `/2fa unlink totp` removes it.

## Testing

`sentinel-api-testkit` has `FakeChannelContext` (in-memory storage, recorded decisions and
`unrecognizedLogins`),
`InMemoryChannelStorage`, `FakeSecretBox` and `FakeSetupScope` for in-game setup:

```kotlin
val ctx = FakeChannelContext(this)
channel.start(ctx)
val account = setup(FakeSetupScope { shown -> codeFor(shown.texts.single()) })
```

Player setup of TOTP is described in [TOTP codes](../features/totp.md). See `TotpChannelTest` for a complete example. Neither artifact is published to a Maven
repository: include them as a composite build or build them from this repository.

## Events for other plugins

Anti-cheats, loggers and other plugins can react to confirmed and denied logins without
writing an addon. Add the Sentinel jar as a `compileOnly` dependency and listen as usual.

| Event | Velocity | Paper |
| --- | --- | --- |
| Login confirmed in a channel, session stored | `dev.roxandi.sentinel.velocity.event.SentinelLoginApprovedEvent` | `dev.roxandi.sentinel.paper.event.SentinelLoginApprovedEvent` |
| Login denied in a channel | `dev.roxandi.sentinel.velocity.event.SentinelLoginDeniedEvent` | `dev.roxandi.sentinel.paper.event.SentinelLoginDeniedEvent` |

These are non-cancellable notifications. Sentinel publishes at most one result per challenge:

- **Approved** means the session was stored and the core committed `Verified` for that
  challenge. Platform release runs independently. The player may not have joined yet or
  may already have disconnected.
- **Denied** means the core accepted a denial or ban. `banned` means the decision requested
  a network ban, not that the write or kick has finished.
- Reused sessions, observation mode, administrative bypass and other unchallenged logins
  fire neither event. Neither do timeouts, cancelled challenges, failed grants, invalid
  codes, stale callbacks or losing decisions.

Both carry `player` (UUID) and `channel`, the winning player factor (`discord`, `telegram`,
`vk`, `totp` for a verified login code, or an addon's id). With four-eyes approval, the
first approval alone fires nothing. The final event retains `channel` and sets `secondChannel`
to the deciding administrator's channel, even if both used Discord. A second-stage refusal
is a denial without a ban. For a single decision `secondChannel` is null.

**Paper:** both events run asynchronously on a worker thread. Keep handlers short. Schedule
player or world access on the server's main thread (the appropriate entity or region
scheduler on Folia), then look up the player again by UUID and check they are still online.

```kotlin
@EventHandler
fun onApproved(event: SentinelLoginApprovedEvent) {
    logger.info("${event.player} confirmed a login via ${event.channel}")
}
```

`SentinelApi.get().events` exposes the same results as `LoginApproved` and `LoginDenied`
with `via` and `secondVia` for the two channels. This live stream has no replay.

## Versioning

`sentinel-api` follows semver. `apiVersion` is the major number; binary compatibility is
checked by the API module.

Next: [install on a test instance](../getting-started/installation.md) and [check startup logs](../administration/logging.md#at-startup).
