# Audit Demo — учебный аудит собственного Android-устройства

Три части одного проекта:

| Каталог         | Что это                                | Где запускается       |
|-----------------|----------------------------------------|-----------------------|
| `audit-client`  | Android-приложение-клиент (Kotlin)     | телефон A (проверяемый) |
| `audit-remote`  | Android-приложение-пульт (Kotlin)      | телефон B (пульт)     |
| `audit-server`  | Node.js/Express сервер                 | ПК в локальной сети   |

```
audit-client --HTTP POST /sync----> audit-server <----HTTP GET /report, POST /command-- audit-remote
                                     (report, lastSeen, очередь команд)
```

## Быстрый старт: три шага, без Android Studio

Готовые debug-APK (собраны GitHub Actions) лежат на странице релиза:

- https://github.com/r1aven15/audit-demo/releases/latest

Прямые ссылки:

- `audit-client-debug.apk` — https://github.com/r1aven15/audit-demo/releases/download/v1.0.0/audit-client-debug.apk
- `audit-remote-debug.apk` — https://github.com/r1aven15/audit-demo/releases/download/v1.0.0/audit-remote-debug.apk

Те же файлы есть локально в `dist/`:

- `dist/audit-client-debug.apk` — на телефон A (проверяемый);
- `dist/audit-remote-debug.apk` — на телефон B (пульт, необязателен).

1. **ПК:** `cd audit-server && npm install && npm start`.
   В консоли появятся адреса и QR-код для второго телефона.
2. **Телефон A:** установить `audit-client-debug.apk`, открыть приложение,
   вписать `http://<IP-ПК>:8080`, нажать «Сохранить адрес и токен»,
   выдать разрешения (кнопки 1–3), нажать «Запустить аудит».
   Адрес и токен теперь меняются прямо в приложении — пересобирать APK не нужно.
3. **Телефон B:** отсканировать QR из консоли сервера или открыть
   `http://<IP-ПК>:8080/`, ввести токен `test-token-123` → «Подключиться».
   APK на телефон B не нужен: пульт — это веб-страница. Через меню браузера
   «Добавить на главный экран» она открывается как обычное приложение
   (есть `manifest.webmanifest` и иконка).

### Если APK нужно пересобрать

- **GitHub Actions (без установки SDK):** залить проект в репозиторий GitHub,
  открыть вкладку Actions → workflow `build-apk` → Run workflow.
  Сборка запускается и на каждый push в `main`; готовые файлы скачиваются
  из артефактов `audit-client-debug-apk` и `audit-remote-debug-apk`.
- **Одной командой на ПК:** `./scripts/build-apk.sh` — скрипт сам скачает
  Android SDK 34 и Gradle 8.5 в `.tools/` и положит APK в `dist/`.
  Нужны только JDK 17+ (`JAVA_HOME`), `curl` и `python3`.
- **Android Studio:** см. раздел 4 ниже.

> APK подписаны debug-ключом — этого достаточно для установки на свои телефоны.
> Для раздачи другим людям нужен release-keystore.

## Границы проекта (важно)

Это инструмент владельца устройства для проверки собственного телефона.

- Приложение-клиент **не маскируется** под другие приложения и **не скрывает** себя:
  постоянно висит foreground-уведомление «Аудит безопасности активен».
- **Нет** обходов системных индикаторов камеры/микрофона, нет записи экрана,
  нет скрытого кейлоггера. Приложение вообще не открывает камеру и микрофон,
  хотя разрешение `CAMERA` объявлено в манифесте по требованиям ТЗ (оно используется
  только как справочная информация для отчёта о том, какие приложения его запрашивают).
- Сбор данных — только чтение открытых системных API Android: `PackageManager`,
  `DevicePolicyManager`, `BatteryManager`, `Settings.Secure`, `AppOpsManager`,
  `NotificationListenerService` (включается пользователем вручную).
- Всё работает в локальной сети, токен простой и предназначен только для теста.
- Устанавливайте клиент только на своё устройство.

## Структура проекта

```
.
├── README.md
├── .github/workflows/build-apk.yml   # автосборка обоих APK
├── scripts/build-apk.sh              # сборка одной командой на ПК
├── dist/                             # готовые APK (audit-client, audit-remote)
├── audit-server/
│   ├── package.json
│   ├── server.js
│   ├── README.md
│   ├── .gitignore
│   └── public/
│       ├── index.html          # веб-пульт (телефон B без APK)
│       ├── manifest.webmanifest
│       └── icon.svg
├── audit-client/
│   ├── settings.gradle.kts
│   ├── build.gradle.kts
│   ├── gradle.properties
│   ├── .gitignore
│   ├── README.md
│   ├── gradle/wrapper/gradle-wrapper.properties
│   └── app/
│       ├── build.gradle.kts
│       ├── proguard-rules.pro
│       └── src/main/
│           ├── AndroidManifest.xml
│           ├── java/com/example/auditclient/
│           │   ├── MainActivity.kt
│           │   ├── Config.kt
│           │   ├── Collector.kt
│           │   ├── NotifListener.kt
│           │   ├── SyncService.kt
│           │   └── BootReceiver.kt
│           └── res/
│               ├── layout/activity_main.xml
│               └── values/{strings.xml,themes.xml}
└── audit-remote/
    ├── settings.gradle.kts
    ├── build.gradle.kts
    ├── gradle.properties
    ├── .gitignore
    ├── README.md
    ├── gradle/wrapper/gradle-wrapper.properties
    └── app/
        ├── build.gradle.kts
        ├── proguard-rules.pro
        └── src/main/
            ├── AndroidManifest.xml
            ├── java/com/example/auditremote/MainActivity.kt
            └── res/
                ├── layout/activity_main.xml
                └── values/{strings.xml,themes.xml}
```

## 1. Поднять сервер

```bash
cd audit-server
npm install
npm start
```

Ожидаемый вывод:

```
audit-server listening on http://0.0.0.0:8080
x-token: test-token-123
web remote: http://<PC-LAN-IP>:8080/
```

Проверка:

```bash
curl http://127.0.0.1:8080/health
# {"ok":true,"hasReport":false,"lastSeen":null,"pending":0}
```

## 2. Узнать IP ПК в локальной сети

Linux/macOS:

```bash
ip -4 addr show | grep inet      # или: ifconfig | grep "inet "
```

Windows (PowerShell):

```powershell
ipconfig
```

Нужен адрес вида `192.168.x.x`. Телефоны A и B должны быть в той же Wi-Fi-сети.
Если не открывается с телефона — разрешите входящие на порт 8080 в фаерволе ПК:

```bash
# Linux (ufw)
sudo ufw allow 8080/tcp
# Windows (PowerShell, от администратора)
New-NetFirewallRule -DisplayName "audit-server" -Direction Inbound -LocalPort 8080 -Protocol TCP -Action Allow
```

## 3. Указать адрес сервера

Адрес и токен задаются в самом приложении: поля «Адрес сервера» и «Токен» +
кнопка «Сохранить адрес и токен». Значения по умолчанию — константы в
`audit-client/app/src/main/java/com/example/auditclient/SyncService.kt`:

```kotlin
// Поменяйте на IP вашего ПК в локальной сети.
const val SERVER_URL = "http://192.168.1.100:8080"
const val TOKEN = "test-token-123"
```

Менять код не обязательно: новое значение из приложения применяется к следующей
отправке (до 30 секунд), перезапуск сервиса не нужен. В пульте адрес и токен
вводятся на главном экране.

## 4. Собрать APK

Оба Android-проекта — обычные Gradle-проекты (AGP 8.2.2, Kotlin 1.9.22, compileSdk 34,
minSdk 26, targetSdk 34, Java 17).

Вариант A — Android Studio:

1. File → Open → выбрать каталог `audit-client` (затем отдельно `audit-remote`).
2. Дождаться Gradle Sync (студия сама скачает Gradle 8.5 по `gradle-wrapper.properties`).
3. Build → Build Bundle(s) / APK(s) → Build APK(s).
4. APK появится в `app/build/outputs/apk/debug/app-debug.apk`.

Вариант B — командная строка (нужны JDK 17 и Gradle 8.5+):

```bash
cd audit-client
gradle wrapper --gradle-version 8.5   # один раз, если нет ./gradlew
./gradlew assembleDebug
```

То же самое для `audit-remote`.

Установка на телефоны (USB-отладка включена):

```bash
adb devices
adb install -r audit-client/app/build/outputs/apk/debug/app-debug.apk
adb install -r audit-remote/app/build/outputs/apk/debug/app-remote.apk
```

> Имена APK зависят от варианта сборки; точный путь печатает Gradle.

## 5. Первый запуск клиента (телефон A)

1. Открыть «Аудит клиент».
2. Вписать адрес сервера `http://<IP-ПК>:8080`, проверить токен и нажать
   «Сохранить адрес и токен».
3. Нажать «1. Разрешить уведомления» и подтвердить запрос (Android 13+).
   Без этого foreground-уведомление не отобразится (сервис всё равно работает,
   но статус не виден — это нежелательно).
4. Нажать «2. Открыть доступ к уведомлениям» → в системном списке включить
   «Аудит клиент» → подтвердить предупреждение.
5. Нажать «3. Открыть статистику использования» → «Аудит клиент» → включить
   «Разрешить доступ к статистике использования».
6. Вернуться в приложение: в статусе должно быть
   «Разрешение на уведомления: есть / Доступ к уведомлениям: есть /
   Статистика использования: есть».
7. Нажать «Запустить аудит». В шторке появится постоянное уведомление
   «Аудит безопасности активен».

Быстрые команды для теста через adb (эквивалент ручных действий):

```bash
adb shell pm grant com.example.auditclient android.permission.POST_NOTIFICATIONS
adb shell cmd notification allow_listener com.example.auditclient/com.example.auditclient.NotifListener
adb shell appops set com.example.auditclient GET_USAGE_STATS allow
```

Полезно также отключить оптимизацию батареи для клиента, иначе система может
притормозить фоновую работу:

```
Настройки → Приложения → Аудит клиент → Батарея → Без ограничений
```

## 6. Проверить отчёт

В логе сервера через ~30 секунд появится:

```
[2026-...] /sync from "Google Pixel 6" -> 0 command(s) delivered
```

Открыть на ПК `http://<IP-ПК>:8080/`, ввести токен `test-token-123`,
нажать «Подключиться». Должны увидеть:

- устройство, версию Android, заряд батареи;
- список приложений с опасными разрешениями (имя, пакет, категории разрешений);
- администраторов устройства;
- флаги доступа к уведомлениям, служб доступности, статистики использования;
- последние уведомления (если включён доступ к уведомлениям).

Нажать «Вибрация» — телефон A завибрирует в течение ~30 секунд (на следующем `/sync`).
Кнопка «Ping» ставит в очередь команду, которая просто пишется в Logcat клиента.

Проверка через curl:

```bash
curl http://127.0.0.1:8080/report -H 'x-token: test-token-123'
curl -X POST http://127.0.0.1:8080/command \
  -H 'x-token: test-token-123' -H 'Content-Type: application/json' \
  -d '{"command":"vibrate"}'
```

## 7. Пульт на телефоне B

Вариант без APK (быстрее): открыть в браузере `http://<IP-ПК>:8080/` или
отсканировать QR из консоли сервера, ввести токен, нажать «Подключиться».
Страница сама обновляется раз в 15 секунд; её можно добавить на главный экран.

Вариант с приложением:

1. Установить и открыть «Аудит пульт».
2. Ввести `http://<IP-ПК>:8080` и `test-token-123` → «Подключиться».
3. Отчёт отображается списком и сам обновляется каждые 15 секунд.
4. Кнопки «Обновить», «Вибрация», «Ping» работают так же, как в веб-пульте.

Если клиент ещё ни разу не выходил на связь, пульт покажет
«Клиент ещё не выходил на связь».

## 8. Логи и диагностика

```bash
adb logcat -s AuditClient
```

Типичные проблемы:

| Симптом                                   | Причина / решение                                                                 |
|-------------------------------------------|-----------------------------------------------------------------------------------|
| `sync failed: Failed to connect to /...`  | Неверный IP, разные сети, фаервол, сервер не запущен. Проверить `curl /health` с ПК. |
| Пульт: `HTTP 401`                         | Не совпадает токен (в сервере `AUDIT_TOKEN`).                                      |
| Пульт: `Клиент ещё не выходил на связь`   | Клиент не запущен или ещё не прошло 30 секунд / неверный `SERVER_URL`.             |
| Нет уведомления «Аудит безопасности активен» | Не выдано разрешение `POST_NOTIFICATIONS` (Android 13+).                        |
| Список приложений пуст                   | На Android 11+ нужен `QUERY_ALL_PACKAGES` — он уже в манифесте.                    |
| `notifAccess: false`                      | Не включён доступ к уведомлениям в системных настройках.                           |
| `usageAccess: false`                      | Не включена статистика использования.                                              |
| Сервис останавливается через время        | Оптимизация батареи: поставить «Без ограничений» для клиента.                      |
| С Android 15 сервис живёт ~6 часов        | Ограничение ОС на `dataSync`-сервисы; для теста перезапустить вручную.             |

## 9. Доступ не из домашней сети

Оба телефона должны быть в одной Wi-Fi-сети с ПК. Если нужен доступ извне,
не открывайте порт 8080 в интернет со статическим токеном — вместо этого
поднимите VPN (например, Tailscale) и обращайтесь по VPN-адресу ПК.

## 10. Что заменить перед реальным использованием

- `TOKEN` / `AUDIT_TOKEN` — на длинный случайный секрет.
- `http://` — на HTTPS с самоподписанным сертификатом и network security config,
  либо держать сервер только в изолированной сети.
- Хранить отчёты на диске с ограниченным доступом, если они нужны дольше сессии.
