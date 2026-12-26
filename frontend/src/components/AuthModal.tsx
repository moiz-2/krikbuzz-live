import { Lock, X } from 'lucide-react';
import { useEffect, useState, type FormEvent } from 'react';
import { useAuth, type AuthModalTab } from '../hooks/useAuth';
import { ApiError } from '../lib/api';

export function AuthModal() {
  const { authModalOpen, authModalTab, authModalPrompt, closeAuthModal, login, signup } = useAuth();
  const [tab, setTab] = useState<AuthModalTab>(authModalTab);
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (authModalOpen) {
      setTab(authModalTab);
      setError(null);
      setSubmitting(false);
    }
  }, [authModalOpen, authModalTab]);

  useEffect(() => {
    if (!authModalOpen) {
      return;
    }
    const handleKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        closeAuthModal();
      }
    };
    window.addEventListener('keydown', handleKey);
    return () => window.removeEventListener('keydown', handleKey);
  }, [authModalOpen, closeAuthModal]);

  if (!authModalOpen) {
    return null;
  }

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setError(null);

    const trimmedEmail = email.trim();
    if (!trimmedEmail || !password) {
      setError('Please enter your email and password.');
      return;
    }
    if (tab === 'signup') {
      if (!name.trim()) {
        setError('Please enter your display name.');
        return;
      }
      if (password.length < 6) {
        setError('Password must be at least 6 characters.');
        return;
      }
    }

    setSubmitting(true);
    try {
      if (tab === 'login') {
        await login({ email: trimmedEmail, password });
      } else {
        await signup({ email: trimmedEmail, password, name: name.trim() });
      }
      setPassword('');
    } catch (err) {
      if (err instanceof ApiError) {
        const detailsText = err.details ? Object.values(err.details).join(' · ') : '';
        setError(detailsText ? `${err.message}: ${detailsText}` : err.message);
      } else {
        setError('Authentication failed. Please try again.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4 backdrop-blur-sm"
      role="dialog"
      aria-modal="true"
      aria-labelledby="auth-modal-title"
      onClick={closeAuthModal}
    >
      <div
        className="w-full max-w-md overflow-hidden rounded-2xl border border-pitch-border bg-[#111A24] shadow-2xl shadow-black/60"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between border-b border-pitch-border px-5 py-4">
          <div className="flex items-center gap-2">
            <span className="flex h-8 w-8 items-center justify-center rounded-lg bg-emerald-500/15 text-emerald-400">
              <Lock className="h-4 w-4" />
            </span>
            <div>
              <h2 id="auth-modal-title" className="text-sm font-bold text-white">
                {tab === 'login' ? 'Sign in to Krikbuzz Live' : 'Create a Fan Account'}
              </h2>
              <p className="text-[11px] text-slate-400">
                {tab === 'login' ? 'Predict overs, chat live, and ask AI.' : 'New accounts join as FAN.'}
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={closeAuthModal}
            className="rounded-lg p-1.5 text-slate-400 transition hover:bg-pitch-elevated hover:text-white"
            aria-label="Close modal"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="p-5">
          {authModalPrompt ? (
            <div className="mb-4 rounded-xl border border-emerald-500/30 bg-emerald-500/10 px-3 py-2 text-xs text-emerald-200">
              {authModalPrompt}
            </div>
          ) : null}

          <div className="mb-4 grid grid-cols-2 rounded-xl border border-pitch-border bg-pitch-bg p-1">
            {(['login', 'signup'] as const).map((mode) => (
              <button
                key={mode}
                type="button"
                onClick={() => {
                  setTab(mode);
                  setError(null);
                }}
                className={`rounded-lg py-1.5 text-xs font-semibold transition ${
                  tab === mode
                    ? 'bg-emerald-500 text-slate-950 shadow-sm'
                    : 'text-slate-400 hover:text-slate-200'
                }`}
              >
                {mode === 'login' ? 'Login' : 'Register'}
              </button>
            ))}
          </div>

          <form onSubmit={handleSubmit} className="space-y-3.5">
            {tab === 'signup' ? (
              <div>
                <label htmlFor="auth-name" className="mb-1 block text-xs font-medium text-slate-300">
                  Name
                </label>
                <input
                  id="auth-name"
                  type="text"
                  autoComplete="name"
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  placeholder="Virat Fan"
                  maxLength={255}
                  className="w-full rounded-xl border border-pitch-border bg-pitch-bg px-3 py-2 text-sm text-white placeholder-slate-500 outline-none focus:border-emerald-500/70 focus:ring-2 focus:ring-emerald-500/20"
                  required
                />
              </div>
            ) : null}

            <div>
              <label htmlFor="auth-email" className="mb-1 block text-xs font-medium text-slate-300">
                Email
              </label>
              <input
                id="auth-email"
                type="email"
                autoComplete="email"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                placeholder="you@example.com"
                className="w-full rounded-xl border border-pitch-border bg-pitch-bg px-3 py-2 text-sm text-white placeholder-slate-500 outline-none focus:border-emerald-500/70 focus:ring-2 focus:ring-emerald-500/20"
                required
              />
            </div>

            <div>
              <label htmlFor="auth-password" className="mb-1 block text-xs font-medium text-slate-300">
                Password
              </label>
              <input
                id="auth-password"
                type="password"
                autoComplete={tab === 'login' ? 'current-password' : 'new-password'}
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                placeholder={tab === 'signup' ? 'At least 6 characters' : 'Your password'}
                className="w-full rounded-xl border border-pitch-border bg-pitch-bg px-3 py-2 text-sm text-white placeholder-slate-500 outline-none focus:border-emerald-500/70 focus:ring-2 focus:ring-emerald-500/20"
                required
              />
            </div>

            {error ? (
              <div className="rounded-xl border border-red-500/35 bg-red-500/12 px-3 py-2 text-xs text-red-200">
                {error}
              </div>
            ) : null}

            <button
              type="submit"
              disabled={submitting}
              className="w-full rounded-xl bg-emerald-500 py-2.5 text-sm font-bold text-slate-950 transition hover:bg-emerald-400 disabled:cursor-not-allowed disabled:opacity-60"
            >
              {submitting
                ? tab === 'login'
                  ? 'Signing in…'
                  : 'Creating account…'
                : tab === 'login'
                  ? 'Sign in'
                  : 'Create account'}
            </button>
          </form>

          <p className="mt-3 text-center text-[11px] text-slate-500">
            Live scores, commentary, chat stream, and leaderboard are always readable without signing in.
          </p>
        </div>
      </div>
    </div>
  );
}
