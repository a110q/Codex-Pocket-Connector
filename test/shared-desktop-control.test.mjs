import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter, once } from 'node:events';
import { spawn } from 'node:child_process';
import { createServer } from 'node:http';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { StandaloneAdapter } from '../src/standalone-adapter.mjs';
import { AppServerClient } from '../src/app-server-client.mjs';
import WebSocket, { WebSocketServer } from 'ws';
import { randomUUID } from 'node:crypto';
import { resolve } from 'node:path';
import { fixture as relayFixture } from './support/connector-fixture.mjs';
import { startCompanion } from '../src/companion.mjs';
import { CipherChannel, digest, secret } from '../src/protocol.mjs';

class SharedBackend extends EventEmitter {
  calls = []; replies = []; connected = 0; closed = 0;
  loaded = ['desktop-chat'];
  thread = { id: 'desktop-chat', name: '电脑原对话', cwd: '/test-project', model: 'test-model', status: { type: 'idle' }, turns: [] };
  settings = { model: 'test-model', reasoningEffort: 'high', activePermissionProfile: ':workspace', approvalPolicy: 'on-request' };
  async connect() { this.connected++; }
  async pages(method) {
    this.calls.push({ method });
    if (method === 'thread/loaded/list') return [...this.loaded];
    if (method === 'thread/turns/list') return structuredClone(this.thread.turns);
    throw Error('Unexpected shared page: ' + method);
  }
  async request(method, params) {
    this.calls.push({ method, params });
    if (method === 'thread/resume') return { thread: structuredClone(this.thread), ...this.settings };
    if (method === 'thread/read') return { thread: structuredClone(this.thread) };
    if (method === 'thread/turns/list') return { data: structuredClone(this.thread.turns), nextCursor: null };
    if (method === 'thread/settings/update') {
      Object.assign(this.settings, params, params.effort ? { reasoningEffort: params.effort } : {});
      if (params.permissions) this.settings.activePermissionProfile = { id: params.permissions };
      if (this.settingsFile) writeFileSync(this.settingsFile, JSON.stringify(this.settings));
      return {};
    }
    if (method === 'turn/start' || method === 'turn/steer') {
      const turn = { id: params.expectedTurnId ?? 'phone-follow-up', status: 'inProgress', items: [{ type: 'userMessage', id: 'phone-message', clientUserMessageId: params.clientUserMessageId, content: params.input }] };
      if (method === 'turn/start') this.thread.turns.push(turn);
      else this.thread.turns.find(t => t.id === params.expectedTurnId).items.push(...turn.items);
      this.thread.status = { type: 'active' };
      if (this.turnError) throw this.turnError;
      return { turn };
    }
    if (method === 'turn/interrupt') { this.thread.status = { type: 'idle' }; this.thread.turns.forEach(t => t.status = 'interrupted'); return {}; }
    if (method === 'thread/queue/list') return { data: [] };
    if (method === 'thread/start') {
      this.thread.id = 'phone-created-chat'; this.thread.cwd = params.cwd;
      this.loaded.push(this.thread.id);
      return { thread: structuredClone(this.thread), ...this.settings };
    }
    if (method === 'thread/name/set') { this.thread.name = params.name; return {}; }
    throw Error('Unexpected shared request: ' + method);
  }
  send(value) { this.replies.push(value); }
  close() { this.closed++; }
}

function fixture(t, { backend = new SharedBackend(), ...options } = {}) {
  const main = new EventEmitter(); main.calls = [];
  main.request = async (method, params) => {
    main.calls.push({ method, params });
    if (method === 'thread/read') return { thread: { ...structuredClone(backend.thread), status: { type: 'notLoaded' } } };
    if (method === 'thread/turns/list') return { data: structuredClone(backend.thread.turns) };
    if (method === 'thread/resume') throw Error('thread desktop-chat already has an active writer');
    throw Error('Unexpected private request: ' + method);
  };
  main.close = () => {};
  const adapter = new StandaloneAdapter({ server: main, catalog: false, runtimeCatalog: false, platform: 'win32',
    createSharedClient: () => backend, ownerRetryDelayMs: 1, sharedRetryMs: 0, ...options });
  adapter.ready = true;
  adapter.models = [{ id: 'test-model', reasoningEfforts: ['high', 'low'] }, { id: 'next-model', reasoningEfforts: ['high', 'low'] }];
  let ipcAttempts = 0;
  adapter.ensureDesktopIpc = async () => { ipcAttempts++; throw Object.assign(Error('connect ENOENT codex-ipc'), { code: 'ENOENT' }); };
  t.after(() => adapter.close());
  return { adapter, backend, main, ipcAttempts: () => ipcAttempts };
}

test('missing Windows codex-ipc sends to the same loaded desktop conversation through its shared writer', async t => {
  const { adapter, backend, main, ipcAttempts } = fixture(t);
  const result = await adapter.call('message.send', { threadId: 'desktop-chat', text: '在电脑原对话继续', clientUserMessageId: 'unique-phone-message' });
  assert.equal(result.turn.id, 'phone-follow-up');
  assert.equal(ipcAttempts(), 0);
  assert.deepEqual(backend.calls.map(c => c.method), ['thread/loaded/list', 'thread/resume', 'thread/read', 'turn/start']);
  assert.equal(backend.calls.at(-1).params.threadId, 'desktop-chat');
  assert.equal(backend.calls.at(-1).params.clientUserMessageId, 'unique-phone-message');
  assert.deepEqual(main.calls, []);
  assert.equal(adapter.ownedThreads.size, 0, 'shared writers must never be treated as Pocket-owned processes');
  assert(adapter.sharedThreads.has('desktop-chat'));
});

test('an active shared desktop turn receives one steer with its existing turn ID', async t => {
  const { adapter, backend, main } = fixture(t);
  backend.thread.status = { type: 'active' };
  backend.thread.turns = [{ id: 'desktop-active-turn', status: 'inProgress', items: [] }];
  await adapter.sendMessage({ threadId: 'desktop-chat', text: '补充要求' });
  const mutation = backend.calls.filter(c => c.method.startsWith('turn/'));
  assert.equal(mutation.length, 1); assert.equal(mutation[0].method, 'turn/steer');
  assert.equal(mutation[0].params.expectedTurnId, 'desktop-active-turn');
  assert.deepEqual(main.calls, []);
});

test('a Mac with no live IPC recovers the exact loaded chat and continues its existing turn', async t => {
  const { adapter, backend, main } = fixture(t, { platform: 'darwin', createSharedClient: undefined });
  adapter.desktopManagementClient = () => backend;
  backend.thread.status = { type: 'active' };
  backend.thread.turns = [{ id: 'running', status: 'inProgress', items: [] }];
  assert.equal((await adapter.readThread({ threadId: 'desktop-chat' })).live, false);
  assert.equal(backend.connected, 0);
  assert.equal((await adapter.readThread({ threadId: 'desktop-chat', recoverLive: true })).live, true);
  await adapter.sendMessage({ threadId: 'desktop-chat', text: '继续', clientUserMessageId: 'one' });
  assert.deepEqual(backend.calls.filter(c => c.method.startsWith('turn/')).map(c => [c.method, c.params.expectedTurnId]), [['turn/steer', 'running']]);
  assert.equal(backend.calls.filter(c => c.method === 'thread/resume').length, 1);
  assert(!main.calls.some(c => c.method === 'thread/resume' || c.method.startsWith('turn/')));
  assert.equal(await adapter.connectSharedDesktop(), null, 'new chats must keep their original route');
});

function reopenedMac(t) {
  const f = fixture(t, { platform: 'darwin', createSharedClient: undefined, verifyDesktopSocket: async socket => socket === '/test/desktop.sock' });
  const { adapter, backend } = f;
  backend.controlSocket = '/test/desktop.sock'; backend.loaded = [];
  backend.thread.path = '/test/desktop-chat.jsonl';
  adapter.desktopManagementClient = () => backend;
  const request = backend.request.bind(backend);
  backend.request = async (method, params) => {
    if (method === 'thread/resume' && !backend.loaded.includes(params.threadId)) backend.loaded.push(params.threadId);
    return request(method, params);
  };
  return f;
}

test('a verified reopened Mac loads the idle original only on explicit send and confirms a lost reply once', async t => {
  const { adapter, backend, main } = reopenedMac(t);
  const threadId = backend.thread.id;
  assert.equal((await adapter.readThread({ threadId, recoverLive: true })).live, false);
  assert.deepEqual(backend.loaded, []);
  backend.turnError = Object.assign(Error('lost reply'), { uncertain: true });
  const result = await adapter.sendMessage({ threadId, text: '继续原对话', clientUserMessageId: 'retry-original' });
  assert.equal(result.recovered, true);
  assert.deepEqual(backend.loaded, [threadId]);
  assert.deepEqual(backend.calls.filter(c => c.method.startsWith('turn/')).map(c => c.params.threadId), [threadId]);
  assert(!main.calls.some(c => c.method === 'thread/resume' || c.method.startsWith('turn/')));
  const read = await adapter.readThread({ threadId, refreshLive: true });
  assert(read.live); assert.equal(read.messages.filter(m => m.text === '继续原对话').length, 1);
});

test('an unloaded Mac chat cannot be resumed on a different socket, while busy, or with a mismatched record', async t => {
  for (const scenario of ['socket', 'active', 'id', 'path', 'cwd', 'resumed-path', 'no-input']) {
    const { adapter, backend, main } = reopenedMac(t);
    if (scenario === 'socket') backend.controlSocket += '-other';
    if (scenario === 'active') backend.thread.turns = [{ id: 'work', status: 'inProgress', items: [] }];
    const request = backend.request;
    backend.request = async (method, params) => {
      const result = await request(method, params);
      if (method === 'thread/read' && ['id', 'path', 'cwd'].includes(scenario)) result.thread[scenario] += '-other';
      if (method === 'thread/resume' && scenario === 'resumed-path') result.thread.path += '-other';
      if (method === 'thread/read' && scenario === 'no-input' && backend.loaded.length) result.thread.canAcceptDirectInput = false;
      return result;
    };
    await assert.rejects(adapter.sendMessage({ threadId: 'desktop-chat', text: '草稿' }), e => e.notSubmitted && !e.uncertain, scenario);
    if (!['resumed-path', 'no-input'].includes(scenario)) assert.deepEqual(backend.loaded, [], scenario);
    assert(![...main.calls, ...backend.calls].some(c => c.method.startsWith('turn/')), scenario);
  }
});

test('Mac send finds the original shared writer when the desktop loads it during private resume', async t => {
  const { adapter, backend, main } = fixture(t, { platform: 'darwin', createSharedClient: undefined });
  backend.loaded = [];
  adapter.desktopManagementClient = () => backend;
  const request = main.request;
  main.request = async (method, params) => {
    if (method === 'thread/resume') backend.loaded.push('desktop-chat');
    return request(method, params);
  };
  assert.equal((await adapter.readThread({ threadId: 'desktop-chat' })).live, false);
  await adapter.sendMessage({ threadId: 'desktop-chat', text: '继续测试', clientUserMessageId: 'first-try' });
  assert.deepEqual(backend.calls.filter(c => c.method.startsWith('turn/')).map(c =>
    [c.method, c.params.threadId, c.params.clientUserMessageId]), [['turn/start', 'desktop-chat', 'first-try']]);
  assert.equal(main.calls.filter(c => c.method === 'thread/resume').length, 1);
  assert(!main.calls.some(c => c.method.startsWith('turn/')));
  const read = await adapter.readThread({ threadId: 'desktop-chat' });
  assert.equal(read.live, true);
  assert.equal(read.messages.filter(m => m.text === '继续测试').length, 1);
});

test('writer discovery waits for a stale concurrent history probe then rechecks the loaded chat', async t => {
  const { adapter, backend } = fixture(t);
  const first = Promise.withResolvers();
  const started = Promise.withResolvers();
  const pages = backend.pages.bind(backend);
  let calls = 0;
  backend.pages = async method => {
    if (++calls === 1) { started.resolve(); return first.promise; }
    return pages(method);
  };
  const stale = adapter.attachSharedThread('desktop-chat');
  await started.promise;
  const fresh = adapter.attachSharedThread('desktop-chat', { writerChanged: true, recover: true });
  first.resolve([]);
  assert.equal(await stale, false);
  assert.equal(await fresh, true);
  assert.equal(backend.calls.filter(c => c.method === 'thread/resume').length, 1);
});

test('a mismatched shared resume never registers the writer or delivers the draft', async t => {
  const { adapter, backend, main } = fixture(t);
  const request = backend.request.bind(backend);
  backend.request = async (method, params) => method === 'thread/resume' ? { thread: { id: 'other-chat' } } : request(method, params);
  await assert.rejects(adapter.sendMessage({ threadId: 'desktop-chat', text: '草稿' }), e => e.notSubmitted && !e.uncertain);
  assert.equal(adapter.sharedThreads.size, 0);
  assert(![...main.calls, ...backend.calls].some(c => c.method.startsWith('turn/')));
});

function privateMac(t, options = {}) {
  const f = fixture(t, { platform: 'darwin', privateDesktopRunning: async () => true, ...options });
  const { main, backend } = f;
  backend.loaded = [];
  backend.thread.path = '/test/desktop-chat.jsonl';
  const request = main.request;
  const queue = [];
  main.request = async (method, params) => {
    if (method === 'thread/read' && !params.includeTurns) return { thread: { ...backend.thread, ...main.readOverride } };
    if (!method.startsWith('thread/queue/')) return request(method, params);
    main.calls.push({ method, params });
    if (method === 'thread/queue/list') return { data: structuredClone(queue) };
    assert.equal(method, 'thread/queue/add');
    assert.equal(params.threadId, backend.thread.id);
    if (main.rejectQueue) throw Object.assign(Error('unsupported'), { code: -32601 });
    const entry = { id: 'queued-on-computer', ...params };
    if (main.lost === 'consumed') backend.thread.turns.push({ id: 'follow-up', status: 'completed', items: [
      { type: 'userMessage', id: 'delivered', clientId: params.clientUserMessageId, content: params.input },
    ] });
    else if (main.lost !== 'unknown') queue.push(entry);
    if (main.lost) throw Object.assign(Error('timeout'), { uncertain: true });
    return { queuedSubmission: entry };
  };
  const args = { threadId: 'desktop-chat', text: '继续处理', clientUserMessageId: randomUUID() };
  return { ...f, args, queue, writes: () => main.calls.filter(c => c.method === 'thread/queue/add').length };
}

test('a private Mac confirms only real stops and never strands a continue action in a paused queue', async t => {
  const { adapter, backend, args, writes } = privateMac(t);
  const turn = { id: 'first', status: 'interrupted', durationMs: null, completedAt: null, items: [] };
  backend.thread.turns.push(turn);
  const read = () => adapter.readThread({ threadId: args.threadId, refreshLive: true });
  const resume = () => adapter.sendMessage({ ...args, clientUserMessageId: randomUUID(), expectedStoppedTurnId: turn.id });
  const running = await read();
  assert.equal(running.stoppedTurn, undefined);
  assert.equal(running.thread.lastTurnStatus, 'unknown');
  await assert.rejects(resume(), e => e.notSubmitted);
  assert.equal(writes(), 0);
  turn.durationMs = 19123;
  assert.deepEqual((await read()).stoppedTurn, { id: 'first', durationMs: 19123 });
  await assert.rejects(resume(), e => e.notSubmitted && /电脑的原对话/.test(e.message));
  assert.equal(writes(), 0);
  assert.equal((await adapter.sendMessage(args)).queued, true);
  const snapshot = await read();
  assert.equal(snapshot.live, false);
  assert.equal(snapshot.messages.at(-1).type, 'queuedUserMessage');
  assert.equal(writes(), 1);
});

test('continue requires a verified empty queue and the same stopped turn after queue discovery', async t => {
  const { adapter, backend } = fixture(t);
  const args = { threadId: 'desktop-chat', text: '继续', expectedStoppedTurnId: 'stopped' };
  backend.thread.turns.push({ id: 'stopped', status: 'interrupted', items: [] });
  const request=backend.request.bind(backend);
  for (const mode of ['timeout', 'queued', 'restarted']) {
    backend.request = async (method, params) => {
      if (method !== 'thread/queue/list') return request(method, params);
      if (mode === 'timeout') throw new Error('timeout');
      if (mode === 'queued') return { data: [{ id: 'first' }] };
      backend.thread.turns.push({ id: 'new', status: 'inProgress', items: [] });
      backend.thread.status = { type: 'active' };
      return { data: [] };
    };
    await assert.rejects(adapter.sendMessage(args), e => e.notSubmitted);
  }
  assert(!backend.calls.some(c => c.method.startsWith('turn/')));
});

test('continue cannot steer another turn or run twice if the desktop has already continued', async t => {
  const { adapter, backend } = fixture(t);
  backend.thread.turns.push({ id: 'stopped', status: 'interrupted', items: [] });
  const resume = id => adapter.sendMessage({ threadId: 'desktop-chat', text: '继续', expectedStoppedTurnId: id });
  await assert.rejects(resume('older'), e => e.notSubmitted);
  await resume('stopped');
  await assert.rejects(resume('stopped'), e => e.notSubmitted);
  assert.deepEqual(backend.calls.filter(c => c.method.startsWith('turn/')).map(c => c.method), ['turn/start']);
});

test('shared reads distinguish queue failure, pending messages and a verified empty queue on stopped threads', async t => {
  const { adapter, backend } = fixture(t);
  backend.thread.turns.push({ id: 'stopped', status: 'interrupted', items: [] });
  const request = backend.request.bind(backend);
  let queue;
  backend.request = async (method, params) => method === 'thread/queue/list' ? { data: queue } : request(method, params);
  const read = () => adapter.readThread({ threadId: 'desktop-chat' });
  assert.equal((await read()).queueUnavailable, true);
  queue = [{ id: 'pending', input: [{ type: 'text', text: '补充' }] }];
  assert.equal((await read()).messages.at(-1).text, '补充');
  queue = [];
  const recovered = await read();
  assert.equal(recovered.queueUnavailable, undefined);
  assert.equal(recovered.messages.length, 0);
  assert.equal(recovered.stoppedTurn.id, 'stopped');
});

test('a connected Mac can queue for an exact existing writer, never from a stale busy marker or another writer', async t => {
  for (const scenario of ['writer','busy-history','other-writer','other-host','changed-path','changed-during-check','read-only']) {
    const { adapter, backend, main, args, writes } = privateMac(t, {
      privateDesktopRunning: async options => {
        if (scenario === 'changed-during-check') main.readOverride = {cwd:'/changed'};
        return options?.confirmedWriter === true;
      },
    });
    if (scenario === 'busy-history') backend.thread.turns.push({id:'past', status:'inProgress', items:[]});
    if (scenario === 'other-host') main.readOverride = {hostId:'other'};
    if (scenario === 'changed-path') main.readOverride = {path:'/changed.jsonl'};
    if (scenario === 'read-only') main.readOverride = {canAcceptDirectInput:false};
    if (scenario === 'other-writer') {
      const request = main.request;
      main.request = async (method, params) => {
        if (method === 'thread/resume') throw Error('thread other already has an active writer');
        return request(method, params);
      };
    }
    if (scenario === 'writer') assert.equal((await adapter.sendMessage(args)).queued, true);
    else await assert.rejects(adapter.sendMessage(args), e => e.notSubmitted && !e.uncertain, scenario);
    assert.equal(writes(), scenario === 'writer' ? 1 : 0, scenario);
    assert(![...main.calls, ...backend.calls].some(c => c.method.startsWith('turn/') || c.method === 'thread/queue/start'));
  }
});

test('an existing queued request is acknowledged after the desktop closes without issuing a second write', async t => {
  let running = true;
  const { adapter, args, writes } = privateMac(t, { privateDesktopRunning: async () => running });
  const existing = await adapter.sendMessage(args);
  running = false;
  assert.deepEqual(await adapter.sendMessage(args), existing);
  await assert.rejects(adapter.sendMessage({...args, clientUserMessageId:randomUUID()}),
    e => e.sendReason === 'desktop-not-verified' && e.notSubmitted && !e.uncertain);
  assert.equal(writes(), 1);
});

test('an already open private Mac queues once in the original chat without interrupting work or claiming live control', async t => {
  for (const busy of [false, true]) {
    const { adapter, backend, main, args, queue, writes } = privateMac(t);
    if (busy) backend.thread.turns.push({ id: 'running', status: 'inProgress', items: [] });
    const result = await adapter.call('message.send', args);
    assert.equal(result.queued, true);
    assert.deepEqual(await adapter.call('message.send', args), result);
    assert.equal(writes(), 1);
    assert.equal(queue[0].clientUserMessageId, args.clientUserMessageId);
    const read = () => adapter.readThread({ threadId: args.threadId, refreshLive: true });
    const snapshot = await read();
    assert.equal(snapshot.live, false);
    assert.deepEqual(snapshot.messages.filter(m => m.type === 'queuedUserMessage').map(m => m.text), [args.text]);
    backend.thread.turns.push({ id: 'canonical', status: 'completed', items: [
      { type: 'userMessage', id: 'consumed', clientId: args.clientUserMessageId, content: queue[0].input },
    ] });
    assert.deepEqual((await read()).messages.filter(m => m.text === args.text).map(m => m.type), ['userMessage']);
    assert(![...main.calls, ...backend.calls].some(c => c.method.startsWith('turn/') || c.method === 'thread/start'));
    if (busy) assert(!main.calls.some(c => c.method === 'thread/resume'));
  }
});

function privateWindows(t, check = async () => true) {
  const f = privateMac(t, { platform: 'win32', privateDesktopRunning: undefined, windowsDesktopRunning: check });
  f.backend.connect = async () => { throw Object.assign(Error('no shared service'), { code: 'ENOENT' }); };
  return f;
}

test('a waking desktop gets a second read-only identity check, followed by a fresh thread check and just one photo submission', async t => {
  for (const changed of [false, true]) {
    let probes = 0;
    const { adapter, args, main, writes, queue } = privateWindows(t, async () => {
      if (++probes === 1) return false;
      if (changed) main.readOverride = { cwd: '/elsewhere' };
      return true;
    });
    const send = adapter.sendMessage({ ...args, imagePaths: ['/fixture/image.jpg'] });
    if (changed) await assert.rejects(send, e => e.notSubmitted && e.sendReason === 'thread-changed');
    else {
      assert.equal((await send).queued, true);
      assert.deepEqual(queue[0].input.map(p => p.type), ['text', 'localImage']);
    }
    assert.equal(probes, 2);
    assert.equal(writes(), changed ? 0 : 1);
  }
});

test('an unresponsive local owner gets one fresh connection, not four full discovery timeouts before queue verification', async t => {
  const { adapter, args, writes } = privateWindows(t);
  const waits = [];
  let opens = 0;
  adapter.ipc = { pending: new Map(), write() {}, close() {} };
  adapter.ensureDesktopIpc = async () => {
    if (!adapter.ipcAvailable) opens++;
    adapter.ipcAvailable = true;
  };
  adapter.request = async (method, params, options) => {
    assert.equal(method, 'thread-owner-discovery');
    waits.push(options.timeoutMs);
    throw Error('Desktop request timed out; delivery is unconfirmed');
  };
  assert.equal((await adapter.sendMessage(args)).queued, true);
  assert.equal(opens, 2);
  assert.equal(waits.length, 2);
  assert(waits.reduce((total, ms) => total + ms, 0) <= 4000);
  assert.equal(writes(), 1);
});

test('a thread snapshot distinguishes a live writer from read-only input on the same connection',async t=>{
  const {adapter,backend}=fixture(t);
  const read=()=>adapter.readThread({threadId:'desktop-chat',refreshLive:true});
  assert.equal((await read()).sendAccess,'direct');
  backend.thread.canAcceptDirectInput=false;
  assert.equal((await read()).sendAccess,'read-only');
  backend.thread.canAcceptDirectInput=true;
  assert.equal((await read()).sendAccess,'direct');
  assert(!backend.calls.some(c=>c.method.startsWith('turn/') || c.method==='thread/queue/add'));
});

test('Windows history-only send reaches the private writer once, for idle and running original chats', async t => {
  for (const busy of [false, true]) {
    let probes = 0;
    const { adapter, backend, main, args, queue, writes } = privateWindows(t, async () => { probes++; return true; });
    if (busy) backend.thread.turns.push({ id: 'original', status: 'inProgress', items: [] });
    const read = () => adapter.readThread({ threadId: args.threadId, refreshLive: true });
    const before=await read();
    assert.equal(before.live, false);assert.equal(before.sendAccess,'verify');
    assert.equal(probes, 0, 'history reads must not poll the process list');
    const result = await adapter.call('message.send', args);
    assert.equal(result.queued, true); assert.equal(probes, 1);
    assert.deepEqual(await adapter.confirmMessage(args), result);
    assert.deepEqual(await adapter.call('message.send', args), result);
    assert.equal(writes(), 1); assert.equal(queue[0].clientUserMessageId, args.clientUserMessageId);
    const snapshot = await read();
    assert.equal(snapshot.live, false);
    assert.deepEqual(snapshot.messages.filter(m => m.type === 'queuedUserMessage').map(m => m.text), [args.text]);
    assert(![...main.calls, ...backend.calls].some(c => c.method.startsWith('turn/') || c.method === 'thread/start'));
    if (busy) assert(!main.calls.some(c => c.method === 'thread/resume'));
  }
});

test('Windows queue refuses mismatches, an absent desktop, a stopped continuation or unavailable queue before writing', async t => {
  for (const scenario of ['closed', 'probe-error', 'other-path', 'other-project', 'archived', 'no-input', 'stopped', 'unsupported', 'writer-changed', 'reconnected']) {
    const { adapter, backend, main, args, writes } = privateWindows(t, async () => {
      if (scenario === 'probe-error') throw Error('failed desktop check');
      if (scenario === 'writer-changed') { adapter.sharedDesktop = backend; adapter.sharedThreads.add(args.threadId); }
      if (scenario === 'reconnected') adapter.queueUnsupportedServers = new WeakSet();
      return scenario !== 'closed';
    });
    if (scenario === 'other-path') main.readOverride = { path: '/other.jsonl' };
    if (scenario === 'other-project') main.readOverride = { cwd: '/different' };
    if (scenario === 'archived') main.readOverride = { archived: true };
    if (scenario === 'no-input') main.readOverride = { canAcceptDirectInput: false };
    if (scenario === 'stopped') args.expectedStoppedTurnId = 'previous';
    if (scenario === 'unsupported') adapter.queueUnsupportedServers.add(main);
    const reason = ['closed', 'probe-error'].includes(scenario) ? 'desktop-not-verified' :
      scenario === 'unsupported' ? 'queue-unsupported' : 'thread-changed';
    await assert.rejects(adapter.sendMessage(args), e => e.notSubmitted && !e.uncertain &&
      (scenario === 'stopped' ? /原对话中继续/.test(e.message) : e.sendReason === reason && e.desktopPlatform === 'win32'), scenario);
    assert.equal(writes(), 0, scenario); assert(!main.calls.some(c => c.method.startsWith('turn/')));
  }
});

test('Windows does not try another queue write if the current server only supports listing', async t => {
  const { main, adapter, args, writes } = privateWindows(t);
  main.rejectQueue = true;
  for (let attempt = 0; attempt < 2; attempt++) {
    await assert.rejects(adapter.sendMessage({ ...args, clientUserMessageId: randomUUID() }),
      e => e.notSubmitted && !e.uncertain && e.sendReason === 'queue-unsupported');
    assert.equal(writes(), 1);
  }
  assert(!main.calls.some(c => c.method.startsWith('turn/')));
});

test('Windows queue reconciles a lost acknowledgement, never writing a second time on uncertainty', async t => {
  for (const lost of ['queued', 'consumed', 'unknown']) {
    const { main, adapter, args, writes } = privateWindows(t);
    main.lost = lost;
    if (lost === 'unknown') await assert.rejects(adapter.sendMessage(args), e => e.uncertain && !e.notSubmitted);
    else assert.equal((await adapter.sendMessage(args))[lost === 'queued' ? 'queued' : 'confirmed'], true);
    assert.equal(!!await adapter.confirmMessage(args), lost !== 'unknown');
    assert.equal(writes(), 1);
  }
});

test('a lost queue reply is reconciled by the original message ID without a second write', async t => {
  for (const lost of ['queued', 'consumed', 'unknown']) {
    const { main, adapter, args, writes } = privateMac(t);
    main.lost = lost;
    if (lost === 'unknown') await assert.rejects(adapter.sendMessage(args), e => e.uncertain && !e.notSubmitted);
    else assert.equal((await adapter.sendMessage(args))[lost === 'queued' ? 'queued' : 'confirmed'], true);
    const receipt = await adapter.confirmMessage(args);
    assert.equal(!!receipt, lost !== 'unknown');
    assert.equal(await adapter.confirmMessage({ ...args, clientUserMessageId: randomUUID() }), null);
    assert.equal(writes(), 1);
  }
});

test('queue requires a running Mac, matching chat and project, compatible inputs and a usable queue', async t => {
  for (const [options, override, model] of [
    [{ platform: 'win32' }], [{ privateDesktopRunning: async () => false }],
    [{}, { id: 'other' }], [{}, { path: '/wrong.jsonl' }], [{}, { cwd: '/other' }],
    [{}, { ephemeral: true }], [{}, { canAcceptDirectInput: false }], [{}, {}, 'next-model'],
  ]) {
    const { main, adapter, args, writes } = privateMac(t, options);
    main.readOverride = override;
    await assert.rejects(adapter.sendMessage({ ...args, model }), e => e.notSubmitted && !e.uncertain);
    assert.equal(writes(), 0);
  }
  const { main, adapter, args, writes } = privateMac(t);
  main.rejectQueue = true;
  await assert.rejects(adapter.sendMessage(args), e => e.notSubmitted && !e.uncertain && e.message.includes('草稿已保留'));
  assert.equal(writes(), 1);
});

test('a Mac without a verified queue keeps the draft unsent and identifies the shared launch action', async t => {
  const { adapter, backend, main } = fixture(t, { platform: 'darwin', createSharedClient: undefined });
  let shared = false;
  adapter.desktopManagementClient = () => shared ? backend : null;
  const args = { threadId: 'desktop-chat', text: '只在点击后发送' };
  await assert.rejects(adapter.sendMessage(args), error => error.code === 'DESKTOP_OWNER_UNAVAILABLE' &&
    error.notSubmitted && !error.uncertain && /跨端同步/.test(error.message));
  shared = true;
  assert.equal((await adapter.readThread({ threadId: args.threadId, recoverLive: true })).live, true);
  assert(![...main.calls, ...backend.calls].some(c => c.method.startsWith('turn/')));
  await adapter.sendMessage(args);
  assert.equal(backend.calls.filter(c => c.method === 'turn/start').length, 1);
});

test('Mac recovery cannot claim another session or blindly resume an active chat', async t => {
  const { adapter, backend, main } = fixture(t, { platform: 'darwin', createSharedClient: undefined });
  adapter.desktopManagementClient = () => backend;
  backend.loaded = ['other-chat'];
  backend.thread.turns = [{ id: 'running', status: 'inProgress', items: [] }];
  assert.equal((await adapter.readThread({ threadId: 'desktop-chat', recoverLive: true })).live, false);
  await assert.rejects(adapter.sendMessage({ threadId: 'desktop-chat', text: '继续' }), e => e.notSubmitted);
  assert(backend.connected > 0);
  assert([...backend.calls, ...main.calls].every(c => c.method !== 'thread/resume' && !c.method.startsWith('turn/')));
});

test('shared desktop reads and completion events publish actual live data, and stop reaches the original turn', async t => {
  const { adapter, backend } = fixture(t);
  backend.thread.status = { type: 'active' };
  backend.thread.turns = [{ id: 'desktop-active-turn', status: 'inProgress', items: [{ id: 'a', type: 'agentMessage', text: '电脑正在输出' }] }];
  const read = await adapter.readThread({ threadId: 'desktop-chat' }, { liveOnly: true });
  assert.equal(read.live, true); assert.equal(read.messages[0].text, '电脑正在输出');
  await adapter.call('turn.stop', { threadId: 'desktop-chat' });
  assert.deepEqual(backend.calls.find(c => c.method === 'turn/interrupt').params, { threadId: 'desktop-chat', turnId: 'desktop-active-turn' });
  const event = once(adapter, 'event');
  backend.emit('request', { id: 7, method: 'item/commandExecution/requestApproval', params: { threadId: 'desktop-chat', turnId: 'desktop-active-turn' } });
  backend.emit('notification', { method: 'turn/completed', params: { threadId: 'desktop-chat' } });
  const [updated] = await event;
  assert.equal(updated.type, 'thread.updated'); assert.equal(updated.data.live, true);
  assert.equal(updated.data.thread.activeTurnId, null);
  assert.equal(await adapter.releaseThread('desktop-chat'), false);
  assert.equal(adapter.approvals.size, 0); assert.equal(adapter.approvalServers.size, 0);
  assert.equal(backend.closed, 0, 'completion must not close the shared server or desktop');
});

test('settings status reads only live data from the matching owned or shared thread without resuming it', async t => {
  for (const shared of [true, false]) {
    const {adapter, backend, main} = fixture(t);
    const args = {threadId:'desktop-chat', model:'test-model', reasoningEffort:'low'};
    if (shared) await adapter.attachSharedThread(args.threadId);
    else { adapter.ownedThreads.add(args.threadId); adapter.threadServers.set(args.threadId, backend); }
    adapter.states.set(args.threadId, {latestThreadSettings:{model:'test-model', effort:'low'}});
    backend.calls = [];
    assert.equal(await adapter.confirmSettings(args), null, 'missing effort must not use the cache');
    backend.thread.reasoningEffort = 'low';
    assert.deepEqual(await adapter.confirmSettings(args), {verified:true, threadId:args.threadId, hostId:'local', settings:{model:args.model, reasoningEffort:'low'}});
    for (const patch of [{reasoningEffort:'high'}, {model:'next-model'}, {status:{type:'notLoaded'}}, {id:'wrong'}, {hostId:'remote'},
      {live:false}, {source:'desktop-history-summary'}, {archived:true}]) {
      const original = backend.thread; backend.thread = {...original, ...patch};
      assert.equal(await adapter.confirmSettings(args), null); backend.thread = original;
    }
    assert.equal(await adapter.confirmSettings({...args, permissionMode:'auto'}), null);
    assert.equal(await adapter.confirmSettings({...args, hostId:'other'}), null);
    assert.equal(main.calls.length, 0);
    assert(backend.calls.every(({method,params}) => method === 'thread/read' && params.includeTurns === false));
  }
});

test('settings recover the original shared writer only before submission, never take over or replay a write', async t => {
  for (const returns of [true, false]) {
    const { adapter, backend, main, args } = privateMac(t);
    const request = main.request;
    main.request = async (method, params) => {
      if (returns && method === 'thread/resume') backend.loaded = [args.threadId];
      return request(method, params);
    };
    const write = adapter.updateSettings({ threadId: args.threadId, model: 'next-model', reasoningEffort: 'low' });
    if (returns) assert.equal((await write).verified, true);
    else await assert.rejects(write, e => e.notSubmitted && !e.uncertain && e.message === '对话控制连接不可用');
    assert.equal(backend.calls.filter(c => c.method === 'thread/settings/update').length, returns ? 1 : 0);
    assert(!main.calls.some(c => c.method === 'thread/settings/update' || c.method.startsWith('turn/')));
  }
});

test('settings validation and pre-write read failures never submit settings or an attached message', async t => {
  const {adapter, backend} = fixture(t);
  const args = {threadId:'desktop-chat', reasoningEffort:'unknown'};
  await assert.rejects(adapter.updateSettings(args), {notSubmitted:true, uncertain:false});
  await assert.rejects(adapter.sendMessage({threadId:args.threadId, text:'test', thinking:'unknown'}), {notSubmitted:true, uncertain:false});
  await assert.rejects(adapter.call('thread.settings.update', {...args, hostId:'other'}), {notSubmitted:true, uncertain:false});
  assert(!backend.calls.some(c => ['thread/settings/update','turn/start','turn/steer'].includes(c.method)));
  const isolated = fixture(t, {sharedDesktop:false});
  isolated.adapter.attachSharedThread = async () => false;
  isolated.main.request = async () => { throw Error('read timed out: private path'); };
  await assert.rejects(isolated.adapter.updateSettings(args), e => e.notSubmitted && !e.uncertain && !e.message.includes('private'));
});

test('shared settings are written and read back, then survive a fresh client reading the saved values', async t => {
  const { adapter, backend } = fixture(t);
  const root = new URL('../.private/tests/', import.meta.url).pathname;
  mkdirSync(root, { recursive: true });
  const directory = mkdtempSync(join(root, 'shared-settings-')); t.after(() => rmSync(directory, { recursive: true, force: true }));
  backend.settingsFile = join(directory, 'settings.json');
  const changed = await adapter.updateSettings({ threadId: 'desktop-chat', model: 'next-model', reasoningEffort: 'low' });
  assert.equal(changed.verified, true); assert.equal(changed.settings.model, 'next-model');
  const saved = JSON.parse(readFileSync(backend.settingsFile, 'utf8'));
  assert.equal(saved.model, 'next-model'); assert.equal(saved.reasoningEffort, 'low');
  adapter.close();
  const fresh = fixture(t); fresh.backend.settings = saved;
  const read = await fresh.adapter.readThread({ threadId: 'desktop-chat' });
  assert.equal(read.thread.settings.model, 'next-model'); assert.equal(read.thread.settings.reasoningEffort, 'low');
});

test('model and effort selected on an active shared chat are verified before its message is steered', async t => {
  const { adapter, backend } = fixture(t);
  backend.thread.status = { type: 'active' }; backend.thread.turns = [{ id: 'running', status: 'inProgress', items: [] }];
  await adapter.sendMessage({ threadId: 'desktop-chat', text: '继续', model: 'next-model', thinking: 'low' });
  const methods = backend.calls.map(c => c.method);
  assert(methods.indexOf('thread/settings/update') < methods.indexOf('turn/steer'));
  assert.equal(backend.settings.model, 'next-model'); assert.equal(backend.settings.reasoningEffort, 'low');
  assert.equal(methods.filter(m => m === 'turn/steer').length, 1);
});

function terminalRequest(id = 0) {
  return { id, method: 'item/commandExecution/requestApproval', params: {
    threadId: 'desktop-chat', turnId: 'turn', itemId: 'command',
    command: "Write-Output '" + '长命令 '.repeat(2000) + "末尾'", availableDecisions: ['accept', 'decline'],
  } };
}

test('terminal approval replayed before resume completes reaches the phone exactly once over the shared writer', async t => {
  for (const decision of ['decline', 'accept']) {
    const { adapter, backend, main, ipcAttempts } = fixture(t);
    const request = backend.request.bind(backend);
    backend.request = async (method, params) => {
      if (method === 'thread/resume') {
        backend.emit('request', terminalRequest());
        backend.emit('request', terminalRequest(1));
        backend.emit('notification', { method: 'serverRequest/resolved', params: { threadId: 'desktop-chat', requestId: 1 } });
        backend.emit('request', { ...terminalRequest(2), params: { threadId: 'another-chat' } });
        assert.equal(adapter.approvals.size, 0, 'nothing can be answered before resume is verified');
      }
      return request(method, params);
    };
    const snapshot = await adapter.call('thread.read', { threadId: 'desktop-chat' });
    assert.equal(snapshot.requests.length, 1);
    const { requestVersion, ...command } = snapshot.requests[0];
    assert.equal(typeof requestVersion, 'string');
    assert.deepEqual(command, terminalRequest());
    const args = { threadId: 'desktop-chat', requestId: '0', decision, requestVersion };
    await assert.rejects(adapter.call('approval.respond', { ...args, requestVersion: 'stale' }), e => e.notSubmitted);
    await assert.rejects(adapter.call('approval.respond', { ...args, decision: 'acceptForSession' }), e => e.notSubmitted);
    await adapter.call('approval.respond', args);
    await assert.rejects(adapter.call('approval.respond', args), /no longer pending/);
    assert.deepEqual(backend.replies, [{ id: 0, result: { decision } }]);
    assert.deepEqual((await adapter.readThread({ threadId: 'desktop-chat' })).requests, []);
    assert.deepEqual(main.calls, []); assert.equal(ipcAttempts(), 0);
  }
});

test('terminal replay never revives a closed request or leaves a closed request blocking the writer', async t => {
  const { adapter, backend } = fixture(t);
  const threadId = 'desktop-chat';
  const request = backend.request.bind(backend);
  backend.request = async (method, params) => {
    if (method === 'thread/resume') {
      backend.emit('request', { ...terminalRequest(0), completed: true });
      backend.emit('request', { ...terminalRequest(1), status: 'resolved' });
    }
    return request(method, params);
  };
  assert.deepEqual((await adapter.readThread({ threadId })).requests.map(r => r.id), []);
  for (const status of ['completed', 'canceled', 'cancelled', 'resolved']) {
    backend.emit('request', terminalRequest(0));
    assert.equal(adapter.hasPendingApproval(threadId), true);
    backend.emit('request', { ...terminalRequest(0), status });
    assert.equal(adapter.hasPendingApproval(threadId), false);
    await assert.rejects(adapter.call('approval.respond', { threadId, requestId: 0, decision: 'accept' }), e => e.notSubmitted);
  }
  adapter.onServerRequest({ ...terminalRequest(1), params: {} });
  adapter.onServerRequest({ ...terminalRequest(2), id: null });
  assert.equal(adapter.approvals.size, 0);
  assert.equal(adapter.approvalServers.size, 0);
  assert.deepEqual(backend.replies, []);
});

test('terminal approvals discarded during resume never leak into a later verified connection', async t => {
  for (const scenario of ['wrong-thread', 'turn-completed', 'disconnect']) {
    const { adapter, backend } = fixture(t);
    const request = backend.request.bind(backend);
    backend.request = async (method, params) => {
      const result = await request(method, params);
      if (method === 'thread/resume') {
        backend.emit('request', terminalRequest());
        if (scenario === 'wrong-thread') result.thread.id = 'other';
        if (scenario === 'turn-completed') backend.emit('notification', { method: 'turn/completed', params: { threadId: 'desktop-chat', turn: { id: 'turn' } } });
        if (scenario === 'disconnect') backend.emit('disconnect', new Error('offline'));
      }
      return result;
    };
    assert.equal(await adapter.attachSharedThread('desktop-chat'), scenario === 'turn-completed');
    backend.request = request;
    assert.deepEqual((await adapter.readThread({ threadId: 'desktop-chat' })).requests, []);
    assert.equal(adapter.approvals.size, 0); assert.deepEqual(backend.replies, []);
  }
});

test('terminal JSON-RPC replay, desktop resolution and a replacement using the same ID update the phone in order', async t => {
  const backend = new AppServerClient({ timeoutMs: 200 });
  const { adapter, main } = fixture(t, { backend });
  const replies = [];
  backend.connect = async () => {};
  backend.thread = { id: 'desktop-chat', status: { type: 'active' }, turns: [{ id: 'turn', status: 'inProgress', items: [] }] };
  const receive = value => backend.receive(JSON.parse(JSON.stringify(value)));
  backend.send = ({ method, id, result }) => {
    if (!method) { replies.push({ id, result }); return; }
    if (method === 'thread/resume') receive(terminalRequest(2));
    const data = {
      'thread/loaded/list': { data: ['desktop-chat'] }, 'thread/resume': { thread: backend.thread },
      'thread/read': { thread: backend.thread }, 'thread/turns/list': { data: backend.thread.turns },
      'thread/queue/list': { data: [] },
    }[method];
    assert(data, method); receive({ id, result: data });
  };
  const args = { threadId: 'desktop-chat', requestId: 2, decision: 'accept' };
  const first = await adapter.call('thread.read', args);
  const requestVersion = first.requests[0].requestVersion;
  assert.equal(first.requests[0].params.command, terminalRequest().params.command);
  assert.equal((await adapter.call('thread.read', args)).requests[0].requestVersion, requestVersion);
  const retired = once(adapter, 'event', { signal: AbortSignal.timeout(2000) });
  receive({ method: 'serverRequest/resolved', params: { threadId: 'desktop-chat', requestId: 2 } });
  assert.deepEqual((await retired)[0].data.requests, []);
  const renewed = once(adapter, 'event', { signal: AbortSignal.timeout(2000) });
  const next = terminalRequest(2); next.params.command = 'Write-Output 2';
  receive(next);
  const replacement = (await renewed)[0].data.requests[0];
  assert.notEqual(replacement.requestVersion, requestVersion);
  await assert.rejects(adapter.call('approval.respond', { ...args, requestVersion }), error => error.notSubmitted);
  assert.deepEqual(replies, []);
  await adapter.call('approval.respond', { ...args, requestVersion: replacement.requestVersion });
  assert.deepEqual(replies, [{ id: 2, result: { decision: 'accept' } }]);
  assert.deepEqual((await adapter.call('thread.read', args)).requests, []);
  assert.deepEqual(main.calls, []);
});

test('terminal approval already open on desktop can be read and declined via its owner when shared resume only returns a waiting flag', async t => {
  const { adapter, backend, main } = fixture(t, { readQueuedFollowUps: async () => ({}) });
  backend.thread.status = { type: 'active', activeFlags: ['waitingOnApproval'] };
  backend.thread.turns = [{ id: 'turn', status: 'inProgress', items: [] }];
  const writes = [];
  adapter.owner = async () => 'desktop-owner';
  adapter.broadcast = (method, params, owners) => {
    if (!params.following) return;
    assert.deepEqual(owners, ['desktop-owner']);
    adapter.handleIpc({ type: 'broadcast', method: 'thread-stream-state-changed', version: 13,
      sourceClientId: 'desktop-owner', params: { ...params, change: { type: 'snapshot', revision: 5,
        conversationState: { ...backend.thread, threadRuntimeStatus: backend.thread.status, requests: [terminalRequest(7)] } } } });
  };
  adapter.request = async (...args) => { writes.push(args); return { result: { ok: true } }; };
  const snapshot = await adapter.call('thread.read', { threadId: 'desktop-chat', tailOnly: true });
  assert.equal(snapshot.requests.length, 1);
  const { requestVersion, ...command } = snapshot.requests[0];
  assert.equal(typeof requestVersion, 'string');
  assert.deepEqual(command, terminalRequest(7));
  adapter.onServerRequest({ ...terminalRequest(7), params: { threadId: 'different' } });
  await adapter.call('approval.respond', { threadId: 'desktop-chat', requestId: 7, decision: 'decline', requestVersion });
  await assert.rejects(adapter.call('approval.respond', { threadId: 'desktop-chat', requestId: 7, decision: 'accept', requestVersion }), e => e.notSubmitted);
  assert.deepEqual(writes, [['thread-follower-command-approval-decision', {
    conversationId: 'desktop-chat', requestId: 7, decision: 'decline',
  }, { hostId: 'local', targetClientId: 'desktop-owner' }]]);
  assert.deepEqual(backend.replies, []); assert.deepEqual(main.calls, []);
  backend.thread.status = { type: 'active', activeFlags: [] };
  assert.deepEqual((await adapter.readThread({ threadId: 'desktop-chat' })).requests, []);
  await assert.rejects(adapter.call('approval.respond', { threadId: 'desktop-chat', requestId: 7, decision: 'accept' }));
  assert.equal(writes.length, 1);
});

test('terminal waiting flags alone never manufacture a command approval from history', async t => {
  const { adapter, backend } = fixture(t);
  backend.thread.status = { type: 'active', activeFlags: ['waitingOnApproval'] };
  backend.thread.turns = [{ id: 'turn', status: 'inProgress', items: [{ type: 'commandExecution', id: 'command', command: 'Write-Output 1' }] }];
  const snapshot = await adapter.call('thread.read', { threadId: 'desktop-chat' });
  assert.deepEqual(snapshot.requests, []);
  assert.deepEqual(snapshot.thread.threadRuntimeStatus.activeFlags, ['waitingOnApproval']);
  await assert.rejects(adapter.call('approval.respond', { threadId: 'desktop-chat', requestId: 'command', decision: 'accept' }));
  assert.deepEqual(backend.replies, []);
});

test('terminal request arriving during owner discovery takes priority over a waiting-only read', async t => {
  const { adapter, backend } = fixture(t);
  backend.thread.status = { type: 'active', activeFlags: ['waitingOnApproval'] };
  adapter.desktopOwner = async () => { backend.emit('request', terminalRequest(6)); return 'desktop-owner'; };
  const snapshot = await adapter.call('thread.read', { threadId: 'desktop-chat' });
  assert.deepEqual(snapshot.requests.map(request => request.id), [6]);
  assert.equal(adapter.subscriptions.size, 0);
  assert.deepEqual(backend.replies, []);
});

test('terminal decisions do not cross a reconnect or drop another writer’s pending request', async t => {
  const { adapter, main, backend } = fixture(t);
  const replies = []; main.send = reply => replies.push(reply);
  await adapter.readThread({ threadId: 'desktop-chat' });
  backend.emit('request', terminalRequest(9));
  main.emit('request', { ...terminalRequest(9), params: { threadId: 'private-chat' } });
  main.emit('disconnect', new Error('disconnected'));
  adapter.ready = true;
  await assert.rejects(adapter.call('approval.respond', { threadId: 'private-chat', requestId: 9, decision: 'accept' }), e => e.notSubmitted);
  assert.deepEqual(replies, []);
  await adapter.call('approval.respond', { threadId: 'desktop-chat', requestId: 9, decision: 'decline' });
  assert.deepEqual(backend.replies, [{ id: 9, result: { decision: 'decline' } }]);
});

test('shared approval replies return through their original connection and ignore unrelated requests', async t => {
  const { adapter, backend, main } = fixture(t);
  await adapter.readThread({ threadId: 'desktop-chat' });
  backend.emit('request', { id: 42, method: 'item/commandExecution/requestApproval', params: { threadId: 'desktop-chat', turnId: 'turn', itemId: 'command', command: 'test command' } });
  backend.emit('request', { id: 43, method: 'unsupported/desktopRequest', params: { threadId: 'unrelated-chat' } });
  await adapter.call('approval.respond', { threadId: 'desktop-chat', requestId: 42, decision: 'accept' });
  assert.equal(backend.replies.length, 1); assert.equal(backend.replies[0].id, 42);
  assert.deepEqual(backend.replies[0].result, { decision: 'accept' });
  assert.equal(adapter.approvals.size, 0); assert.deepEqual(main.calls, []);
});

test('a daemon holding other conversations cannot receive a resume or a turn for this desktop chat', async t => {
  const { adapter, backend, main } = fixture(t);
  backend.loaded = ['unrelated-chat'];
  await assert.rejects(adapter.sendMessage({ threadId: 'desktop-chat', text: '不能发错对话' }), e => e.code === 'DESKTOP_OWNER_UNAVAILABLE' && e.notSubmitted && !e.uncertain);
  assert(backend.calls.every(c => c.method === 'thread/loaded/list'));
  assert(!main.calls.some(c => c.method.startsWith('turn/')));
});

test('an unavailable proxy retains the existing IPC route instead of failing previously working clients', async t => {
  const { adapter, backend } = fixture(t);
  backend.connect = async () => { throw Object.assign(Error('no daemon'), { code: 'ENOENT' }); };
  let calls = 0;
  adapter.desktopOwner = async () => 'legacy-desktop';
  adapter.request = async method => { assert.equal(method, 'thread-follower-start-turn'); calls++; return { result: { sent: true } }; };
  const proto = Object.getPrototypeOf(StandaloneAdapter.prototype), original = proto.readThread;
  proto.readThread = async () => ({ source: 'desktop-live', thread: { id: 'desktop-chat', activeTurnId: null } });
  try { assert.deepEqual(await adapter.sendMessage({ threadId: 'desktop-chat', text: '旧版仍然可用' }), { sent: true }); }
  finally { proto.readThread = original; }
  assert.equal(calls, 1); assert(backend.closed > 0);
});

test('an uncertain shared turn is confirmed by its message ID and is never submitted a second time', async t => {
  const { adapter, backend, main } = fixture(t);
  backend.turnError = Object.assign(Error('proxy disconnected after acceptance'), { uncertain: true });
  const result = await adapter.sendMessage({ threadId: 'desktop-chat', text: '只发送一次', clientUserMessageId: 'once-only' });
  assert.equal(result.confirmed, true); assert.equal(result.recovered, true);
  assert.equal(backend.calls.filter(c => c.method === 'turn/start').length, 1);
  assert.deepEqual(main.calls, []);
});

test('unconfirmed shared delivery never falls back to another writer', async t => {
  const { adapter, backend, main } = fixture(t);
  const request = backend.request.bind(backend);
  backend.request = async (method, params) => {
    if (method === 'turn/start') { backend.calls.push({ method, params }); backend.emit('disconnect', Error('proxy closed')); throw Object.assign(Error('delivery unknown'), { uncertain: true }); }
    return request(method, params);
  };
  await assert.rejects(adapter.sendMessage({ threadId: 'desktop-chat', text: '回执未知' }), e => e.uncertain === true);
  assert.equal(backend.calls.filter(c => c.method === 'turn/start').length, 1);
  assert(main.calls.every(c => c.method === 'thread/turns/list'));
});

test('closing during a shared ownership probe cancels the send and cannot resurrect the connection', async t => {
  const { adapter, backend, main } = fixture(t);
  const started = Promise.withResolvers(), finish = Promise.withResolvers();
  backend.pages = async () => { started.resolve(); return finish.promise; };
  const sending = adapter.sendMessage({ threadId: 'desktop-chat', text: '取消连接' });
  await started.promise; adapter.close(); finish.resolve(['desktop-chat']);
  await assert.rejects(sending, e => e.notSubmitted === true);
  assert.equal(adapter.sharedDesktop, null); assert.equal(adapter.sharedThreads.size, 0);
  assert.deepEqual(backend.calls, []); assert.deepEqual(main.calls, []);
});

test('Windows shared transport launches only the installed official proxy with the selected Codex home', async t => {
  const { adapter } = fixture(t, { createSharedClient: undefined, binary: 'C:\\Codex\\codex.exe', codexHome: 'C:\\Users\\test\\.codex', env: { CODEX_THREAD_ID: 'private', CODEX_APP_TOOLS_PIPE_PATH: 'private' } });
  const client = adapter.sharedDesktopClient(); t.after(() => client.close());
  assert.equal(client.proxy, true); assert.equal(client.controlSocket, undefined);
  assert.equal(client.env.CODEX_HOME, 'C:\\Users\\test\\.codex');
  assert.equal(client.binary, 'C:\\Codex\\codex.exe');
});

test('phone creation without private IPC uses the shared backend and its original writer is kept alive', async t => {
  const { adapter, backend, main, ipcAttempts } = fixture(t);
  adapter.listProjects = async () => ({ projects: [{ projectId: 'test', path: '/test-project' }] });
  const created = await adapter.createThread({ projectId: 'test', text: '手机新建对话', clientUserMessageId: 'phone-create-once' });
  assert.equal(created.threadId, 'phone-created-chat'); assert.equal(ipcAttempts(), 0);
  assert.equal(backend.calls.filter(c => c.method === 'thread/start').length, 1);
  assert.equal(backend.calls.filter(c => c.method === 'turn/start').length, 1);
  assert(adapter.sharedThreads.has(created.threadId)); assert.equal(adapter.ownedThreads.size, 0);
  adapter.close(); assert.equal(backend.thread.turns.length, 1); assert.deepEqual(main.calls, []);
});

async function proxyDaemon(t, receive) {
  const daemon = createServer();
  const wss = new WebSocketServer({ server: daemon, path: '/rpc' });
  wss.on('connection', socket => socket.on('message', data => receive(socket, JSON.parse(data))));
  daemon.listen(0, '127.0.0.1'); await once(daemon, 'listening');
  t.after(async () => {
    for (const socket of wss.clients) socket.terminate();
    wss.close(); await new Promise(resolve => daemon.close(resolve));
  });
  return daemon;
}

test('proxy termination during the opening handshake releases the connection without sending a turn', async t => {
  const client = new AppServerClient({ binary: process.execPath, proxy: true, timeoutMs: 2000,
    spawnProcess: (binary, args, options) => spawn(binary, ['-e', 'process.stdin.once("data", () => process.exit(1))'], options) });
  t.after(() => client.closeAndWait());
  await assert.rejects(client.connect());
  await assert.rejects(client.request('turn/start', { threadId: 'desktop-chat' }), e => e.notSubmitted && !e.uncertain);
  assert.equal(client.socket, null); assert.equal(client.child, null); assert.equal(client.pending.size, 0);
});

test('actual proxy subprocess exchanges WebSocket JSON-RPC with an existing backend and closing it leaves that backend alive', async t => {
  const requests = [], launchArgs = [];
  const daemon = await proxyDaemon(t, (socket, value) => {
    requests.push(value);
    if (value.id == null) return;
    const result = value.method === 'thread/loaded/list' ? { data: ['desktop-chat'], nextCursor: null } : { userAgent: 'isolated-shared-backend' };
    socket.send(JSON.stringify({ id: value.id, result }));
  });
  const client = new AppServerClient({ binary: process.execPath, proxy: true, timeoutMs: 2000,
    spawnProcess(binary, args, options) {
      launchArgs.push(args);
      return spawn(binary, ['test/support/app-server-proxy-fixture.mjs', String(daemon.address().port)], options);
    } });
  t.after(() => client.close());
  await client.connect(); assert.deepEqual(await client.pages('thread/loaded/list'), ['desktop-chat']);
  assert.deepEqual(launchArgs, [['app-server', 'proxy']]);
  assert.deepEqual(requests.map(r => r.method), ['initialize', 'initialized', 'thread/loaded/list']);
  await client.closeAndWait(); assert.equal(daemon.listening, true);
  const second = new WebSocket(`ws://127.0.0.1:${daemon.address().port}/rpc`);
  await once(second, 'open'); second.terminate();
});

test('encrypted phone requests reach the existing writer through a real proxy process and duplicate requests are not resent', async t => {
  const relay = await relayFixture();
  const { config, paths } = await relay.enroll('windows-shared-proxy');
  const backend = new SharedBackend();
  const stateFile = resolve(relay.directory, 'shared-writer-state.json');
  const daemon = await proxyDaemon(t, async (socket, value) => {
    if (value.id == null) return;
    let response;
    try {
      const result = value.method === 'initialize' ? { userAgent: 'isolated-daemon' } : value.method === 'thread/loaded/list' ? { data: await backend.pages(value.method), nextCursor: null } : await backend.request(value.method, value.params);
      writeFileSync(stateFile, JSON.stringify(backend.thread));
      response = { id: value.id, result };
    } catch (error) { response = { id: value.id, error: { code: -32603, message: error.message } }; }
    if (socket.readyState === WebSocket.OPEN) socket.send(JSON.stringify(response));
  });
  const { adapter, main } = fixture(t, { backend, createSharedClient: () => new AppServerClient({ binary: process.execPath, proxy: true, timeoutMs: 2000,
    spawnProcess: (binary, args, options) => {
      assert.deepEqual(args, ['app-server', 'proxy']);
      return spawn(binary, ['test/support/app-server-proxy-fixture.mjs', String(daemon.address().port)], options);
    } }) });
  const app = await startCompanion(config, { adapter, port: 0, statePath: resolve(paths.state, 'commands.sqlite'), configPath: paths.config });
  relay.apps.push(app);
  t.after(() => relay.close());
  const token = secret();
  await relay.call('/api/pair', { hostId: config.hostId, pairCode: config.pairCode, mobileToken: token });
  await relay.call('/api/pair/decision', { hostId: config.hostId, fingerprint: digest(token).slice(0, 12), accept: true }, config.desktopToken);
  const codec = new CipherChannel(config.key, config.hostId, 'mobile'), channel = randomUUID(), messages = [];
  const phone = new WebSocket(relay.defaults.relay.replace('https:', 'wss:') + '/relay', { ca: relay.defaults.caCert, headers: { Authorization: `Bearer ${token}`, 'X-Pocket-Host': config.hostId, 'X-Pocket-Role': 'mobile' } });
  relay.sockets.push(phone);
  const send = value => phone.send(JSON.stringify(codec.encrypt({ ...value, channel })));
  phone.on('message', data => {
    const frame = JSON.parse(data);
    if (frame.type === 'status') { if (frame.peerOnline) send({ type: 'hello', sentAt: Date.now() }); }
    else messages.push(codec.decrypt(frame));
  });
  const until = async condition => {
    const deadline = Date.now() + 5000;
    while (!condition()) { assert(Date.now() < deadline, 'isolated phone request timed out'); await new Promise(resolve => setTimeout(resolve, 10)); }
  };
  await until(() => messages.some(m => m.type === 'hello' && m.desktopReady));
  const request = { type: 'request', id: randomUUID(), action: 'message.send', args: { threadId: 'desktop-chat', text: '从手机继续电脑原对话' }, sentAt: Date.now() };
  send(request); await until(() => messages.some(m => m.type === 'response' && m.id === request.id));
  const response = messages.find(m => m.type === 'response' && m.id === request.id);
  assert.equal(response.error, undefined); assert.equal(response.result.turn.id, 'phone-follow-up');
  send(request); await until(() => messages.filter(m => m.type === 'response' && m.id === request.id).length === 2);
  assert.equal(backend.calls.filter(c => c.method === 'turn/start').length, 1);
  const saved = JSON.parse(readFileSync(stateFile, 'utf8'));
  assert.equal(saved.id, 'desktop-chat'); assert.equal(saved.turns[0].items[0].clientUserMessageId, request.id);
  assert.equal(saved.turns[0].items[0].content[0].text, '从手机继续电脑原对话');
  adapter.disconnectSharedDesktop(adapter.sharedDesktop);
  const readId = randomUUID(); send({ type: 'request', id: readId, action: 'thread.read', args: { threadId: 'desktop-chat' }, sentAt: Date.now() });
  await until(() => messages.some(m => m.type === 'response' && m.id === readId));
  const reread = messages.find(m => m.type === 'response' && m.id === readId);
  assert.equal(reread.error, undefined); assert.equal(reread.result.live, true);
  assert(reread.result.messages.some(m => m.text === '从手机继续电脑原对话'));
  assert.equal(daemon.listening, true); assert.equal(backend.calls.filter(c => c.method === 'turn/start').length, 1);
  assert.deepEqual(main.calls, []);
});

test('an actual proxy exit after turn submission reports uncertain delivery; a closed transport rejects before submission', async t => {
  const daemon = await proxyDaemon(t, (socket, value) => {
    if (value.method === 'turn/start') return socket.terminate();
    if (value.id != null) socket.send(JSON.stringify({ id: value.id, result: {} }));
  });
  const client = new AppServerClient({ binary: process.execPath, proxy: true, timeoutMs: 2000,
    spawnProcess: (binary, args, options) => spawn(binary, ['test/support/app-server-proxy-fixture.mjs', String(daemon.address().port)], options) });
  t.after(() => client.close());
  await client.connect();
  await assert.rejects(client.request('turn/start', { threadId: 'desktop-chat', input: [] }), e => e.uncertain === true && !e.notSubmitted);
  await assert.rejects(client.request('turn/start', { threadId: 'desktop-chat', input: [] }), e => e.notSubmitted === true && !e.uncertain);
  assert.equal(daemon.listening, true);
});

test('Mac settings rejoin a verified reopened desktop on the original chat without creating or sending', async t => {
  const { adapter, backend, main } = reopenedMac(t);
  const result = await adapter.updateSettings({ threadId: 'desktop-chat', model: 'next-model', reasoningEffort: 'low' });
  assert.equal(result.verified, true);
  assert.deepEqual(backend.loaded, ['desktop-chat']);
  assert.deepEqual(backend.calls.filter(c => c.method === 'thread/resume').map(c => c.params.threadId), ['desktop-chat', 'desktop-chat']);
  assert.deepEqual(backend.calls.filter(c => c.method === 'thread/settings/update').map(c => c.params.threadId), ['desktop-chat']);
  assert(!main.calls.some(c => c.method === 'thread/resume'));
  assert(![...main.calls, ...backend.calls].some(c => c.method.startsWith('turn/') || c.method === 'thread/fork'));
});

function authorizedMac(t, { open = async () => 'connected' } = {}) {
  const f = reopenedMac(t);
  const { adapter, backend } = f;
  let state = 'closed', launches = 0;
  adapter.options.desktopControlState = async () => state;
  adapter.options.openSharedIfAllowed = async () => {
    launches++;
    const result = await open();
    if (result) state = result;
    return result;
  };
  adapter.desktopManagementClient = () => state === 'connected' ? backend : null;
  return { ...f, launches: () => launches, setStatus: value => { state = value; } };
}

test('authorized Mac opens sharing on an original settings change or send, never during history or receipt checks', async t => {
  for (const action of ['settings', 'send']) {
    const { adapter, backend, main, launches } = authorizedMac(t);
    const threadId = backend.thread.id;
    assert.equal((await adapter.readThread({ threadId, recoverLive:true })).live, false);
    assert.equal(await adapter.confirmMessage({ threadId, clientUserMessageId:'phone' }), null);
    assert.equal(launches(), 0);
    if (action === 'settings') {
      const result = await adapter.updateSettings({threadId, model:'next-model', reasoningEffort:'low', permissionMode:'read-only'});
      assert.equal(result.verified, true);
      assert.equal(result.settings.permissionMode, 'read-only');
    } else {
      const result = await adapter.sendMessage({ threadId, text:'在原对话发送', clientUserMessageId:'phone' });
      assert.equal(result.turn.id, 'phone-follow-up');
    }
    assert.equal(launches(), 1);
    assert.deepEqual(backend.loaded, [threadId]);
    assert.deepEqual(backend.calls.filter(c => c.method === 'thread/settings/update' || c.method.startsWith('turn/'))
      .map(c => [c.method,c.params.threadId]), [[action === 'settings' ? 'thread/settings/update' : 'turn/start', threadId]]);
    assert(![...backend.calls,...main.calls].some(c => ['thread/fork', 'thread/start','thread/queue/add'].includes(c.method)));
    assert(!main.calls.some(c => c.method === 'thread/resume' || c.method.startsWith('turn/')));
    assert.equal(adapter.ownedThreads.size, 0);
  }
});

test('Mac does not launch an application for an empty change or a known invalid setting', async t => {
  for (const patch of [{}, {model:'unknown'}, {model:'next-model',reasoningEffort:'wrong'}, {reasoningEffort:'unknown'}, {permissionMode:'custom'}]) {
    const { adapter, backend, main, launches } = authorizedMac(t);
    await assert.rejects(adapter.updateSettings({threadId:backend.thread.id, ...patch}), {notSubmitted:true, uncertain:false});
    assert.equal(launches(), 0);
    assert(![...main.calls,...backend.calls].some(c => ['thread/resume','thread/settings/update'].includes(c.method)));
  }
});

test('Mac retries discovery once when sharing becomes available between the initial probe and desktop confirmation', async t => {
  for (const action of ['settings','send']) {
    const { adapter, backend, main, launches, setStatus } = authorizedMac(t);
    const threadId = backend.thread.id;
    setStatus('connected');
    let probes = 0;
    adapter.desktopManagementClient = () => ++probes === 1 ? null : backend;
    if (action === 'settings') {
      assert.equal((await adapter.updateSettings({ threadId, model:'next-model' })).verified, true);
    } else {
      assert.equal((await adapter.sendMessage({ threadId, text:'继续', clientUserMessageId:'phone' })).turn.id, 'phone-follow-up');
    }
    assert.equal(probes, 2);
    assert.equal(launches(), 0);
    assert.deepEqual(backend.calls.filter(c => ['turn/start','thread/settings/update'].includes(c.method))
      .map(c => [c.method,c.params.threadId]), [[action === 'settings' ? 'thread/settings/update' : 'turn/start', threadId]]);
    assert(!main.calls.some(c => c.method === 'thread/resume' || c.method.startsWith('turn/')));
  }
});

test('Mac checks the original project and pending approvals again when the desktop returns', async t => {
  for (const scenario of ['project','approval']) {
    const {adapter, backend, main, launches} = authorizedMac(t,{open:async () => {
      backend.loaded = [threadId];
      if (scenario === 'project') backend.thread.cwd = '/other';
      else adapter.approvals.set(threadId + ':1', {id:1, method:'item/commandExecution/requestApproval',params:{threadId}});
      return 'connected';
    }});
    const threadId = backend.thread.id;
    await assert.rejects(adapter.updateSettings({threadId, model:'next-model'}), {notSubmitted:true, uncertain:false}, scenario);
    assert.equal(launches(), 1);
    assert(![...main.calls,...backend.calls].some(c => ['thread/resume','thread/settings/update','thread/queue/add'].includes(c.method) ||
      c.method.startsWith('turn/')),scenario);
  }
});

test('Mac reuses its connected service for another loaded original before asking legacy IPC, without routing new chats to it', async t => {
  const {adapter, backend, ipcAttempts} = reopenedMac(t);
  backend.loaded = [backend.thread.id];
  assert(await adapter.connectSharedDesktop({ recover:true }));
  const snapshot = await adapter.readThread({threadId:backend.thread.id});
  assert.equal(snapshot.live,true);
  assert.equal(ipcAttempts(),0);
  assert.equal(await adapter.connectSharedDesktop(),null);
});

test('desktop settings distinguish an unshared application from an unreachable original without replay or taking a writer', async t => {
  for (const [state, expected] of [['running','running'],['unconfirmed','unconfirmed'],['connected','unavailable']]) {
    const {adapter, main, backend, args, writes} = privateMac(t, {desktopControlState:async()=>state});
    for (const turnId of [undefined, 'visible']) {
      const change = adapter.updateSettings({threadId:args.threadId, ...(turnId ? {turnId}:{}), model:'next-model'});
      await assert.rejects(change, {notSubmitted:true, uncertain:false, controlState:expected, desktopPlatform:'darwin'});
    }
    assert(![...backend.calls,...main.calls].some(c => ['thread/fork','thread/start','thread/resume','thread/settings/update'].includes(c.method)));
    assert.equal(writes(),0);
  }
});

test('Mac launch failure, installation changes and invalid history cannot hand control to a private writer', async t => {
  for (const scenario of ['closed','unconfirmed','exception','mismatch','archived','no-input','active','live-turn','approval','disconnected']) {
    const {adapter, backend, main, launches} = authorizedMac(t,{open:async () => {
      if (scenario === 'exception') throw Error('private details');
      if (scenario === 'disconnected') adapter.ready = false;
      return ['closed','unconfirmed'].includes(scenario) ? scenario : 'connected';
    }});
    const threadId = backend.thread.id;
    if (scenario === 'archived') backend.thread.archived = true;
    if (scenario === 'no-input') backend.thread.canAcceptDirectInput = false;
    if (scenario === 'active') backend.thread.turns = [{ id:'active', status:'inProgress',items:[] }];
    if (scenario === 'approval') adapter.approvals.set(threadId + ':1',{id:1, method:'item/commandExecution/requestApproval',params:{threadId}});
    if (scenario === 'mismatch') {
      backend.controlSocket = '/other/socket';
      backend.loaded = [threadId];
    }
    const update = adapter.updateSettings({ threadId, model:'next-model', ...(scenario === 'live-turn' ? {turnId:'visible'} : {}) });
    await assert.rejects(update, e => e.notSubmitted && !e.uncertain && !e.message.includes('private details') &&
      (!['closed','unconfirmed','exception'].includes(scenario) || e.controlState === 'open-failed'), scenario);
    assert.equal(launches(), ['archived','no-input','active','live-turn','approval'].includes(scenario) ? 0 : 1, scenario);
    assert(![...main.calls,...backend.calls].some(c => ['thread/resume','thread/settings/update','thread/queue/add'].includes(c.method) ||
      c.method.startsWith('turn/')),scenario);
  }
});

test('Mac stop recovers an already loaded writer and never interrupts a replacement turn', async t => {
  for (const turnId of ['running', 'previous']) {
    const { adapter, backend } = reopenedMac(t);
    backend.loaded = ['desktop-chat'];
    backend.thread.status = { type: 'active' };
    backend.thread.turns = [{ id: 'running', status: 'inProgress', items: [] }];
    const stop = adapter.call('turn.stop', { threadId: 'desktop-chat', turnId });
    if (turnId === 'running') await stop;
    else await assert.rejects(stop, { notSubmitted: true });
    assert.equal(backend.calls.filter(c => c.method === 'turn/interrupt').length, turnId === 'running' ? 1 : 0);
  }
});

const forkArgs = { threadId: 'desktop-chat', hostId: 'local', confirmed: true, model: 'next-model', reasoningEffort: 'low', permissionMode: 'read-only' };
test('a settings change can never create a second thread, including a confirmed command from an old phone', async t => {
  const { adapter, backend, main } = privateMac(t, { desktopControlState: async () => 'running' });
  assert(!adapter.diagnostics().capabilities['thread.settings.fork']);
  await assert.rejects(adapter.call('thread.settings.fork', forkArgs), {notSubmitted:true});
  await assert.rejects(adapter.updateSettings({threadId:'desktop-chat', model:'next-model'}), {notSubmitted:true});
  assert(![...main.calls,...backend.calls].some(c => ['thread/fork','thread/start','thread/resume','thread/settings/update'].includes(c.method)));
  assert.equal(adapter.ownedThreads.size, 0);
});

test('legacy settings copies reject every subject and permission combination before any read or write', async t => {
  for (const patch of [{ confirmed: false }, { model: 'missing' }, { permissionMode: 'custom' }, { reasoningEffort: 'unknown' },
    { hostId: 'other' }, { text: 'never send' }, { permissionMode: '__proto__' }, { threadId: 'other' }]) {
    const { adapter, backend, main } = privateMac(t);
    await assert.rejects(adapter.call('thread.settings.fork', {...forkArgs, ...patch}), { notSubmitted: true });
    assert.deepEqual([...main.calls,...backend.calls], []);
  }
});

test('a lost settings acknowledgement never changes the active step, forks or replays a write', async t => {
  const { adapter, backend, main } = fixture(t);
  const request = backend.request.bind(backend);
  let writes = 0;
  backend.thread.status = { type: 'active' };
  backend.thread.turns = [{id:'running',status:'inProgress',items:[]}];
  backend.request = async (method, params) => {
    if (method === 'thread/settings/update') { writes++; throw Object.assign(Error('timeout'), {uncertain:true}); }
    return request(method,params);
  };
  await assert.rejects(adapter.updateSettings({threadId:'desktop-chat', model:'next-model', turnId:'running'}), {uncertain:true});
  assert.equal(writes, 1);
  assert(![...main.calls,...backend.calls].some(c => c.method.startsWith('turn/') || c.method === 'thread/fork'));
});

test('a running desktop never loses its original writer to a private phone process, even for an unloaded tab', async t => {
  for (const state of ['running', 'connected', 'unconfirmed']) {
    const { adapter, main, args, writes } = privateMac(t, { desktopControlState: async () => state });
    let privateServers = 0;
    adapter.options.createThreadServer = () => { privateServers++; return main; };
    if (state === 'running') assert.equal((await adapter.sendMessage(args)).queued, true);
    else await assert.rejects(adapter.sendMessage(args), {notSubmitted:true});
    assert.equal(writes(), state === 'running' ? 1 : 0);
    assert.equal(privateServers, 0);
    assert.equal(adapter.ownedThreads.size, 0);
  }
});

test('changing a running model targets exactly the displayed turn and never forwards permissions to a running task', async t => {
  for (const status of ['applied', 'targetUnavailable', 'unsupported', 'reviewMismatch', 'unrelatedInvalidRequest', 'timeout', 'unexpected']) {
    const { adapter, backend } = fixture(t);
    backend.thread.status = { type: 'active' };
    backend.thread.turns = [{id:'visible', status:'inProgress', items:[]}];
    const request = backend.request.bind(backend);
    const live = [];
    backend.request = async (method,params) => {
      if (method !== 'turn/settings/update') return request(method,params);
      live.push(params);
      if (status === 'timeout') throw Object.assign(Error('timeout'), { uncertain:true });
      if (status === 'unsupported') throw Object.assign(Error('unsupported'), { code:-32601 });
      if (status === 'reviewMismatch') throw Object.assign(Error('the destination changes the admitted node REPL review requirement'), {code:-32600});
      if (status === 'unrelatedInvalidRequest') throw Object.assign(Error('invalid request'), {code:-32600});
      return {status};
    };
    const call = changes => adapter.updateSettings({threadId:backend.thread.id, turnId:'visible', ...changes});
    const result = await call({model:'next-model',reasoningEffort:'low'});
    assert(result.verified);
    assert.equal(result.activeTurn, {applied:'applied',targetUnavailable:'ended',unsupported:'unsupported',reviewMismatch:'unsupported',unrelatedInvalidRequest:'unconfirmed',timeout:'unconfirmed',unexpected:'unconfirmed'}[status]);
    assert.deepEqual(live, [{threadId:backend.thread.id, turnId:'visible', model:'next-model', effort:'low'}]);
    assert.equal(backend.calls.filter(c => c.method === 'thread/settings/update').length,1);
    await call({permissionMode:'read-only'});
    assert.equal(live.length,1);
    assert.deepEqual(backend.calls.filter(c => c.method === 'thread/settings/update').at(-1).params.permissions, ':read-only');
    assert.equal(adapter.ownedThreads.size,0);
    assert(!backend.calls.some(c=>['turn/start','turn/interrupt','thread/fork'].includes(c.method)));
  }
});

test('desktop model and permissions changes propagate to the phone only from the joined writer', async t => {
  const { adapter, backend } = fixture(t);
  const threadId = backend.thread.id;
  await adapter.readThread({threadId});
  const threadSettings = {model:'next-model',effort:'low',activePermissionProfile:{id:':read-only'},approvalPolicy:'on-request',approvalsReviewer:'user'};
  backend.emit('notification',{method:'thread/settings/updated',params:{threadId,threadSettings}});
  const current = (await adapter.readThread({threadId})).thread.settings;
  assert.equal(current.model,'next-model');
  assert.equal(current.reasoningEffort,'low');
  assert.equal(current.permissionMode,'read-only');
  assert(!backend.calls.some(c => c.method === 'thread/settings/update'));
});

test('opening settings rechecks only the already loaded writer and drops its permissions after detaching', async t => {
  const {adapter, backend, main} = fixture(t);
  const threadId = backend.thread.id;
  Object.assign(backend.settings, {activePermissionProfile:{id:':read-only'},approvalsReviewer:'user'});
  const read = async () => (await adapter.readThread({threadId,refreshLive:true,refreshSettings:true})).thread.settings;
  assert.equal((await read()).permissionMode,'read-only');
  Object.assign(backend.settings, {model:'next-model',reasoningEffort:'low',activePermissionProfile:{id:':danger-full-access'},approvalPolicy:'never'});
  const next = await read();
  assert.deepEqual([next.model,next.reasoningEffort,next.permissionMode],['next-model','low','full-access']);
  backend.loaded = [];
  assert.equal((await read()).permissionMode,null);
  assert.equal(backend.calls.filter(c=>c.method==='thread/resume').length,2);
  assert(!main.calls.some(c=>c.method==='thread/resume'));
  assert(![...backend.calls,...main.calls].some(c=>c.method.endsWith('/update') || c.method.startsWith('turn/')));
});

test('permission-only and effort-only desktop updates preserve other fields and stay on the same writer', async t => {
  const {adapter,backend,main}=fixture(t);
  const threadId=backend.thread.id;
  Object.assign(backend.settings,{activePermissionProfile:{id:':read-only'},approvalsReviewer:'user'});
  await adapter.readThread({threadId});
  const change=threadSettings=>({method:'thread/settings/updated',params:{threadId,threadSettings}});
  const pushed = once(adapter,'event',{signal:AbortSignal.timeout(2000)});
  backend.emit('notification',change({permissions:':workspace',approvalPolicy:'on-request',approvalsReviewer:'user'}));
  backend.emit('notification',change({reasoningEffort:'low'}));
  adapter.onServerEvent(change({model:'other',permissions:':read-only'}),main);
  const [event]=await pushed;
  assert.equal(event.type,'thread.updated');
  assert.equal(event.threadId,threadId);
  const current=event.data.thread.settings;
  assert.deepEqual([current.model,current.reasoningEffort,current.permissionMode],['test-model','low','auto']);
  const verified=await adapter.updateSettings({threadId,permissionMode:'full-access'});
  assert.equal(verified.verified,true);
  assert.equal(backend.settings.activePermissionProfile.id,':danger-full-access');
  assert.equal(backend.calls.filter(c=>c.method==='thread/settings/update').length,1);
});

test('a delayed panel recheck cannot roll back a newer desktop notification or change the running turn', async t => {
  const {adapter,backend}=fixture(t);
  const threadId=backend.thread.id;
  backend.thread.status={type:'active'};
  backend.thread.turns=[{id:'in-flight',status:'inProgress',items:[]}];
  Object.assign(backend.settings,{activePermissionProfile:{id:':read-only'},approvalsReviewer:'user'});
  await adapter.readThread({threadId});
  const request=backend.request.bind(backend);
  backend.request=async (method,params)=>{
    const result=await request(method,params);
    if(method==='thread/resume') {
      assert.deepEqual(params,{threadId,excludeTurns:true});
      const threadSettings={model:'next-model',effort:'low',permissions:':workspace',approvalPolicy:'on-request',approvalsReviewer:'user'};
      backend.emit('notification',{method:'thread/settings/updated',params:{threadId,threadSettings}});
    }
    return result;
  };
  const {thread}=await adapter.readThread({threadId,refreshSettings:true,refreshLive:true});
  assert.deepEqual([thread.settings.model,thread.settings.reasoningEffort,thread.settings.permissionMode],['next-model','low','auto']);
  assert.equal(thread.activeTurnId,'in-flight');
  assert(!backend.calls.some(c=>c.method.endsWith('/update') || c.method.startsWith('turn/') ||
    ['thread/start','thread/fork'].includes(c.method)));
});

test('a settings panel for an old turn cannot change a replacement turn or its permissions', async t => {
  const {adapter,backend} = fixture(t);
  backend.thread.status = {type:'active'};
  backend.thread.turns = [{id:'replacement',status:'inProgress',items:[]}];
  await assert.rejects(adapter.updateSettings({threadId:backend.thread.id,turnId:'previous',model:'next-model',permissionMode:'auto'}),
    err => err.notSubmitted && !err.uncertain);
  assert(!backend.calls.some(({method})=>method.endsWith('/settings/update')));
});

test('a verified Mac shared connection also hosts an explicitly created phone chat', async t => {
  const { adapter, backend, main } = reopenedMac(t);
  adapter.options.desktopControlState = async () => 'connected';
  adapter.listProjects = async () => ({projects:[{projectId:'p',path:'/test-project'}]});
  const result = await adapter.createThread({projectId:'p', text:'新建对话',clientUserMessageId:'u1'});
  assert.equal(result.threadId,'phone-created-chat');
  assert(adapter.sharedThreads.has(result.threadId));
  assert.equal(adapter.ownedThreads.size,0);
  assert(!main.calls.some(c=>['thread/start','thread/resume','turn/start'].includes(c.method)));
  assert.equal(backend.calls.filter(c=>c.method==='turn/start').length,1);
});

test('an archived continuation stays read-only even when thread/read omits its archived flag', async t => {
  for (const path of ['/test/archived_sessions/rollout.jsonl', 'C:\\test\\archived_sessions\\rollout.jsonl']) {
    const {adapter, backend, main, args, writes} = privateMac(t, {desktopControlState:async()=>'running'});
    Object.assign(backend.thread, {path, name:'续聊 · 原对话', forkedFromId:'original'});
    const snapshot = await adapter.readThread({threadId:args.threadId});
    assert.equal(snapshot.sendAccess, 'read-only');
    await assert.rejects(adapter.sendMessage(args), {notSubmitted:true});
    await assert.rejects(adapter.updateSettings({threadId:args.threadId, model:'next-model'}), {notSubmitted:true});
    assert.equal(writes(), 0);
    assert(!main.calls.some(c => c.method==='thread/resume'));
    backend.thread.path = '/test/sessions/rollout.jsonl';
    assert.equal((await adapter.sendMessage(args)).queued, true);
    assert.equal(writes(), 1);
  }
});

test('desktop archive invalidates only the joined chat, then restore requires a fresh join', async t => {
  const {adapter,backend} = fixture(t);
  const threadId = backend.thread.id, changes = [];
  adapter.on('event', e => { if (e.type === 'thread.managed') changes.push([e.action,e.threadId]); });
  await adapter.readThread({threadId});
  adapter.sharedThreads.add('other');
  backend.loaded = ['other'];
  backend.emit('notification',{method:'thread/archived',params:{threadId}});
  assert.equal(adapter.sharedThreads.has(threadId),false);
  assert(adapter.sharedThreads.has('other'));
  assert(!adapter.states.has(threadId));
  backend.emit('notification',{method:'thread/unarchived',params:{threadId}});
  assert.deepEqual(changes,[['thread.archive',threadId],['thread.unarchive',threadId]]);
  backend.loaded.push(threadId);
  await adapter.readThread({threadId});
  assert.equal(backend.calls.filter(c=>c.method==='thread/resume').length,2);
  assert.equal(backend.closed,0);
  assert(!backend.calls.some(c=>['thread/archive','thread/unarchive','thread/start','thread/fork'].includes(c.method)));
});

test('a live settings request must never reload the idle chat after the desktop unloads its target', async t => {
  const {adapter,backend,main} = reopenedMac(t);
  const threadId = backend.thread.id;
  backend.loaded = [threadId];
  const request = backend.request.bind(backend);
  backend.request = async (method,params) => {
    const reply = await request(method,params);
    if (method === 'thread/resume') backend.loaded = [];
    return reply;
  };
  await assert.rejects(adapter.updateSettings({threadId,turnId:'ended',model:'next-model'}), {notSubmitted:true});
  assert.equal(backend.calls.filter(c=>c.method==='thread/resume').length,1);
  assert(![...main.calls,...backend.calls].some(c => c.method.endsWith('/settings/update')));
});
