# Android Native Build Notes

## Что уже создано

- Нативный Android-проект `Kotlin + Java` в каталоге `app/`.
- `minSdk 23` для Android 6.0.
- Архитектура:
  - `domain`
  - `data/api`
  - `data/db`
  - `data/repo`
  - `ui`
  - `worker`
- Java-часть:
  - `ScannerInputBuffer.java` для scanner/wedge ввода.

## Что покрыто по функционалу

- Киоск и сканирование товара.
- Карточка товара.
- Временный менеджерский доступ.
- Галерея фото товара и замена фото через камеру/файл.
- 5 типов документов:
  - приёмка
  - перемещение
  - списание
  - оприходование
  - цены
- Фото приёмки внутри строки документа.
- Локальная база `Room`.
- Настройки в `DataStore`.
- Outbox и отправка документов в 1С.
- Ручной `/trigger-sync` и чтение `/stats`.
- Загрузка `/warehouses`, `/cells`, `/printers`.
- Печать `label / hanger / A4`.
- `WorkManager` для фоновой синхронизации.
- TTL-сессия менеджера.
- A4-буфер.

## Проверка сборки

Сборка `debug` успешно выполнена.

- APK:
  - `app/build/outputs/apk/debug/app-debug.apk`
- Metadata:
  - `app/build/outputs/apk/debug/output-metadata.json`

Проверенный вариант запуска сборки в этой среде:

- JDK:
  - `C:\Program Files\Android\Android Studio\jbr`
- Android SDK:
  - `C:\Users\mzubr\AppData\Local\Android\Sdk`
- Gradle wrapper:
  - переведён на `8.7`

## Что стоит проверить на реальном устройстве

1. Работа аппаратного сканера и HID wedge.
2. Печать через реальный backend и реальные принтеры.
3. Камера и выбор фото на Android 6.
4. Runtime permissions на старых устройствах.
5. Поведение при полном offline и при нестабильной сети.

## Следующий практический этап

1. Установить `app-debug.apk` на тестовый терминал.
2. Прописать URL сервера и принтеры в настройках.
3. Пройти живой сценарий:
   - киоск
   - карточка товара
   - приёмка с фото
   - отправка документа в 1С
   - печать label/hanger/A4
