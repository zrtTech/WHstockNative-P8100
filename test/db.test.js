const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const test = require('node:test');

function loadFreshDb() {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'whstock-db-'));
  process.env.WHSTOCK_DB_FILE = path.join(tmpDir, 'db.json');
  delete require.cache[require.resolve('../db')];
  return require('../db');
}

test('addPendingChange deduplicates by operationId', () => {
  const db = loadFreshDb();

  const first = db.addPendingChange('document', { data: { id: 'doc-1' } }, 'edit-1:PRICE:0');
  const second = db.addPendingChange('document', { data: { id: 'doc-1' } }, 'edit-1:PRICE:0');
  const pending = db.getPendingChanges();

  assert.equal(first.id, second.id);
  assert.equal(pending.length, 1);
  assert.equal(pending[0].operationId, 'edit-1:PRICE:0');
});

test('markError entries are retried by resetErrors', () => {
  const db = loadFreshDb();

  const change = db.addPendingChange('update-product', { articul: 'LP001' }, 'update:LP001:1');
  db.markError(change.id, 'offline');
  assert.equal(db.getPendingChanges()[0].status, 'error');

  db.resetErrors();
  assert.equal(db.getPendingChanges()[0].status, 'pending');
});
