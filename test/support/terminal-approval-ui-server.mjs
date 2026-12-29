// Run from the project root. Forward the printed relayPort with adb reverse.
// Only the desktop transport is simulated. No CLI, socket discovery or shell.
import { mkdirSync, mkdtempSync, writeFileSync } from 'node:fs';
import { EventEmitter } from 'node:events';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { setTimeout as wait } from 'node:timers/promises';
import { AppServerClient } from '../../src/app-server-client.mjs';
import { relayRequest, startCompanion } from '../../src/companion.mjs';
import { generateLanCertificate } from '../../src/lan.mjs';
import { digest, secret } from '../../src/protocol.mjs';
import { createRelay } from '../../src/relay.mjs';
import { StandaloneAdapter } from '../../src/standalone-adapter.mjs';

const loopback = '127.0.0.1';
const acceptThreadId = 'qa-terminal-accept', declineThreadId = 'qa-terminal-decline';
const name = '终端审批测试电脑';
const cwd = 'C:\\PocketQA\\示例项目';
const writeJson = (path, value) => writeFileSync(path, JSON.stringify(value), { mode: 0o600 });

function scenario(id, requestId, expected) {
  const title = expected === 'accept' ? '允许一次' : '拒绝';
  const turnId = id + '-turn';
  const command = "Write-Output '" + '终端长命令显示测试 '.repeat(48) + 'QA_' + expected.toUpperCase() + "_END'";
  return {
    request: { id: requestId, method: 'item/commandExecution/requestApproval', params: {
      threadId: id, turnId, itemId: id + '-item', command, cwd,
      reason: '测试手机端的终端审批，本次演示不会运行命令。', availableDecisions: ['accept', 'decline'],
    } },
    thread: { id, name: '终端审批 · ' + title, cwd, projectId: 'qa-project', model: 'qa-model',
      updatedAt: Math.floor(Date.now() / 1000), status: { type: 'active', activeFlags: ['waitingOnApproval'] },
      turns: [{ id: turnId, status: 'inProgress', items: [
        { id: id + '-user', type: 'userMessage', content: [{ type: 'text', text: '请演示终端命令审批。' }] },
      ] }] },
    result: { requestId, expected, replayedBeforeResume: false, versionMatched: false, replies: [], readBack: false },
  };
}

function isolatedAdapter(resultsPath) {
  const chats = [scenario(acceptThreadId, 0, 'accept'), scenario(declineThreadId, 7, 'decline')];
  function record() {
    const passed = chats.every(({ result: r }) => r.replayedBeforeResume && r.versionMatched && r.readBack &&
      r.replies.length === 1 && r.replies[0].id === r.requestId && r.replies[0].result.decision === r.expected);
    writeJson(resultsPath, { passed, threads: Object.fromEntries(chats.map(c => [c.thread.id, c.result])) });
  }
  record();
  const desktop = new AppServerClient({ env: {}, timeoutMs: 1000 });
  desktop.connect = async () => {};
  const receive = frame => desktop.receive(JSON.parse(JSON.stringify(frame)));
  desktop.send = frame => {
    const { method, id, params } = frame;
    if (!method) {
      const chat = chats.find(c => c.request.id === id);
      const decision = frame.result?.decision;
      if (!chat || !['accept', 'decline'].includes(decision)) throw new Error('测试桌面收到未知审批。');
      chat.result.replies.push({ id, result: { decision } });
      const thread = chat.thread, turn = thread.turns[0];
      thread.status = { type: 'idle' }; turn.status = 'completed';
      turn.completedAt = thread.updatedAt = Math.floor(Date.now() / 1000);
      turn.items.push({ type: 'agentMessage', id: thread.id + '-answer',
        text: decision === 'accept' ? '电脑已收到允许一次' : '电脑已收到拒绝' });
      record();
      receive({ method: 'serverRequest/resolved', params: { threadId: thread.id, requestId: id } });
      receive({ method: 'turn/completed', params: { threadId: thread.id, turn } });
      return;
    }
    const chat = chats.find(c => c.thread.id === params.threadId);
    let result;
    if (method === 'thread/loaded/list') result = { data: chats.map(c => c.thread.id) };
    else if (method === 'thread/list') result = { data: params.archived ? [] : chats.map(c => c.thread) };
    else if (method === 'project/list') result = { data: [{ id: 'qa-project', name: '示例项目', roots: [{ path: cwd }] }] };
    else if (!chat) throw new Error('只允许测试对话。');
    else if (method === 'thread/queue/list') result = { data: [] };
    else if (method === 'thread/read' || method === 'thread/resume') {
      if (method === 'thread/resume' && !chat.result.replies.length) {
        receive(chat.request); // Deliver the server request before resolving thread/resume.
        chat.result.replayedBeforeResume = true;
        record();
      }
      result = { thread: chat.thread };
    } else throw new Error('测试桌面不执行命令。');
    receive({ id, result });
  };

  // Keep the catalog and the writer on distinct channels, as on Windows.
  // Sharing one emitter would bypass the late-subscriber replay under test.
  const catalog = new EventEmitter();
  catalog.pages = (...args) => desktop.pages(...args);
  catalog.close = () => {};
  const adapter = new StandaloneAdapter({
    server: catalog, platform: 'win32', createSharedClient: () => desktop, catalog: false, runtimeCatalog: false,
    callerThreadId: 'qa-isolated', readQueuedFollowUps: async () => ({}),
  });
  adapter.ensureDesktopIpc = async () => { throw new Error('测试环境禁止连接真实桌面。'); };
  adapter.ready = true;
  adapter.models = [{ id: 'qa-model', reasoningEfforts: ['medium'] }];
  const call = adapter.call.bind(adapter);
  adapter.call = async (action, args = {}) => {
    const chat = chats.find(c => c.thread.id === args.threadId);
    if (!['threads.list', 'projects.list', 'models.list'].includes(action) &&
        !(chat && ['thread.read', 'approval.respond'].includes(action))) throw new Error('只允许读取和审批测试对话。');
    const data = await call(action, args);
    if (action === 'approval.respond') {
      chat.result.versionMatched = !!chat.version && args.requestVersion === chat.version;
      record();
    }
    if (action === 'thread.read' && data.requests.length) chat.version = data.requests[0].requestVersion;
    if (action === 'thread.read' && chat.result.replies.length && !data.requests.length &&
        data.thread.lastTurnStatus === 'completed' && data.messages.at(-1)?.text === chat.thread.turns[0].items.at(-1).text) {
      chat.result.readBack = true;
      record();
    }
    return data;
  };
  return adapter;
}

export async function startTerminalFixture(port = 0) {
  if (!Number.isInteger(port) || (port !== 0 && (port < 1024 || port > 65535))) throw new Error('无效测试端口。');
  const base = fileURLToPath(new URL('../../.private/tests/', import.meta.url));
  mkdirSync(base, { recursive: true, mode: 0o700 });
  const directory = mkdtempSync(resolve(base, 'terminal-approval-'));
  const fixturePath = resolve(directory, 'fixture.json'), resultsPath = resolve(directory, 'results.json');
  const { cert, key, pin } = generateLanCertificate([loopback]);
  const adminToken = secret();
  const relay = createRelay({ cert, key, adminToken, allowPeer: ip => ip === loopback, diagnosticSink: () => {} });
  let app;
  async function stop() {
    try { await app?.close(); } finally { await relay.close(); }
  }
  try {
    await new Promise((ok, fail) => { relay.server.once('error', fail); relay.server.listen(port, loopback, ok); });
    const relayPort = relay.server.address().port;
    const hostId = secret().slice(0, 32), mobileToken = secret(), desktopToken = secret(), pairCode = secret();
    const config = { name, hostId, desktopToken, pairCode, managerToken: secret(), key: secret(), pin,
      caCert: cert, relay: 'https://' + loopback + ':' + relayPort };
    await relayRequest(config, '/api/hosts', { name, hostId, desktopToken, pairCode }, adminToken);
    await relayRequest(config, '/api/pair', { hostId, pairCode, mobileToken }, null);
    await relayRequest(config, '/api/pair/decision', { hostId, fingerprint: digest(mobileToken).slice(0, 12), accept: true });
    app = await startCompanion(config, { adapter: isolatedAdapter(resultsPath), port: 0,
      statePath: resolve(directory, 'commands.sqlite'), configPath: resolve(directory, 'companion.json') });
    const deadline = Date.now() + 5000;
    while (!app.status().relayOnline && Date.now() < deadline) await wait(20);
    if (!app.status().relayOnline) throw new Error('本机测试中继连接超时。');
    const profile = { name, hostId, key: config.key, pin, relay: config.relay, mobileToken, approved: true };
    writeJson(fixturePath, { profile, relayPort, acceptThreadId, declineThreadId });
    return { relayPort, fixturePath, resultsPath, stop };
  } catch (error) { await stop(); throw error; }
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const { stop, ...info } = await startTerminalFixture(Number(process.env.TERMINAL_APPROVAL_PORT ?? 0));
  console.log('TERMINAL_APPROVAL_READY', JSON.stringify(info));
  let closing = false;
  const shutdown = async () => {
    if (closing) return;
    closing = true;
    clearTimeout(timer);
    await stop();
  };
  const timer = setTimeout(shutdown, 15 * 60_000);
  for (const signal of ['SIGINT', 'SIGTERM']) process.once(signal, shutdown);
}
