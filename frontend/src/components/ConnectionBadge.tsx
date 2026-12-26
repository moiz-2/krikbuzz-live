import { RefreshCw, Wifi, WifiOff } from 'lucide-react';
import type { ConnectionStatus } from '../types/api';

interface ConnectionBadgeProps {
  status: ConnectionStatus;
  reconnectAttempt?: number;
  lastBallSeq?: number;
  onRetry?: () => void;
}

export function ConnectionBadge({ status, reconnectAttempt = 0, lastBallSeq, onRetry }: ConnectionBadgeProps) {
  if (status === 'live') {
    return (
      <span
        className="inline-flex items-center gap-1.5 rounded-full border border-emerald-500/35 bg-emerald-500/12 px-2.5 py-1 text-xs font-semibold text-emerald-300"
        title={lastBallSeq !== undefined ? `Connected · Last ball seq #${lastBallSeq}` : 'Connected live'}
        data-testid="connection-badge"
      >
        <span className="relative flex h-2 w-2">
          <span className="absolute inline-flex h-full w-full animate-ping rounded-full bg-emerald-400 opacity-75" />
          <span className="relative inline-flex h-2 w-2 rounded-full bg-emerald-400" />
        </span>
        <span>Live</span>
      </span>
    );
  }

  if (status === 'reconnecting') {
    return (
      <button
        type="button"
        onClick={onRetry}
        className="inline-flex items-center gap-1.5 rounded-full border border-amber-500/40 bg-amber-500/12 px-2.5 py-1 text-xs font-semibold text-amber-300 transition hover:bg-amber-500/20"
        title={reconnectAttempt > 0 ? `Reconnecting (attempt ${reconnectAttempt}) — click to retry now` : 'Connecting live stream'}
        data-testid="connection-badge"
      >
        <RefreshCw className="h-3 w-3 animate-spin" />
        <span>Reconnecting</span>
        {reconnectAttempt > 1 ? <span className="tabular-nums opacity-80">#{reconnectAttempt}</span> : null}
      </button>
    );
  }

  return (
    <button
      type="button"
      onClick={onRetry}
      className="inline-flex items-center gap-1.5 rounded-full border border-red-500/40 bg-red-500/12 px-2.5 py-1 text-xs font-semibold text-red-300 transition hover:bg-red-500/20"
      title="Stream offline — click to reconnect"
      data-testid="connection-badge"
    >
      <WifiOff className="h-3 w-3" />
      <span>Offline</span>
      <Wifi className="hidden h-3 w-3 opacity-60 sm:inline" />
    </button>
  );
}
