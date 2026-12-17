# Velocity staff-only with Telegram

**Expected:** JDK 21, Velocity 3.4.0, Sentinel 2.2, Paper 1.21.11 backends.
**Requires:** online-mode proxy, console, LuckPerms 5.4+ for Velocity, two test
accounts, private network. **Result:** staff wait before gameplay; ordinary players
skip 2FA even with voluntary links.

## Prepare the network

1. With traffic closed, stop the proxy and backends. Install the packaged
   `Sentinel-Velocity-<version>.jar` (exact candidate suffix, never `-plain`) and
   LuckPerms in the **proxy** `plugins/`. For example, version `2.2.0-rc.1` would
   produce `Sentinel-Velocity-2.2.0-rc.1.jar`. Install no Sentinel JAR on backends.
2. Merge these keys into `velocity.toml` (top-level keys before tables). Example:
   all processes share a host, with distinct loopback ports.

   ```toml
   online-mode = true
   player-info-forwarding-mode = "modern"
   forwarding-secret-file = "forwarding.secret"

   [servers]
   lobby = "127.0.0.1:25566"
   survival = "127.0.0.1:25567"
   try = ["lobby"]
   ```

3. Bind each Paper backend to loopback or a private interface; firewall its port to
   only the proxy. Verify a direct external connection fails **before** setting backend
   `server.properties` to `online-mode=false`. Set `settings.bungeecord: false` in
   `spigot.yml`. In `config/paper-global.yml` set `proxies.velocity.enabled: true`,
   `proxies.velocity.online-mode: true` (match the proxy), and `proxies.velocity.secret`
   to the exact protected contents of `forwarding.secret`. Restart all backends.
4. Choose one waiting method below. For an existing installation, [back up](../administration/maintenance.md)
   before changing it.

## LimboAPI

1. Install [LimboAPI 1.1.27](https://github.com/Elytrium/LimboAPI/releases) on the
   proxy. LimboAPI 1.2.0 needs Java 25 and a recent proxy; it can stop this stack.
2. Follow [Telegram and files](../../examples/2.2/README.md#telegram-and-files)
   with `data=plugins/sentinel`, `recipe=velocity` ([config](../../examples/2.2/velocity/config.yml)).
   For [PostgreSQL](postgresql.md) use `recipe=postgresql` instead.
3. Continue to [enrollment](#enrollment-and-verification). Expect `hold-limbo`.

## Dedicated waiting backend

1. Without LimboAPI, provision a separate restricted Paper backend on port 25568
   using the same forwarding and firewall settings. Add `waiting = "127.0.0.1:25568"`
   under `[servers]`; keep `try = ["lobby"]`. Start it before the proxy.
2. This backend is exempt from the gate. Give it no valuable world, shared inventory,
   staff privileges, transfer shortcuts or gameplay commands. Restrict interaction
   and chat there; verify players cannot reach gameplay while waiting.
3. Use [Telegram and files](../../examples/2.2/README.md#telegram-and-files) with
   `data=plugins/sentinel`, `recipe=velocity-waiting`. Its [config](../../examples/2.2/velocity-waiting/config.yml)
   sets `authentication.waiting-server: waiting`. Expect `hold-server`; a loaded
   virtual limbo takes precedence. Restart after any change of method.

## Enrollment and verification

1. Start the proxy. Run `sentinel doctor` there. Check database, Telegram, waiting
   method and modern forwarding against the [runbook](../administration/runbooks.md).
   Verify the same player UUID on proxy and backend.
2. With no staff membership yet, join as StaffTest through the proxy, complete
   [first link](paper.md#first-link) and disconnect. An already required, unlinked
   player is refused. Use a separate test account for that negative check.
3. In the **proxy console**, create an empty `staff` group if needed. Grant either
   group membership or the direct permission, not both, to test each independently:

   ```text
   lpv creategroup staff
   lpv user StaffTest parent add staff
   lpv user StaffTest permission check group.staff
   sentinel revoke StaffTest
   ```

   Alternatively use `lpv user StaffTest permission set sentinel.require true`
   and `lpv user StaffTest permission check sentinel.require`. Backend-only grants
   do not count. Restart for changes to the YAML selectors.
4. Reconnect. Confirm the player waits in virtual limbo or **only** on `waiting`,
   never on `lobby` or `survival`. Deny: expect disconnect. Retry and approve:
   expect `lobby`. Switch with `/server survival` (grant `velocity.command.server`
   to the tester if needed). Expect no second challenge on that verified connection.
5. Reconnect from the same address: expect session reuse. Join as RegularTest with
   neither selector: expect immediate gameplay. Repeat after voluntary linking with
   a different Telegram account: still no challenge. Revoke StaffTest again and
   verify a fresh challenge. Allow for [rate limits](../configuration/config.md#security).
6. Complete the [recovery drill](paper.md#recovery-drill) and
   [release checks](../../examples/2.2/README.md#release-check) before opening traffic.
