import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError } from '../lib/api';
import { loadPredictions, pruneOlderCyclePredictions, savePredictions } from '../lib/storage';
import {
  computeInitialLastBallSeq,
  createEmptyPendingCommentary,
  mergeChatMessage,
  mergeIncomingBall,
  mergeIncomingCommentary,
  type PendingCommentaryMap,
} from '../lib/wsProtocol';
import type {
  BallDto,
  ChatMessageDto,
  ConnectionStatus,
  LeaderboardEntryDto,
  LocalPredictionRecord,
  MatchSummaryDto,
  RealtimeMessage,
  ScorecardDto,
  SimulateDeliveryResponse,
} from '../types/api';
import { useAuth } from './useAuth';
import { useMatchSocket } from './useMatchSocket';

export interface UseMatchCentreResult {
  matches: MatchSummaryDto[];
  activeMatchId: string;
  activeMatch: MatchSummaryDto | null;
  inningsScorecards: ScorecardDto[];
  balls: BallDto[];
  chatMessages: ChatMessageDto[];
  leaderboard: LeaderboardEntryDto[];
  predictions: LocalPredictionRecord[];
  loading: boolean;
  error: string | null;
  wsStatus: ConnectionStatus;
  lastBallSeq: number;
  reconnectAttempt: number;
  recentlyUpdatedSeqs: Set<number>;
  cycleResetNotice: string | null;
  selectMatch: (matchId: string) => void;
  retryLoad: () => void;
  retrySocket: () => void;
  addLocalPrediction: (record: LocalPredictionRecord) => void;
  appendLocalChatMessage: (message: ChatMessageDto) => void;
  applySimulatedDelivery: (response: SimulateDeliveryResponse) => void;
}

interface MatchCentreOptions {
  onLiveCommentary?: (text: string, ballSeq: number) => void;
  onMatchSwitch?: () => void;
}

function upsertInningsScorecard(existing: ScorecardDto[], next: ScorecardDto, reset: boolean): ScorecardDto[] {
  const base = reset ? [] : existing.filter((sc) => sc.cycleNumber === next.cycleNumber);
  const idx = base.findIndex((sc) => sc.innings === next.innings);
  if (idx >= 0) {
    const copy = base.slice();
    copy[idx] = next;
    return copy.sort((a, b) => a.innings - b.innings);
  }
  return [...base, next].sort((a, b) => a.innings - b.innings);
}

export function useMatchCentre(options: MatchCentreOptions = {}): UseMatchCentreResult {
  const { api, token, user } = useAuth();
  const onLiveCommentaryRef = useRef(options.onLiveCommentary);
  onLiveCommentaryRef.current = options.onLiveCommentary;
  const onMatchSwitchRef = useRef(options.onMatchSwitch);
  onMatchSwitchRef.current = options.onMatchSwitch;

  const [matches, setMatches] = useState<MatchSummaryDto[]>([]);
  const [activeMatchId, setActiveMatchId] = useState<string>('demo');
  const [activeMatch, setActiveMatch] = useState<MatchSummaryDto | null>(null);
  const [inningsScorecards, setInningsScorecards] = useState<ScorecardDto[]>([]);
  const [balls, setBalls] = useState<BallDto[]>([]);
  const [chatMessages, setChatMessages] = useState<ChatMessageDto[]>([]);
  const [leaderboard, setLeaderboard] = useState<LeaderboardEntryDto[]>([]);
  const [predictions, setPredictions] = useState<LocalPredictionRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [hydrated, setHydrated] = useState(false);
  const [socketSessionKey, setSocketSessionKey] = useState('');
  const [initialLastBallSeq, setInitialLastBallSeq] = useState(0);
  const [reloadNonce, setReloadNonce] = useState(0);
  const [recentlyUpdatedSeqs, setRecentlyUpdatedSeqs] = useState<Set<number>>(() => new Set());
  const [cycleResetNotice, setCycleResetNotice] = useState<string | null>(null);

  const ballsRef = useRef<BallDto[]>([]);
  const currentCycleRef = useRef<number>(1);
  const pendingCommentaryRef = useRef<PendingCommentaryMap>(createEmptyPendingCommentary());
  const activeMatchIdRef = useRef<string>(activeMatchId);
  activeMatchIdRef.current = activeMatchId;
  const userIdRef = useRef<string | undefined>(user?.id);
  userIdRef.current = user?.id;
  const refreshTimerRef = useRef<number | null>(null);
  const noticeTimerRef = useRef<number | null>(null);
  const highlightTimersRef = useRef<Map<number, number>>(new Map());

  const clearHighlightTimers = useCallback(() => {
    for (const timer of highlightTimersRef.current.values()) {
      window.clearTimeout(timer);
    }
    highlightTimersRef.current.clear();
  }, []);

  const flashBallCommentary = useCallback((ballSeq: number) => {
    setRecentlyUpdatedSeqs((prev) => {
      const next = new Set(prev);
      next.add(ballSeq);
      return next;
    });
    const existing = highlightTimersRef.current.get(ballSeq);
    if (existing !== undefined) {
      window.clearTimeout(existing);
    }
    const timer = window.setTimeout(() => {
      highlightTimersRef.current.delete(ballSeq);
      setRecentlyUpdatedSeqs((prev) => {
        if (!prev.has(ballSeq)) {
          return prev;
        }
        const next = new Set(prev);
        next.delete(ballSeq);
        return next;
      });
    }, 1400);
    highlightTimersRef.current.set(ballSeq, timer);
  }, []);

  const showCycleResetNotice = useCallback((cycleNumber: number) => {
    setCycleResetNotice(`New match cycle started (Cycle ${cycleNumber}) — cleared previous cycle deliveries & predictions.`);
    if (noticeTimerRef.current !== null) {
      window.clearTimeout(noticeTimerRef.current);
    }
    noticeTimerRef.current = window.setTimeout(() => {
      noticeTimerRef.current = null;
      setCycleResetNotice(null);
    }, 5500);
  }, []);

  const refreshMatchSummary = useCallback(
    async (matchId: string) => {
      try {
        const refreshed = await api.getMatch(matchId);
        if (activeMatchIdRef.current !== matchId) {
          return;
        }
        const prevCycle = currentCycleRef.current;
        if (refreshed.currentCycle > prevCycle) {
          currentCycleRef.current = refreshed.currentCycle;
          ballsRef.current = [];
          pendingCommentaryRef.current = createEmptyPendingCommentary();
          setBalls([]);
          setPredictions([]);
          pruneOlderCyclePredictions(userIdRef.current, matchId, refreshed.currentCycle);
          clearHighlightTimers();
          setRecentlyUpdatedSeqs(new Set());
          showCycleResetNotice(refreshed.currentCycle);
        }
        setActiveMatch(refreshed);
        setInningsScorecards(refreshed.inningsScorecards);
        setMatches((prev) => {
          const exists = prev.some((m) => m.id === refreshed.id);
          if (!exists) {
            return [...prev, refreshed];
          }
          return prev.map((m) => (m.id === refreshed.id ? refreshed : m));
        });
      } catch {
        // Silent background refresh failure; live WS stream remains active.
      }
    },
    [api, clearHighlightTimers, showCycleResetNotice],
  );

  const scheduleMatchRefresh = useCallback(
    (matchId: string, delayMs = 320) => {
      if (refreshTimerRef.current !== null) {
        window.clearTimeout(refreshTimerRef.current);
      }
      refreshTimerRef.current = window.setTimeout(() => {
        refreshTimerRef.current = null;
        void refreshMatchSummary(matchId);
      }, delayMs);
    },
    [refreshMatchSummary],
  );

  // Hydrate match list + active match data whenever activeMatchId or reloadNonce changes.
  useEffect(() => {
    const controller = new AbortController();
    let cancelled = false;

    setLoading(true);
    setError(null);
    setHydrated(false);
    setBalls([]);
    ballsRef.current = [];
    pendingCommentaryRef.current = createEmptyPendingCommentary();
    setChatMessages([]);
    setLeaderboard([]);
    setPredictions([]);
    setInningsScorecards([]);
    setActiveMatch(null);
    setCycleResetNotice(null);
    clearHighlightTimers();
    setRecentlyUpdatedSeqs(new Set());

    const loadAll = async () => {
      try {
        const list = await api.getMatches({ signal: controller.signal });
        if (cancelled) {
          return;
        }
        setMatches(list);

        let targetId = activeMatchId;
        if (list.length > 0 && !list.some((m) => m.id === targetId)) {
          const demo = list.find((m) => m.id === 'demo') ?? list[0];
          targetId = demo.id;
          setActiveMatchId(targetId);
          return;
        }

        const [matchDetail, ballsResponse, leaderboardRows, chatRows] = await Promise.all([
          api.getMatch(targetId, { signal: controller.signal }),
          api.getBalls(targetId, undefined, { signal: controller.signal }),
          api.getLeaderboard(targetId, { signal: controller.signal }),
          api.getChatMessages(targetId, 50, { signal: controller.signal }),
        ]);
        if (cancelled) {
          return;
        }

        const currentCycle = matchDetail.currentCycle;
        const cycleBalls = ballsResponse.balls
          .filter((b) => b.cycleNumber === currentCycle)
          .sort((a, b) => a.seq - b.seq);

        currentCycleRef.current = currentCycle;
        ballsRef.current = cycleBalls;
        setActiveMatch(matchDetail);
        setInningsScorecards(matchDetail.inningsScorecards);
        setBalls(cycleBalls);
        setLeaderboard(leaderboardRows);
        setChatMessages(chatRows);

        pruneOlderCyclePredictions(userIdRef.current, targetId, currentCycle);
        setPredictions(loadPredictions(userIdRef.current, targetId, currentCycle));

        const initialSeq = computeInitialLastBallSeq(matchDetail.lastSeq, ballsResponse.balls);
        setInitialLastBallSeq(initialSeq);
        setSocketSessionKey(`${targetId}:${reloadNonce}:${Date.now()}`);
        setHydrated(true);
        setLoading(false);
      } catch (err) {
        if (cancelled || (err instanceof DOMException && err.name === 'AbortError')) {
          return;
        }
        const message =
          err instanceof ApiError
            ? err.message
            : 'Unable to reach Krikbuzz Live backend. Make sure the API server is running on port 8080.';
        setError(message);
        setLoading(false);
      }
    };

    void loadAll();

    return () => {
      cancelled = true;
      controller.abort();
      if (refreshTimerRef.current !== null) {
        window.clearTimeout(refreshTimerRef.current);
        refreshTimerRef.current = null;
      }
    };
  }, [api, activeMatchId, reloadNonce, clearHighlightTimers]);

  // Reload user-scoped predictions when auth identity or match/cycle changes (without dropping WS balls).
  const activeMatchIdForEffect = activeMatch?.id ?? null;
  const activeMatchCycleForEffect = activeMatch?.currentCycle ?? 0;
  useEffect(() => {
    if (!hydrated || !activeMatchIdForEffect) {
      return;
    }
    pruneOlderCyclePredictions(user?.id, activeMatchIdForEffect, currentCycleRef.current);
    setPredictions(loadPredictions(user?.id, activeMatchIdForEffect, currentCycleRef.current));
  }, [user?.id, hydrated, activeMatchIdForEffect, activeMatchCycleForEffect]);

  const applyBallAndScorecard = useCallback(
    (ball: BallDto, scorecard?: ScorecardDto, opts?: { fromLiveSocket?: boolean; matchCompleted?: boolean }) => {
      const result = mergeIncomingBall(
        ballsRef.current,
        currentCycleRef.current,
        pendingCommentaryRef.current,
        ball,
      );
      pendingCommentaryRef.current = result.pendingCommentary;
      ballsRef.current = result.balls;
      setBalls(result.balls);

      if (result.cycleReset) {
        currentCycleRef.current = result.cycleNumber;
        // Explicitly clear stale previous-cycle predictions & highlights in view.
        setPredictions([]);
        pruneOlderCyclePredictions(userIdRef.current, ball.matchId, result.cycleNumber);
        clearHighlightTimers();
        setRecentlyUpdatedSeqs(new Set());
        showCycleResetNotice(result.cycleNumber);
      }

      if (result.appliedCommentary) {
        flashBallCommentary(ball.seq);
        onLiveCommentaryRef.current?.(result.appliedCommentary.commentary, ball.seq);
      }

      if (scorecard) {
        setInningsScorecards((prev) => upsertInningsScorecard(prev, scorecard, result.cycleReset));
        setActiveMatch((prev) => {
          if (!prev || prev.id !== ball.matchId) {
            return prev;
          }
          const updated: MatchSummaryDto = {
            ...prev,
            status: opts?.matchCompleted ? 'COMPLETED' : 'LIVE',
            currentCycle: result.cycleNumber,
            currentInnings: scorecard.innings,
            currentOver: scorecard.oversDisplay,
            lastSeq: Math.max(prev.lastSeq, ball.seq),
            scorecard,
            inningsScorecards: upsertInningsScorecard(prev.inningsScorecards, scorecard, result.cycleReset),
          };
          setMatches((list) => list.map((m) => (m.id === updated.id ? updated : m)));
          return updated;
        });
        if (result.cycleReset) {
          scheduleMatchRefresh(ball.matchId, 200);
        }
      } else if (opts?.fromLiveSocket) {
        // Replayed ball frames omit scorecard — debounce a match refresh to sync batting/bowling tables.
        scheduleMatchRefresh(ball.matchId, 280);
      }
    },
    [clearHighlightTimers, flashBallCommentary, scheduleMatchRefresh, showCycleResetNotice],
  );

  const handleRealtimeMessage = useCallback(
    (message: RealtimeMessage) => {
      switch (message.type) {
        case 'ball': {
          if (message.matchId !== activeMatchIdRef.current) {
            return;
          }
          applyBallAndScorecard(message.ball, message.scorecard, {
            fromLiveSocket: true,
            matchCompleted: message.matchCompleted,
          });
          return;
        }
        case 'commentary': {
          if (message.matchId !== activeMatchIdRef.current) {
            return;
          }
          const merged = mergeIncomingCommentary(
            ballsRef.current,
            currentCycleRef.current,
            pendingCommentaryRef.current,
            message,
          );
          pendingCommentaryRef.current = merged.pendingCommentary;
          if (merged.updatedInPlace) {
            ballsRef.current = merged.balls;
            setBalls(merged.balls);
            if (merged.matchedBallSeq !== null) {
              flashBallCommentary(merged.matchedBallSeq);
              onLiveCommentaryRef.current?.(message.commentary, merged.matchedBallSeq);
            }
          }
          return;
        }
        case 'chat': {
          if (message.matchId !== activeMatchIdRef.current) {
            return;
          }
          setChatMessages((prev) => mergeChatMessage(prev, message.message));
          return;
        }
        case 'leaderboard': {
          if (message.matchId !== activeMatchIdRef.current) {
            return;
          }
          setLeaderboard(message.leaderboard);
          return;
        }
        case 'pong':
        case 'unknown':
          return;
      }
    },
    [applyBallAndScorecard, flashBallCommentary],
  );

  const socket = useMatchSocket({
    matchId: hydrated ? activeMatchId : null,
    sessionKey: socketSessionKey,
    initialLastBallSeq,
    enabled: hydrated,
    token,
    onMessage: handleRealtimeMessage,
  });

  const selectMatch = useCallback((matchId: string) => {
    if (matchId === activeMatchIdRef.current) {
      return;
    }
    onMatchSwitchRef.current?.();
    setActiveMatchId(matchId);
  }, []);

  const retryLoad = useCallback(() => {
    setReloadNonce((n) => n + 1);
  }, []);

  const addLocalPrediction = useCallback(
    (record: LocalPredictionRecord) => {
      if (record.cycleNumber !== currentCycleRef.current) {
        return;
      }
      setPredictions((prev) => {
        const filtered = prev.filter(
          (p) =>
            !(
              p.matchId === record.matchId &&
              p.cycleNumber === record.cycleNumber &&
              p.innings === record.innings &&
              p.over === record.over
            ),
        );
        const next = [...filtered, record].sort((a, b) => a.innings - b.innings || a.over - b.over);
        savePredictions(userIdRef.current, record.matchId, record.cycleNumber, next);
        return next;
      });
    },
    [],
  );

  const appendLocalChatMessage = useCallback((message: ChatMessageDto) => {
    setChatMessages((prev) => mergeChatMessage(prev, message));
  }, []);

  const applySimulatedDelivery = useCallback(
    (response: SimulateDeliveryResponse) => {
      if (response.matchId !== activeMatchIdRef.current) {
        return;
      }
      applyBallAndScorecard(response.ball, response.scorecard, { fromLiveSocket: false });
    },
    [applyBallAndScorecard],
  );

  useEffect(() => {
    return () => {
      clearHighlightTimers();
      if (refreshTimerRef.current !== null) {
        window.clearTimeout(refreshTimerRef.current);
      }
      if (noticeTimerRef.current !== null) {
        window.clearTimeout(noticeTimerRef.current);
      }
    };
  }, [clearHighlightTimers]);

  return {
    matches,
    activeMatchId,
    activeMatch,
    inningsScorecards,
    balls,
    chatMessages,
    leaderboard,
    predictions,
    loading,
    error,
    wsStatus: socket.status,
    lastBallSeq: socket.lastBallSeq,
    reconnectAttempt: socket.reconnectAttempt,
    recentlyUpdatedSeqs,
    cycleResetNotice,
    selectMatch,
    retryLoad,
    retrySocket: socket.retryNow,
    addLocalPrediction,
    appendLocalChatMessage,
    applySimulatedDelivery,
  };
}
