import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

export const REPO_ROOT = path.resolve(__dirname, '..', '..');

/**
 * Loads key=value pairs from a .env file without modifying process.env or printing values.
 */
export function loadDotEnv(filePath = path.join(REPO_ROOT, '.env')) {
  const result = {};
  if (!fs.existsSync(filePath)) {
    return result;
  }
  const content = fs.readFileSync(filePath, 'utf8');
  for (const rawLine of content.split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line || line.startsWith('#')) {
      continue;
    }
    const eqIdx = line.indexOf('=');
    if (eqIdx <= 0) {
      continue;
    }
    const key = line.slice(0, eqIdx).trim();
    if (!/^[A-Za-z_][A-Za-z0-9_]*$/.test(key)) {
      continue;
    }
    let value = line.slice(eqIdx + 1).trim();
    if (
      value.length >= 2 &&
      ((value.startsWith('"') && value.endsWith('"')) ||
        (value.startsWith("'") && value.endsWith("'")))
    ) {
      value = value.slice(1, -1);
    }
    result[key] = value;
  }
  return result;
}

/**
 * Resolves a config value from process.env first, then parsed .env, then fallback.
 */
export function getEnv(dotEnv, key, fallback = '') {
  const fromProcess = process.env[key];
  if (fromProcess !== undefined && fromProcess !== '') {
    return fromProcess;
  }
  const fromFile = dotEnv[key];
  if (fromFile !== undefined && fromFile !== '') {
    return fromFile;
  }
  return fallback;
}

/**
 * Lightweight CLI flag parser supporting --flag value, --flag=value, and boolean --flag.
 */
export function parseArgs(argv = process.argv.slice(2)) {
  const args = {};
  for (let i = 0; i < argv.length; i++) {
    const token = argv[i];
    if (!token.startsWith('--')) {
      continue;
    }
    const stripped = token.slice(2);
    if (!stripped) {
      continue;
    }
    const eqIdx = stripped.indexOf('=');
    if (eqIdx >= 0) {
      const key = stripped.slice(0, eqIdx);
      args[key] = stripped.slice(eqIdx + 1);
      continue;
    }
    const next = argv[i + 1];
    if (next !== undefined && !next.startsWith('--')) {
      args[stripped] = next;
      i++;
    } else {
      args[stripped] = true;
    }
  }
  return args;
}

export function parsePositiveInt(value, fallback, flagName) {
  if (value === undefined || value === null || value === '') {
    return fallback;
  }
  const num = Number(value);
  if (!Number.isInteger(num) || num <= 0) {
    throw new Error(`Invalid --${flagName} value "${value}": must be a positive integer`);
  }
  return num;
}

export function parseNonNegativeInt(value, fallback, flagName) {
  if (value === undefined || value === null || value === '') {
    return fallback;
  }
  const num = Number(value);
  if (!Number.isInteger(num) || num < 0) {
    throw new Error(`Invalid --${flagName} value "${value}": must be a non-negative integer`);
  }
  return num;
}

export function percentile(sortedValues, p) {
  if (!sortedValues.length) {
    return 0;
  }
  const rank = Math.ceil((p / 100) * sortedValues.length) - 1;
  const idx = Math.max(0, Math.min(sortedValues.length - 1, rank));
  return sortedValues[idx];
}

export function summarizeLatencies(values) {
  if (!values.length) {
    return { count: 0, min: 0, median: 0, p95: 0, max: 0 };
  }
  const sorted = [...values].sort((a, b) => a - b);
  return {
    count: sorted.length,
    min: sorted[0],
    median: percentile(sorted, 50),
    p95: percentile(sorted, 95),
    max: sorted[sorted.length - 1],
  };
}

export function formatMs(ms) {
  return `${ms.toFixed(1)} ms`;
}

export function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

export function toWsBaseUrl(httpBaseUrl) {
  return httpBaseUrl
    .replace(/\/+$/, '')
    .replace(/^https:\/\//i, 'wss://')
    .replace(/^http:\/\//i, 'ws://');
}

export function printTable(title, rows) {
  const keyWidth = Math.max(12, ...rows.map(([k]) => String(k).length));
  const valWidth = Math.max(12, ...rows.map(([, v]) => String(v).length));
  const border = `+${'-'.repeat(keyWidth + 2)}+${'-'.repeat(valWidth + 2)}+`;
  console.log(`\n${title}`);
  console.log(border);
  for (const [k, v] of rows) {
    console.log(`| ${String(k).padEnd(keyWidth)} | ${String(v).padEnd(valWidth)} |`);
  }
  console.log(border);
}

export function assertNativeWebSocket() {
  if (typeof globalThis.WebSocket !== 'function') {
    throw new Error(
      `Global WebSocket is not available in Node ${process.version}. Please use Node.js 22+ (native WebSocket).`,
    );
  }
}

export async function fetchJson(url, options = {}) {
  const response = await fetch(url, options);
  const text = await response.text();
  let json = null;
  if (text) {
    try {
      json = JSON.parse(text);
    } catch {
      json = null;
    }
  }
  return { ok: response.ok, status: response.status, json, text, headers: response.headers };
}

export async function waitForHealth(baseUrl, timeoutMs = 60000, pollIntervalMs = 500) {
  const deadline = Date.now() + timeoutMs;
  let lastError = 'no response';
  while (Date.now() < deadline) {
    try {
      const res = await fetchJson(`${baseUrl}/api/health`);
      if (res.ok && res.json && res.json.status === 'ok') {
        return;
      }
      lastError = `HTTP ${res.status}`;
    } catch (err) {
      lastError = err instanceof Error ? err.message : String(err);
    }
    await sleep(pollIntervalMs);
  }
  throw new Error(`Timed out waiting for ${baseUrl}/api/health after ${timeoutMs}ms (last error: ${lastError})`);
}

export async function loginAdmin(baseUrl, email, password) {
  if (!email || !password) {
    throw new Error(
      'Admin credentials are required. Set ADMIN_EMAIL and ADMIN_PASSWORD (env or .env), or pass --admin-email / --admin-password / --token.',
    );
  }
  const res = await fetchJson(`${baseUrl}/api/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email, password }),
  });
  if (!res.ok || !res.json?.token) {
    throw new Error(`Admin login failed at ${baseUrl}/api/auth/login (HTTP ${res.status}): ${res.text}`);
  }
  if (res.json?.user?.role !== 'ADMIN') {
    throw new Error(`Configured account is not ADMIN (role=${res.json?.user?.role ?? 'unknown'}).`);
  }
  return res.json.token;
}
