# Primary-auth integrations

**Sentinel 2.2 (expected) · Paper with AuthMe or Velocity with LimboAuth.** Start
with a working password login. Verify that it completes before the second factor.

Sentinel is a second factor. The primary login can be handled by LimboAuth, AuthMe or a
fork; Sentinel only needs to know whether that login is finished and, optionally, to change
the password through the plugin API.

## Contract

An integration implements `AuthIntegration` from `sentinel-api`:

```kotlin
interface AuthIntegration {
    val id: String
    suspend fun isAuthenticated(player: UUID): Boolean
    suspend fun changePassword(player: UUID, current: String, new: String): Boolean
}
```

It is registered with `SentinelCore.registerIntegration` and can come from a built-in
bridge or from an addon (`SentinelAddon.authIntegrations()`).

## AuthMe (Paper)

`AuthMeBridge` detects `fr.xephi.authme.api.v3.AuthMeApi` in AuthMe's class loader, calls
`getInstance()` and wraps it in `ReflectionAuthIntegration`:

- `isAuthenticated(Player)` decides whether Sentinel may start the 2FA gate.
- `changePassword(Player, ...)` is used by the core password API; Sentinel never sends a
  command string, so a password cannot leak into another plugin's command logger.
- If AuthMe is absent or the method shape changed, the bridge is not registered.

On join, the Paper adapter waits (up to five minutes) for AuthMe to report the player as
authenticated before Sentinel starts its own hold. This leaves `/login` usable under
AuthMe's own restrictions and prevents a double freeze.

## LimboAuth (Velocity)

`LimboAuthBridge` tries the known API classes:

```
com.elytrium.limboauth.api.LimboAuthAPI
com.elytrium.limboauth.api.LimboAuthApi
com.elytrium.limboauth.api.LimboAuth
com.elytrium.limboauth.LimboAuth
```

It resolves `getInstance()` or the `INSTANCE` field and requires an `isAuthenticated`
method. The pre-connect listener asks `SentinelCore.isPrimaryAuthenticated` before starting
the gate; if LimboAuth says the player is not authenticated, LimboAuth owns the connection
and Sentinel does not hold a second time.

## Password change

`SentinelCore.changePassword(player, current, new)` delegates to the first registered
integration and returns false when no integration exists or the API refuses. The call is a
suspend function, ready for a Discord modal or a Paper dialog; no password is written to
logs by Sentinel.

## Addon integrations

An addon may ship its own bridge for LimboAuth forks, nLogin, JPremium and so on:

```kotlin
@AddonInfo(id = "acme:auth", version = "1.0.0", apiVersion = 1)
class AuthAddon : SentinelAddon {
    override fun authIntegrations() = listOf(MyAuthIntegration())
}
```

Only the API is used, never a command string, and a failing integration is isolated by the
core.

## Limitations

- The built-in bridges are reflection based because the APIs are optional at runtime; a
  method rename disables the bridge instead of failing the proxy.
- The bridges are covered by `ReflectionAuthIntegrationTest`, not against live
  AuthMe/LimboAuth jars.
- Multiple primary-auth integrations are ANDed: every registered integration must report
  the player authenticated.

Next: [check doctor for the integration](../administration/commands.md#doctor) and [test a staff login](../getting-started/staff-rollout.md#check-enforcement).
