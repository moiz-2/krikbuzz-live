import { useState } from 'react';
import type { ScorecardDto } from '../types/api';

interface StatsPanelProps {
  scorecard: ScorecardDto;
  inningsScorecards: ScorecardDto[];
}

export function StatsPanel({ scorecard, inningsScorecards }: StatsPanelProps) {
  const [selectedInnings, setSelectedInnings] = useState<number>(scorecard.innings);
  const active =
    inningsScorecards.find((sc) => sc.innings === selectedInnings) ?? scorecard;

  return (
    <div className="border-t border-pitch-border bg-[#0D151E] px-4 py-3.5 sm:px-5">
      {inningsScorecards.length > 1 ? (
        <div className="mb-3 flex gap-1.5">
          {inningsScorecards.map((sc) => (
            <button
              key={sc.innings}
              type="button"
              onClick={() => setSelectedInnings(sc.innings)}
              className={`rounded-lg px-2.5 py-1 text-xs font-semibold tabular-nums transition ${
                active.innings === sc.innings
                  ? 'bg-emerald-500/20 text-emerald-300 border border-emerald-500/40'
                  : 'border border-pitch-border bg-pitch-surface text-slate-400 hover:text-slate-200'
              }`}
            >
              Inn {sc.innings} ({sc.totalRuns}/{sc.wickets})
            </button>
          ))}
        </div>
      ) : null}

      <div className="grid gap-4 md:grid-cols-2">
        {/* Batting */}
        <div>
          <h3 className="mb-2 text-[11px] font-semibold uppercase tracking-wider text-slate-400">
            Batting
          </h3>
          {active.battingStats.length === 0 ? (
            <p className="text-xs text-slate-500">No batting stats yet.</p>
          ) : (
            <div className="overflow-x-auto rounded-xl border border-pitch-border/70">
              <table className="w-full text-left text-xs">
                <thead className="bg-pitch-surface text-[10px] uppercase tracking-wider text-slate-400">
                  <tr>
                    <th className="px-2.5 py-2">Batter</th>
                    <th className="px-2 py-2 text-right">R</th>
                    <th className="px-2 py-2 text-right">B</th>
                    <th className="px-2 py-2 text-right">4s</th>
                    <th className="px-2 py-2 text-right">6s</th>
                    <th className="px-2.5 py-2 text-right">SR</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-pitch-border/50 tabular-nums">
                  {active.battingStats.map((b) => (
                    <tr key={b.batter} className="hover:bg-pitch-elevated/40">
                      <td className="px-2.5 py-1.5 font-medium text-slate-100">
                        {b.batter}
                        {!b.out ? (
                          <span className="ml-1 text-emerald-400" title="Not out">
                            *
                          </span>
                        ) : (
                          <span className="ml-1 text-[10px] text-slate-500">out</span>
                        )}
                      </td>
                      <td className="px-2 py-1.5 text-right font-bold text-white">{b.runs}</td>
                      <td className="px-2 py-1.5 text-right text-slate-300">{b.balls}</td>
                      <td className="px-2 py-1.5 text-right text-slate-400">{b.fours}</td>
                      <td className="px-2 py-1.5 text-right text-slate-400">{b.sixes}</td>
                      <td className="px-2.5 py-1.5 text-right text-slate-300">{b.strikeRate.toFixed(1)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>

        {/* Bowling */}
        <div>
          <h3 className="mb-2 text-[11px] font-semibold uppercase tracking-wider text-slate-400">
            Bowling
          </h3>
          {active.bowlingStats.length === 0 ? (
            <p className="text-xs text-slate-500">No bowling stats yet.</p>
          ) : (
            <div className="overflow-x-auto rounded-xl border border-pitch-border/70">
              <table className="w-full text-left text-xs">
                <thead className="bg-pitch-surface text-[10px] uppercase tracking-wider text-slate-400">
                  <tr>
                    <th className="px-2.5 py-2">Bowler</th>
                    <th className="px-2 py-2 text-right">O</th>
                    <th className="px-2 py-2 text-right">R</th>
                    <th className="px-2 py-2 text-right">W</th>
                    <th className="px-2.5 py-2 text-right">ECON</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-pitch-border/50 tabular-nums">
                  {active.bowlingStats.map((bw) => (
                    <tr key={bw.bowler} className="hover:bg-pitch-elevated/40">
                      <td className="px-2.5 py-1.5 font-medium text-slate-100">{bw.bowler}</td>
                      <td className="px-2 py-1.5 text-right text-slate-300">{bw.overs}</td>
                      <td className="px-2 py-1.5 text-right text-slate-300">{bw.runsConceded}</td>
                      <td className="px-2 py-1.5 text-right font-bold text-emerald-300">{bw.wickets}</td>
                      <td className="px-2.5 py-1.5 text-right text-slate-300">{bw.economy.toFixed(2)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
