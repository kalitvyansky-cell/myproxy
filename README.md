# WARP Proxy (Android, без VpnService)

Локальный SOCKS5 (и опционально HTTP CONNECT) прокси на `127.0.0.1` поверх Cloudflare WARP MASQUE.
Не использует `VpnService`/TUN, не просит права VPN — работает параллельно с любым системным VPN.

## Важно: почему ядро не на Rust

Референсный проект **usque** (Diniboy1123/usque) написан на **Go**, а не на Rust. Готовой Rust-реализации
MASQUE CONNECT-IP для WARP нет. Поэтому ядро здесь — сам usque, собранный под Android
и запускаемый как дочерний процесс (`libusque.so` в `jniLibs`). JNI/FFI-мост не нужен: Kotlin управляет ядром
через `ProcessBuilder`. Это самый короткий путь к рабочему результату.

## Структура

```
warp-proxy/
├── .github/workflows/build.yml     # CI: собирает usque (Go+NDK) и APK
├── settings.gradle.kts, build.gradle.kts, gradle.properties
└── app/
    ├── build.gradle.kts            # minSdk 26, Compose, security-crypto
    └── src/main/
        ├── AndroidManifest.xml     # INTERNET, FOREGROUND_SERVICE, POST_NOTIFICATIONS
        ├── jniLibs/<abi>/libusque.so   # кладёт CI (в репозитории его нет)
        ├── res/values/themes.xml
        └── java/dev/school/warpproxy/
            ├── MainActivity.kt     # Compose: главный экран + экран настроек
            ├── ProxyService.kt     # Foreground Service (dataSync), уведомление, пинг
            ├── UsqueEngine.kt      # регистрация WARP, запуск/остановка usque
            ├── Settings.kt         # настройки + хранилище ключей (Keystore)
            └── Probe.kt            # замер задержки через SOCKS5 CONNECT
```

## Как получить APK

**Вариант 1 (проще всего, ничего не ставить):** залей папку в свой репозиторий на GitHub →
вкладка *Actions* → *build-apk* → скачай артефакт `warp-proxy-debug-apk`. Debug-APK подписан автоматически, ставится сразу.

**Вариант 2 (локально):** собери usque под `android/arm64` (cgo + Android NDK, см. `build.yml`), положи результат в
`app/src/main/jniLibs/arm64-v8a/libusque.so`, затем `gradle :app:assembleDebug`.

## Как это работает

1. Первый «Старт»: `libusque.so register` создаёт бесплатный аккаунт Consumer WARP; `config.json` (приватный ключ)
   сразу шифруется (`EncryptedFile`, ключ в Android Keystore) и удаляется с диска.
2. Каждый старт: конфиг расшифровывается во временный файл, подставляется Endpoint, запускается
   `usque socks -b 127.0.0.1 -p 1080 ...`; при остановке файл удаляется.
3. `ProxyService` — foreground-сервис с постоянным уведомлением; раз в 10 с замеряет задержку
   (SOCKS5 CONNECT на 1.1.1.1:443 через прокси).

Использование: в браузере/приложении укажи SOCKS5 `127.0.0.1:1080`
(в Firefox включи «Proxy DNS when using SOCKS v5», чтобы DNS шёл через туннель).

## Что НЕ проверено и чего нет

- **Код не компилировался** — в среде, где он писался, нет Android SDK/NDK. Возможны мелкие ошибки сборки.
- **Имена флагов usque** (`--sni-address`, `--connect-port`, `-u`, `-w`, `-c`) и поля `config.json`
  (`endpoint_v4`/`endpoint_v6`) нужно сверить с `usque socks --help` и вашей версией — они собраны в одном
  месте, `UsqueEngine.start()`.
- **Не реализовано** (usque этого не умеет, потребуется отдельная работа): правила DIRECT/PROXY/REJECT
  по доменам, выбор Cubic/BBRv2, ввод WARP+ ключа, DoH/DoT-резолвер (DNS у usque настраивается его флагом `-d`).
  Для правил «.ru напрямую» самый простой путь — PAC-файл или настройки маршрутизации в самом приложении-клиенте.
- Только архитектуры ARM (arm64-v8a, armeabi-v7a).
