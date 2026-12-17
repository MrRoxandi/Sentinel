# Logging and debug mode

**Sentinel 2.2 (expected) · Paper or Velocity.** With console and log access, trace
one test login to identify the failing stage.

Sentinel logs to the server console under the name `Sentinel`.

## At startup

A banner with the version, one line with the storage, messengers and locale, then a warning
for each setting worth a second look: authentication disabled, a failure policy set to
`allow`, an enabled messenger without a token, no waiting server on Velocity, four-eyes
without a service channel. About 20 seconds later the state of every channel is printed.

## While running

| Level | What |
| --- | --- |
| INFO | Every audited event (`login.approved player=... actor=...`), channel starts, cluster leadership. |
| WARN | A card that could not be sent or closed, a channel that failed to start, a Discord role that was not granted, a rejected decision from an unlinked account. |
| ERROR | A login check that failed (the storage failure policy applies), a database that cannot be opened. |

## Debug mode

Set `debug: true` in `config.yml`, or run `/sentinel debug on` (lasts until the next reload
or restart). Lines are marked `[debug/<area>]` and written at INFO level, because the servers
do not let a plugin raise its own log level.

| Area | Shows |
| --- | --- |
| `gate` | The verdict of the login check. |
| `state` | Every state transition and its effects. |
| `prompt` | Card delivery per channel. |
| `decision`, `code` | Which channel answered and whether a code was valid. |
| `roles`, `cluster`, `audit`, `auth` | Role changes, cross-node events, audit details, primary-auth errors. |

## What never appears

Tokens, passwords, linking and recovery codes, TOTP secrets. Debug output does contain
player ids, names, messenger account ids and, in `audit` lines, banned networks: read it
before posting it publicly.

## Common problems

| Symptom | Look for |
| --- | --- |
| "Could not be delivered to any of your channels" | `could not be sent through`; the player must allow direct messages from the bot. |
| Players are never asked | The startup warnings and the `gate` verdict (`ValidSession`, `NotRequired`). |
| Bot offline | `did not start` or `failed to start`, and `/sentinel status`. |

Next: turn off debug with `/sentinel debug off` and [match the symptom to a fix](troubleshooting.md).
