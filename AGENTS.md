# Working on Sentinel

Sentinel is a Kotlin rewrite of a Minecraft second-factor plugin. The public description
lives in [docs/development/design.md](docs/development/design.md); keep it in sync when the architecture changes.

## Language

- Code, comments, commit messages, README and docs are written in English. The one exception
  is `README.ru.md`, a Russian translation of `README.md`: change both together.
- Translations exist only in `sentinel-core/src/main/resources/lang/*.yml`. English is the
  canonical file: the shipped locales must contain every key, while a translation added by
  a server may be partial and falls back to `lang/en.yml`.

## Layout

- `sentinel-api` — public types shared with addons and other plugins.
- `sentinel-api-testkit` — fakes for addon tests; `sentinel-addon-totp` — the TOTP addon jar.
- `sentinel-core` — state machine, policies, sessions, config, localization, resources.
- `sentinel-storage` — Exposed tables, migrations, pool.
- `sentinel-messenger-*` — one module per messenger.
- `sentinel-velocity`, `sentinel-paper` — platform adapters, one plugin jar each.

## Build

```bash
./gradlew build          # compile everything and run tests
./gradlew :sentinel-core:test --tests "*AuthReducerTest"
```

JDK 21 is required; the toolchain is configured in the module build files.

## Conventions

- Package: `dev.roxandi.sentinel`. Module packages follow the module name.
- Every Kotlin source starts with the license header:

  ```kotlin
  // SPDX-License-Identifier: GPL-3.0-or-later
  // Copyright (C) 2026 Roxandi
  ```

- State transitions are pure functions of `(state, event)`; side effects run after the new
  state is committed and report back as events.
- User-visible text never lives in code: add a key to `lang/en.yml`, translate it in
  `lang/ru.yml`, and pass values through a MiniMessage `TagResolver`.
- New configuration keys go to the matching file in `sentinel-core/src/main/resources` and,
  when user-visible, to `docs/configuration/`. The docs index is `docs/README.md`.
- Times are stored as `BIGINT` epoch milliseconds. Sessions are validated through the
  account epoch, not by deleting rows in a race.
- Do not commit tokens, `secret.key`, `*.db` files or anything from `run/`.
