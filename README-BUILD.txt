Danyal — Android-приложение (WARP/AmneziaWG клиент)

Сборка:
1) JDK 17 (Android Studio принесёт свой, либо Temurin 17)
2) Android SDK: compileSdk 36, build-tools 36, minSdk 26
3) В Android Studio: File → Open → папка danyal, дать Gradle синхронизироваться
4) Собрать: ./gradlew assembleDebug (Windows: gradlew.bat assembleDebug)

Что важно знать:
- package com.danyal.app, label "Danyal", тёмная тема, один экран.
- Внутри вшит WARP-аккаунт Cloudflare (ключ в Warp.kt) — это приватный аккаунт,
  не публиковать сборку.
- Транспорт: AmneziaWG (com.zaneschepke:amneziawg-android:2.3.7), мусор Jc=6/10-50 + I1,
  H1-H4 = 1..4, S1-S4 = 0 (иначе Cloudflare не поймёт handshake).
- Подбор: 4 адреса x 2 порта, читаем colo из https://www.cloudflare.com/cdn-cgi/trace,
  проверяем YouTube+WhatsApp через туннель, кэшируем выбор в SharedPreferences.
- Резолв в приложении — через DoH (1.1.1.1), чтобы не зависеть от системного DNS.
- Русские приложения (ru.* + список) исключаются из туннеля через ExcludedApplications.
- release-сборка подписывается своим keystore (в архив не входит).

Файлы без которых не соберётся release: keystore (obhod.jks) — для debug не нужен.
