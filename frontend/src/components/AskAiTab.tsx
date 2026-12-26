import { Bot, Send, Sparkles, User } from 'lucide-react';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { useAuth } from '../hooks/useAuth';
import { ApiError } from '../lib/api';

const QUICK_QUESTIONS = [
  'What is the current score?',
  'What is the current run rate?',
  'Who is the top scorer?',
  'Who is the best bowler?',
  'Show the last over',
  'Any wickets fallen?',
  'How many extras so far?',
  'How many boundaries so far?',
];

const MAX_QUESTION_LENGTH = 500;

interface QaMessage {
  id: string;
  role: 'user' | 'assistant' | 'error';
  text: string;
}

interface AskAiTabProps {
  matchId: string;
}

export function AskAiTab({ matchId }: AskAiTabProps) {
  const { user, requireAuth, api } = useAuth();
  const [question, setQuestion] = useState('');
  const [asking, setAsking] = useState(false);
  const [thread, setThread] = useState<QaMessage[]>([]);
  const endRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    setThread([]);
    setQuestion('');
  }, [matchId]);

  useEffect(() => {
    endRef.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
  }, [thread.length, asking]);

  const submitQuestion = async (raw: string) => {
    if (!requireAuth('Sign in to ask grounded AI match questions.')) {
      return;
    }
    const trimmed = raw.trim();
    if (!trimmed || asking) {
      return;
    }
    if (trimmed.length > MAX_QUESTION_LENGTH) {
      return;
    }

    const userMsgId = `u-${Date.now()}-${Math.random()}`;
    setThread((prev) => [...prev, { id: userMsgId, role: 'user', text: trimmed }]);
    setQuestion('');
    setAsking(true);

    try {
      const response = await api.askMatch(matchId, { question: trimmed });
      setThread((prev) => [
        ...prev,
        { id: `a-${Date.now()}-${Math.random()}`, role: 'assistant', text: response.answer },
      ]);
    } catch (err) {
      const message =
        err instanceof ApiError
          ? err.message
          : 'Could not reach Match Q&A right now. Please try again.';
      setThread((prev) => [
        ...prev,
        { id: `e-${Date.now()}-${Math.random()}`, role: 'error', text: message },
      ]);
    } finally {
      setAsking(false);
    }
  };

  const handleSubmit = (e: FormEvent) => {
    e.preventDefault();
    void submitQuestion(question);
  };

  return (
    <div className="flex h-[500px] flex-col rounded-xl border border-pitch-border bg-pitch-elevated/30 lg:h-[560px]">
      <div className="border-b border-pitch-border px-3.5 py-2.5">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-1.5 text-xs font-bold uppercase tracking-wider text-slate-300">
            <Sparkles className="h-3.5 w-3.5 text-sky-400" />
            Ask AI Match Analyst
          </div>
          <span className="rounded-full border border-sky-500/30 bg-sky-500/10 px-2 py-0.5 text-[9px] font-semibold uppercase tracking-wide text-sky-300">
            DB Grounded
          </span>
        </div>
        <p className="mt-1 text-[11px] text-slate-500">
          Answers strictly from computed match stats. Unanswerable questions (toss, weather, future picks) are refused without inventing numbers.
        </p>
      </div>

      {/* Quick Questions */}
      <div className="scrollbar-thin flex gap-1.5 overflow-x-auto border-b border-pitch-border/70 px-3 py-2">
        {QUICK_QUESTIONS.map((q) => (
          <button
            key={q}
            type="button"
            disabled={asking}
            onClick={() => void submitQuestion(q)}
            className="shrink-0 rounded-full border border-sky-500/25 bg-sky-500/8 px-2.5 py-1 text-[11px] font-medium text-sky-200 transition hover:border-sky-400/50 hover:bg-sky-500/15 disabled:opacity-50"
          >
            {q}
          </button>
        ))}
      </div>

      {/* Thread */}
      <div className="scrollbar-thin flex-1 space-y-3 overflow-y-auto px-3.5 py-3">
        {thread.length === 0 ? (
          <div className="flex h-full flex-col items-center justify-center text-center">
            <div className="mb-2 flex h-10 w-10 items-center justify-center rounded-full border border-sky-500/30 bg-sky-500/10">
              <Bot className="h-5 w-5 text-sky-300" />
            </div>
            <p className="text-xs font-medium text-slate-300">Ask anything about the live match stats</p>
            <p className="mt-1 max-w-xs text-[11px] text-slate-500">
              Tap a quick question above or type your own question about score, run rate, batters, bowlers, extras, or the last over.
            </p>
          </div>
        ) : (
          thread.map((msg) => (
            <div
              key={msg.id}
              className={`flex gap-2 ${msg.role === 'user' ? 'justify-end' : 'justify-start'}`}
            >
              {msg.role !== 'user' ? (
                <span className="mt-0.5 flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-sky-500/15 text-sky-300">
                  <Bot className="h-3.5 w-3.5" />
                </span>
              ) : null}
              <div
                className={`max-w-[85%] rounded-2xl px-3 py-2 text-xs leading-relaxed sm:text-[13px] ${
                  msg.role === 'user'
                    ? 'rounded-tr-sm border border-emerald-500/35 bg-emerald-500/15 text-emerald-50'
                    : msg.role === 'error'
                      ? 'rounded-tl-sm border border-red-500/35 bg-red-500/12 text-red-200'
                      : 'rounded-tl-sm border border-pitch-border bg-pitch-surface text-slate-100'
                }`}
              >
                {msg.text}
              </div>
              {msg.role === 'user' ? (
                <span className="mt-0.5 flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-emerald-500/15 text-emerald-300">
                  <User className="h-3.5 w-3.5" />
                </span>
              ) : null}
            </div>
          ))
        )}

        {asking ? (
          <div className="flex items-center gap-2 text-xs text-sky-300/90">
            <span className="flex h-6 w-6 items-center justify-center rounded-full bg-sky-500/15">
              <Bot className="h-3.5 w-3.5 animate-pulse" />
            </span>
            <span>Checking live match stats…</span>
          </div>
        ) : null}
        <div ref={endRef} />
      </div>

      {/* Input */}
      <form onSubmit={handleSubmit} className="border-t border-pitch-border p-3">
        <div className="flex items-center gap-2">
          <input
            type="text"
            value={question}
            onChange={(e) => setQuestion(e.target.value)}
            maxLength={MAX_QUESTION_LENGTH}
            placeholder={user ? 'Ask about score, run rate, wickets…' : 'Sign in to ask AI…'}
            className="min-w-0 flex-1 rounded-xl border border-pitch-border bg-pitch-bg px-3 py-2 text-xs text-white placeholder-slate-500 outline-none transition focus:border-sky-500/70 focus:ring-2 focus:ring-sky-500/20 sm:text-sm"
          />
          <button
            type="submit"
            disabled={asking || (Boolean(user) && !question.trim())}
            className="inline-flex h-9 shrink-0 items-center justify-center gap-1 rounded-xl bg-sky-500 px-3 text-xs font-bold text-slate-950 transition hover:bg-sky-400 disabled:cursor-not-allowed disabled:bg-slate-700 disabled:text-slate-400"
            aria-label="Ask question"
          >
            <Send className="h-3.5 w-3.5" />
            <span>Ask</span>
          </button>
        </div>
      </form>
    </div>
  );
}
