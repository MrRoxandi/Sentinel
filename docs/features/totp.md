# TOTP codes

**Sentinel 2.2 (expected) · Paper or Velocity.** Have the matching `Sentinel-TOTP`
jar and an authenticator app ready. Verify a login with a time-based code.

Authenticator apps (Google Authenticator, Aegis and others) as a second factor, without any
bot. Shipped as the addon `Sentinel-TOTP`.

## Install

Put the jar into the `addons/` folder of the Sentinel data directory and restart.

## Use

1. `/link totp`, then add the shown key (or the copied `otpauth` link) to the app.
2. `/2fa code 123456` to confirm the setup. Keep the recovery codes if any are shown.
3. At the next login that needs confirmation, type `/2fa code 123456`. On Paper 1.21.7+ the
   code is entered in the login dialog.
4. `/2fa unlink totp` removes it.

TOTP can be combined with a messenger: whichever answers first wins.

## Details

RFC 6238, SHA-1, 6 digits, 30 second step, one step of clock drift. A used code never works
again. Wrong codes are limited by `security.rate-limits.per-channel-account`. The secret is
stored encrypted with `secret.key`. The server clock must be correct.

Next: [clear test sessions](../administration/commands.md#players) and reconnect with the authenticator.
