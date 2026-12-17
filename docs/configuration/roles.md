# Roles and groups

Sentinel 2.2, **Velocity only**; Paper ignores this file. Requires a connected
Discord bot with role management rights. Expect the configured roles to appear
after `/sentinel roles sync <player>`. The `group`, `permission` and `placeholder` conditions are
evaluated through the LuckPerms and MiniPlaceholders bridges on Velocity; PlaceholderAPI on
Paper is not supported.

## Fields

Every field below uses `/sentinel reload` on Velocity, independent of preset.
The next reconciliation uses the new rules; a timer already sleeping can finish
its old interval. Review removals before syncing. The shipped file has example
groups, rules and nickname changes; the table shows defaults **when omitted**.

| YAML path | Default | Values and effect |
| --- | --- | --- |
| `sync-interval` | `6h` | Positive [duration](config.md) between background reconciliations. |
| `direction` | `game-to-discord` | `game-to-discord` or `both`; only `both` permits reverse mutations. |
| `nickname.enabled` | `false` | `true` or `false`; enable nickname changes (Manage Nicknames required). |
| `nickname.format` | `{minecraft}` | Nonblank text with `{minecraft}` and/or `{discord}` substitutions. |
| `nickname.guilds` | `[]` | List of quoted Discord guild IDs to update. |
| `groups.<name>.roles` | `[]` | Role map or list of maps; reusable Discord targets. |
| `groups.<name>.inherit` | `[]` | List of other defined mapping names; cycles rejected. |
| `rules[].when` | required per rule | One [condition](#conditions); `any`/`all` take lists, `not` takes one condition. |
| `rules[].give`, `rules[].take` | `[]` | Map, mapping name or mixed list; add or subtract matching targets. |
| `reverse[].role` | required per entry | One role map; its presence controls a LuckPerms group. |
| `reverse[].group` | required per entry | Nonblank LuckPerms group name that can be added **or removed**. |

`groups` defaults to `{}`, `rules` and `reverse` to `[]`. Every role map
requires both `guild` and `role` (quoted decimal Discord IDs, no defaults).
For example `groups.member.roles[0].guild` identifies the destination guild.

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
direction: game-to-discord # game-to-discord | both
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
