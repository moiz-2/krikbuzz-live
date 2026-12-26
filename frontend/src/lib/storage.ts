import type { AuthResponse, LocalPredictionRecord } from '../types/api';

const AUTH_STORAGE_KEY = 'krikbuzz.auth.v1';
const PREDICTIONS_PREFIX = 'krikbuzz.predictions.v1';

function getStorage(): Storage | null {
  try {
    if (typeof window === 'undefined' || !window.localStorage) {
      return null;
    }
    return window.localStorage;
  } catch {
    return null;
  }
}

export function decodeJwtExpiryMs(token: string): number | null {
  try {
    const parts = token.split('.');
    if (parts.length !== 3) {
      return null;
    }
    const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/');
    const padded = base64.padEnd(base64.length + ((4 - (base64.length % 4)) % 4), '=');
    const decoded = atob(padded);
    const payload = JSON.parse(decoded) as { exp?: unknown };
    if (typeof payload.exp === 'number' && Number.isFinite(payload.exp)) {
      return payload.exp * 1000;
    }
    return null;
  } catch {
    return null;
  }
}

export function isJwtExpired(token: string, nowMs: number = Date.now()): boolean {
  const expMs = decodeJwtExpiryMs(token);
  if (expMs === null) {
    return false;
  }
  return expMs <= nowMs;
}

export function loadStoredAuth(): AuthResponse | null {
  const storage = getStorage();
  if (!storage) {
    return null;
  }
  try {
    const raw = storage.getItem(AUTH_STORAGE_KEY);
    if (!raw) {
      return null;
    }
    const parsed = JSON.parse(raw) as AuthResponse;
    if (!parsed?.token || !parsed?.user?.id || !parsed?.user?.email || !parsed?.user?.role) {
      storage.removeItem(AUTH_STORAGE_KEY);
      return null;
    }
    if (isJwtExpired(parsed.token)) {
      storage.removeItem(AUTH_STORAGE_KEY);
      return null;
    }
    return parsed;
  } catch {
    return null;
  }
}

export function saveStoredAuth(auth: AuthResponse): void {
  const storage = getStorage();
  if (!storage) {
    return;
  }
  try {
    storage.setItem(AUTH_STORAGE_KEY, JSON.stringify(auth));
  } catch {
    // Ignore storage quota errors cleanly.
  }
}

export function clearStoredAuth(): void {
  const storage = getStorage();
  if (!storage) {
    return;
  }
  try {
    storage.removeItem(AUTH_STORAGE_KEY);
  } catch {
    // Ignore storage errors cleanly.
  }
}

function predictionKey(userId: string, matchId: string, cycleNumber: number): string {
  return `${PREDICTIONS_PREFIX}:${userId}:${matchId}:${cycleNumber}`;
}

export function loadPredictions(
  userId: string | undefined,
  matchId: string,
  cycleNumber: number,
): LocalPredictionRecord[] {
  if (!userId || !matchId || cycleNumber < 1) {
    return [];
  }
  const storage = getStorage();
  if (!storage) {
    return [];
  }
  try {
    const raw = storage.getItem(predictionKey(userId, matchId, cycleNumber));
    if (!raw) {
      return [];
    }
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? (parsed as LocalPredictionRecord[]) : [];
  } catch {
    return [];
  }
}

export function savePredictions(
  userId: string | undefined,
  matchId: string,
  cycleNumber: number,
  records: LocalPredictionRecord[],
): void {
  if (!userId || !matchId || cycleNumber < 1) {
    return;
  }
  const storage = getStorage();
  if (!storage) {
    return;
  }
  try {
    storage.setItem(predictionKey(userId, matchId, cycleNumber), JSON.stringify(records));
  } catch {
    // Ignore storage quota errors cleanly.
  }
}

export function pruneOlderCyclePredictions(
  userId: string | undefined,
  matchId: string,
  currentCycle: number,
): void {
  if (!userId || !matchId || currentCycle < 1) {
    return;
  }
  const storage = getStorage();
  if (!storage) {
    return;
  }
  const prefix = `${PREDICTIONS_PREFIX}:${userId}:${matchId}:`;
  try {
    const keysToRemove: string[] = [];
    for (let i = 0; i < storage.length; i++) {
      const key = storage.key(i);
      if (!key || !key.startsWith(prefix)) {
        continue;
      }
      const cyclePart = Number(key.slice(prefix.length));
      if (Number.isInteger(cyclePart) && cyclePart < currentCycle) {
        keysToRemove.push(key);
      }
    }
    for (const key of keysToRemove) {
      storage.removeItem(key);
    }
  } catch {
    // Ignore storage errors cleanly.
  }
}
