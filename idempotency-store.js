const fs = require('fs');
const path = require('path');

const STORE_PATH = path.join(__dirname, 'idempotency-store.json');
const TTL_MS = 30 * 24 * 3600 * 1000;

function readStore() {
  try {
    return JSON.parse(fs.readFileSync(STORE_PATH, 'utf8'));
  } catch {
    return {};
  }
}

function writeStore(store) {
  fs.writeFileSync(STORE_PATH, JSON.stringify(store, null, 2), 'utf8');
}

function prune(store) {
  const now = Date.now();
  for (const [key, value] of Object.entries(store)) {
    if (!value || now - Number(value.ts || 0) > TTL_MS) delete store[key];
  }
}

function getIdempotent(key) {
  if (!key) return null;
  const store = readStore();
  prune(store);
  const value = store[key] || null;
  if (value) writeStore(store);
  return value;
}

function rememberIdempotent(key, value) {
  if (!key) return;
  const store = readStore();
  prune(store);
  store[key] = {
    ...value,
    ts: Date.now(),
  };
  writeStore(store);
}

module.exports = {
  getIdempotent,
  rememberIdempotent,
};
