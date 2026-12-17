# Online-mode servers: no password plugin

**Sentinel 2.2 (expected) · Paper or Velocity.** Start with working online-mode
authentication and a bot. Staff should need confirmation while ordinary players enter normally.

On an online-mode (licensed) server or network Mojang already proves who owns the account,
so a password plugin such as LimboAuth or AuthMe adds nothing. What is left is the case where
the Minecraft account itself is stolen: a leaked Microsoft password, a session token taken by
a malicious mod, a shared PC. For staff accounts that means a griefed world or leaked data.

Sentinel covers exactly that, alone: a login also needs a confirmation in the staff member's
messenger, which the thief does not have.

## Setup

1. Keep `online-mode=true` (Paper) or `online-mode = true` (Velocity). Do not install
   LimboAuth or AuthMe.
2. Start with the [staff policy](../getting-started/staff-rollout.md#staff-policy) in `config.yml`.
   For groups, verify the effective `group.admin` or `group.moderator` permission on the login platform.

   For a server where a stolen staff account is a serious incident, use `preset: strict`
   and keep `staff-only: true`:

   ```yaml
   preset: strict
   authentication:
     staff-only: true
   ```

3. Run `/sentinel doctor`; resolve errors before enrollment.
4. Link every staff account with `/link` and save recovery codes **before** granting the permission or group.

## What changes for players

- Ordinary players notice nothing: they are never asked and need no link.
- Staff confirm a login once per network and session; "Allow and trust" stretches it to
  `sessions.trusted-duration`.
- If every bot is down, an administrator can still get in with the console command
  `sentinel bypass <name> <minutes>`, see [commands](../administration/commands.md).

## Offline-mode servers

On an offline-mode server anyone can join under any name, so Sentinel needs a password plugin
in front of it: LimboAuth on Velocity or AuthMe on Paper, see
[auth integrations](auth-integrations.md). Sentinel then protects the accounts that have a
link; `/sentinel doctor` warns about an offline-mode server without one.

Next: [test the policy with two accounts](../getting-started/staff-rollout.md#check-enforcement).
