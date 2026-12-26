import { createContext, useCallback, useContext, useMemo, useRef, useState, type ReactNode } from 'react';
import { KrikbuzzApiClient } from '../lib/api';
import { clearStoredAuth, loadStoredAuth, saveStoredAuth } from '../lib/storage';
import type { AuthResponse, LoginRequest, SignupRequest, UserResponse } from '../types/api';

export type AuthModalTab = 'login' | 'signup';

interface AuthContextValue {
  token: string | null;
  user: UserResponse | null;
  isAuthenticated: boolean;
  isAdmin: boolean;
  api: KrikbuzzApiClient;
  authModalOpen: boolean;
  authModalTab: AuthModalTab;
  authModalPrompt: string | null;
  openAuthModal: (options?: { tab?: AuthModalTab; prompt?: string }) => void;
  closeAuthModal: () => void;
  login: (payload: LoginRequest) => Promise<AuthResponse>;
  signup: (payload: SignupRequest) => Promise<AuthResponse>;
  logout: () => void;
  requireAuth: (prompt: string) => boolean;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [auth, setAuth] = useState<AuthResponse | null>(() => loadStoredAuth());
  const [authModalOpen, setAuthModalOpen] = useState(false);
  const [authModalTab, setAuthModalTab] = useState<AuthModalTab>('login');
  const [authModalPrompt, setAuthModalPrompt] = useState<string | null>(null);

  const tokenRef = useRef<string | null>(auth?.token ?? null);
  tokenRef.current = auth?.token ?? null;

  const openAuthModal = useCallback((options?: { tab?: AuthModalTab; prompt?: string }) => {
    setAuthModalTab(options?.tab ?? 'login');
    setAuthModalPrompt(options?.prompt ?? null);
    setAuthModalOpen(true);
  }, []);

  const closeAuthModal = useCallback(() => {
    setAuthModalOpen(false);
  }, []);

  const applyAuth = useCallback((next: AuthResponse) => {
    tokenRef.current = next.token;
    saveStoredAuth(next);
    setAuth(next);
    setAuthModalOpen(false);
    setAuthModalPrompt(null);
  }, []);

  const logout = useCallback(() => {
    tokenRef.current = null;
    clearStoredAuth();
    setAuth(null);
  }, []);

  const handleUnauthorized = useCallback(() => {
    if (!tokenRef.current) {
      return;
    }
    tokenRef.current = null;
    clearStoredAuth();
    setAuth(null);
    setAuthModalTab('login');
    setAuthModalPrompt('Your session expired. Please sign in again to continue.');
    setAuthModalOpen(true);
  }, []);

  const api = useMemo(
    () =>
      new KrikbuzzApiClient({
        getToken: () => tokenRef.current,
        onUnauthorized: handleUnauthorized,
      }),
    [handleUnauthorized],
  );

  const login = useCallback(
    async (payload: LoginRequest) => {
      const response = await api.login(payload);
      applyAuth(response);
      return response;
    },
    [api, applyAuth],
  );

  const signup = useCallback(
    async (payload: SignupRequest) => {
      const response = await api.signup(payload);
      applyAuth(response);
      return response;
    },
    [api, applyAuth],
  );

  const requireAuth = useCallback(
    (prompt: string) => {
      if (tokenRef.current) {
        return true;
      }
      openAuthModal({ tab: 'login', prompt });
      return false;
    },
    [openAuthModal],
  );

  const value = useMemo<AuthContextValue>(
    () => ({
      token: auth?.token ?? null,
      user: auth?.user ?? null,
      isAuthenticated: Boolean(auth?.token && auth?.user),
      isAdmin: auth?.user?.role === 'ADMIN',
      api,
      authModalOpen,
      authModalTab,
      authModalPrompt,
      openAuthModal,
      closeAuthModal,
      login,
      signup,
      logout,
      requireAuth,
    }),
    [
      auth,
      api,
      authModalOpen,
      authModalTab,
      authModalPrompt,
      openAuthModal,
      closeAuthModal,
      login,
      signup,
      logout,
      requireAuth,
    ],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used inside <AuthProvider>');
  }
  return ctx;
}
