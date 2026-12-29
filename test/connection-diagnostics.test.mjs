import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter, once } from 'node:events';
import { spawn } from 'node:child_process';
import { cpSync, mkdirSync, mkdtempSync, readFileSync, rmSync, statSync } from 'node:fs';
import { basename, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';
import https from 'node:https';
import WebSocket, { WebSocketServer } from 'ws';
import { createDiagnosticLogger, hostReference, safeDiagnosticDetails } from '../src/connection-diagnostics.mjs';
import { AppServerClient } from '../src/app-server-client.mjs';
import { RelayConnection } from '../src/relay-connection.mjs';
import { startCompanion } from '../src/companion.mjs';
import { CipherChannel, digest, secret } from '../src/protocol.mjs';
import { fixture } from './support/connector-fixture.mjs';

const delay = ms => new Promise(resolve => setTimeout(resolve, ms));
async function until(condition, timeout = 5000) {
  const deadline = Date.now() + timeout;
  while (!condition()) { assert(Date.now() < deadline, 'Expected diagnostic or connection state was not observed'); await delay(10); }
}
function temp(t) {
  const base = resolve('.private/tests'); mkdirSync(base, { recursive: true });
  const directory = mkdtempSync(resolve(base, 'diagnostics-'));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  return directory;
}
const readLog = path => readFileSync(path, 'utf8').trim().split('\n').filter(Boolean).map(line => JSON.parse(line));
async function peer(f, config, role = 'desktop', token = config.desktopToken) {
  const messages = [];
  const socket = new WebSocket(f.defaults.relay.replace('https:', 'wss:') + '/relay', {
    ca: f.defaults.caCert, headers: { Authorization: `Bearer ${token}`, 'X-Pocket-Host': config.hostId, 'X-Pocket-Role': role },
  });
  f.sockets.push(socket); socket.on('error', () => {});
  socket.on('message', data => messages.push(JSON.parse(data)));
  await once(socket, 'open'); await until(() => messages.some(frame => frame.type === 'status'));
  return { socket, messages, status: messages.find(frame => frame.type === 'status') };
}

test('diagnostics survive reopening and rotation, redact arbitrary text, and bound repeated failures', t => {
  const directory = temp(t), path = resolve(directory, 'connection-diagnostics.jsonl');
  const privateText = 'PRIVATE-CREDENTIAL-AND-CHAT-CONTENT'; let now = 100000;
  const options = { component: 'desktop', hostId: 'private-host-identity', logPath: path, clock: () => now, maxBytes: 1200 };
  let log = createDiagnosticLogger(options);
  const failure = { code: 'EACCES', stage: 'spawn', message: privateText, path: privateText, token: privateText, nested: { key: privateText } };
  log('desktop.connect.failed', { ...failure, attempt: 1 });
  log('desktop.connect.failed', { ...failure, attempt: 2 });
  assert.equal(readLog(path).length, 1);
  now += 60000; log('desktop.connect.failed', { ...failure, attempt: 3 });
  assert.equal(readLog(path).at(-1).suppressed, 1);
  log('desktop.ready', { desktopReady: true });
  log('desktop.connect.failed', failure);
  assert.equal(readLog(path).at(-1).event, 'desktop.connect.failed', 'recovery resets failure throttling');
  log = createDiagnosticLogger(options); // Reopen the same real file after a logger restart.
  for (let i = 0; i < 12; i++) log('hello.received', { desktopReady: false, clockDifferenceMs: -10 });
  log('not-allowed-' + privateText, { message: privateText });
  const bytes = readFileSync(path, 'utf8') + readFileSync(path + '.previous', 'utf8');
  assert(!bytes.includes(privateText)); assert(!bytes.includes('private-host-identity'));
  assert(readLog(path).every(row => row.hostRef === hostReference('private-host-identity')));
  assert(readLog(path + '.previous').length > 0); assert(statSync(path).size <= 1200); assert(statSync(path + '.previous').size <= 1200);
  if (process.platform !== 'win32') assert.equal(statSync(path).mode & 0o777, 0o600);
  assert.deepEqual(safeDiagnosticDetails({ code: privateText, reason: privateText, platform: privateText, message: privateText, exitCode: -1073741819 }), { code: 'UNKNOWN', exitCode: -1073741819 });
  assert.deepEqual(safeDiagnosticDetails(JSON.parse('{"toString":"private","constructor":"private","__proto__":{"token":"private"}}')), {});
  assert.doesNotThrow(() => createDiagnosticLogger({ component: 'relay', sink() { throw Error('disk unavailable'); } })('relay.started'));
});

test('authenticated desktop metadata is correlated, never forwarded, and cannot impersonate another connection', async t => {
  const rows = [], f = await fixture({ diagnosticSink: line => rows.push(JSON.parse(line)) }); t.after(() => f.close());
  const { config } = await f.enroll('diagnostic-metadata'), desktop = await peer(f, config);
  assert.equal(desktop.status.capabilities['diagnostics.report'], true);
  const token = secret();
  await f.call('/api/pair', { hostId: config.hostId, pairCode: config.pairCode, mobileToken: token });
  await f.call('/api/pair/decision', { hostId: config.hostId, fingerprint: digest(token).slice(0, 12), accept: true }, config.desktopToken);
  const mobile = await peer(f, config, 'mobile', token), privateText = 'DO-NOT-LOG-CHAT-OR-ERROR-TEXT';
  const diagnostic = { type: 'diagnostic', v: 1, event: 'desktop.connect.failed', details: {
    code: 'EACCES', stage: 'spawn', platform: 'win32', clientVersion: '0.9.22.1', clientBuild: 70,
    role: 'mobile', connectionId: 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', message: privateText, stderr: privateText,
    toString: privateText, constructor: privateText,
    key: config.key, desktopToken: config.desktopToken, pairCode: config.pairCode,
  } };
  desktop.socket.send(JSON.stringify(diagnostic));
  await until(() => rows.some(row => row.event === 'client.desktop.connect.failed'));
  const row = rows.find(row => row.event === 'client.desktop.connect.failed');
  assert.equal(row.role, 'desktop'); assert.equal(row.connectionId, desktop.status.connectionId);
  assert.equal(row.hostRef, hostReference(config.hostId)); assert.equal(row.platform, 'win32'); assert.equal(row.code, 'EACCES');
  assert(!mobile.messages.some(frame => frame.type === 'diagnostic'));
  mobile.socket.send(JSON.stringify({ ...diagnostic, event: 'desktop.ready' }));
  desktop.socket.send(JSON.stringify({ ...diagnostic, details: { message: privateText.repeat(100) } }));
  await until(() => rows.filter(row => row.event === 'diagnostic.dropped').length >= 2);
  assert(!rows.some(row => row.event === 'client.desktop.ready'));
  const before = rows.filter(row => row.event.startsWith('client.')).length;
  for (let i = 0; i < 75; i++) desktop.socket.send(JSON.stringify({ ...diagnostic, event: 'desktop.state', details: { desktopReady: false } }));
  const send = new CipherChannel(config.key, config.hostId, 'desktop'), receive = new CipherChannel(config.key, config.hostId, 'mobile');
  desktop.socket.send(JSON.stringify(send.encrypt({ type: 'probe', text: privateText })));
  await until(() => mobile.messages.some(frame => frame.v === 1));
  assert.equal(receive.decrypt(mobile.messages.find(frame => frame.v === 1)).text, privateText, 'diagnostic rate limiting must not block normal encrypted frames');
  assert(rows.some(row => row.event === 'diagnostic.dropped' && row.reason === 'rate-limit'));
  assert(rows.filter(row => row.event.startsWith('client.')).length - before <= 60);
  assert.equal(desktop.socket.readyState, WebSocket.OPEN);
  const stored = JSON.stringify(rows);
  for (const value of [privateText, config.desktopToken, config.pairCode, config.key, config.hostId, token]) assert(!stored.includes(value));
});

test('relay logs rejected authorization, replacement, and actual close codes without client close text', async t => {
  const rows = [], f = await fixture({ diagnosticSink: line => rows.push(JSON.parse(line)) }); t.after(() => f.close());
  const { config } = await f.enroll('diagnostic-lifecycle'), first = await peer(f, config), second = await peer(f, config);
  await until(() => rows.some(row => row.event === 'relay.closed' && row.connectionId === first.status.connectionId));
  assert(rows.some(row => row.event === 'relay.replaced' && row.connectionId === first.status.connectionId));
  assert(rows.some(row => row.event === 'relay.closed' && row.closeCode === 4000 && row.reason === 'replaced'));
  const wrongToken = secret();
  const wrong = new WebSocket(f.defaults.relay.replace('https:', 'wss:') + '/relay', { ca: f.defaults.caCert, headers: {
    Authorization: `Bearer ${wrongToken}`, 'X-Pocket-Host': config.hostId, 'X-Pocket-Role': 'desktop',
  } });
  f.sockets.push(wrong); wrong.on('error', () => {});
  const [, response] = await once(wrong, 'unexpected-response'); response.resume(); wrong.terminate();
  assert.equal(response.statusCode, 401);
  assert(rows.some(row => row.event === 'relay.rejected' && row.httpStatus === 401));
  second.socket.close(1000, 'PRIVATE-CLIENT-SUPPLIED-CLOSE-REASON');
  await until(() => rows.some(row => row.event === 'relay.closed' && row.connectionId === second.status.connectionId));
  assert(rows.some(row => row.closeCode === 1000));
  assert(!JSON.stringify(rows).includes('PRIVATE-CLIENT-SUPPLIED-CLOSE-REASON'));
  assert(!JSON.stringify(rows).includes(wrongToken));
});

test('a pre-socket Codex failure is reported on connect, then recovery and later exits reach the server', async t => {
  const rows = [], f = await fixture({ diagnosticSink: line => rows.push(JSON.parse(line)) }); t.after(() => f.close());
  const { config, paths } = await f.enroll('diagnostic-recovery'), privateText = 'PRIVATE-ERROR-PATH-AND-CONFIG';
  class Adapter extends EventEmitter {
    ready = false; attempts = 0;
    async connect() {
      if (++this.attempts === 1) {
        this.emit('diagnostic', { event: 'appserver.spawn.failed', details: { code: 'EACCES', stage: 'spawn', message: privateText } });
        throw Object.assign(Error(privateText), { code: 'EACCES' });
      }
      this.ready = true; // Older adapters do not emit desktop.ready.
    }
    diagnostics() { return { capabilities: {} }; }
    close() { this.ready = false; }
  }
  const adapter = new Adapter(), app = await startCompanion(config, { adapter, port: 0, statePath: resolve(paths.state, 'commands.sqlite'), desktopRetryMs: 60000 });
  f.apps.push(app);
  await until(() => rows.some(row => row.event === 'client.desktop.state' && row.code === 'EACCES'));
  assert.equal(rows.find(row => row.event === 'client.desktop.state').desktopReady, false);
  app.reconnect();
  await until(() => rows.some(row => row.event === 'client.desktop.ready'));
  assert.equal(rows.find(row => row.event === 'client.desktop.ready').recovered, true);
  adapter.emit('diagnostic', { event: 'appserver.exit', details: { code: 'PROCESS_EXIT', stage: 'stdio', exitCode: -1073741819 } });
  adapter.ready = false; adapter.emit('event', { type: 'desktop.disconnected', error: privateText });
  await until(() => rows.some(row => row.event === 'client.desktop.disconnected'));
  assert.equal(rows.find(row => row.event === 'client.appserver.exit').exitCode, -1073741819);
  assert.equal(rows.find(row => row.event === 'client.desktop.disconnected').code, 'PROCESS_EXIT');
  app.reconnect(); await until(() => rows.filter(row => row.event === 'client.desktop.ready').length === 2);
  const path = resolve(paths.state, 'connection-diagnostics.jsonl');
  const local = readLog(path); // Real write followed by an independent disk read.
  assert(local.some(row => row.event === 'desktop.connect.failed' && row.stage === 'spawn' && row.code === 'EACCES'));
  assert(local.some(row => row.event === 'desktop.ready' && row.recovered));
  const bytes = JSON.stringify(rows) + readFileSync(path, 'utf8');
  for (const value of [privateText, config.key, config.desktopToken, config.hostId]) assert(!bytes.includes(value));
});

test('a legacy relay receives no plaintext diagnostic and still completes encrypted hello and ping', async t => {
  const f = await fixture({ diagnosticSink() {} }), received = [];
  const { config, paths } = await f.enroll('legacy-diagnostic-compatibility');
  const codec = new CipherChannel(config.key, config.hostId, 'mobile');
  const server = https.createServer({ cert: readFileSync(resolve(f.directory, 'cert.pem')), key: readFileSync(resolve(f.directory, 'key.pem')) });
  const wss = new WebSocketServer({ server }); let desktop;
  wss.on('connection', (socket, request) => {
    assert.equal(request.headers.authorization, `Bearer ${config.desktopToken}`);
    desktop = socket; socket.on('error', () => {});
    socket.on('message', data => received.push(JSON.parse(data)));
    socket.send(JSON.stringify({ type: 'status', peerOnline: true }));
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(async () => { await f.close(); for (const socket of wss.clients) socket.terminate(); await new Promise(resolve => wss.close(resolve)); await new Promise(resolve => server.close(resolve)); });
  class Adapter extends EventEmitter {
    ready = false; async connect() { this.ready = true; }
    diagnostics() { return { capabilities: {} }; } close() { this.ready = false; }
  }
  const app = await startCompanion({ ...config, relay: `https://127.0.0.1:${server.address().port}` }, { adapter: new Adapter(), port: 0, statePath: resolve(paths.state, 'commands.sqlite') });
  f.apps.push(app); await until(() => app.status().relayOnline);
  const channel = 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb';
  desktop.send(JSON.stringify(codec.encrypt({ type: 'hello', channel, sentAt: Date.now() })));
  await until(() => received.length > 0);
  assert(received.every(frame => frame.v === 1 && typeof frame.data === 'string'));
  assert.equal(codec.decrypt(received[0]).type, 'hello');
  desktop.send(JSON.stringify(codec.encrypt({ type: 'ping', channel, id: 'legacy-ping' })));
  await until(() => received.length > 1);
  assert.equal(codec.decrypt(received[1]).type, 'pong');
  assert.equal(received.filter(frame => frame.type === 'diagnostic').length, 0);
});

test('real child spawn failures preserve error codes without executable paths', async t => {
  const directory = temp(t), rows = [];
  const client = new AppServerClient({ binary: resolve(directory, 'PRIVATE-MISSING-CODEX'), timeoutMs: 1000 }); t.after(() => client.close());
  client.on('diagnostic', row => rows.push(row));
  await assert.rejects(client.connect(), error => error.code === 'ENOENT');
  assert(rows.some(row => row.event === 'appserver.spawn.failed' && row.details.code === 'ENOENT' && row.details.stage === 'spawn'));
  assert(!JSON.stringify(rows).includes(directory)); assert(!JSON.stringify(rows).includes('PRIVATE-MISSING-CODEX'));
});

test('real child timeout, RPC error and nonzero exit are logged without stderr or response content', async t => {
  const rows = [], privateText = 'PRIVATE-STDERR-AND-RPC-ERROR';
  const source = `import readline from 'node:readline';
    process.stderr.write('${privateText}');
    for await (const line of readline.createInterface({ input: process.stdin })) {
      const request = JSON.parse(line); if (request.id == null) continue;
      if (request.method === 'model/list') continue;
      if (request.method === 'test/exit') process.exit(23);
      process.stdout.write(JSON.stringify(request.method === 'project/list'
        ? { id: request.id, error: { code: -32001, message: '${privateText}' } }
        : { id: request.id, result: {} }) + '\\n');
    }`;
  const client = new AppServerClient({ binary: process.execPath, timeoutMs: 1000, spawnProcess: (binary, args, options) => spawn(binary, ['--input-type=module', '-e', source], options) });
  t.after(() => client.close()); client.on('diagnostic', row => rows.push(row));
  await client.connect();
  await assert.rejects(client.request('model/list', {}, 30), error => error.code === 'ETIMEDOUT');
  await assert.rejects(client.request('project/list'), error => error.code === -32001 && error.message === privateText);
  await assert.rejects(client.request('test/exit'), error => error.code === 'PROCESS_EXIT');
  assert(rows.some(row => row.event === 'appserver.request.failed' && row.details.method === 'model/list' && row.details.code === 'ETIMEDOUT'));
  assert(rows.some(row => row.event === 'appserver.request.failed' && row.details.method === 'project/list' && row.details.code === -32001));
  assert(rows.some(row => row.event === 'appserver.exit' && row.details.exitCode === 23));
  assert(!JSON.stringify(rows).includes(privateText)); assert(!JSON.stringify(rows).includes('test/exit'));
});

test('relay transport diagnostics expose network error codes without URLs or tokens', async t => {
  const server = https.createServer(); await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const port = server.address().port; await new Promise(resolve => server.close(resolve));
  const failures = [], link = new RelayConnection(`wss://127.0.0.1:${port}/relay`, {}, { retryMinMs: 60000, onDisconnect: (reason, details) => failures.push({ reason, ...details }) });
  t.after(() => link.close()); link.start(); await until(() => failures.length > 0);
  assert.equal(failures[0].reason, 'transport-error'); assert.equal(failures[0].code, 'ECONNREFUSED');
  assert(!JSON.stringify(failures).includes('127.0.0.1'));
});

test('a server heartbeat timeout records the affected peer and close reason', async t => {
  t.mock.timers.enable({ apis: ['setInterval'] });
  const rows = [], f = await fixture({ diagnosticSink: line => rows.push(JSON.parse(line)) }); t.after(() => f.close());
  const { config } = await f.enroll('silent-diagnostic-peer'); let pings = 0;
  const socket = new WebSocket(f.defaults.relay.replace('https:', 'wss:') + '/relay', { autoPong: false, ca: f.defaults.caCert,
    headers: { Authorization: `Bearer ${config.desktopToken}`, 'X-Pocket-Host': config.hostId, 'X-Pocket-Role': 'desktop' } });
  f.sockets.push(socket); socket.on('error', () => {}); socket.on('ping', () => pings++);
  await once(socket, 'open');
  t.mock.timers.tick(25000); await until(() => pings === 1);
  t.mock.timers.tick(25000); await until(() => rows.some(row => row.event === 'relay.closed'));
  assert(rows.some(row => row.event === 'relay.heartbeat.timeout' && row.role === 'desktop' && row.hostRef === hostReference(config.hostId)));
  assert(rows.some(row => row.event === 'relay.closed' && row.reason === 'heartbeat-timeout' && row.closeCode === 1006));
});

test('a failed local log write does not prevent connection or server diagnostic reporting', async t => {
  const rows = [], f = await fixture({ diagnosticSink: line => rows.push(JSON.parse(line)) }); t.after(() => f.close());
  const { config, paths } = await f.enroll('unwritable-diagnostic');
  mkdirSync(resolve(paths.state, 'connection-diagnostics.jsonl'), { recursive: true });
  class Adapter extends EventEmitter {
    ready = false;
    async connect() { throw Object.assign(Error('local test failure'), { code: 'EACCES' }); }
    diagnostics() { return { capabilities: {} }; } close() {}
  }
  const app = await startCompanion(config, { adapter: new Adapter(), port: 0, statePath: resolve(paths.state, 'commands.sqlite'), desktopRetryMs: 60000 });
  f.apps.push(app);
  await until(() => rows.some(row => row.event === 'client.desktop.state' && row.code === 'EACCES'));
  assert.equal(app.status().relayOnline, true);
});

test('an actual owned child terminated by signal records the signal', async t => {
  const rows = [], client = new AppServerClient({ binary: process.execPath, timeoutMs: 1000,
    spawnProcess: (binary, args, options) => spawn(binary, ['test/support/app-server-fixture.mjs'], options) });
  t.after(() => client.close()); client.on('diagnostic', row => rows.push(row));
  await client.connect(); const disconnected = once(client, 'disconnect');
  client.child.kill('SIGTERM'); await disconnected;
  assert(rows.some(row => row.event === 'appserver.exit' && row.details.signal === 'SIGTERM'));
});

test('the exact Docker source inventory can start an isolated relay without missing imports', async t => {
  const directory = temp(t), dockerfile = readFileSync(new URL('../deploy/Dockerfile', import.meta.url), 'utf8');
  for (const line of dockerfile.split('\n')) {
    if (!line.startsWith('COPY ')) continue;
    const files = line.slice(5).trim().split(/\s+/), target = files.pop();
    assert.ok(['./', './src/', './config/'].includes(target));
    for (const file of files) cpSync(new URL('../' + file, import.meta.url), resolve(directory, target, basename(file)));
  }
  const cmd = JSON.parse(dockerfile.match(/^CMD\s+(.+)$/m)[1]);
  assert.deepEqual(cmd, ['node', 'src/relay.mjs']);
  const { createRelay } = await import(pathToFileURL(resolve(directory, cmd[1])).href);
  const rows = [], relay = createRelay({ adminToken: secret(), allowInsecureLocal: true, diagnosticSink: line => rows.push(JSON.parse(line)) });
  t.after(() => relay.close()); await new Promise(resolve => relay.server.listen(0, '127.0.0.1', resolve));
  const result = await fetch(`http://127.0.0.1:${relay.server.address().port}/healthz`).then(response => response.json());
  assert.equal(result.ok, true); assert(rows.some(row => row.event === 'relay.started'));
});
