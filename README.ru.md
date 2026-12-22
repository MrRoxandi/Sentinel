# Sentinel 2FA для Paper и Velocity

[English](README.md) · Русский · [Релизы](https://github.com/MrRoxandi/Sentinel/releases)

Защитите учётные записи команды сервера: при входе сотрудники подтверждают запрос
в Discord, Telegram или VK. Сохраните проверку лицензии Minecraft или плагин паролей
для offline-mode. Sentinel добавляет второй фактор.

## С чего начать

| Куда подключаются игроки | Установка |
| --- | --- |
| Один сервер без прокси | [Paper: установите Sentinel-Paper на сервер](docs/getting-started/installation.md#paper) |
| Сеть за прокси | [Velocity: установите Sentinel-Velocity на прокси](docs/getting-started/installation.md#velocity) |

**Быстрый старт для 2.2 — ожидаемое поведение до релиза.** Подробные инструкции и
справочники доступны на английском. Сверьте [версии платформы и Java](docs/getting-started/compatibility.md)
и откройте документацию для [своего релиза](https://github.com/MrRoxandi/Sentinel/releases).
Подготовьте бота, тестовую учётную запись администратора и независимый доступ к консоли.

1. Установите плагин по инструкции для своей платформы. В [messengers.yml](docs/configuration/messengers.md)
   вместо примеров укажите ID своих серверов Discord (`guilds`, `allowed-guilds`) или сообщества VK
   (`group-id`). Для прямых ссылок в Telegram укажите в `bot-username` имя своего бота
   без `@`. После перезапуска проверьте бота (например,
   [`/sentinel setup telegram`](docs/administration/commands.md#messenger-setup)) и выполните `sentinel doctor` в консоли.
2. Привяжите тот же мессенджер к учётной записи тестового администратора (например,
   `/link telegram`) и сохраните резервные коды офлайн **до** включения обязательной проверки.
3. [Включите защиту только для сотрудников](docs/getting-started/staff-rollout.md), отзовите
   тестовые сессии и войдите снова. Администратор должен получить запрос, обычный игрок — нет.
4. [Проверьте восстановление доступа через консоль](docs/administration/commands.md#emergency-access),
   прежде чем подключать остальных сотрудников.

## Ссылки для администратора

- [Настройка](docs/README.md#configure) · [Команды и права](docs/administration/commands.md)
- [Не приходит запрос или doctor выдаёт предупреждение](docs/administration/troubleshooting.md) · [Обновление и откат](docs/administration/upgrade.md)
- [Вся документация](docs/README.md) · [Разработка дополнений](docs/development/addons.md)
- [История изменений](CHANGELOG.md) · [Безопасность](SECURITY.md) · [GPL-3.0-or-later](LICENSE)

## Сравнение плагинов для входа

Sentinel добавляет второй фактор **после** основной проверки. Если нужна ещё и
регистрация по паролю, в Login+ описаны обе функции. Sentinel 2.2 ещё не вышел.

| Плагин | Вход и второй фактор | Установка на прокси | Если бот недоступен | Роли Discord | Лицензия |
| --- | --- | --- | --- | --- | --- |
| [Sentinel 2.2](docs/getting-started/comparison.md#sentinel) | 2FA: Discord, Telegram, VK, дополнение TOTP | Только на прокси Velocity; возможен кластер из нескольких прокси | По умолчанию `session-only`, можно выбрать `deny` или `allow` | Синхронизация по правилам на Velocity; Linked Roles | GPL-3.0-or-later |
| [Login+ 1.0.2](docs/getting-started/comparison.md#login) | Пароль + по желанию Discord, Telegram или TOTP | Velocity и каждый сервер за прокси | Не описано | Не описано | All Rights Reserved |
| [SyncShield 1.4.1](docs/getting-started/comparison.md#syncshield) | 2FA: Telegram, Discord | Не описано | Не описано | Права администраторов | GPL-3.0-or-later |
| [Discord2FA 2.2.0](docs/getting-started/comparison.md#discord2fa) | 2FA: Discord | Velocity или BungeeCord | Если настроенный бот не подключается, игроки, которым нужна проверка, остаются под ограничениями | Можно выдавать роль при привязке и снимать при отвязке | MIT |
| [Core2FA 1.0.0](docs/getting-started/comparison.md#core2fa) | 2FA: Telegram | Не описано (есть только тег BungeeCord) | Не описано | Не описано | MIT |

Для остальных четырёх плагинов совместная работа нескольких прокси не описана.
«Не описано» означает, что [проверенные источники](docs/getting-started/comparison.md)
не подтверждают поддержку. Сравнение основано на документации, а не на тестах серверов.

Copyright (C) 2026 Roxandi.
