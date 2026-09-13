# Технический аудит качества кода WHstock Native

*Дата анализа: 4 июля 2026*
*Объект: `ru.whstock.app`, рабочая ветка WHstockNative (Kotlin, Android)*
*Тип: полный аудит качества кода и ресурсов — не безопасность/архитектура «с нуля» (та часть уже покрыта `ARCHITECTURE_REVIEW_2026-04-19.md`), а: (1) актуальность апрельских находок, (2) новые проблемы качества, (3) мёртвые/лишние элементы.*

> В проекте уже есть `ARCHITECTURE_REVIEW_2026-04-19.md` (безопасность/архитектура/1С-интеграция нативного приложения) и `FULL_SYSTEM_CODE_REVIEW.md` (относится к **старой web/PWA-версии**, `index.html` — не к нативному коду, для нативного приложения не релевантен). Этот отчёт обновляет апрельский обзор и добавляет пласт находок, которого там не было: мёртвый код, дублирование, неиспользуемые ресурсы.

---

## 1. Резюме

Кодовая база аккуратная для своего масштаба: offline-first outbox с идемпотентностью, типизированные DTO для payload (исправлено после апреля), Room-миграции покрыты интеграционными тестами, есть 12 unit- и 8 androidTest-тестов (апрельский обзор ошибочно утверждал полное отсутствие тестов — это уже не так). Но есть нерешённые системные проблемы: **God-классы продолжили расти** (MainActivity 720→1128 строк, ProductCardFragment →2075 строк), пароли всё ещё в открытом виде, диалоги всё ещё не DialogFragment. Плюс новый пласт находок: один реальный риск NPE рядом с недавно изменённым кодом, утечка диалогов, набор подтверждённых мёртвых ресурсов.

---

## 2. Статус находок апрельского обзора (было → стало)

| № | Пункт | Статус | Комментарий |
|---|---|---|---|
| 1.1 | Пароли/API-ключ в открытом DataStore | 🔴 АКТУАЛЬНО | `SettingsRepository.kt` — `serverPassword`, `apiKey`, `printNodeKey` без шифрования |
| 1.2 | Дефолтный пароль «1234» | 🔴 АКТУАЛЬНО | `SettingsRepository.kt:188` — фолбэк для новых установок, без принудительной смены |
| 1.3 | Нет идемпотентности POST | ✅ **ИСПРАВЛЕНО** | `idempotencyKey` добавлен в `OutboxEntity`, передаётся в API |
| 1.4 | Документы после 5 попыток не видны | 🟡 ЧАСТИЧНО | `observeAttentionOutbox` существует; в этой сессии добавлен видимый баннер в списке документов (см. `USABILITY_ANALYSIS_2026-07-04.md`) |
| 1.5 | Payload как `Map<String, Any?>` | ✅ **ИСПРАВЛЕНО** | Типизированные DTO (`DocumentPayload`, `DocumentItemPayload` и т.д.), `toPayload()` |
| 1.6 | `runBlocking` в `UncaughtExceptionHandler` | 🔴 АКТУАЛЬНО | `WarehouseApplication.kt:40` |
| 1.7 | `HttpLoggingInterceptor.BASIC` в release | 🔴 АКТУАЛЬНО | `ApiFactory.kt:41` — без проверки `BuildConfig.DEBUG` |
| 1.8 | ProGuard/R8 отключён | 🔴 АКТУАЛЬНО | `minifyEnabled=false` в debug **и** release, `proguard-rules.pro` — пустой шаблон |
| 2.1 | MainActivity — God activity | 🔴 **РЕГРЕСС** | Было 720 строк → сейчас **1128 строк** (+57%) |
| 2.2 | DI вручную, жадная инициализация | 🔴 АКТУАЛЬНО | `AppContainer.kt` — все репозитории создаются синхронно в конструкторе |
| 2.3 | UI-state размазан по StateFlow | 🔴 АКТУАЛЬНО | `KioskViewModel` — те же 3 раздельных `MutableStateFlow` (`loading`/`error`/`product`) |
| 2.4 | Наименования вместо Ref в payload | 🔴 АКТУАЛЬНО | `SyncRepository.kt` — склады/ячейки/валюты передаются строками |
| 2.5 | `/references` без ETag | 🟡 ЧАСТИЧНО | Частичная обработка 404, ETag/304 всё ещё нет |
| 2.6 | Отсутствуют тесты | 🟢 **УЖЕ НЕ ТАК** | 12 unit-тестов + 8 androidTest — апрельская оценка была неверной или тесты добавлены позже |
| 2.7 | `exportSchema=false` | ✅ **ИСПРАВЛЕНО** | `WarehouseDatabase.kt` — `exportSchema=true` |
| 2.8 | Sync-состояния не единый автомат | 🔴 АКТУАЛЬНО | `OutboxEntity` — 7+ независимых полей вместо sealed-состояния |
| 2.9 | `CoroutineScope` в AppContainer без lifecycle | 🔴 АКТУАЛЬНО | `containerScope` живёт весь процесс |
| 3.5 | Sync period = 15 минут | 🟡 ЧАСТИЧНО | Добавлен немедленный `OneTimeWork` триггер при закрытии документа, periodic 15 мин остался как fallback |
| 4.1 | Диалоги теряют state при повороте | 🔴 АКТУАЛЬНО | Ни один диалог не переведён в `DialogFragment` (см. §3, найдено ещё 2 таких диалога) |
| 4.2 | Ошибки только через Toast | 🔴 АКТУАЛЬНО | `Snackbar` не встречается ни в одном файле UI-слоя |

**Вывод:** 4 пункта исправлены/переоценены, 3 частично, 11 всё ещё актуальны, 1 — регресс (God-activity выросла, а не уменьшилась).

---

## 3. Новые находки

### 🔴 Критичные

**3.1. Риск NullPointerException в `ProductCardFragment.kt`**
`printClientLabel()`, `printHanger()`, `syncProduct()` и ещё 5+ мест запускают корутины через `lifecycleScope` (Fragment-scoped, не `viewLifecycleOwner.lifecycleScope`) и после suspend-вызова (сетевой запрос печати/синхронизации) обращаются к `binding.printLabelButton`/`binding.printHangerButton` **без проверки `_binding == null`**. Если пользователь закроет карточку товара во время печати или синхронизации (обычная ситуация на складе — быстрое переключение между товарами), продолжение корутины упадёт с NPE через `get() = _binding!!`. Это единственное найденное во всём UI-слое нарушение стандартного защитного паттерна `_binding == null` — во всех остальных проверенных файлах (`DocumentListFragment`, `AttentionFragment`, `KioskFragment`) паттерн соблюдён корректно.
**Рекомендация:** заменить `lifecycleScope` → `viewLifecycleOwner.lifecycleScope` в этих функциях, либо добавить `if (_binding == null) return@launch` после suspend-точки.

**3.2. Утечка диалогов в `DocumentListFragment.onDestroyView()`**
`createDocumentDialog` и `managerSearchDialog` сохраняются в полях класса, но `onDestroyView()` обнуляет только `_binding`, не вызывая `.dismiss()` для открытых диалогов. При быстрой навигации назад с открытым диалогом — риск `WindowLeaked`.
**Рекомендация:** в `onDestroyView()` добавить `createDocumentDialog?.dismiss(); managerSearchDialog?.dismiss()`.

**3.3. Нарушение Single Responsibility в ключевых репозиториях**
- `DocumentRepository.kt` (526 строк) — 5 обязанностей в одном классе: CRUD документов, управление outbox, аудит, синхронизация состояния, отмена в 1С.
- `SyncRepository.kt` (486 строк) — 4 обязанности: построение батчей, трансформация payload, мерж документов, генерация ключей идемпотентности.
Это затрудняет тестирование и повышает риск регрессий при любой правке.

**3.4. Пароли и дефолтный PIN «1234» — подтверждено актуальным** (см. §2, 1.1–1.2). Для склада с несколькими сотрудниками это означает, что любой человек с доступом к необновлённому киоску получает права менеджера.

### 🟡 Средние

**3.5. Дублирование обработки ошибок.** Паттерн `.onFailure { logRepository.log("X: ${it.message}") }` повторяется 10+ раз в `ReferenceRepository.kt`, `ProductRepository.kt`, `DocumentRepository.kt`, `SyncRepository.kt` без общей extension-функции.

**3.6. Дублирование Toast «Товар не найден».** Идентичный вызов `Toast.makeText(requireContext(), it.message ?: getString(R.string.error_product_not_found), Toast.LENGTH_LONG)` встречается как минимум в 4 местах: `DocumentListFragment.onScan`, `DocumentListFragment.showManagerProductSearchDialog`, `ProductCardFragment.searchAndShowNow`, `KioskFragment`.

**3.7. Room: отсутствует индекс на `OutboxEntity.docId`.** `outboxDao.getByDocId(docId)` — потенциальный full table scan при росте outbox; индексы сейчас есть только на `lastAttemptAt`, `attempts`, `lastErrorCode`.

**3.8. `Migrations.kt` (MIGRATION_4_5): `catch (_: Exception) {}`** вокруг `ALTER TABLE` проглатывает любые исключения — не различает «столбец уже существует» (ожидаемо) от disk-full/permission-denied (не ожидаемо, должно быть видно).

**3.9. Непоследовательность после правки этой сессии.** В `ProductCardFragment.kt` `.error` для полей диалога `editStockRow` теперь идёт через `TextInputLayout` (`cellInputLayout.error`, `metersInputLayout.error` — правка этапа 1, корректна), но соседний диалог `askMoveOrWriteoff` (строка ~1785) всё ещё использует голый `.error` на необёрнутом `AutoCompleteTextView` (`target_cell_input` без `TextInputLayout`). В одном файле теперь два разных паттерна показа ошибки поля. Также `metersInputLayout.error` не сбрасывается явно в успешном пути — сброс происходит только в ветке `isEffectivelyZero`, в остальных случаях полагается на побочный эффект автосброса Material-библиотеки, а не на явный код.
**Рекомендация:** обернуть `target_cell_input` в `TextInputLayout` аналогично, и добавить явный `metersInputLayout.error = null` в начале обработчика.

**3.10. Магические числа без констант.** `ApiFactory.kt` — таймауты `15, TimeUnit.SECONDS` повторяются 3 раза (connect/read/write) без именованных констант; `WarehouseApplication.kt` — `15, TimeUnit.MINUTES` для periodic sync без структуры конфигурации.

**3.11. Дублирование `dp()`-хелпера.** Одна и та же арифметика `px = dp * density` реализована отдельно в `ProductCardFragment.kt` и `MainActivity.kt`.

### 🟢 Мёртвые/неиспользуемые ресурсы (подтверждено точным поиском `@color/`, `@drawable/`, `@dimen/`, `R.color.`, `R.drawable.`, `R.dimen.` по всему `res/` и `java/` — не просто первичный черновик)

**Строки в `values/strings.xml` — подтверждённо не используются:**
`error_no_server`, `error_select_warehouse`, `btn_writeoff_all`, `dialog_delete_doc_title`, `success_label_sent`, `success_hanger_sent`.
(Проверены также `error_product_not_found` и `error_print_failed` — они **используются**, первоначальная кандидатура была ложным срабатыванием.)

**Цвета в `values/colors.xml` — подтверждённо не используются:**
`cream_bg_alt`, `kiosk_text_login`, `kiosk_stroke_soft`, `selected_surface`, `selected_text`.
(`on_primary_subtle` — **используется** в `activity_main.xml` и `dialog_login.xml`, ложное срабатывание в первичном черновике.)

**Drawable в `drawable/` — подтверждённо не используются:**
`bg_product_field_editable.xml`, `bg_scan_active_field.xml`, `bg_stock_row_selected.xml`, `ic_document_outline.xml`, `ic_warehouse_cart.xml`, `ic_warehouse_shop.xml`.
(`bg_editable_field.xml` и все три `bg_editor_mode_header_{edit,idle,new}.xml` — **используются** через `setBackgroundResource()` в `DocumentEditorFragment.kt` и напрямую в layout; это были ложные срабатывания.)

**Dimens в `values/dimens.xml` (секция «Legacy app-specific») — подтверждённо не используются:**
`product_name_text_size`, `price_text_size`, `scan_field_text_size`.

Итого подтверждено **20 неиспользуемых записей ресурсов** (6 строк + 5 цветов + 6 drawable + 3 dimens) — безопасны к удалению без визуальных последствий (после финальной проверки git blame на случай, если что-то держится для будущего использования).

**ProGuard/R8 отключён везде** (`minifyEnabled=false` в debug и release), `proguard-rules.pro` — пустой шаблон-заготовка. Для release-сборки, распространяемой на парк устройств, это увеличивает размер APK и упрощает декомпиляцию (что усугубляет риск 1.1/1.2 — пароли и структура API читаются без усилий).

---

## 4. Позитивные находки (важно не упустить)

- **Идемпотентность и типизация payload уже реализованы** — два самых серьёзных пункта апрельского обзора закрыты.
- **Тестовое покрытие есть и лучше, чем предполагалось:** 12 unit-тестов (`SyncPayloadMappingTest`, `SyncRepositoryFlushTest`, `PasswordHasher`-смежные, `BrandRulesTest` и др.) + 8 androidTest (4 теста миграций БД `Migration10To11`…`Migration14To15`, `DocumentRepositoryConcurrencyTest`, `AutoDocumentGeneratorIdempotencyTest`).
- **`BaseSettingsCategoryFragment.kt`** — единственный в UI-слое пример вынесения общей логики в базовый класс (общий `SettingsViewModel`, `setupExpander()`, `setTextIfChanged()`). Хороший образец для устранения дублирования из §3.6 (кандидат: `BaseListFragment` для `DocumentListFragment`/`AttentionFragment`, у которых почти идентичный скелет).
- **Мои правки этапа 1 из этой сессии** (баннер «Требуют внимания», индикатор загрузки, перенос `.error` на `TextInputLayout`) сами по себе корректны, защищены от null-краша (`_binding == null` проверки на месте) и не вносят новых утечек — реальная находка (3.1) обнаружена **рядом** с изменённым кодом, а не в самом diff'е.
- Room-миграции не используют `fallbackToDestructiveMigration`, покрыты явными тестами по каждому шагу — редкая дисциплина для проекта такого размера.
- `KioskFragment` — образцовый пример корректного `onDestroyView` (слушатель окна снимается корректно), нет утечек.

---

## 5. Приоритизированные рекомендации

**Немедленно (низкий риск, высокая польза):**
1. Исправить `lifecycleScope` → `viewLifecycleOwner.lifecycleScope` в `ProductCardFragment.kt` (3.1) — предотвращает реальные крэши в проде.
2. Закрывать диалоги в `DocumentListFragment.onDestroyView()` (3.2).
3. Удалить 20 подтверждённых мёртвых ресурсов (§3, зелёный блок).
4. `HttpLoggingInterceptor.Level = if (BuildConfig.DEBUG) BASIC else NONE` (1.7).

**Следующий спринт:**
5. Убрать дефолтный пароль «1234», ввести обязательную установку PIN при первом запуске (1.2).
6. Мигрировать `serverPassword`/`apiKey`/`printNodeKey` на `EncryptedSharedPreferences` (1.1).
7. Включить `minifyEnabled=true`/`shrinkResources=true` для release, наполнить `proguard-rules.pro`.
8. Унифицировать `.error`-паттерн в диалогах `ProductCardFragment.kt` (3.9).
9. Вынести общий `Result<T>.logOnFailure()` extension (3.5), общий helper для Toast «товар не найден» (3.6).

**Технический долг (без срочности, но накопительный эффект):**
10. Разбить `DocumentRepository.kt`/`SyncRepository.kt` по SRP (3.3).
11. Перевести диалоги (`showLoginDialog`, `showCreateDocumentDialog`, `showManagerProductSearchDialog`, `askMoveOrWriteoff`) в `DialogFragment` — переживают поворот экрана (4.1 из апрельского обзора, до сих пор не сделано).
12. Заменить Toast на Snackbar для ошибок, требующих внимания дольше 2 секунд (4.2).
13. Единый `sealed UiState` вместо раздельных StateFlow в `KioskViewModel` (2.3) и `ProductCardFragment.renderManagerState()` (вызывается из 6+ независимых подписок — кандидат на `combine()`).
14. `BaseListFragment` для устранения дублирования `DocumentListFragment`/`AttentionFragment`.

---

## 6. Топ-5 крупнейших файлов проекта (God-класс кандидаты)

| Файл | Строк | Слой |
|---|---|---|
| `ProductCardFragment.kt` | 2075 | UI |
| `DocumentEditorFragment.kt` | 2004 | UI |
| `MainActivity.kt` | 1128 | UI |
| `KioskFragment.kt` | 685 | UI |
| `DocumentRepository.kt` | 526 | Data |

Для сравнения — размер репозиториев data-слоя: `SyncRepository.kt` 486, `SettingsRepository.kt` 375, `Migrations.kt` 388, `ApiModels.kt` 251 строк. UI-слой явно опережает data-слой по концентрации ответственности в единичных файлах.

---

*Отчёт составлен на основе анализа исходного кода (data/domain/network/UI слои), сверки с `ARCHITECTURE_REVIEW_2026-04-19.md`, и точной верификации кандидатов на мёртвые ресурсы прямым поиском по всем ссылкам в `res/` и `java/` (не только по первичному черновому grep).*
