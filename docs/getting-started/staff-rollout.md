# Protect one staff account

**Sentinel 2.2 (expected) · [Paper or Velocity](compatibility.md).** Use an isolated
test server, a bot, two test accounts and a separate console. Result: only the staff
account needs approval, and you can recover access without the bot.

## Staff policy

On a fresh install, merge these keys into `config.yml` before the first test join.
Keep existing settings such as `waiting-server`. The default groups on either platform can
already match staff, so start with an empty group list and **no** grants of `sentinel.require`.

```yaml
preset: small-server
authentication:
  enabled: true
  staff-only: true
  required-for:
    permissions: [sentinel.require]
    groups: []
```

Return to [first start](installation.md#first-start) to configure the bot and restart.

## First link

1. Run `sentinel doctor` in the console. Check database and channel readiness and,
   on Velocity, the waiting location. Resolve [errors and warnings](../administration/troubleshooting.md).
2. Join as the test admin. Run `/link`, follow the bot instructions and check `/2fa`
   for the link. Save the recovery codes offline. If needed, request a new set with
   `/recovery` in the linked messenger; keep only the latest set.
3. Grant `sentinel.require` **only** to the linked test admin on the standalone server
   or the proxy. Confirm that the regular player does not inherit it.

## Check enforcement

1. Run `/2fa logout-all` as the test admin, disconnect and reconnect. Verify that
   you cannot play until you approve the card and that approval returns you to the game.
2. Join as the regular player. Expect no card. If either check fails, stop and
   [diagnose the login](../administration/troubleshooting.md).
3. Clear the test admin's sessions again and disconnect. On the isolated test instance,
   [grant one minute of emergency access](../administration/commands.md#emergency-access)
   from the console. Rejoin, check the audit log, disconnect and wait for expiry.
   Reconnect and verify that approval is required again.
4. Link each remaining staff account and save its codes before granting the permission.

**Starting:** a running plugin or observation warning is not proof of protection.
**Enforcing:** a matching account without a session waits for approval.
**Degraded:** storage or delivery failed; [failure policies](../configuration/config.md#authentication)
can deny access or allow a login without a fresh approval.

Next: [review login history](../features/history.md).
