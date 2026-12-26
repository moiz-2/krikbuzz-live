import { Sparkles, Volume2, VolumeX } from 'lucide-react';
import { useMemo } from 'react';
import { formatBallLabel, formatExtraLong, getBallBadge } from '../lib/cricket';
import type { BallDto } from '../types/api';

interface CommentaryFeedProps {
  balls: BallDto[];
  recentlyUpdatedSeqs: Set<number>;
  speechSupported: boolean;
  speechEnabled: boolean;
  onToggleSpeech: () => void;
}

export function CommentaryFeed({
  balls,
  recentlyUpdatedSeqs,
  speechSupported,
  speechEnabled,
  onToggleSpeech,
}: CommentaryFeedProps) {
  // Newest deliveries first.
  const orderedBalls = useMemo(() => [...balls].sort((a, b) => b.seq - a.seq), [balls]);

  return (
    <section className="flex flex-col rounded-2xl border border-pitch-border bg-pitch-surface shadow-lg shadow-black/20">
      <div className="flex items-center justify-between gap-2 border-b border-pitch-border px-4 py-3">
        <div className="flex items-center gap-2">
          <Sparkles className="h-4 w-4 text-sky-400" />
          <h2 className="text-sm font-bold text-white">Ball-by-Ball Commentary</h2>
          <span className="rounded-full bg-pitch-elevated px-2 py-0.5 text-[10px] font-semibold text-slate-400 tabular-nums">
            {orderedBalls.length}
          </span>
        </div>

        {speechSupported ? (
          <button
            type="button"
            onClick={onToggleSpeech}
            className={`inline-flex items-center gap-1.5 rounded-lg border px-2.5 py-1 text-xs font-semibold transition ${
              speechEnabled
                ? 'border-emerald-500/50 bg-emerald-500/15 text-emerald-300'
                : 'border-pitch-border bg-pitch-elevated/70 text-slate-300 hover:border-slate-500 hover:text-white'
            }`}
            title={speechEnabled ? 'Stop reading live commentary aloud' : 'Read incoming AI commentary aloud'}
            aria-pressed={speechEnabled}
          >
            {speechEnabled ? <Volume2 className="h-3.5 w-3.5" /> : <VolumeX className="h-3.5 w-3.5" />}
            <span>{speechEnabled ? 'Voice On' : 'Read Aloud'}</span>
          </button>
        ) : null}
      </div>

      <div className="scrollbar-thin max-h-[580px] divide-y divide-pitch-border/60 overflow-y-auto lg:max-h-[640px]">
        {orderedBalls.length === 0 ? (
          <div className="px-4 py-12 text-center">
            <div className="mx-auto mb-2 flex h-10 w-10 items-center justify-center rounded-full border border-pitch-border bg-pitch-elevated">
              <Sparkles className="h-4 w-4 text-slate-400" />
            </div>
            <p className="text-sm font-medium text-slate-300">No deliveries yet in this cycle</p>
            <p className="mt-1 text-xs text-slate-500">
              Live balls and async AI commentary will appear here as they are bowled.
            </p>
          </div>
        ) : (
          orderedBalls.map((ball, index) => {
            const badge = getBallBadge(ball);
            const hasCommentary = Boolean(ball.commentary && ball.commentary.trim().length > 0);
            const isFreshCommentary = recentlyUpdatedSeqs.has(ball.seq);
            const isOverBoundary =
              index < orderedBalls.length - 1 &&
              (orderedBalls[index + 1].overNumber !== ball.overNumber ||
                orderedBalls[index + 1].innings !== ball.innings);

            return (
              <div key={`${ball.cycleNumber}-${ball.seq}`}>
                <article
                  className={`flex gap-3 px-4 py-3 transition ${index === 0 ? 'animate-ball-pop' : ''} ${
                    isFreshCommentary ? 'animate-commentary-reveal' : 'hover:bg-pitch-elevated/30'
                  }`}
                >
                  {/* Over.ball & Outcome Badge */}
                  <div className="flex w-12 shrink-0 flex-col items-center gap-1.5 pt-0.5">
                    <span className="text-xs font-semibold text-slate-400 tabular-nums">
                      {formatBallLabel(ball)}
                    </span>
                    <span
                      className={`inline-flex h-8 min-w-[2.25rem] items-center justify-center rounded-lg border px-1.5 text-xs font-extrabold tabular-nums ${badge.className}`}
                      title={badge.title}
                    >
                      {badge.label}
                    </span>
                  </div>

                  {/* Body */}
                  <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center justify-between gap-1.5">
                      <p className="text-xs font-semibold text-slate-200 sm:text-sm">
                        {ball.bowler}{' '}
                        <span className="font-normal text-slate-500">to</span>{' '}
                        {ball.batter}
                      </p>
                      <div className="flex items-center gap-1.5 text-[10px] font-semibold uppercase tracking-wide">
                        <span className="rounded bg-pitch-elevated px-1.5 py-0.5 text-slate-400 tabular-nums">
                          Inn {ball.innings}
                        </span>
                        {ball.extraType ? (
                          <span className="rounded bg-amber-500/15 px-1.5 py-0.5 text-amber-300">
                            {formatExtraLong(ball.extraType)}
                          </span>
                        ) : null}
                        {ball.isWicket ? (
                          <span className="rounded bg-red-500/20 px-1.5 py-0.5 text-red-300">
                            {ball.wicketType || 'Wicket'}
                          </span>
                        ) : null}
                      </div>
                    </div>

                    {/* Async AI Commentary Slot */}
                    <div className="mt-1.5">
                      {hasCommentary ? (
                        <p className="text-xs leading-relaxed text-slate-300 sm:text-[13px]">
                          {ball.commentary}
                          {isFreshCommentary ? (
                            <span className="ml-2 inline-flex items-center gap-0.5 rounded bg-sky-500/20 px-1.5 py-0.5 align-middle text-[9px] font-bold uppercase tracking-wider text-sky-300">
                              <Sparkles className="h-2.5 w-2.5" />
                              AI
                            </span>
                          ) : null}
                        </p>
                      ) : (
                        <div className="inline-flex items-center gap-2 rounded-md border border-sky-500/15 bg-sky-500/5 px-2 py-1 text-[11px] text-sky-300/80">
                          <span className="h-1.5 w-1.5 animate-pulse rounded-full bg-sky-400" />
                          <span>Generating AI commentary…</span>
                        </div>
                      )}
                    </div>
                  </div>
                </article>

                {isOverBoundary && ball.ballInOver === 6 && ball.isLegal ? (
                  <div className="flex items-center gap-2 bg-[#0D151E] px-4 py-1.5 text-[10px] font-semibold uppercase tracking-widest text-slate-500">
                    <span className="h-px flex-1 bg-pitch-border" />
                    <span className="tabular-nums">End of Over {ball.overNumber + 1}</span>
                    <span className="h-px flex-1 bg-pitch-border" />
                  </div>
                ) : null}
              </div>
            );
          })
        )}
      </div>
    </section>
  );
}
