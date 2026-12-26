import { ChevronDown, LogOut, Shield, User } from 'lucide-react';
import { useAuth } from '../hooks/useAuth';
import type { ConnectionStatus, MatchSummaryDto } from '../types/api';
import { ConnectionBadge } from './ConnectionBadge';

interface TopBarProps {
  matches: MatchSummaryDto[];
  activeMatchId: string;
  onSelectMatch: (matchId: string) => void;
  wsStatus: ConnectionStatus;
  reconnectAttempt: number;
  lastBallSeq: number;
  onRetrySocket: () => void;
  onOpenAdmin: () => void;
}

export function TopBar({
  matches,
  activeMatchId,
  onSelectMatch,
  wsStatus,
  reconnectAttempt,
  lastBallSeq,
  onRetrySocket,
  onOpenAdmin,
}: TopBarProps) {
  const { user, isAuthenticated, isAdmin, openAuthModal, logout } = useAuth();

  return (
    <header className="sticky top-0 z-30 border-b border-pitch-border/90 bg-[#0B1117]/92 backdrop-blur-md">
      <div className="mx-auto flex max-w-7xl items-center gap-2 px-3 py-2.5 sm:gap-3 sm:px-5">
        {/* Brand */}
        <div className="flex shrink-0 items-center gap-2">
          <img src="/favicon.svg" alt="Krikbuzz Live" className="h-8 w-8 rounded-lg shadow-sm" />
          <div className="hidden leading-tight sm:block">
            <div className="text-sm font-bold tracking-tight text-white">
              Krikbuzz <span className="text-emerald-400">Live</span>
            </div>
            <div className="text-[10px] font-medium uppercase tracking-widest text-slate-400">
              Match Centre
            </div>
          </div>
        </div>

        {/* Match Switcher */}
        <div className="relative min-w-0 flex-1 max-w-xs">
          <select
            aria-label="Select match"
            value={activeMatchId}
            onChange={(e) => onSelectMatch(e.target.value)}
            className="w-full appearance-none truncate rounded-lg border border-pitch-border bg-pitch-surface py-1.5 pl-2.5 pr-8 text-xs font-medium text-slate-100 outline-none transition focus:border-emerald-500/70 focus:ring-2 focus:ring-emerald-500/20 sm:text-sm"
          >
            {matches.length === 0 ? (
              <option value={activeMatchId}>Loading matches…</option>
            ) : (
              matches.map((match) => (
                <option key={match.id} value={match.id}>
                  {match.teamA} vs {match.teamB} ({match.status})
                </option>
              ))
            )}
          </select>
          <ChevronDown className="pointer-events-none absolute right-2 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
        </div>

        {/* Right Controls */}
        <div className="ml-auto flex shrink-0 items-center gap-1.5 sm:gap-2">
          <ConnectionBadge
            status={wsStatus}
            reconnectAttempt={reconnectAttempt}
            lastBallSeq={lastBallSeq}
            onRetry={onRetrySocket}
          />

          {isAdmin ? (
            <button
              type="button"
              onClick={onOpenAdmin}
              className="inline-flex items-center gap-1 rounded-lg border border-amber-500/40 bg-amber-500/12 px-2.5 py-1.5 text-xs font-semibold text-amber-300 transition hover:bg-amber-500/20"
              title="Open Admin Simulation Controls"
            >
              <Shield className="h-3.5 w-3.5" />
              <span className="hidden md:inline">Admin</span>
            </button>
          ) : null}

          {isAuthenticated && user ? (
            <div className="flex items-center gap-1.5">
              <div
                className="hidden items-center gap-1.5 rounded-lg border border-pitch-border bg-pitch-surface px-2.5 py-1.5 text-xs text-slate-200 sm:flex"
                title={`${user.email} (${user.role})`}
              >
                <span className="flex h-5 w-5 items-center justify-center rounded-full bg-emerald-500/20 text-[10px] font-bold uppercase text-emerald-300">
                  {user.name.slice(0, 1)}
                </span>
                <span className="max-w-[100px] truncate font-medium">{user.name}</span>
              </div>
              <button
                type="button"
                onClick={logout}
                className="inline-flex items-center gap-1 rounded-lg border border-pitch-border bg-pitch-surface px-2.5 py-1.5 text-xs font-medium text-slate-300 transition hover:border-slate-500 hover:text-white"
                title="Sign out"
                aria-label="Sign out"
              >
                <LogOut className="h-3.5 w-3.5" />
                <span className="hidden md:inline">Logout</span>
              </button>
            </div>
          ) : (
            <button
              type="button"
              onClick={() => openAuthModal({ tab: 'login' })}
              className="inline-flex items-center gap-1.5 rounded-lg bg-emerald-500 px-3 py-1.5 text-xs font-semibold text-slate-950 transition hover:bg-emerald-400 active:scale-[0.98]"
            >
              <User className="h-3.5 w-3.5" />
              <span>Sign in</span>
            </button>
          )}
        </div>
      </div>
    </header>
  );
}
