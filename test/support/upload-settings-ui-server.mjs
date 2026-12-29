// Loopback-only Android integration fixture. The relay, account database,
// paired connection, file receiver and encrypted channel are the real ones.
// Nothing is sent to a live Codex instance.
import { EventEmitter } from 'node:events';
import { createReadStream, mkdirSync, mkdtempSync, writeFileSync, statSync } from 'node:fs';
import { resolve, dirname } from 'node:path';
import { createHash } from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { setTimeout as wait } from 'node:timers/promises';
import { generateLanCertificate } from '../../src/lan.mjs';
import { createRelay } from '../../src/relay.mjs';
import { relayRequest, startCompanion } from '../../src/companion.mjs';
import { secret, digest } from '../../src/protocol.mjs';

const loopback = '127.0.0.1';
const thread = { id: 'qa-upload-limit', hostId: 'local', title: '核对文件上传', status: 'idle' };
const write = (path, value) => writeFileSync(path, JSON.stringify(value), { mode: 0o600 });
const fileMB = Number(process.env.UPLOAD_FILE_MB ?? 201);
if (![51, 201, 1024].includes(fileMB)) throw Error('测试文件大小仅支持 51、201 或 1024 MB');
const size = fileMB * 1024 * 1024;
const expected = createHash('sha256');
const block = Buffer.from(Array.from({ length: 64 * 1024 }, (_, i) => i % 251));
for (let n = 0; n < size; n += block.length) expected.update(block);
const sha256 = expected.digest('hex');

class TestComputer extends EventEmitter {
  ready = true;
  messages = [];
  constructor(directory) { super(); this.directory = directory; }
  async connect() {}
  close() {}
  diagnostics() { return { capabilities: { 'threads.list': true, 'thread.read': true, 'message.send': true } }; }
  async call(action, args) {
    if (action === 'threads.list') return { threads: args.archived ? [] : [thread] };
    if (action === 'projects.list') return { projects: [] };
    if (action === 'models.list') return { models: [] };
    if (action === 'thread.read' && args.threadId === thread.id)
      return { thread, messages: this.messages, requests: [], live: true, historyComplete: true };
    if (action === 'message.send' && args.threadId === thread.id && args.files.length === 1) {
      const [file] = args.files;
      if (file.size !== size || statSync(file.path).size !== size ||
          dirname(dirname(file.path)) !== resolve(this.directory, 'file-uploads')) throw Error('测试附件错误');
      const hash = createHash('sha256');
      for await (const bytes of createReadStream(file.path)) hash.update(bytes);
      if (hash.digest('hex') !== sha256) throw Error('测试附件内容不一致');
      this.messages.push({ id: 'receipt', role: 'assistant', text: `电脑已核对 ${fileMB} MB 文件内容` });
      write(resolve(this.directory, 'result.json'), { received: this.messages.length, size, sha256 });
      return { submitted: true };
    }
    throw Error('测试电脑只处理指定对话');
  }
}

export async function startUploadFixture() {
  const base = fileURLToPath(new URL('../../.private/tests/', import.meta.url));
  mkdirSync(base, { recursive: true, mode: 0o700 });
  const directory = mkdtempSync(resolve(base, 'upload-ui-'));
  const { cert, key, pin } = generateLanCertificate([loopback]);
  const adminToken = secret();
  const relay = createRelay({ cert, key, adminToken, dbPath: resolve(directory, 'relay.sqlite'),
    allowPeer: ip => ip === loopback, diagnosticSink: () => {} });
  let app;
  async function stop() {
    try { await app?.close(); } finally { await relay.close(); }
  }
  try {
    await new Promise((ok, fail) => { relay.server.once('error', fail); relay.server.listen(0, loopback, ok); });
    const relayPort = relay.server.address().port;
    const name = '文件测试电脑', hostId = secret().slice(0, 32), mobileToken = secret(), desktopToken = secret(), pairCode = secret();
    const config = { name, hostId, desktopToken, pairCode, managerToken: secret(), key: secret(), pin,
      caCert: cert, relay: 'https://' + loopback + ':' + relayPort };
    const post = (path, body, token = null) => relayRequest(config, path, body, token);
    const owner = { username: 'qa_owner', displayName: '测试管理员', password: secret() };
    await post('/api/admin/bootstrap', owner, adminToken);
    const deviceId = secret();
    const admin = await post('/api/account/login', { ...owner, deviceId, client: 'android' });
    const person = { username: 'qa_uploader', displayName: '文件测试', password: secret() };
    const { user } = await post('/api/account/register', { ...person, reason: '本机隔离测试' });
    await post('/api/admin/users/decision', { userId: user.id, action: 'approve', days: 1 }, admin.token);
    await post('/api/admin/users/computers', { userId: user.id, limit: 1 }, admin.token);
    const phone = await post('/api/account/login', { ...person, deviceId: secret(), client: 'android' });
    const pc = await post('/api/account/login', { ...person, deviceId: secret(), client: 'desktop' });
    await post('/api/account/hosts/enroll', { hostId, name, desktopToken, pairCode }, pc.token);
    await post('/api/pair', { hostId, pairCode, mobileToken }, phone.token);
    await post('/api/pair/decision', { hostId, fingerprint: digest(mobileToken).slice(0, 12), accept: true }, desktopToken);
    app = await startCompanion(config, { adapter: new TestComputer(directory), port: 0,
      statePath: resolve(directory, 'commands.sqlite'), configPath: resolve(directory, 'companion.json') });
    const deadline = Date.now() + 5000;
    while (!app.status().relayOnline && Date.now() < deadline) await wait(20);
    if (!app.status().relayOnline) throw Error('本机中继未就绪');
    const profile = { name, hostId, key: config.key, pin, relay: config.relay, mobileToken, approved: true, accountToken: phone.token };
    const fixturePath = resolve(directory, 'fixture.json');
    write(fixturePath, { profile, admin: { deviceId, token: admin.token } });
    return { relayPort, fixturePath, stop };
  } catch (e) { await stop(); throw e; }
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const { stop, ...info } = await startUploadFixture();
  console.log('UPLOAD_READY', JSON.stringify(info));
  let closing = false;
  async function shutdown() {
    if (closing) return;
    closing = true;
    clearTimeout(timer);
    await stop();
  }
  const timer = setTimeout(shutdown, 20 * 60_000);
  for (const signal of ['SIGINT', 'SIGTERM']) process.once(signal, shutdown);
}
