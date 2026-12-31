import { appendFileSync, existsSync, mkdirSync, renameSync, statSync } from 'node:fs';
import { lstat, open, mkdir, writeFile, readFile } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { createHash, randomUUID } from 'node:crypto';
import { PRODUCT_VERSION, BUILD_NUMBER } from './version.mjs';

// This is intentionally a closed vocabulary. Error messages, stderr, paths,
// requests, headers and arbitrary strings must never enter these logs.
export const CLIENT_DIAGNOSTIC_EVENTS = new Set([
  'desktop.state', 'desktop.connect.start', 'desktop.connect.failed', 'desktop.ready', 'desktop.disconnected',
  'desktop.ipc.unavailable', 'appserver.discovery.failed', 'appserver.spawn', 'appserver.spawn.failed',
  'appserver.exit', 'appserver.stdin.error', 'appserver.protocol.error', 'appserver.socket.error',
  'appserver.initialize.start', 'appserver.initialize.ready', 'appserver.request.failed',
  'desktop.shared.connect.start', 'desktop.shared.ready', 'desktop.shared.unavailable',
  'desktop.shared.thread.attached', 'desktop.shared.thread.unavailable', 'desktop.shared.disconnected',
]);
const events = new Set([
  ...CLIENT_DIAGNOSTIC_EVENTS, ...[...CLIENT_DIAGNOSTIC_EVENTS].map(event => `client.${event}`),
  'connector.started', 'connector.stopped', 'relay.connect', 'relay.open', 'relay.disconnected',
  'relay.started', 'relay.stopping', 'relay.accepted', 'relay.rejected', 'relay.replaced', 'relay.closed',
  'relay.socket.error', 'relay.heartbeat.timeout', 'relay.frame.rejected', 'relay.backpressure', 'diagnostic.dropped',
  'runtime.unavailable', 'runtime.updated', 'phone.status', 'hello.invalid', 'hello.received', 'hello.sent',
  'ping.replied', 'frame.rejected', 'chat.snapshot', 'relay.timer.delayed',
]);
const codes = new Set([
  'UNKNOWN', 'ENOENT', 'ENOTDIR', 'EISDIR', 'EACCES', 'EPERM', 'ENOEXEC', 'EINVAL', 'EIO', 'EMFILE', 'ENFILE', 'ENOMEM',
  'EPIPE', 'ECONNRESET', 'ECONNREFUSED', 'ECONNABORTED', 'ENOTFOUND', 'EAI_AGAIN', 'ETIMEDOUT',
  'EHOSTUNREACH', 'ENETUNREACH', 'ENETDOWN', 'ERR_STREAM_DESTROYED', 'ERR_STREAM_WRITE_AFTER_END',
  'ERR_TLS_CERT_ALTNAME_INVALID', 'CERT_HAS_EXPIRED', 'CERT_NOT_YET_VALID', 'DEPTH_ZERO_SELF_SIGNED_CERT',
  'SELF_SIGNED_CERT_IN_CHAIN', 'UNABLE_TO_VERIFY_LEAF_SIGNATURE', 'UNABLE_TO_GET_ISSUER_CERT_LOCALLY',
  'ERR_SSL_WRONG_VERSION_NUMBER', 'WS_ERR_UNEXPECTED_RSV_1', 'WS_ERR_INVALID_UTF8',
  'WS_ERR_UNSUPPORTED_MESSAGE_LENGTH', 'WS_ERR_UNEXPECTED_MASK', 'WS_ERR_EXPECTED_MASK',
  'PROCESS_EXIT', 'INVALID_JSON', 'FRAME_TOO_LARGE', 'NO_MODELS', 'CODEX_PROTOCOL_MISMATCH',
]);
const enums = {
  desktopIssue: ['installation-changed', 'installation-missing'],
  role: ['desktop', 'mobile'], platform: ['win32', 'darwin', 'linux', 'freebsd', 'openbsd', 'aix', 'sunos'],
  arch: ['x64', 'arm64', 'ia32', 'arm', 'ppc64', 's390x', 'riscv64', 'loong64'],
  stage: ['discovery', 'spawn', 'initialize', 'catalog', 'desktop-ipc', 'stdio', 'shared-socket', 'shared-proxy', 'protocol', 'connect'],
  transport: ['stdio', 'shared-socket', 'shared-proxy'], mode: ['cloud', 'lan', 'selfhost'],
  method: ['initialize', 'model/list', 'thread/list', 'project/list', 'thread/turns/list', 'thread/read', 'thread/queue/list'],
  reason: ['replaced', 'authorization-failed', 'heartbeat-timeout', 'transport-error', 'transport-closed',
    'server-stop', 'invalid-frame', 'invalid-json', 'binary-frame', 'backpressure', 'invalid-diagnostic', 'rate-limit'],
  signal: ['SIGTERM', 'SIGKILL', 'SIGINT', 'SIGABRT', 'SIGSEGV', 'SIGILL', 'SIGBUS', 'SIGQUIT', 'SIGHUP', 'SIGPIPE'],
  source: ['desktop-live', 'codex-app-server', 'desktop-history', 'stored-history', 'local'],
};
const numbers = new Set(['attempt', 'durationMs', 'prepareMs', 'uptimeMs', 'pendingCount', 'receivedFrames', 'forwardedFrames', 'frameBytes',
  'threads', 'active', 'revision', 'messages', 'suppressed', 'clientBuild', 'nodeMajor', 'port']);
const booleans = new Set(['desktopReady', 'online', 'peerOnline', 'live', 'recovered']);
const repeatedEvents = new Set(['desktop.connect.start', 'desktop.connect.failed', 'appserver.spawn',
  'appserver.initialize.start', 'appserver.request.failed', 'desktop.ipc.unavailable',
  'appserver.spawn.failed', 'appserver.discovery.failed', 'runtime.unavailable', 'runtime.updated', 'ping.replied']);
for (const event of ['desktop.shared.connect.start', 'desktop.shared.unavailable', 'desktop.shared.thread.unavailable']) repeatedEvents.add(event);
export const hostReference = hostId => createHash('sha256').update(hostId).digest('hex').slice(0, 12);

export function safeDiagnosticDetails(details = {}) {
  const safe = {};
  if (!details || typeof details !== 'object' || Array.isArray(details)) return safe;
  for (const [key, value] of Object.entries(details)) {
    if ((Object.hasOwn(enums, key) && enums[key].includes(value)) || (booleans.has(key) && typeof value === 'boolean')) safe[key] = value;
    else if (numbers.has(key) && Number.isSafeInteger(value) && value >= 0) safe[key] = Math.min(value, Number.MAX_SAFE_INTEGER);
    else if (key === 'clockDifferenceMs' && Number.isSafeInteger(value)) safe[key] = value;
    else if (key === 'exitCode' && Number.isSafeInteger(value)) safe[key] = value;
    else if (key === 'closeCode' && Number.isInteger(value) && value >= 1000 && value <= 4999) safe[key] = value;
    else if (key === 'httpStatus' && Number.isInteger(value) && value >= 100 && value <= 599) safe[key] = value;
    else if (key === 'code') safe[key] = Number.isSafeInteger(value) ? value : codes.has(value) ? value : 'UNKNOWN';
    else if (key === 'clientVersion' && typeof value === 'string' && /^\d{1,5}\.\d{1,5}\.\d{1,5}(?:\.\d{1,5})?$/.test(value)) safe[key] = value;
    else if (key === 'connectionId' && typeof value === 'string' && /^[a-f0-9-]{36}$/.test(value)) safe[key] = value;
  }
  return safe;
}

export function diagnosticError(error) {
  return safeDiagnosticDetails({ code: error?.code ?? 'UNKNOWN', httpStatus: error?.statusCode, stage: error?.stage });
}
export function clientDiagnosticInfo() {
  return { clientVersion: PRODUCT_VERSION, clientBuild: BUILD_NUMBER, platform: process.platform, arch: process.arch, nodeMajor: Number(process.versions.node.split('.')[0]) };
}

function exportEntry(row) {
  if (!row || typeof row !== 'object' || Array.isArray(row) || !events.has(row.event)) return null;
  if (typeof row.at !== 'string' || !/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d{3}Z$/.test(row.at)
    || !Number.isFinite(Date.parse(row.at)) || new Date(row.at).toISOString() !== row.at) return null;
  const safe = { at: row.at, event: row.event, ...safeDiagnosticDetails(row) };
  if (['desktop', 'relay', 'connector'].includes(row.component)) safe.component = row.component;
  if (safeDiagnosticDetails({ clientVersion: row.version }).clientVersion) safe.version = row.version;
  if (Number.isSafeInteger(row.build) && row.build >= 0) safe.build = row.build;
  if (typeof row.hostRef === 'string' && /^[a-f0-9]{12}$/.test(row.hostRef)) safe.hostRef = row.hostRef;
  return safe;
}

// Export only the two bounded diagnostic logs. Reapply the vocabulary even to
// locally edited files; never include raw lines, error messages or config files.
export async function collectConnectionDiagnostics(directory) {
  const entries = [], readIssues = [], limit = 256 * 1024;
  for (const [file, suffix] of [['previous', '.previous'], ['current', '']]) {
    let handle;
    try {
      const path = resolve(directory, 'connection-diagnostics.jsonl' + suffix);
      if (!(await lstat(path)).isFile()) { readIssues.push({ file, code: 'EINVAL' }); continue; }
      handle = await open(path, 'r');
      const info = await handle.stat();
      if (!info.isFile()) { readIssues.push({ file, code: 'EINVAL' }); continue; }
      const offset = Math.max(0, info.size - limit), buffer = Buffer.alloc(Math.min(info.size, limit));
      const { bytesRead } = await handle.read(buffer, 0, buffer.length, offset);
      let content = buffer.toString('utf8', 0, bytesRead);
      if (offset) {
        const firstNewline = content.indexOf('\n');
        content = firstNewline < 0 ? '' : content.slice(firstNewline + 1);
        readIssues.push({ file, code: 'TRUNCATED' });
      }
      let invalid = 0;
      for (const line of content.split('\n')) {
        if (!line.trim()) continue;
        let row;
        try { row = exportEntry(JSON.parse(line)); } catch {}
        if (row) entries.push(row); else invalid++;
      }
      if (invalid) readIssues.push({ file, code: 'INVALID_RECORD', count: invalid });
    } catch (error) {
      if (error.code !== 'ENOENT') readIssues.push({ file, ...diagnosticError(error) });
    } finally { await handle?.close().catch(() => {}); }
  }
  entries.sort((a, b) => a.at.localeCompare(b.at));
  return { format: 'codex-pocket-connection-diagnostics', schemaVersion: 1,
    exportedAt: new Date().toISOString(), client: clientDiagnosticInfo(), entries, readIssues };
}

export async function saveConnectionDiagnostics(directory, report) {
  const target = resolve(directory, 'diagnostics');
  const file = resolve(target, `connection-diagnostics-${PRODUCT_VERSION}-${Date.now()}-${randomUUID().slice(0, 8)}.json`);
  const content = JSON.stringify(report, null, 2) + '\n';
  try {
    await mkdir(target, { recursive: true, mode: 0o700 });
    await writeFile(file, content, { mode: 0o600, flag: 'wx' });
    if (await readFile(file, 'utf8') !== content) throw new Error('诊断文件读取校验失败');
    return file;
  } catch { throw new Error('无法保存连接诊断，请检查连接器状态目录是否可写，或在浏览器中打开连接器后下载诊断。'); }
}

export function parseClientDiagnostic(frame, bytes) {
  if (bytes > 2048 || frame?.type !== 'diagnostic' || frame.v !== 1 || !CLIENT_DIAGNOSTIC_EVENTS.has(frame.event)) return null;
  return { event: frame.event, details: safeDiagnosticDetails(frame.details) };
}

export function createDiagnosticLogger({ component, hostId, logPath, sink = line => process.stdout.write(line + '\n'), clock = Date.now, maxBytes = 256 * 1024 } = {}) {
  const hostRef = hostId ? hostReference(hostId) : undefined;
  const recent = new Map();
  return (event, details = {}) => {
    if (!events.has(event)) return false;
    try {
      const safe = safeDiagnosticDetails(details), now = clock();
      if (event === 'desktop.ready') recent.clear();
      if (repeatedEvents.has(event)) {
        const signature = JSON.stringify([event, safe.code, safe.stage, safe.method, safe.desktopReady]);
        const previous = recent.get(signature);
        if (previous && now - previous.at < 60_000) { previous.suppressed++; return false; }
        if (previous?.suppressed) safe.suppressed = previous.suppressed;
        if (recent.size >= 128) recent.clear();
        recent.set(signature, { at: now, suppressed: 0 });
      }
      const line = JSON.stringify({ at: new Date(now).toISOString(), component, version: PRODUCT_VERSION, build: BUILD_NUMBER,
        platform: process.platform, arch: process.arch, nodeMajor: Number(process.versions.node.split('.')[0]),
        ...(hostRef ? { hostRef } : {}), event, ...safe });
      if (logPath) {
        mkdirSync(dirname(logPath), { recursive: true, mode: 0o700 });
        if (existsSync(logPath) && statSync(logPath).size + Buffer.byteLength(line) + 1 > maxBytes) renameSync(logPath, logPath + '.previous');
        appendFileSync(logPath, line + '\n', { mode: 0o600 });
      } else sink(line);
      return true;
    } catch { return undefined; /* A failed local write must not prevent server reporting. */ }
  };
}
