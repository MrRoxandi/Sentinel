# Roles and groups: proposed syntax

Status: implemented, including `direction: both`. This page is both the reference for the
current `roles.yml` and a place to review the next steps. Conditions `linked`, `2fa-active`,
`group`, `permission`, `recent-login` and `placeholder` are evaluated through the LuckPerms
and MiniPlaceholders bridges on Velocity; Paper's PlaceholderAPI bridge arrives with the
Paper adapter.

## Goals

- Map a player fact (link, LuckPerms group, permission, placeholder, recent login) to one
  or more Discord roles on one or more guilds.
- Never touch a role Sentinel did not grant. The source of truth for "what Sentinel gave"
  is `sentinel_role_grants`.
- Keep the file readable when a network has several guilds and dozens of roles: reusable
  groups, inheritance, and `any`/`all`/`not` composition.
- Refuse a broken file with paths instead of producing half a role set.

## File

```yaml
sync-interval: 6h          # background reconciliation
direction: game-to-discord # game-to-discord | both (reserved)
nickname:
  enabled: true
  format: "{minecraft}"    # {minecraft}, {discord}
  guilds: ["123456789012345678"]

groups:
  member:
    roles:
      - { guild: "123456789012345678", role: "111111111111111111" }
  vip:
    inherit: [member]      # expands member first
    roles:
      - { guild: "123456789012345678", role: "222222222222222222" }
  builder:
    roles:
      - { guild: "987654321098765432", role: "333333333333333333" }

rules:
  - when: linked
    give: member

  - when:
      all:
        - linked
        - group:vip
    give: vip

  - when: permission:server.builder
    give: builder

  - when:
      any:
        - group:staff
        - permission:sentinel.admin
    give:
      - { guild: "123456789012345678", role: "555555555555555555" }

  - when:
      all:
        - linked
        - not: group:staff
    take:
      - { guild: "123456789012345678", role: "555555555555555555" }
```

## Conditions

| Form | True when |
| --- | --- |
| `linked` | The player has a Discord link. |
| `2fa-active` | Discord is linked and notifications are enabled. |
| `group:<name>` | The player is in the LuckPerms group, including inheritance. |
| `permission:<node>` | The player has the permission on the proxy. |
| `recent-login:<duration>` | The account was seen within the duration (`30d`, `12h`). |
| `placeholder:<expression>` | The placeholder compares as `>=`, `<=`, `>`, `<`, `==`, `!=`, or is truthy. |

Composite form:

```yaml
when:
  any:           # or all
    - linked
    - group:vip
    - not: permission:staff.bypass
```

An unknown source, an empty value, an unknown group or an inheritance cycle is a
validation error with a path such as `rules[2].give[0]`.

## `give`, `take`, groups

- A target is `{ guild: "...", role: "..." }`; both ids are Discord snowflakes.
- A group name (`member`) is expanded with its `inherit` chain.
- A list mixes role maps and group names.
- `give` adds roles when the condition matches.
- `take` removes roles from the desired set when the condition matches, even if another
  rule also gives that role. This is the escape hatch for "everyone except staff".
- Effective roles = union of all `give` of matching rules, minus all `take` of matching
  rules.

## Reconciliation

For each player with a Discord link:

1. Expand the rules into `desired`.
2. Read `current` from `sentinel_role_grants` for that Discord user.
3. Add `desired - current` and record each successful add.
4. Remove `current - desired` and forget each successful removal.
5. Optionally set the nickname on the configured guilds.

If Discord refuses an add (the bot role is below the target, missing `MANAGE_ROLES`), the
grant is not recorded and the next run retries. A role given manually by a moderator is not
in `current`, so it is never removed. Runs for the same player are serialized by a mutex.

Triggers: link, approved login, `/sentinel roles sync [player]`, and the background
interval. `/sentinel reload` re-reads `roles.yml` before applying anything.

## Reverse direction: Discord role to LuckPerms group

Set `direction: both` and list roles that should grant a group. This is the interview
whitelist case: staff grant a Discord role after approving the application, and Sentinel
adds the LuckPerms group that opens the backend.

```yaml
direction: both

reverse:
  - role: { guild: "123456789012345678", role: "666666666666666666" }
    group: approved
```

Semantics:

1. Read the member's roles through the Discord gateway.
2. If the configured role is present and the group is absent, add the group.
3. If the role is absent and the group is present, remove the group.
4. A role that Sentinel granted itself (present in `sentinel_role_grants`) is skipped, so
   a game-side group never becomes permanent through the round trip.
5. If the member cannot be read (bot offline, member left), nothing is changed.

The group is still a LuckPerms group: access rules (`access.servers`) and `required-for`
groups use the normal LuckPerms data. The reverse direction requires the group mutations
through the LuckPerms bridge.

## Bridges

- **LuckPerms** (`net.luckperms:api`): inherited groups, permissions, add/remove group.
  When LuckPerms is absent the bridge reports no groups and mutations return `false`.
- **MiniPlaceholders** on Velocity: resolves `<tag>` and the PAPI-like `%tag%` alias to
  plain text. When absent, placeholder conditions are false.
- **PlaceholderAPI** on Paper: pending with the Paper adapter.

## What is still open

These are the review points for the next iteration:

- **PlaceholderAPI on Paper**: the MiniPlaceholders bridge covers Velocity; Paper needs its
  own PlaceholderAPI adapter with the Paper platform.
- **Live recalculation**: listen to LuckPerms `UserDataRecalculateEvent` with a 5 s debounce
  instead of waiting for the interval.
- **Temporary roles**: `give: { ..., for: 7d }` could grant a role until a date, stored in
  `sentinel_role_grants.expires_at`. Useful for events and trials.
- **Priorities**: when two rules disagree, a `priority` on the rule would make `take` and
  `give` deterministic instead of "take wins".
- **Per-guild overrides**: a `guilds:` block could set a different nickname format or
  disable sync for one guild.
- **Dry run**: `/sentinel roles check <player>` printing the diff without applying it.
- **Audit**: every add/remove should land in `sentinel_audit` with the rule that caused it.

## Example: server whitelist

`config.yml` answers "may this player join this backend" with `access.servers`, while
`roles.yml` answers "what does this player wear on Discord". The two can share a condition:

```yaml
# roles.yml
rules:
  - when: permission:server.builder
    give: builder
```

```yaml
# config.yml
access:
  servers:
    build:
      require-link: discord
      require-discord-role: { guild: "987654321098765432", role: "333333333333333333" }
```
