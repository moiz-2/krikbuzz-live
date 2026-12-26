import { describe, expect, it } from 'vitest';
import {
  advanceLastBallSeq,
  computeInitialLastBallSeq,
  createEmptyPendingCommentary,
  mergeChatMessage,
  mergeIncomingBall,
  mergeIncomingCommentary,
  parseRealtimeMessage,
} from '../lib/wsProtocol';
import type { BallDto, ChatMessageDto, CommentaryRealtimeMessage } from '../types/api';

function makeBall(overrides: Partial<BallDto> = {}): BallDto {
  return {
    id: 100,
    matchId: 'demo',
    seq: 1,
    cycleNumber: 1,
    innings: 1,
    overNumber: 0,
    ballInOver: 1,
    batter: 'Kohli',
    bowler: 'Starc',
    runsBatter: 1,
    extras: 0,
    extraType: null,
    totalRuns: 1,
    isLegal: true,
    isWicket: false,
    wicketType: null,
    commentary: null,
    createdAt: '2026-12-27T00:00:00Z',
    ...overrides,
  };
}

describe('wsProtocol', () => {
  it('advances lastBallSeq strictly from ball events only', () => {
    expect(
      advanceLastBallSeq(10, {
        type: 'commentary',
        matchId: 'demo',
        ballId: 105,
        ballSeq: 99,
        cycleNumber: 1,
        innings: 1,
        overNumber: 1,
        ballInOver: 2,
        commentary: 'Great shot!',
        createdAt: '2026-12-27T00:00:00Z',
      }),
    ).toBe(10);

    expect(
      advanceLastBallSeq(10, {
        type: 'chat',
        matchId: 'demo',
        message: {
          id: 500,
          matchId: 'demo',
          userId: 'u1',
          userName: 'Fan',
          text: 'Hello!',
          createdAt: '2026-12-27T00:00:00Z',
        },
      }),
    ).toBe(10);

    expect(
      advanceLastBallSeq(10, {
        type: 'leaderboard',
        matchId: 'demo',
        leaderboard: [],
      }),
    ).toBe(10);

    expect(advanceLastBallSeq(10, { type: 'pong' })).toBe(10);
    expect(advanceLastBallSeq(10, { type: 'unknown', rawType: 'innings' })).toBe(10);

    // Ball event with higher seq advances; duplicate/older seq does not regress
    expect(
      advanceLastBallSeq(10, {
        type: 'ball',
        seq: 11,
        matchId: 'demo',
        ball: makeBall({ seq: 11, id: 111 }),
      }),
    ).toBe(11);
    expect(
      advanceLastBallSeq(11, {
        type: 'ball',
        seq: 9,
        matchId: 'demo',
        ball: makeBall({ seq: 9, id: 109 }),
      }),
    ).toBe(11);
  });

  it('merges async commentary in-place by ballId and ballSeq', () => {
    const ball1 = makeBall({ id: 101, seq: 1, commentary: null });
    const ball2 = makeBall({ id: 102, seq: 2, commentary: null });
    const commentaryEvent: CommentaryRealtimeMessage = {
      type: 'commentary',
      matchId: 'demo',
      ballId: 102,
      ballSeq: 2,
      cycleNumber: 1,
      innings: 1,
      overNumber: 0,
      ballInOver: 2,
      commentary: 'Crisp cover drive for four!',
      createdAt: '2026-12-27T00:00:02Z',
    };

    const result = mergeIncomingCommentary([ball1, ball2], 1, createEmptyPendingCommentary(), commentaryEvent);
    expect(result.updatedInPlace).toBe(true);
    expect(result.matchedBallSeq).toBe(2);
    expect(result.balls[0].commentary).toBeNull();
    expect(result.balls[1].commentary).toBe('Crisp cover drive for four!');
  });

  it('buffers out-of-order commentary until its ball arrives', () => {
    const commentaryEvent: CommentaryRealtimeMessage = {
      type: 'commentary',
      matchId: 'demo',
      ballId: 205,
      ballSeq: 5,
      cycleNumber: 1,
      innings: 1,
      overNumber: 0,
      ballInOver: 5,
      commentary: 'Huge six over long-on!',
      createdAt: '2026-12-27T00:00:05Z',
    };

    const buffered = mergeIncomingCommentary([], 1, createEmptyPendingCommentary(), commentaryEvent);
    expect(buffered.updatedInPlace).toBe(false);
    expect(buffered.pendingCommentary.byBallSeq['5']).toEqual(commentaryEvent);

    const ballRes = mergeIncomingBall([], 1, buffered.pendingCommentary, makeBall({ id: 205, seq: 5 }));
    expect(ballRes.balls).toHaveLength(1);
    expect(ballRes.balls[0].commentary).toBe('Huge six over long-on!');
    expect(ballRes.appliedCommentary?.ballSeq).toBe(5);
    expect(ballRes.pendingCommentary.byBallSeq['5']).toBeUndefined();
  });

  it('clears previous cycle deliveries when demo cycleNumber increments', () => {
    const oldBall = makeBall({ id: 10, seq: 60, cycleNumber: 1, overNumber: 4, ballInOver: 6 });
    const oldPending = mergeIncomingCommentary([oldBall], 1, createEmptyPendingCommentary(), {
      type: 'commentary',
      matchId: 'demo',
      ballId: 99,
      ballSeq: 60,
      cycleNumber: 1,
      innings: 2,
      overNumber: 4,
      ballInOver: 6,
      commentary: 'Old cycle text',
      createdAt: '2026-12-27T00:00:00Z',
    }).pendingCommentary;

    const newCycleBall = makeBall({ id: 11, seq: 61, cycleNumber: 2, innings: 1, overNumber: 0, ballInOver: 1 });
    const res = mergeIncomingBall([oldBall], 1, oldPending, newCycleBall);

    expect(res.cycleReset).toBe(true);
    expect(res.cycleNumber).toBe(2);
    expect(res.balls).toEqual([newCycleBall]);
    expect(Object.keys(res.pendingCommentary.byBallSeq)).toHaveLength(0);
  });

  it('drops stale balls from an older cycle without mixing them in', () => {
    const current = makeBall({ id: 11, seq: 61, cycleNumber: 2 });
    const stale = makeBall({ id: 10, seq: 60, cycleNumber: 1 });
    const res = mergeIncomingBall([current], 2, createEmptyPendingCommentary(), stale);
    expect(res.insertedOrUpdated).toBe(false);
    expect(res.balls).toEqual([current]);
  });

  it('deduplicates replayed + live balls and preserves merged commentary', () => {
    const existing = makeBall({ id: 101, seq: 1, commentary: 'Already arrived' });
    const replayed = makeBall({ id: 101, seq: 1, commentary: null });
    const res = mergeIncomingBall([existing], 1, createEmptyPendingCommentary(), replayed);
    expect(res.balls).toHaveLength(1);
    expect(res.balls[0].commentary).toBe('Already arrived');
  });

  it('parses valid frames, ignores invalid JSON, and deduplicates chat messages', () => {
    expect(parseRealtimeMessage('not-json')).toBeNull();
    expect(parseRealtimeMessage(JSON.stringify({ foo: 'bar' }))).toBeNull();
    expect(parseRealtimeMessage(JSON.stringify({ type: 'pong' }))).toEqual({ type: 'pong' });
    expect(parseRealtimeMessage(JSON.stringify({ type: 'custom_future_event' }))).toEqual({
      type: 'unknown',
      rawType: 'custom_future_event',
    });

    const m1: ChatMessageDto = {
      id: 1,
      matchId: 'demo',
      userId: 'u1',
      userName: 'Alice',
      text: 'Go India!',
      createdAt: '2026-12-27T00:00:01Z',
    };
    expect(mergeChatMessage([m1], m1)).toHaveLength(1);
    expect(computeInitialLastBallSeq(3, [makeBall({ seq: 5 }), makeBall({ seq: 2 })])).toBe(5);
  });
});
