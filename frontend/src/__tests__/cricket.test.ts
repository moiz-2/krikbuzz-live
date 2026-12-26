import { describe, expect, it } from 'vitest';
import {
  evaluateLocalPrediction,
  formatOversFromLegalBalls,
  getBallBadge,
  getBucketForRuns,
  getOverStatus,
  scorePredictionBucket,
} from '../lib/cricket';
import type { BallDto, MatchSummaryDto, ScorecardDto } from '../types/api';

function ball(overrides: Partial<BallDto>): BallDto {
  return {
    id: 1,
    matchId: 'demo',
    seq: 1,
    cycleNumber: 1,
    innings: 1,
    overNumber: 0,
    ballInOver: 1,
    batter: 'Kohli',
    bowler: 'Starc',
    runsBatter: 0,
    extras: 0,
    extraType: null,
    totalRuns: 0,
    isLegal: true,
    isWicket: false,
    wicketType: null,
    commentary: null,
    createdAt: '2026-12-27T00:00:00Z',
    ...overrides,
  };
}

function emptyScorecard(innings = 1, cycleNumber = 1): ScorecardDto {
  return {
    matchId: 'demo',
    cycleNumber,
    innings,
    totalRuns: 0,
    wickets: 0,
    legalBalls: 0,
    oversDisplay: '0.0',
    currentRunRate: 0,
    battingStats: [],
    bowlingStats: [],
    recentBalls: [],
  };
}

describe('cricket helpers', () => {
  it('formats legal overs and delivery badges correctly', () => {
    expect(formatOversFromLegalBalls(0)).toBe('0.0');
    expect(formatOversFromLegalBalls(27)).toBe('4.3');
    expect(formatOversFromLegalBalls(30)).toBe('5.0');

    expect(getBallBadge(ball({ runsBatter: 4 })).label).toBe('4');
    expect(getBallBadge(ball({ runsBatter: 6 })).label).toBe('6');
    expect(getBallBadge(ball({ isWicket: true, wicketType: 'BOWLED' })).label).toBe('W');
    expect(getBallBadge(ball({ extraType: 'WIDE', extras: 1, totalRuns: 1, isLegal: false })).label).toBe('Wd');
    expect(getBallBadge(ball({ extraType: 'NO_BALL', runsBatter: 4, extras: 1, totalRuns: 5, isLegal: false })).label).toBe('5Nb');
    expect(getBallBadge(ball({ runsBatter: 0 })).label).toBe('•');
  });

  it('scores prediction buckets according to exact/adjacent/miss rules', () => {
    expect(getBucketForRuns(0)).toBe('0-5');
    expect(getBucketForRuns(5)).toBe('0-5');
    expect(getBucketForRuns(6)).toBe('6-10');
    expect(getBucketForRuns(10)).toBe('6-10');
    expect(getBucketForRuns(11)).toBe('11+');

    expect(scorePredictionBucket('0-5', '0-5')).toBe(10);
    expect(scorePredictionBucket('0-5', '6-10')).toBe(3);
    expect(scorePredictionBucket('6-10', '11+')).toBe(3);
    expect(scorePredictionBucket('0-5', '11+')).toBe(0);
  });

  it('computes open, live, and completed over statuses and local prediction evaluation', () => {
    const match: MatchSummaryDto = {
      id: 'demo',
      title: 'Demo',
      teamA: 'India',
      teamB: 'Australia',
      status: 'LIVE',
      currentInnings: 1,
      currentOver: '1.1',
      currentCycle: 1,
      oversPerInnings: 5,
      lastSeq: 7,
      scorecard: emptyScorecard(1),
      inningsScorecards: [emptyScorecard(1)],
    };

    const over0Balls = [1, 2, 3, 4, 5, 6].map((n) =>
      ball({ id: n, seq: n, overNumber: 0, ballInOver: n, runsBatter: 1, totalRuns: 1 }),
    );
    const over1Ball = ball({ id: 7, seq: 7, overNumber: 1, ballInOver: 1, runsBatter: 4, totalRuns: 4 });
    const balls = [...over0Balls, over1Ball];

    const ov0 = getOverStatus(match, balls, 1, 0, match.inningsScorecards);
    const ov1 = getOverStatus(match, balls, 1, 1, match.inningsScorecards);
    const ov2 = getOverStatus(match, balls, 1, 2, match.inningsScorecards);

    expect(ov0.state).toBe('completed');
    expect(ov0.totalRuns).toBe(6);
    expect(ov0.actualBucket).toBe('6-10');
    expect(ov1.state).toBe('live');
    expect(ov2.state).toBe('open');

    const exact = evaluateLocalPrediction(
      { matchId: 'demo', cycleNumber: 1, innings: 1, over: 0, bucket: '6-10', createdAt: '' },
      ov0,
    );
    expect(exact.status).toBe('exact');
    expect(exact.points).toBe(10);

    const pending = evaluateLocalPrediction(
      { matchId: 'demo', cycleNumber: 1, innings: 1, over: 2, bucket: '0-5', createdAt: '' },
      ov2,
    );
    expect(pending.status).toBe('pending');
  });
});
