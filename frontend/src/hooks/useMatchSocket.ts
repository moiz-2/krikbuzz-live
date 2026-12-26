import { useCallback, useEffect, useRef, useState } from 'react';
import { buildWsUrl } from '../lib/config';
import { advanceLastBallSeq, parseRealtimeMessage } from '../lib/wsProtocol';
import type { ConnectionStatus, RealtimeMessage } from '../types/api';

const BASE_RECONNECT_DELAY_MS = 1000;
const MAX_RECONNECT_DELAY_MS = 15000;
const HEARTBEAT_PING_INTERVAL_MS = 25000;

export function calculateBackoffDelayMs(attempt: number, randomFraction = Math.random()): number {
  const safeAttempt = Math.max(0, attempt);
  const exponential = Math.min(MAX_RECONNECT_DELAY_MS, BASE_RECONNECT_DELAY_MS * 2 ** safeAttempt);
  const jitter = Math.floor(Math.max(0, Math.min(1, randomFraction)) * 250);
  return Math.min(MAX_RECONNECT_DELAY_MS, exponential + jitter);
}

export interface UseMatchSocketOptions {
  matchId: string | null;
  sessionKey: string;
  initialLastBallSeq: number;
  enabled: boolean;
  token?: string | null;
  onMessage: (message: RealtimeMessage) => void;
}

export interface UseMatchSocketResult {
  status: ConnectionStatus;
  lastBallSeq: number;
  reconnectAttempt: number;
  retryNow: () => void;
}

export function useMatchSocket({
  matchId,
  sessionKey,
  initialLastBallSeq,
  enabled,
  token,
  onMessage,
}: UseMatchSocketOptions): UseMatchSocketResult {
  const [status, setStatus] = useState<ConnectionStatus>('offline');
  const [lastBallSeq, setLastBallSeq] = useState<number>(initialLastBallSeq);
  const [reconnectAttempt, setReconnectAttempt] = useState(0);

  const lastBallSeqRef = useRef<number>(initialLastBallSeq);
  const onMessageRef = useRef(onMessage);
  onMessageRef.current = onMessage;

  const socketRef = useRef<WebSocket | null>(null);
  const reconnectTimerRef = useRef<number | null>(null);
  const pingTimerRef = useRef<number | null>(null);
  const attemptRef = useRef(0);
  const activeSessionRef = useRef<string>('');
  const disposedRef = useRef(true);
  const connectRef = useRef<(() => void) | null>(null);

  const clearTimers = useCallback(() => {
    if (reconnectTimerRef.current !== null) {
      window.clearTimeout(reconnectTimerRef.current);
      reconnectTimerRef.current = null;
    }
    if (pingTimerRef.current !== null) {
      window.clearInterval(pingTimerRef.current);
      pingTimerRef.current = null;
    }
  }, []);

  const closeCurrentSocket = useCallback(() => {
    const existing = socketRef.current;
    socketRef.current = null;
    if (existing) {
      existing.onopen = null;
      existing.onmessage = null;
      existing.onerror = null;
      existing.onclose = null;
      if (existing.readyState === WebSocket.OPEN || existing.readyState === WebSocket.CONNECTING) {
        try {
          existing.close(1000, 'Client transition');
        } catch {
          // Ignore close errors.
        }
      }
    }
  }, []);

  // Reset the cursor ONLY when transitioning to a new match hydration session.
  useEffect(() => {
    if (activeSessionRef.current !== sessionKey) {
      activeSessionRef.current = sessionKey;
      lastBallSeqRef.current = initialLastBallSeq;
      setLastBallSeq(initialLastBallSeq);
      attemptRef.current = 0;
      setReconnectAttempt(0);
    }
  }, [sessionKey, initialLastBallSeq]);

  useEffect(() => {
    if (!enabled || !matchId) {
      disposedRef.current = true;
      clearTimers();
      closeCurrentSocket();
      setStatus('offline');
      return;
    }

    disposedRef.current = false;

    const scheduleReconnect = () => {
      if (disposedRef.current) {
        return;
      }
      if (reconnectTimerRef.current !== null) {
        window.clearTimeout(reconnectTimerRef.current);
      }
      if (typeof navigator !== 'undefined' && navigator.onLine === false) {
        setStatus('offline');
        return;
      }
      const attempt = attemptRef.current;
      const delay = calculateBackoffDelayMs(attempt);
      attemptRef.current = attempt + 1;
      setReconnectAttempt(attemptRef.current);
      setStatus('reconnecting');
      reconnectTimerRef.current = window.setTimeout(() => {
        reconnectTimerRef.current = null;
        connect();
      }, delay);
    };

    const connect = () => {
      if (disposedRef.current) {
        return;
      }
      clearTimers();
      closeCurrentSocket();

      const cursor = lastBallSeqRef.current;
      const wsUrl = buildWsUrl(matchId, cursor, token);
      setStatus('reconnecting');

      let ws: WebSocket;
      try {
        ws = new WebSocket(wsUrl);
      } catch {
        scheduleReconnect();
        return;
      }
      socketRef.current = ws;

      ws.onopen = () => {
        if (disposedRef.current || socketRef.current !== ws) {
          return;
        }
        attemptRef.current = 0;
        setReconnectAttempt(0);
        setStatus('live');
        pingTimerRef.current = window.setInterval(() => {
          if (ws.readyState === WebSocket.OPEN) {
            try {
              ws.send(JSON.stringify({ type: 'ping' }));
            } catch {
              // Close handler will trigger reconnect if send fails.
            }
          }
        }, HEARTBEAT_PING_INTERVAL_MS);
      };

      ws.onmessage = (event: MessageEvent) => {
        if (disposedRef.current || socketRef.current !== ws) {
          return;
        }
        if (typeof event.data !== 'string') {
          return;
        }
        const parsed = parseRealtimeMessage(event.data);
        if (!parsed) {
          return;
        }
        // Strictly advance lastBallSeq from "ball" events ONLY.
        const nextSeq = advanceLastBallSeq(lastBallSeqRef.current, parsed);
        if (nextSeq !== lastBallSeqRef.current) {
          lastBallSeqRef.current = nextSeq;
          setLastBallSeq(nextSeq);
        }
        onMessageRef.current(parsed);
      };

      ws.onerror = () => {
        // Browsers always emit close after error; reconnect is scheduled in onclose.
      };

      ws.onclose = () => {
        if (disposedRef.current || socketRef.current !== ws) {
          return;
        }
        socketRef.current = null;
        if (pingTimerRef.current !== null) {
          window.clearInterval(pingTimerRef.current);
          pingTimerRef.current = null;
        }
        scheduleReconnect();
      };
    };

    connectRef.current = connect;

    const handleOnline = () => {
      if (disposedRef.current) {
        return;
      }
      const ws = socketRef.current;
      if (!ws || ws.readyState === WebSocket.CLOSED || ws.readyState === WebSocket.CLOSING) {
        attemptRef.current = 0;
        setReconnectAttempt(0);
        connect();
      }
    };

    const handleOffline = () => {
      if (disposedRef.current) {
        return;
      }
      if (reconnectTimerRef.current !== null) {
        window.clearTimeout(reconnectTimerRef.current);
        reconnectTimerRef.current = null;
      }
      setStatus('offline');
    };

    window.addEventListener('online', handleOnline);
    window.addEventListener('offline', handleOffline);

    connect();

    return () => {
      disposedRef.current = true;
      connectRef.current = null;
      window.removeEventListener('online', handleOnline);
      window.removeEventListener('offline', handleOffline);
      clearTimers();
      closeCurrentSocket();
    };
  }, [matchId, sessionKey, enabled, token, clearTimers, closeCurrentSocket]);

  const retryNow = useCallback(() => {
    if (disposedRef.current || !connectRef.current) {
      return;
    }
    attemptRef.current = 0;
    setReconnectAttempt(0);
    connectRef.current();
  }, []);

  return {
    status,
    lastBallSeq,
    reconnectAttempt,
    retryNow,
  };
}
