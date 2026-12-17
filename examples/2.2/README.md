# Sentinel 2.2 setup recipes

**Expected on JDK 21:** Paper 1.21.11 or Velocity 3.4.0. Use a packaged Sentinel
2.2 candidate, its matching examples, a private staging server, console access,
LuckPerms 5.4+ and two non-operator test accounts (StaffTest and RegularTest).
Result: staff need Telegram approval; the regular-player policy depends on the recipe.

| Start here | Live config | Regular players |
| --- | --- | --- |
| [Standalone Paper](../../docs/getting-started/paper.md) | [SQLite](paper/config.yml) | Voluntary links protected |
| [Velocity with LimboAPI](../../docs/getting-started/velocity.md) | [SQLite](velocity/config.yml) | Staff only, even after a voluntary link |
| [Velocity with an isolated backend](../../docs/getting-started/velocity.md#dedicated-waiting-backend) | [SQLite](velocity-waiting/config.yml) | Staff only |
| [Velocity network](../../docs/getting-started/postgresql.md) | [PostgreSQL](postgresql/config.yml) | Staff only |

## Telegram and files

1. In Telegram, open the verified [@BotFather](https://t.me/BotFather), send `/newbot`,
   choose a display name and a unique username ending in `bot`. Store the returned token
   as **`SENTINEL_TELEGRAM_TOKEN`** in the service manager's secret environment for
   the Java process. Keep the literal `${SENTINEL_TELEGRAM_TOKEN}` in YAML. Never
   paste tokens in Minecraft, the console, launch arguments or support requests.
2. Use a dedicated bot with no webhook or competing polling process. Allow outbound HTTPS
   to `api.telegram.org`. Each tester opens the bot's private chat and taps **Start**;
   verify its username, then send `/help`. A reply is expected once Sentinel starts.
3. With the server stopped, run from its root against a **fresh** installation.
   Set `src` to this directory. For Velocity set `data=plugins/sentinel` and choose
   `recipe=velocity`, `velocity-waiting` or `postgresql`. Existing installation?
   [Back up first](../../docs/administration/maintenance.md) and merge changes manually.

   ```sh
   src=/path/to/examples/2.2
   data=plugins/Sentinel
   recipe=paper
   mkdir -p "$data"
   cp -i "$src/$recipe/config.yml" "$src/common/messengers.yml" "$src/common/roles.yml" "$data/"
   ```

4. In [messengers.yml](common/messengers.yml) replace `ReplaceWithYourBot` with the
   actual username without `@`. The [roles file](common/roles.yml) disables sample
   Discord rules. Return to your platform guide before starting Java.

## Release check

1. From the matching source checkout run
   `./gradlew :sentinel-core:test --tests '*SetupRecipesTest' --tests '*AuthInspectorTest' --max-workers=1`.
   The regular build installs defaults alongside the recipes, resolves fixture secrets,
   loads all three files and checks login decisions. Doctor uses simulated connectivity.
2. For **each release**, repeat all four rows with the packaged JARs. Record candidate
   version and SHA-256, Java/platform/plugin builds, DB version, date, tester, sanitized
   doctor lines and actual results for each guide's positive and negative checks.
   Repeat with [primary authentication](../../docs/getting-started/primary-auth.md)
   where applicable. Record skipped cases as unverified.
3. Rehearse [rollback](../../docs/administration/maintenance.md) on a copy. Block rollout
   on unexpected entry, missing challenges, failed restoration or unverified required paths.
   These instructions are acceptance criteria, not a record of live tests.
