import { ChevronDown, ChevronUp, Radio, Trophy } from 'lucide-react';
import { useMemo, useState } from 'react';
import { formatBallLabel, getBallBadge, getChaseInfo, getTeamShortCode } from '../lib/cricket';
import type { BallDto, MatchSummaryDto, ScorecardDto } from '../types/api';
import { StatsPanel } from './StatsPanel';

interface ScorecardHeaderProps {
  match: MatchSummaryDto;
  inningsScorecards: ScorecardDto[];
  balls: BallDto[];
  cycleResetNotice: string | null;
}

export function ScorecardHeader({ match, inningsScorecards, balls, cycleResetNotice }: ScorecardHeaderProps) {
  const [statsExpanded, setStatsExpanded] = useState(false);

  const currentCard = useMemo(() => {
    return (
      inningsScorecards.find((sc) => sc.innings === match.currentInnings) ??
      match.scorecard
    );
  }, [inningsScorecards, match.currentInnings, match.scorecard]);

  const inn1Card = useMemo(
    () => inningsScorecards.find((sc) => sc.innings === 1),
    [inningsScorecards],
  );

  const chase = useMemo(
    () => getChaseInfo(match, inningsScorecards),
    [match, inningsScorecards],
  );

  const recentBalls = useMemo(() => {
    if (balls.length > 0) {
      return balls.slice(-12);
    }
    return (currentCard?.recentBalls ?? []).slice(-12);
  }, [balls, currentCard?.recentBalls]);

  const battingTeam = match.currentInnings === 1 ? match.teamA : match.teamB;
  const bowlingTeam = match.currentInnings === 1 ? match.teamB : match.teamA;
  const isCompleted = match.status.toUpperCase() === 'COMPLETED';

  return (
    <section className="overflow-hidden rounded-2xl border border-pitch-border bg-gradient-to-br from-[#111C28] via-pitch-surface to-[#0E1721] shadow-xl shadow-black/30">
      {cycleResetNotice ? (
        <div
          role="status"
          className="border-b border-sky-500/30 bg-sky-500/12 px-4 py-2 text-xs font-medium text-sky-200"
        >
          {cycleResetNotice}
        </div>
      ) : null}

      <div className="p-4 sm:p-5">
        {/* Title & Status row */}
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2 min-w-0">
            <span
              className={`inline-flex shrink-0 items-center gap-1 rounded-full px-2 py-0.5 text-[11px] font-bold uppercase tracking-wider ${
                isCompleted
                  ? 'border border-slate-600 bg-slate-800 text-slate-300'
                  : 'border border-emerald-500/40 bg-emerald-500/15 text-emerald-300'
              }`}
            >
              {isCompleted ? <Trophy className="h-3 w-3" /> : <Radio className="h-3 w-3" />}
              {match.status}
            </span>
            <h1 className="truncate text-xs font-medium text-slate-300 sm:text-sm">{match.title}</h1>
          </div>
          <div className="flex items-center gap-2 text-[11px] font-medium text-slate-400 tabular-nums">
            <span>Inn {match.currentInnings}</span>
            <span className="text-slate-600">•</span>
            <span>{match.oversPerInnings} overs</span>
            {match.currentCycle > 1 ? (
              <>
                <span className="text-slate-600">•</span>
                <span className="rounded bg-pitch-elevated px-1.5 py-0.5 text-slate-300">
                  Cycle {match.currentCycle}
                </span>
              </>
            ) : null}
          </div>
        </div>

        {/* Main Score Row */}
        <div className="mt-4 flex flex-wrap items-end justify-between gap-4">
          <div className="flex items-center gap-3.5">
            <div className="flex h-12 w-12 shrink-0 items-center justify-center rounded-xl border border-emerald-500/30 bg-emerald-500/10 text-sm font-black tracking-wider text-emerald-300">
              {getTeamShortCode(battingTeam)}
            </div>
            <div>
              <div className="text-xs font-semibold uppercase tracking-wider text-emerald-400">
                {battingTeam} batting
              </div>
              <div className="mt-0.5 flex items-baseline gap-2.5">
                <span className="text-4xl font-extrabold tracking-tight text-white tabular-nums sm:text-5xl">
                  {currentCard.totalRuns}/{currentCard.wickets}
                </span>
                <span className="text-base font-semibold text-slate-300 tabular-nums sm:text-lg">
                  ({currentCard.oversDisplay} ov)
                </span>
              </div>
            </div>
          </div>

          {/* Metrics pills */}
          <div className="flex flex-wrap items-center gap-2">
            <div className="rounded-xl border border-pitch-border bg-pitch-bg/70 px-3 py-2 text-center">
              <div className="text-[10px] font-semibold uppercase tracking-wider text-slate-400">CRR</div>
              <div className="mt-0.5 text-base font-bold text-white tabular-nums">
                {currentCard.currentRunRate.toFixed(2)}
              </div>
            </div>
            {chase ? (
              <>
                <div className="rounded-xl border border-pitch-border bg-pitch-bg/70 px-3 py-2 text-center">
                  <div className="text-[10px] font-semibold uppercase tracking-wider text-slate-400">Target</div>
                  <div className="mt-0.5 text-base font-bold text-amber-300 tabular-nums">{chase.target}</div>
                </div>
                {!chase.achieved ? (
                  <div className="rounded-xl border border-pitch-border bg-pitch-bg/70 px-3 py-2 text-center">
                    <div className="text-[10px] font-semibold uppercase tracking-wider text-slate-400">RRR</div>
                    <div className="mt-0.5 text-base font-bold text-sky-300 tabular-nums">
                      {chase.requiredRunRate.toFixed(2)}
                    </div>
                  </div>
                ) : null}
              </>
            ) : (
              <div className="rounded-xl border border-pitch-border bg-pitch-bg/70 px-3 py-2 text-center">
                <div className="text-[10px] font-semibold uppercase tracking-wider text-slate-400">Bowling</div>
                <div className="mt-0.5 text-sm font-semibold text-slate-200">{getTeamShortCode(bowlingTeam)}</div>
              </div>
            )}
          </div>
        </div>

        {/* Innings 1 / Chase Banner */}
        {chase ? (
          <div className="mt-3 flex flex-wrap items-center justify-between gap-2 rounded-xl border border-amber-500/25 bg-amber-500/8 px-3 py-2 text-xs">
            <span className="font-medium text-amber-200 tabular-nums">
              {chase.achieved
                ? `${battingTeam} chased down ${chase.target}!`
                : `${battingTeam} need ${chase.runsNeeded} ${chase.runsNeeded === 1 ? 'run' : 'runs'} from ${chase.ballsRemaining} ${chase.ballsRemaining === 1 ? 'ball' : 'balls'}`}
            </span>
            {inn1Card ? (
              <span className="text-slate-400 tabular-nums">
                {match.teamA}: {inn1Card.totalRuns}/{inn1Card.wickets} ({inn1Card.oversDisplay})
              </span>
            ) : null}
          </div>
        ) : null}

        {/* Recent Balls Strip */}
        <div className="mt-4 border-t border-pitch-border/70 pt-3">
          <div className="flex items-center justify-between gap-2 mb-2">
            <span className="text-[11px] font-semibold uppercase tracking-wider text-slate-400">
              Recent Balls
            </span>
            <button
              type="button"
              onClick={() => setStatsExpanded((prev) => !prev)}
              className="inline-flex items-center gap-1 rounded-md px-2 py-0.5 text-[11px] font-semibold text-emerald-400 transition hover:bg-emerald-500/10"
            >
              <span>{statsExpanded ? 'Hide Scorecard' : 'Batting & Bowling'}</span>
              {statsExpanded ? <ChevronUp className="h-3.5 w-3.5" /> : <ChevronDown className="h-3.5 w-3.5" />}
            </button>
          </div>

          {recentBalls.length === 0 ? (
            <div className="text-xs text-slate-500">Waiting for first delivery…</div>
          ) : (
            <div className="scrollbar-thin flex items-center gap-1.5 overflow-x-auto pb-1">
              {recentBalls.map((ball) => {
                const badge = getBallBadge(ball);
                return (
                  <div
                    key={ball.seq}
                    title={`${formatBallLabel(ball)} — ${ball.bowler} to ${ball.batter}: ${badge.title}`}
                    className={`flex h-9 min-w-[2.25rem] shrink-0 flex-col items-center justify-center rounded-lg border px-1.5 tabular-nums transition ${badge.className}`}
                  >
                    <span className="text-xs font-bold leading-none">{badge.label}</span>
                    <span className="mt-0.5 text-[9px] leading-none opacity-70">{formatBallLabel(ball)}</span>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </div>

      {statsExpanded ? <StatsPanel scorecard={currentCard} inningsScorecards={inningsScorecards} /> : null}
    </section>
  );
}
