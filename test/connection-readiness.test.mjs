import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { randomUUID } from 'node:crypto';
import { resolve } from 'node:path';
import { readFileSync } from 'node:fs';
import WebSocket from 'ws';
import { fixture } from './support/connector-fixture.mjs';
import { startCompanion } from '../src/companion.mjs';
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
