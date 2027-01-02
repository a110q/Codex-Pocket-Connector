import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, mkdir, writeFile, appendFile, rm, symlink, realpath } from 'node:fs/promises';
import path from 'node:path';
import { EventEmitter } from 'node:events';
import { LifecycleLog, RolloutRuntime, parseOpenWriters, parseWriterProcesses } from '../src/rollout-runtime.mjs';
import { CompatibleDesktopRuntime } from '../src/desktop-runtime.mjs';

const at = '2026-12-01T14:00:00.000Z';
const event = (type, id = 'turn-1') => JSON.stringify({ timestamp: at, type: 'event_msg', payload: { type, turn_id: id, last_agent_message: 'private message never returned' } }) + '\n';
async function fixture(t, text = event('task_started')) {
  const base = path.resolve(import.meta.dirname, '../.private/test-runtime'); await mkdir(base, { recursive: true });
  const root = await realpath(await mkdtemp(path.join(base, 'lifecycle-')));
  t.after(() => rm(root, { recursive: true, force: true }));
  await mkdir(path.join(root, 'sessions'));
  const file = path.join(root, 'sessions', 'rollout-2026-12-01-qa.jsonl'); await writeFile(file, text);
  const catalog = { threads: [{ id: 'qa', hostId: 'local' }], runtimePaths: new Map([['qa', file]]) };
  return { root, file, catalog };
}

test('lifecycle reader finds explicit events through long quiet tool output and consumes only complete appended records', async t => {
  const { file } = await fixture(t, event('task_started') + JSON.stringify({ type: 'response_item', payload: { type: 'message', text: 'x'.repeat(700000) } }) + '\n');
  const log = new LifecycleLog();
  assert.equal((await log.read(file)).type, 'task_started');
  const complete = event('task_complete');
  await appendFile(file, complete.slice(0, -5));
  assert.equal((await log.read(file)).type, 'task_started');
  await appendFile(file, complete.slice(-5));
  assert.equal((await log.read(file)).type, 'task_complete');
  assert(!JSON.stringify([...log.files]).includes('private message'));
});

test('a delayed terminal event for an older turn cannot stop the new turn; replacement and truncation are reread', async t => {
  const { file } = await fixture(t); const log = new LifecycleLog(); await log.read(file);
  await appendFile(file, event('task_started', 'turn-2') + event('task_complete', 'turn-1'));
  assert.equal((await log.read(file)).turnId, 'turn-2');
  assert.equal((await log.read(file)).type, 'task_started');
  const fresh = new LifecycleLog();
  assert.equal((await fresh.read(file)).type, 'task_started');
  assert.equal((await fresh.read(file)).turnId, 'turn-2');
  await appendFile(file, event('task_complete', 'turn-2'));
  assert.equal((await new LifecycleLog().read(file)).type, 'task_complete');
  assert.equal((await new LifecycleLog().read(file)).turnId, 'turn-2');
  await writeFile(file, event('turn_aborted', 'turn-3'));
  assert.equal((await log.read(file)).type, 'turn_aborted');
  assert.equal((await log.read(file)).turnId, 'turn-3');
});

test('active needs an explicit start and a live writer older than that start; exit and PID reuse cannot leave it running', async t => {
  const { root, file, catalog } = await fixture(t);
  let owners = [{ pid: 12, startedAt: Date.parse(at) - 10000 }];
  const reader = new RolloutRuntime({ codexHome: root, readRuntimeWriters: async files => { assert.deepEqual(files, [file]); return new Map([[file, owners]]); } });
  assert.equal((await reader.read(catalog)).get('qa').status, 'active');
  assert.equal(reader.availability, 'partial');
  owners = [];
  assert.deepEqual((await reader.read(catalog)).get('qa'), { status: 'idle', lastTurnId: 'turn-1', lastTurnStatus: 'interrupted', interruptionReason: 'writerMissing' });
  owners = [{ pid: 12, startedAt: Date.parse(at) + 10000 }];
  assert.equal((await reader.read(catalog)).get('qa').status, 'idle');
  assert.equal(reader.availability, 'available');
});

test('shutdown belongs only to the unfinished turn, both on the next poll and after restarting the connector', async t => {
  const { root, file, catalog } = await fixture(t);
  const makeReader = () => new RolloutRuntime({ codexHome: root, readRuntimeWriters: async () => new Map([[file, [{ pid: 1, startedAt: 1 }]]]) });
  const reader = makeReader();
  const read = async source => (await source.read(catalog)).get('qa');
  const shutdown = event('shutdown_complete', null);
  const check = async (added, expected) => {
    await appendFile(file, added);
    const next = await read(reader);
    assert.deepEqual(await read(makeReader()), next);
    assert.deepEqual(next, expected);
  };
  assert.equal((await read(reader)).status, 'active');
  await check(shutdown, { status: 'idle', lastTurnId: 'turn-1', lastTurnStatus: 'interrupted', interruptionReason: 'desktopExit' });
  await check(event('task_complete') + shutdown, { status: 'idle', lastTurnId: 'turn-1', lastTurnStatus: 'completed', lastTurnCompletedAt: Date.parse(at) });
  await check(event('task_started','turn-2') + event('turn_aborted','turn-2') + shutdown,
    { status: 'idle', lastTurnId: 'turn-2', lastTurnStatus: 'interrupted' });
  await check(event('task_started','turn-3') + event('shutdown_complete','turn-2'),
    { status: 'active', lastTurnId: 'turn-3', lastTurnStatus: 'inProgress', activeTurnId: 'turn-3' });
  await check(event('shutdown_complete','turn-3'), { status: 'idle', lastTurnId: 'turn-3', lastTurnStatus: 'interrupted', interruptionReason: 'desktopExit' });
});

test('shutdown without evidence of a task cannot identify an interrupted turn', async t => {
  const { root, catalog } = await fixture(t, event('shutdown_complete', null));
  const reader = new RolloutRuntime({ codexHome: root, readRuntimeWriters: async () => new Map() });
  assert.deepEqual((await reader.read(catalog)).get('qa'), { status: 'unknown', runtimeInvalidated: true });
});

test('after desktop restart only an unloaded thread may inherit interruption evidence', async t => {
  const { root, catalog, file } = await fixture(t, event('task_started') + event('shutdown_complete', null));
  let status = 'notLoaded';
  const legacy = Object.assign(new EventEmitter(), {
    async connect() {}, close() {},
    async read() { return new Map([['qa', { status }]]); },
  });
  let probes = 0;
  const reader = new CompatibleDesktopRuntime({ codexHome: root, legacyRuntime: legacy, readRuntimeWriters: async () => { probes++; return new Map(); } });
  t.after(() => reader.close());
  assert.equal((await reader.read(catalog)).get('qa').interruptionReason, 'desktopExit');
  assert.equal(probes, 0);
  for (status of ['active', 'waitingForApproval', 'idle']) {
    assert.deepEqual((await reader.read(catalog)).get('qa'), { status });
  }
  status = 'notLoaded';
  await appendFile(file, event('task_complete'));
  assert.equal((await reader.read(catalog)).get('qa').interruptionReason, undefined);
});

test('a desktop reporting only turn_aborted preserves the stopped task after restart without guessing the cause', async t => {
  const { root, catalog } = await fixture(t, event('task_started') + event('turn_aborted'));
  let status = 'notLoaded';
  const legacy = Object.assign(new EventEmitter(), {
    async connect() {}, close() {},
    async read() { return new Map([['qa', { status }]]); },
  });
  const reader = new CompatibleDesktopRuntime({ codexHome: root, legacyRuntime: legacy });
  t.after(() => reader.close());
  for (let i=0; i<2; i++) {
    assert.deepEqual((await reader.read(catalog)).get('qa'),
      {status:'idle', lastTurnId:'turn-1', lastTurnStatus:'interrupted'});
  }
  status = 'active';
  assert.deepEqual((await reader.read(catalog)).get('qa'), {status:'active'});
});

test('legacy polling reuses interruption evidence and bounds work for newly unloaded tabs', async t => {
  const threads = Array.from({ length: 12 }, (_, n) => ({ id: String(n), updatedAt: 1 }));
  const catalog = { threads, runtimePaths: new Map(threads.map(({ id }) => [id, 'rollout-' + id])) };
  const samples = [];
  const legacy = Object.assign(new EventEmitter(), {
    async connect() {}, close() {},
    async read() { return new Map(threads.map(({ id }) => [id, { status: 'notLoaded' }])); },
  });
  const rolloutRuntime = { close() {}, async read({ threads }) {
    samples.push(threads.length);
    return new Map(threads.map(({ id, updatedAt }) => [id, updatedAt === 1 ? { interruptionReason: 'desktopExit' } : { status: 'idle' }]));
  } };
  const reader = new CompatibleDesktopRuntime({ legacyRuntime: legacy, rolloutRuntime });
  t.after(() => reader.close());
  for (let i = 0; i < 5; i++) await reader.read(catalog);
  assert.deepEqual(samples, [4, 4, 4]);
  threads[0].updatedAt++;
  const result = await reader.read(catalog);
  assert.equal(result.get('0').interruptionReason, undefined);
  assert.equal(result.get('1').interruptionReason, 'desktopExit');
  assert.deepEqual(samples, [4, 4, 4, 1]);
});

test('completion is confirmed without writer inspection and survives a fresh reader; failed observation is unknown', async t => {
  const { root, file, catalog } = await fixture(t);
  const reader = new RolloutRuntime({ codexHome: root, readRuntimeWriters: async () => { throw Error('unavailable'); } });
  assert.equal((await reader.read(catalog)).get('qa').status, 'unknown');
  assert.equal(reader.availability, 'partial');
  await appendFile(file, event('task_complete'));
  const fresh = new RolloutRuntime({ codexHome: root, readRuntimeWriters: async files => { assert.deepEqual(files, []); return new Map(); } });
  assert.deepEqual((await fresh.read(catalog)).get('qa'), {
    status: 'idle', lastTurnId: 'turn-1', lastTurnStatus: 'completed', lastTurnCompletedAt: Date.parse(at),
  });
  assert.equal(fresh.availability, 'available');
});

test('file changes or a stale notLoaded history are not activity evidence; unreadable files invalidate old status', async t => {
  const { root, file, catalog } = await fixture(t, JSON.stringify({ type: 'response_item', payload: { status: 'inProgress' } }) + '\n');
  const reader = new RolloutRuntime({ codexHome: root, readRuntimeWriters: async () => new Map([[file, [{ pid: 12, startedAt: 1 }]]]) });
  assert.equal((await reader.read(catalog)).get('qa').runtimeInvalidated, true);
  await appendFile(file, event('task_started'));
  assert.equal((await reader.read(catalog)).get('qa').status, 'active');
  await writeFile(file, '{"type":"event_msg",broken}\n');
  assert.equal((await reader.read(catalog)).get('qa').status, 'unknown');
});

test('catalog entries cannot read an unrelated file through a symlink and archived/remote chats are excluded', async t => {
  const { root, file, catalog } = await fixture(t);
  const outside = path.join(root, 'rollout-other.jsonl'); await writeFile(outside, event('task_started'));
  const link = path.join(root, 'sessions', 'rollout-outside.jsonl'); await symlink(outside, link);
  catalog.threads.push({ id: 'outside' }, { id: 'remote', hostId: 'ssh' }, { id: 'archived', archived: true });
  catalog.runtimePaths.set('outside', link);
  const reader = new RolloutRuntime({ codexHome: root, readRuntimeWriters: async () => new Map([[file, []]]) });
  const result = await reader.read(catalog);
  assert.deepEqual([...result.keys()].sort(), ['outside', 'qa']);
  assert.equal(result.get('outside').status, 'unknown'); assert.equal(reader.availability, 'partial');
});

test('writer parsing excludes read-only observers, unrelated paths and non-Codex processes', () => {
  const files = parseOpenWriters('p12\nf3\nau\nn/a.jsonl\np13\nf4\nar\nn/a.jsonl\np14\nf7\nau\nn/unrelated\n', ['/a.jsonl']);
  assert.deepEqual([...files.get('/a.jsonl')], [12]);
  const processes = parseWriterProcesses('12 Tue Dec  1 12:00:00 2026 /Applications/ChatGPT.app/Contents/Resources/codex\n13 Tue Dec  1 12:00:00 2026 /bin/node\n');
  assert.deepEqual([...processes.keys()], [12]);
  assert.equal(processes.get(12), Date.parse('2026-12-01T12:00:00Z'));
});

test('the current desktop falls back after ECONNREFUSED and legacy activeFlags still pass through when available', async t => {
  const { root, file, catalog } = await fixture(t);
  class Legacy extends EventEmitter {
    async connect() { if (this.fail) throw Object.assign(Error('refused'), { code: 'ECONNREFUSED' }); }
    async read() { return new Map([['qa', { status: 'active', threadRuntimeStatus: { type: 'active', activeFlags: ['waitingOnApproval'] } }]]); }
    close() {}
  }
  const legacy = new Legacy(); legacy.fail = true;
  const reader = new CompatibleDesktopRuntime({ codexHome: root, legacyRuntime: legacy, readRuntimeWriters: async () => new Map([[file, [{ pid: 1, startedAt: 1 }]]]) });
  t.after(() => reader.close());
  assert.equal((await reader.read(catalog)).get('qa').status, 'active');
  await appendFile(file, event('task_complete'));
  assert.equal((await reader.read(catalog)).get('qa').status, 'idle');
  legacy.fail = false; reader.retryAt = 0;
  assert.deepEqual((await reader.read(catalog)).get('qa').threadRuntimeStatus.activeFlags, ['waitingOnApproval']);
});
