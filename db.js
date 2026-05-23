const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const DEFAULT_DB_FILE = path.join(__dirname, 'data', 'db.json');
const DB_FILE = process.env.WHSTOCK_DB_FILE || DEFAULT_DB_FILE;

function emptyState() {
  return {
    products: {},
    pendingChanges: [],
    nextChangeId: 1,
  };
}

function ensureDir() {
  fs.mkdirSync(path.dirname(DB_FILE), { recursive: true });
}

function readState() {
  try {
    return { ...emptyState(), ...JSON.parse(fs.readFileSync(DB_FILE, 'utf8')) };
  } catch (e) {
    if (e.code === 'ENOENT') return emptyState();
    throw e;
  }
}

function writeState(state) {
  ensureDir();
  const tmp = `${DB_FILE}.${process.pid}.tmp`;
  fs.writeFileSync(tmp, JSON.stringify(state, null, 2), 'utf8');
  fs.renameSync(tmp, DB_FILE);
}

function productKey(productOrId) {
  if (!productOrId) return '';
  if (typeof productOrId === 'string') return productOrId.trim().toLowerCase();
  return String(productOrId.articul || productOrId.id || productOrId.uid || '').trim().toLowerCase();
}

function generatedOperationId(type, payload) {
  const hash = crypto
    .createHash('sha256')
    .update(JSON.stringify(payload || {}))
    .digest('hex')
    .slice(0, 16);
  return `${type}:${Date.now()}:${hash}`;
}

function getProduct(id) {
  const state = readState();
  return state.products[productKey(id)] || null;
}

function upsertProduct(product) {
  const key = productKey(product);
  if (!key) return null;
  const state = readState();
  state.products[key] = { ...(state.products[key] || {}), ...product, updatedAt: Date.now() };
  writeState(state);
  return state.products[key];
}

function updateProductCache(product) {
  return upsertProduct(product);
}

function addPendingChange(type, payload, operationId) {
  const state = readState();
  const key = String(operationId || '').trim() || generatedOperationId(type, payload);
  const existing = state.pendingChanges.find((change) => change.operationId === key);
  if (existing) return existing;

  const change = {
    id: state.nextChangeId++,
    type,
    payload,
    operationId: key,
    status: 'pending',
    createdAt: Date.now(),
    updatedAt: Date.now(),
    error: null,
  };
  state.pendingChanges.push(change);
  writeState(state);
  return change;
}

function getPendingChanges() {
  const state = readState();
  return state.pendingChanges.filter((change) => change.status !== 'synced');
}

function updateChange(id, patch) {
  const state = readState();
  const index = state.pendingChanges.findIndex((change) => change.id === id);
  if (index === -1) return null;
  state.pendingChanges[index] = {
    ...state.pendingChanges[index],
    ...patch,
    updatedAt: Date.now(),
  };
  writeState(state);
  return state.pendingChanges[index];
}

function markSynced(id) {
  return updateChange(id, { status: 'synced', error: null, syncedAt: Date.now() });
}

function markError(id, error) {
  return updateChange(id, { status: 'error', error: String(error || 'unknown error') });
}

function resetErrors() {
  const state = readState();
  let changed = false;
  state.pendingChanges = state.pendingChanges.map((change) => {
    if (change.status !== 'error') return change;
    changed = true;
    return { ...change, status: 'pending', updatedAt: Date.now() };
  });
  if (changed) writeState(state);
}

function getStats() {
  const state = readState();
  const pending = state.pendingChanges.filter((change) => change.status === 'pending').length;
  const error = state.pendingChanges.filter((change) => change.status === 'error').length;
  const synced = state.pendingChanges.filter((change) => change.status === 'synced').length;
  return {
    products: Object.keys(state.products).length,
    pending,
    error,
    synced,
    totalChanges: state.pendingChanges.length,
  };
}

module.exports = {
  getProduct,
  updateProductCache,
  addPendingChange,
  upsertProduct,
  getStats,
  getPendingChanges,
  markSynced,
  markError,
  resetErrors,
};
