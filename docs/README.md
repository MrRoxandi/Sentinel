# Sentinel documentation

## Start here

1. Choose [standalone Paper](getting-started/installation.md#paper) or [a Velocity network](getting-started/installation.md#velocity) · [Compare login plugins](getting-started/comparison.md).
2. Check [compatibility](getting-started/compatibility.md) · Quick starts: [EN](../README.md) / [RU](../README.ru.md) · [2.2 staff policy example](getting-started/staff-rollout.md#staff-policy).
3. [Protect one test admin and rehearse recovery](getting-started/staff-rollout.md).

Detailed guides are in English. This branch describes **expected** 2.2 behavior.
For **released** builds or **RCs**, use the matching [tag and release notes](https://github.com/MrRoxandi/Sentinel/releases)
and the compatibility evidence for that build.

## Tested configuration examples

- [2.2 recipes](../examples/2.2/README.md) · [Paper](getting-started/paper.md) · [Velocity](getting-started/velocity.md)
- [PostgreSQL](getting-started/postgresql.md) · [Primary authentication](getting-started/primary-auth.md)

## Configure

- [Main settings and presets](configuration/config.md) · [Bots](configuration/messengers.md) · [Language overrides](configuration/messages.md)
- [Online mode](features/online-mode.md) · [AuthMe and LimboAuth](features/auth-integrations.md) · [TOTP](features/totp.md)
- [Discord role sync](configuration/roles.md) · [Linked Roles](features/linked-roles.md) · [Second admin approval](features/four-eyes.md)
- [Country risk](features/geoip.md) · [Paper placeholders](features/placeholders.md) · [Multiple proxies](features/cluster.md)

## Operate and recover

- [Incident runbooks](administration/runbooks.md) · [Backup, cutover and rollback](administration/maintenance.md)

- [Troubleshoot by symptom or doctor key](administration/troubleshooting.md) · [Emergency console access](administration/commands.md#emergency-access)
- [Upgrade and rollback](administration/upgrade.md) · [Move databases](administration/commands.md#moving-to-another-database)
- [Commands and permissions](administration/commands.md) · [Login history](features/history.md) · [New address notices](features/login-notices.md)
- [Logs and debugging](administration/logging.md) · [Metrics](features/metrics.md) · [Report a security issue](../SECURITY.md)

## Build add-ons

- [Write and test an add-on](development/addons.md) · [Architecture](development/design.md) · [Threat model](development/threat-model.md)
