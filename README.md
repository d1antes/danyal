# Danyal

Однокнопочный VPN для Android: туннель AmneziaWG поверх Cloudflare WARP,
серверы подбираются автоматически встроенным Go-ядром [warpscout](https://github.com/openwarpkit/warpscout-android).

Интерфейс — чёрно-белый монохром, один экран, одна кнопка. Никаких ручных настроек:
нажал — подключилось, не подключилось — нажал «Починить». Работает и на телефоне, и на смарт-ТВ.

## Что умеет

- **Автоподбор сервера.** Ядро перебирает все 14 подсетей WARP, само находит рабочий порт
  (2408 / 500 / 1700 / 4500) и отбрасывает адреса, которые подключаются, но рвут поток (`torn`).
  Отдельный процесс `:ws`, foreground-сервис и WakeLock — скан не умирает при сворачивании.
- **Выбор узла по качеству.** Сначала узлы кроме DME с loss ≤2%, потом с большим loss,
  и только если живёт один DME — берётся он.
- **Проверка после подключения.** Туннель поднимается, затем реально проверяются YouTube и WhatsApp.
  Если не открываются — берётся следующий сервер.
- **Перебор мусора.** Jc/Jmin/Jmax и I1: дефолтные профили, затем случайные наборы.
- **Split-tunnel.** Российские приложения (банки, госуслуги, маркетплейсы, Яндекс) идут напрямую,
  остальное — через туннель.
- **ТВ-режим.** Запуск с пульта (LEANBACK_LAUNCHER), фокус сразу на CONNECT, OK = подключить.
- **Обновления.** Приложение само проверяет `dist/update.json`, выбирает APK под архитектуру
  устройства (`apks` по ABI), скачивает и сверяет sha256; установку подтверждаешь один раз.
- **Настройки.** Endpoint/порт, Jc/Jmin/Jmax, I1, DNS, MTU — с текущими значениями в полях.

## Скачать

APK: [Releases](https://github.com/d1antes/danyal/releases).
Собирается в трёх вариантах: `arm64-v8a` (телефоны и ТВ, ~34 МБ), `armeabi-v7a`
(32-битные Android TV приставки вроде Mi TV Stick 4K, ~27 МБ) и `x86_64` (эмуляторы).
Релизы подписаны ключом проекта; keystore в репозиторий не выкладывается.

## Сборка

```
JAVA_HOME=<jdk17+>
./gradlew assembleRelease
```

- minSdk 26, compileSdk 36, AGP 8.11, Kotlin 2.2
- `com.zaneschepke:amneziawg-android:2.3.7`, okhttp, coroutines
- `app/libs/warpscout.aar` — Go-ядро (`gomobile bind`)
- для подписи релиза нужен `local.properties` с `keystore.file`, `keystore.password`,
  `key.alias`, `key.password`; без него release подписывается debug-ключом

## Скриншоты

| Главный | Подключено | Подбор |
|---|---|---|
| ![](docs/screenshots/main-idle.png) | ![](docs/screenshots/connected.png) | ![](docs/screenshots/progress.png) |

| Заставка | Настройки | Настройки (низ) |
|---|---|---|
| ![](docs/screenshots/splash-danyal.png) | ![](docs/screenshots/settings-top.png) | ![](docs/screenshots/settings-bottom.png) |

Ландшафт: ![](docs/screenshots/landscape.png)

## В планах

- MASQUE (`masque-h2`, TCP/443) как второй транспорт — когда будет проверен мост SOCKS→tun.
- AmneziaWG 3.1 (`-p awg31`) — нужен бэкенд туннеля с параметрами 3.1, текущий их не знает.
- `find-junk` / `find-sni` из ядра — сейчас перебираются профили мусора, а не полный автопоиск.