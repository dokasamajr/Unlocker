# Unlocker (v1.0.0)

[![Android CI](https://github.com/dokasamajr/Unlocker/actions/workflows/ci.yml/badge.svg)](https://github.com/dokasamajr/Unlocker/actions/workflows/ci.yml)
[![Latest Release](https://img.shields.io/github/v/release/dokasamajr/Unlocker)](https://github.com/dokasamajr/Unlocker/releases/latest)
[![License: MIT](https://img.shields.io/badge/License-MIT-22C55E.svg)](LICENSE)

Единое Android-приложение (без root-прав) для обхода DPI-блокировок **YouTube** и работы **Telegram** через встроенный MTProto-to-WebSocket прокси. Проект объединяет наработки двух отдельных прототипов (`YTUnlocker` и `TGUnlocker`) в одном интерфейсе с общими профилями и автоматическим переключением под тип сети.

- **Application ID:** `com.unlocker.app`
- **Версия:** `1.0.0` (`versionCode = 2`)
- **Совместимость:** Android 8.0+ (`minSdk = 26`, `targetSdk = 35`, `compileSdk = 37`)
- **Архитектуры (ABI):** `arm64-v8a`, `armeabi-v7a`, `x86_64`

---

## Содержание

- [Технологический стек](#технологический-стек)
- [Архитектура](#архитектура)
- [Ключевые технические решения](#ключевые-технические-решения)
  - [Движок YouTube (VPN + ByeDPI + hev-socks5-tunnel)](#движок-youtube-vpn--byedpi--hev-socks5-tunnel)
  - [Движок Telegram (TG WS Proxy + мини-ByeDPI)](#движок-telegram-tg-ws-proxy--мини-byedpi)
  - [Диагностика и автоподбор](#диагностика-и-автоподбор)
  - [Профили, автопереключение и сервисные функции](#профили-автопереключение-и-сервисные-функции)
- [Итоговый UI и пользовательские сценарии](#итоговый-ui-и-пользовательские-сценарии)
- [Важнейшие изменения (хронология развития)](#важнейшие-изменения-хронология-развития)
- [Структура проекта](#структура-проекта)
- [Сборка, тестирование и распространение](#сборка-тестирование-и-распространение)

---

## Технологический стек

- **Языки:** **Kotlin `2.3.21`** (таргет байткода **JDK 17**) для логики, сервисов и UI; **C (`gnu99`) + JNI** для нативного слоя (`ByeDPI / ciadpi` и `hev-socks5-tunnel` на базе `lwIP` и `libyaml`).
- **UI и дизайн:** **Jetpack Compose** (`compose-bom:2025.02.00`), **Material Design 3** (`material3`, включая опциональный Material You на Android 12+), `activity-compose:1.10.0`.
- **Асинхронность и состояние:** **Kotlin Coroutines `1.9.0`** (`StateFlow`, `Mutex`, `Semaphore`), **AndroidX Lifecycle `2.8.7`** (`lifecycle-runtime-compose`, `lifecycle-viewmodel-compose`, `lifecycle-service`).
- **Платформа и системные API:** `core-ktx:1.15.0`, `VpnService`, Foreground Services (`specialUse`), `ConnectivityManager.NetworkCallback`, `TileService`, `FileProvider`, `SharedPreferences`.
- **Сеть, криптография и данные:** без сторонних HTTP/JSON-библиотек — сокеты, WebSocket, MTProto/AES-CTR и SHA-256 реализованы на стандартном JDK и Android SDK, профили сериализуются собственным RFC 8259 JSON-кодеком (`ProfileJsonCodec`).
- **Нативная сборка:** **Android NDK `27.2.12479018`**, **CMake `3.22.1`** (`libbyedpi.so`, поддержка страниц памяти **16 КБ** `-Wl,-z,max-page-size=16384`), **`ndk-build`** (`libhev-socks5-tunnel.so`).
- **Сборка и тестирование:** **Gradle `9.6.0`** (Kotlin DSL), **AGP `9.5.3`**, **JUnit 4 (`4.13.2`)** + `kotlinx-coroutines-test:1.9.0`.

---

## Архитектура

```mermaid
flowchart TD
    UI["UI (Jetpack Compose + Material 3)"] --> Ctrl["UnlockerController"]
    Ctrl -->|"YouTube ВКЛ (с TG или без)"| VPN["UnlockerVpnService (Foreground + VpnService)"]
    Ctrl -->|"Только Telegram (без VPN)"| ProxySvc["UnlockerProxyService (Foreground)"]

    VPN -->|"команды + Builder"| Mgr["UnlockerEngineManager (Mutex + раздельные движки)"]
    ProxySvc -->|"команды"| Mgr

    Mgr -->|"модуль YouTube"| Hev["hev-socks5-tunnel (libhev-socks5-tunnel.so)"]
    Hev -->|"TCP + UDP → 127.0.0.1:1080"| ByeDPI["ByeDPI / ciadpi (native-dpi + libbyedpi.so)"]
    ByeDPI -->|"Защита сокетов + десинхронизация DPI"| Net["Сеть (Wi-Fi / Моб. сеть)"]

    Mgr -->|"модуль Telegram"| TG["TgWsProxyServer (127.0.0.1:1443)"]
    Mgr -.->|"опционально мини-ByeDPI (127.0.0.1:1085, без VPN)"| ByeDPI

    TG -->|"Direct WS / SNI Fronting / CF Worker / CF Proxy :80,:443"| Net
```

- **Раздельные жизненные циклы движков (`UnlockerEngineManager`):** модули **YouTube** (`ByeDPI` + `tunFd` + `hev-socks5-tunnel`) и **Telegram** (`TgWsProxyServer` + опциональный мини-ByeDPI) управляются независимо под единым `Mutex` на уровне процесса.
- **Бесшовная передача foreground-уведомления:** `UnlockerVpnService` и `UnlockerProxyService` работают как лёгкие foreground-хосты. При вкл/выкл YouTube на Главной (`ACTION_RECONCILE`) сервисы передают уведомление через `STOP_FOREGROUND_DETACH`, не разрывая работающий `TgWsProxyServer`; настройки YouTube (`ACTION_RESTART_YT`) и Telegram (`ACTION_RESTART_TG`) также перезапускают только свой движок.
- **Единый нативный мост `ByeDpiBridge`:** защищён `Mutex`, поэтому основной VPN, мини-ByeDPI для Telegram и диагностика стратегий никогда не конфликтуют за нативный цикл `ciadpi`.

---

## Ключевые технические решения

### Движок YouTube (`VPN` + `ByeDPI` + `hev-socks5-tunnel`)

1. **Seccomp-безопасные стратегии (без TCP `--fake` / `-f`):**
   - На Android 8+ системный фильтр `seccomp-bpf` немедленно завершает процесс сигналом `SIGSYS` при вызове `vmsplice()`, который `ByeDPI` использует для TCP `-f`.
   - Все **17 стратегий** (`S1`–`S17` в `DpiStrategies.kt`) построены строго без TCP `-f`: применяются `Disorder (-d)`, `OOB (-o)`, `DisOOB (-q)`, `Split (-s)`, `TLSRec (-r)`, `DropSACK (-Y)` и `mod-http (-M)`.
   - Каждая стратегия содержит две группы через **`-A torst,ssl_err`** (основную и автоматический резерв при сбросе/таймауте или TLS-ошибке).
   - Добавлена **`S17. DisOOB + TLSRec 3+s (Моб. сеть)`** (`-q 1+s -r 3+s`, без `-Y` DropSACK): вынесена в основу из резервной связки `S8`, чтобы срабатывать с первого пакета без ожидания таймаута на новых видео-серверах `rr*.googlevideo.com` и без потерь скорости от отключения `SACK`.
2. **Обработка QUIC (UDP 443):**
   - `UDP-фейки` (6 пакетов `quic_google.bin`) — режим по умолчанию с лучшей совместимостью на видео и превью.
   - `Сброс ICMP` — патч в `hev-socks5-tunnel` (`block-quic: true`) мгновенно возвращает `ICMP Port Unreachable` на UDP 443, переводя плеер YouTube на TCP (подлежит обработке `ByeDPI`).
   - `Выкл` — пропускать UDP 443 без вмешательства.
3. **Безопасная остановка нативного цикла (`native-dpi.c`):**
   - `nativeStopLoop` вызывает только `shutdown(serverFd, SHUT_RDWR)` и **не** вызывает `close(serverFd)`, чтобы избежать гонки файловых дескрипторов с потоком `accept()`.
4. **Автоопределение клиентов YouTube и режим маршрутизации:**
   - При первом запуске `InstalledAppsScanner` автоматически находит установленные клиенты: YouTube, ReVanced, RVX, Vanced, YT Music, ReVanced Music, NewPipe, PipePipe (`NewPipeEnhanced`), Tubular, LibreTube, Grayjay (`Futo`), YouTube TV, SmartTube (Stable/Beta).
   - В режиме `Все приложения` собственный пакет `com.unlocker.app` принудительно исключается из VPN-туннеля (`addDisallowedApplication`), чтобы локальный Telegram-прокси не попадал сам в себя.
   - Упоминания и правила Discord полностью исключены из интерфейса, белого списка, UDP-аргументов `ByeDPI` и диагностики (при импорте старых `.json`-профилей устаревшие поля игнорируются без ошибок).

### Движок Telegram (`TgWsProxyServer` на `127.0.0.1:1443`)

1. **Протокол и стабильность WebSocket:**
   - Полная реализация MTProto-Abridged/Obfuscated2 → WebSocket-туннеля без клиентских фреймов `OP_PING` (серверы Telegram разрывают WS при получении клиентского ping), с увеличенным `WS_READ_TIMEOUT_MS = 115 000 мс` и максимальным возрастом сокета в пуле `POOL_MAX_AGE_MS = 45 000 мс`.
   - `directDialSemaphore = Semaphore(6)` ограничивает одновременные попытки дозвона до DC, исключая скачки счётчика сессий и перегрузку сокетов.
   - При смене канала/обновлении APK секрет (`tgSecretHex`) сохраняется в `SharedPreferences` — переподключать прокси в Telegram не нужно.
2. **Четыре режима каналов (`TgChannelMode`):**
   - **Авто:** `Direct WS` (+ SNI-fronting `sprinthost.ru`) → свой `Worker` → пул `CF Proxy`.
   - **Direct + Fronting:** сразу прямой Telegram WS (быстрее на Wi-Fi).
   - **CF Worker:** сразу через пользовательский Cloudflare Worker (WSS:443 или WS:80).
   - **CF Proxy:** сразу через пул Cloudflare Proxy (оптимально для мобильных сетей, особенно с опцией **Порт 80 — WS без TLS**).
3. **Автообновляемый пул CF-доменов (`CfDomainPool`) и Мягкий Watchdog:**
   - Поддерживает 20 публичных `.co.uk`-доменов, автоматически обновляется с GitHub (`Flowseal/tg-ws-proxy`) и кэшируется локально.
   - Встроен **Мягкий Watchdog**: отслеживает серийные `upstream EOF` (короткие обрывы) по домену; флаг `watchdogBanUntilMs` защищает кулдаун (`120 с`) от сброса параллельно завершающимися сессиями.
4. **Опциональный встроенный мини-ByeDPI:**
   - Может запускаться на порту `1085` только для обхода DPI при подключении `TgWsProxyServer` без системного VPN (3 пресета, с обязательным флагом `-X` IPv4).

### Диагностика и автоподбор

1. **Очищенная диагностика YouTube (`StrategyTester` + `TestTargets`):**
   - Тестируются **только цели YouTube**: `www.youtube.com`, `redirector.googlevideo.com`, реальные видео-узлы `rr1---sn-4g5ednsd.googlevideo.com` / `rr1---sn-4g5e6nsz.googlevideo.com`, `manifest.googlevideo.com`, `youtu.be`, `i.ytimg.com` (включая HTTP GET JPEG), `yt3.ggpht.com`, `www.gstatic.com`, а также `i.ytimg.com/.../maxresdefault.jpg` для проверки обрезки DPI 16–20 КБ.
   - Цели **Discord** и **Cloudflare** убраны из YouTube-рейтинга, чтобы посторонние сайты не искажали выбор победителя.
   - Критерий `ytVideoOk` засчитывается строго по реальным узлам `rr*.googlevideo.com`.
2. **Ожидание восстановления сети после остановки VPN:**
   - При старте теста из включённого состояния приложение останавливает VPN и опрашивает `waitForNetworkReadyAfterVpnStop` (каждые `500 мс`, до `12 с` в ручном подборе / `8 с` в мастере): проверяется отсутствие `TRANSPORT_VPN` и успешный TCP-коннект к `www.gstatic.com:443`.
   - При уже выключенном VPN задержки нет; при обрыве интернета тест не тратит время впустую и показывает ошибку.
3. **Мини-финал (перепроверка топ-3):**
   - Если после основного прохода 2–3 стратегии делят 1-е место с разницей ≤ 1 балла (`selectMiniFinalists`), запускается повторный прогон только лидеров. Результаты объединяются (`mergeWithRecheck`: `ytVideoOk && recheck.ytVideoOk`, среднее число `OK` и средняя задержка), отсекая случайные выбросы мобильной сети.

### Профили, автопереключение и сервисные функции

- **Неограниченные профили (`UnlockerProfile`):** хранят состояние переключателей YT/TG и все настройки обоих движков. Поддерживается экспорт и импорт массивов профилей через чистый RFC 8259 JSON-кодек (`ProfileJsonCodec`, без сторонних библиотек).
- **Автопрофили по сети (`Wi-Fi ↔ Моб. сеть`):** реализовано с учётом особенностей Android 12+ (`onCapabilitiesChanged` + `onAvailable` в сервисах + проверка при `MainActivity.onResume`). Если к типу сети привязан 1 профиль — он применяется автоматически; если несколько — показывается диалог выбора (`PendingProfileChoice`).
- **Доктор (`DoctorEngine`):** проверяет игнорирование оптимизации батареи, режим IPv6 под сеть, кеш CF-доменов, наличие конфликтующего старого приложения и состояние активных сервисов.
- **Обновления с GitHub (`GitHubUpdater`):** встроенная проверка `dokasamajr/Unlocker` по SemVer (ручная + тихая автопроверка раз в 24 часа), проверка HTTPS-ссылок и SHA-256 контрольной суммы, загрузка и установка APK через системный `FileProvider`.
- **Плитка быстрых настроек (`UnlockerTileService`):** переключение Unlocker прямо из шторки Android.

---

## Итоговый UI и пользовательские сценарии

Дизайн построен на **Material Design 3** (`Dark` по умолчанию + `Light` + `System`) с полной тональной лестницей поверхностей (`surfaceContainerLowest..Highest`), шкалой форм `UnlockerShapes`, контрастными цветовыми парами статусов (WCAG AA) и опциональными динамическими цветами **Material You** на Android 12+ (`useDynamicColor`, по умолчанию выключено — акцентный цвет **зелёный `#22C55E`**). Системные статус-бар и навигационная панель синхронизируются с темой через `enableEdgeToEdge`, уважается системная настройка уменьшения анимаций (`LocalReducedMotion`), а на экранах шириной `≥ 600dp` навигация автоматически переключается на `NavigationRail` с двухколоночной раскладкой Главной.

### 1. Мастер первого запуска (`OnboardingWizard`)
- Шапка `UnlockerTopBar` с брендом `[BrandShield] Unlocker`, кнопкой «Назад» (плюс `BackHandler` на возвратных шагах), индикатором шага и прогресс-баром `1/4 → 4/4`, а также направленными переходами:
1. Выбор цели: **«Всё вместе»**, **«Только YouTube»** или **«Только Telegram»**.
2. Ожидание готовности сети (`Проверка готовности сети…`) → полная диагностика **всех 17 стратегий YouTube по порядку (`1 → 17`)** с мини-финалом и **всех каналов Telegram** для текущей сети.
3. Сохранение первого профиля (с автоподстановкой имени `Домашний Wi-Fi` / `Мобильная сеть` и привязки к сети).
4. Предложение сразу переключить сеть и пройти полную диагностику для второго типа соединения (например, после Wi-Fi проверить мобильную сеть) и сохранить второй профиль.
5. Итоговый шаг: запрос отключения экономии батареи + переключатель включения **автопрофилей по сети** + кнопка **«Запустить Unlocker»**.

### 2. Основная навигация (4 вкладки в `HorizontalPager` + `NavigationBar` / `NavigationRail`)

| Вкладка | Простой режим | Дополнительно в режиме «Эксперт» |
| :--- | :--- | :--- |
| **Главная** | Шапка `[BrandShield] Unlocker`, чип активной сети (`Wi-Fi` / `Моб. сеть`), кнопка «Доктор» со счётчиком проблем (`BadgedBox`), карточка активного профиля (безрамочный тональный блок, бейдж `Изменён` справа перед стрелкой без сдвига заголовка + кнопка «Сохранить изменения в профиль»), круглая анимированная кнопка питания (с кольцом прогресса `CircularProgressIndicator` при запуске/остановке, восстановлением из ошибки и реакцией на Material You), статус-пилл с аптаймом (`<1мин`, `15мин`, `4ч15мин`, `1д4ч12мин`), контекстные баннеры, безрамочные карточки `YouTube` и `Telegram` с кнопкой «Подключить в Telegram». | Переключатель `Простой \| Эксперт` (`SingleChoiceSegmentedButtonRow`) в шапке вкладок `YouTube` и `Telegram`. |
| **YouTube** | Переключатель `Простой \| Эксперт`, автоподбор лучшей из 17 стратегий, сводка текущей конфигурации (стратегия, QUIC, IPv6, DNS, «Приложения: YouTube (авто: N)»). | Тумблер «Проверять DPI 16–20 КБ», сегментированные переключатели **«Область обхода VPN»** (`YouTube` / `Все приложения` + шторка `AppWhitelistSheet` с поиском и фильтром «Выбранные»), **«Сеть и QUIC»** (`UDP-фейки` / `Сброс ICMP` / `Выкл`, `IPv6`, DNS `1.1.1.1 / 8.8.8.8 / 9.9.9.9 / Систем.`), тональный список из 17 стратегий с баллами теста, поле ручных CLI-аргументов ByeDPI. |
| **Telegram** | Переключатель `Простой \| Эксперт`, живой статус (основной/медиа-канал с правым выравниванием без наложений, трафик `↑/↓`, сессии), кнопка «Подключить в Telegram» + иконка копирования, диагностика каналов с рекомендацией. | Выбор приоритета канала (`Авто`, `Direct + Fronting`, `CF Worker`, `CF Proxy`), тумблеры «Порт 80 (WS без TLS)» и «Медиа через CF / Worker», настройка своего Worker, управление пулом CF-доменов и обновлением с GitHub (со спиннером загрузки), включение и пресеты мини-ByeDPI, локальный порт с live-валидацией (`1024–65535`) и `DC Redirects`. |
| **Сервис** | «Доктор» (диагностика + кнопка «Сбросить пулы и перезапустить»), журнал событий с фильтрами `FilterChip` (`Все / YT / TG / Ошибки`), компактным превью + полноэкранной шторкой `FullLogsSheet` и экспортом `.txt`, блок обновлений GitHub (`v1.0.0`, тумблер автопроверки раз в сутки, проценты загрузки APK), выбор темы + тумблер **Material You** (Android 12+), «Автопрофили по сети», «Мягкий Watchdog», «Запустить мастер первого запуска». | На вкладке отображается полная история событий и технический отчёт текущей конфигурации. |

### 3. Шторка профилей и системное уведомление
- **Шторка `ProfileSheet`:** создание профиля через M3 `FilledIconButton` `+` (и кнопка в пустом состоянии), перезапись, переименование, смена значка, настройка автопривязки к сети, дублирование, удаление с диалогом подтверждения и снэкбаром **«Отменить»** (`restoreProfile`), **Экспорт / Импорт `.json`**.
- **Уведомление в шторке Android (`UnlockerNotificationHelper`):** заголовок без дублирующего префикса — только имя активного профиля (или `Активно`), строка статуса с компактным аптаймом и активными каналами YT/TG, кнопки действий **«Перезапуск»** и **«Стоп»**.

---

## Важнейшие изменения (хронология развития)

1. **Объединение `YTUnlocker` и `TGUnlocker` в единое приложение `Unlocker (v0.1)`:** перенесены нативные модули (`ByeDPI`, `hev-socks5-tunnel` с патчем `block-quic`), `TgWsProxyServer`, общие профили и единый UI на Compose.
2. **Стабилизация Telegram WS Proxy:** убраны клиентские `OP_PING`, добавлены `directDialSemaphore(6)`, режим `CF Proxy :80` (WS без TLS), автообновляемый пул `.co.uk` доменов и Мягкий Watchdog с защитой от гонки сессий (`watchdogBanUntilMs`), фиксированный размер буферов и читаемый формат отчётов.
3. **Запуск нового UI по утверждённому ТЗ и серия UX-доработок:**
   - перенесена кнопка `Простой / Эксперт` во вкладки `YouTube` и `Telegram`, на Главной выведена версия `v0.1`;
   - реализован двухсетевой мастер (Wi-Fi + Мобильная сеть) с предложением автопереключения профилей и исправленным отступом от статус-бара;
   - исправлена работа автопрофилей на Android 12+ при активном VPN + добавлен диалог выбора при нескольких профилях под одну сеть;
   - зафиксирована высота карточки активного профиля (`64.dp`), выровнены кнопка `Обновить` и значок `Изменён`, убрано дублирование `Unlocker •` в системном уведомлении.
4. **Очистка движка и повышение точности подбора для YouTube:**
   - полностью удалён Discord (из UI, белого списка, UDP-правил `ByeDPI` и тестов);
   - удалены цели `Cloudflare` (`www.cloudflare.com`, `cdnjs.cloudflare.com`) из YouTube-диагностики, добавлены реальные видео-узлы `rr*.googlevideo.com` и `manifest.googlevideo.com`;
   - добавлена стратегия **`S17 DisOOB + TLSRec 3+s`** (без DropSACK);
   - добавлено ожидание готовности сети после остановки VPN перед тестом и мини-финал перепроверки топ-3 при ничьей;
   - мастер первого запуска переведён на полную проверку всех 17 стратегий по порядку `S1 → S17`, а «Область обхода VPN» перенесена в режим «Эксперт» с расширением автопоиска клиентов YouTube.
5. **Релиз `v1.0.0` (`versionCode = 2`): редизайн по Material Design 3 и независимое управление движками (`UnlockerEngineManager`):**
   - **Независимые жизненные циклы YouTube и Telegram:** логика движков вынесена из сервисов в общий процессный координатор `UnlockerEngineManager` (с общим `Mutex`); при выключении/повторном включении YouTube на Главной (`ACTION_RECONCILE` + `STOP_FOREGROUND_DETACH`) больше не происходит утечка `hev-socks5-tunnel` / `tunFd` / порта `1443`, а `TgWsProxyServer` продолжает работать без разрыва сессий. Изменения настроек YouTube и Telegram перезапускают только соответствующий модуль (`ACTION_RESTART_YT` / `ACTION_RESTART_TG`), а «Сбросить пулы и перезапустить» работает и из состояния `ERROR`.
   - **Единая система токенов M3 и доступность (Accessibility):** в `UnlockerTheme` добавлена тональная лестница `surfaceContainerLowest..Highest`, `UnlockerShapes`, полная типографика, контрастные пары `on*` / `on*Container` (WCAG AA для светлой и тёмной тем), поддержка `LocalReducedMotion`, реактивный `enableEdgeToEdge` и опциональные динамические цвета **Material You** (Android 12+), применяющиеся ко всей Главной (кнопка питания, статус-пилл, иконки и бейджи `Активен`). Все зоны нажатия доведены до `≥ 48dp` с полной семантикой `Switch` / `RadioButton` и поддержкой масштабирования шрифта.
   - **Обновление UI и адаптивность:** шапка Главной `[BrandShield] Unlocker` + бейдж «Доктора», безрамочный тональный дизайн карточек (включая списки стратегий и каналов без вложенных карточек), круглая кнопка питания с концентрическим `CircularProgressIndicator` при запуске/остановке, стабильное выравнивание карточки активного профиля (бейдж `Изменён` справа перед стрелкой на одной оси с именем профиля), двойной сегментированный переключатель `Простой | Эксперт` (`SingleChoiceSegmentedButtonRow`), адаптация под широкие экраны (`NavigationRail` и 2 колонки на Главной при `≥ 600dp`), полноэкранные шторки `AppWhitelistSheet` и `FullLogsSheet`, подтверждение и Undo при удалении профиля, шаг-прогресс и `BackHandler` в мастере, а также перенос длинных значений без наложений в «Статусе каналов».

---

## Структура проекта

```text
Unlocker/
├── .github/
│   ├── ISSUE_TEMPLATE/                   # Шаблоны баг-репортов и предложений
│   └── workflows/ci.yml                  # CI: unit-тесты и сборка debug APK
├── app/
│   ├── build.gradle.kts                  # Конфигурация сборки, R8, подпись, Compose, NDK и CMake
│   ├── proguard-rules.pro                # Правила сохранения JNI-мостов и отладочных строк
│   └── src/
│       ├── main/
│       │   ├── cpp/                      # ByeDPI (ciadpi) + JNI-обвязка native-dpi.c
│       │   ├── jni/                      # hev-socks5-tunnel (с патчем block-quic)
│       │   ├── assets/                   # Списки хостов и quic_initial_www_google_com.bin
│       │   ├── res/                      # Адаптивная иконка, уведомление, FileProvider paths
│       │   └── java/com/unlocker/app/
│       │       ├── data/                 # Модели, репозиторий SharedPreferences, JSON-кодек, сканер приложений
│       │       ├── diag/                 # Тесты стратегий YT, диагностика каналов TG, сокет-пробы, Доктор
│       │       ├── dpi/                  # 17 стратегий ByeDPI и распаковка assets
│       │       ├── nativebridge/         # JNI-мосты ByeDpiBridge и Tun2SocksBridge
│       │       ├── service/              # UnlockerEngineManager, VPN/Proxy-хосты, контроллер, уведомления, TileService
│       │       ├── tgws/                 # Локальный MTProto→WS прокси, криптография, пул CF-доменов
│       │       ├── ui/                   # Тема, M3-компоненты, иконки, мастер и 4 вкладки + ProfileSheet
│       │       ├── update/               # Проверка и установка релизов с GitHub
│       │       └── util/                 # AppLogger, UptimeFormatter
│       └── test/java/com/unlocker/app/
│           └── UnlockerUnitTest.kt       # Модульные JVM-тесты
├── CHANGELOG.md                          # История изменений релизов
├── LICENSE                               # Лицензия MIT
└── README.md                             # Документация проекта
```

---

## Сборка, тестирование и распространение

### Требования
- Android SDK (`compileSdk 37`), Android NDK `27.2.12479018`, CMake `3.22.1`, JDK 17 (например, `C:\Program Files\Android\Android Studio\jbr`).

### Сборка на Windows (с кириллицей или пробелами в путях)
Gradle/NDK/AAPT2 и `ndk-build` (GNU Make) могут конфликтовать с не-ASCII символами в `C:\Users\<Имя>\.gradle` и пробелами в пути проекта, поэтому перед сборкой используются временные виртуальные диски `Z:` и `Y:`:

```powershell
& subst Z: "$env:USERPROFILE\.gradle"
& subst Y: "D:\Files\AI\Unlocker 1.0.0"
try {
    $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
    $env:GRADLE_USER_HOME = "Z:\"
    Set-Location "Y:\"
    & .\gradlew.bat testDebugUnitTest assembleDebug --no-daemon
} finally {
    Set-Location "D:\"
    & subst Y: /D
    & subst Z: /D
}
```

- **Готовый debug APK:** `app/build/outputs/apk/debug/unlocker-app-debug.apk`
- **Юнит-тесты:** `UnlockerUnitTest` — **18/18 PASSED** (покрывают seccomp-безопасность всех 17 стратегий и мини-пресетов, маршрутизацию и политику мини-ByeDPI `UnlockerEngineManager`, конфиг `hev-socks5-tunnel`, ранжирование и мини-финал, ожидание сети, исключение Cloudflare, MTProto handshake/splitter, пул CF и мягкий Watchdog, `ProfileJsonCodec` с обратной совместимостью, авторешения профилей, `DoctorEngine`, форматтер аптайма, SemVer-сравнение и автопроверку/HTTPS-валидацию `GitHubUpdater`).

### Подписанная release-сборка (R8)
Для локальной подписанной release-сборки создайте не отслеживаемый Git файл `keystore.properties` в корне проекта (или передайте переменные окружения `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`):

```properties
storeFile=/path/to/release.jks
storePassword=your_store_password
keyAlias=your_key_alias
keyPassword=your_key_password
```

После этого запустите `./gradlew clean testDebugUnitTest assembleRelease` (на Windows — через схему `subst` выше). Готовый universal APK появится в `app/build/outputs/apk/release/unlocker-app-release.apk`.

### Распространение
Приложение использует локальный `VpnService` без удалённого VPN-сервера, самообновление APK (`REQUEST_INSTALL_PACKAGES`) и `QUERY_ALL_PACKAGES`, поэтому не ориентировано на модерацию Google Play. Целевой канал обновлений — **GitHub Releases** (`dokasamajr/Unlocker`) со встроенным апдейтером на вкладке «Сервис» (и совместимостью с **Obtainium**). Для перехода пользователей на автоматические обновления поверх без смены прокси-секрета релизные APK подписываются постоянным keystore.
