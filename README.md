# экстремистов.net — Нативное Android 16 (API 36) приложение на открытом ядре v2rayNG

Нативный Android-клиент **экстремистов.net** на базе архитектуры **`2dust/v2rayNG`** и открытого ядра **`2dust/AndroidLibXrayLite` (`libv2ray.aar`)**, выполненный в стиле **v2rayNG + Material 3 + True Dark AMOLED (`#000000`)** с автоматической сборкой готового `.apk` на **GitHub Actions**.

## Как получить готовый APK с GitHub (3 шага)

1. Выгрузите этот репозиторий на GitHub (кнопка синхронизации с GitHub или загрузка скачанного ZIP-архива).
2. Для постоянной подписи (чтобы обновления APK всегда ставились **поверх** без удаления данных) добавьте 4 секрета в **Settings → Secrets and variables → Actions**: `RUFLOW_KEYSTORE_BASE64`, `RUFLOW_KEYSTORE_PASSWORD`, `RUFLOW_KEY_ALIAS`, `RUFLOW_KEY_PASSWORD` (их можно сгенерировать на вкладке **Экспорт** в веб-интерфейсе). **Никогда не загружайте файлы `.jks` / `.p12` / `.b64` в код репозитория.**
3. GitHub Actions (`.github/workflows/build-android-apk.yml`) автоматически скачает открытые компоненты (`libv2ray.aar`, `geoip.dat`, `geosite.dat`, `libbyedpi.so`, `libtg_ws_proxy_jni.so`), соберёт и подпишет Release APK под **Android 16 (API 36)** — заберите `ekstremistov-net-android16.apk` в **Actions → Artifacts** (или **Releases** для релиза `v2.2.0`).

## Управление из уведомления

В активном уведомлении VPN доступны быстрые кнопки:
- **«Выключить»** — мгновенно отключает VPN и останавливает сервис.
- **«Откл. на 15 мин»** — отключает туннель на 15 минут с автоматическим обратным включением (в уведомлении паузы доступны **«Включить сейчас»** и **«Выключить»**).

## Ключевые функции

- **Открытая база `2dust/v2rayNG` + `libv2ray.aar`**: реальное ядро Xray-core v26 с нативным `tun`-inbound + `geoip.dat` и `geosite.dat`.
- **Material 3 + True Dark AMOLED**: стиль профилей v2rayNG с Material 3 и Dynamic Color поверх `#000000` AMOLED.
- **Главный экран**: крупная круглая кнопка Включить/Выключить VPN с названием подключённого сервера прямо под ней, кнопка `+ Добавить` в правом верхнем углу, реальный Xray-пинг и плавный `LazyColumn` на 250–1000+ серверов.
- **Автообход РФ и Android Auto**: сканирует только установленные российские приложения + **Android Auto** + ручное добавление любых установленных приложений и обход российских доменов (`.ru`, `.рф`, `.su`, `.moscow`, `gosuslugi.ru`, `mos.ru`, `avito.ru`, `vk.com`, `geosite:category-ru`, `geoip:ru`).
- **Watchdog (Telegram + Google)** и встроенный журнал **«Логи»** с экспортом отчёта в 1 клик.
