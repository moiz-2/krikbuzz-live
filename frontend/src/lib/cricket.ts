import type { BallDto, LocalPredictionRecord, MatchSummaryDto, PredictionBucket, ScorecardDto } from '../types/api';

export const PREDICTION_BUCKETS: PredictionBucket[] = ['0-5', '6-10', '11+'];

const BUCKET_INDEX: Record<PredictionBucket, number> = {
  '0-5': 0,
  '6-10': 1,
  '11+': 2,
};

export interface BallBadgeMeta {
  label: string;
  title: string;
  tone: 'dot' | 'run' | 'four' | 'six' | 'wicket' | 'extra';
  className: string;
}

export function formatBallLabel(ball: Pick<BallDto, 'overNumber' | 'ballInOver'>): string {
  return `${ball.overNumber}.${ball.ballInOver}`;
}

export function formatOversFromLegalBalls(legalBalls: number): string {
  const completed = Math.floor(legalBalls / 6);
  const rem = legalBalls % 6;
  return `${completed}.${rem}`;
}

export function formatExtraShort(extraType: string | null | undefined): string {
  if (!extraType) {
    return '';
  }
  switch (extraType.toUpperCase()) {
    case 'WIDE':
      return 'Wd';
    case 'NO_BALL':
      return 'Nb';
    case 'BYE':
      return 'B';
    case 'LEG_BYE':
      return 'Lb';
    default:
      return 'Ex';
  }
}

export function formatExtraLong(extraType: string | null | undefined): string {
  if (!extraType) {
    return '';
  }
  switch (extraType.toUpperCase()) {
    case 'WIDE':
      return 'Wide';
    case 'NO_BALL':
      return 'No-ball';
    case 'BYE':
      return 'Bye';
    case 'LEG_BYE':
      return 'Leg bye';
    default:
      return extraType;
  }
}

export function getBallBadge(ball: BallDto): BallBadgeMeta {
  if (ball.isWicket) {
    const extraPrefix = ball.extraType ? `+${formatExtraShort(ball.extraType)}` : '';
    return {
      label: `W${extraPrefix}`,
      title: ball.wicketType ? `Wicket (${ball.wicketType})` : 'Wicket',
      tone: 'wicket',
      className: 'bg-red-500/20 text-red-300 border-red-500/50 shadow-[0_0_12px_rgba(239,68,68,0.18)]',
    };
  }
  if (ball.extraType) {
    const short = formatExtraShort(ball.extraType);
    const label = ball.totalRuns > 1 ? `${ball.totalRuns}${short}` : short;
    return {
      label,
      title: `${formatExtraLong(ball.extraType)} (${ball.totalRuns} total)`,
      tone: 'extra',
      className: 'bg-amber-500/15 text-amber-300 border-amber-500/40',
    };
  }
  if (ball.runsBatter === 6) {
    return {
      label: '6',
      title: 'Six!',
      tone: 'six',
      className: 'bg-sky-500/20 text-sky-300 border-sky-400/50 shadow-[0_0_12px_rgba(56,189,248,0.2)]',
    };
  }
  if (ball.runsBatter === 4) {
    return {
      label: '4',
      title: 'Four!',
      tone: 'four',
      className: 'bg-emerald-500/20 text-emerald-300 border-emerald-400/50 shadow-[0_0_12px_rgba(16,185,129,0.2)]',
    };
  }
  if (ball.runsBatter === 0) {
    return {
      label: '•',
      title: 'Dot ball',
      tone: 'dot',
      className: 'bg-slate-800/80 text-slate-400 border-slate-700',
    };
  }
  return {
    label: String(ball.runsBatter),
    title: `${ball.runsBatter} ${ball.runsBatter === 1 ? 'run' : 'runs'}`,
    tone: 'run',
    className: 'bg-slate-700/60 text-slate-100 border-slate-600/80',
  };
}

export function getBucketForRuns(totalRuns: number): PredictionBucket {
  if (totalRuns <= 5) {
    return '0-5';
  }
  if (totalRuns <= 10) {
    return '6-10';
  }
  return '11+';
}

export function scorePredictionBucket(predicted: PredictionBucket, actual: PredictionBucket): number {
  const distance = Math.abs(BUCKET_INDEX[predicted] - BUCKET_INDEX[actual]);
  if (distance === 0) {
    return 10;
  }
  if (distance === 1) {
    return 3;
  }
  return 0;
}

export type OverLockState = 'open' | 'live' | 'completed' | 'locked';

export interface OverStatusInfo {
  innings: 1 | 2;
  over: number; // 0-indexed
  state: OverLockState;
  legalBalls: number;
  totalRuns: number;
  actualBucket: PredictionBucket | null;
}

export function getOverStatus(
  match: MatchSummaryDto,
  balls: BallDto[],
  innings: 1 | 2,
  over: number,
  inningsScorecards: ScorecardDto[],
): OverStatusInfo {
  const cycleBalls = balls.filter((b) => b.cycleNumber === match.currentCycle);
  const inningsBalls = cycleBalls.filter((b) => b.innings === innings);
  const overBalls = inningsBalls.filter((b) => b.overNumber === over);
  const legalBalls = overBalls.filter((b) => b.isLegal).length;
  const totalRuns = overBalls.reduce((sum, b) => sum + b.totalRuns, 0);

  const inningsCard = inningsScorecards.find((sc) => sc.innings === innings);
  const maxLegalBalls = match.oversPerInnings * 6;
  const inningsWickets = inningsCard ? inningsCard.wickets : inningsBalls.filter((b) => b.isWicket).length;
  const inningsLegalBalls = inningsCard ? inningsCard.legalBalls : inningsBalls.filter((b) => b.isLegal).length;

  let inningsFinished = innings < match.currentInnings || inningsLegalBalls >= maxLegalBalls || inningsWickets >= 10;
  if (innings === 2 && !inningsFinished) {
    const inn1Card = inningsScorecards.find((sc) => sc.innings === 1);
    const inn1Runs = inn1Card ? inn1Card.totalRuns : cycleBalls.filter((b) => b.innings === 1).reduce((s, b) => s + b.totalRuns, 0);
    const inn2Runs = inningsCard ? inningsCard.totalRuns : inningsBalls.reduce((s, b) => s + b.totalRuns, 0);
    if (match.currentInnings === 2 && inn2Runs > inn1Runs && (inningsBalls.length > 0 || inn1Runs > 0)) {
      inningsFinished = true;
    }
  }

  const anyOverAtOrAfterStarted = inningsBalls.some((b) => b.overNumber >= over);

  let state: OverLockState;
  if (legalBalls >= 6 || (overBalls.length > 0 && inningsFinished)) {
    state = 'completed';
  } else if (match.status.toUpperCase() === 'COMPLETED' || inningsFinished) {
    state = 'locked';
  } else if (anyOverAtOrAfterStarted) {
    state = overBalls.length > 0 ? 'live' : 'locked';
  } else {
    state = 'open';
  }

  return {
    innings,
    over,
    state,
    legalBalls,
    totalRuns,
    actualBucket: state === 'completed' ? getBucketForRuns(totalRuns) : null,
  };
}

export interface PredictionOutcomePreview {
  status: 'pending' | 'exact' | 'adjacent' | 'miss' | 'duplicate_unknown';
  label: string;
  points: number | null;
  actualRuns: number | null;
  actualBucket: PredictionBucket | null;
}

export function evaluateLocalPrediction(
  record: LocalPredictionRecord,
  overInfo: OverStatusInfo,
): PredictionOutcomePreview {
  if (!record.bucket) {
    return {
      status: 'duplicate_unknown',
      label: overInfo.state === 'completed' ? 'Submitted (scored on server)' : 'Submitted',
      points: null,
      actualRuns: overInfo.actualBucket ? overInfo.totalRuns : null,
      actualBucket: overInfo.actualBucket,
    };
  }
  if (overInfo.state !== 'completed' || !overInfo.actualBucket) {
    return {
      status: 'pending',
      label: overInfo.state === 'live' ? 'In progress' : 'Pending',
      points: null,
      actualRuns: null,
      actualBucket: null,
    };
  }
  const pts = scorePredictionBucket(record.bucket, overInfo.actualBucket);
  if (pts === 10) {
    return {
      status: 'exact',
      label: 'Exact hit',
      points: 10,
      actualRuns: overInfo.totalRuns,
      actualBucket: overInfo.actualBucket,
    };
  }
  if (pts === 3) {
    return {
      status: 'adjacent',
      label: 'Adjacent',
      points: 3,
      actualRuns: overInfo.totalRuns,
      actualBucket: overInfo.actualBucket,
    };
  }
  return {
    status: 'miss',
    label: 'Missed',
    points: 0,
    actualRuns: overInfo.totalRuns,
    actualBucket: overInfo.actualBucket,
  };
}

export interface ChaseInfo {
  target: number;
  runsNeeded: number;
  ballsRemaining: number;
  requiredRunRate: number;
  achieved: boolean;
}

export function getChaseInfo(
  match: MatchSummaryDto,
  inningsScorecards: ScorecardDto[],
): ChaseInfo | null {
  if (match.currentInnings !== 2) {
    return null;
  }
  const inn1 = inningsScorecards.find((sc) => sc.innings === 1);
  const inn2 = inningsScorecards.find((sc) => sc.innings === 2) ?? match.scorecard;
  if (!inn1) {
    return null;
  }
  const target = inn1.totalRuns + 1;
  const maxLegalBalls = match.oversPerInnings * 6;
  const runsNeeded = Math.max(0, target - inn2.totalRuns);
  const ballsRemaining = Math.max(0, maxLegalBalls - inn2.legalBalls);
  const achieved = inn2.totalRuns >= target;
  const requiredRunRate =
    achieved || ballsRemaining === 0
      ? 0
      : Math.round(((runsNeeded * 6) / ballsRemaining) * 100) / 100;
  return {
    target,
    runsNeeded,
    ballsRemaining,
    requiredRunRate,
    achieved,
  };
}

export function getTeamShortCode(teamName: string): string {
  const words = teamName
    .trim()
    .split(/\s+/)
    .filter(Boolean);
  if (words.length === 0) {
    return 'TM';
  }
  if (words.length === 1) {
    return words[0].slice(0, 3).toUpperCase();
  }
  return words
    .map((w) => w[0])
    .join('')
    .slice(0, 3)
    .toUpperCase();
}
