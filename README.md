# Nasdaq TV Dashboard (Android TV / Google TV)

Полноценное Android TV приложение (Kotlin, Leanback launcher compatible) для отображения котировок WeekendIndex на телевизоре.

## Что умеет
- Основные часы: **Москва (МСК)** + дата (МСК) + строка с временем New York.
- Котировки с `https://www.weekendindex.com/api/quote.php?symbol=...` (по умолчанию `nasdaq`).
- Автообновление цены (настраивается).
- Слайд-шоу/ротация символов (настраивается).
- Алерты по уровням: выше/ниже, режим `cross` (пробитие) или `state` (пока за уровнем).
- Уведомление Android + звуковой сигнал + баннер на экране.
- Анти-выгорание: периодический небольшой сдвиг карточки.
- Экран не гаснет (`FLAG_KEEP_SCREEN_ON`).
- Управление пультом: влево/вправо — переключение символов, Play/Pause — пауза слайд-шоу, Menu — настройки.

## Доступные символы
`nasdaq, sp500, gold, silver, bitcoin, ethereum, wti, brent, natgas, eur-usd, gbp-usd, usd-jpy, aud-usd`

## Сборка APK
Нужны: JDK 17+ и Android SDK (platform 34, build-tools).

### Вариант A (Android Studio) — самый простой
1. Открыть папку проекта в Android Studio.
2. Дождаться Gradle sync.
3. `Build > Build Bundle(s) / APK(s) > Build APK(s)`.
4. APK: `app/build/outputs/apk/debug/app-debug.apk`.

### Вариант B (CLI)
```bash
# если есть gradle wrapper:
./gradlew assembleDebug

# или системный gradle:
gradle assembleDebug
```

## Установка на Android TV
1. Включить Developer options и отладку по сети/USB на ТВ.
2. Подключить ADB:
   ```bash
   adb connect <TV_IP>:5555
   adb devices
   ```
3. Установить:
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
4. Запустить на ТВ (приложение появится в лаунчере как "Nasdaq TV Dashboard").

## Примечания
- Источник данных индикативный (как на weekendindex.com), не финансовая рекомендация.
- Для надежных уведомлений оставьте приложение открытым (это дашборд/киоск-экран).
- На Android 13+ при первом запуске разрешите уведомления.
