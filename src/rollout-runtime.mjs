import { open, realpath } from 'node:fs/promises';
import { execFile, spawn } from 'node:child_process';
import { promisify } from 'node:util';
import path from 'node:path';
import os from 'node:os';

const execute = promisify(execFile);
const CHUNK = 256 * 1024;
const MAX_LINE = 16 * 1024 * 1024;
const lifecycleTypes = new Set(['task_started', 'task_complete', 'turn_aborted', 'shutdown_complete']);

// Project only lifecycle fields. Never retain or transmit messages/tool output.
function lifecycle(line) {
  if (!line.length || !line.includes('"event_msg"')) return null;
  const record = JSON.parse(line);
  if (record.type !== 'event_msg' || !lifecycleTypes.has(record.payload?.type)) return null;
  const event = record.payload;
  const turnId = event.turn_id ?? event.turnId;
  if (event.type !== 'shutdown_complete' && typeof turnId !== 'string') throw new Error('Missing lifecycle turn identity');
  return { type: event.type, turnId, at: Date.parse(record.timestamp) };
}

function applyLifecycle(previous, event) {
  if (!event) return previous;
  // A normal exit after completion or an explicit stop is not an interruption.
  // Codex may omit turn_id on shutdown, so bind it only to an unfinished start.
  if (event.type === 'shutdown_complete') {
    if (previous?.type !== 'task_started' || (event.turnId != null && event.turnId !== previous.turnId)) return previous;
    return { ...event, turnId: previous.turnId };
  }
  if (event.type !== 'task_started' && previous?.turnId && previous.turnId !== event.turnId) return previous;
  return event;
}

// First read matches the latest start with its own end, ignoring delayed ends
// for older turns. Later reads only
// consume appended complete lines. File mtime is never evidence of activity.
export class LifecycleLog {
  constructor() { this.files = new Map(); }
  clear() { this.files.clear(); }
  async read(filename) {
    const file = await open(filename, 'r');
    try {
      const stat = await file.stat();
      if (!stat.isFile()) throw new Error('Not a lifecycle file');
      let cached = this.files.get(filename);
      if (!cached || cached.ino !== stat.ino || cached.dev !== stat.dev || stat.size < cached.offset ||
        (stat.size === cached.size && stat.mtimeMs !== cached.mtimeMs)) {
        cached = await this.latest(file, stat.size);
      } else if (stat.size > cached.offset) {
        cached = await this.appended(file, cached, stat.size);
      }
      Object.assign(cached, { ino: stat.ino, dev: stat.dev, size: stat.size, mtimeMs: stat.mtimeMs });
      this.files.set(filename, cached);
      return cached.event;
    } finally { await file.close(); }
  }
  async latest(file, size) {
    let position = size, suffix = Buffer.alloc(0), offset = null;
    let latestEnd = null;
    const ends = new Map(), shutdowns = new Map();
    const visit = event => {
      if (!event) return null;
      if (event.type === 'task_started') {
        return ends.get(event.turnId) ?? applyLifecycle(event, shutdowns.get(event.turnId) ?? shutdowns.get(undefined));
      }
      if (event.type === 'shutdown_complete') {
        shutdowns.set(event.turnId ?? undefined, event);
        return null;
      }
      latestEnd ??= event;
      if (!ends.has(event.turnId)) ends.set(event.turnId, event);
      return null;
    };
    while (position > 0) {
      const length = Math.min(CHUNK, position); position -= length;
      const part = Buffer.allocUnsafe(length);
      const { bytesRead } = await file.read(part, 0, length, position);
      if (bytesRead !== length) throw new Error('Lifecycle file changed during read');
      const chunk = Buffer.concat([part, suffix]);
      let end = chunk.length;
      for (let i = chunk.lastIndexOf(10); i >= 0; i = i === 0 ? -1 : chunk.lastIndexOf(10, i - 1)) {
        // The final unterminated line may still be written by Codex.
        if (offset == null) offset = position + i + 1;
        else {
          if (end - i > MAX_LINE) throw new Error('Lifecycle record exceeds read limit');
          const event = visit(lifecycle(chunk.subarray(i + 1, end).toString('utf8')));
          if (event) return { event, offset };
        }
        end = i;
      }
      suffix = chunk.subarray(0, end);
      if (suffix.length > MAX_LINE) throw new Error('Lifecycle record exceeds read limit');
    }
    return { event: offset == null ? null : visit(lifecycle(suffix.toString('utf8'))) ?? latestEnd, offset: offset ?? 0 };
  }
  async appended(file, cached, size) {
    let offset = cached.offset, position = offset, pending = Buffer.alloc(0), event = cached.event;
    while (position < size) {
      const length = Math.min(CHUNK, size - position), part = Buffer.allocUnsafe(length);
      const { bytesRead } = await file.read(part, 0, length, position);
      if (bytesRead !== length) throw new Error('Lifecycle file changed during read');
      position += length;
      const chunk = Buffer.concat([pending, part]); let start = 0;
      for (let end = chunk.indexOf(10); end >= 0; end = chunk.indexOf(10, start)) {
        if (end - start > MAX_LINE) throw new Error('Lifecycle record exceeds read limit');
        event = applyLifecycle(event, lifecycle(chunk.subarray(start, end).toString('utf8')));
        offset += end + 1 - start; start = end + 1;
      }
      pending = chunk.subarray(start);
      if (pending.length > MAX_LINE) throw new Error('Lifecycle record exceeds read limit');
    }
    return { ...cached, event, offset };
  }
}

export function parseOpenWriters(output, filenames) {
  const wanted = new Set(filenames), result = new Map();
  let pid, access;
  for (const line of output.split('\n')) {
    if (line[0] === 'p') { pid = Number(line.slice(1)); access = null; }
    if (line[0] === 'f') access = null;
    if (line[0] === 'a') access = line.slice(1);
    if (line[0] === 'n' && wanted.has(line.slice(1)) && ['w', 'u'].includes(access) && Number.isSafeInteger(pid) && pid > 0) {
      const filename = line.slice(1), pids = result.get(filename) ?? new Set(); pids.add(pid); result.set(filename, pids);
    }
  }
  return result;
}

export function parseWriterProcesses(output) {
  const result = new Map();
  for (const line of output.split('\n')) {
    const match = line.match(/^\s*(\d+)\s+(\w{3} \w{3}\s+\d+ \d{2}:\d{2}:\d{2} \d{4})\s+(.+)$/);
    if (!match || !/^codex(?:\.exe)?$/i.test(path.basename(match[3].trim()))) continue;
    const startedAt = Date.parse(match[2] + ' UTC');
    if (Number.isFinite(startedAt)) result.set(Number(match[1]), startedAt);
  }
  return result;
}

async function readWindowsWriters(filenames) {
  const executable = path.win32.join(process.env.SystemRoot || 'C:\\Windows', 'System32/WindowsPowerShell/v1.0/powershell.exe');
  const script = path.join(import.meta.dirname, '../scripts/read-runtime-writers.ps1');
  const output = await new Promise((resolve, reject) => {
    const child = spawn(executable, ['-NoLogo', '-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File', script], { stdio: ['pipe', 'pipe', 'pipe'], windowsHide: true });
    let stdout = '', failed = false;
    const timer = setTimeout(() => { failed = true; child.kill(); reject(new Error('Writer query timed out')); }, 8000);
    child.on('error', error => { clearTimeout(timer); reject(error); });
    child.stdin.on('error', () => {});
    child.stdout.setEncoding('utf8');
    child.stdout.on('data', chunk => { stdout += chunk; if (stdout.length > 1024 * 1024) { failed = true; child.kill(); reject(new Error('Writer query response too large')); } });
    child.stderr.on('data', () => {});
    child.on('close', code => { clearTimeout(timer); if (!failed) code === 0 ? resolve(stdout) : reject(new Error('Writer query unavailable')); });
    child.stdin.end(JSON.stringify(filenames));
  });
  const result = new Map(filenames.map(filename => [filename, []]));
  for (const row of JSON.parse(output)) {
    if (!result.has(row.path) || !/^codex\.exe$/i.test(path.win32.basename(row.executable ?? ''))) continue;
    const startedAt = Date.parse(row.startedAt);
    if (Number.isFinite(startedAt)) result.get(row.path).push({ pid: row.pid, startedAt });
  }
  return result;
}

export async function readRuntimeWriters(filenames) {
  if (!filenames.length) return new Map();
  if (process.platform === 'win32') return readWindowsWriters(filenames);
  if (process.platform !== 'darwin' && process.platform !== 'linux') throw new Error('Writer observation unavailable');
  let output;
  const options = { encoding: 'utf8', timeout: 4000, maxBuffer: 4 * 1024 * 1024, env: { ...process.env, LC_ALL: 'C', TZ: 'UTC' } };
  try { output = (await execute(process.platform === 'darwin' ? '/usr/sbin/lsof' : 'lsof', ['-nP', '-Fpfan', '--', ...filenames], options)).stdout; }
  catch (error) {
    if (error.code !== 1 || error.stderr?.trim()) throw new Error('Writer observation unavailable');
    output = error.stdout ?? '';
  }
  const openFiles = parseOpenWriters(output, filenames), pids = [...new Set([...openFiles.values()].flatMap(values => [...values]))];
  const result = new Map(filenames.map(filename => [filename, []]));
  if (!pids.length) return result;
  let processes;
  try { processes = (await execute('/bin/ps', ['-p', pids.join(','), '-o', 'pid=,lstart=,comm='], options)).stdout; }
  catch (error) { if (error.code !== 1 || error.stderr?.trim()) throw error; processes = error.stdout ?? ''; }
  const verified = parseWriterProcesses(processes);
  for (const [filename, owners] of openFiles) result.set(filename, [...owners].filter(pid => verified.has(pid)).map(pid => ({ pid, startedAt: verified.get(pid) })));
  return result;
}

export class RolloutRuntime {
  constructor(options = {}) {
    this.root = path.join(options.codexHome ?? process.env.CODEX_HOME ?? path.join(os.homedir(), '.codex'), 'sessions');
    this.writers = options.readRuntimeWriters ?? readRuntimeWriters;
    this.log = new LifecycleLog(); this.availability = 'pending'; this.generation = 0;
  }
  async connect() {}
  close() { this.generation++; this.log.clear(); this.availability = 'pending'; }
  async read(catalog, { observeWriters = true } = {}) {
    const generation = this.generation;
    const root = await realpath(this.root);
    const threads = catalog.threads.filter(thread => !thread.archived && !thread.isSubagent && (thread.kind ?? 'codex') === 'codex' && (thread.hostId ?? 'local') === 'local');
    const observations = new Map(), filenames = new Set(); let incomplete = false, index = 0;
    await Promise.all(Array.from({ length: Math.min(4, threads.length) }, async () => {
      while (index < threads.length && generation === this.generation) {
        const thread = threads[index++];
        try {
          const source = catalog.runtimePaths?.get(thread.id);
          if (!source || !path.basename(source).endsWith(`-${thread.id}.jsonl`)) throw new Error('Missing lifecycle path');
          const filename = await realpath(source);
          if (!filename.startsWith(root + path.sep)) throw new Error('Lifecycle path outside sessions');
          filenames.add(filename);
          const event = await this.log.read(filename);
          if (!event) throw new Error('Lifecycle observation unavailable');
          observations.set(thread.id, { filename, event });
        } catch { incomplete = true; observations.set(thread.id, { event: null }); }
      }
    }));
    if (observeWriters) for (const filename of this.log.files.keys()) if (!filenames.has(filename)) this.log.files.delete(filename);
    const candidates = [...observations.values()].filter(value => value.event?.type === 'task_started');
    let writers;
    try { if (observeWriters) writers = await this.writers(candidates.map(value => value.filename)); }
    catch { incomplete = true; }
    if (generation !== this.generation) throw new Error('Lifecycle observation cancelled');
    const result = new Map();
    for (const { id } of threads) {
      const { filename, event } = observations.get(id);
      let status = 'unknown', lastTurnStatus, interruptionReason;
      if (event?.type === 'task_started' && writers?.has(filename) && Number.isFinite(event.at)) {
        const alive = writers.get(filename).some(writer => writer.startedAt <= event.at);
        status = alive ? 'active' : 'idle'; lastTurnStatus = alive ? 'inProgress' : 'interrupted';
        if (!alive) interruptionReason = 'writerMissing';
      } else if (event?.type === 'task_complete') { status = 'idle'; lastTurnStatus = 'completed'; }
      else if (event?.type === 'turn_aborted' || event?.type === 'shutdown_complete') {
        status = 'idle'; lastTurnStatus = 'interrupted';
        if (event.type === 'shutdown_complete') interruptionReason = 'desktopExit';
      }
      else incomplete = true;
      result.set(id, { status, ...(event?.turnId ? { lastTurnId: event.turnId } : {}), ...(lastTurnStatus ? { lastTurnStatus } : {}),
        ...(interruptionReason ? { interruptionReason } : {}),
        ...(lastTurnStatus === 'completed' && Number.isFinite(event.at) ? { lastTurnCompletedAt: event.at } : {}),
        ...(status === 'active' ? { activeTurnId: event.turnId } : {}), ...(status === 'unknown' ? { runtimeInvalidated: true } : {}) });
    }
    // A start plus live writer proves an unfinished turn, but cannot distinguish
    // thinking from approval/input waits. Never claim a complete pending count.
    this.availability = incomplete || [...result.values()].some(value => value.status === 'active') ? 'partial' : 'available';
    return result;
  }
}
