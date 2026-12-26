import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError, KrikbuzzApiClient, parseRetryAfterSeconds } from '../lib/api';

function jsonResponse(body: unknown, status = 200, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...headers },
  });
}

describe('KrikbuzzApiClient', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('attaches Bearer token and parses raw array chat and leaderboard responses', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input);
      if (url.endsWith('/chat?limit=50')) {
        return jsonResponse([
          {
            id: 1,
            matchId: 'demo',
            userId: 'u1',
            userName: 'Alice',
            text: 'Hello',
            createdAt: '2026-12-27T00:00:00Z',
          },
        ]);
      }
      if (url.endsWith('/leaderboard')) {
        return jsonResponse([{ rank: 1, userId: 'u1', name: 'Alice', points: 10, correctPredictions: 1 }]);
      }
      return jsonResponse({ answer: 'India are 24/1 in 2.0 overs.' });
    });

    const client = new KrikbuzzApiClient({ getToken: () => 'jwt-token-123' });

    const chat = await client.getChatMessages('demo');
    expect(Array.isArray(chat)).toBe(true);
    expect(chat[0].text).toBe('Hello');

    const leaderboard = await client.getLeaderboard('demo');
    expect(leaderboard[0].points).toBe(10);

    const askRes = await client.askMatch('demo', { question: 'Score?' });
    expect(askRes.answer).toBe('India are 24/1 in 2.0 overs.');

    const [, init] = fetchSpy.mock.calls[2];
    expect((init?.headers as Record<string, string>).Authorization).toBe('Bearer jwt-token-123');
    expect(init?.body).toBe(JSON.stringify({ question: 'Score?' }));
  });

  it('parses 429 Retry-After header and 422 moderation reason', async () => {
    const client = new KrikbuzzApiClient({ getToken: () => 'tok' });

    vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(
      jsonResponse({ error: 'Rate limit exceeded' }, 429, { 'Retry-After': '7' }),
    );
    await expect(client.postChatMessage('demo', { text: 'spam' })).rejects.toMatchObject({
      name: 'ApiError',
      status: 429,
      retryAfterSeconds: 7,
    });

    vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(
      jsonResponse({ error: 'Message blocked', reason: 'abusive language' }, 422),
    );
    try {
      await client.postChatMessage('demo', { text: 'bad' });
      expect.unreachable('Expected ApiError');
    } catch (err) {
      expect(err).toBeInstanceOf(ApiError);
      const apiErr = err as ApiError;
      expect(apiErr.status).toBe(422);
      expect(apiErr.reason).toBe('abusive language');
    }
  });

  it('invokes onUnauthorized on 401 when auth header was sent', async () => {
    const onUnauthorized = vi.fn();
    vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(jsonResponse({ error: 'Unauthorized' }, 401));
    const client = new KrikbuzzApiClient({ getToken: () => 'expired', onUnauthorized });

    await expect(client.askMatch('demo', { question: 'Score?' })).rejects.toMatchObject({ status: 401 });
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
  });

  it('parses Retry-After integer seconds cleanly', () => {
    expect(parseRetryAfterSeconds('12')).toBe(12);
    expect(parseRetryAfterSeconds('0')).toBe(1);
    expect(parseRetryAfterSeconds(null)).toBeUndefined();
  });
});
