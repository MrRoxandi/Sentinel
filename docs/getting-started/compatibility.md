# Supported versions

**Tested** means a release candidate was run by hand on that version: a player joined, got a
card, approved it and reached the server. **Expected** means Sentinel is built for it and no
known incompatibility exists, but nobody has confirmed it yet; please report what you see.

## Platforms

| Platform | Versions | Status |
| --- | --- | --- |
| Velocity | 3.4.0 | Tested |
| Velocity | 3.4.x newer builds, 4.x | Expected |
| Paper (standalone) | 1.21.11 | Tested |
| Paper | 1.21 - 1.21.10 | Expected; the login dialog needs 1.21.7+, older servers hold the player in the world |
| Paper | 26.1 - 26.3 | Expected; needs Java 25 |
| Purpur and other Paper forks | as Paper | Expected |
| Folia | - | Not supported: the plugin does not load |
| BungeeCord, Waterfall | - | Not supported |
| Spigot, CraftBukkit | - | Not supported: Sentinel uses Paper APIs |

## Java

| Java | Status |
| --- | --- |
| 21 | Tested |
| 25 | Expected; required by Paper 26.x and LimboAPI 1.2.0 |

## Integrations

| Plugin | Platform | Versions | Status |
| --- | --- | --- | --- |
| [LimboAPI](https://github.com/Elytrium/LimboAPI) | Velocity | 1.1.x | Tested; 1.2.0 needs Java 25 and a recent Velocity, and shuts an older proxy down |
| [LimboAuth](https://github.com/Elytrium/LimboAuth) | Velocity | 1.1.x | Expected, see [auth integrations](../features/auth-integrations.md) |
| LuckPerms | Velocity | 5.4+ | Expected |
| MiniPlaceholders | Velocity | 2.x | Expected |
| AuthMe Reloaded | Paper | 5.6+ (API v3) | Expected |
| PlaceholderAPI | Paper | 2.11+ | Expected, see [placeholders](../features/placeholders.md) |
| Geyser / Floodgate (Bedrock players) | both | - | Not supported yet: Bedrock clients have no dialogs and Floodgate UUIDs are not handled |

## Databases

| Database | Status |
| --- | --- |
| SQLite (default) | Tested, also by the automated tests |
| H2 | Tested by the automated tests |
| MariaDB 10.6+ | Tested by the automated tests (`mariadb:11.8`) |
| MySQL 8+ | Expected |
| PostgreSQL 13+ | Tested by the automated tests (`postgres:18-alpine`) |
