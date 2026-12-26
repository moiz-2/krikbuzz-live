import { CheckCircle2, Clock, Lock, Target, Trophy } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { useAuth } from '../hooks/useAuth';
import { ApiError } from '../lib/api';
import { evaluateLocalPrediction, getOverStatus, PREDICTION_BUCKETS } from '../lib/cricket';
import type {
  BallDto,
  LeaderboardEntryDto,
  LocalPredictionRecord,
  MatchSummaryDto,
  PredictionBucket,
  ScorecardDto,
} from '../types/api';

interface PredictionsTabProps {
  match: MatchSummaryDto;
  inningsScorecards: ScorecardDto[];
  balls: BallDto[];
  predictions: LocalPredictionRecord[];
  leaderboard: LeaderboardEntryDto[];
  onPredictionRecorded: (record: LocalPredictionRecord) => void;
}

export function PredictionsTab({
  match,
  inningsScorecards,
  balls,
  predictions,
  leaderboard,
  onPredictionRecorded,
}: PredictionsTabProps) {
  const { user, requireAuth, api } = useAuth();

  const overOptions = useMemo(() => {
    const options: Array<{ innings: 1 | 2; over: number; info: ReturnType<typeof getOverStatus> }> = [];
    for (const innings of [1, 2] as const) {
      for (let over = 0; over < match.oversPerInnings; over++) {
        options.push({
          innings,
          over,
          info: getOverStatus(match, balls, innings, over, inningsScorecards),
        });
      }
    }
    return options;
  }, [match, balls, inningsScorecards]);

  const [selectedInnings, setSelectedInnings] = useState<1 | 2>(match.currentInnings === 2 ? 2 : 1);
  const [selectedOver, setSelectedOver] = useState<number>(0);
  const [selectedBucket, setSelectedBucket] = useState<PredictionBucket>('6-10');
  const [submitting, setSubmitting] = useState(false);
  const [feedback, setFeedback] = useState<{ tone: 'success' | 'warning' | 'error'; text: string } | null>(null);

  // Reset selection & feedback cleanly when switching matches or rolling into a new demo cycle.
  useEffect(() => {
    setSelectedInnings(match.currentInnings === 2 ? 2 : 1);
    setSelectedOver(0);
    setFeedback(null);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [match.id, match.currentCycle]);

  // Move selection to the first open over if the currently selected over is no longer open.
  useEffect(() => {
    const current = overOptions.find((o) => o.innings === selectedInnings && o.over === selectedOver);
    if (!current || current.info.state !== 'open') {
      const nextOpen = overOptions.find((o) => o.innings >= match.currentInnings && o.info.state === 'open');
      if (nextOpen) {
        setSelectedInnings(nextOpen.innings);
        setSelectedOver(nextOpen.over);
      }
    }
  }, [match.id, match.currentCycle, match.currentInnings, overOptions, selectedInnings, selectedOver]);

  const activeInningsOvers = useMemo(
    () => overOptions.filter((o) => o.innings === selectedInnings),
    [overOptions, selectedInnings],
  );

  const selectedOverInfo = useMemo(
    () => getOverStatus(match, balls, selectedInnings, selectedOver, inningsScorecards),
    [match, balls, selectedInnings, selectedOver, inningsScorecards],
  );

  const existingPrediction = useMemo(
    () =>
      predictions.find(
        (p) =>
          p.matchId === match.id &&
          p.cycleNumber === match.currentCycle &&
          p.innings === selectedInnings &&
          p.over === selectedOver,
      ),
    [predictions, match.id, match.currentCycle, selectedInnings, selectedOver],
  );

  const currentCyclePredictions = useMemo(
    () =>
      predictions
        .filter((p) => p.matchId === match.id && p.cycleNumber === match.currentCycle)
        .sort((a, b) => a.innings - b.innings || a.over - b.over),
    [predictions, match.id, match.currentCycle],
  );

  const canSubmit = selectedOverInfo.state === 'open' && !existingPrediction && !submitting;

  const handleSubmit = async () => {
    setFeedback(null);
    if (!requireAuth('Sign in to submit an over runs prediction and climb the leaderboard.')) {
      return;
    }
    if (selectedOverInfo.state !== 'open') {
      setFeedback({ tone: 'warning', text: 'Predictions for this over are locked once the over starts.' });
      return;
    }
    if (existingPrediction) {
      setFeedback({ tone: 'warning', text: 'You already submitted a prediction for this over.' });
      return;
    }

    setSubmitting(true);
    try {
      const response = await api.createPrediction(match.id, {
        innings: selectedInnings,
        over: selectedOver,
        bucket: selectedBucket,
      });
      onPredictionRecorded({
        id: response.id,
        matchId: response.matchId,
        cycleNumber: match.currentCycle,
        innings: response.innings as 1 | 2,
        over: response.over,
        bucket: response.bucket,
        createdAt: response.createdAt,
      });
      setFeedback({
        tone: 'success',
        text: `Locked in ${response.bucket} runs for Inn ${response.innings} · Over ${response.over + 1}.`,
      });
    } catch (err) {
      if (err instanceof ApiError) {
        if (err.status === 409) {
          const isDuplicate = err.message.toLowerCase().includes('already');
          if (isDuplicate) {
            onPredictionRecorded({
              matchId: match.id,
              cycleNumber: match.currentCycle,
              innings: selectedInnings,
              over: selectedOver,
              bucket: null,
              duplicateOnly: true,
              createdAt: new Date().toISOString(),
            });
          }
          setFeedback({ tone: 'warning', text: err.message });
        } else {
          setFeedback({ tone: 'error', text: err.message });
        }
      } else {
        setFeedback({ tone: 'error', text: 'Could not submit prediction. Please try again.' });
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="space-y-4">
      {/* Predict Card */}
      <div className="rounded-xl border border-pitch-border bg-pitch-elevated/45 p-3.5">
        <div className="flex items-start justify-between gap-2">
          <div>
            <h3 className="flex items-center gap-1.5 text-sm font-bold text-white">
              <Target className="h-4 w-4 text-emerald-400" />
              Over Runs Prediction
            </h3>
            <p className="mt-0.5 text-[11px] text-slate-400">
              <span className="font-semibold text-emerald-300">10 pts</span> exact ·{' '}
              <span className="font-semibold text-amber-300">3 pts</span> adjacent ·{' '}
              <span className="text-slate-500">0 pts</span> miss
            </p>
          </div>
          <span
            className={`inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[10px] font-bold uppercase tracking-wider ${
              selectedOverInfo.state === 'open'
                ? 'border border-emerald-500/40 bg-emerald-500/15 text-emerald-300'
                : selectedOverInfo.state === 'live'
                  ? 'border border-amber-500/40 bg-amber-500/15 text-amber-300'
                  : 'border border-slate-600 bg-slate-800 text-slate-400'
            }`}
          >
            {selectedOverInfo.state === 'open' ? (
              <>
                <Clock className="h-2.5 w-2.5" /> Open
              </>
            ) : (
              <>
                <Lock className="h-2.5 w-2.5" />{' '}
                {selectedOverInfo.state === 'live'
                  ? 'Live · Locked'
                  : selectedOverInfo.state === 'completed'
                    ? 'Completed'
                    : 'Locked'}
              </>
            )}
          </span>
        </div>

        {/* Innings selector */}
        <div className="mt-3 flex items-center gap-1.5">
          {([1, 2] as const).map((inn) => (
            <button
              key={inn}
              type="button"
              onClick={() => {
                setSelectedInnings(inn);
                setFeedback(null);
              }}
              className={`rounded-lg px-2.5 py-1 text-xs font-semibold transition ${
                selectedInnings === inn
                  ? 'border border-emerald-500/50 bg-emerald-500/15 text-emerald-300'
                  : 'border border-pitch-border bg-pitch-surface text-slate-400 hover:text-slate-200'
              }`}
            >
              Innings {inn}
            </button>
          ))}
        </div>

        {/* Over chips */}
        <div className="scrollbar-thin mt-2.5 flex gap-1.5 overflow-x-auto pb-1">
          {activeInningsOvers.map(({ over, info }) => {
            const hasPick = currentCyclePredictions.some(
              (p) => p.innings === selectedInnings && p.over === over,
            );
            const active = selectedOver === over;
            return (
              <button
                key={over}
                type="button"
                onClick={() => {
                  setSelectedOver(over);
                  setFeedback(null);
                }}
                className={`flex shrink-0 flex-col items-center rounded-lg border px-2.5 py-1.5 text-xs tabular-nums transition ${
                  active
                    ? 'border-emerald-400 bg-emerald-500/20 text-white'
                    : 'border-pitch-border bg-pitch-surface text-slate-300 hover:border-slate-500'
                }`}
              >
                <span className="font-bold">Ov {over + 1}</span>
                <span
                  className={`mt-0.5 text-[9px] font-semibold uppercase ${
                    hasPick
                      ? 'text-sky-300'
                      : info.state === 'open'
                        ? 'text-emerald-400'
                        : info.state === 'live'
                          ? 'text-amber-300'
                          : 'text-slate-500'
                  }`}
                >
                  {hasPick ? 'Picked' : info.state}
                </span>
              </button>
            );
          })}
        </div>

        {/* Bucket buttons */}
        <div className="mt-3 grid grid-cols-3 gap-2">
          {PREDICTION_BUCKETS.map((bucket) => {
            const active = selectedBucket === bucket;
            return (
              <button
                key={bucket}
                type="button"
                onClick={() => setSelectedBucket(bucket)}
                disabled={selectedOverInfo.state !== 'open' || Boolean(existingPrediction)}
                className={`rounded-xl border py-2.5 text-center text-sm font-bold tabular-nums transition disabled:cursor-not-allowed disabled:opacity-45 ${
                  active
                    ? 'border-emerald-400 bg-emerald-500/20 text-emerald-200 ring-1 ring-emerald-500/40'
                    : 'border-pitch-border bg-pitch-surface text-slate-200 hover:border-slate-500'
                }`}
              >
                <div>{bucket}</div>
                <div className="text-[10px] font-normal text-slate-400">runs</div>
              </button>
            );
          })}
        </div>

        <button
          type="button"
          onClick={() => void handleSubmit()}
          disabled={user ? !canSubmit : false}
          className="mt-3 w-full rounded-xl bg-emerald-500 py-2 text-xs font-bold text-slate-950 transition hover:bg-emerald-400 disabled:cursor-not-allowed disabled:bg-slate-700 disabled:text-slate-400"
        >
          {submitting
            ? 'Submitting…'
            : existingPrediction
              ? `Predicted Inn ${selectedInnings} · Ov ${selectedOver + 1}`
              : selectedOverInfo.state !== 'open'
                ? `Over ${selectedOver + 1} is locked`
                : `Predict ${selectedBucket} runs (Inn ${selectedInnings} · Ov ${selectedOver + 1})`}
        </button>

        {feedback ? (
          <div
            className={`mt-2.5 rounded-lg border px-3 py-2 text-xs ${
              feedback.tone === 'success'
                ? 'border-emerald-500/35 bg-emerald-500/12 text-emerald-200'
                : feedback.tone === 'warning'
                  ? 'border-amber-500/35 bg-amber-500/12 text-amber-200'
                  : 'border-red-500/35 bg-red-500/12 text-red-200'
            }`}
          >
            {feedback.text}
          </div>
        ) : null}
      </div>

      {/* My Predictions (current cycle only) */}
      <div className="rounded-xl border border-pitch-border bg-pitch-surface/60 p-3.5">
        <div className="mb-2 flex items-center justify-between">
          <h4 className="flex items-center gap-1.5 text-xs font-bold uppercase tracking-wider text-slate-300">
            <CheckCircle2 className="h-3.5 w-3.5 text-sky-400" />
            My Picks (Cycle {match.currentCycle})
          </h4>
          <span className="text-[11px] text-slate-500 tabular-nums">{currentCyclePredictions.length}</span>
        </div>

        {!user ? (
          <p className="text-xs text-slate-500">Sign in to track your predictions for this cycle.</p>
        ) : currentCyclePredictions.length === 0 ? (
          <p className="text-xs text-slate-500">No picks placed yet for Cycle {match.currentCycle}.</p>
        ) : (
          <div className="space-y-1.5">
            {currentCyclePredictions.map((record) => {
              const info = getOverStatus(match, balls, record.innings, record.over, inningsScorecards);
              const evalResult = evaluateLocalPrediction(record, info);
              return (
                <div
                  key={`${record.cycleNumber}-${record.innings}-${record.over}`}
                  className="flex items-center justify-between rounded-lg border border-pitch-border/70 bg-pitch-bg/60 px-2.5 py-2 text-xs"
                >
                  <div className="tabular-nums">
                    <span className="font-semibold text-slate-100">
                      Inn {record.innings} · Ov {record.over + 1}
                    </span>
                    <span className="ml-2 rounded bg-pitch-elevated px-1.5 py-0.5 font-bold text-slate-200">
                      {record.bucket ?? 'Placed'}
                    </span>
                    {evalResult.actualRuns !== null ? (
                      <span className="ml-2 text-[11px] text-slate-400">
                        Actual: {evalResult.actualRuns} ({evalResult.actualBucket})
                      </span>
                    ) : null}
                  </div>
                  <span
                    className={`rounded-full px-2 py-0.5 text-[10px] font-bold tabular-nums ${
                      evalResult.status === 'exact'
                        ? 'bg-emerald-500/20 text-emerald-300'
                        : evalResult.status === 'adjacent'
                          ? 'bg-amber-500/20 text-amber-300'
                          : evalResult.status === 'miss'
                            ? 'bg-slate-700 text-slate-400'
                            : 'bg-sky-500/15 text-sky-300'
                    }`}
                  >
                    {evalResult.points !== null
                      ? `${evalResult.label} +${evalResult.points}`
                      : evalResult.label}
                  </span>
                </div>
              );
            })}
          </div>
        )}
      </div>

      {/* Live Leaderboard */}
      <div className="rounded-xl border border-pitch-border bg-pitch-surface/60 p-3.5">
        <div className="mb-2.5 flex items-center justify-between">
          <h4 className="flex items-center gap-1.5 text-xs font-bold uppercase tracking-wider text-slate-300">
            <Trophy className="h-3.5 w-3.5 text-amber-400" />
            Live Leaderboard
          </h4>
          <span className="text-[10px] text-slate-500">Updates after each over</span>
        </div>

        {leaderboard.length === 0 ? (
          <p className="py-4 text-center text-xs text-slate-500">
            No scored predictions yet. Place a pick before an over starts!
          </p>
        ) : (
          <div className="overflow-hidden rounded-lg border border-pitch-border/70">
            <table className="w-full text-left text-xs">
              <thead className="bg-pitch-elevated/80 text-[10px] uppercase tracking-wider text-slate-400">
                <tr>
                  <th className="px-2.5 py-2">#</th>
                  <th className="px-2 py-2">Fan</th>
                  <th className="px-2 py-2 text-right">Exact</th>
                  <th className="px-2.5 py-2 text-right">Pts</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-pitch-border/50 tabular-nums">
                {leaderboard.map((entry) => {
                  const isMe = user?.id === entry.userId;
                  return (
                    <tr
                      key={entry.userId}
                      className={isMe ? 'bg-emerald-500/12' : 'hover:bg-pitch-elevated/30'}
                    >
                      <td className="px-2.5 py-2 font-bold text-slate-300">
                        {entry.rank === 1 ? '🥇' : entry.rank === 2 ? '🥈' : entry.rank === 3 ? '🥉' : entry.rank}
                      </td>
                      <td className="px-2 py-2 font-medium text-slate-100">
                        {entry.name}
                        {isMe ? (
                          <span className="ml-1.5 rounded bg-emerald-500/20 px-1 py-0.5 text-[9px] font-bold uppercase text-emerald-300">
                            You
                          </span>
                        ) : null}
                      </td>
                      <td className="px-2 py-2 text-right text-slate-400">{entry.correctPredictions}</td>
                      <td className="px-2.5 py-2 text-right font-extrabold text-emerald-300">{entry.points}</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </div>
  );
}
