const rawApiBase = (import.meta.env.VITE_API_BASE_URL ?? '').trim().replace(/\/+$/, '');
const rawWsBase = (import.meta.env.VITE_WS_BASE_URL ?? '').trim().replace(/\/+$/, '');

export function getApiBaseUrl(): string {
  return rawApiBase;
}

export function buildApiUrl(path: string): string {
  const normalizedPath = path.startsWith('/') ? path : `/${path}`;
  return `${rawApiBase}${normalizedPath}`;
}

export function buildWsUrl(matchId: string, since?: number | null, token?: string | null): string {
  let wsBase = rawWsBase;
  if (!wsBase) {
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
    wsBase = `${protocol}//${window.location.host}`;
  }
  const url = new URL(`${wsBase}/ws`);
  url.searchParams.set('matchId', matchId);
  if (typeof since === 'number' && Number.isInteger(since) && since >= 0) {
    url.searchParams.set('since', String(since));
  }
  if (token && token.trim().length > 0) {
    url.searchParams.set('token', token.trim());
  }
  return url.toString();
}
