const { getPendingChanges, markSynced, markError, resetErrors, upsertProduct } = require('./db');

// Адрес 1С — публикация на IIS порт 80, путь /unf
const C1_BASE_URL = 'http://localhost/unf';
const C1_USER = 'Admin';             // логин 1С — замените на свой
const C1_PASS = 'Zakaz#38013759';   // пароль 1С — замените на свой

function authHeader() {
  return 'Basic ' + Buffer.from(`${C1_USER}:${C1_PASS}`).toString('base64');
}

async function fetch1C(path, options = {}) {
  const { default: fetch } = await import('node-fetch');
  const url = `${C1_BASE_URL}${path}`;
  const res = await fetch(url, {
    ...options,
    headers: {
      'Content-Type': 'application/json',
      'Authorization': authHeader(),
      ...(options.headers || {}),
    },
    timeout: 15000,
  });
  return res;
}

// Загрузить товар из 1С и положить в кэш
async function fetchAndCacheProduct(articul) {
  try {
    const res = await fetch1C(`/hs/sklad/product?id=${encodeURIComponent(articul)}`);
    if (res.ok) {
      const data = await res.json();
      upsertProduct(data);
      return data;
    }
  } catch (e) {
    console.error(`[sync] Не удалось загрузить товар ${articul}:`, e.message);
  }
  return null;
}

// ──────────────────────────────────────────────────────────────
// Отправить одно изменение в 1С.
//
// Возвращает объект { ok: true, oneCRef? } или бросает исключение.
//
// oneCRef — GUID документа в 1С, если 1С его вернула в ответе.
// Для update-product ref не нужен.
// ──────────────────────────────────────────────────────────────
async function sendChange(change) {
  const { type, payload } = change;

  if (type === 'update-product') {
    const res = await fetch1C('/hs/sklad/update-product', {
      method: 'POST',
      body: JSON.stringify(payload),
    });
    if (!res.ok) {
      const text = await res.text();
      throw new Error(`1С вернула ${res.status}: ${text}`);
    }
    return { ok: true };
  }

  if (type === 'document') {
    // payload = { type: "RECEIVE_STOCKIN"|"MOVE"|..., data: {...} }
    const res = await fetch1C('/hs/sklad/post-document', {
      method: 'POST',
      body: JSON.stringify(payload),
    });
    if (!res.ok) {
      const text = await res.text();
      throw new Error(`1С вернула ${res.status}: ${text}`);
    }
    // Пробуем забрать ref из тела ответа
    // Ожидаем от 1С: { "ok": true, "ref": "b0000000-..." }
    const result = await res.json().catch(() => ({}));
    const oneCRef = result.ref || result.Ref || result.oneCRef || null;
    return { ok: true, oneCRef };
  }

  throw new Error(`Неизвестный тип изменения: ${type}`);
}

// ──────────────────────────────────────────────────────────────
// Основная функция синхронизации.
//
// Обрабатывает все pending-изменения из очереди.
// Для каждого успешно отправленного документа логирует oneCRef.
//
// Важно: oneCRef из ночного синка не возвращается в приложение —
// приложение уже получило ответ раньше. Ref логируется для отладки.
// Для получения ref в реальном времени используйте синхронный путь
// через POST /post-document напрямую (server.js делает это автоматически
// когда 1С доступна).
// ──────────────────────────────────────────────────────────────
async function runSync(log) {
  log = log || console.log;
  log('[sync] Запуск синхронизации с 1С...');
  resetErrors(); // повторяем ошибочные
  const changes = getPendingChanges();
  if (!changes.length) {
    log('[sync] Нет изменений для отправки');
    return { sent: 0, errors: 0 };
  }
  log(`[sync] Найдено изменений: ${changes.length}`);
  let sent = 0, errors = 0;
  for (const change of changes) {
    try {
      const result = await sendChange(change);
      markSynced(change.id);
      sent++;
      if (result.oneCRef) {
        log(`[sync] OK: #${change.id} (${change.type}) → 1С ref=${result.oneCRef}`);
      } else {
        log(`[sync] OK: #${change.id} (${change.type})`);
      }
    } catch (e) {
      markError(change.id, e.message);
      errors++;
      log(`[sync] ОШИБКА: #${change.id} — ${e.message}`);
    }
  }
  log(`[sync] Готово. Отправлено: ${sent}, ошибок: ${errors}`);
  return { sent, errors };
}

module.exports = { runSync, fetchAndCacheProduct };
