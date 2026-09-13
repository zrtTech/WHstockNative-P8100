const fs   = require('fs');
const path = require('path');
const net  = require('net');
const crypto = require('crypto');
const express = require('express');
const cron    = require('node-cron');
const { getProduct, updateProductCache, addPendingChange, upsertProduct, getStats } = require('./db');
const { runSync, fetchAndCacheProduct } = require('./sync');
const { getIdempotent, rememberIdempotent } = require('./idempotency-store');
const { PORT, API_KEY, C1_BASE_URL, C1_USER, C1_PASS } = require('./middleware-config');

const app  = express();

// ── Настройки ──────────────────────────────────────────────────
const PRINTERS_PATH = path.join(__dirname, 'printers.json');
const TEMPLATES_DIR = path.join(__dirname, 'templates');

// Известные типы документов (для валидации)
const KNOWN_DOC_TYPES = new Set(['RECEIVE_STOCKIN', 'MOVE', 'WRITEOFF', 'PRICE']);
const priceBatchLocks = new Map();

function serializePriceBatch(type, data, fn) {
  if (type !== 'PRICE' || data.upsertDailyPriceDocument !== true) return fn();
  const batchKey = String(data.priceBatchKey || '').trim();
  if (!batchKey) return fn();
  const previous = priceBatchLocks.get(batchKey) || Promise.resolve();
  const run = previous.catch(() => {}).then(fn);
  const tracked = run.finally(() => {
    if (priceBatchLocks.get(batchKey) === tracked) {
      priceBatchLocks.delete(batchKey);
    }
  });
  priceBatchLocks.set(batchKey, tracked);
  return run;
}

// ── Middleware ─────────────────────────────────────────────────
app.use(express.json({ limit: '10mb' }));
app.use(express.static(__dirname));

// CORS — разрешаем планшетам в сети обращаться к серверу
app.use((req, res, next) => {
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Access-Control-Allow-Methods', 'GET,POST,OPTIONS');
  res.setHeader('Access-Control-Allow-Headers', 'Content-Type, x-api-key, Authorization, Idempotency-Key, X-Correlation-Id');
  if (req.method === 'OPTIONS') return res.sendStatus(200);
  next();
});

app.use((req, res, next) => {
  req.correlationId = req.headers['x-correlation-id'] || `${Date.now()}-${Math.random().toString(16).slice(2)}`;
  res.setHeader('X-Correlation-Id', req.correlationId);
  next();
});

// Логирование запросов
app.use((req, res, next) => {
  console.log(`[${new Date().toLocaleTimeString()}] ${req.method} ${req.path} corr=${req.correlationId}`);
  next();
});

// Проверка API-ключа (кроме /health)
app.use((req, res, next) => {
  if (req.path === '/health') return next();
  const key = req.headers['x-api-key'] || req.query.key;
  if (key !== API_KEY) {
    return res.status(401).json({ error: 'Неверный API-ключ' });
  }
  next();
});

// ══════════════════════════════════════════════════════════════
//  ВСПОМОГАТЕЛЬНЫЕ ФУНКЦИИ
// ══════════════════════════════════════════════════════════════

// Загрузить список принтеров из printers.json
function loadPrinters() {
  try { return JSON.parse(fs.readFileSync(PRINTERS_PATH, 'utf8')); }
  catch { return []; }
}

// Подставить переменные {{KEY}} в ZPL-шаблон
function applyTemplate(template, data) {
  return template.replace(/\{\{([A-Z0-9_]+)\}\}/g, (_, key) => String(data[key] ?? ''));
}

// Отправить ZPL на TCP-принтер (Zebra)
function sendToTcp(ip, port, zpl) {
  return new Promise((resolve, reject) => {
    const socket = net.createConnection({ host: ip, port: Number(port || 9100) }, () => {
      socket.write(zpl, 'utf8', () => { socket.end(); resolve(); });
    });
    socket.setTimeout(5000);
    socket.on('timeout', () => { socket.destroy(); reject(new Error(`Таймаут подключения к ${ip}:${port}`)); });
    socket.on('error', reject);
  });
}

// Отправить файл на Windows-принтер через команду print
function sendToWindowsPrinter(windowsPrinterName, filePath) {
  return new Promise((resolve, reject) => {
    const { exec } = require('child_process');
    const cmd = `print /D:"${windowsPrinterName}" "${filePath}"`;
    exec(cmd, (err) => {
      if (err) reject(err);
      else resolve();
    });
  });
}

function printSuccess({ req, res, status = 'QUEUED_OR_ACCEPTED', message, printer, jobId = '', details = {}, extra = {} }) {
  return res.json({
    ok: true,
    status,
    message,
    printer: printer?.name || printer || '',
    jobId,
    correlationId: req.correlationId,
    details,
    ...extra,
  });
}

function printError({ req, res, httpStatus = 500, code = 'PRINT_ERROR', message, source = 'MIDDLEWARE', details = '' }) {
  return res.status(httpStatus).json({
    ok: false,
    status: 'FAILED',
    message,
    error: {
      code,
      message,
      source,
      retryable: httpStatus >= 500,
      details,
      correlationId: req.correlationId,
    },
    correlationId: req.correlationId,
  });
}

function errorPayload({ code, message, source = 'MIDDLEWARE', retryable = false, details = '', correlationId }) {
  return {
    ok: false,
    error: {
      code,
      message,
      source,
      retryable,
      details,
      correlationId,
    },
    legacyError: message,
    correlationId,
  };
}

function sendError(res, status, args) {
  return res.status(status).json(errorPayload(args));
}

function replayIdempotent(res, key, cached, correlationId) {
  const body = {
    ok: cached.ok !== false,
    oneCRef: cached.oneCRef || null,
    queued: !!cached.queued,
    message: cached.message || 'deduped',
    error: cached.error || undefined,
    legacyError: cached.legacyError || undefined,
    correlationId,
    idempotencyKey: key,
  };
  return res.status(cached.httpStatus || 200).json(body);
}

// Запрос к 1С HTTP-сервису
async function fetch1C(urlPath, options = {}) {
  const { default: fetch } = await import('node-fetch');
  const auth = 'Basic ' + Buffer.from(`${C1_USER}:${C1_PASS}`).toString('base64');
  const res = await fetch(`${C1_BASE_URL}${urlPath}`, {
    ...options,
    headers: {
      'Content-Type': 'application/json',
      'Authorization': auth,
      ...(options.headers || {}),
    },
  });
  return res;
}

// ══════════════════════════════════════════════════════════════
//  ЭНДПОИНТЫ — ОСНОВНЫЕ
// ══════════════════════════════════════════════════════════════

// GET /health — проверка что сервер живой
app.get('/health', (req, res) => {
  res.json({ status: 'ok', time: new Date().toISOString() });
});

// GET /product?id=АРТИКУЛ — поиск товара
app.get('/product', async (req, res) => {
  const id = req.query.id;
  if (!id) return res.status(400).json({ error: 'Нужен параметр id' });

  let product = getProduct(id);
  if (!product) {
    product = await fetchAndCacheProduct(id);
    if (!product) return res.status(404).json({ error: 'Товар не найден' });
  }
  res.json(product);
});

// POST /update-product — менеджер изменил данные товара
app.post('/update-product', (req, res) => {
  const p = req.body;
  if (!p || !p.articul) return res.status(400).json({ error: 'Нужен articul' });
  const normalized = JSON.stringify(p, Object.keys(p).sort());
  const digest = crypto.createHash('sha1').update(normalized).digest('hex').slice(0, 16);
  const key = req.headers['idempotency-key'] || `update-product:${String(p.articul).trim().toLowerCase()}:${digest}`;
  updateProductCache(p);
  addPendingChange('update-product', p, key);
  console.log(`[queue] update-product: артикул ${p.articul}`);
  res.json({ ok: true, message: 'Сохранено. Будет отправлено в 1С при синхронизации.' });
});

// ──────────────────────────────────────────────────────────────
// POST /post-document — отправка документа в 1С УНФ
//
// Порядок работы:
//   1. Пытаемся сразу провести документ в 1С синхронно через
//      единый эндпоинт /hs/sklad/post-document (тот же что sync.js).
//   2. Если 1С ответила ok — возвращаем oneCRef (GUID документа).
//      Приложение сохраняет ref и показывает кнопку "Отменить в 1С".
//   3. Если 1С вернула ошибку — кладём в очередь для ночного синка,
//      возвращаем ошибку приложению.
//   4. Если 1С недоступна — кладём в очередь, возвращаем ok без ref.
//
// Ожидаемый ответ от 1С HTTP-сервиса /hs/sklad/post-document:
//   { "ok": true, "ref": "b0000000-0000-0000-0000-000000000001" }
// ──────────────────────────────────────────────────────────────
app.post('/post-document', async (req, res) => {
  const { type, data } = req.body;
  const key = req.headers['idempotency-key'] || `data-id:${data && data.id ? data.id : 'missing'}`;
  const correlationId = req.correlationId;
  const cached = getIdempotent(key);
  if (cached) {
    console.log(`[post-document] dedupe key=${key} doc=${data && data.id} corr=${correlationId}`);
    return replayIdempotent(res, key, cached, correlationId);
  }

  if (!type || !data) {
    const payload = errorPayload({
      code: 'BAD_REQUEST',
      message: 'Нужны поля type и data',
      source: 'VALIDATION',
      retryable: false,
      correlationId,
    });
    rememberIdempotent(key, { ...payload, httpStatus: 400 });
    return res.status(400).json(payload);
  }

  if (!KNOWN_DOC_TYPES.has(type)) {
    console.warn(`[post-document] Неизвестный тип: ${type} — кладём в очередь key=${key} corr=${correlationId}`);
    addPendingChange('document', req.body, key);
    const payload = {
      ok: true,
      queued: true,
      oneCRef: null,
      message: 'Неизвестный тип, поставлен в очередь.',
      correlationId,
    };
    rememberIdempotent(key, { ...payload, httpStatus: 200 });
    return res.json(payload);
  }

  if (type === 'PRICE' && data.upsertDailyPriceDocument === true && !String(data.priceBatchKey || '').trim()) {
    const payload = errorPayload({
      code: 'PRICE_BATCH_KEY_REQUIRED',
      message: 'Для дневного upsert PRICE нужен data.priceBatchKey',
      source: 'VALIDATION',
      retryable: false,
      correlationId,
    });
    rememberIdempotent(key, { ...payload, httpStatus: 400 });
    return res.status(400).json(payload);
  }

  if (type === 'PRICE' && data.upsertDailyPriceDocument === true) {
    console.log(`[post-document] daily PRICE upsert batch=${data.priceBatchKey} doc=${data.id} corr=${correlationId}`);
  }

  // Пробуем синхронно отправить в 1С — тот же эндпоинт что использует sync.js
  try {
    const r = await serializePriceBatch(type, data, () =>
      fetch1C('/hs/sklad/post-document', {
        method: 'POST',
        body: JSON.stringify({ type, data }),
      })
    );

    if (r.ok) {
      const result = await r.json().catch(() => ({}));
      // 1С должна вернуть { ok: true, ref: "guid..." }
      const oneCRef = result.ref || result.Ref || result.oneCRef || null;
      console.log(`[1C] document ${type} id=${data.id} OK, ref=${oneCRef} key=${key} corr=${correlationId}`);
      const payload = { ok: true, oneCRef, message: 'Документ проведён в 1С.', correlationId };
      rememberIdempotent(key, { ...payload, httpStatus: 200 });
      return res.json(payload);
    }

    // 1С вернула ошибку проведения (недостаток товара, ошибка данных и т.п.)
    const errText = await r.text().catch(() => '');
    console.error(`[1C] document ${type} ошибка ${r.status}: ${errText} key=${key} corr=${correlationId}`);
    addPendingChange('document', req.body, key); // кладём в очередь для ручного разбора
    const payload = errorPayload({
      code: `ONE_C_HTTP_${r.status}`,
      message: `1С: ${errText || r.status}`,
      source: 'ONE_C',
      retryable: r.status >= 500,
      details: errText,
      correlationId,
    });
    payload.queued = true;
    rememberIdempotent(key, { ...payload, httpStatus: r.status });
    return res.status(r.status).json(payload);

  } catch (e) {
    // 1С недоступна (выключена, нет сети) — тихо кладём в очередь
    console.warn(`[post-document] 1С недоступна (${e.message}), документ в очереди key=${key} corr=${correlationId}`);
    addPendingChange('document', req.body, key);
    const payload = {
      ok: true,
      queued: true,
      oneCRef: null,
      message: '1С недоступна. Документ отправится автоматически при синхронизации.',
      correlationId,
    };
    rememberIdempotent(key, { ...payload, httpStatus: 200 });
    return res.json(payload);
  }
});

// ──────────────────────────────────────────────────────────────
// POST /cancel-document — отмена проведения документа в 1С УНФ
//
// Тело запроса: { docId: "local-uuid", oneCRef: "1c-guid" }
// Ответ 1С должен быть: { "ok": true }
//
// В 1С HTTP-сервисе нужно реализовать в /hs/sklad/cancel-document:
//   Документ = ПолучитьОбъект(Ref)
//   Документ.ОтменитьПроведение()
// ──────────────────────────────────────────────────────────────
app.post('/cancel-document', async (req, res) => {
  const { docId, oneCRef } = req.body;
  const key = req.headers['idempotency-key'] || (oneCRef ? `cancel:${oneCRef}` : `cancel:${docId || 'missing'}`);
  const correlationId = req.correlationId;
  const cached = getIdempotent(key);
  if (cached) {
    console.log(`[cancel-document] dedupe key=${key} ref=${oneCRef} corr=${correlationId}`);
    return replayIdempotent(res, key, cached, correlationId);
  }
  if (!oneCRef) {
    const payload = errorPayload({
      code: 'BAD_REQUEST',
      message: 'Нужен oneCRef',
      source: 'VALIDATION',
      retryable: false,
      correlationId,
    });
    rememberIdempotent(key, { ...payload, httpStatus: 400 });
    return res.status(400).json(payload);
  }

  try {
    const r = await fetch1C('/hs/sklad/cancel-document', {
      method: 'POST',
      body: JSON.stringify({ ref: oneCRef, docId }),
    });

    if (r.ok) {
      console.log(`[1C] cancel document ref=${oneCRef} OK key=${key} corr=${correlationId}`);
      const payload = { ok: true, message: 'Проведение отменено в 1С.', correlationId };
      rememberIdempotent(key, { ...payload, httpStatus: 200 });
      return res.json(payload);
    }

    const errText = await r.text().catch(() => '');
    console.error(`[1C] cancel document ошибка ${r.status}: ${errText} key=${key} corr=${correlationId}`);
    const payload = errorPayload({
      code: `ONE_C_HTTP_${r.status}`,
      message: `1С вернула ${r.status}: ${errText}`,
      source: 'ONE_C',
      retryable: r.status >= 500,
      details: errText,
      correlationId,
    });
    rememberIdempotent(key, { ...payload, httpStatus: r.status });
    return res.status(r.status).json(payload);

  } catch (e) {
    console.error(`[cancel-document] Ошибка: ${e.message} key=${key} corr=${correlationId}`);
    const payload = errorPayload({
      code: 'MIDDLEWARE_EXCEPTION',
      message: e.message,
      source: 'MIDDLEWARE',
      retryable: true,
      details: e.stack || e.message,
      correlationId,
    });
    rememberIdempotent(key, { ...payload, httpStatus: 500 });
    return res.status(500).json(payload);
  }
});

// ──────────────────────────────────────────────────────────────
// GET /references — справочники 1С УНФ для настроек приложения
//
// Возвращает: организации, единицы измерения, виды цен, статьи списания, бренды,
// курс валюты учёта.
// Приложение автоматически подставляет первую организацию и ЕИ "м".
//
// В 1С HTTP-сервисе нужно реализовать GET /hs/sklad/references
// Ожидаемый ответ:
// {
//   "organizations": [{ "name": "ИП Иванов", "ref": "..." }],
//   "uoms":          [{ "name": "м", "ref": "..." }, { "name": "шт", "ref": "..." }],
//   "priceTypes":    [{ "name": "Розничная", "ref": "..." }],
//   "writeoffReasons": [{ "name": "Брак", "ref": "..." }],
//   "brands":        [{ "name": "Loro Piana", "ref": "..." }],
//   "rubPerAccountingUnit": 100.5,
//   "accountingCurrency": "UE"
// }
// ──────────────────────────────────────────────────────────────
app.get('/references', async (req, res) => {
  try {
    const r = await fetch1C('/hs/sklad/references');

    if (r.ok) {
      const data = await r.json();
      console.log(`[references] загружено из 1С: ${JSON.stringify(Object.keys(data))}`);
      return res.json(data);
    }

    // 1С не реализовала эндпоинт — возвращаем пустые массивы, не ошибку
    console.warn(`[references] 1С вернула ${r.status} — эндпоинт не реализован`);
    return res.json({
      organizations: [],
      uoms: [],
      priceTypes: [],
      writeoffReasons: [],
      brands: [],
      rubPerAccountingUnit: 0,
      accountingCurrency: '',
    });

  } catch (e) {
    console.error(`[references] Ошибка: ${e.message}`);
    // Не падаем — приложение продолжит работу с ручными настройками
    return res.json({
      organizations: [],
      uoms: [],
      priceTypes: [],
      writeoffReasons: [],
      brands: [],
      rubPerAccountingUnit: 0,
      accountingCurrency: '',
    });
  }
});

// POST /trigger-sync — ручной запуск синхронизации
app.post('/trigger-sync', async (req, res) => {
  const logs = [];
  try {
    const result = await runSync(msg => { logs.push(msg); console.log(msg); });
    res.json({ ok: true, ...result, logs });
  } catch (e) {
    res.status(500).json({ ok: false, error: e.message, logs });
  }
});

// GET /stats — статистика
app.get('/stats', (req, res) => {
  res.json(getStats());
});

// POST /cache-product — принудительно обновить один товар из 1С
app.post('/cache-product', async (req, res) => {
  const { articul } = req.body;
  if (!articul) return res.status(400).json({ error: 'Нужен articul' });
  const product = await fetchAndCacheProduct(articul);
  if (!product) return res.status(404).json({ error: 'Не удалось загрузить из 1С' });
  res.json({ ok: true, product });
});

// ══════════════════════════════════════════════════════════════
//  ЭНДПОИНТЫ — СКЛАДЫ И ЯЧЕЙКИ
// ══════════════════════════════════════════════════════════════

// GET /warehouses — список складов из 1С
app.get('/warehouses', async (req, res) => {
  try {
    const r = await fetch1C('/hs/sklad/warehouses');
    if (r.ok) {
      const data = await r.json();
      return res.json(data);
    }
    res.status(503).json({ error: `1С вернула HTTP ${r.status}` });
  } catch (e) {
    console.error('[warehouses] Ошибка:', e.message);
    res.status(503).json({ error: '1С недоступна' });
  }
});

// GET /cells — список ячеек из 1С
app.get('/cells', async (req, res) => {
  try {
    const warehouse = String(req.query.warehouse || '').trim();
    const query = warehouse ? `?warehouse=${encodeURIComponent(warehouse)}` : '';
    const r = await fetch1C(`/hs/sklad/cells${query}`);
    if (r.ok) {
      const data = await r.json();
      return res.json(data);
    }
    res.status(503).json({ error: `1С вернула HTTP ${r.status}` });
  } catch (e) {
    console.error('[cells] Ошибка:', e.message);
    res.status(503).json({ error: '1С недоступна' });
  }
});

// ══════════════════════════════════════════════════════════════
//  ЭНДПОИНТЫ — ПЕЧАТЬ
// ══════════════════════════════════════════════════════════════

// GET /printers — список принтеров
app.get('/printers', (req, res) => {
  res.json({ printers: loadPrinters() });
});

// POST /print-label — печать клиентской или складской этикетки (ZPL → Zebra TCP)
app.post('/print-label', async (req, res) => {
  try {
    const articul = String(req.body?.articul || '').trim();
    if (!articul) {
      return printError({
        req,
        res,
        httpStatus: 400,
        code: 'PRINT_ARTICUL_REQUIRED',
        message: 'Нужен articul',
      });
    }

    const labelType    = req.body.labelType === 'warehouse' ? 'warehouse' : 'client';
    const templateFile = path.join(TEMPLATES_DIR, `${labelType}-label.zpl`);

    if (!fs.existsSync(templateFile)) {
      return printError({
        req,
        res,
        httpStatus: 500,
        code: 'PRINT_TEMPLATE_NOT_FOUND',
        message: `Шаблон не найден: ${labelType}-label.zpl`,
      });
    }

    const tpl = fs.readFileSync(templateFile, 'utf8');
    const zpl = applyTemplate(tpl, {
      BRAND:        req.body.brand        || '',
      ARTICUL:      articul,
      COMPOSITION:  req.body.composition  || '',
      WIDTH:        req.body.width        || '',
      DENSITY:      req.body.density      || '',
      PRICE:        Number(req.body.priceRub || 0).toFixed(2),
      EAN13:        req.body.ean13        || articul,
      CHAR_NAME:    req.body.charName     || '',
      DATE:         new Date().toLocaleDateString('ru-RU'),
      STOCK_LINES:  Array.isArray(req.body.stockRows)
        ? req.body.stockRows.map(x => `${x.warehouse || ''} ${x.cell || ''} ${x.meters || ''}м`).join(' | ')
        : '',
      TOTAL_METERS: Array.isArray(req.body.stockRows)
        ? req.body.stockRows.reduce((s, x) => s + parseFloat(x.meters || 0), 0).toFixed(2) + ' м'
        : '',
      STOCK_LINE_1: Array.isArray(req.body.stockRows) && req.body.stockRows[0]
        ? `${req.body.stockRows[0].warehouse || ''} ${req.body.stockRows[0].cell || ''} ${req.body.stockRows[0].meters || ''}м`
        : '',
      STOCK_LINE_2: Array.isArray(req.body.stockRows) && req.body.stockRows[1]
        ? `${req.body.stockRows[1].warehouse || ''} ${req.body.stockRows[1].cell || ''} ${req.body.stockRows[1].meters || ''}м`
        : '',
      STOCK_LINE_3: Array.isArray(req.body.stockRows) && req.body.stockRows[2]
        ? `${req.body.stockRows[2].warehouse || ''} ${req.body.stockRows[2].cell || ''} ${req.body.stockRows[2].meters || ''}м`
        : '',
    });

    const printers = loadPrinters();
    const printer  = printers.find(p => p.name === req.body.printerName)
                  || printers.find(p => p.defaultFor === `${labelType}-label`);

    if (!printer) {
      return printError({
        req,
        res,
        httpStatus: 400,
        code: 'PRINT_PRINTER_NOT_FOUND',
        message: `Принтер не найден: ${req.body.printerName || labelType}`,
      });
    }

    if (printer.type === 'tcp') {
      await sendToTcp(printer.ip, printer.port || 9100, zpl);
      const message = `${labelType === 'warehouse' ? 'Складская этикетка' : 'Этикетка'}: данные отправлены на ${printer.name}`;
      console.log(`[print] ${labelType} → ${printer.ip}:${printer.port || 9100} ОК corr=${req.correlationId}`);
      return printSuccess({
        req,
        res,
        status: 'SENT_TO_SERVER',
        message,
        printer,
        details: { transport: 'tcp', ip: printer.ip, port: printer.port || 9100 },
        extra: { labelType },
      });
    }

    return printError({
      req,
      res,
      httpStatus: 400,
      code: 'PRINT_UNSUPPORTED_PRINTER_TYPE',
      message: 'Принтер типа windows не поддерживается для ZPL-этикеток',
      details: `printer=${printer.name}, type=${printer.type}`,
    });

  } catch (e) {
    console.error('[print-label] Ошибка:', e.message);
    return printError({ req, res, httpStatus: 500, message: e.message, details: e.stack || '' });
  }
});

// POST /print-hanger — хангер: 1С генерирует PDF, мы печатаем на Windows-принтер
app.post('/print-hanger', async (req, res) => {
  const { articul, uid, printerName } = req.body;
  if (!articul) {
    return printError({ req, res, httpStatus: 400, code: 'PRINT_ARTICUL_REQUIRED', message: 'Нужен articul' });
  }

  try {
    const r = await fetch1C(
      `/hs/sklad/hanger-pdf?articul=${encodeURIComponent(articul)}${uid ? '&uid=' + encodeURIComponent(uid) : ''}`,
      { headers: { 'Accept': 'application/pdf' } }
    );

    if (!r.ok) {
      const txt = await r.text().catch(() => '');
      return printError({
        req,
        res,
        httpStatus: r.status,
        code: 'PRINT_ONE_C_PDF_ERROR',
        source: 'ONE_C',
        message: `1С вернула ${r.status}: ${txt}`,
      });
    }

    const buf     = await r.buffer();
    const tmpFile = path.join(require('os').tmpdir(), `hanger_${articul}_${Date.now()}.pdf`);
    fs.writeFileSync(tmpFile, buf);

    const printers = loadPrinters();
    const printer  = printers.find(p => p.name === printerName)
                  || printers.find(p => p.defaultFor === 'hanger');

    if (!printer) {
      fs.unlinkSync(tmpFile);
      return printError({
        req,
        res,
        httpStatus: 400,
        code: 'PRINT_PRINTER_NOT_FOUND',
        message: 'Принтер хангера не настроен',
      });
    }

    if (printer.type === 'windows') {
      await sendToWindowsPrinter(printer.windowsName, tmpFile);
      console.log(`[print] hanger ${articul} → ${printer.windowsName} ОК corr=${req.correlationId}`);
    } else {
      fs.unlinkSync(tmpFile);
      return printError({
        req,
        res,
        httpStatus: 400,
        code: 'PRINT_UNSUPPORTED_PRINTER_TYPE',
        message: 'Хангер поддерживает только Windows-принтер',
        details: `printer=${printer.name}, type=${printer.type}`,
      });
    }

    setTimeout(() => { try { fs.unlinkSync(tmpFile); } catch {} }, 5000);
    printSuccess({
      req,
      res,
      status: 'QUEUED_OR_ACCEPTED',
      message: `Хангер передан в очередь ${printer.name}`,
      printer,
      details: { transport: 'windows-print', windowsName: printer.windowsName },
      extra: { articul },
    });

  } catch (e) {
    console.error('[print-hanger] Ошибка:', e.message);
    printError({ req, res, httpStatus: 500, message: e.message, details: e.stack || '' });
  }
});

// POST /print-a4 — печать листа А4 с 10 товарами (PDF из 1С → Windows-принтер)
app.post('/print-a4', async (req, res) => {
  const { articuls, printerName } = req.body;
  if (!Array.isArray(articuls) || !articuls.length) {
    return printError({ req, res, httpStatus: 400, code: 'PRINT_ARTICULS_REQUIRED', message: 'Нужен массив articuls' });
  }

  try {
    const r = await fetch1C('/hs/sklad/a4-pdf', {
      method: 'POST',
      body: JSON.stringify({ articuls: articuls.slice(0, 10) }),
      headers: { 'Accept': 'application/pdf' },
    });

    if (!r.ok) {
      const txt = await r.text().catch(() => '');
      return printError({
        req,
        res,
        httpStatus: r.status,
        code: 'PRINT_ONE_C_PDF_ERROR',
        source: 'ONE_C',
        message: `1С вернула ${r.status}: ${txt}`,
      });
    }

    const buf     = await r.buffer();
    const tmpFile = path.join(require('os').tmpdir(), `a4_${Date.now()}.pdf`);
    fs.writeFileSync(tmpFile, buf);

    const printers = loadPrinters();
    const printer  = printers.find(p => p.name === printerName)
                  || printers.find(p => p.defaultFor === 'a4');

    if (!printer) {
      fs.unlinkSync(tmpFile);
      return printError({
        req,
        res,
        httpStatus: 400,
        code: 'PRINT_PRINTER_NOT_FOUND',
        message: 'Принтер A4 не настроен',
      });
    }

    if (printer.type === 'tcp') {
      await sendToTcp(printer.ip, printer.port || 9100, buf.toString('binary'));
    } else if (printer.type === 'windows') {
      await sendToWindowsPrinter(printer.windowsName, tmpFile);
    } else {
      fs.unlinkSync(tmpFile);
      return printError({
        req,
        res,
        httpStatus: 400,
        code: 'PRINT_UNSUPPORTED_PRINTER_TYPE',
        message: 'Неподдерживаемый тип принтера A4',
        details: `printer=${printer.name}, type=${printer.type}`,
      });
    }

    console.log(`[print] a4 (${articuls.length} поз.) → ${printer.name} ОК corr=${req.correlationId}`);
    setTimeout(() => { try { fs.unlinkSync(tmpFile); } catch {} }, 5000);

    printSuccess({
      req,
      res,
      status: printer.type === 'tcp' ? 'SENT_TO_SERVER' : 'QUEUED_OR_ACCEPTED',
      message: printer.type === 'tcp'
        ? `A4: данные отправлены на ${printer.name}`
        : `A4 передан в очередь ${printer.name}`,
      printer,
      details: { transport: printer.type, windowsName: printer.windowsName || '', ip: printer.ip || '', port: printer.port || 9100 },
      extra: { count: articuls.length },
    });

  } catch (e) {
    console.error('[print-a4] Ошибка:', e.message);
    printError({ req, res, httpStatus: 500, message: e.message, details: e.stack || '' });
  }
});

// ══════════════════════════════════════════════════════════════
//  АВТОСИНХРОНИЗАЦИЯ
// ══════════════════════════════════════════════════════════════

// ── Запуск ────────────────────────────────────────────────────
if (require.main === module) {
  cron.schedule('*/15 * * * *', async () => {
    console.log('[cron] Краткая синхронизация очереди...');
    await runSync();
  }, { timezone: 'Europe/Moscow' });

  // Каждый день в 23:00 — сбрасываем накопившуюся очередь в 1С
  cron.schedule('0 23 * * *', async () => {
    console.log('[cron] Запуск ночной синхронизации...');
    await runSync();
  }, { timezone: 'Europe/Moscow' });

  app.listen(PORT, '0.0.0.0', () => {
    console.log(`
┌──────────────────────────────────────────────┐
│   Буферный сервер WHstock запущен            │
│   http://localhost:${PORT}                      │
│                                              │
│   Эндпоинты:                                 │
│   POST /post-document  → 1С синхронно        │
│   POST /cancel-document → отмена в 1С        │
│   GET  /references      → справочники 1С     │
│                                              │
│   Авто-синхронизация: каждые 15 мин + 23:00   │
└──────────────────────────────────────────────┘
`);
  });
}

module.exports = app;
