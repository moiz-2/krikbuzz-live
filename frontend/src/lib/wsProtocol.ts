import type {
  BallDto,
  BallRealtimeMessage,
  ChatMessageDto,
  ChatRealtimeMessage,
  CommentaryRealtimeMessage,
  LeaderboardRealtimeMessage,
  RealtimeMessage,
} from '../types/api';

export interface PendingCommentaryMap {
  byBallId: Record<string, CommentaryRealtimeMessage>;
  byBallSeq: Record<string, CommentaryRealtimeMessage>;
}

export function createEmptyPendingCommentary(): PendingCommentaryMap {
  return { byBallId: {}, byBallSeq: {} };
}

function isObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null;
}

export function parseRealtimeMessage(raw: string): RealtimeMessage | null {
  let parsed: unknown;
  try {
    parsed = JSON.parse(raw);
  } catch {
    return null;
  }
  if (!isObject(parsed) || typeof parsed.type !== 'string') {
    return null;
  }

  switch (parsed.type) {
    case 'ball': {
      if (
        typeof parsed.seq !== 'number' ||
        !Number.isInteger(parsed.seq) ||
        typeof parsed.matchId !== 'string' ||
        !isObject(parsed.ball)
      ) {
        return null;
      }
      return parsed as unknown as BallRealtimeMessage;
    }
    case 'commentary': {
      if (
        typeof parsed.matchId !== 'string' ||
        typeof parsed.ballSeq !== 'number' ||
        typeof parsed.commentary !== 'string'
      ) {
        return null;
      }
      return parsed as unknown as CommentaryRealtimeMessage;
    }
    case 'chat': {
      if (typeof parsed.matchId !== 'string' || !isObject(parsed.message)) {
        return null;
      }
      return parsed as unknown as ChatRealtimeMessage;
    }
    case 'leaderboard': {
      if (typeof parsed.matchId !== 'string' || !Array.isArray(parsed.leaderboard)) {
        return null;
      }
      return parsed as unknown as LeaderboardRealtimeMessage;
    }
    case 'pong': {
      return { type: 'pong' };
    }
    default: {
      return { type: 'unknown', rawType: parsed.type };
    }
  }
}

/**
 * Advances lastBallSeq STRICTLY from "ball" events only.
 * Commentary, chat, leaderboard, pong, and unknown frames MUST never advance lastBallSeq.
 */
export function advanceLastBallSeq(currentSeq: number, message: RealtimeMessage): number {
  if (message.type !== 'ball') {
    return currentSeq;
  }
  if (!Number.isInteger(message.seq) || message.seq <= currentSeq) {
    return currentSeq;
  }
  return message.seq;
}

export function computeInitialLastBallSeq(matchLastSeq: number, balls: BallDto[]): number {
  let maxSeq = Number.isInteger(matchLastSeq) && matchLastSeq >= 0 ? matchLastSeq : 0;
  for (const ball of balls) {
    if (Number.isInteger(ball.seq) && ball.seq > maxSeq) {
      maxSeq = ball.seq;
    }
  }
  return maxSeq;
}

export interface MergeBallResult {
  balls: BallDto[];
  cycleNumber: number;
  cycleReset: boolean;
  pendingCommentary: PendingCommentaryMap;
  appliedCommentary?: CommentaryRealtimeMessage;
  insertedOrUpdated: boolean;
}

export function mergeIncomingBall(
  currentBalls: BallDto[],
  currentCycle: number,
  pending: PendingCommentaryMap,
  incoming: BallDto,
): MergeBallResult {
  // Drop stale balls from older cycles so old deliveries never mix into the active cycle.
  if (incoming.cycleNumber < currentCycle) {
    return {
      balls: currentBalls,
      cycleNumber: currentCycle,
      cycleReset: false,
      pendingCommentary: pending,
      insertedOrUpdated: false,
    };
  }

  let workingBalls = currentBalls;
  let workingPending = pending;
  let nextCycle = currentCycle;
  let cycleReset = false;

  if (incoming.cycleNumber > currentCycle) {
    nextCycle = incoming.cycleNumber;
    cycleReset = true;
    workingBalls = [];
    workingPending = prunePendingForCycle(pending, nextCycle);
  }

  // Check if async commentary arrived ahead of this ball.
  const idKey = String(incoming.id);
  const seqKey = String(incoming.seq);
  const queuedById = workingPending.byBallId[idKey];
  const queuedBySeq = workingPending.byBallSeq[seqKey];
  const matchedPending = queuedById ?? queuedBySeq;
  let appliedCommentary: CommentaryRealtimeMessage | undefined;

  let nextBall = incoming;
  if (matchedPending && matchedPending.cycleNumber === nextCycle) {
    if (!nextBall.commentary || !nextBall.commentary.trim()) {
      nextBall = { ...nextBall, commentary: matchedPending.commentary };
      appliedCommentary = matchedPending;
    }
    workingPending = removePendingEntry(workingPending, matchedPending.ballId, matchedPending.ballSeq);
  }

  const existingIdx = workingBalls.findIndex((b) => b.seq === nextBall.seq || b.id === nextBall.id);
  if (existingIdx >= 0) {
    const existing = workingBalls[existingIdx];
    const resolvedCommentary =
      nextBall.commentary && nextBall.commentary.trim().length > 0
        ? nextBall.commentary
        : existing.commentary;
    const merged: BallDto = { ...existing, ...nextBall, commentary: resolvedCommentary };
    const copy = workingBalls.slice();
    copy[existingIdx] = merged;
    return {
      balls: copy,
      cycleNumber: nextCycle,
      cycleReset,
      pendingCommentary: workingPending,
      appliedCommentary,
      insertedOrUpdated: true,
    };
  }

  const nextBalls = [...workingBalls, nextBall].sort((a, b) => a.seq - b.seq);
  return {
    balls: nextBalls,
    cycleNumber: nextCycle,
    cycleReset,
    pendingCommentary: workingPending,
    appliedCommentary,
    insertedOrUpdated: true,
  };
}

export interface MergeCommentaryResult {
  balls: BallDto[];
  pendingCommentary: PendingCommentaryMap;
  matchedBallSeq: number | null;
  updatedInPlace: boolean;
}

export function mergeIncomingCommentary(
  currentBalls: BallDto[],
  currentCycle: number,
  pending: PendingCommentaryMap,
  event: CommentaryRealtimeMessage,
): MergeCommentaryResult {
  if (event.cycleNumber < currentCycle) {
    return {
      balls: currentBalls,
      pendingCommentary: pending,
      matchedBallSeq: null,
      updatedInPlace: false,
    };
  }

  const idx = currentBalls.findIndex(
    (ball) =>
      ball.cycleNumber === event.cycleNumber &&
      ((event.ballId !== null && event.ballId !== undefined && ball.id === event.ballId) ||
        ball.seq === event.ballSeq),
  );

  if (idx >= 0) {
    const target = currentBalls[idx];
    const changed = target.commentary !== event.commentary;
    const nextBalls = changed
      ? currentBalls.map((b, i) => (i === idx ? { ...b, commentary: event.commentary } : b))
      : currentBalls;
    return {
      balls: nextBalls,
      pendingCommentary: removePendingEntry(pending, event.ballId, event.ballSeq),
      matchedBallSeq: target.seq,
      updatedInPlace: changed,
    };
  }

  // Ball hasn't arrived yet (rare out-of-order delivery) — buffer commentary until the ball lands.
  const nextById = { ...pending.byBallId };
  const nextBySeq = { ...pending.byBallSeq };
  if (event.ballId !== null && event.ballId !== undefined) {
    nextById[String(event.ballId)] = event;
  }
  nextBySeq[String(event.ballSeq)] = event;

  return {
    balls: currentBalls,
    pendingCommentary: { byBallId: nextById, byBallSeq: nextBySeq },
    matchedBallSeq: null,
    updatedInPlace: false,
  };
}

export function mergeChatMessage(
  messages: ChatMessageDto[],
  incoming: ChatMessageDto,
  maxItems = 150,
): ChatMessageDto[] {
  if (messages.some((m) => m.id === incoming.id)) {
    return messages;
  }
  const next = [...messages, incoming];
  if (next.length > maxItems) {
    return next.slice(next.length - maxItems);
  }
  return next;
}

function prunePendingForCycle(pending: PendingCommentaryMap, minCycle: number): PendingCommentaryMap {
  const byBallId: Record<string, CommentaryRealtimeMessage> = {};
  const byBallSeq: Record<string, CommentaryRealtimeMessage> = {};
  for (const [k, v] of Object.entries(pending.byBallId)) {
    if (v.cycleNumber >= minCycle) {
      byBallId[k] = v;
    }
  }
  for (const [k, v] of Object.entries(pending.byBallSeq)) {
    if (v.cycleNumber >= minCycle) {
      byBallSeq[k] = v;
    }
  }
  return { byBallId, byBallSeq };
}

function removePendingEntry(
  pending: PendingCommentaryMap,
  ballId: number | null | undefined,
  ballSeq: number,
): PendingCommentaryMap {
  const idKey = ballId !== null && ballId !== undefined ? String(ballId) : null;
  const seqKey = String(ballSeq);
  const hasId = idKey !== null && idKey in pending.byBallId;
  const hasSeq = seqKey in pending.byBallSeq;
  if (!hasId && !hasSeq) {
    return pending;
  }
  const nextById = { ...pending.byBallId };
  const nextBySeq = { ...pending.byBallSeq };
  if (idKey !== null) {
    delete nextById[idKey];
  }
  delete nextBySeq[seqKey];
  return { byBallId: nextById, byBallSeq: nextBySeq };
}
