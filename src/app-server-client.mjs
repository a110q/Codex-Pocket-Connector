import { PRODUCT_VERSION } from './version.mjs';
import { spawn } from 'node:child_process';
import { EventEmitter, once } from 'node:events';
import net from 'node:net';
import { Duplex } from 'node:stream';
import { existsSync } from 'node:fs';
import WebSocket from 'ws';
import { diagnosticError, safeDiagnosticDetails } from './connection-diagnostics.mjs';

export { resolveCodexCLI as findCodexCLI } from './codex-installation.mjs';
import { codexCandidates, validateCodexCLI, codexLaunchError, preferredLaunchError } from './codex-installation.mjs';
const startupMethods = new Set(['initialize', 'model/list', 'thread/list', 'project/list']);
export const protocolMismatch = () => Object.assign(new Error('电脑上的 Codex 返回了无法识别的数据，请检查连接器更新后再试。'), { code: 'CODEX_PROTOCOL_MISMATCH', stage: 'protocol' });
const mutatingRequest = method => /^(turn\/|review\/start|thread\/(start|fork|archive|unarchive|delete|name\/set|settings\/update|queue\/(add|update|delete))|skills\/config\/write|plugin\/(install|uninstall)|config\/value\/write|mcpServer\/oauth\/login)/.test(method);

// A JSON-lines response may put id *after* result. When over budget, retain
// only the envelope, never match an id inside a turn, tool result or string.
// An unrecognizable envelope must not cancel an unrelated pending request.
class OversizeEnvelope {
  depth = 0; quoted = false; escape = false; envelope = ''; skipValue = false;
  push(part) {
    for (let i = 0; i < part.length && this.envelope.length <= 2048; i++) {
      const c = part[i];
      if (this.quoted) {
        if (this.escape) this.escape = false;
        else if (c === '\\') this.escape = true;
        else if (c === '"') this.quoted = false;
        if (this.depth === 1 && (!this.skipValue || !this.quoted)) this.envelope += c;
      } else if (c === '"') {
        this.quoted = true;
        if (this.depth === 1) {
          this.skipValue = this.envelope.trimEnd().endsWith(':');
          this.envelope += c;
        }
      } else if (c === '{' || c === '[') {
        this.depth++;
        if (this.depth === 1) this.envelope += c;
        else if (this.depth === 2) this.envelope += 'null';
      } else if (c === '}' || c === ']') {
        if (this.depth === 1) this.envelope += c;
        this.depth--;
      } else if (this.depth <= 1) this.envelope += c;
    }
  }
  responseId() {
    if (this.depth || this.quoted || this.envelope.length > 2048) return;
    try {
      const frame = JSON.parse(this.envelope);
      if (Number.isSafeInteger(frame.id) && !Object.hasOwn(frame, 'method') &&
          (Object.hasOwn(frame, 'result') || Object.hasOwn(frame, 'error'))) return frame.id;
    } catch { /* The next newline is still a reliable framing boundary. */ }
  }
}

// JSON-RPC over a private process, the official stdio proxy, or a local socket.
export class AppServerClient extends EventEmitter {
  constructor({ binary, binaryCandidates, checkBinary, onBinaryReady, onBinaryFailure, platform = process.platform, env = process.env, cwd = process.cwd(), timeoutMs = 20000, spawnProcess = spawn, controlSocket, proxy = false } = {}) {
    super(); Object.assign(this, { binary, binaryCandidates, checkBinary, onBinaryReady, onBinaryFailure, platform, env, cwd, timeoutMs, spawnProcess, controlSocket, proxy });
    this.pending = new Map(); this.serial = 0; this.child = null; this.socket = null; this.connecting = null; this.closing = null;
    this.generation = 0;
  }
  diagnostic(event, details = {}) { this.emit('diagnostic', { event, details: safeDiagnosticDetails(details) }); }
  async connect() {
    if (this.connecting) return this.connecting;
    this.connecting = this.start();
    try { return await this.connecting; } finally { this.connecting = null; }
  }
  async start() {
    if (this.controlSocket) return this.startSocket();
    if (this.child) return;
    if (this.closing) await this.closeAndWait();
    const generation = this.generation;
    const current = () => { if (generation !== this.generation) throw new Error('Codex 连接已取消。'); };
    const env = { ...this.env };
    for (const key of ['CODEX_THREAD_ID', 'CODEX_DESKTOP_CONTEXT_THREAD_ID', 'CODEX_APP_TOOLS_PIPE_PATH']) delete env[key];
    let candidates;
    try {
      candidates = this.binaryCandidates ? (typeof this.binaryCandidates === 'function' ? await this.binaryCandidates() : this.binaryCandidates)
        : this.binary ? [this.binary] : codexCandidates({ env:this.env, platform:this.platform }).filter(existsSync);
    }
    catch (error) {
      current();
      this.diagnostic('appserver.discovery.failed', { ...diagnosticError(error), stage: 'discovery' });
      this.onBinaryFailure?.(error); throw error;
    }
    current();
    const failures = [];
    const check = this.checkBinary ?? ((!this.binary || this.binaryCandidates) ? validateCodexCLI : null);
    for (const [index, binary] of [...new Set(candidates)].entries()) {
      current();
      if (check) {
        try { await check(binary, { env, cwd:this.cwd, timeoutMs:Math.min(this.timeoutMs, 5000) }); }
        catch (error) {
          current();
          failures.push(codexLaunchError(error, this.platform));
          this.diagnostic('appserver.discovery.failed', { ...diagnosticError(failures.at(-1)), attempt:index+1 });
          continue;
        }
        current();
      }
      try {
        await this.startProcess(binary, env, index+1); current();
        try { this.onBinaryReady?.(binary); }
        catch (error) { this.close(); throw error; }
        return;
      } catch (error) {
        // Only a child that never started may be replaced. Initialization,
        // business requests, and existing conversation writers are not retried.
        if (error.stage !== 'spawn') throw error;
        current();
        if (this.child || this.closing) throw error;
        failures.push(error);
      }
    }
    const error = preferredLaunchError(failures, this.platform);
    if (!failures.length) this.diagnostic('appserver.discovery.failed', diagnosticError(error));
    this.onBinaryFailure?.(error); throw error;
  }
  async startProcess(binary, env, attempt) {
    let child;
    const transport = this.proxy ? 'shared-proxy' : 'stdio';
    this.diagnostic('appserver.spawn', { stage: 'spawn', transport, attempt });
    // Proxy only attaches to an existing daemon. It never starts or restarts it.
    try { child = this.spawnProcess(binary, this.proxy ? ['app-server', 'proxy'] : ['app-server'], { env, cwd: this.cwd, stdio: ['pipe', 'pipe', 'pipe'], windowsHide: true }); }
    catch (error) { this.diagnostic('appserver.spawn.failed', { ...diagnosticError(error), stage: 'spawn', attempt }); throw codexLaunchError(error, this.platform, 'spawn'); }
    this.child = child; let fragments = [], bufferedBytes = 0, oversized = null;
    const ended = (message, event, details) => {
      if (this.child !== child) return;
      this.diagnostic(event, { ...details, transport, pendingCount: this.pending.size });
      this.child = null;
      if (this.proxy) {
        const socket = this.socket; this.socket = null; socket?.terminate();
      }
      const error = Object.assign(new Error(message), safeDiagnosticDetails(details));
      for (const waiter of this.pending.values()) { clearTimeout(waiter.timer); waiter.reject(Object.assign(new Error(message), { ...safeDiagnosticDetails(details), uncertain: mutatingRequest(waiter.method) })); }
      this.pending.clear();
      // A failed candidate never established a connection. Its replacement is
      // still part of this startup attempt, including for the shared proxy.
      if (details.stage !== 'spawn') this.emit('disconnect', error);
    };
    child.on('error', error => ended(codexLaunchError(error, this.platform).message, 'appserver.spawn.failed', { ...diagnosticError(error), stage: child.pid ? 'stdio' : 'spawn', attempt }));
    child.on('exit', (exitCode, signal) => ended('Codex 服务已退出，点击重新连接。', 'appserver.exit', { code: 'PROCESS_EXIT', exitCode, signal, stage: 'stdio' }));
    child.stdin.on('error', error => ended('Codex 服务连接已关闭。', 'appserver.stdin.error', { ...diagnosticError(error), stage: 'stdio' }));
    // stderr can contain provider configuration; never forward it to the UI.
    child.stderr.on('data', () => {});
    if (this.proxy) {
      // `app-server proxy` forwards raw bytes to the daemon. Its /rpc endpoint
      // expects a WebSocket handshake, not the private server's JSON lines.
      if (!child.pid) {
        try { await once(child, 'spawn'); }
        catch (error) { throw codexLaunchError(error, this.platform, 'spawn'); }
      }
      if (this.child !== child) throw new Error('Codex 连接已取消。');
      return this.startSocket(() => Duplex.from({ readable: child.stdout, writable: child.stdin }));
    }
    child.stdout.setEncoding('utf8');
    child.stdout.on('data', chunk => {
      if (this.child !== child) return;
      for (let offset = 0; offset < chunk.length;) {
        const end = chunk.indexOf('\n', offset);
        const part = chunk.slice(offset, end < 0 ? chunk.length : end);
        bufferedBytes += Buffer.byteLength(part);
        if (!oversized && bufferedBytes > 64 * 1024 * 1024) {
          oversized = new OversizeEnvelope();
          for (const fragment of fragments) oversized.push(fragment);
          fragments = [];
        }
        if (oversized) oversized.push(part); else fragments.push(part);
        if (end < 0) break;
        if (oversized) {
          const id = oversized.responseId(), waiter = this.pending.get(id);
          const details = { code: 'FRAME_TOO_LARGE', stage: 'protocol', frameBytes: bufferedBytes };
          oversized = null; bufferedBytes = 0; offset = end + 1;
          this.diagnostic('appserver.protocol.error', { ...details, transport, method: waiter?.method, pendingCount: this.pending.size });
          if (waiter) {
            clearTimeout(waiter.timer); this.pending.delete(id);
            waiter.reject(Object.assign(new Error('Codex 单次返回的数据过大，连接仍可用。'), { ...details, uncertain: mutatingRequest(waiter.method) }));
          }
          continue;
        }
        // Large history responses are joined once, not scanned and flattened
        // again for every 64 KB stdout chunk.
        const line = fragments.join(''); fragments = []; bufferedBytes = 0; offset = end + 1;
        if (!line.trim()) continue;
        try {
          this.receive(JSON.parse(line));
        } catch { ended('Codex 返回了无效的数据。', 'appserver.protocol.error', { code: 'INVALID_JSON', stage: 'protocol' }); child.kill(); return; }
      }
    });
    try { await this.initialize(); } catch (error) { if (this.child === child) this.close(); throw error; }
  }
  async startSocket(createConnection = () => net.createConnection(this.controlSocket)) {
    if (this.socket?.readyState === WebSocket.OPEN) return;
    // The URL selects the daemon's HTTP route. Both transports stay local.
    const socket = new WebSocket('ws://localhost/rpc', {
      createConnection,
      handshakeTimeout: this.timeoutMs, maxPayload: 64 * 1024 * 1024, perMessageDeflate: false,
    });
    this.socket = socket;
    const ended = (error = {}) => {
      if (this.socket !== socket) return;
      this.diagnostic('appserver.socket.error', { ...diagnosticError(error), stage: this.proxy ? 'shared-proxy' : 'shared-socket', pendingCount: this.pending.size });
      this.socket = null;
      const message = 'Codex 桌面共享服务连接已断开。';
      for (const waiter of this.pending.values()) {
        clearTimeout(waiter.timer);
        waiter.reject(Object.assign(new Error(message), { uncertain: mutatingRequest(waiter.method) }));
      }
      this.pending.clear();
      if (this.proxy) this.close();
      this.emit('disconnect', new Error(message));
    };
    socket.on('error', ended);
    socket.on('close', closeCode => ended({ code: 'ECONNRESET', closeCode }));
    socket.on('message', data => {
      if (this.socket !== socket) return;
      try { this.receive(JSON.parse(data.toString())); }
      catch { socket.terminate(); ended(); }
    });
    try { await once(socket, 'open'); await this.initialize(); }
    catch (error) { this.close(); throw error; }
  }
  async initialize() {
    const started = Date.now(); this.diagnostic('appserver.initialize.start', { stage: 'initialize' });
    await this.request('initialize', { clientInfo: { name: 'codex_pocket', title: 'Codex Pocket', version: PRODUCT_VERSION }, capabilities: { experimentalApi: true } });
    this.send({ method: 'initialized', params: {} });
    this.diagnostic('appserver.initialize.ready', { stage: 'initialize', durationMs: Date.now() - started });
  }
  receive(value) {
    const waiter = value.method ? null : this.pending.get(value.id);
    if (waiter) {
      clearTimeout(waiter.timer); this.pending.delete(value.id);
      if (value.error) {
        if (startupMethods.has(waiter.method)) this.diagnostic('appserver.request.failed', { method: waiter.method, code: value.error.code, stage: waiter.method === 'initialize' ? 'initialize' : 'catalog' });
        waiter.reject(Object.assign(new Error(value.error.message), { code: value.error.code }));
      }
      else waiter.resolve(value.result);
    } else if (value.method && value.id != null) this.emit('request', value);
    else if (value.method) this.emit('notification', value);
  }
  send(value) {
    if (this.socket?.readyState === WebSocket.OPEN) { this.socket.send(JSON.stringify(value)); return; }
    if (this.proxy || !this.child?.stdin.writable) throw new Error('Codex 尚未连接。');
    this.child.stdin.write(JSON.stringify(value) + '\n');
  }
  request(method, params = {}, timeoutMs = this.timeoutMs) {
    return new Promise((resolve, reject) => {
      const id = ++this.serial;
      const timer = setTimeout(() => { this.pending.delete(id); const error = Object.assign(new Error(`Codex 请求超时：${method}`), { code: 'ETIMEDOUT' }); if (startupMethods.has(method)) this.diagnostic('appserver.request.failed', { method, code: error.code, durationMs: timeoutMs, stage: method === 'initialize' ? 'initialize' : 'catalog' }); error.uncertain = mutatingRequest(method); reject(error); }, timeoutMs);
      this.pending.set(id, { method, resolve, reject, timer });
      try { this.send({ id, method, params }); } catch (error) { clearTimeout(timer); this.pending.delete(id); if (mutatingRequest(method)) error.notSubmitted = true; reject(error); }
    });
  }
  async pages(method, params = {}) {
    const result = []; const seen = new Set(); let cursor, limit = 100;
    while (true) {
      let page;
      try { page = await this.request(method, { ...params, limit, ...(cursor ? { cursor } : {}) }); }
      catch (error) {
        // History needs a bounded newest-first window instead (see storedState).
        if (error.code !== 'FRAME_TOO_LARGE' || method === 'thread/turns/list' || limit === 1) throw error;
        limit = Math.max(1, Math.floor(limit / 4)); continue;
      }
      // A missing data field is not an empty page, even on the final request.
      if (!Array.isArray(page?.data) || (page.nextCursor != null && typeof page.nextCursor !== 'string')) {
        const error = protocolMismatch();
        this.diagnostic('appserver.protocol.error', { ...diagnosticError(error), method });
        throw error;
      }
      result.push(...page.data); cursor = page.nextCursor;
      if (!cursor) break;
      if (seen.has(cursor)) throw new Error('Codex 分页游标重复，请重新连接。');
      seen.add(cursor);
    }
    return result;
  }
  async closeAndWait({ graceMs = 3000, killWaitMs = 1000 } = {}) {
    this.close();
    const closing = this.closing;
    if (!closing) return;
    let timer, hardTimer;
    try {
      await Promise.race([closing.exited, new Promise((_, reject) => {
        timer = setTimeout(() => {
          try { closing.child.kill('SIGKILL'); }
          catch (error) { reject(error); return; }
          hardTimer = setTimeout(() => reject(new Error('Codex 对话进程尚未退出')), killWaitMs);
        }, graceMs);
      })]);
      if (this.closing === closing) this.closing = null;
    } finally { clearTimeout(timer); clearTimeout(hardTimer); }
  }
  close() {
    this.generation++;
    const socket = this.socket; this.socket = null; socket?.terminate();
    const child = this.child; if (!child && !socket) return;
    this.child = null;
    if (child?.pid && child.exitCode === null && child.signalCode === null) {
      // Keep an exit receipt even if closeAndWait times out. A subsequent
      // handoff must not interpret a detached stdin as a released writer.
      this.closing = { child, exited: new Promise(resolve => child.once('exit', resolve)) };
      child.stdin.end(); child.kill();
    }
    for (const waiter of this.pending.values()) { clearTimeout(waiter.timer); waiter.reject(Object.assign(new Error('Codex 连接已关闭。'), { uncertain: mutatingRequest(waiter.method) })); }
    this.pending.clear();
  }
}
