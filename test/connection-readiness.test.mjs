import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { randomUUID } from 'node:crypto';
import { resolve } from 'node:path';
import { readFileSync } from 'node:fs';
import WebSocket from 'ws';
import { fixture } from './support/connector-fixture.mjs';
import { CommandLedger, startCompanion } from '../src/companion.mjs';
import { DesktopAdapter } from '../src/desktop-adapter.mjs';
import { startConnector } from '../src/connector-server.mjs';
import { StandaloneAdapter } from '../src/standalone-adapter.mjs';
import { CipherChannel, digest, secret } from '../src/protocol.mjs';
import { PRODUCT_VERSION, BUILD_NUMBER } from '../src/version.mjs';

const delay = ms => new Promise(resolve => setTimeout(resolve, ms));
async function until(condition, timeout = 2000) {
  const end = Date.now() + timeout;
  while (!condition()) { assert(Date.now() < end, 'Connection readiness did not recover'); await delay(10); }
}
class Adapter extends EventEmitter {
  ready = false; calls = [];
  async connect() { this.ready = true; }
  diagnostics() { return { capabilities: { 'threads.list': true } }; }
  async call(action) { this.calls.push(action); return { threads: [] }; }
  close() { this.ready = false; }
}
async function phone(f, config, helloTime = () => Date.now()) {
  const token = secret();
  await f.call('/api/pair', { hostId: config.hostId, pairCode: config.pairCode, mobileToken: token });
  await f.call('/api/pair/decision', { hostId: config.hostId, fingerprint: digest(token).slice(0, 12), accept: true }, config.desktopToken);
  const codec = new CipherChannel(config.key, config.hostId, 'mobile'), channel = randomUUID(), messages = [];
  const socket = new WebSocket(f.defaults.relay.replace('https:', 'wss:') + '/relay', { ca: f.defaults.caCert, headers: { Authorization: `Bearer ${token}`, 'X-Pocket-Host': config.hostId, 'X-Pocket-Role': 'mobile' } });
  f.sockets.push(socket);
  const send = payload => socket.send(JSON.stringify(codec.encrypt({ ...payload, channel })));
  socket.on('message', data => {
    const frame = JSON.parse(data);
    if (frame.type === 'status') { if (frame.peerOnline) send({ type: 'hello', sentAt: helloTime() }); }
    else messages.push(codec.decrypt(frame));
  });
  await until(() => socket.readyState === WebSocket.OPEN);
  return { messages, send, channel };
}

test('large runtime snapshots do not block the encrypted greeting or a ping, rapid updates coalesce', async t => {
  const f = await fixture(); t.after(() => f.close());
  const { config, paths } = await f.enroll('large-runtime');
  const { adapter } = await f.companion(config, paths);
  const runtime = { type: 'threads.status', streamId: 'fixture', revision: 1, availability: 'available',
    threads: Array.from({ length: 12000 }, (_, i) => ({
      id: String(i), hostId: 'local', status: 'active', activeTurnId: 't'.repeat(150),
    })) };
  assert(Buffer.byteLength(JSON.stringify(runtime)) > 2 * 1024 * 1024);
  adapter.runtimeSnapshot = () => runtime;
  const p = await phone(f, config);
  await until(() => p.messages.some(m => m.type === 'hello'));
  const hello = p.messages.find(m => m.type === 'hello');
  assert.equal(hello.threadStatuses, null);
  assert(Buffer.byteLength(JSON.stringify(hello)) < 2048);
  const helloId = randomUUID();
  p.send({ type: 'hello', helloId, sentAt: Date.now() });
  await until(() => p.messages.some(m => m.helloId === helloId));
  const statusEvents = () => p.messages.map(m => m.event).filter(e => e?.type === 'threads.status');
  await until(() => statusEvents().length > 0);
  assert.equal(statusEvents()[0].availability, 'partial');
  assert(Buffer.byteLength(JSON.stringify(statusEvents()[0])) <= 128 * 1024);
  const count = statusEvents().length;
  for (let revision = 2; revision <= 501; revision++) adapter.emit('event', { ...runtime, revision });
  p.send({ type: 'ping', id: 'live-peer' });
  await until(() => p.messages.some(m => m.type === 'pong' && m.id === 'live-peer'));
  await until(() => statusEvents().at(-1)?.revision === 501);
  assert.equal(statusEvents().length - count, 1);
});

test('encrypted first hello carries warm statuses and paging survives eight background conversation updates', async t => {
  const f=await fixture();t.after(()=>f.close());
  const {config,paths}=await f.enroll('history-runtime-recovery'),{adapter}=await f.companion(config,paths);
  adapter.runtimeSnapshot=()=>({type:'threads.status',streamId:'qa-runtime',revision:1,threads:[{id:'reading',hostId:'local',status:'active'},{id:'another',hostId:'local',status:'active'}]});
  const snapshot={thread:{id:'reading',hostId:'local'},source:'desktop-live',streamId:'reading-stream',revision:1,historyComplete:true,sendAccess:'read-only',
    messages:Array.from({length:2842},(_,order)=>({id:String(order),key:`t:${order}`,turnId:'t',order,role:'assistant',text:`消息 ${order}`}))};
  adapter.call=async(action,args)=>{adapter.calls.push(action);assert.equal(action,'thread.read');assert.equal(args.threadId,'reading');return snapshot};
  const p=await phone(f,config);await until(()=>p.messages.some(m=>m.type==='hello'));
  const welcome=p.messages.find(m=>m.type==='hello');
  assert.equal(welcome.connectorVersion,PRODUCT_VERSION);assert.equal(welcome.connectorBuild,BUILD_NUMBER);
  assert.equal(p.messages.find(m=>m.type==='hello').threadStatuses.threads.length,2);assert.equal(adapter.calls.length,0);
  const rpc=async(action,args)=>{const id=randomUUID();p.send({type:'request',id,action,args,sentAt:Date.now()});await until(()=>p.messages.some(m=>m.id===id));const response=p.messages.find(m=>m.id===id);assert(!response.error,response.error);return response.result};
  const tail=await rpc('thread.read',{threadId:'reading'});
  for(let i=0;i<8;i++)adapter.emit('event',{type:'thread.updated',threadId:'background-'+i,data:{thread:{id:'background-'+i,hostId:'local'},messages:[]}});
  await until(()=>p.messages.filter(m=>m.event?.threadId?.startsWith('background-')).length===8);
  const earlier=await rpc('thread.history',{threadId:'reading',before:tail.history.before});
  assert.equal(tail.sendAccess,'read-only');assert.equal(earlier.sendAccess,'read-only');
  assert.equal(earlier.messages.at(-1).order,2801);assert.equal(earlier.history.total,2842);assert.equal(earlier.streamId,tail.streamId);
  assert.equal(adapter.calls.filter(a=>a==='thread.read').length,2,'cache recovery reads once and does not resend a message or acquire a writer');
});

test('clock mismatch is explicitly rejected without silently timing out or executing a command', async t => {
  const f=await fixture();t.after(()=>f.close());
  const {config,paths}=await f.enroll('clock-mismatch');const {adapter}=await f.companion(config,paths);
  const p=await phone(f,config,()=>Date.now()-180000);
  await until(()=>p.messages.some(m=>m.connectionError==='clock-skew'));
  assert.equal(p.messages[0].desktopReady,false);assert.match(p.messages[0].error,/自动校时/);
  p.send({type:'request',id:randomUUID(),action:'threads.list',args:{},sentAt:Date.now()});
  await delay(50);assert.equal(adapter.calls.length,0);
  const log=readFileSync(resolve(paths.state,'connection-diagnostics.jsonl'),'utf8');
  assert.match(log,/hello.received/);assert(!log.includes(config.key));assert(!log.includes(config.desktopToken));
});

test('standalone reconnection emits readiness and an expired initialization cannot resurrect a closed adapter', async t => {
  class Server extends EventEmitter {
    async connect() {}
    async pages() { return [{ model: 'test-model', supportedReasoningEfforts: [] }]; }
    async request() { return {}; }
    close() {}
  }
  const server = new Server(), adapter = new StandaloneAdapter({ server, connectTimeoutMs: 50, catalog: false, runtimeCatalog: false });
  t.after(() => adapter.close());
  adapter.ensureDesktopIpc = async () => {};
  const events = []; adapter.on('event', event => { if (event.type.startsWith('desktop.')) events.push(event.type); });
  await adapter.connect();
  server.emit('disconnect', Error('fixture process exited'));
  await adapter.connect();
  assert.deepEqual(events, ['desktop.ready', 'desktop.disconnected', 'desktop.ready']);
  adapter.close();
  let release;
  server.connect = () => new Promise(resolve => { release = resolve; });
  await assert.rejects(adapter.connect(), /超时/);
  server.connect = async () => {};
  await adapter.connect();
  const count = events.length;
  release(); await delay(50);
  assert.equal(events.length, count, 'a timed-out attempt must not announce stale readiness');
  assert.equal(adapter.ready, true);
});

test('slow Codex startup cannot block companion startup, the phone handshake, or encrypted liveness', async t => {
  const f = await fixture(); let release;
  const adapter = new Adapter(), gate = new Promise(resolve => { release = resolve; });
  adapter.connect = async () => { await gate; adapter.ready = true; };
  const { config, paths } = await f.enroll('slow-start');
  const starting = startCompanion(config, { adapter, port: 0, statePath: resolve(paths.state, 'commands.sqlite') });
  t.after(async () => { release(); f.apps.push(await starting); await f.close(); });
  const app = await Promise.race([starting, delay(300).then(() => null)]);
  assert(app, 'the local connector must remain usable while Codex is initializing');
  const status = await fetch(`http://127.0.0.1:${app.manager.address().port}/api/status`, { headers: { Authorization: `Bearer ${config.managerToken}` } }).then(response => response.json());
  assert.equal(status.desktopConnecting, true);
  const p = await phone(f, config);
  await until(() => p.messages.some(m => m.type === 'hello'));
  assert.equal(p.messages.find(m => m.type === 'hello').desktopReady, false);
  assert.equal(p.messages.find(m => m.type === 'hello').capabilities['connection.ping'], true);
  p.send({ type: 'ping', id: 'before-ready' });
  await until(() => p.messages.some(m => m.type === 'pong' && m.id === 'before-ready'));
  assert.equal(p.messages.find(m => m.id === 'before-ready').desktopReady, false);
  p.send({ type: 'request', id: randomUUID(), action: 'threads.list', args: {}, sentAt: Date.now() });
  await until(() => p.messages.some(m => m.type === 'response' && m.error));
  assert.equal(adapter.calls.length, 0);
  release();
  await until(() => p.messages.some(m => m.event?.type === 'desktop.ready'));
  assert.equal(app.status().desktopReady, true);
  p.send({ type: 'ping', id: 'after-ready' });
  await until(() => p.messages.some(m => m.id === 'after-ready'));
  assert.equal(p.messages.find(m => m.id === 'after-ready').desktopReady, true);
});

test('the desktop window retains initialization progress after its service starts and keeps pairing locked', async t => {
  const f = await fixture(); t.after(() => f.close());
  const { paths } = await f.enroll('window-progress');
  const status = { desktopReady: false, desktopConnecting: true, relayOnline: true, error: '' };
  const app = await startConnector({ paths, defaults: f.defaults, port: 0, status: async () => status }); t.after(() => app.close());
  const get = path => fetch(`http://127.0.0.1:${app.server.address().port}${path}`, { headers: { Authorization: `Bearer ${app.token}` } });
  const state = await (await get('/api/state')).json();
  assert.equal(state.connecting, true); assert.equal(state.serviceRunning, true); assert.equal(state.connected, false);
  assert.equal((await get('/api/pairing')).status, 400);
  status.desktopConnecting = false; status.error = 'fixture login required';
  assert.equal((await (await get('/api/state')).json()).connecting, false, 'a failed initialization must allow corrective actions');
});

test('Mac pairing stays available while sharing is off; sending rechecks the current socket without using the UI cache', async t => {
  const f = await fixture(); t.after(() => f.close());
  const { config, paths } = await f.enroll('mac-sharing');
  const backend = await f.companion(config, paths);
  const binary = '/Applications/ChatGPT.app/Contents/Resources/codex-cli/bin/codex';
  const installation = { platform: 'darwin', state: () => ({ binary, detected: true }), binary: () => binary };
  const probes = []; let verify, running, shared = false;
  const desktopSharing = {
    async status(socket) { probes.push(socket); return shared && (!socket || socket === 'current') ? 'connected' : 'running'; },
    async open() { shared = true; return { status: 'connected' }; },
  };
  const runtime = { port: () => backend.port, async connect(_, options) { verify = options.verifyDesktopSocket; running = options.privateDesktopRunning; return { started: true }; }, async stop() {} };
  const app = await startConnector({ paths, defaults: f.defaults, port: 0, runtime, installation, desktopSharing });
  t.after(() => app.close());
  const api = (name, body) => fetch(`http://127.0.0.1:${app.server.address().port}/api/${name}`, {
    method: body ? 'POST' : 'GET', headers: { Authorization: `Bearer ${app.token}` }, body: JSON.stringify(body),
  });
  assert.equal((await api('connect', {})).status, 200);
  assert.equal((await (await api('state')).json()).desktopSharing, 'running');
  assert.equal((await (await api('state')).json()).connected, true);
  assert.equal((await api('pairing')).status, 200);
  assert.deepEqual(probes, [undefined]);
  assert.equal(await running(), true);
  assert.equal((await api('codex/open-shared', { expectedBinary: 'previous' })).status, 400);
  assert.equal(shared, false);
  assert.equal((await api('codex/open-shared', { expectedBinary: binary })).status, 200);
  assert.equal((await (await api('state')).json()).desktopSharing, 'connected');
  assert.equal(await running(), false);
  assert.equal(await running({ confirmedWriter:true }), true);
  for (const state of ['unconfirmed', 'closed']) {
    const check = desktopSharing.status;
    desktopSharing.status = async () => state;
    assert.equal(await running({ confirmedWriter:true }), false);
    desktopSharing.status = check;
  }
  assert.equal(await verify('previous'), false); assert.equal(await verify('current'), true);
  shared = false;
  assert.equal(await verify('current'), false);
});

test('Windows connect supplies an on-demand desktop check without exposing Mac sharing controls', async t => {
  const f = await fixture(); t.after(() => f.close());
  const { paths } = await f.enroll('windows-queue');
  let options, probes = 0, running = false;
  const installation = { platform: 'win32', launchOptions: () => ({ platform: 'win32' }), state: () => ({ detected: true }) };
  const desktopSharing = { async windowsDesktopRunning() { probes++; return running; } };
  const runtime = { port() {}, async connect(_, args) { options = args; return { started: true }; }, async stop() {} };
  const app = await startConnector({ paths, defaults: f.defaults, port: 0, runtime, installation, desktopSharing });
  t.after(() => app.close());
  const response = await fetch(`http://127.0.0.1:${app.server.address().port}/api/connect`, {
    method: 'POST', headers: { Authorization: `Bearer ${app.token}` }, body: '{}',
  });
  assert.equal(response.status, 200);
  assert.equal(options.privateDesktopRunning, undefined); assert.equal(options.verifyDesktopSocket, undefined);
  assert.equal(probes, 0); assert.equal(await options.windowsDesktopRunning(), false);
  running = true; assert.equal(await options.windowsDesktopRunning(), true);
});

test('settings receipts distinguish legacy validation failures from unknown write outcomes without replay', async t => {
  const ledger = new CommandLedger(':memory:'); t.after(() => ledger.close());
  const args = { threadId: 'test', model: 'example', reasoningEffort: 'high' };
  const action = 'thread.settings.update';
  for (const [error, state] of [['思考强度不可用', 'rejected'], ['Reasoning effort is not supported by this model', 'rejected'],
    ['read timed out', 'uncertain'], ['provider: 思考强度不可用', 'uncertain']]) {
    const command = { id: randomUUID(), action, args };
    await assert.rejects(ledger.run(command, () => { throw Error(error); }), { uncertain:true });
    const receipt = await ledger.inspect(command);
    assert.equal(receipt.state, state);
    if (state === 'rejected') assert.match(receipt.error, /思考强度/);
    await assert.rejects(ledger.run(command, () => assert.fail('no replay')), { uncertain: state === 'uncertain' });
  }
  const running = { id:randomUUID(), action, args };
  const lost = { id:randomUUID(), action, args };
  await assert.rejects(ledger.run(lost, () => { throw Error('timeout'); }));
  const expected = {verified:true, threadId:args.threadId, hostId:'local', settings:{model:args.model, reasoningEffort:args.reasoningEffort}};
  for (const change of [{verified:false}, {threadId:'other'}, {hostId:'other'}, {settings:{model:args.model, reasoningEffort:'low'}}]) {
    assert.equal((await ledger.inspect(lost, () => ({...expected, ...change}))).state, 'uncertain');
  }
  assert.equal((await ledger.inspect(lost, () => expected)).state, 'done');
  let release;
  const pending = ledger.run(running, () => new Promise(resolve => { release = resolve; }));
  await until(() => release);
  assert.equal((await ledger.inspect(running, () => assert.fail('still pending'))).state, 'running');
  release({verified:true}); await pending;
});

test('settings over an encrypted connection are rejected before submission or confirmed by a fresh owner read only', async t => {
  const f = await fixture(); t.after(() => f.close());
  const {config, paths} = await f.enroll('settings-receipts');
  const {adapter} = await f.companion(config, paths);
  const desktop = new DesktopAdapter({ catalog:false }); desktop.ready = true;
  t.after(() => desktop.close());
  desktop.modelCatalog = () => [{ id:'example', reasoningEfforts:['low','high'] }];
  desktop.owner = async (id, host) => id === 'test' && host === 'remote' ? 'owner' : null;
  let reads = 0, writes = 0, effort = 'low', failure = false;
  desktop.request = async (method, params, { hostId, targetClientId }) => {
    assert.equal(hostId, 'remote'); assert.equal(targetClientId, 'owner'); assert.equal(params.conversationId, 'test');
    if (method === 'thread-follower-read-model-settings') {
      reads++;
      if (failure) throw Object.assign(Error('read timed out: private path'), {uncertain:true});
      return {result:{settings:{model:'example', reasoningEffort:effort, private:'do not return'}}};
    }
    assert.equal(method, 'thread-follower-update-thread-settings');
    writes++; throw Error('write timed out: private path');
  };
  adapter.call = desktop.call.bind(desktop);
  adapter.confirmSettings = desktop.confirmSettings.bind(desktop);
  const p = await phone(f, config);
  await until(() => p.messages.some(m => m.type === 'hello' && m.desktopReady));
  const invoke = async command => {
    const start = p.messages.length;
    p.send({type:'request', sentAt:Date.now(), ...command});
    const response = () => p.messages.slice(start).find(m => m.id === command.id);
    await until(response); return response();
  };
  const status = async command => (await invoke({id:randomUUID(), action:'command.status', args:command})).result;
  const args = { threadId:'test', hostId:'remote', model:'example', reasoningEffort:'high' };
  const action = 'thread.settings.update';
  const invalid = { id:randomUUID(), action, args:{ ...args, reasoningEffort:'unsupported' } };
  const refusal = await invoke(invalid);
  assert.equal(refusal.uncertain, false); assert.match(refusal.error, /思考强度/);
  assert.deepEqual(await status(invalid), {state:'rejected', error:refusal.error});
  failure = true;
  const before = { id:randomUUID(), action, args };
  assert.equal((await invoke(before)).uncertain, false);
  const rejected = await status(before);
  assert.equal(rejected.state, 'rejected'); assert.doesNotMatch(rejected.error, /private/);
  assert.equal(writes, 0);
  failure = false;
  const command = {id:randomUUID(), action, args};
  const lost = await invoke(command);
  assert.equal(lost.uncertain, true); assert.doesNotMatch(lost.error, /private/);
  assert.equal((await status(command)).state, 'uncertain');
  failure = true;
  assert.equal((await status(command)).state, 'uncertain');
  failure = false; effort = 'high';
  const receipt = await status(command);
  assert.deepEqual(receipt, {state:'done', result:{verified:true, threadId:'test', hostId:'remote', settings:{model:'example', reasoningEffort:'high'}}});
  const readCount = reads;
  assert.deepEqual((await invoke(command)).result, receipt.result);
  assert.equal(reads, readCount); assert.equal(writes, 1);
});

test('an online phone receives the safe pre-send reason on refusal, replay and receipt lookup', async t => {
  const f = await fixture(); t.after(() => f.close());
  const { config, paths } = await f.enroll('phone-refusal');
  const { adapter } = await f.companion(config, paths);
  let calls = 0;
  adapter.call = async () => {
    calls++;
    throw Object.assign(Error('消息尚未发送，草稿已保留。'), { code: 'DESKTOP_OWNER_UNAVAILABLE', notSubmitted: true,
      sendReason: calls === 1 ? 'desktop-not-verified' : 'private data', desktopPlatform: calls === 1 ? 'win32' : 'private path' });
  };
  const p = await phone(f, config);
  await until(() => p.messages.some(m => m.type === 'hello' && m.desktopReady));
  const execute = async command => {
    const start = p.messages.length;
    p.send({ type: 'request', sentAt: Date.now(), ...command });
    const response = () => p.messages.slice(start).find(m => m.id === command.id);
    await until(response); return response();
  };
  const command = { id: randomUUID(), action: 'message.send', args: { threadId: 'original', text: '仅发送一次' } };
  const reason = { errorCode: 'DESKTOP_OWNER_UNAVAILABLE', sendReason: 'desktop-not-verified', desktopPlatform: 'win32' };
  const refused = await execute(command);
  assert.equal(refused.uncertain, false); assert.deepEqual(refused.result, reason);
  assert.deepEqual((await execute(command)).result, reason);
  assert.deepEqual((await execute({ id: randomUUID(), action: 'command.status', args: command })).result,
    { state: 'rejected', error: refused.error, ...reason });
  assert.equal(calls, 1);
  assert.deepEqual((await execute({ ...command, id: randomUUID() })).result, { errorCode: reason.errorCode });
});

test('readiness recovers on the existing phone socket even when the adapter supplies no ready event', async t => {
  const f = await fixture(); t.after(() => f.close());
  const { config, paths } = await f.enroll('same-socket');
  const adapter = new Adapter();
  const app = await startCompanion(config, { adapter, port: 0, statePath: resolve(paths.state, 'commands.sqlite'), desktopRetryMs: 30 }); f.apps.push(app);
  const p = await phone(f, config); await until(() => p.messages.some(m => m.type === 'hello' && m.desktopReady));
  adapter.ready = false; adapter.emit('event', { type: 'desktop.disconnected' });
  await until(() => p.messages.some(m => m.event?.type === 'desktop.ready'));
  assert.equal(app.status().desktopReady, true);
});

test('a Windows update keeps the encrypted relay, reports a missing installation, and returns without replay', async t => {
  const f = await fixture(); t.after(() => f.close());
  const {config, paths} = await f.enroll('store-rebind');
  const server = new EventEmitter();
  let change = false, missing = false;
  server.connect = async () => {
    if (missing) throw Object.assign(Error('未找到更新后的 Codex，请在电脑连接器中检查安装位置。'),
      {code:'ENOENT',stage:'discovery',desktopIssue:'installation-missing'});
  };
  server.pages = async () => [{ model:'test-model', supportedReasoningEfforts:[] }];
  const calls = [];
  server.request = async method => { calls.push(method); return {}; };
  server.close = () => {};
  const adapter = new StandaloneAdapter({ server, installationChanged: async () => change, catalog:false, runtimeCatalog:false });
  adapter.ensureDesktopIpc = async () => {};
  adapter.startRuntimeMonitor = () => {};
  const app = await startCompanion(config, {adapter, port:0, desktopRetryMs:50, statePath:resolve(paths.state,'commands.sqlite')});
  f.apps.push(app);
  await until(()=>app.status().desktopReady);
  const p = await phone(f,config);
  await until(()=>p.messages.some(m=>m.type==='hello' && m.desktopReady));
  change = missing = true;
  await until(()=>p.messages.some(m=>m.event?.desktopIssue==='installation-changed'));
  change = false;
  p.send({type:'ping',id:'during'});
  await until(()=>p.messages.some(m=>m.id==='during'));
  const pong = p.messages.find(m=>m.id==='during');
  assert.equal(pong.desktopReady,false);
  assert.equal(pong.desktopIssue,'installation-missing');
  assert.equal(app.status().relayOnline,true);
  const id = randomUUID();
  p.send({type:'request',id,action:'message.send',args:{threadId:'original',text:'check'},sentAt:Date.now()});
  await until(()=>p.messages.some(m=>m.id===id));
  assert.match(p.messages.find(m=>m.id===id).error,/尚未发送/);
  missing = false;
  await until(()=>p.messages.some(m=>m.event?.type==='desktop.ready'));
  p.send({type:'ping',id:'after'});
  await until(()=>p.messages.some(m=>m.id==='after'));
  assert.equal(p.messages.find(m=>m.id==='after').desktopReady,true);
  assert.equal(p.messages.find(m=>m.id==='after').desktopIssue,undefined);
  assert.equal(p.messages.filter(m=>m.type==='hello').length,1);
  assert(!calls.some(method=>method.startsWith('turn/')||method==='thread/queue/add'));
  const logs = readFileSync(resolve(paths.state,'connection-diagnostics.jsonl'),'utf8');
  assert.match(logs,/installation-changed/);
  assert.match(logs,/installation-missing/);
});
