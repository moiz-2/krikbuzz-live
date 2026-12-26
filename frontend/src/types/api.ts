export type Role = 'FAN' | 'ADMIN';

export type ExtraTypeValue = 'WIDE' | 'NO_BALL' | 'BYE' | 'LEG_BYE';

export type PredictionBucket = '0-5' | '6-10' | '11+';

export interface HealthResponse {
  status: string;
}

export interface UserResponse {
  id: string;
  email: string;
  name: string;
  role: Role;
}

export interface AuthResponse {
  token: string;
  user: UserResponse;
}

export interface LoginRequest {
  email: string;
  password: string;
}

export interface SignupRequest {
  email: string;
  password: string;
  name: string;
}

export interface BallDto {
  id: number;
  matchId: string;
  seq: number;
  cycleNumber: number;
  innings: number;
  overNumber: number;
  ballInOver: number;
  batter: string;
  bowler: string;
  runsBatter: number;
  extras: number;
  extraType: ExtraTypeValue | string | null;
  totalRuns: number;
  isLegal: boolean;
  isWicket: boolean;
  wicketType: string | null;
  commentary: string | null;
  createdAt: string;
}

export interface BallsResponse {
  balls: BallDto[];
}

export interface BatterStatsDto {
  batter: string;
  runs: number;
  balls: number;
  fours: number;
  sixes: number;
  strikeRate: number;
  out: boolean;
}

export interface BowlerStatsDto {
  bowler: string;
  overs: string;
  runsConceded: number;
  wickets: number;
  economy: number;
}

export interface ScorecardDto {
  matchId: string;
  cycleNumber: number;
  innings: number;
  totalRuns: number;
  wickets: number;
  legalBalls: number;
  oversDisplay: string;
  currentRunRate: number;
  battingStats: BatterStatsDto[];
  bowlingStats: BowlerStatsDto[];
  recentBalls: BallDto[];
}

export interface MatchSummaryDto {
  id: string;
  title: string;
  teamA: string;
  teamB: string;
  status: string;
  currentInnings: number;
  currentOver: string;
  currentCycle: number;
  oversPerInnings: number;
  lastSeq: number;
  scorecard: ScorecardDto;
  inningsScorecards: ScorecardDto[];
}

export interface SimulateDeliveryRequest {
  batter?: string;
  bowler?: string;
  runsBatter?: number;
  extras?: number;
  extraType?: ExtraTypeValue | null;
  isLegal?: boolean;
  isWicket?: boolean;
  wicketType?: string | null;
  commentary?: string | null;
}

export interface SimulateDeliveryResponse {
  status: string;
  matchId: string;
  ball: BallDto;
  scorecard: ScorecardDto;
}

export interface CreatePredictionRequest {
  innings: 1 | 2;
  over: number;
  bucket: PredictionBucket;
}

export interface PredictionResponse {
  id: number;
  matchId: string;
  userId: string;
  innings: number;
  over: number;
  bucket: PredictionBucket;
  pointsAwarded: number | null;
  scored: boolean;
  createdAt: string;
}

export interface LocalPredictionRecord {
  id?: number;
  matchId: string;
  cycleNumber: number;
  innings: 1 | 2;
  over: number;
  bucket: PredictionBucket | null;
  duplicateOnly?: boolean;
  createdAt: string;
}

export interface LeaderboardEntryDto {
  rank: number;
  userId: string;
  name: string;
  points: number;
  correctPredictions: number;
}

export interface ChatMessageDto {
  id: number;
  matchId: string;
  userId: string;
  userName: string;
  text: string;
  createdAt: string;
}

export interface CreateChatMessageRequest {
  text: string;
}

export interface AskMatchRequest {
  question: string;
}

export interface AskMatchResponse {
  answer: string;
}

export interface BallRealtimeMessage {
  type: 'ball';
  seq: number;
  matchId: string;
  ball: BallDto;
  scorecard?: ScorecardDto;
  overCompleted?: boolean;
  inningsCompleted?: boolean;
  matchCompleted?: boolean;
}

export interface CommentaryRealtimeMessage {
  type: 'commentary';
  matchId: string;
  ballId: number;
  ballSeq: number;
  cycleNumber: number;
  innings: number;
  overNumber: number;
  ballInOver: number;
  commentary: string;
  createdAt: string;
}

export interface ChatRealtimeMessage {
  type: 'chat';
  matchId: string;
  message: ChatMessageDto;
}

export interface LeaderboardRealtimeMessage {
  type: 'leaderboard';
  matchId: string;
  leaderboard: LeaderboardEntryDto[];
}

export interface PongRealtimeMessage {
  type: 'pong';
}

export interface UnknownRealtimeMessage {
  type: 'unknown';
  rawType: string;
}

export type RealtimeMessage =
  | BallRealtimeMessage
  | CommentaryRealtimeMessage
  | ChatRealtimeMessage
  | LeaderboardRealtimeMessage
  | PongRealtimeMessage
  | UnknownRealtimeMessage;

export interface ApiErrorPayload {
  error?: string;
  reason?: string;
  details?: Record<string, string>;
}

export type ConnectionStatus = 'live' | 'reconnecting' | 'offline';
