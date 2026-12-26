#!/usr/bin/env node
/**
 * Phase 8: 50-Client Native WebSocket Load & Reconnect Replay Verification
 *
 * Uses Node.js built-in global WebSocket and fetch (zero external dependencies).
 *
 * Example:
 *   node scripts/load-test.mjs --url http://localhost:8080 --match-id demo --clients 50 --disconnect 10
 */
import { performance } from 'node:perf_hooks';
import {
  assertNativeWebSocket,
  fetchJson,
  formatMs,
  getEnv,
  loadDotEnv,
  loginAdmin,
  parseArgs,
  parseNonNegativeInt,
  parsePositiveInt,
  printTable,
  sleep,
  summarizeLatencies,
  toWsBaseUrl,
  waitForHealth,
} from './lib/env.mjs';

const args = parseArgs();
const dotEnv = loadDotEnv();

const baseUrl = String(args.url ?? getEnv(dotEnv, 'BASE_URL', 'http://localhost:8080')).replace(/\/+$/, '');
const wsBaseUrl = toWsBaseUrl(baseUrl);
const matchId = String(args['match-id'] ?? getEnv(dotEnv, 'MATCH_ID', 'demo'));
const clientCount = parsePositiveInt(args.clients, 50, 'clients');
const disconnectCount = parseNonNegativeInt(args.disconnect, Math.min(10, clientCount), 'disconnect');
const liveBallsCount = parsePositiveInt(args['live-balls'], 10, 'live-balls');
const replayBallsCount = parsePositiveInt(args['replay-balls'], 10, 'replay-balls');
const tailBallsCount = parseNonNegativeInt(args['tail-balls'], 2, 'tail-balls');
const intervalMs = parseNonNegativeInt(args['interval-ms'], 80, 'interval-ms');
const timeoutMs = parsePositiveInt(args['timeout-ms'], 15000, 'timeout-ms');
const skipCommentary = Boolean(args['skip-commentary']);

if (disconnectCount > clientCount) {
  throw new Error(`--disconnect (${disconnectCount}) cannot exceed --clients (${clientCount})`);
}

class ClientTracker {
  constructor(id) {
    this.id = id;
    this.ws = null;
    this.allBallSeqs = [];
    this.liveBallSeqs = [];
    this.replayBallSeqs = [];
    this.seenBallSeqs = new Set();
    this.duplicateBallSeqs = [];
    this.phase = 'live';
    this.lastBallSeq = 0;
    this.disconnectedAtLastSeq = null;
    this.nonBallFrames = { commentary: 0, chat: 0, leaderboard: 0, pong: 0, other: 0 };
    this.receivedBySeq = new Map();
    this.liveLatencySendMs = [];
    this.liveLatencyAckMs = [];
    this.errors = [];
  }

  attach(ws, mode = 'live') {
    this.ws = ws;
    this.phase = mode;
  }

  recordMessage(raw, receivedAtPerf, simMetaBySeq) {
    let msg;
    try {
      msg = JSON.parse(raw);
    } catch {
      this.errors.push(`Malformed JSON frame: ${String(raw).slice(0, 120)}`);
      return;
    }

    const type = msg?.type;
    if (type !== 'ball') {
      if (type === 'commentary' || type === 'chat' || type === 'leaderboard' || type === 'pong') {
        this.nonBallFrames[type]++;
      } else {
        this.nonBallFrames.other++;
      }
      return;
    }

    const seq = msg.seq;
    if (!Number.isInteger(seq)) {
      this.errors.push(`Ball frame missing integer seq: ${JSON.stringify(msg).slice(0, 120)}`);
      return;
    }

    if (this.seenBallSeqs.has(seq)) {
      this.duplicateBallSeqs.push(seq);
    } else {
      this.seenBallSeqs.add(seq);
    }

    this.allBallSeqs.push(seq);
    if (this.phase === 'replay') {
      this.replayBallSeqs.push(seq);
    } else {
      this.liveBallSeqs.push(seq);
      const meta = simMetaBySeq.get(seq);
      if (meta) {
        this.liveLatencySendMs.push(Math.max(0, receivedAtPerf - meta.sentAtPerf));
        if (meta.ackAtPerf !== null) {
          this.liveLatencyAckMs.push(Math.max(0, receivedAtPerf - meta.ackAtPerf));
        }
      }
    }

    this.receivedBySeq.set(seq, receivedAtPerf);
    if (seq > this.lastBallSeq) {
      this.lastBallSeq = seq;
    }
  }

  close() {
    const ws = this.ws;
    this.ws = null;
    if (!ws) {
      return Promise.resolve();
    }
    if (ws.readyState === WebSocket.CLOSED) {
      return Promise.resolve();
    }
    return new Promise((resolve) => {
      const timer = setTimeout(() => {
        resolve();
      }, 2500);
      ws.addEventListener(
        'close',
        () => {
          clearTimeout(timer);
          resolve();
        },
        { once: true },
      );
      try {
        ws.close(1000, 'load-test done');
      } catch {
        clearTimeout(timer);
        resolve();
      }
    });
  }
}

function openWebSocket(url, tracker, mode, simMetaBySeq, connectTimeoutMs) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(url);
    tracker.attach(ws, mode);

    const timer = setTimeout(() => {
      try {
        ws.close();
      } catch {
        // Ignore close error on timeout.
      }
      reject(new Error(`Client #${tracker.id} WebSocket open timed out after ${connectTimeoutMs}ms`));
    }, connectTimeoutMs);

    ws.addEventListener(
      'open',
      () => {
        clearTimeout(timer);
        resolve(ws);
      },
      { once: true },
    );

    ws.addEventListener('message', (event) => {
      const receivedAt = performance.now();
      if (typeof event.data === 'string') {
        tracker.recordMessage(event.data, receivedAt, simMetaBySeq);
      }
    });

    ws.addEventListener('error', () => {
      if (ws.readyState !== WebSocket.OPEN) {
        clearTimeout(timer);
        reject(new Error(`Client #${tracker.id} failed to connect to ${url}`));
      } else {
        tracker.errors.push('WebSocket error during active session');
      }
    });
  });
}

async function waitForClientsToReceiveSeqs(clients, requiredSeqs, maxWaitMs, label) {
  const deadline = Date.now() + maxWaitMs;
  while (Date.now() < deadline) {
    const allDone = clients.every((client) =>
      requiredSeqs.every((seq) => client.seenBallSeqs.has(seq)),
    );
    if (allDone) {
      return;
    }
    await sleep(25);
  }
  const missingSummary = clients
    .map((c) => {
      const missing = requiredSeqs.filter((s) => !c.seenBallSeqs.has(s));
      return missing.length ? `#${c.id}:missing[${missing.join(',')}]` : null;
    })
    .filter(Boolean)
    .slice(0, 8);
  throw new Error(
    `Timed out waiting for ${label} after ${maxWaitMs}ms. Sample missing: ${missingSummary.join(' ')}`,
  );
}

function checkStrictSequence(seqs) {
  const gaps = [];
  const outOfOrder = [];
  const seen = new Set();
  const duplicates = [];

  for (let i = 0; i < seqs.length; i++) {
    const cur = seqs[i];
    if (seen.has(cur)) {
      duplicates.push(cur);
    }
    seen.add(cur);
    if (i > 0) {
      const prev = seqs[i - 1];
      if (cur <= prev) {
        outOfOrder.push(`${prev}->${cur}`);
      } else if (cur > prev + 1) {
        gaps.push(`${prev}->${cur}`);
      }
    }
  }
  return { gaps, outOfOrder, duplicates };
}

async function simulateBall(adminToken, simMetaBySeq, ballNumber) {
  const payload = skipCommentary
    ? { runsBatter: ballNumber % 2 === 0 ? 1 : 0, extras: 0, isWicket: false, commentary: `Load test ball #${ballNumber}` }
    : { runsBatter: ballNumber % 2 === 0 ? 1 : 0, extras: 0, isWicket: false };

  const sentAtPerf = performance.now();
  const res = await fetchJson(`${baseUrl}/api/matches/${encodeURIComponent(matchId)}/simulate`, {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${adminToken}`,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify(payload),
  });
  const ackAtPerf = performance.now();

  if (!res.ok || !Number.isInteger(res.json?.ball?.seq)) {
    throw new Error(
      `POST /api/matches/${matchId}/simulate failed (HTTP ${res.status}): ${res.text}`,
    );
  }
  const seq = res.json.ball.seq;
  simMetaBySeq.set(seq, { sentAtPerf, ackAtPerf });
  return seq;
}

async function main() {
  assertNativeWebSocket();
  console.log(`Krikbuzz Live — WebSocket Load & Replay Verification`);
  console.log(`Target: ${baseUrl} | Match: ${matchId} | Clients: ${clientCount} (disconnect: ${disconnectCount})`);

  await waitForHealth(baseUrl, timeoutMs);

  const matchRes = await fetchJson(`${baseUrl}/api/matches/${encodeURIComponent(matchId)}`);
  if (!matchRes.ok) {
    throw new Error(`Failed to fetch match "${matchId}" (HTTP ${matchRes.status}): ${matchRes.text}`);
  }
  const initialLastSeq = matchRes.json?.lastSeq ?? 0;

  const adminToken =
    (args.token ?? getEnv(dotEnv, 'ADMIN_TOKEN', '')) ||
    (await loginAdmin(
      baseUrl,
      args['admin-email'] ?? getEnv(dotEnv, 'ADMIN_EMAIL', ''),
      args['admin-password'] ?? getEnv(dotEnv, 'ADMIN_PASSWORD', ''),
    ));

  const simMetaBySeq = new Map();
  const clients = Array.from({ length: clientCount }, (_, idx) => new ClientTracker(idx + 1));

  const liveSeqs = [];
  const offlineSeqs = [];
  const tailSeqs = [];
  let failure = null;
  let totalBallFramesReceived = 0;
  let replayExactClients = 0;
  let liveGapEvents = 0;
  let liveOutOfOrderEvents = 0;
  let liveDuplicateEvents = 0;
  let replayGapEvents = 0;
  let replayOutOfOrderEvents = 0;
  let replayDuplicateEvents = 0;
  let clientErrors = 0;
  let unexpectedExternalBalls = 0;

  try {
    // 1. Open all N concurrent native WebSocket connections to /ws?matchId=<id>.
    const initialWsUrl = `${wsBaseUrl}/ws?matchId=${encodeURIComponent(matchId)}`;
    await Promise.all(
      clients.map((client) => openWebSocket(initialWsUrl, client, 'live', simMetaBySeq, timeoutMs)),
    );
    await sleep(150);
    console.log(`Connected ${clients.length} concurrent WebSocket clients (initial lastSeq=${initialLastSeq}).`);

    // 2. Phase 1: Simulate live balls while all N clients are connected.
    for (let i = 1; i <= liveBallsCount; i++) {
      const seq = await simulateBall(adminToken, simMetaBySeq, i);
      liveSeqs.push(seq);
      if (intervalMs > 0 && i < liveBallsCount) {
        await sleep(intervalMs);
      }
    }
    await waitForClientsToReceiveSeqs(clients, liveSeqs, timeoutMs, `Phase 1 live balls (${liveSeqs.length})`);

    // Track if a background simulator also ticked while we ran.
    const expectedLiveSet = new Set(liveSeqs);
    const maxObservedPhase1 = Math.max(...clients.map((c) => c.lastBallSeq));
    if (maxObservedPhase1 > liveSeqs[liveSeqs.length - 1]) {
      unexpectedExternalBalls += maxObservedPhase1 - liveSeqs[liveSeqs.length - 1];
    }

    // 3. Phase 2: Disconnect subset, simulate additional balls, reconnect with ?since=<lastBallSeq>.
    const disconnectedClients = clients.slice(0, disconnectCount);
    const stayedClients = clients.slice(disconnectCount);

    await Promise.all(
      disconnectedClients.map(async (client) => {
        client.disconnectedAtLastSeq = client.lastBallSeq;
        await client.close();
      }),
    );
    await sleep(150);

    for (let i = 1; i <= replayBallsCount; i++) {
      const seq = await simulateBall(adminToken, simMetaBySeq, liveBallsCount + i);
      offlineSeqs.push(seq);
      if (intervalMs > 0 && i < replayBallsCount) {
        await sleep(intervalMs);
      }
    }

    if (stayedClients.length > 0) {
      await waitForClientsToReceiveSeqs(
        stayedClients,
        offlineSeqs,
        timeoutMs,
        `stay-connected live balls (${offlineSeqs.length})`,
      );
    }

    // Reconnect the disconnected subset concurrently using ?since=<lastBallSeq>.
    await Promise.all(
      disconnectedClients.map((client) => {
        const replayUrl = `${wsBaseUrl}/ws?matchId=${encodeURIComponent(matchId)}&since=${client.disconnectedAtLastSeq}`;
        return openWebSocket(replayUrl, client, 'replay', simMetaBySeq, timeoutMs);
      }),
    );

    // Optional tail balls verify seamless replay -> live handoff with zero gaps/duplicates.
    for (let i = 1; i <= tailBallsCount; i++) {
      const seq = await simulateBall(adminToken, simMetaBySeq, liveBallsCount + replayBallsCount + i);
      tailSeqs.push(seq);
      if (intervalMs > 0 && i < tailBallsCount) {
        await sleep(intervalMs);
      }
    }

    const finalRequiredSeqs = [...offlineSeqs, ...tailSeqs];
    await waitForClientsToReceiveSeqs(
      clients,
      finalRequiredSeqs,
      timeoutMs,
      `Phase 2 replay + tail balls (${finalRequiredSeqs.length})`,
    );

    // Give any trailing frames a brief moment to arrive so duplicates/out-of-order frames are caught.
    await sleep(250);

    const finalExpectedSeq = Math.max(...liveSeqs, ...offlineSeqs, ...tailSeqs);
    const allSimulatedSeqs = [...liveSeqs, ...offlineSeqs, ...tailSeqs];

    // Evaluate sequence integrity strictly on "ball" frames.
    for (const client of clients) {
      totalBallFramesReceived += client.allBallSeqs.length;
      clientErrors += client.errors.length;

      const liveCheck = checkStrictSequence(client.liveBallSeqs);
      liveGapEvents += liveCheck.gaps.length;
      liveOutOfOrderEvents += liveCheck.outOfOrder.length;
      liveDuplicateEvents += liveCheck.duplicates.length;

      if (client.disconnectedAtLastSeq !== null) {
        const replayCheck = checkStrictSequence(client.replayBallSeqs);
        replayGapEvents += replayCheck.gaps.length;
        replayOutOfOrderEvents += replayCheck.outOfOrder.length;
        replayDuplicateEvents += replayCheck.duplicates.length;

        const expectedStart = client.disconnectedAtLastSeq + 1;
        const missedAfterDisconnect = finalSimulatedAfter(allSimulatedSeqs, client.disconnectedAtLastSeq);
        const startsExactly =
          client.replayBallSeqs.length > 0 && client.replayBallSeqs[0] === expectedStart;
        const coversAllMissed = missedAfterDisconnect.every((seq) =>
          client.replayBallSeqs.includes(seq),
        );
        const coversThroughFinal =
          client.replayBallSeqs[client.replayBallSeqs.length - 1] >= finalExpectedSeq;

        if (
          startsExactly &&
          coversAllMissed &&
          coversThroughFinal &&
          replayCheck.gaps.length === 0 &&
          replayCheck.outOfOrder.length === 0 &&
          replayCheck.duplicates.length === 0
        ) {
          replayExactClients++;
        }
      } else {
        // Stay-connected client must have received every simulated ball in the run.
        const missing = allSimulatedSeqs.filter((seq) => !client.seenBallSeqs.has(seq));
        if (missing.length > 0) {
          liveGapEvents += missing.length;
        }
      }
    }

    // Backfill latency stats from live-phase clients (excludes replayed balls).
    const allLiveSendLatencies = clients.flatMap((c) => c.liveLatencySendMs);
    const allLiveAckLatencies = clients.flatMap((c) => c.liveLatencyAckMs);
    const sendStats = summarizeLatencies(allLiveSendLatencies);
    const ackStats = summarizeLatencies(allLiveAckLatencies);

    const nonBallTotals = clients.reduce(
      (acc, c) => {
        acc.commentary += c.nonBallFrames.commentary;
        acc.chat += c.nonBallFrames.chat;
        acc.leaderboard += c.nonBallFrames.leaderboard;
        acc.pong += c.nonBallFrames.pong;
        acc.other += c.nonBallFrames.other;
        return acc;
      },
      { commentary: 0, chat: 0, leaderboard: 0, pong: 0, other: 0 },
    );

    const passed =
      clientErrors === 0 &&
      liveGapEvents === 0 &&
      liveOutOfOrderEvents === 0 &&
      liveDuplicateEvents === 0 &&
      replayGapEvents === 0 &&
      replayOutOfOrderEvents === 0 &&
      replayDuplicateEvents === 0 &&
      replayExactClients === disconnectCount;

    const totalBroadcast = liveSeqs.length + offlineSeqs.length + tailSeqs.length;
    const rows = [
      ['Target URL', baseUrl],
      ['Match ID', matchId],
      ['Connected clients', `${clientCount} (stayed live: ${stayedClients.length}, reconnected: ${disconnectCount})`],
      ['Balls broadcast', `${totalBroadcast} (live: ${liveSeqs.length}, offline: ${offlineSeqs.length}, tail: ${tailSeqs.length})`],
      ['Ball seq range', `${liveSeqs[0]}..${finalExpectedSeq} (external ticks: ${unexpectedExternalBalls})`],
      ['Total ball frames recv', String(totalBallFramesReceived)],
      ['Non-ball frames ignored', `commentary=${nonBallTotals.commentary}, chat=${nonBallTotals.chat}, leaderboard=${nonBallTotals.leaderboard}, pong=${nonBallTotals.pong}`],
      ['Latency (HTTP send->WS)', `min=${formatMs(sendStats.min)}, median=${formatMs(sendStats.median)}, p95=${formatMs(sendStats.p95)}, max=${formatMs(sendStats.max)} (n=${sendStats.count})`],
      ['Latency (HTTP ack->WS)', `min=${formatMs(ackStats.min)}, median=${formatMs(ackStats.median)}, p95=${formatMs(ackStats.p95)}, max=${formatMs(ackStats.max)} (n=${ackStats.count})`],
      ['Live sequence integrity', `gaps=${liveGapEvents}, outOfOrder=${liveOutOfOrderEvents}, duplicates=${liveDuplicateEvents}`],
      ['Replay accuracy', `${replayExactClients}/${disconnectCount} exact (gaps=${replayGapEvents}, outOfOrder=${replayOutOfOrderEvents}, duplicates=${replayDuplicateEvents})`],
      ['Client errors', String(clientErrors)],
      ['Result', passed ? 'PASS' : 'FAIL'],
    ];

    if (expectedLiveSet.size !== liveSeqs.length) {
      rows.splice(rows.length - 1, 0, ['Note', 'Simulator returned duplicate seq during Phase 1']);
    }

    printTable('50-Client WebSocket Load & Replay Summary', rows);

    if (!passed) {
      process.exitCode = 1;
    }
  } catch (err) {
    failure = err;
    console.error(`\nFAIL: ${err instanceof Error ? err.message : String(err)}`);
    process.exitCode = 1;
  } finally {
    await Promise.all(clients.map((client) => client.close()));
  }

  if (failure) {
    process.exit(1);
  }
}

function finalSimulatedAfter(allSeqs, cursor) {
  return allSeqs.filter((s) => s > cursor);
}

main().catch((err) => {
  console.error(`\nFAIL: ${err instanceof Error ? err.message : String(err)}`);
  process.exit(1);
});
