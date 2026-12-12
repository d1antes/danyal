# Danyal

Однокнопочный обход блокировок для Android: туннель AmneziaWG поверх Cloudflare WARP,
серверы подбираются автоматически встроенным Go-ядром [warpscout](https://github.com/openwarpkit/warpscout-android).

Интерфейс — чёрно-белый монохром, один экран, одна кнопка. Никаких ручных настроек:
нажал — подключилось, не подключилось — нажал «Починить».

## Что умеет

- **Автоподбор сервера.** Скан идёт UDP-handshake'ами, без поднятия туннеля на каждый адрес:
  20–30 рабочих endpoint'ов за 3–16 секунд. Ядро собрано из исходников warpscout (gomobile AAR)
  и работает в отдельном процессе `:ws`, чтобы не конфликтовать с Go-рантаймом AmneziaWG.
- **Проверка после подключения.** Туннель поднимается, затем реально проверяются YouTube и WhatsApp.
  Если не открываются — берётся следующий сервер.
- **Прогресс подбора.** Фазы скана (обфускация → серверы), счётчик и дуга на кнопке.
- **Split-tunnel.** Российские приложения (банки, госуслуги, маркетплейсы, Яндекс) идут напрямую,
  остальное — через туннель.
- **Мусор AmneziaWG.** Jc/Jmin/Jmax и I1 с автоподбором профиля, H1–H4 = 1,2,3,4, S1–S4 = 0.
- **Настройки.** Endpoint/порт, Jc/Jmin/Jmax, DNS, MTU — с текущими значениями в полях.

## Скачать

Готовый APK: [Releases → v1.0.0](https://github.com/d1antes/danyal/releases/download/v1.0.0/Danyal.apk)
(arm64-v8a и x86_64, подписан `dist/obhod.jks`).

## Сборка

```
JAVA_HOME=<jdk17>
GRADLE_USER_HOME=<gradle cache>
./gradlew assembleRelease
```

- minSdk 26, compileSdk 36, AGP 8.11, Kotlin 2.2
- `com.zaneschepke:amneziawg-android:2.3.7`, okhttp, coroutines
- `app/libs/warpscout.aar` — Go-ядро, собрано `gomobile bind` (Go 1.26 + NDK r28)

## Скриншоты

| Главный | Подключено | Подбор |
|---|---|---|
| ![](docs/screenshots/main-idle.png) | ![](docs/screenshots/connected.png) | ![](docs/screenshots/progress.png) |

| Заставка | Настройки | Настройки (низ) |
|---|---|---|
| ![](docs/screenshots/splash-danyal.png) | ![](docs/screenshots/settings-top.png) | ![](docs/screenshots/settings-bottom.png) |

Ландшафт: ![](docs/screenshots/landscape.png)

## В планах

- **Обход DPI (в стиле zapret / «запрет»)** — отдельный режим работы приложения, без VPN:
  фрагментация и desync TLS/QUIC.
- Автообновление параметров конфига с сервера (чтобы не переустанавливать APK).
- Массовый подбор мусора через `find-junk` ядра с таймаутом.
