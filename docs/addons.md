# Addons

Sentinel discovers channels and primary-auth integrations from jars in
`plugins/sentinel/addons/`. The built-in Discord, Telegram and VK channels use the same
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
`sentinel-api`, Kotlin, coroutines, Adventure and Configurate; everything else it must ship
and relocate itself.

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
- `verifyCode`: code channels (TOTP, e-mail OTP);
- `notify/audit`: notifications and audit sinks.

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
- Addon class loaders are closed on shutdown.

## Versioning

`sentinel-api` follows semver. `apiVersion` is the major number; binary compatibility is
checked by the API module. A future `sentinel-api-testkit` will provide a fake
`ChannelContext` for unit tests.
