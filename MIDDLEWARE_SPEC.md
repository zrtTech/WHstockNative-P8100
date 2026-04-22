# Middleware Spec — WHstock ↔ 1С УНФ

Версия: **1.1** (Idempotency-Key, типизированный payload, attention-flow)
Дата: 2026-04-22
Аудитория: команда middleware (Node.js/server.js) + команда 1С УНФ (HTTP-сервисы)

Этот документ — контракт между Android-приложением и middleware-сервером.
Изменения в этом контракте требуют синхронной ревизии и средствами Android,
и средствами middleware. Версия `Idempotency-Key` (1.1) — обязательная, без её
поддержки middleware будет порождать дубли документов в 1С при потере связи
после успешной проводки.

---

## 1. Транспорт и аутентификация

| Параметр | Значение |
|---|---|
| Протокол | HTTP/1.1, JSON-тело |
| Базовый URL | задаётся в настройках клиента (`AppSettings.serverUrl`) |
| Заголовок аутентификации | `x-api-key: <API_KEY>` (общий ключ устройство ↔ middleware) |
| Кодировка | UTF-8 |
| Content-Type | `application/json; charset=utf-8` |
| Таймауты со стороны клиента | OkHttp default (10s connect / 10s read / 10s write) |

`/health` — единственный эндпоинт без проверки `x-api-key`.

---

## 2. Idempotency-Key — новый обязательный контракт

### 2.1 Зачем

Если связь обрывается **после** того, как 1С успешно провела документ, но **до**
того, как Android получил ответ HTTP 200 — клиент повторит POST. Без идемпотентного
дедупа это создаёт дубль документа в 1С УНФ. Это уже происходило в проде: проверьте
`outbox.lastError = "HTTP 504"` на устройствах при стабильной сети.

### 2.2 Как клиент формирует ключ

Ключ генерируется **один раз** в момент постановки документа в outbox
(`DocumentRepository.closeAndQueueSync` / `queueSync`) и сохраняется в
колонке `outbox.idempotencyKey`. Формат:

```
<docId>:<UUID-v4>
```

Пример: `a3b1c2d4-...:5f9b6c10-...`.

При каждом ретрае (включая ручной retry с экрана «Требуют внимания») клиент
**не меняет** ключ — это обеспечивает дедуп.

### 2.3 Контракт middleware (обязательно)

Для эндпоинтов `POST /post-document` и `POST /cancel-document`:

1. Клиент передаёт заголовок `Idempotency-Key: <строка>`.
2. Middleware ведёт хранилище `Map<idempotencyKey → { oneCRef, status, createdAt }>`,
   время жизни записи — **минимум 30 дней** (рекомендация: 90 дней).
3. **Первый POST** с новым ключом:
   - middleware вызывает 1С `/hs/sklad/post-document`;
   - при успехе сохраняет `key → oneCRef` и возвращает `200 OK { ok: true, oneCRef }`;
   - при ошибке 1С возвращает соответствующий HTTP-код, **запись в map НЕ создаётся**
     (клиент должен иметь возможность ретрая).
4. **Повторный POST** с тем же ключом:
   - middleware **НЕ обращается** к 1С;
   - возвращает `200 OK { ok: true, oneCRef: <сохранённый>, message: "deduped" }`.
5. Если ключ отсутствует (legacy-клиент v1.0):
   - middleware дедуплицирует по `data.id` (UUID документа) — это безопасный
     fallback на время раскатки клиента 1.1.

### 2.4 Минимальная реализация (Node.js)

```js
const idempotencyStore = new Map(); // ключ → { oneCRef, ts }
const IDEMPOTENCY_TTL_MS = 30 * 24 * 60 * 60 * 1000;

function getIdempotent(key) {
  const v = idempotencyStore.get(key);
  if (!v) return null;
  if (Date.now() - v.ts > IDEMPOTENCY_TTL_MS) {
    idempotencyStore.delete(key);
    return null;
  }
  return v;
}

function rememberIdempotent(key, oneCRef) {
  idempotencyStore.set(key, { oneCRef, ts: Date.now() });
}

app.post('/post-document', async (req, res) => {
  const key = req.headers['idempotency-key'] || `data-id:${req.body.data?.id}`;
  const cached = getIdempotent(key);
  if (cached) {
    return res.json({ ok: true, oneCRef: cached.oneCRef, message: 'deduped' });
  }
  // … existing 1С proving logic …
  if (oneCRef) rememberIdempotent(key, oneCRef);
  return res.json({ ok: true, oneCRef });
});
```

> **Важно**: для production-надёжности заменить in-memory `Map` на SQLite/файловое
> хранилище — иначе перезагрузка middleware теряет дедуп-таблицу и старые
> повторы могут снова улететь в 1С.

---

## 3. Endpoints

### 3.1 `GET /health`

Без аутентификации. Используется для пинга из настроек.

**Ответ**: `200 { "status": "ok", "time": "<ISO 8601>" }`

### 3.2 `GET /product?id=<articul-or-uid>&type=<articul|uid|ean13>`

Поиск товара. Параметр `type` подсказывает middleware, как именно искать; если опущен —
middleware пробует articul, затем uid, затем ean13.

**Ответ**: `ProductDto` (см. `app/src/main/java/ru/whstock/app/data/api/ApiModels.kt`).

### 3.3 `POST /update-product`

Обновление данных номенклатуры (имя для печати, цена, фото, свойства).

**Тело**: `UpdateProductRequest`. **Не передаются** остатки и количество — они изменяются
исключительно через документы (см. секцию 4).

**Ответ**: `200 { ok, message }` или `5xx { error }`.

### 3.4 `POST /post-document` ⚠ Idempotency-Key

Проводка документа в 1С УНФ.

**Заголовки**:

| Заголовок | Тип | Обязателен | Описание |
|---|---|---|---|
| `x-api-key` | string | да | Общий ключ |
| `Idempotency-Key` | string | да (1.1+) | См. секцию 2 |
| `Content-Type` | `application/json` | да | |

**Тело**: `PostDocumentRequest`.

```json
{
  "type": "RECEIVE_STOCKIN",   // см. таблицу типов в секции 5
  "data": { /* DocumentPayload */ }
}
```

`DocumentPayload` (поля с `null`-значением Gson опускает; middleware должен это учитывать):

```json
{
  "id":            "uuid",                       // локальный UUID документа (для логов 1С)
  "name":          "Приёмка 22.04.2026",
  "status":        "closed",                     // active|closed
  "createdAt":     "2026-04-22T10:15:00.000Z",
  "syncStatus":    "pending",                    // none|pending|sent|error — справочно
  "items":         [ /* DocumentItemPayload[] */ ],

  "organization":   "ООО «Текстиль»",            // имя или GUID; middleware резолвит
  "writeoffReason": "Брак",                      // только для type=WRITEOFF
  "priceType":      "Оптовая",                   // только для type=PRICE
  "currency":       "UE",                        // только для type=PRICE
  "closedAt":       "2026-04-22T10:14:55.000Z",  // null если документ ещё активен
  "docWarehouse":   "Основной",                  // имя склада для всего документа
  "sentAt":         null,
  "notes":          "срочно",                    // или null
  "responsible":    "Иванов И.И."                // или null
}
```

`DocumentItemPayload` — имена полей сжаты ради трафика (тысячи строк за смену):

```json
{
  "id":         "uuid",
  "art":        "A-1024",
  "ts":         "2026-04-22T10:14:32.123Z",
  "uid":        "guid-1С-номенклатуры",          // если известен — приоритет над art
  "charUid":    "guid-1С-характеристики",        // если есть характеристика
  "charName":   "Синий 150г",                    // имя характеристики
  "namePrint":  "Велюр 150г 1.5м",
  "fullName":   "Велюр гладкокрашеный 150г/м²",
  "w":          "1.5",                           // ширина (width)
  "dens":       "150",                           // плотность
  "brand":      "Чайковский",
  "comp":       "PE 100%",                       // состав
  "images":     ["uuid1.jpg", "uuid2.jpg"],      // null если пусто
  "cuts":       [ /* ReceiveCutPayload[] */ ],   // только для RECEIVE_STOCKIN; null иначе
  "fromWh":     "Склад A",                       // MOVE: откуда; null для других типов
  "fromCell":   "A1",
  "toWh":       "Склад B",                       // MOVE: куда
  "toCell":     "B3",
  "wh":         "Склад A",                       // RECEIVE/STOCKIN/WRITEOFF: склад строки
  "cell":       "A1",
  "m":          "12.50",                         // метраж, формат "%.2f"; null если =0
  "uom":        "м",                             // ЕИ; передаётся только вместе с m
  "p":          "350.00",                        // цена (для PRICE: новая)
  "oldP":       "300.00",                        // старая цена (для PRICE)
  "priceRub":   "1750.00",                       // только PRICE: снимок цены в рублях
  "priceRubOld":"1500.00",
  "rate":       "100.00",                        // только PRICE: курс UE→RUB на момент сохранения
  "currency":   "UE"                             // только PRICE: валюта строки
}
```

`ReceiveCutPayload` (один отрез ткани при приёмке):

```json
{ "wh": "Склад A", "m": 12.5, "c": "A1" }
```

**Ответы**:

| HTTP | Тело | Семантика |
|---|---|---|
| 200 | `{ ok: true, oneCRef: "<guid>" }` | Проведено в 1С, GUID получен |
| 200 | `{ ok: true, oneCRef: "<guid>", message: "deduped" }` | Повтор по Idempotency-Key |
| 200 | `{ ok: true, queued: true, message: "1С недоступна" }` | Записано в очередь middleware (без oneCRef) |
| 4xx | `{ ok: false, error: "<text>" }` | Ошибка валидации/маппинга |
| 5xx | `{ ok: false, error: "<text>" }` | Ошибка 1С/middleware |

> Клиент трактует **любой не-2xx** как `SyncState.ERROR` и инкрементит `attempts`.
> При `attempts >= MAX_SYNC_ATTEMPTS` (5) документ попадает на экран «Требуют
> внимания», менеджер сбрасывает счётчик кнопкой → ключ идемпотентности сохраняется,
> middleware вернёт сохранённый `oneCRef` если документ уже проведён.

### 3.5 `POST /cancel-document` ⚠ Idempotency-Key

Отмена проведения документа в 1С УНФ.

**Заголовки**: `x-api-key`, `Idempotency-Key` (формат `cancel:<oneCRef>`), `Content-Type`.

**Тело**: `CancelDocumentRequest`:

```json
{ "docId": "<local-uuid>", "oneCRef": "<1c-guid>" }
```

**Ответы**: те же коды, что у /post-document. Повторный запрос с тем же ключом
на уже отменённом документе **должен** вернуть `200 OK`.

### 3.6 `GET /trigger-sync`

Запускает синхронизацию очереди middleware → 1С (для документов, которые middleware
не смог провести синхронно). Используется кнопкой «Отправить очередь» в overflow-меню.

**Ответ**: `TriggerSyncResponse { ok, sent, errors, logs }`.

### 3.7 `GET /stats`

`StatsResponse { total, pending, synced, errors, products }`.

### 3.8 `GET /references` ⚠ ETag (рекомендуется)

Справочники 1С УНФ для настроек: организации, ЕИ, виды цен, статьи списания.

**Текущий ответ**:

```json
{
  "organizations":   [{ "name": "ИП Иванов", "guid": "...", "code": "" }],
  "unitsOfMeasure":  [{ "name": "м", "guid": "...", "code": "" }],
  "priceTypes":      [{ "name": "Розничная", "guid": "...", "code": "" }],
  "writeoffReasons": [{ "name": "Брак", "guid": "...", "code": "" }]
}
```

**Рекомендация (1.2)**: middleware кеширует ответ от 1С на 5 минут, отдаёт `ETag`
+ `Cache-Control: max-age=300`. Клиент шлёт `If-None-Match` — middleware отвечает
`304 Not Modified` без тела. Снимает нагрузку на 1С при частых заходах в настройки.

### 3.9 `GET /warehouses` и `GET /cells` ⚠ Расширенный формат

**Текущий формат**: `List<String>` (имена). На клиенте поэтому невозможно
надёжно резолвить `Склад.Ref` без дополнительного запроса.

**Целевой формат (1.1+)** — массив объектов:

```json
[ { "ref": "<guid>", "name": "Склад A" }, ... ]
```

Клиент должен поддерживать **оба** формата (полиморфный парсинг) на время
переходного периода.

### 3.10 `GET /printers` и `POST /print-*`

Без изменений. Используются для ZPL/A4-печати через middleware-проксирование.
Перечень: `/printers`, `/print-label`, `/print-hanger`, `/print-a4`.

---

## 4. Принципы маппинга остатков

**Остатки на складах изменяются ИСКЛЮЧИТЕЛЬНО через документы**:
RECEIVE_STOCKIN / STOCKIN (+), WRITEOFF (−), MOVE (−из / +в).

`POST /update-product` НЕ меняет остатки. Если middleware начнёт изменять
остатки и здесь — возникнет двойной учёт. Это намеренно вырезано из
`UpdateProductRequest` (поля `stockRows` и `qty` удалены, см. ApiModels.kt).

---

## 5. Маппинг `type` → объект 1С УНФ

| `type` (serverType) | Объект в 1С УНФ | Примечание |
|---|---|---|
| `RECEIVE_STOCKIN` | `Документ.ОприходованиеТоваров` | Приёмка ткани с отрезами и фото. Поставщик не нужен. |
| `STOCKIN` | `Документ.ОприходованиеТоваров` | Простое оприходование (одна строка, без отрезов). |
| `MOVE` | `Документ.ПеремещениеТоваров` | `fromWh → toWh`, ячейки если включены. |
| `WRITEOFF` | `Документ.СписаниеТоваров` | Обязательно `writeoffReason` → СтатьяСписания. |
| `PRICE` | `Документ.УстановкаЦенНоменклатуры` | Обязательно `priceType` → ВидЦены. Цены в `currency` (UE по умолчанию). |

### 5.1 Резолвинг справочных полей

Middleware (или /hs/sklad/post-document на стороне 1С) должен резолвить
**по имени или GUID**:

| Поле payload | → Объект 1С |
|---|---|
| `organization` | Справочник.Организации |
| `writeoffReason` | Справочник.СтатьиЗатрат (или специфичный для конфига справочник) |
| `priceType` | Справочник.ВидыЦен |
| `currency` | Справочник.Валюты (по коду или GUID) |
| `docWarehouse`, `wh`, `fromWh`, `toWh` | Справочник.Склады |
| `cell`, `fromCell`, `toCell` | Справочник.ЯчейкиСклада (если используются) |
| `art` | Справочник.Номенклатура.Артикул |
| `uid` | Справочник.Номенклатура.Ref (приоритет над `art`) |
| `charUid` | Справочник.ХарактеристикиНоменклатуры.Ref |
| `uom` | Справочник.КлассификаторЕдиницИзмерения / Справочник.УпаковкиЕдиницыИзмерения |

Если резолвинг не удался — вернуть `400 { error: "Не найден склад «<name>»" }`.
Клиент отобразит ошибку в экране «Требуют внимания» — менеджер дополнит
справочники в 1С и нажмёт retry.

### 5.2 Курс и валюта для PRICE

Документ `УстановкаЦенНоменклатуры` в УНФ обычно ведётся в одной валюте.
Клиент фиксирует **снимок** валюты, курса и рублёвой суммы в момент сохранения
строки (поля `priceDocCurrency`, `priceFxRate`, `priceRubSnapshot`,
`priceUeSnapshot`). Middleware должен:

1. Создать документ с валютой = `data.currency` (или валюты строк, если различаются —
   разделить на несколько документов 1С).
2. В строку записать `Цена = p`, `СтараяЦена = oldP`. Курс/рублёвая сумма
   передаются справочно для аудита (можно сохранить в комментарии или
   доп. реквизит).

---

## 6. Контракт ошибок

Клиент классифицирует ответы:

| HTTP | Семантика для клиента |
|---|---|
| `2xx` без `oneCRef` | Документ принят, но Ref не получен. `SyncState=SENT`, кнопка отмены недоступна. |
| `2xx` с `oneCRef` | Полный успех. Документ можно отменять через `/cancel-document`. |
| `4xx` | Ошибка данных. `SyncState=ERROR`, `lastError="HTTP <code>"`. Ретрай не поможет — нужен ручной разбор. |
| `5xx` | Серверная ошибка. То же `SyncState=ERROR`. WorkManager повторит, до `MAX_SYNC_ATTEMPTS=5`. |
| Сетевой сбой / timeout | `SyncState=ERROR`, `lastError="Нет связи"`. Тот же лимит ретраев. |

После лимита документ → экран «Требуют внимания». Сброс счётчика менеджером
вернёт документ в очередь, **сохранив** `idempotencyKey`.

---

## 7. Совместимость с предыдущей версией клиента (v1.0)

- v1.0 не передаёт `Idempotency-Key`. Middleware **должен** дедуплицировать по
  `data.id` для таких клиентов — иначе при апгрейде клиента до 1.1 в течение
  переходного периода (когда часть устройств ещё на 1.0) дубли не будут защищены.
- v1.0 ожидает `warehouses`/`cells` как `List<String>`. v1.1+ парсит оба формата.
  Можно безопасно мигрировать middleware на расширенный формат.
- v1.0 шлёт `data` как свободный JSON-объект. v1.1 шлёт его же, но через
  типизированный `DocumentPayload`. **Поля и их имена не изменились** — миграция
  не требуется.

---

## 8. Чеклист для команды middleware

- [ ] Реализовать `Idempotency-Key` для `/post-document` и `/cancel-document`
      (in-memory Map → SQLite/файл с TTL ≥ 30 дней).
- [ ] Fallback: если ключа нет — дедуп по `data.id`.
- [ ] Расширить `/warehouses` и `/cells` до `[{ ref, name }]` (с сохранением
      обратной совместимости — клиент 1.0 нужен на полевых устройствах).
- [ ] (Опц.) ETag/`Cache-Control: max-age=300` для `/references`.
- [ ] Логировать `Idempotency-Key` рядом с `data.id` для трассировки.
- [ ] Документировать запрос/ответ `/hs/sklad/post-document` в 1С — middleware
      проксирует туда `{ type, data }` 1:1; формат ответа `{ ok, ref }`.
- [ ] Smoke-тест: повторить один и тот же POST 3 раза с одним
      `Idempotency-Key` — в 1С должен появиться **один** документ.

## 9. Чеклист для команды 1С

- [ ] HTTP-сервис `/hs/sklad/post-document` корректно проводит документы
      всех 5 типов (см. таблицу 5).
- [ ] Все справочные поля резолвятся **по имени** (не только по GUID), так как
      менеджер вводит их строками в настройках Android-клиента.
- [ ] HTTP-сервис `/hs/sklad/cancel-document` вызывает
      `Документ.ОтменитьПроведение()` по `Ref`. Повторный вызов на уже
      отменённом — возвращает 200 OK (idempotent).
- [ ] HTTP-сервис `/hs/sklad/references` возвращает справочники в формате
      из секции 3.8.
- [ ] (Опц.) HTTP-сервис `/hs/sklad/warehouses` и `/hs/sklad/cells` отдают
      `[{ ref, name }]`.

---

## 10. Открытые вопросы (требуют решения совместно)

1. **Аутентификация в 1С HTTP-сервисах** — сейчас `C1_USER`/`C1_PASS` зашиты в
   server.js. Перевести на токен / отдельную учётку с минимальными правами.
2. **Хранилище идемпотентности** — Map в памяти теряется при рестарте middleware;
   вариант: SQLite файл рядом с server.js.
3. **Объёмные фото** — сейчас передаются в `images` как имена файлов; должны
   ли они также синхронизироваться отдельным эндпоинтом или включаться в payload
   как base64? Уточнить у бизнеса.
4. **Множественные валюты в одном PRICE-документе** — один документ
   `УстановкаЦенНоменклатуры` в УНФ обычно одна валюта. Поведение middleware
   при разных `priceDocCurrency` в строках — split на несколько документов или
   ошибка валидации? Сейчас клиент берёт валюту из первой строки.
5. **Ячейки склада** — используются ли в 1С УНФ конфигурации заказчика
   (`Справочник.ЯчейкиСклада`)? Если нет — игнорировать `cell`-поля.
