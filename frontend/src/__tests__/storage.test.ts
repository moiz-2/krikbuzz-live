import { beforeEach, describe, expect, it } from 'vitest';
import {
  clearStoredAuth,
  isJwtExpired,
  loadPredictions,
  loadStoredAuth,
  pruneOlderCyclePredictions,
  savePredictions,
  saveStoredAuth,
} from '../lib/storage';

function makeJwt(expSeconds: number): string {
  const header = btoa(JSON.stringify({ alg: 'HS256', typ: 'JWT' }));
  const payload = btoa(JSON.stringify({ sub: 'u1', email: 'fan@test.com', name: 'Fan', role: 'FAN', exp: expSeconds }));
  return `${header}.${payload}.sig`;
}

describe('storage helpers', () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  it('drops expired JWT tokens on load', () => {
    const past = Math.floor(Date.now() / 1000) - 60;
    const expired = makeJwt(past);
    expect(isJwtExpired(expired)).toBe(true);

    saveStoredAuth({
      token: expired,
      user: { id: 'u1', email: 'fan@test.com', name: 'Fan', role: 'FAN' },
    });
    expect(loadStoredAuth()).toBeNull();

    const future = Math.floor(Date.now() / 1000) + 3600;
    const valid = makeJwt(future);
    expect(isJwtExpired(valid)).toBe(false);
    saveStoredAuth({
      token: valid,
      user: { id: 'u1', email: 'fan@test.com', name: 'Fan', role: 'FAN' },
    });
    expect(loadStoredAuth()?.user.email).toBe('fan@test.com');

    clearStoredAuth();
    expect(loadStoredAuth()).toBeNull();
  });

  it('prunes older cycle predictions when demo cycle increments', () => {
    savePredictions('u1', 'demo', 1, [
      { matchId: 'demo', cycleNumber: 1, innings: 1, over: 0, bucket: '6-10', createdAt: '' },
    ]);
    savePredictions('u1', 'demo', 2, [
      { matchId: 'demo', cycleNumber: 2, innings: 1, over: 0, bucket: '0-5', createdAt: '' },
    ]);

    pruneOlderCyclePredictions('u1', 'demo', 2);

    expect(loadPredictions('u1', 'demo', 1)).toEqual([]);
    expect(loadPredictions('u1', 'demo', 2)).toHaveLength(1);
    expect(loadPredictions('u1', 'demo', 2)[0].bucket).toBe('0-5');
  });
});
