# Changelog

All notable changes to **Unlocker** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.0.0] - 2026-12-13

### Added
- Единое приложение для Android (без root) с независимым управлением движками **YouTube** (`VpnService` + `ByeDPI` + `hev-socks5-tunnel`) и **Telegram** (`TgWsProxyServer` + опциональный мини-ByeDPI).
- **17 seccomp-безопасных стратегий** DPI-обхода для YouTube (без TCP `-f` / `vmsplice`) с автоматическим переключением групп (`-A torst,ssl_err`), 3 режимами обработки QUIC и мини-финалом при диагностике.
- **4 режима каналов Telegram** (`Авто`, `Direct + Fronting`, `CF Worker`, `CF Proxy` с поддержкой порта 80), автообновляемый пул CF-доменов и Мягкий Watchdog.
- Профили с экспортом/импортом `.json` и автоматическим переключением по типу сети (`Wi-Fi` / `Моб. сеть`).
- Мастер первого запуска, экран «Доктор», журнал событий с экспортом `.txt`, плитка быстрых настроек и интерфейс Material Design 3 (включая опциональный Material You).
- Встроенное автообновление через GitHub Releases (`dokasamajr/Unlocker`) с проверкой SHA-256 и фоновой автопроверкой раз в 24 часа.
- Поддержка страниц памяти 16 КБ (`-Wl,-z,max-page-size=16384`) для нативных библиотек `arm64-v8a`, `armeabi-v7a` и `x86_64`, а также R8-оптимизация для release-сборок.
