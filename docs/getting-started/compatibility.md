# Sentinel 2.2 compatibility

- **Build-tested**: compiled against this API or built with this JDK. No server run implied.
- **Startup-tested**: the packaged plugin enabled on the recorded server build.
- **Login-tested**: a real player joined, approved a challenge and reached the intended server.
- **Expected**: a target without a confirmed run.

No 2.2 startup or login runs are recorded here yet. Record the commit SHA, exact server,
JDK, client and integration builds, tested flows and evidence for each run. A result on
Paper does not cover Folia or Purpur. Only login-tested rows qualify for Modrinth.

## Platforms

| Platform | Versions | Status |
| --- | --- | --- |
| Velocity | 3.4.0 | Build-tested |
| Velocity | 3.4.x newer builds, 4.x | Expected |
| Paper API | 1.21.8-R0.1-SNAPSHOT | Build-tested |
| Paper (standalone) | 1.21 - 1.21.11 | Expected; the login dialog needs 1.21.7+, older servers hold the player in the world |
| Paper | 26.1 - 26.3 | Expected; needs Java 25 |
| Purpur and other Paper forks | as Paper | Expected |
| Folia | as Paper | Expected |
| BungeeCord, Waterfall | - | Not supported |
| Spigot, CraftBukkit | - | Not supported: Sentinel uses Paper APIs |

## Java

| Java | Status |
| --- | --- |
| 21 | Build-tested; compiler toolchain |
| 25 | Build-tested as the Gradle runtime; required by Paper 26.x and LimboAPI 1.2.0 |

## Integrations

| Plugin | Platform | Versions | Status |
| --- | --- | --- | --- |
| [LimboAPI](https://github.com/Elytrium/LimboAPI) | Velocity | 1.1.27 | Build-tested; 1.2.0 needs Java 25 and a recent Velocity, and shuts an older proxy down |
| [LimboAuth](https://github.com/Elytrium/LimboAuth) | Velocity | 1.1.x | Expected, see [auth integrations](../features/auth-integrations.md) |
| LuckPerms | Velocity | 5.4+ | Expected |
| MiniPlaceholders | Velocity | 2.x | Expected |
| AuthMe Reloaded | Paper | 5.6+ (API v3) | Expected |
| PlaceholderAPI | Paper | 2.11+ | Expected, see [placeholders](../features/placeholders.md) |
| Geyser / Floodgate (Bedrock players) | both | - | Not supported yet: Bedrock clients have no dialogs and Floodgate UUIDs are not handled |

## Databases

| Database | Status |
| --- | --- |
| SQLite (default) | Automated storage tests |
| H2 | Automated storage tests |
| MariaDB 10.6+ | Expected; automated storage tests on `mariadb:11.8` |
| MySQL 8+ | Expected |
| PostgreSQL 13+ | Expected; automated storage tests on `postgres:18-alpine` |
