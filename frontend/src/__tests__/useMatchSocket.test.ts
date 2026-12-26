import { act, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { useMatchSocket } from '../hooks/useMatchSocket';
import type { RealtimeMessage } from '../types/api';

class MockWebSocket {
  static CONNECTING = 0;
  static OPEN = 1;
  static CLOSING = 2;
  static CLOSED = 3;
  static instances: MockWebSocket[] = [];

  readonly url: string;
  readyState = MockWebSocket.CONNECTING;
  sent: string[] = [];
  onopen: (() => void) | null = null;
  onmessage: ((event: MessageEvent) => void) | null = null;
  onerror: (() => void) | null = null;
  onclose: (() => void) | null = null;

  constructor(url: string) {
    this.url = url;
    MockWebSocket.instances.push(this);
  }

  send(data: string) {
    this.sent.push(data);
  }

  close() {
    this.readyState = MockWebSocket.CLOSED;
  }

  simulateOpen() {
    this.readyState = MockWebSocket.OPEN;
    this.onopen?.();
  }

  simulateMessage(payload: unknown) {
    this.onmessage?.({ data: JSON.stringify(payload) } as MessageEvent);
  }

  simulateDrop() {
    this.readyState = MockWebSocket.CLOSED;
    this.onclose?.();
  }
}

describe('useMatchSocket', () => {
  beforeEach(() => {
    MockWebSocket.instances = [];
    vi.useFakeTimers();
    vi.stubGlobal('WebSocket', MockWebSocket);
    vi.spyOn(Math, 'random').mockReturnValue(0);
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it('tracks lastBallSeq strictly from ball events and replays with ?since= on reconnect', () => {
    const received: RealtimeMessage[] = [];

    const { result, unmount } = renderHook(() =>
      useMatchSocket({
        matchId: 'demo',
        sessionKey: 'demo:1',
        initialLastBallSeq: 4,
        enabled: true,
        token: null,
        onMessage: (msg) => received.push(msg),
      }),
    );

    expect(MockWebSocket.instances).toHaveLength(1);
    const first = MockWebSocket.instances[0];
    expect(first.url).toContain('/ws?matchId=demo&since=4');

    act(() => {
      first.simulateOpen();
    });
    expect(result.current.status).toBe('live');

    // Ball seq 5 advances lastBallSeq to 5
    act(() => {
      first.simulateMessage({
        type: 'ball',
        seq: 5,
        matchId: 'demo',
        ball: {
          id: 50,
          matchId: 'demo',
          seq: 5,
          cycleNumber: 1,
          innings: 1,
          overNumber: 0,
          ballInOver: 5,
          batter: 'Rohit',
          bowler: 'Cummins',
          runsBatter: 4,
          extras: 0,
          extraType: null,
          totalRuns: 4,
          isLegal: true,
          isWicket: false,
          wicketType: null,
          commentary: null,
          createdAt: '2026-12-27T00:00:00Z',
        },
      });
    });
    expect(result.current.lastBallSeq).toBe(5);

    // Non-ball events with large ids/ballSeq MUST NOT advance lastBallSeq
    act(() => {
      first.simulateMessage({
        type: 'commentary',
        matchId: 'demo',
        ballId: 999,
        ballSeq: 99,
        cycleNumber: 1,
        innings: 1,
        overNumber: 0,
        ballInOver: 5,
        commentary: 'Cracking boundary!',
        createdAt: '2026-12-27T00:00:01Z',
      });
      first.simulateMessage({
        type: 'chat',
        matchId: 'demo',
        message: {
          id: 888,
          matchId: 'demo',
          userId: 'u1',
          userName: 'Sam',
          text: 'Nice shot!',
          createdAt: '2026-12-27T00:00:01Z',
        },
      });
      first.simulateMessage({
        type: 'leaderboard',
        matchId: 'demo',
        leaderboard: [{ rank: 1, userId: 'u1', name: 'Sam', points: 10, correctPredictions: 1 }],
      });
      first.simulateMessage({ type: 'pong' });
    });
    expect(result.current.lastBallSeq).toBe(5);
    expect(received).toHaveLength(5);

    // Simulate network drop -> exponential backoff starts at 1000ms
    act(() => {
      first.simulateDrop();
    });
    expect(result.current.status).toBe('reconnecting');
    expect(result.current.reconnectAttempt).toBe(1);

    act(() => {
      vi.advanceTimersByTime(1000);
    });
    expect(MockWebSocket.instances).toHaveLength(2);
    const second = MockWebSocket.instances[1];
    expect(second.url).toContain('matchId=demo');
    expect(second.url).toContain('since=5');

    // Second consecutive drop backs off to 2000ms
    act(() => {
      second.simulateDrop();
    });
    expect(result.current.reconnectAttempt).toBe(2);
    act(() => {
      vi.advanceTimersByTime(1999);
    });
    expect(MockWebSocket.instances).toHaveLength(2);
    act(() => {
      vi.advanceTimersByTime(1);
    });
    expect(MockWebSocket.instances).toHaveLength(3);
    expect(MockWebSocket.instances[2].url).toContain('since=5');

    // Keepalive ping while open
    act(() => {
      MockWebSocket.instances[2].simulateOpen();
      vi.advanceTimersByTime(25000);
    });
    expect(MockWebSocket.instances[2].sent).toContain(JSON.stringify({ type: 'ping' }));

    unmount();
  });

  it('does not reconnect after unmount', () => {
    const { unmount } = renderHook(() =>
      useMatchSocket({
        matchId: 'demo',
        sessionKey: 'demo:2',
        initialLastBallSeq: 0,
        enabled: true,
        onMessage: () => undefined,
      }),
    );
    expect(MockWebSocket.instances).toHaveLength(1);
    unmount();

    act(() => {
      vi.advanceTimersByTime(20000);
    });
    expect(MockWebSocket.instances).toHaveLength(1);
  });
});
