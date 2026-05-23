const fs = require('fs');
const path = require('path');

function loadDotEnv() {
  const envPath = path.join(__dirname, '.env');
  try {
    require('dotenv').config({ path: envPath });
    return;
  } catch (_) {
    // dotenv is optional for this small middleware; fallback keeps setup simple.
  }

  if (!fs.existsSync(envPath)) return;
  for (const line of fs.readFileSync(envPath, 'utf8').split(/\r?\n/)) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith('#')) continue;
    const eq = trimmed.indexOf('=');
    if (eq <= 0) continue;
    const key = trimmed.slice(0, eq).trim();
    let value = trimmed.slice(eq + 1).trim();
    if ((value.startsWith('"') && value.endsWith('"')) || (value.startsWith("'") && value.endsWith("'"))) {
      value = value.slice(1, -1);
    }
    if (!process.env[key]) process.env[key] = value;
  }
}

function requireEnv(name) {
  const value = process.env[name];
  if (!value || !value.trim()) {
    throw new Error(`[config] Missing ${name}. Create .env from .env.example and fill middleware credentials.`);
  }
  return value.trim();
}

loadDotEnv();

module.exports = {
  PORT: Number(process.env.PORT || 3000),
  API_KEY: requireEnv('API_KEY'),
  C1_BASE_URL: (process.env.C1_BASE_URL || 'http://localhost/unf').trim(),
  C1_USER: requireEnv('C1_USER'),
  C1_PASS: requireEnv('C1_PASS'),
};
