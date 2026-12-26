# GeoIP and country risk

**Sentinel 2.2 (expected) · Paper or Velocity.** Supply a local country database
so country changes can contribute to the login decision.

`security.geoip.database` points at a `GeoLite2-Country.mmdb` file in the data directory.
The file is optional: when it is missing or unreadable, Sentinel logs nothing and country
checks are simply skipped. No download is attempted at runtime.

```yaml
security:
  geoip:
    database: GeoLite2-Country.mmdb   # empty disables the lookup

authentication:
  challenge-when:
    new-country: false                # ask again when the country changed
```

## What is stored

A granted session keeps the ISO country code (`DE`, `FR`, ...) in
`sentinel_sessions.country` (schema v6). The prompt card shows it through
`LoginPrompt.geo`, and `login.challenge` audit rows carry the country and the masked
address. The full IP is never stored.

## The rule

`challenge-when.new-country` compares the country stored on the latest valid session with
the country of the current connection. A mismatch asks for the usual confirmation, exactly
like `new-network` and `new-client-brand`. The two rules are additive.

The rule fails open on purpose:

- no session country (row written before v6, or GeoIP disabled) -> no challenge;
- no current country (private address, address not in the database) -> no challenge.

An unknown country is never treated as a risk signal, so a missing database cannot lock
everybody out.

## Privacy

The lookup is local. Only the derived two-letter code leaves the lookup; the address is
masked before it reaches the prompt or the audit log. Deleting the mmdb file restores the
pre-GeoIP behaviour on the next restart.

Next: [review the challenge rules](../configuration/config.md#authentication).
