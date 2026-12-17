<p align="center">
  <img src="https://raw.githubusercontent.com/MrRoxandi/Sentinel/main/assets/sentinel-logo.png" width="150" alt="Логотип Sentinel">
</p>

<h1 align="center">Sentinel</h1>

<p align="center">
  Двухфакторная авторизация для Minecraft с подтверждением в мессенджере, которым вы уже пользуетесь.
</p>

<p align="center">
  <a href="https://github.com/MrRoxandi/Sentinel/blob/main/README.md">English</a> | Русский
</p>

<p align="center">
  <a href="https://github.com/MrRoxandi/Sentinel/actions/workflows/build.yml"><img alt="Build" src="https://github.com/MrRoxandi/Sentinel/actions/workflows/build.yml/badge.svg"></a>
  <a href="https://github.com/MrRoxandi/Sentinel/blob/main/LICENSE"><img alt="License" src="https://img.shields.io/badge/license-GPL--3.0--or--later-blue"></a>
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.4-7F52FF">
  <img alt="Java" src="https://img.shields.io/badge/Java-21-orange">
</p>

![Баннер Sentinel](https://raw.githubusercontent.com/MrRoxandi/Sentinel/main/assets/sentinel-banner.png)

## Что делает плагин

Sentinel добавляет второй фактор к обычному входу в Minecraft. Когда игрок подключается,
сервер просит подтвердить вход в Discord, Telegram или VK, а не вводить код вручную.
Одобренная сеть получает сессию, и с того же устройства не спрашивают снова, пока сессия
не истечёт.

Есть две версии: шлюз для Velocity, который защищает всю сеть, и отдельный плагин Paper
для одиночного сервера.

Sentinel — именно **второй** фактор. На offline-mode сервере он не заменяет плагин паролей,
а работает вместе с LimboAuth или AuthMe.

## Для кого

| У вас | Что делает Sentinel | С чего начать |
| --- | --- | --- |
| Небольшой сервер, нужно защитить персонал | Вход подтверждают только админы и модераторы, обычные игроки ничего не замечают. Работает на лицензионных (online-mode) серверах без плагина паролей. | `preset: small-server` ([инструкция](https://github.com/MrRoxandi/Sentinel/blob/main/docs/features/online-mode.md)) |
| Offline-mode сервер с LimboAuth или AuthMe | Любой игрок может привязать мессенджер, и одного украденного пароля больше не хватает для входа. | `preset: network` |
| Сеть из нескольких прокси | Одна база на все прокси, ботов запускает один ведущий узел, отзыв сессий доходит до каждого прокси. | `preset: network` + [кластерный режим](https://github.com/MrRoxandi/Sentinel/blob/main/docs/features/cluster.md) |

Короткие сессии, повторная проверка при смене клиента или страны и запрет входа без
доставленной карточки включает `preset: strict`. Пресеты описаны в
[config.yml](https://github.com/MrRoxandi/Sentinel/blob/main/docs/configuration/config.md).

## Что будет, если...

| ...случится это | Sentinel поступит так |
| --- | --- |
| Упала база данных | Новые игроки не входят (`failure-policy.storage: deny`), те, кто уже в игре, остаются. Значение `allow` ставит доступность выше защиты. |
| Telegram или Discord заблокирован или лежит | Карточка уходит во все остальные привязанные каналы, неудачные запросы повторяются, игрок видит, какой мессенджер недоступен. Если недоступны все каналы, входят только игроки с действующей сессией (`failure-policy.messengers: session-only`). |
| Игрок потерял телефон | Он входит по одноразовому коду восстановления (`/2fa recover`), при этом все сессии сбрасываются. Админ может выполнить `/sentinel revoke` или `/sentinel freeze`. |
| Админ не может войти, потому что все боты лежат | `sentinel bypass <ник> <минуты>` в консоли сервера, с записью в журнал аудита. |
| Новая установка с настройками по умолчанию без токенов | В режиме наблюдения можно войти без обязательной привязки. Режим виден в логе и `/sentinel doctor`. |
| Кто-то узнал пароль | Его остановит карточка, а кнопка «Забанить сеть» заблокирует его диапазон адресов. |

От чего Sentinel не защищает, описано в
[модели угроз](https://github.com/MrRoxandi/Sentinel/blob/main/docs/development/threat-model.md).

## Сравнение с другими 2FA-плагинами

По страницам проектов на Modrinth на декабрь 2026 года; исправления приветствуются.

| | Sentinel | Login+ | SyncShield | Discord2FA | Core2FA |
| --- | --- | --- | --- | --- | --- |
| Мессенджеры | Discord, Telegram, VK | Discord, Telegram | Telegram, Discord | Discord | Telegram |
| Приложение-аутентификатор (TOTP) | аддон | да | нет | нет | нет |
| Работает на прокси Velocity | да | нет, на бэкендах | нет | да | нет |
| Paper без прокси | да | да | да | да | да |
| Собственный вход по паролю | нет, работает с LimboAuth/AuthMe | да | нет | нет | нет |
| Лицензия | GPL-3.0-or-later | см. страницу | GPL-3.0 | MIT | MIT |

Только в Sentinel: несколько каналов на аккаунт, где первое решение закрывает остальные
карточки; политики fail-closed; синхронизация ролей Discord и Linked Roles; подтверждение
вторым админом; общая база для нескольких прокси; API аддонов.

## Возможности

- Карточки входа с кнопками **разрешить / разрешить и доверять / запретить / забанить сеть**
  в любом привязанном мессенджере.
- Несколько каналов на игровой аккаунт (Discord, Telegram, VK); первое решение закрывает
  остальные карточки.
- Коды из приложения-аутентификатора через аддон TOTP.
- Сессии привязаны к подсети (по умолчанию `/32` для IPv4 и `/64` для IPv6), для доверенных
  устройств срок дольше.
- Самообслуживание в мессенджере: список сессий, «выйти везде», отвязка, коды восстановления.
- Правила доступа к отдельным серверам: требовать привязанный канал или роль Discord.
- Изменения аккаунта через Discord разрешены только с серверов из `allowed-guilds`.
- Синхронизация ролей и ников Discord: группы, наследование, правила `any`/`all`/`not` и
  обратный режим, в котором роль Discord выдаёт группу LuckPerms.
- Интеграции с LuckPerms и MiniPlaceholders на Velocity.
- Paper без прокси: диалог входа до появления игрока в мире (1.21.7+), на старых версиях
  игрок ждёт, замороженный в мире.
- Контекстные меню и модальные окна Discord для админов.
- Загрузчик аддонов и набор фейков для тестов ([аддоны](https://github.com/MrRoxandi/Sentinel/blob/main/docs/development/addons.md)).
- Fail-closed по умолчанию и явные политики на случай недоступной базы или мессенджера.
- Лимиты запросов, скользящие сессии, срок хранения аудита и каналы аудита.
- Заморозка аккаунта и реакция на кражу (отзыв сессий, заморозка, бан текущей сети).
- Всё, что должно пережить перезапуск, хранится в базе: SQLite, H2, MariaDB/MySQL или
  PostgreSQL; несколько прокси могут работать с одной базой.
- Сообщения в формате MiniMessage на английском и русском; перевод может быть частичным.
- `/sentinel doctor` проверяет всю установку; благодаря пресетам `config.yml` занимает около
  30 строк.
- Плейсхолдеры PlaceholderAPI на Paper и события входа для других плагинов на обеих
  платформах.
- `sentinel migrate` переносит базу из SQLite в MariaDB или PostgreSQL и обратно.
- Воспроизводимые jar-файлы и суммы SHA-256 в каждом релизе.

## Установка

Нужна Java 21 и Velocity 3.4+ или Paper 1.21.x / 26.x (серверам 26.x нужна Java 25).

1. Скачайте jar для своей платформы со
   [страницы релизов](https://github.com/MrRoxandi/Sentinel/releases):
   `Sentinel-Velocity` для сети на прокси, `Sentinel-Paper` для одиночного сервера.
2. Положите его в `plugins/` и запустите сервер один раз, чтобы появились настройки.
   Для TOTP положите ещё `Sentinel-TOTP` в папку `addons/` внутри папки плагина.
3. Впишите токены ботов в `messengers.yml`. На Velocity либо установите
   [LimboAPI](https://github.com/Elytrium/LimboAPI), либо укажите в `config.yml`
   в `authentication.waiting-server` сервер, где игроки ждут подтверждения.
4. Перезапустите сервер, выполните `/sentinel doctor` и привяжите свой аккаунт командой `/link`.

Режим наблюдения доступен только при первой настройке. При сбоях защита продолжает действовать:
см. [запуск и восстановление](docs/getting-started/installation.md#startup-and-recovery). Проверенные версии перечислены в
[поддерживаемых версиях](https://github.com/MrRoxandi/Sentinel/blob/main/docs/getting-started/compatibility.md).

## Настройка

При первом запуске плагин создаёт файлы в своей папке (`plugins/sentinel/` на Velocity,
`plugins/Sentinel/` на Paper):

| Файл                         | Содержимое                                                         |
| ---------------------------- | ------------------------------------------------------------------ |
| `config.yml`                 | Самое нужное и `preset`; все остальные ключи — в `config.reference.yml` |
| `messengers.yml`             | Токены, область команд Discord и `allowed-guilds`, Telegram и VK   |
| `roles.yml`                  | Правила ролей и ников Discord                                      |
| `lang/en.yml`, `lang/ru.yml` | Сообщения                                                          |

`/sentinel reload` сначала проверяет файлы и ничего не применяет, если в них есть ошибки.

### Язык

Язык сервера задаётся в `config.yml`:

```yaml
localization:
    default-locale: ru
    use-client-locale: true
```

`lang/ru.yml` — полный русский перевод. Его можно взять за основу для другого языка:
скопируйте файл, переведите значения и укажите имя файла в `default-locale`. Перевод может
содержать только изменённые ключи, остальные берутся из `lang/en.yml`. Игрок может выбрать
язык для себя командой `/2fa lang`.

## Документация

Документация на английском, начните с [оглавления](https://github.com/MrRoxandi/Sentinel/blob/main/docs/README.md):

- [Установка](https://github.com/MrRoxandi/Sentinel/blob/main/docs/getting-started/installation.md)
- Настройка: [config.yml](https://github.com/MrRoxandi/Sentinel/blob/main/docs/configuration/config.md), [messengers.yml](https://github.com/MrRoxandi/Sentinel/blob/main/docs/configuration/messengers.md), [roles.yml](https://github.com/MrRoxandi/Sentinel/blob/main/docs/configuration/roles.md), [сообщения](https://github.com/MrRoxandi/Sentinel/blob/main/docs/configuration/messages.md)
- [Команды и права](https://github.com/MrRoxandi/Sentinel/blob/main/docs/administration/commands.md)
- [Логи и режим отладки](https://github.com/MrRoxandi/Sentinel/blob/main/docs/administration/logging.md)
- [Устройство](https://github.com/MrRoxandi/Sentinel/blob/main/docs/development/design.md) и [аддоны](https://github.com/MrRoxandi/Sentinel/blob/main/docs/development/addons.md)
- [Модель угроз](https://github.com/MrRoxandi/Sentinel/blob/main/docs/development/threat-model.md) и [политика безопасности](https://github.com/MrRoxandi/Sentinel/blob/main/SECURITY.md)
- [Список изменений](https://github.com/MrRoxandi/Sentinel/blob/main/CHANGELOG.md)

## Лицензия

Sentinel распространяется по лицензии GNU General Public License v3.0 или новее. См.
[LICENSE](https://github.com/MrRoxandi/Sentinel/blob/main/LICENSE). Copyright (C) 2026 Roxandi.
