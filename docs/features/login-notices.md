# Login notices from a new address

**Sentinel 2.2 (expected) · Paper or Velocity.** With a linked messenger and a valid
session, check when a change of address sends a notice.

A session covers a network, not a single address: with `sessions.ipv4-prefix: 24`, or with
`bind-to-network: false`, another address can log in through the same session without a
card. Sentinel remembers the exact address each session was last used from. When a login
passes through a session from a different address, every linked messenger with
notifications enabled gets a short notice:

```
Login from a new address
Player: Roxandi
Address: 203.0.113.x
Country: DE
Server: survival
Client: vanilla
Time: 2026-12-10T18:04:11Z
[ It wasn't me ]
```

The login is not held or delayed; the notice is only information. The address is masked
unless `security.mask-address-in-prompts` is `false`. Country, server and client are shown
when known.

## "It wasn't me"

The button freezes the account, the same as `/freeze` in the messenger: every session is
revoked, the player is kicked and cannot log in until the account is unfrozen. The notice
is edited to say so (in VK it is replaced by that text). Only a messenger account linked to
that player can press it; anyone else gets "This request is no longer valid." and nothing
changes.

The freeze is audited as `account.frozen` with the actor `channel:<channel>:<account id>`
and the reason "Login reported as not yours via <channel>", so it shows in `/history`.
Unfreeze with `/unfreeze` in the messenger or `/sentinel unfreeze` once the password is
changed.

## When no notice is sent

- The address is the same as the last login through that session.
- The session was granted before Sentinel 2.2 (no address stored yet); the next login
  records it.
- A messenger has notifications turned off (`/notifications off`) or cannot send them.
- `sessions.notify-new-address: false`.

A login that needs a card never gets a notice: the card already asks.

## Configuration

```yaml
sessions:
  notify-new-address: true
```

Texts are `notice.title`, `notice.time`, `notice.not-me`, `notice.frozen` and
`notice.freeze-reason` in the language files; the field labels reuse `prompt.*`.

## Storage

`sentinel_sessions.last_address` (schema v7) holds the full address of the last login
through the session, set on grant and on every session login. It is removed with the
session.

Next: [compare the notice to login history](history.md).
