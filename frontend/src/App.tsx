import { AlertCircle, MessageCircle, Radio, RefreshCw, Sparkles, Target } from 'lucide-react';
import { useState } from 'react';
import { AdminSimulatePanel } from './components/AdminSimulatePanel';
import { AskAiTab } from './components/AskAiTab';
import { AuthModal } from './components/AuthModal';
import { CommentaryFeed } from './components/CommentaryFeed';
import { FanChatTab } from './components/FanChatTab';
import { PredictionsTab } from './components/PredictionsTab';
import { ScorecardHeader } from './components/ScorecardHeader';
import { TopBar } from './components/TopBar';
import { AuthProvider } from './hooks/useAuth';
import { useCommentarySpeech } from './hooks/useCommentarySpeech';
import { useMatchCentre } from './hooks/useMatchCentre';

type MobileTab = 'feed' | 'predict' | 'chat' | 'ask';
type DesktopSideTab = 'predict' | 'chat' | 'ask';

function MatchCentreShell() {
  const [mobileTab, setMobileTab] = useState<MobileTab>('feed');
  const [desktopTab, setDesktopTab] = useState<DesktopSideTab>('predict');
  const [adminOpen, setAdminOpen] = useState(false);

  const speech = useCommentarySpeech();

  const centre = useMatchCentre({
    onLiveCommentary: speech.speak,
    onMatchSwitch: speech.stop,
  });

  const handleDesktopSelect = (tab: DesktopSideTab) => {
    setDesktopTab(tab);
    setMobileTab(tab);
  };

  return (
    <div className="flex min-h-screen flex-col bg-pitch-bg text-slate-100">
      <TopBar
        matches={centre.matches}
        activeMatchId={centre.activeMatchId}
        onSelectMatch={centre.selectMatch}
        wsStatus={centre.wsStatus}
        reconnectAttempt={centre.reconnectAttempt}
        lastBallSeq={centre.lastBallSeq}
        onRetrySocket={centre.retrySocket}
        onOpenAdmin={() => setAdminOpen(true)}
      />

      <main className="mx-auto w-full max-w-7xl flex-1 px-3 pb-10 pt-3 sm:px-5 sm:pt-4">
        {centre.loading ? (
          <div className="space-y-4">
            <div className="h-48 animate-pulse rounded-2xl border border-pitch-border bg-pitch-surface" />
            <div className="grid gap-4 lg:grid-cols-12">
              <div className="h-96 animate-pulse rounded-2xl border border-pitch-border bg-pitch-surface lg:col-span-7" />
              <div className="h-96 animate-pulse rounded-2xl border border-pitch-border bg-pitch-surface lg:col-span-5" />
            </div>
          </div>
        ) : centre.error || !centre.activeMatch ? (
          <div className="mx-auto mt-12 max-w-md rounded-2xl border border-red-500/35 bg-pitch-surface p-6 text-center shadow-xl">
            <AlertCircle className="mx-auto mb-3 h-8 w-8 text-red-400" />
            <h2 className="text-base font-bold text-white">Couldn&apos;t load match centre</h2>
            <p className="mt-1.5 text-xs leading-relaxed text-slate-400">
              {centre.error || 'Match not found.'}
            </p>
            <button
              type="button"
              onClick={centre.retryLoad}
              className="mt-4 inline-flex items-center gap-1.5 rounded-xl bg-emerald-500 px-4 py-2 text-xs font-bold text-slate-950 transition hover:bg-emerald-400"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              Retry
            </button>
          </div>
        ) : (
          <div className="space-y-4">
            {/* Mobile Tab Bar (< lg) */}
            <nav
              aria-label="Match centre sections"
              className="sticky top-[57px] z-20 -mx-3 border-b border-pitch-border/80 bg-[#0B1117]/95 px-3 py-2 backdrop-blur-md lg:hidden"
            >
              <div className="grid grid-cols-4 gap-1 rounded-xl border border-pitch-border bg-pitch-surface p-1">
                {(
                  [
                    { id: 'feed', label: 'Feed', icon: Radio },
                    { id: 'predict', label: 'Predict', icon: Target },
                    { id: 'chat', label: 'Chat', icon: MessageCircle },
                    { id: 'ask', label: 'Ask AI', icon: Sparkles },
                  ] as const
                ).map(({ id, label, icon: Icon }) => {
                  const active = mobileTab === id;
                  return (
                    <button
                      key={id}
                      type="button"
                      onClick={() => {
                        setMobileTab(id);
                        if (id !== 'feed') {
                          setDesktopTab(id);
                        }
                      }}
                      className={`inline-flex items-center justify-center gap-1 rounded-lg py-1.5 text-xs font-semibold transition ${
                        active
                          ? 'bg-emerald-500 text-slate-950 shadow-sm'
                          : 'text-slate-400 hover:text-slate-200'
                      }`}
                    >
                      <Icon className="h-3.5 w-3.5" />
                      <span>{label}</span>
                    </button>
                  );
                })}
              </div>
            </nav>

            {/* Scorecard Header — always visible */}
            <ScorecardHeader
              match={centre.activeMatch}
              inningsScorecards={centre.inningsScorecards}
              balls={centre.balls}
              cycleResetNotice={centre.cycleResetNotice}
            />

            {/* Broadcast Grid: 2 columns on lg+, tabbed single column on mobile */}
            <div className="grid gap-4 lg:grid-cols-12 lg:items-start">
              {/* Left Column: Ball-by-Ball Commentary */}
              <div className={`${mobileTab === 'feed' ? 'block' : 'hidden'} lg:col-span-7 lg:block`}>
                <CommentaryFeed
                  balls={centre.balls}
                  recentlyUpdatedSeqs={centre.recentlyUpdatedSeqs}
                  speechSupported={speech.supported}
                  speechEnabled={speech.enabled}
                  onToggleSpeech={speech.toggle}
                />
              </div>

              {/* Right Column: Predictions / Chat / Ask AI */}
              <aside className={`${mobileTab !== 'feed' ? 'block' : 'hidden'} lg:col-span-5 lg:block`}>
                <div className="rounded-2xl border border-pitch-border bg-pitch-surface p-3 shadow-lg shadow-black/20 sm:p-4">
                  {/* Desktop Side Tabs */}
                  <div className="mb-3 hidden grid-cols-3 gap-1 rounded-xl border border-pitch-border bg-pitch-bg p-1 lg:grid">
                    {(
                      [
                        { id: 'predict', label: 'Predictions', icon: Target },
                        { id: 'chat', label: 'Fan Chat', icon: MessageCircle },
                        { id: 'ask', label: 'Ask AI', icon: Sparkles },
                      ] as const
                    ).map(({ id, label, icon: Icon }) => {
                      const active = desktopTab === id;
                      return (
                        <button
                          key={id}
                          type="button"
                          onClick={() => handleDesktopSelect(id)}
                          className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-1.5 text-xs font-semibold transition ${
                            active
                              ? 'bg-emerald-500 text-slate-950 shadow-sm'
                              : 'text-slate-400 hover:text-slate-200'
                          }`}
                        >
                          <Icon className="h-3.5 w-3.5" />
                          <span>{label}</span>
                        </button>
                      );
                    })}
                  </div>

                  {/* Render active side panel */}
                  <div className={desktopTab === 'predict' ? 'block' : 'hidden'}>
                    <PredictionsTab
                      match={centre.activeMatch}
                      inningsScorecards={centre.inningsScorecards}
                      balls={centre.balls}
                      predictions={centre.predictions}
                      leaderboard={centre.leaderboard}
                      onPredictionRecorded={centre.addLocalPrediction}
                    />
                  </div>
                  <div className={desktopTab === 'chat' ? 'block' : 'hidden'}>
                    <FanChatTab
                      matchId={centre.activeMatch.id}
                      messages={centre.chatMessages}
                      onMessageSent={centre.appendLocalChatMessage}
                    />
                  </div>
                  <div className={desktopTab === 'ask' ? 'block' : 'hidden'}>
                    <AskAiTab matchId={centre.activeMatch.id} />
                  </div>
                </div>
              </aside>
            </div>
          </div>
        )}
      </main>

      <AuthModal />
      <AdminSimulatePanel
        open={adminOpen}
        matchId={centre.activeMatchId}
        onClose={() => setAdminOpen(false)}
        onSimulated={centre.applySimulatedDelivery}
      />
    </div>
  );
}

export default function App() {
  return (
    <AuthProvider>
      <MatchCentreShell />
    </AuthProvider>
  );
}
