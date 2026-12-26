#!/usr/bin/env node
/**
 * Phase 8: Two-Instance Redis Pub/Sub Scaling Verification
 *
 * Starts Instance A (default :8080) FIRST and waits for /api/health before starting
 * Instance B (default :8081) to avoid Flyway lock contention and AdminUserSeeder races.
 * Both instances share the same PostgreSQL and Redis with APP_SIMULATOR_ENABLED=false
 * and APP_AI_MOCK=true.
 *
 * Connects 2 native WebSocket clients to Instance B, writes a prediction, deliveries
 * (without preset commentary), and a chat message to Instance A, and verifies Instance B
 * receives realtime "ball", "commentary", "chat", and "leaderboard" frames via Redis Pub/Sub.
 *
 * Modes:
 *   node scripts/verify-redis-pubsub.mjs            # Spawns both JVMs (expects packaged JAR)
 *   node scripts/verify-redis-pubsub.mjs --build    # Builds JAR via Maven if missing
 *   node scripts/verify-redis-pubsub.mjs --no-spawn --url-a http://localhost:8080 --url-b http://localhost:8081
 */
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { spawn, spawnSync } from 'node:child_process';
import { performance } from 'node:perf_hooks';
import {
  REPO_ROOT,
  assertNativeWebSocket,
  fetchJson,
  formatMs,
  getEnv,
  loadDotEnv,
  loginAdmin,
  parseArgs,
  parsePositiveInt,
  printTable,
  sleep,
  toWsBaseUrl,
  waitForHealth,
} from './lib/env.mjs';

const args = parseArgs();
const dotEnv = loadDotEnv();

const noSpawn = Boolean(args['no-spawn']);
const shouldBuild = Boolean(args.build);
const portA = parsePositiveInt(args['port-a'], 8080, 'port-a');
const portB = parsePositiveInt(args['port-b'], 8081, 'port-b');
const urlA = String(args['url-a'] ?? `http://localhost:${portA}`).replace(/\/+$/, '');
const urlB = String(args['url-b'] ?? `http://localhost:${portB}`).replace(/\/+$/, '');
const matchId = String(args['match-id'] ?? getEnv(dotEnv, 'MATCH_ID', 'demo'));
const wsClientsOnB = parsePositiveInt(args['clients-b'], 2, 'clients-b');
const startupTimeoutMs = parsePositiveInt(args['startup-timeout-ms'], 90000, 'startup-timeout-ms');
const eventTimeoutMs = parsePositiveInt(args['timeout-ms'], 15000, 'timeout-ms');

const spawnedProcesses = [];

function findBackendJar() {
  const targetDir = path.join(REPO_ROOT, 'backend', 'target');
  if (!fs.existsSync(targetDir)) {
    return null;
  }
  const candidates = fs
    .readdirSync(targetDir)
    .filter((name) => name.endsWith('.jar') && !name.endsWith('.original') && !name.includes('-sources'))
    .sort();
  return candidates.length ? path.join(targetDir, candidates[0]) : null;
}

function buildBackendJar() {
  console.log('Packaging backend JAR with Maven (skipping tests)...');
  const mvnCmd = process.platform === 'win32' ? 'mvn.cmd' : 'mvn';
  const result = spawnSync(mvnCmd, ['-f', path.join(REPO_ROOT, 'backend', 'pom.xml'), 'package', '-DskipTests'], {
    cwd: REPO_ROOT,
    stdio: 'inherit',
  });
  if (result.status !== 0) {
    throw new Error(`Maven package failed with exit code ${result.status}`);
  }
}

function attachTailLogger(stream, buffer, maxLines = 40) {
  let remainder = '';
  stream.on('data', (chunk) => {
    const text = remainder + chunk.toString('utf8');
    const lines = text.split(/\r?\n/);
    remainder = lines.pop() ?? '';
    for (const line of lines) {
      buffer.push(line);
      if (buffer.length > maxLines) {
        buffer.shift();
      }
    }
  });
}

function spawnBackendInstance(label, jarPath, port, sharedEnv) {
  const tailLogs = [];
  const child = spawn('java', ['-jar', jarPath], {
    cwd: path.join(REPO_ROOT, 'backend'),
    env: {
      ...process.env,
      ...sharedEnv,
      PORT: String(port),
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  attachTailLogger(child.stdout, tailLogs);
  attachTailLogger(child.stderr, tailLogs);
  spawnedProcesses.push({ label, child, tailLogs });

  child.on('exit', (code, signal) => {
    if (!child.__stopping) {
      console.error(`[${label}] exited unexpectedly (code=${code}, signal=${signal})`);
      if (tailLogs.length) {
        console.error(`--- ${label} last log lines ---\n${tailLogs.join('\n')}\n---`);
      }
    }
  });

  return { label, child, tailLogs };
}

async function stopProcess(entry) {
  const { child, label } = entry;
  if (!child || child.exitCode !== null || child.killed) {
    return;
  }
  child.__stopping = true;
  const exited = new Promise((resolve) => {
    child.once('exit', () => resolve(true));
  });

  try {
    child.kill('SIGTERM');
  } catch {
    // Ignore kill race.
  }

  const finishedGracefully = await Promise.race([
    exited,
    sleep(4000).then(() => false),
  ]);

  if (!finishedGracefully && child.exitCode === null && child.pid) {
    if (process.platform === 'win32') {
      spawnSync('taskkill', ['/PID', String(child.pid), '/T', '/F'], { stdio: 'ignore' });
    } else {
      try {
        child.kill('SIGKILL');
      } catch {
        // Ignore kill race.
      }
    }
    await Promise.race([exited, sleep(3000)]);
    console.log(`[${label}] force-stopped (pid=${child.pid}).`);
  } else {
    console.log(`[${label}] stopped cleanly.`);
  }
}

async function stopAllSpawned() {
  const toStop = [...spawnedProcesses].reverse();
  spawnedProcesses.length = 0;
  for (const entry of toStop) {
    await stopProcess(entry);
  }
}

function parseOverDisplay(overStr) {
  const parts = String(overStr ?? '0.0').split('.');
  const completedOvers = Number.parseInt(parts[0] ?? '0', 10);
  const ballsInOver = Number.parseInt(parts[1] ?? '0', 10);
  return {
    completedOvers: Number.isFinite(completedOvers) ? completedOvers : 0,
    ballsInOver: Number.isFinite(ballsInOver) ? ballsInOver : 0,
  };
}

class InstanceBClient {
  constructor(id) {
    this.id = id;
    this.ws = null;
    this.frames = [];
  }

  connect(wsUrl, timeoutMs) {
    return new Promise((resolve, reject) => {
      const ws = new WebSocket(wsUrl);
      this.ws = ws;

      const timer = setTimeout(() => {
        try {
          ws.close();
        } catch {
          // Ignore close error.
        }
        reject(new Error(`Instance B client #${this.id} WS open timed out after ${timeoutMs}ms`));
      }, timeoutMs);

      ws.addEventListener(
        'open',
        () => {
          clearTimeout(timer);
          resolve();
        },
        { once: true },
      );

      ws.addEventListener('message', (event) => {
        const receivedAtPerf = performance.now();
        if (typeof event.data !== 'string') {
          return;
        }
        try {
          const parsed = JSON.parse(event.data);
          this.frames.push({ msg: parsed, receivedAtPerf });
        } catch {
          this.frames.push({ msg: { type: 'malformed', raw: event.data }, receivedAtPerf });
        }
      });

      ws.addEventListener('error', () => {
        if (ws.readyState !== WebSocket.OPEN) {
          clearTimeout(timer);
          reject(new Error(`Instance B client #${this.id} failed to connect to ${wsUrl}`));
        }
      });
    });
  }

  findFrame(predicate) {
    return this.frames.find((entry) => predicate(entry.msg)) ?? null;
  }

  close() {
    const ws = this.ws;
    this.ws = null;
    if (!ws || ws.readyState === WebSocket.CLOSED) {
      return Promise.resolve();
    }
    return new Promise((resolve) => {
      const timer = setTimeout(resolve, 2000);
      ws.addEventListener(
        'close',
        () => {
          clearTimeout(timer);
          resolve();
        },
        { once: true },
      );
      try {
        ws.close(1000, 'pubsub-test done');
      } catch {
        clearTimeout(timer);
        resolve();
      }
    });
  }
}

async function waitForAllFrames(clients, predicate, label, timeoutMs) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    const matches = clients.map((c) => c.findFrame(predicate));
    if (matches.every(Boolean)) {
      return matches;
    }
    await sleep(30);
  }
  const counts = clients.map((c) => `#${c.id}:${c.frames.map((f) => f.msg?.type).join(',')}`).join(' | ');
  throw new Error(`Timed out waiting for ${label} on Instance B after ${timeoutMs}ms. Seen: ${counts}`);
}

async function simulateDotBall(baseUrl, adminToken) {
  const sentAtPerf = performance.now();
  const res = await fetchJson(`${baseUrl}/api/matches/${encodeURIComponent(matchId)}/simulate`, {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${adminToken}`,
      'Content-Type': 'application/json',
    },
    // Omit commentary so async BallCommentaryService runs and broadcasts a "commentary" frame.
    body: JSON.stringify({ runsBatter: 0, extras: 0, isWicket: false }),
  });
  if (!res.ok || !res.json?.ball) {
    throw new Error(`POST /simulate failed on ${baseUrl} (HTTP ${res.status}): ${res.text}`);
  }
  return { ball: res.json.ball, sentAtPerf };
}

async function fetchMatch(baseUrl) {
  const res = await fetchJson(`${baseUrl}/api/matches/${encodeURIComponent(matchId)}`);
  if (!res.ok || !res.json) {
    throw new Error(`GET /api/matches/${matchId} failed on ${baseUrl} (HTTP ${res.status}): ${res.text}`);
  }
  return res.json;
}

async function main() {
  assertNativeWebSocket();
  console.log('Krikbuzz Live — Two-Instance Redis Pub/Sub Scaling Verification');
  console.log(`Instance A (write): ${urlA} | Instance B (WS read): ${urlB} | Match: ${matchId}`);

  const handleSignal = async (signal) => {
    console.log(`\nReceived ${signal}, cleaning up backend processes...`);
    await stopAllSpawned();
    process.exit(1);
  };
  process.once('SIGINT', handleSignal);
  process.once('SIGTERM', handleSignal);

  const clientsB = Array.from({ length: wsClientsOnB }, (_, idx) => new InstanceBClient(idx + 1));

  try {
    const adminEmail = args['admin-email'] ?? getEnv(dotEnv, 'ADMIN_EMAIL', 'admin@krikbuzz.local');
    const adminPassword = args['admin-password'] ?? getEnv(dotEnv, 'ADMIN_PASSWORD', '');
    const adminName = getEnv(dotEnv, 'ADMIN_NAME', 'Admin');

    if (!noSpawn) {
      let jarPath = findBackendJar();
      if (!jarPath && shouldBuild) {
        buildBackendJar();
        jarPath = findBackendJar();
      }
      if (!jarPath) {
        throw new Error(
          'Backend JAR not found in backend/target/. Run "mvn -f backend/pom.xml package -DskipTests" first or pass --build.',
        );
      }

      const envJwtSecret = getEnv(dotEnv, 'JWT_SECRET', '');
      const jwtSecret =
        envJwtSecret.length >= 32 ? envJwtSecret : crypto.randomBytes(48).toString('hex');
      const effectiveAdminPassword =
        adminPassword || `PubSubAdmin-${crypto.randomBytes(12).toString('base64url')}`;

      const sharedEnv = {
        POSTGRES_HOST: getEnv(dotEnv, 'POSTGRES_HOST', 'localhost'),
        POSTGRES_PORT: getEnv(dotEnv, 'POSTGRES_PORT', '5432'),
        POSTGRES_DB: getEnv(dotEnv, 'POSTGRES_DB', 'krikbuzz'),
        POSTGRES_USER: getEnv(dotEnv, 'POSTGRES_USER', 'krikbuzz'),
        POSTGRES_PASSWORD: getEnv(dotEnv, 'POSTGRES_PASSWORD', 'krikbuzz'),
        REDIS_HOST: getEnv(dotEnv, 'REDIS_HOST', 'localhost'),
        REDIS_PORT: getEnv(dotEnv, 'REDIS_PORT', '6379'),
        JWT_SECRET: jwtSecret,
        JWT_EXPIRATION_MS: getEnv(dotEnv, 'JWT_EXPIRATION_MS', '86400000'),
        ADMIN_EMAIL: adminEmail,
        ADMIN_PASSWORD: effectiveAdminPassword,
        ADMIN_NAME: adminName,
        // Deterministic, isolated settings for scaling verification.
        APP_SIMULATOR_ENABLED: 'false',
        APP_AI_MOCK: 'true',
        APP_AI_COMMENTARY_ENABLED: 'true',
        APP_AI_COMMENTARY_ASYNC: 'true',
        APP_REALTIME_REDIS_ENABLED: 'true',
      };

      console.log(`Starting Instance A on port ${portA}...`);
      const instA = spawnBackendInstance('Instance-A', jarPath, portA, sharedEnv);
      try {
        await waitForHealth(urlA, startupTimeoutMs);
      } catch (err) {
        if (instA.tailLogs.length) {
          console.error(`--- Instance-A logs ---\n${instA.tailLogs.join('\n')}\n---`);
        }
        throw err;
      }
      console.log(`Instance A ready at ${urlA}.`);

      console.log(`Starting Instance B on port ${portB}...`);
      const instB = spawnBackendInstance('Instance-B', jarPath, portB, sharedEnv);
      try {
        await waitForHealth(urlB, startupTimeoutMs);
      } catch (err) {
        if (instB.tailLogs.length) {
          console.error(`--- Instance-B logs ---\n${instB.tailLogs.join('\n')}\n---`);
        }
        throw err;
      }
      console.log(`Instance B ready at ${urlB}.`);

      // Keep login credentials aligned if an ephemeral password was used on a fresh DB.
      if (!adminPassword) {
        args['admin-password'] = effectiveAdminPassword;
      }
    } else {
      await waitForHealth(urlA, startupTimeoutMs);
      await waitForHealth(urlB, startupTimeoutMs);
    }

    // 1. Authenticate ADMIN + create a fresh unique FAN user on Instance A.
    const adminToken =
      (args.token ?? getEnv(dotEnv, 'ADMIN_TOKEN', '')) ||
      (await loginAdmin(urlA, adminEmail, args['admin-password'] ?? adminPassword));

    const runId = `${Date.now()}-${crypto.randomBytes(3).toString('hex')}`;
    const fanEmail = `pubsub-fan-${runId}@example.com`;
    const fanPassword = `FanPass-${crypto.randomBytes(12).toString('base64url')}!`;
    const fanName = `PubSubFan-${runId.slice(-6)}`;

    const signupRes = await fetchJson(`${urlA}/api/auth/signup`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: fanEmail, password: fanPassword, name: fanName }),
    });
    if (signupRes.status !== 201 || !signupRes.json?.token || !signupRes.json?.user?.id) {
      throw new Error(`Fan signup failed on Instance A (HTTP ${signupRes.status}): ${signupRes.text}`);
    }
    const fanToken = signupRes.json.token;
    const fanUserId = signupRes.json.user.id;

    // 2. Connect WebSocket clients to Instance B.
    const wsUrlB = `${toWsBaseUrl(urlB)}/ws?matchId=${encodeURIComponent(matchId)}`;
    await Promise.all(clientsB.map((c) => c.connect(wsUrlB, eventTimeoutMs)));
    await sleep(200);
    console.log(`Connected ${clientsB.length} WebSocket clients to Instance B (${wsUrlB}).`);

    // 3. Pick a guaranteed-open over for the fresh fan's prediction.
    let match = await fetchMatch(urlA);
    const oversPerInnings = match.oversPerInnings;
    let { completedOvers } = parseOverDisplay(match.currentOver);
    let targetInnings;
    let targetOver;

    if (match.currentInnings === 1 && completedOvers < oversPerInnings - 1) {
      targetInnings = 1;
      targetOver = completedOvers + 1;
    } else if (match.currentInnings === 1) {
      targetInnings = 2;
      targetOver = 0;
    } else if (match.currentInnings === 2 && completedOvers < oversPerInnings - 1) {
      targetInnings = 2;
      targetOver = completedOvers + 1;
    } else {
      // Currently in the final over of innings 2 — advance into a fresh cycle cleanly.
      console.log('Match is in final over of innings 2; advancing dot balls to open a new cycle...');
      for (let i = 0; i < 8; i++) {
        await simulateDotBall(urlA, adminToken);
        match = await fetchMatch(urlA);
        if (match.currentInnings === 1 && match.currentOver === '0.0') {
          break;
        }
      }
      ({ completedOvers } = parseOverDisplay(match.currentOver));
      targetInnings = 1;
      targetOver = Math.min(oversPerInnings - 1, completedOvers + 1);
    }

    const prevSeq = match.lastSeq ?? 0;

    // 4. Submit prediction ("0-5") on Instance A before targetOver starts.
    const predRes = await fetchJson(`${urlA}/api/matches/${encodeURIComponent(matchId)}/predictions`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${fanToken}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ innings: targetInnings, over: targetOver, bucket: '0-5' }),
    });
    if (predRes.status !== 201) {
      throw new Error(`Prediction POST failed on Instance A (HTTP ${predRes.status}): ${predRes.text}`);
    }
    console.log(`Placed prediction "0-5" for innings=${targetInnings}, over=${targetOver} on Instance A.`);

    // Advance any remaining balls of the current over until we stand at (targetInnings, targetOver).
    let safety = 0;
    while (safety < 12) {
      const current = await fetchMatch(urlA);
      const parsed = parseOverDisplay(current.currentOver);
      if (current.currentInnings === targetInnings && parsed.completedOvers === targetOver) {
        break;
      }
      await simulateDotBall(urlA, adminToken);
      safety++;
    }

    // 5. Simulate the 6 legal dot balls of targetOver on Instance A (0 runs -> exact "0-5" = 10 pts).
    let probeBall = null;
    let finalBall = null;
    let leaderboardTriggerSentAt = null;
    for (let i = 1; i <= 6; i++) {
      const result = await simulateDotBall(urlA, adminToken);
      if (i === 1) {
        probeBall = result;
      }
      if (i === 6) {
        finalBall = result;
        leaderboardTriggerSentAt = result.sentAtPerf;
      }
      await sleep(30);
    }
    if (!probeBall || !finalBall) {
      throw new Error('Failed to simulate target over deliveries.');
    }

    // 6. Post a chat message on Instance A.
    const chatText = `Cross-instance Redis Pub/Sub check ${runId}`;
    const chatSentAtPerf = performance.now();
    const chatRes = await fetchJson(`${urlA}/api/matches/${encodeURIComponent(matchId)}/chat`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${fanToken}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ text: chatText }),
    });
    if (chatRes.status !== 201 || !chatRes.json?.id) {
      throw new Error(`Chat POST failed on Instance A (HTTP ${chatRes.status}): ${chatRes.text}`);
    }
    const chatMessageId = chatRes.json.id;

    // 7. Verify Instance B clients received ALL 4 frame types via Redis Pub/Sub.
    const ballMatches = await waitForAllFrames(
      clientsB,
      (m) => m.type === 'ball' && m.seq === probeBall.ball.seq && m.matchId === matchId,
      `"ball" (seq=${probeBall.ball.seq})`,
      eventTimeoutMs,
    );
    const commentaryMatches = await waitForAllFrames(
      clientsB,
      (m) =>
        m.type === 'commentary' &&
        m.ballSeq === probeBall.ball.seq &&
        m.matchId === matchId &&
        typeof m.commentary === 'string' &&
        m.commentary.trim().length > 0,
      `"commentary" (ballSeq=${probeBall.ball.seq})`,
      eventTimeoutMs,
    );
    const chatMatches = await waitForAllFrames(
      clientsB,
      (m) =>
        m.type === 'chat' &&
        m.matchId === matchId &&
        m.message?.id === chatMessageId &&
        m.message?.text === chatText,
      `"chat" (id=${chatMessageId})`,
      eventTimeoutMs,
    );
    const leaderboardMatches = await waitForAllFrames(
      clientsB,
      (m) =>
        m.type === 'leaderboard' &&
        m.matchId === matchId &&
        Array.isArray(m.leaderboard) &&
        m.leaderboard.some((entry) => entry.userId === fanUserId && entry.points === 10),
      `"leaderboard" (userId=${fanUserId}, points=10)`,
      eventTimeoutMs,
    );

    // 8. Cross-check REST consistency on Instance B.
    const lbResB = await fetchJson(`${urlB}/api/matches/${encodeURIComponent(matchId)}/leaderboard`);
    const lbConsistent =
      lbResB.ok &&
      Array.isArray(lbResB.json) &&
      lbResB.json.some((entry) => entry.userId === fanUserId && entry.points === 10);

    const ballsResB = await fetchJson(
      `${urlB}/api/matches/${encodeURIComponent(matchId)}/balls?since=${prevSeq}`,
    );
    const ballsConsistent =
      ballsResB.ok &&
      Array.isArray(ballsResB.json?.balls) &&
      ballsResB.json.balls.some((b) => b.seq === probeBall.ball.seq) &&
      ballsResB.json.balls.some((b) => b.seq === finalBall.ball.seq);

    const maxLatency = (matches, sentAt) =>
      Math.max(...matches.map((m) => Math.max(0, m.receivedAtPerf - sentAt)));

    const passed = lbConsistent && ballsConsistent;

    printTable('Two-Instance Redis Pub/Sub Verification Summary', [
      ['Write instance (A)', urlA],
      ['WS read instance (B)', `${urlB} (${clientsB.length} connected clients)`],
      ['Match / target over', `${matchId} / innings ${targetInnings}, over ${targetOver} (0 runs -> "0-5")`],
      ['"ball" frame A->B', `${ballMatches.length}/${clientsB.length} clients (seq=${probeBall.ball.seq}, max ${formatMs(maxLatency(ballMatches, probeBall.sentAtPerf))})`],
      ['"commentary" frame A->B', `${commentaryMatches.length}/${clientsB.length} clients (ballSeq=${probeBall.ball.seq}, max ${formatMs(maxLatency(commentaryMatches, probeBall.sentAtPerf))})`],
      ['"chat" frame A->B', `${chatMatches.length}/${clientsB.length} clients (id=${chatMessageId}, max ${formatMs(maxLatency(chatMatches, chatSentAtPerf))})`],
      ['"leaderboard" frame A->B', `${leaderboardMatches.length}/${clientsB.length} clients (exact 10 pts, max ${formatMs(maxLatency(leaderboardMatches, leaderboardTriggerSentAt))})`],
      ['Instance B REST leaderboard', lbConsistent ? 'OK' : 'FAIL'],
      ['Instance B REST balls replay', ballsConsistent ? 'OK' : 'FAIL'],
      ['Result', passed ? 'PASS' : 'FAIL'],
    ]);

    if (!passed) {
      process.exitCode = 1;
    }
  } finally {
    await Promise.all(clientsB.map((c) => c.close()));
    await stopAllSpawned();
    process.removeListener('SIGINT', handleSignal);
    process.removeListener('SIGTERM', handleSignal);
  }
}

main().catch((err) => {
  console.error(`\nFAIL: ${err instanceof Error ? err.message : String(err)}`);
  process.exit(1);
});
