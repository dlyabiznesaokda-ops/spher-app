# Spher for Android

Spher — самостоятельный мессенджер на базе открытого исходного кода Telegram for Android (GNU GPL v2+).

Приложение **не** подключается к официальным серверам Telegram для аккаунтов Spher, чатов Spher и экономики Spher Stars.

## Брендинг

| Было | Стало |
|------|--------|
| Telegram | Spher |
| Telegram Login | Spher Auth |
| Telegram API | Spher API |
| Telegram Stars | Spher Stars |
| Telegram Premium | Spher Premium |
| Telegram Gifts | Spher Gifts |
| Серверы Telegram | Backend Spher (`https://spher-app.onrender.com`) |
| Аккаунты Telegram | Аккаунты Spher |

Package: `com.spher.messenger`

## Backend

- API: https://spher-app.onrender.com
- Ветка: `spher-native-ui-migration`
- Авторизация: собственная (телефон + код)
- Чаты, Stars, подарки, админка — на сервере Spher

## Сборка

Нужны Android Studio, NDK 27.2+, SDK 36.

```bash
./gradlew :TMessagesProj_App:assembleAfatDebug
```

или workflow **Build Spher APK** в GitHub Actions.

## Лицензия

Исходный код Telegram for Android распространяется под GNU GPL v2 или позднее.  
Сохраняйте уведомления об авторских правах. Не используйте логотип и название Telegram как будто это официальное приложение Telegram.

## Последнее обновление Spher

- Профиль Spher и изменение имени/username через собственный API.
- Маркет обычных подарков и NFT-дропов.
- Создание групп и каналов через backend Spher.
- Сохранение контактов Spher локально и на сервере.
- Стартовый бонус Spher Stars проверяется сервером.
