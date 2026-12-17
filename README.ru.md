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

1. Установите плагин по инструкции для своей платформы. Выполните `sentinel doctor` в консоли.
2. Привяжите мессенджер тестового администратора через `/link` и сохраните резервные коды
   офлайн **до** включения обязательной проверки.
3. [Включите защиту только для сотрудников](docs/getting-started/staff-rollout.md), отзовите
   тестовые сессии и войдите снова. Администратор должен получить запрос, обычный игрок — нет.
4. [Проверьте восстановление доступа через консоль](docs/administration/commands.md#emergency-access),
   прежде чем подключать остальных сотрудников.

## Ссылки для администратора

- [Настройка](docs/README.md#configure) · [Команды и права](docs/administration/commands.md)
- [Не приходит запрос или doctor выдаёт предупреждение](docs/administration/troubleshooting.md) · [Обновление и откат](docs/administration/upgrade.md)
- [Вся документация](docs/README.md) · [Разработка дополнений](docs/development/addons.md)
- [История изменений](CHANGELOG.md) · [Безопасность](SECURITY.md) · [GPL-3.0-or-later](LICENSE)

Copyright (C) 2026 Roxandi.
