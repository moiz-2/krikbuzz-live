import { AlertTriangle, Clock, MessageCircle, Send, ShieldAlert } from 'lucide-react';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { useAuth } from '../hooks/useAuth';
import { ApiError } from '../lib/api';
import type { ChatMessageDto } from '../types/api';

const MAX_CHAT_LENGTH = 500;
const FALLBACK_RETRY_AFTER_SECONDS = 10;

interface FanChatTabProps {
  matchId: string;
  messages: ChatMessageDto[];
  onMessageSent: (message: ChatMessageDto) => void;
}

function formatMessageTime(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) {
    return '';
  }
  return date.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
}

export function FanChatTab({ matchId, messages, onMessageSent }: FanChatTabProps) {
  const { user, requireAuth, api } = useAuth();
  const [text, setText] = useState('');
  const [sending, setSending] = useState(false);
  const [cooldownSeconds, setCooldownSeconds] = useState(0);
  const [moderationError, setModerationError] = useState<string | null>(null);
  const [generalError, setGeneralError] = useState<string | null>(null);
  const listEndRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    setModerationError(null);
    setGeneralError(null);
    setCooldownSeconds(0);
  }, [matchId]);

  useEffect(() => {
    if (cooldownSeconds <= 0) {
      return;
    }
    const timer = window.setTimeout(() => {
      setCooldownSeconds((prev) => Math.max(0, prev - 1));
    }, 1000);
    return () => window.clearTimeout(timer);
  }, [cooldownSeconds]);

  useEffect(() => {
    listEndRef.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
  }, [messages.length]);

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setModerationError(null);
    setGeneralError(null);

    if (!requireAuth('Sign in to join the live fan chat.')) {
      return;
    }
    if (cooldownSeconds > 0 || sending) {
      return;
    }
    const trimmed = text.trim();
    if (!trimmed) {
      return;
    }
    if (trimmed.length > MAX_CHAT_LENGTH) {
      setGeneralError(`Message must be at most ${MAX_CHAT_LENGTH} characters.`);
      return;
    }

    setSending(true);
    try {
      const saved = await api.postChatMessage(matchId, { text: trimmed });
      onMessageSent(saved);
      setText('');
    } catch (err) {
      if (err instanceof ApiError) {
        if (err.status === 429) {
          const retry = err.retryAfterSeconds ?? FALLBACK_RETRY_AFTER_SECONDS;
          setCooldownSeconds(retry);
        } else if (err.status === 422) {
          // Do NOT append or broadcast moderated messages; keep input so user can revise.
          const reason = err.reason ? ` (${err.reason})` : '';
          setModerationError(`Message blocked by AI moderation${reason}. Please keep chat respectful.`);
        } else {
          setGeneralError(err.message);
        }
      } else {
        setGeneralError('Failed to send message. Please try again.');
      }
    } finally {
      setSending(false);
    }
  };

  const remaining = MAX_CHAT_LENGTH - text.length;

  return (
    <div className="flex h-[500px] flex-col rounded-xl border border-pitch-border bg-pitch-elevated/30 lg:h-[560px]">
      <div className="flex items-center justify-between border-b border-pitch-border px-3.5 py-2.5">
        <div className="flex items-center gap-1.5 text-xs font-bold uppercase tracking-wider text-slate-300">
          <MessageCircle className="h-3.5 w-3.5 text-emerald-400" />
          Live Fan Chat
        </div>
        <span className="text-[10px] text-slate-500">5 msgs / 10s · AI moderated</span>
      </div>

      {/* Messages Stream */}
      <div className="scrollbar-thin flex-1 space-y-2.5 overflow-y-auto px-3.5 py-3">
        {messages.length === 0 ? (
          <div className="flex h-full flex-col items-center justify-center text-center">
            <MessageCircle className="mb-2 h-7 w-7 text-slate-600" />
            <p className="text-xs font-medium text-slate-400">Quiet in the stands so far</p>
            <p className="mt-0.5 text-[11px] text-slate-500">Say hello and react to the match live.</p>
          </div>
        ) : (
          messages.map((msg) => {
            const isMe = user?.id === msg.userId;
            return (
              <div
                key={msg.id}
                className={`flex flex-col ${isMe ? 'items-end' : 'items-start'}`}
              >
                <div className="mb-0.5 flex items-center gap-1.5 text-[10px]">
                  <span className={`font-semibold ${isMe ? 'text-emerald-400' : 'text-slate-300'}`}>
                    {isMe ? 'You' : msg.userName}
                  </span>
                  <span className="text-slate-500 tabular-nums">{formatMessageTime(msg.createdAt)}</span>
                </div>
                <div
                  className={`max-w-[88%] break-words rounded-2xl px-3 py-1.5 text-xs leading-relaxed sm:text-[13px] ${
                    isMe
                      ? 'rounded-tr-sm border border-emerald-500/35 bg-emerald-500/18 text-emerald-50'
                      : 'rounded-tl-sm border border-pitch-border bg-pitch-surface text-slate-100'
                  }`}
                >
                  {msg.text}
                </div>
              </div>
            );
          })
        )}
        <div ref={listEndRef} />
      </div>

      {/* Feedback Banners */}
      {cooldownSeconds > 0 ? (
        <div
          role="alert"
          className="mx-3 mb-2 flex items-center gap-2 rounded-lg border border-amber-500/40 bg-amber-500/15 px-3 py-2 text-xs text-amber-200 tabular-nums"
        >
          <Clock className="h-4 w-4 shrink-0 text-amber-300" />
          <span>
            Rate limit reached (5 messages / 10s). You can send again in{' '}
            <strong className="font-bold text-white">{cooldownSeconds}s</strong>.
          </span>
        </div>
      ) : null}

      {moderationError ? (
        <div
          role="alert"
          className="mx-3 mb-2 flex items-start gap-2 rounded-lg border border-red-500/45 bg-red-500/15 px-3 py-2 text-xs text-red-200"
        >
          <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0 text-red-300" />
          <span>{moderationError}</span>
        </div>
      ) : null}

      {generalError ? (
        <div
          role="alert"
          className="mx-3 mb-2 flex items-center gap-2 rounded-lg border border-red-500/35 bg-red-500/12 px-3 py-2 text-xs text-red-200"
        >
          <AlertTriangle className="h-4 w-4 shrink-0 text-red-300" />
          <span>{generalError}</span>
        </div>
      ) : null}

      {/* Composer */}
      <form onSubmit={handleSubmit} className="border-t border-pitch-border p-3">
        <div className="flex items-end gap-2">
          <div className="min-w-0 flex-1">
            <input
              type="text"
              value={text}
              onChange={(e) => {
                setText(e.target.value);
                if (moderationError) setModerationError(null);
              }}
              maxLength={MAX_CHAT_LENGTH}
              placeholder={user ? 'Cheer, react, or share your call…' : 'Sign in to post in fan chat…'}
              className="w-full rounded-xl border border-pitch-border bg-pitch-bg px-3 py-2 text-xs text-white placeholder-slate-500 outline-none transition focus:border-emerald-500/70 focus:ring-2 focus:ring-emerald-500/20 sm:text-sm"
            />
          </div>
          <button
            type="submit"
            disabled={sending || cooldownSeconds > 0 || (Boolean(user) && !text.trim())}
            className="inline-flex h-9 shrink-0 items-center justify-center gap-1 rounded-xl bg-emerald-500 px-3 text-xs font-bold text-slate-950 transition hover:bg-emerald-400 disabled:cursor-not-allowed disabled:bg-slate-700 disabled:text-slate-400"
            aria-label="Send message"
          >
            <Send className="h-3.5 w-3.5" />
            <span className="tabular-nums">{cooldownSeconds > 0 ? `${cooldownSeconds}s` : 'Send'}</span>
          </button>
        </div>
        <div className="mt-1 flex items-center justify-between text-[10px] text-slate-500">
          <span>{user ? `Posting as ${user.name}` : 'Read-only as guest'}</span>
          <span className={`tabular-nums ${remaining < 40 ? 'text-amber-300' : ''}`}>
            {text.length}/{MAX_CHAT_LENGTH}
          </span>
        </div>
      </form>
    </div>
  );
}
