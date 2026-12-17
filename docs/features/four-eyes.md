# Second-admin approval (four eyes)

**Sentinel 2.2 (expected) · Paper or Velocity.** Have a working Discord bot and a
second administrator with an eligible role. Test that one approval alone cannot grant entry.

For sensitive groups a login needs two independent approvals: the player in their own
messenger, then an admin in the Discord service channel.

## Configuration

```yaml
authentication:
  four-eyes:
    groups: [admin, moderator]
```

```yaml
# messengers.yml
discord:
  service-channel: "123456789012345678"
  admin-roles: ["345678901234567890"]
```

The player must be in one of the configured LuckPerms groups (Velocity) or have the
`group.<name>` permission (Paper). On Paper such servers use the in-world hold instead of the
login dialog. The service channel must be a text channel the bot can
write to; admins are recognised by `admin-roles` (role ids, not user ids).

## Flow

1. The player connects; `AuthInspector` adds `secondApproval = true` to the challenge when
   the group matches.
2. The normal card is delivered to the player's linked channels.
3. The player presses **Allow**; the reducer moves to `AwaitingApproval` and the core sends
   a service card with **Approve login** / **Deny login** buttons.
4. `sentinel_pending_approvals` stores `challenge_id`, player, requester, status, creation
   and expiry. The row is `PENDING` until resolved.
5. A second admin presses a button. The core rejects the player's own linked account as the
   second approver.
6. **Approve** grants the session (the trust flag chosen by the player is preserved);
   **Deny** kicks the player and closes both cards. Both outcome and actor go to audit
   (`login.second-approved` / `login.second-denied`).
7. Timeout, disconnect, revoke or a new connection close the service card and mark the DB
   row `EXPIRED` / `CANCELLED`.

## Store

`sentinel_pending_approvals`:

| Column | Meaning |
| --- | --- |
| `challenge_id` | Primary key, matches the login challenge. |
| `player_uuid` | The player being approved. |
| `requested_by` | Channel account that made the first approval. |
| `status` | `PENDING`, `APPROVED`, `DENIED`, `EXPIRED`, `FAILED`. |
| `created_at`, `expires_at` | Milliseconds. |
| `resolved_by`, `resolved_at` | Who and when, once resolved. |

## Limitations

- The in-memory service-card reference is not persisted; after a restart the pending rows
  can be expired but the old Discord message is not edited. Persisting the service
  `DeliveryRef` in `sentinel_prompts` is the next step.
- `admin-roles` must be non-empty; otherwise no admin can press the button (fail closed).
- A challenge has one timeout shared by the player and the second admin.
- The service card is Discord-only; Telegram/VK admin approvals are not implemented.

Next: [reconnect without a session](../getting-started/staff-rollout.md#check-enforcement) and verify both approvals.
