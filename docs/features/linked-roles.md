# Discord Linked Roles

**Sentinel 2.2 (expected) · Paper or Velocity.** With a Discord application and
HTTPS callback, let a member authorize updates to their role connection.

Linked Roles let a guild gate roles on Sentinel state. Discord calls this "role connections":
the app publishes a fixed set of fields, each member authorizes the app once, and Sentinel
then writes that member's values.

```yaml
discord:
  linked-roles:
    enabled: false
    # Must match the redirect URI registered in the Discord application exactly.
    redirect-uri: "https://sentinel.example.com/linked-roles"
    client-secret: "${DISCORD_CLIENT_SECRET}"
    callback:
      enabled: false
      bind: 127.0.0.1
      port: 9200
```

Enable "Linked Roles" in the Discord developer portal, add the redirect URI there, and give
the application the `role_connections.write` scope (Sentinel requests it in the authorization
URL). The bot token alone cannot write member values.

## Published fields

| Key | Type | Meaning |
|-----|------|---------|
| `sentinel_linked` | boolean | A channel is linked to the game account |
| `sentinel_linked_since` | datetime | When the first channel was linked |
| `sentinel_sessions` | integer | Valid sessions across the linked accounts |
| `sentinel_frozen` | boolean | Logins are blocked |

Field names and descriptions are registered with `updateRoleConnectionMetadata` when the bot
connects, so the guild admin sees them in the Discord role editor. Metadata registration is
idempotent; Sentinel sends the same four records on every start.

## Authorization flow

1. The member runs `/linked-roles` in Discord and gets an ephemeral authorization link.
2. The link points at Discord's OAuth2 page with `role_connections.write identify`.
3. Discord redirects the browser to `redirect-uri` on the configured callback listener.
4. Sentinel exchanges the code for an access token, stores it **encrypted** in
   `sentinel_channel_data` (AES/GCM, `secret.key`), and writes the current values.
5. When the player later links, approves a login, freezes the account, revokes sessions or
   unlinks, the stored token is reused to refresh the connection. An expired token is
   refreshed with the refresh token.

The token is never logged and never leaves the data directory. A member who has not
authorized simply has no token: Sentinel then skips the update instead of failing a login.

## Callback listener

The callback is a small JDK HTTP server. It only needs to be reachable by Discord's browser
redirect, so a reverse proxy in front of `127.0.0.1:9200` is the normal setup. The path is
taken from `redirect-uri`. Every state value is single-use and only the configured redirect
URI is accepted.

## Limits

- Discord allows at most five metadata records; Sentinel uses four.
- Values are written only after the member authorizes; there is no bulk backfill.
- The callback must be served over HTTPS in production; Discord rejects plain HTTP redirect
  URIs.
- The role conditions themselves are configured by the guild admin in Discord and are not
  part of Sentinel's configuration.

Next: [run `/linked-roles`](../administration/commands.md#in-the-messengers) and check the member's connection in Discord.
