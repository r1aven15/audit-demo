# audit-client (телефон A)

Android-приложение на Kotlin: foreground-сервис раз в 30 секунд собирает отчёт
о состоянии устройства и отправляет его на `audit-server`.

Приложение не скрывает своего присутствия: в шторке постоянно висит уведомление
«Аудит безопасности активен» с кнопкой «Остановить».

## Технические параметры

- minSdk 26, targetSdk 34, compileSdk 34, Java 17
- AGP 8.2.2, Kotlin 1.9.22
- Зависимости: `core-ktx`, `appcompat`, `okhttp`, `coroutines-android`,
  `work-runtime-ktx`, `security-crypto`, `lifecycle-runtime-ktx`
- JSON собирается вручную через `org.json`, без Gson/Moshi

## Разрешения в манифесте

| Разрешение | Зачем |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | отправка отчёта на сервер |
| `QUERY_ALL_PACKAGES` | список установленных приложений на Android 11+ |
| `PACKAGE_USAGE_STATS` (`tools:ignore`) | проверка, выдан ли доступ к статистике |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` | постоянный сервис (требуется для targetSdk 34) |
| `POST_NOTIFICATIONS` | показ foreground-уведомления на Android 13+ |
| `VIBRATE` | выполнение команды `vibrate` |
| `CAMERA` | объявлено по ТЗ; камера приложением не открывается |
| `RECEIVE_BOOT_COMPLETED` | перезапуск аудита после перезагрузки |

## Куда смотреть в коде

| Файл | Назначение |
|---|---|
| `SyncService.kt` | foreground-сервис, цикл 30 с, `POST /sync`, обработка `commands`, значения по умолчанию `SERVER_URL` и `TOKEN` |
| `Config.kt` | адрес и токен из `EncryptedSharedPreferences` (переопределяют константы) |
| `Collector.kt` | сбор метрик в `JSONObject` |
| `NotifListener.kt` | `NotificationListenerService`, хранит последние 50 уведомлений |
| `MainActivity.kt` | разрешения, переходы в системные настройки, старт/стоп сервиса |
| `BootReceiver.kt` | автозапуск после `BOOT_COMPLETED` |

## Сборка

Android Studio: открыть каталог `audit-client`, дождаться Sync,
Build → Build APK(s).

Командная строка:

```bash
gradle wrapper --gradle-version 8.5   # один раз, если нет ./gradlew
./gradlew assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

## Настройка

1. Установить APK на телефон A.
2. В приложении вписать `http://<IP-ПК>:8080` и токен, нажать
   «Сохранить адрес и токен». Значения хранятся в `EncryptedSharedPreferences`,
   по умолчанию берутся константы из `SyncService.kt` — пересборка не нужна.
3. Выдать разрешения (см. корневой README): уведомления, доступ к уведомлениям,
   статистика использования.
4. Нажать «Запустить аудит». Новый адрес применяется к следующей отправке,
   перезапуск сервиса не требуется.

## Формат отчёта

```json
{
  "device": "Google Pixel 6",
  "android": "14",
  "battery": 87,
  "apps": [
    {"name": "Demo", "pkg": "com.demo", "perms": ["CAMERA", "MIC"]}
  ],
  "admins": ["com.example/.AdminReceiver"],
  "notifAccess": true,
  "accessibility": "com.example/.AccService",
  "usageAccess": false,
  "notifications": ["com.demo: Заголовок — Текст"],
  "ts": 1734600000000
}
```

## Ограничения

- HTTP без TLS, токен статический — только для доверенной локальной сети.
- `dataSync`-сервис на Android 15 ограничен по времени работы ОС.
- Уведомления хранятся только в памяти процесса и теряются при перезапуске службы.
