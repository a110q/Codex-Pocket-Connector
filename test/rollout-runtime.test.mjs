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
  assert.deepEqual((await reader.read(catalog)).get('qa'), { status: 'idle', lastTurnId: 'turn-1', lastTurnStatus: 'interrupted' });
  owners = [{ pid: 12, startedAt: Date.parse(at) + 10000 }];
  assert.equal((await reader.read(catalog)).get('qa').status, 'idle');
  assert.equal(reader.availability, 'available');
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
