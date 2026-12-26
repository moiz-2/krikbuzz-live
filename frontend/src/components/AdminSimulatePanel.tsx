import { Dices, Shield, X, Zap } from 'lucide-react';
import { useState, type FormEvent } from 'react';
import { useAuth } from '../hooks/useAuth';
import { ApiError } from '../lib/api';
import type { ExtraTypeValue, SimulateDeliveryRequest, SimulateDeliveryResponse } from '../types/api';

interface AdminSimulatePanelProps {
  open: boolean;
  matchId: string;
  onClose: () => void;
  onSimulated: (response: SimulateDeliveryResponse) => void;
}

export function AdminSimulatePanel({ open, matchId, onClose, onSimulated }: AdminSimulatePanelProps) {
  const { isAdmin, api } = useAuth();
  const [batter, setBatter] = useState('');
  const [bowler, setBowler] = useState('');
  const [runsBatter, setRunsBatter] = useState<string>('0');
  const [extraType, setExtraType] = useState<string>('');
  const [extras, setExtras] = useState<string>('0');
  const [isWicket, setIsWicket] = useState(false);
  const [wicketType, setWicketType] = useState('');
  const [commentary, setCommentary] = useState('');
  const [busy, setBusy] = useState(false);
  const [statusMsg, setStatusMsg] = useState<{ tone: 'ok' | 'err'; text: string } | null>(null);

  if (!open || !isAdmin) {
    return null;
  }

  const runSimulate = async (payload?: SimulateDeliveryRequest) => {
    setBusy(true);
    setStatusMsg(null);
    try {
      const response = await api.simulateDelivery(matchId, payload);
      onSimulated(response);
      setStatusMsg({
        tone: 'ok',
        text: `Bowled seq #${response.ball.seq} (${response.ball.overNumber}.${response.ball.ballInOver}) — ${response.ball.totalRuns} run${response.ball.totalRuns === 1 ? '' : 's'}${response.ball.isWicket ? ' · WICKET' : ''}`,
      });
    } catch (err) {
      const message = err instanceof ApiError ? err.message : 'Simulation failed.';
      setStatusMsg({ tone: 'err', text: message });
    } finally {
      setBusy(false);
    }
  };

  const handleManualSubmit = (e: FormEvent) => {
    e.preventDefault();
    const parsedRuns = Number.parseInt(runsBatter, 10);
    const parsedExtras = Number.parseInt(extras, 10);
    const payload: SimulateDeliveryRequest = {
      runsBatter: Number.isNaN(parsedRuns) ? 0 : Math.max(0, parsedRuns),
      extras: Number.isNaN(parsedExtras) ? 0 : Math.max(0, parsedExtras),
      isWicket,
    };
    if (batter.trim()) payload.batter = batter.trim();
    if (bowler.trim()) payload.bowler = bowler.trim();
    if (extraType) payload.extraType = extraType as ExtraTypeValue;
    if (isWicket && wicketType.trim()) payload.wicketType = wicketType.trim();
    if (commentary.trim()) payload.commentary = commentary.trim();
    void runSimulate(payload);
  };

  return (
    <div
      className="fixed inset-0 z-50 flex justify-end bg-black/60 backdrop-blur-sm"
      role="dialog"
      aria-modal="true"
      aria-label="Admin Simulation Controls"
      onClick={onClose}
    >
      <div
        className="flex h-full w-full max-w-sm flex-col border-l border-pitch-border bg-[#0F1722] shadow-2xl"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between border-b border-pitch-border px-4 py-3.5">
          <div className="flex items-center gap-2">
            <span className="flex h-8 w-8 items-center justify-center rounded-lg bg-amber-500/15 text-amber-300">
              <Shield className="h-4 w-4" />
            </span>
            <div>
              <h2 className="text-sm font-bold text-white">Admin Simulator</h2>
              <p className="text-[11px] text-slate-400">Match: {matchId}</p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="rounded-lg p-1.5 text-slate-400 hover:bg-pitch-elevated hover:text-white"
            aria-label="Close admin panel"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="scrollbar-thin flex-1 space-y-4 overflow-y-auto p-4">
          <div className="rounded-xl border border-amber-500/30 bg-amber-500/10 p-3">
            <p className="text-xs text-amber-100">
              Trigger a server-generated delivery immediately using the match engine.
            </p>
            <button
              type="button"
              disabled={busy}
              onClick={() => void runSimulate({})}
              className="mt-2.5 flex w-full items-center justify-center gap-1.5 rounded-xl bg-amber-400 py-2 text-xs font-bold text-slate-950 transition hover:bg-amber-300 disabled:opacity-60"
            >
              <Dices className="h-4 w-4" />
              <span>{busy ? 'Bowling…' : 'Bowl Random Delivery'}</span>
            </button>
          </div>

          <form onSubmit={handleManualSubmit} className="space-y-3 rounded-xl border border-pitch-border bg-pitch-surface/60 p-3.5">
            <div className="flex items-center gap-1.5 text-xs font-bold uppercase tracking-wider text-slate-300">
              <Zap className="h-3.5 w-3.5 text-emerald-400" />
              Manual Delivery
            </div>

            <div className="grid grid-cols-2 gap-2">
              <div>
                <label className="mb-1 block text-[11px] text-slate-400">Batter (optional)</label>
                <input
                  type="text"
                  value={batter}
                  onChange={(e) => setBatter(e.target.value)}
                  placeholder="Auto"
                  className="w-full rounded-lg border border-pitch-border bg-pitch-bg px-2.5 py-1.5 text-xs text-white placeholder-slate-500 outline-none focus:border-emerald-500/70"
                />
              </div>
              <div>
                <label className="mb-1 block text-[11px] text-slate-400">Bowler (optional)</label>
                <input
                  type="text"
                  value={bowler}
                  onChange={(e) => setBowler(e.target.value)}
                  placeholder="Auto"
                  className="w-full rounded-lg border border-pitch-border bg-pitch-bg px-2.5 py-1.5 text-xs text-white placeholder-slate-500 outline-none focus:border-emerald-500/70"
                />
              </div>
            </div>

            <div className="grid grid-cols-2 gap-2">
              <div>
                <label className="mb-1 block text-[11px] text-slate-400">Runs off bat</label>
                <input
                  type="number"
                  min={0}
                  max={6}
                  value={runsBatter}
                  onChange={(e) => setRunsBatter(e.target.value)}
                  className="w-full rounded-lg border border-pitch-border bg-pitch-bg px-2.5 py-1.5 text-xs text-white tabular-nums outline-none focus:border-emerald-500/70"
                />
              </div>
              <div>
                <label className="mb-1 block text-[11px] text-slate-400">Extras</label>
                <input
                  type="number"
                  min={0}
                  max={6}
                  value={extras}
                  onChange={(e) => setExtras(e.target.value)}
                  className="w-full rounded-lg border border-pitch-border bg-pitch-bg px-2.5 py-1.5 text-xs text-white tabular-nums outline-none focus:border-emerald-500/70"
                />
              </div>
            </div>

            <div>
              <label className="mb-1 block text-[11px] text-slate-400">Extra type</label>
              <select
                value={extraType}
                onChange={(e) => {
                  const val = e.target.value;
                  setExtraType(val);
                  if ((val === 'WIDE' || val === 'NO_BALL') && extras === '0') {
                    setExtras('1');
                  }
                }}
                className="w-full rounded-lg border border-pitch-border bg-pitch-bg px-2.5 py-1.5 text-xs text-white outline-none focus:border-emerald-500/70"
              >
                <option value="">None (Legal delivery)</option>
                <option value="WIDE">WIDE (Illegal)</option>
                <option value="NO_BALL">NO_BALL (Illegal)</option>
                <option value="BYE">BYE (Legal)</option>
                <option value="LEG_BYE">LEG_BYE (Legal)</option>
              </select>
            </div>

            <div className="flex items-center gap-2">
              <input
                id="admin-wicket"
                type="checkbox"
                checked={isWicket}
                onChange={(e) => setIsWicket(e.target.checked)}
                className="h-4 w-4 rounded border-pitch-border bg-pitch-bg accent-red-500"
              />
              <label htmlFor="admin-wicket" className="text-xs font-medium text-slate-200">
                Wicket on this ball
              </label>
            </div>

            {isWicket ? (
              <div>
                <label className="mb-1 block text-[11px] text-slate-400">Wicket type (optional)</label>
                <input
                  type="text"
                  value={wicketType}
                  onChange={(e) => setWicketType(e.target.value)}
                  placeholder="BOWLED / CAUGHT / LBW / RUN_OUT"
                  className="w-full rounded-lg border border-pitch-border bg-pitch-bg px-2.5 py-1.5 text-xs text-white placeholder-slate-500 outline-none focus:border-emerald-500/70"
                />
              </div>
            ) : null}

            <div>
              <label className="mb-1 block text-[11px] text-slate-400">Commentary override (optional)</label>
              <textarea
                rows={2}
                value={commentary}
                onChange={(e) => setCommentary(e.target.value)}
                placeholder="Leave blank to trigger async AI commentary"
                className="w-full resize-none rounded-lg border border-pitch-border bg-pitch-bg px-2.5 py-1.5 text-xs text-white placeholder-slate-500 outline-none focus:border-emerald-500/70"
              />
            </div>

            <button
              type="submit"
              disabled={busy}
              className="w-full rounded-xl bg-emerald-500 py-2 text-xs font-bold text-slate-950 transition hover:bg-emerald-400 disabled:opacity-60"
            >
              {busy ? 'Sending…' : 'Send Custom Ball'}
            </button>
          </form>

          {statusMsg ? (
            <div
              className={`rounded-xl border px-3 py-2 text-xs ${
                statusMsg.tone === 'ok'
                  ? 'border-emerald-500/35 bg-emerald-500/12 text-emerald-200'
                  : 'border-red-500/35 bg-red-500/12 text-red-200'
              }`}
            >
              {statusMsg.text}
            </div>
          ) : null}
        </div>
      </div>
    </div>
  );
}
