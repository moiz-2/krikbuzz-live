import { buildApiUrl } from './config';
import type {
  ApiErrorPayload,
  AskMatchRequest,
  AskMatchResponse,
  AuthResponse,
  BallsResponse,
  ChatMessageDto,
  CreateChatMessageRequest,
  CreatePredictionRequest,
  HealthResponse,
  LeaderboardEntryDto,
  LoginRequest,
  MatchSummaryDto,
  PredictionResponse,
  SignupRequest,
  SimulateDeliveryRequest,
  SimulateDeliveryResponse,
} from '../types/api';

export class ApiError extends Error {
  readonly status: number;
  readonly reason?: string;
  readonly retryAfterSeconds?: number;
  readonly details?: Record<string, string>;

  constructor(options: {
    status: number;
    message: string;
    reason?: string;
    retryAfterSeconds?: number;
    details?: Record<string, string>;
  }) {
    super(options.message);
    this.name = 'ApiError';
    this.status = options.status;
    this.reason = options.reason;
    this.retryAfterSeconds = options.retryAfterSeconds;
    this.details = options.details;
  }
}

export function parseRetryAfterSeconds(headerValue: string | null): number | undefined {
  if (!headerValue) {
    return undefined;
  }
  const trimmed = headerValue.trim();
  if (/^\d+$/.test(trimmed)) {
    const parsed = Number.parseInt(trimmed, 10);
    return parsed > 0 ? parsed : 1;
  }
  const dateMs = Date.parse(trimmed);
  if (!Number.isNaN(dateMs)) {
    const diffSec = Math.ceil((dateMs - Date.now()) / 1000);
    return diffSec > 0 ? diffSec : 1;
  }
  return undefined;
}

export interface ApiClientConfig {
  getToken: () => string | null;
  onUnauthorized?: () => void;
}

export interface RequestOptions {
  signal?: AbortSignal;
  auth?: boolean;
}

export class KrikbuzzApiClient {
  private readonly getToken: () => string | null;
  private readonly onUnauthorized?: () => void;

  constructor(config: ApiClientConfig) {
    this.getToken = config.getToken;
    this.onUnauthorized = config.onUnauthorized;
  }

  private async request<T>(
    method: 'GET' | 'POST',
    path: string,
    body?: unknown,
    options: RequestOptions = {},
  ): Promise<T> {
    const headers: Record<string, string> = {
      Accept: 'application/json',
    };
    const token = this.getToken();
    const shouldAttachAuth = options.auth !== false && Boolean(token);
    if (shouldAttachAuth && token) {
      headers.Authorization = `Bearer ${token}`;
    }
    let serializedBody: string | undefined;
    if (body !== undefined) {
      headers['Content-Type'] = 'application/json';
      serializedBody = JSON.stringify(body);
    }

    const response = await fetch(buildApiUrl(path), {
      method,
      headers,
      body: serializedBody,
      signal: options.signal,
    });

    if (!response.ok) {
      let payload: ApiErrorPayload = {};
      const contentType = response.headers.get('content-type') ?? '';
      if (contentType.includes('application/json')) {
        try {
          payload = (await response.json()) as ApiErrorPayload;
        } catch {
          payload = {};
        }
      } else {
        try {
          const text = await response.text();
          if (text.trim()) {
            payload = { error: text.trim() };
          }
        } catch {
          payload = {};
        }
      }

      const retryAfterSeconds =
        response.status === 429
          ? parseRetryAfterSeconds(response.headers.get('Retry-After'))
          : undefined;

      if (response.status === 401 && shouldAttachAuth && this.onUnauthorized) {
        this.onUnauthorized();
      }

      throw new ApiError({
        status: response.status,
        message: payload.error || `Request failed with status ${response.status}`,
        reason: payload.reason,
        retryAfterSeconds,
        details: payload.details,
      });
    }

    return (await response.json()) as T;
  }

  getHealth(options?: RequestOptions): Promise<HealthResponse> {
    return this.request<HealthResponse>('GET', '/api/health', undefined, { ...options, auth: false });
  }

  signup(payload: SignupRequest): Promise<AuthResponse> {
    return this.request<AuthResponse>('POST', '/api/auth/signup', payload, { auth: false });
  }

  login(payload: LoginRequest): Promise<AuthResponse> {
    return this.request<AuthResponse>('POST', '/api/auth/login', payload, { auth: false });
  }

  getMatches(options?: RequestOptions): Promise<MatchSummaryDto[]> {
    return this.request<MatchSummaryDto[]>('GET', '/api/matches', undefined, options);
  }

  getMatch(matchId: string, options?: RequestOptions): Promise<MatchSummaryDto> {
    return this.request<MatchSummaryDto>('GET', `/api/matches/${encodeURIComponent(matchId)}`, undefined, options);
  }

  getBalls(matchId: string, since?: number, options?: RequestOptions): Promise<BallsResponse> {
    const query = typeof since === 'number' && since >= 0 ? `?since=${encodeURIComponent(String(since))}` : '';
    return this.request<BallsResponse>(
      'GET',
      `/api/matches/${encodeURIComponent(matchId)}/balls${query}`,
      undefined,
      options,
    );
  }

  getLeaderboard(matchId: string, options?: RequestOptions): Promise<LeaderboardEntryDto[]> {
    return this.request<LeaderboardEntryDto[]>(
      'GET',
      `/api/matches/${encodeURIComponent(matchId)}/leaderboard`,
      undefined,
      options,
    );
  }

  createPrediction(
    matchId: string,
    payload: CreatePredictionRequest,
    options?: RequestOptions,
  ): Promise<PredictionResponse> {
    return this.request<PredictionResponse>(
      'POST',
      `/api/matches/${encodeURIComponent(matchId)}/predictions`,
      payload,
      options,
    );
  }

  getChatMessages(matchId: string, limit = 50, options?: RequestOptions): Promise<ChatMessageDto[]> {
    const clamped = Math.max(1, Math.min(100, Math.floor(limit)));
    return this.request<ChatMessageDto[]>(
      'GET',
      `/api/matches/${encodeURIComponent(matchId)}/chat?limit=${clamped}`,
      undefined,
      options,
    );
  }

  postChatMessage(
    matchId: string,
    payload: CreateChatMessageRequest,
    options?: RequestOptions,
  ): Promise<ChatMessageDto> {
    return this.request<ChatMessageDto>(
      'POST',
      `/api/matches/${encodeURIComponent(matchId)}/chat`,
      payload,
      options,
    );
  }

  askMatch(
    matchId: string,
    payload: AskMatchRequest,
    options?: RequestOptions,
  ): Promise<AskMatchResponse> {
    return this.request<AskMatchResponse>(
      'POST',
      `/api/matches/${encodeURIComponent(matchId)}/ask`,
      payload,
      options,
    );
  }

  simulateDelivery(
    matchId: string,
    payload?: SimulateDeliveryRequest,
    options?: RequestOptions,
  ): Promise<SimulateDeliveryResponse> {
    return this.request<SimulateDeliveryResponse>(
      'POST',
      `/api/matches/${encodeURIComponent(matchId)}/simulate`,
      payload ?? {},
      options,
    );
  }
}
