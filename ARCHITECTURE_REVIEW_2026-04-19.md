# WHstock Native — архитектурный и продуктовый обзор
**Дата:** 2026-04-19  
**Объект:** `ru.whstock.app` — native Android, minSDK 23 (Android 6), compileSdk 36, Kotlin 2.2.10, Room 2.7, Retrofit 2.11, WorkManager 2.9.  
**Интеграция:** middleware HTTP (12 эндпоинтов) → 1С УНФ.

---

## 0. Общая оценка

Проект в целом сделан аккуратно и грамотно для текущего масштаба: offline-first outbox, прописаны Room-миграции (без `fallbackToDestructiveMigration`), composite-индексы, DataStore, ViewBinding, есть audit trail, есть fallback-стратегии для сканера (USB CDC / HID-клавиатура / clipboard), кешируется OkHttpClient в ApiFactory, параллельный поиск товара по типам ключей. Это гораздо лучше типичного «вебвью-поверх-WebAPI».

Но есть несколько системных проблем, которые на складе в 20+ сотрудников и 500+ документах в день начнут болеть. Ниже — по блокам.

---

## 1. Критические проблемы (исправлять в первую очередь)

### 1.1. Учётные данные и пароли хранятся в открытом виде
**Где:** `SettingsRepository.kt` — `serverPassword`, `apiKey`, `printNodeKey` сохраняются в обычном `DataStore<Preferences>` (`whstock_settings`), то есть в простом Protobuf-файле во внутреннем хранилище.  
**Почему это плохо:** на Android 6 нет автоматического шифрования пользовательского хранилища (FBE/FDE). На рутованном или украденном устройстве пароль сервера и API-ключ читаются за минуту. Если middleware смотрит в 1С с правами «Администратор», этого достаточно, чтобы украсть всю номенклатуру/цены/ostatki.  
**Что делать:**
- Завести `EncryptedFile`/`EncryptedSharedPreferences` (AndroidX Security) под отдельный «секретный» DataStore, хранить там только `serverPassword`, `apiKey`, `printNodeKey`, `managerPasswordHash`. На API 23+ Security-Crypto работает через Keystore + AES-GCM.
- Запретить запуск без заданного `apiKey` (сейчас запрос идёт без заголовка `x-api-key`, а `usesCleartextTraffic=false` в манифесте — ок).
- Для manager PIN: SHA-256 без соли (`PasswordHasher.sha256Hex`) — уязвимо к радуге. Добавить per-device соль (генерируется один раз, хранится в Keystore) и PBKDF2/Argon2.

### 1.2. Дефолтный manager-пароль «1234» зашит в код
**Где:** `SettingsRepository.kt:168` — `else -> "1234"` как фолбэк для новых установок.  
**Почему это плохо:** на новом киоске любой сотрудник становится менеджером. Никакого onboarding-экрана со сменой пароля нет.  
**Что делать:** на первом запуске принудительно показать экран «задайте PIN менеджера», без дефолта. Убрать хардкод из кода — это легко находится при декомпиляции.

### 1.3. Нет идемпотентности при POST в 1С
**Где:** `SyncRepository.flushOutbox()` + `WarehouseApi.postDocument()`.  
**Почему это плохо:** middleware проводит документ в УНФ и возвращает `oneCRef`. Если сеть оборвётся **после** проводки, но **до** ответа — клиент пометит документ `ERROR` и через 30с отправит снова. В УНФ появится **второй** документ с теми же строками, но другим GUID. Поломается баланс склада.  
**Что делать:**
- Клиент должен генерировать и слать `idempotencyKey` (UUID документа или отдельное поле `Idempotency-Key` в HTTP-заголовке). Middleware при повторной доставке того же ключа возвращает ранее сохранённый `oneCRef`, а не проводит заново.
- `DocumentEntity.id` (UUID) уже уникален — используйте его как ключ идемпотентности в middleware (дедуп в 1С по пользовательскому реквизиту `ВнешнийИдентификатор`).

### 1.4. «Мёртвые» документы после 5 попыток не видны пользователю
**Где:** `SyncRepository.kt:33` — `pending.filter { it.attempts < MAX_SYNC_ATTEMPTS }`.  
**Почему это плохо:** после 5 неудач документ навсегда остаётся в outbox с флагом ERROR и больше не пытается отправиться. В интерфейсе это отдельно нигде не выделено — получается, у менеджера «всё нормально, 0 pending», а на самом деле несколько десятков документов «потерялись».  
**Что делать:**
- Отдельный экран/вкладка «Требуют внимания»: `syncStatus=ERROR OR attempts>=MAX`.
- Кнопка «Сбросить счётчик и отправить снова» — ставит `attempts=0`.
- Счётчик в Toolbar / badge на overflow-меню показывать по `errorCount`, а не только `outboxCount`.

### 1.5. Payload документа — `Map<String, Any?>`, не типизирован
**Где:** `SyncRepository.kt:90..180` — `toPayloadMap()` строит словарь вручную.  
**Почему это плохо:** любое рефакторинг-переименование поля (`"fromWh"` → `"source_warehouse"`) ломает контракт без compile-time проверки. Нет генерации JSON-схемы для middleware — договорённости существуют только в коде обеих сторон.  
**Что делать:**
- Описать sealed-class DTO иерархию (`ReceivePayloadDto`, `MovePayloadDto`, `WriteoffPayloadDto`, `PricePayloadDto`) и `sealed class PostDocumentBody`.
- Ввести versioning: `"v": 2` в payload или `Accept: application/vnd.whstock.v2+json`.
- Зафиксировать схему в отдельном файле (например, `schemas/post-document.v2.json`), использовать как общий контракт с 1С-командой.

### 1.6. `runBlocking` внутри Uncaught-Exception-Handler
**Где:** `WarehouseApplication.kt:28..35`.  
**Почему это плохо:** при падении мы блокируем аварийный поток на время записи в Room. На Android 6 это может добавить 300–800 мс, и система покажет ANR ещё до системного диалога краша.  
**Что делать:** писать лог на диск синхронно через `File.appendText(...)` в каталоге cache, а не через Room. Потом — при следующем запуске — переложить из файла в БД.

### 1.7. `HttpLoggingInterceptor.Level.BASIC` в release-сборке
**Где:** `ApiFactory.kt:40`.  
**Почему это плохо:** логи HTTP пишутся в logcat в release. На рутованном устройстве можно увидеть URL, заголовки (кроме тела), что в купе с утечкой `apiKey` из `DataStore` даёт полный доступ к middleware.  
**Что делать:** `level = if (BuildConfig.DEBUG) BASIC else NONE`.

### 1.8. ProGuard/R8 отключён в release
**Где:** `app/build.gradle:31..34` — `minifyEnabled false` и для debug, и для release.  
**Почему это плохо:** APK весит больше (важно для Android-6-киосков с 8 GB памяти), нет обфускации имён, декомпиляция тривиальна. В `proguard-rules.pro` есть файл, но он не подключается.  
**Что делать:** включить R8 для release, добавить `-keepclassmembers class ru.whstock.app.data.api.** { *; }` для Gson + имена Retrofit-методов.

---

## 2. Архитектурные проблемы

### 2.1. `MainActivity` — 720 строк, «God activity»
Содержит навигацию, toolbar-стили, два диалога логина, перехват событий сканера, redirect-логику при разлогине, выбор между BottomNav и NavRail. Нужно разнести:
- `NavigationCoordinator` — решает, какой фрагмент открыть (kiosk/list/editor/settings).
- `ScannerGateway` — один раз инициализируется и публикует `Flow<ScannedCode>`, к нему подписывается текущий фрагмент, реализующий `ScanConsumer`.
- `AuthGuard` — слушает expiry сессии и триггерит redirect, без логики внутри Activity.

### 2.2. DI вручную (`AppContainer`) с жадной инициализацией
В `AppContainer.kt:25..39` все репозитории создаются синхронно на старте в `Application.onCreate()`. Для Android 6 (холодный старт ~2–3 с) это добавляет 200–400 мс блокировки главного потока (Room open + DataStore первое чтение).  
**Что делать:**
- Перевести на Hilt (генерация компонентов, testability, scoping) **или** обернуть каждое поле `by lazy { ... }` в `AppContainer`.
- `productRepository.evictStaleCache()` сейчас запускается в `containerScope`, но сам `AppContainer` уже создан — гонки нет, но можно унести в `Application.onCreate` явным `WorkManager.OneTimeWork` с задержкой 30с.

### 2.3. UI-state размазан по трём StateFlow
В `KioskViewModel` (и вероятно в других VM) отдельно `loading`, `error`, `product`. Рендеринг в `KioskFragment.onViewCreated` три раза подписывается. Race: `loading=true`, через 50 мс пришёл `error`, через 100 мс — `product`. UI может кратко мигнуть «товар найден» а потом «ошибка».  
**Что делать:** единый `sealed interface KioskUiState { Idle, Loading, Product(p), Error(msg) }` и один `StateFlow<KioskUiState>`.

### 2.4. Смешанная работа со строковыми именами справочников вместо Ref
В payload документа (`toPayloadMap`) в `wh`, `fromWh`, `toWh`, `cell`, `organization` передаются **наименования строками**. Middleware должен разрешать их в Ref'ы 1С по имени.  
Это ненадёжно: если в УНФ переименуют склад «Магазин» → «Розница Москва», клиент отправит «Магазин», middleware не найдёт — POST упадёт. Пользователь не узнает, почему.  
**Что делать:**
- Расширить `GET /warehouses` и `GET /cells`, чтобы возвращали не `List<String>`, а `List<{ref: String, name: String, parentRef: String?}>`.
- Кэшировать в Room справочники (новые таблицы `warehouses`, `cells`) с `lastSyncedAt`.
- В UI показывать имя, в payload слать `ref`.
- Аналогично для организаций, статей списания, видов цен, валют, единиц измерения. Сейчас это строки из настроек — ломкое место.

### 2.5. `references` загружается одним запросом без ETag
`GET /references` возвращает «всё сразу» (организации, UOM, виды цен, статьи списания). Если у клиента УНФ 200+ организаций и 50+ видов цен — payload разрастается, и каждый ребут приложения тянет его заново.  
**Что делать:** версия + ETag (`If-None-Match`). Middleware пусть возвращает `304 Not Modified` если справочники не менялись.

### 2.6. Отсутствуют тесты для критичной логики
В build.gradle прописаны `junit`, `coroutines-test`, `room-testing`, но тестов в репозитории не видно. Наиболее уязвимые к регрессиям места без тестов:
- `SyncRepository.flushOutbox()` — корректность счётчиков sent/error, поведение при `MAX_SYNC_ATTEMPTS`.
- `AutoDocumentGenerator` (WRITEOFF/STOCKIN/MOVE) — здесь рождаются документы, уходящие в УНФ.
- `Migrations.MIGRATION_*` — особенно 2→3 и 5→6, которые пересоздают таблицу `document_items`.
- `PasswordHasher` + `verifyEmployeeByPinOrQr` — логика QR-декодирования (`EMP:`, `EMP_PIN:`) обязана быть покрыта.
- `toPayloadMap` — контракт с 1С.

### 2.7. `exportSchema=false`
`WarehouseDatabase.kt:16`. Значит `schemas/` не коммитится, невозможно автоматически ловить изменения схемы в PR. Включить `exportSchema=true`, указать `schemaLocation` в build.gradle, коммитить JSON-файлы — стандарт Room.

### 2.8. Sync-состояния — не конечный автомат
`SyncState { NONE, PENDING, SENT, ERROR }` + `OutboxEntity.attempts` + `sentAt` + `oneCRef` + `DocumentStatus { ACTIVE, CLOSED }` — всего 5 независимых полей. В принципе возможны невалидные комбинации: `SENT` + запись в outbox ещё есть, или `ERROR` + `oneCRef != null`.  
**Что делать:** либо явный switch-case-валидатор в `DocumentRepository.withTransaction`, либо сформулировать единый enum `DocumentLifecycle { Draft, Queued, Posting, Posted(ref), PostFailed(msg), Cancelled }` и выводить из него все остальные поля.

### 2.9. `CoroutineScope` в AppContainer не отменяется
`containerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)` живёт весь жизненный цикл процесса. Утечки нет, но лучше привязать к `ProcessLifecycleOwner.get().lifecycleScope` — это стандартная практика и даёт корректное поведение при `onTerminate`/`onTrimMemory`.

---

## 3. Производительность (особенно Android 6)

### 3.1. `NestedScrollView` + вложенный `RecyclerView` с `nestedScrollingEnabled="false"`
**Где:** `fragment_document_editor.xml:2..55` — корень `NestedScrollView`, внутри `items_list` с отключённым nested scrolling.  
**Почему это плохо:** RecyclerView полностью раскрывается (создаются ViewHolder'ы для всех строк), виртуализация не работает. При документе на 300 строк GC Android 6 убивает UI.  
**Что делать:** заменить корень на один `RecyclerView` + `ConcatAdapter` из хедера (карточка документа + форма ввода) и основного адаптера строк. Это канонический подход 2024+.

### 3.2. Фото в Base64 в памяти и в JSON
`ImagePayloads.toBase64ForUpload` — кодирует картинку в строку и кладёт в JSON body. Фото 2 MB → base64 ~2.7 MB → при парсинге Gson'ом ещё удваивается в памяти. На Android 6 (heap 128 МБ на apk) 3–4 подряд фото = OOM.  
**Что делать:** перейти на `multipart/form-data` — это ~1.3× размер вместо 1.3× + base64 overhead, и Gson не держит весь блок в памяти. Retrofit это умеет (`@Multipart`, `@Part MultipartBody.Part`). Middleware должен принимать.

### 3.3. `HttpLoggingInterceptor.BASIC` тянет все запросы
Логи размером до 50 KB на POST документа, полный GC-цикл на каждый sync. Отключить в release (см. п.1.7).

### 3.4. `completionThreshold="0"` на AutoCompleteTextView для складов/ячеек
При фокусе сразу показывается весь список. При 500+ ячейках — блокировка UI-потока на заполнение ListPopupWindow.  
**Что делать:** `completionThreshold="2"`, либо свой `ArrayAdapter` с фильтрацией в фоне.

### 3.5. Bottom sync period = 15 минут
`WarehouseApplication.scheduleOutboxWorker()` — `PeriodicWorkRequestBuilder<_>(15, TimeUnit.MINUTES)`. Это минимально возможное значение у `WorkManager`, но это значит, что в среднем документ висит в очереди 7.5 минут после закрытия. Для warehouse-процесса это слишком много.  
**Что делать:**
- При закрытии документа (`closeAndQueueSync`) **немедленно** триггерить `OneTimeWorkRequest` на `OutboxSyncWorker` — доставка через 1–3 сек, если сеть есть.
- Периодический `PeriodicWork` оставить как fallback (для устройств, пропустивших онлайн-момент).

### 3.6. Запрос `api.product()` — параллельно 3 попытки (`barcode`, `char_articul`, `articul`)
`ProductRepository.searchProductByCode` при первом не-UID коде делает три HTTP-вызова параллельно и берёт первый ОК. Это экономит latency, но увеличивает нагрузку на middleware и 1С втрое. На стабильно медленной сети Android-6-устройства это лишний трафик.  
**Что делать:** добавить в middleware endpoint `/product-lookup?code=X` без указания типа — пусть middleware сам пробует 3 стратегии внутри, у него низкая latency до 1С.

### 3.7. Layout-файлы в одну строку
`fragment_document_editor.xml` — одна длинная строка с более чем 60 элементами. Это не runtime-проблема, но:
- Невозможен line-level code review / git blame.
- Android Studio дольше парсит XML при автодополнении.
- Сложно искать конкретный `@id/...`.  
Реформатировать (Android Studio: Ctrl+Alt+L при открытом XML).

### 3.8. Жёсткие 15-секундные таймауты везде
`ApiFactory.kt:56..58`: connect=read=write=15 сек. На 3G в складе за городом 15 с на upload фото — мало. Лучше connect=8, read=20, write=60.

### 3.9. `supportsRtl="true"` при UI на русском
В манифесте. Безобидно, но +немного байт в APK. Оставить если планируется английский/арабский UI, иначе убрать.

---

## 4. UX и юзабилити для склада

### 4.1. Потеря данных диалогов при повороте экрана
Диалоги `showLoginDialog`, `showManualSearchDialog`, `showCharacteristicPicker` — обычные `MaterialAlertDialogBuilder`, не `DialogFragment`. Поворот планшета = диалог пересоздаётся, введённый PIN/артикул теряется.  
**Что делать:** обернуть в `DialogFragment`, сохранять state через `SavedStateHandle`.

### 4.2. Ошибки показываются через `Toast`
`MainActivity:334`, `KioskFragment:108`, и т.д. Toast исчезает через ~2 с, работник может не успеть прочитать «Товар не найден» при активной работе.  
**Что делать:** использовать `Snackbar` с `Snackbar.LENGTH_INDEFINITE` для ошибок + action «Повторить».

### 4.3. Нет индикатора сети
Офлайн определяется только по ручному флагу `developerOfflineMode`. Пользователь не видит «сеть пропала, работаю в очередь».  
**Что делать:** `ConnectivityManager.NetworkCallback`, в top-bar цветная полоска «офлайн / онлайн / синхронизация N…».

### 4.4. Кнопки «Закрыть документ» и «Отправить в 1С» рядом
`fragment_document_editor.xml:13`. У них одинаковый размер. Нет чёткого порядка «сначала закрой, потом отправь». Часто случайно нажимают «Отправить» на ещё активном документе.  
**Что делать:**
- Сделать их последовательными (auto-очередь «Закрыть + Отправить» одной кнопкой).
- Кнопку «Отправить» показывать только для CLOSED и `syncStatus != SENT`.

### 4.5. Удаление документа без подтверждения?
В layout `delete_doc_button` помечен как `TextButton` красного цвета. Не видно в коде, есть ли `MaterialAlertDialog` на подтверждение — **убедиться, что есть** и что первая кнопка — «Отмена».

### 4.6. `inputType="textVisiblePassword"` на поле артикула
`fragment_document_editor.xml:24`. Странный выбор. На некоторых клавиатурах это меняет режим ввода — буквы приходят посимвольно, пропадает capitalization, может ломаться буфер сканера.  
**Что делать:** `inputType="text|textNoSuggestions|textCapCharacters"`, и `autofillHints="off"`.

### 4.7. Имя документа в тулбаре обрезается
`maxLines="2"` на `doc_name`. На планшете без проблем, на телефоне — два многоточия и неясно какой документ открыт. Полезно сделать click → bottomsheet с полным именем.

### 4.8. Нет «pull-to-refresh» на списке документов
Стандартный жест для обновления не поддержан. Обернуть RecyclerView в `SwipeRefreshLayout` с action → повторный `observeDocuments` (Room уже реактивен, но пользователь хочет видеть индикатор).

### 4.9. Фото приёмки — `scaleType="centerCrop"` без учёта EXIF
Камера Android 6 (некоторые модели) сохраняют фото с EXIF-rotation, а `ImageView` не применяет его автоматически. Увидим фото на боку.  
**Что делать:** использовать `ExifInterface.getAttributeInt(TAG_ORIENTATION, ...)` при загрузке + `Matrix.postRotate`. Либо `coil` / `Glide` (глотают EXIF сами), но они тяжёлые — для Android 6 оставить ручную обработку.

### 4.10. Screensaver только в Kiosk
`SCREENSAVER_DELAY_MS = 60_000L`. При работе менеджера в DocumentEditor / SettingsFragment устройство не гасит экран через таймер — полагается на системные настройки. Для киоска это ок. Но стоит добавить `keepScreenOn=true` на период активного редактирования (чтобы система не гасила посреди набора документа), и явно снимать `keepScreenOn` в `onPause`.

### 4.11. Нет keyboard-suppression в Kiosk с физическим сканером
`KioskFragment.onViewCreated` делает `focusInlineSearchIfPresent` → фокус на EditText → всплывает soft-keyboard. Если киоск работает с HID-сканером, клавиатура не нужна и только мешает.  
**Что делать:** в `onResume` ставить `windowSoftInputMode=SOFT_INPUT_STATE_ALWAYS_HIDDEN` если в настройках `scanSerialEnabled==true` или обнаружено HID-устройство.

### 4.12. Нет поиска/фильтра в DocumentList
Предположение на основе `DocumentListViewModel` (не проверено в деталях, но по структуре и по layout `fragment_document_list.xml` — фильтр по статусу ACTIVE/CLOSED есть, а по дате и тексту, вероятно, нет). На большом складе 500+ документов в месяц менеджеру нужен поиск по имени/номеру.

### 4.13. sw720dp-оптимизация неполная
Есть только `layout-sw720dp-land/item_stock_row.xml` и `values-sw720dp/dimens.xml`. Фрагменты `document_editor`, `document_list`, `product_card` не имеют tablet-landscape варианта — на 10" планшете в landscape получается узкая колонка с огромными отступами.  
**Что делать:** двухколоночный layout на планшетах — слева список строк, справа форма ввода (мастер-детайл).

---

## 5. Отчёт по совместимости с 1С УНФ

### 5.1. Типы документов и маппинг
| В приложении | В УНФ (ожидаемо в middleware) | Обязательные реквизиты |
|---|---|---|
| `RECEIVE` (serverType=`receive`) | **Оприходование запасов** | Организация, Склад |
| `MOVE` | **Перемещение запасов** | Организация, СкладОтправитель, СкладПолучатель |
| `WRITEOFF` | **Списание запасов** | Организация, Склад, **СтатьяДвиженияДенежныхСредств** / СтатьяСписания |
| `STOCKIN` | **Оприходование запасов** (вариант без фото/отрезов) | Организация, Склад |
| `PRICE` | **УстановкаЦен** | Организация, ВидЦены, Валюта |

Комментарий в `SyncRepository.kt:106`: «RECEIVE → Оприходование запасов, поставщик не нужен» — корректно для текущего процесса. **Но если в будущем потребуется приёмка от поставщика** — это уже другой документ УНФ (Приходная накладная / Приобретение товаров и услуг), с реквизитами `Контрагент`, `Договор`, `Цены`, `СуммаНДС`. Нужен отдельный тип документа, не расширение RECEIVE.

### 5.2. Наименования вместо Ref — главная хрупкость интеграции
В payload слои: `organization`, `docWarehouse`, `fromWh`, `toWh`, `cell`, `fromCell`, `toCell`, `writeoffReason`, `priceType`, `currency`, `uom` — все **строки**. Middleware разрешает их в `Ref` 1С по имени.

**Что сломается:**
- Переименовали склад в УНФ → клиент по-прежнему слёт старое имя → `Найти(Имя)` вернёт `Undefined` → proведение не удаётся.
- В УНФ два склада с одинаковым именем «Магазин» в разных организациях → разрешение неоднозначно.
- Запись в ячейку, которой не существует в УНФ — часть складов в УНФ не ведут ячеечный учёт.

**Исправление (обязательно):**
- Справочники грузить в клиент с `Ref` (guid), имя — только для отображения.
- В payload слать **Ref** + name как подсказку.
- Middleware пусть сверяет — если name не совпал с Ref'ом, отдаёт 409 Conflict и список conflicts.

### 5.3. Отрезы (`cuts`) в приёмке
`ReceiveCut.toPayloadMap()` — пары `{wh, m, c}`. В УНФ отрез моделируется как **отдельная строка** в документе Оприходования (одна номенклатура, но разные склады/ячейки/количество). Middleware должен «развернуть» вложенный массив `cuts` в N строк ТЧ `Товары` + указать `Ячейка` если включён ячеечный учёт.

**Проверить на стороне middleware:**
- Что правильно проставляется `ЕдиницаИзмерения` в каждой строке отреза.
- Что общее количество строки = сумма метров по отрезам (иначе будет рассинхрон).
- Что фото прикрепляется как `ХранилищеЗначения` / `ПрисоединённыйФайл` к документу, а не к товару.

### 5.4. Дата / часовой пояс
В payload: `DateFormats.toIso(createdAt)` — предполагаю ISO 8601 UTC. В 1С УНФ `Дата` — это `Дата` (локальная), **обычно в часовом поясе информационной базы**. Если middleware не делает явной конвертации UTC → TZ базы, документ «Оприходование от 19.04.2026 01:30» может приземлиться на «18.04.2026 22:30» в УНФ.

**Что делать:**
- Зафиксировать контракт: что передаёт клиент (рекомендую UTC с суффиксом `Z`).
- Middleware конвертирует в TZ базы (узнать через `ПолучитьЧасовойПоясИнформационнойБазы()` в 1С).
- Документировать — иначе это источник бессонных ночей при расхождении отчётов.

### 5.5. Валюта и цены
В `toPayloadMap` для PRICE:
- Если есть снапшот `priceUeSnapshot`/`priceRubSnapshot` — он приоритетнее, иначе берётся `newPrice`/`oldPrice`.
- `currency` передаётся строкой («RUB» / «UE»).
- `rate` передаётся как строка — курс на момент.

В УНФ `Валюта` — справочник, поля `НомерДокумента.Валюта` — это `СправочникСсылка.Валюты`. Middleware обязано:
- Сопоставить `"RUB"` → `Справочники.Валюты.НайтиПоКоду("643")` (ISO 4217).
- Для `"UE"` (условные единицы) — нужен отдельный договор с middleware, в УНФ нет стандартной «UE», это обычно кастомный элемент справочника. **Зафиксировать в документации** какой именно элемент используется.

Снапшоты курсов в `priceFxRate`, `priceRubSnapshot` — правильное решение (цена не пересчитывается задним числом). Но нет фиксации **источника курса**: ЦБ РФ / курс компании / ручной. Добавить поле `priceFxSource`.

### 5.6. Характеристики номенклатуры
`charUid`, `charName` — UID правильный, передаётся в 1С напрямую. Но если в УНФ у номенклатуры **отключены** характеристики — документ падает с «характеристика указана, а в номенклатуре её быть не должно». Middleware должно получать из УНФ флаг `Номенклатура.Характеристики.Использовать` и либо игнорировать `charUid`, либо отклонять.

### 5.7. Единица измерения
`"uom" to uom` (где `uom = "м"` по дефолту). В УНФ это `СправочникСсылка.ЕдиницыИзмерения`. **Строка «м» не найдётся напрямую** — в УНФ хранится ссылка на элемент справочника, у которого реквизит `Наименование` = "м". При переводе номенклатуры на «погонный метр» / «квадратный метр» — имя разойдётся.

**Что делать:** как с складами — получать справочник `units` с `Ref` и передавать `Ref`.

### 5.8. Отмена проводки в УНФ (`cancel-document`)
`cancelDocument(CancelDocumentRequest)` — правильный подход. Но:
- **Не идемпотентно у клиента.** Двойное нажатие → 2 запроса → на стороне УНФ будет попытка отменить уже отменённый документ. Middleware должно возвращать 200 с `{already_unposted: true}`.
- **Нет обработки случая, когда документ удалён в УНФ** вручную (без отмены). Клиент покажет «Проведено», но документа уже нет. Нужен периодический `GET /documents/status?refs=[...]` для проверки реального состояния.

### 5.9. Права доступа и аудит в 1С
Все запросы идут из одного сервисного пользователя middleware. В 1С УНФ в журнале регистрации все проводки будут от имени «service_user», не от реального сотрудника. Для ФНС и аудита это плохо.

**Что делать:**
- В payload передавать `responsible` (имя сотрудника) — это сейчас делается.
- Middleware в УНФ ставит `Документ.Ответственный` = `Справочники.Пользователи.НайтиПоИмени(responsible)`.
- Нужен синхронизированный справочник пользователей 1С ↔ `EmployeeIdentity` в приложении (сейчас связь только по имени/PIN — не надёжно).

### 5.10. Нет версионирования API
Все эндпоинты без префикса `/v1/`. Любое breaking-change в middleware требует одновременного обновления всех устройств. Для парка 20+ устройств — это боль.  
**Что делать:** ввести `/api/v1/...`. Клиент в заголовке `Accept: application/vnd.whstock.v1+json`, middleware поддерживает две версии на переходный период.

### 5.11. Нет номера документа УНФ в ответе
`SimpleResult` содержит `oneCRef` (GUID), но пользователю удобнее видеть **номер документа** («Оприходование №000000123 от 19.04.2026»). Middleware должно возвращать `{oneCRef, oneCNumber, oneCDate}`, а клиент — отображать.

### 5.12. Предложение корректного маппинга (итог)
```
WarehouseDocument
├── type=RECEIVE → Документ.ОприходованиеЗапасов
│   ├── Организация ← settings.oneCOrganization (Ref)
│   ├── Склад ← document.docWarehouse (Ref)
│   ├── Ответственный ← document.responsible → Справочники.Пользователи
│   ├── Товары[] ← items[]
│   │   ├── Номенклатура ← item.uid (Ref)
│   │   ├── Характеристика ← item.charUid (Ref, если используются)
│   │   ├── Количество ← item.meters (Decimal)
│   │   ├── ЕдиницаИзмерения ← settings.oneCDefaultUom (Ref)
│   │   ├── Ячейка ← item.cell (Ref, если ячеечный учёт)
│   │   └── <развернуть cuts в отдельные строки ТЧ>
│   ├── ПрисоединённыеФайлы[] ← items[].images (multipart upload)
│   └── ВнешнийИдентификатор ← document.id (UUID, идемпотентность)
├── type=MOVE → Документ.ПеремещениеЗапасов
│   ├── СкладОтправитель ← item.fromWh (Ref)
│   ├── СкладПолучатель ← item.toWh (Ref)
│   ├── Ячейка_Отправитель ← item.fromCell
│   ├── Ячейка_Получатель ← item.toCell
│   └── Товары[] как выше
├── type=WRITEOFF → Документ.СписаниеЗапасов
│   ├── Склад ← item.wh (Ref)
│   ├── СтатьяСписания ← settings.oneCDefaultWriteoffReason (Ref)
│   └── Товары[] как выше
├── type=STOCKIN → Документ.ОприходованиеЗапасов (без фото/отрезов)
└── type=PRICE → Документ.УстановкаЦенНоменклатуры
    ├── ВидЦены ← settings.oneCDefaultPriceType (Ref)
    ├── Валюта ← item.priceDocCurrency или settings.oneCAccountingCurrency (Ref)
    └── Товары[] {Номенклатура, Характеристика, Цена = item.newPrice}
```

---

## 6. Предлагаемая архитектура синхронизации (app ↔ API ↔ 1С)

```
┌──────────────┐   1) save+close+enqueue   ┌──────────────────┐
│ UI Fragment  │ ────────────────────────▶ │ DocumentRepo     │
│ (Editor)     │                           │  .closeAndQueue  │
└──────────────┘                           └────────┬─────────┘
                                                    │ Room @Transaction:
                                                    │  UPDATE documents SET status=CLOSED, syncStatus=PENDING
                                                    │  INSERT outbox (docId)
                                                    ▼
                                          ┌────────────────────┐
                                          │ WorkManager        │
                                          │  OneTime + backoff │ ◀── Periodic (fallback) 15m
                                          └────────┬───────────┘
                                                   │ network OK
                                                   ▼
                                          ┌────────────────────┐
          2) POST /v1/post-document       │ OutboxSyncWorker   │
               Idempotency-Key: docId     │  → SyncRepository  │
             ◀────────── 200 {oneCRef,    │                    │
                          oneCNumber,     └────────┬───────────┘
                          oneCDate}                │ 200 OK
                                                   ▼
                                          UPDATE documents SET
                                            syncStatus=SENT,
                                            oneCRef=..., sentAt=...
                                          DELETE FROM outbox WHERE docId=...
                                          INSERT audit(DOC_POSTED)
                                                   │
                                                   ▼
                                          ┌────────────────────┐
                                          │ Toast/Snackbar:    │
                                          │  «Проведено №123»  │
                                          └────────────────────┘

Error paths:
  - 4xx (валидация): attempts++, syncStatus=ERROR, НЕ retry автоматом,
    показать в «Требуют внимания», дать кнопку «Редактировать и повторить».
  - 5xx / timeout: attempts++, exponential backoff, retry через WorkManager.
  - 409 Conflict Idempotency: считать как success, взять oneCRef из ответа.

Integrity guard (раз в сутки):
  - GET /v1/documents/status?refs=[...]  — сверка с УНФ
  - Если документ удалён в УНФ → syncStatus=ERROR, action=«Re-queue»
```

---

## 7. Пошаговый план улучшений (приоритизированный)

### Спринт 1 — безопасность и интеграция (неделя 1–2, блокеры продакшна)
1. [P0] `EncryptedSharedPreferences` для секретов (`serverPassword`, `apiKey`, `printNodeKey`). Миграция из старого DataStore → удалить старые значения.  
2. [P0] Удалить хардкод пароля `"1234"` из `SettingsRepository.verifyManagerPassword`. Первый запуск — обязательный экран «Задайте PIN менеджера».  
3. [P0] Добавить `Idempotency-Key` (= `docId`) в `PostDocumentRequest` и `CancelDocumentRequest`. Согласовать с 1С-командой поведение middleware.  
4. [P0] `HttpLoggingInterceptor.Level` = `BuildConfig.DEBUG ? BASIC : NONE`.  
5. [P1] Включить R8 `minifyEnabled=true` в release + `proguard-rules.pro` на Retrofit/Gson/Room/usb-serial-for-android.  
6. [P1] `exportSchema=true` и коммит JSON-схем Room.

### Спринт 2 — sync-надёжность и справочники (неделя 3–4)
7. [P0] Запускать `OutboxSyncWorker` как `OneTimeWork` сразу при `closeAndQueueSync` — документ уходит в УНФ за секунды, а не за 7 минут.  
8. [P0] Экран «Требуют внимания» (фильтр `syncStatus=ERROR OR attempts>=MAX`) + кнопка «Сбросить счётчик и повторить».  
9. [P0] Переделать GET `/warehouses`, `/cells`, `/references` на возврат пары `{ref, name}`. Закэшировать в Room (новые таблицы `warehouses`, `cells`, `one_c_references`).  
10. [P0] В payload слать `Ref` вместо имён для организаций, складов, ячеек, UOM, статей списания, видов цен.  
11. [P1] Добавить `oneCNumber`, `oneCDate` в ответ `/post-document` и отображать в UI.  
12. [P1] `ETag`/`If-None-Match` для `/references`.

### Спринт 3 — Android 6 производительность и UX (неделя 5–6)
13. [P0] Заменить `NestedScrollView` + вложенный `RecyclerView` на `ConcatAdapter` в одном `RecyclerView` в `DocumentEditorFragment`.  
14. [P0] Фото переводим на `multipart/form-data` вместо base64-в-JSON.  
15. [P1] `SwipeRefreshLayout` на DocumentList + индикатор сетевого состояния (ConnectivityManager) в тулбаре.  
16. [P1] `Snackbar` вместо `Toast` для ошибок, с action «Повторить».  
17. [P1] Поправить таймауты OkHttp: connect=8s, read=20s, write=60s.  
18. [P1] Убрать `inputType="textVisiblePassword"` в поле артикула.  
19. [P1] Диалоги → `DialogFragment` (сохранение при повороте).  
20. [P2] Ориентация фото из EXIF.  
21. [P2] Tablet-landscape мастер-детайл layouts для DocumentEditor / ProductCard.  
22. [P2] `completionThreshold=2` на AutoComplete для ячеек/складов.

### Спринт 4 — архитектурный рефакторинг (неделя 7–9)
23. [P0] Вынести логику из `MainActivity` в `NavigationCoordinator` / `ScannerGateway` / `AuthGuard`.  
24. [P1] Миграция `AppContainer` → Hilt (или хотя бы `by lazy { }` для всех полей).  
25. [P1] Единый `sealed UiState` в каждом ViewModel.  
26. [P1] Типизированные DTO вместо `Map<String, Any?>` в `toPayloadMap()`.  
27. [P1] Покрыть тестами `SyncRepository`, `AutoDocumentGenerator`, миграции Room, `toPayloadMap`, `verifyEmployeeByPinOrQr`.  
28. [P2] Разделение на feature-модули.

### Спринт 5 — интеграционные фичи (неделя 10–12)
29. [P1] Webhook / периодический `GET /documents/status` для сверки состояний документов с УНФ.  
30. [P1] Маппинг сотрудников приложения → пользователи 1С для корректного `Документ.Ответственный`.  
31. [P1] Версионирование API (`/v1/...`).  
32. [P2] Реализация «Приёмки от поставщика» (Приходная накладная) как отдельный тип документа — если это в roadmap.  
33. [P2] Локальный поиск / фильтры по дате в DocumentList.  
34. [P2] Автосохранение строки документа в draft-таблицу (чтобы не терять при падении UI посреди заполнения).

---

## 8. Что в проекте сделано хорошо (не ломать)

- Offline-first через Outbox + WorkManager — правильная архитектура, не переделывать.
- Room migrations прописаны вручную, без `fallbackToDestructiveMigration` — это спасает пользовательские данные.
- Composite indexes `(type)`, `(type,status)`, `(syncStatus)` — именно то, что нужно для `observeActive*`.
- Multi-source scanner (USB CDC, HID keyboard, Clipboard) + `ScanConsumer` интерфейс — даёт гибкость под разное железо.
- DataStore + миграция «plaintext → SHA-256» для manager-пароля — правильное направление (осталось добавить соль и KeyStore).
- Parallel product search (барcode/articul/char_articul) — экономит latency на сканировании.
- Audit trail (`DocumentAuditEntity`) — ключ к расследованию расхождений с 1С.
- Per-screen colour accent для типов документов — реально помогает на складе не перепутать раздел.
- Кеш Retrofit/OkHttp в `ApiFactory` по ключу настроек — избегает утечки file descriptors.
- Idempotent migrations 4→5 и 5→6 (с try/catch) — правильно учтено, что старые устройства могли пропустить миграции.

---

## 9. Итог

Это приложение в хорошей форме для pre-production, но **не готово к массовой раскатке на склад** из-за рисков 1С-интеграции (5.2, 5.4, 5.8), безопасности (1.1, 1.2, 1.7), и двух-трёх UX-багов, которые на потоке 500+ документов/день превратятся в ежедневные инциденты. План в §7 закрывает их по убыванию критичности — после Спринта 2 (4 недели) можно пилотировать на 2–3 устройствах, после Спринта 3 — на всём парке.

Главный приоритет: **идемпотентность + передача Ref'ов вместо имён + шифрование секретов**. Всё остальное переживаемо.
