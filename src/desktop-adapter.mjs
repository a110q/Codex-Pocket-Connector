import { approvalResponse, approvalVersion, checkApproval, pendingRequest } from './approvals.mjs';
import net from 'node:net';
import { EventEmitter } from 'node:events';
import { randomUUID } from 'node:crypto';
import { readdir, lstat, readFile } from 'node:fs/promises';
import { DatabaseSync } from 'node:sqlite';
import os from 'node:os';
import path from 'node:path';
import { findDesktopEndpoints } from './platform.mjs';
import { inlineImageIdentity, uploadCandidates } from './image-uploads.mjs';

// This adapter targets the installed desktop build. Its IPC is private and may
// change in later releases; incompatible stream versions fail closed.
// Receive compatibility is separate from the version of snapshots we publish
// as an owner. Do not accept arbitrary future versions or change outgoing RPCs.
export const SUPPORTED_DESKTOP_STREAM_VERSIONS = Object.freeze([11, 13]);
export const supportsDesktopStreamVersion = version => SUPPORTED_DESKTOP_STREAM_VERSIONS.includes(version);
const STREAM_COMPATIBILITY_ERROR = '电脑会话接口版本暂不支持，请更新电脑连接器后重启。';
const VERSIONS = Object.freeze({
  'thread-owner-discovery': 1,
  'thread-follower-start-turn': 2,
  'thread-follower-steer-turn': 1,
  'thread-stream-state-changed': 11,
  'thread-stream-following-changed': 1,
  'thread-stream-following-status-requested': 1,
  'thread-queued-followups-changed': 2,
  'thread-follower-load-complete-history': 1,
  'thread-follower-read-model-settings': 1,
  'thread-follower-update-thread-settings': 2,
  'thread-follower-interrupt-turn': 4,
  'thread-follower-command-approval-decision': 1,
  'thread-follower-file-approval-decision': 1,
  'thread-follower-submit-user-input': 1,
  'thread-follower-permissions-request-approval-response': 1,
  'thread-follower-submit-mcp-server-elicitation-response': 1,
});
const DECISIONS = new Set(['accept', 'acceptForSession', 'decline', 'cancel']);
const FORBIDDEN_KEYS = new Set(['__proto__', 'prototype', 'constructor']);
const PERMISSION_MODES = Object.freeze({
  'read-only': Object.freeze({ permissions: ':read-only', approvalPolicy: 'on-request', approvalsReviewer: 'user' }),
  auto: Object.freeze({ permissions: ':workspace', approvalPolicy: 'on-request', approvalsReviewer: 'user' }),
  'full-access': Object.freeze({ permissions: ':danger-full-access', approvalPolicy: 'never', approvalsReviewer: 'user' }),
});

// Only these local validation failures are known to precede a settings write
// even in older ledgers, which did not store the stage of a failure.
const settingsRejections = new Map([
  ['Model is not available in the desktop catalog', '模型不可用'],
  ['Reasoning effort is not supported by this model', '思考强度不可用'],
  ['Select a supported reasoning effort with this model', '思考强度不可用'],
  ['Unsupported thread setting field', '不支持的设置字段'],
  ['Unsupported permission mode', '权限模式无效'],
  ['No thread settings were supplied', '没有要修改的设置'],
  ['Invalid threadId', '对话 ID 无效'], ['Invalid hostId', '电脑标识无效'], ['Invalid model', '模型不可用'],
]);
const settingsGuidance = new Map([
  ['当前任务已变化', '当前任务已变化，设置未提交。请核对原对话后再保存。'],
  ['对话控制连接不可用', '电脑正在使用这条对话，暂时无法同步设置。请等对话恢复后再保存。'],
  ['无法读取电脑上的当前设置，本次修改尚未提交。请刷新对话后重试。', '暂时无法读取电脑上的当前设置，请刷新对话后重试。'],
  ['模型不可用', '当前电脑不支持这个模型。请刷新模型列表后重新选择。'],
  ['思考强度不可用', '当前模型不支持这个思考强度。请刷新并选择可用的强度。'],
  ['权限模式无效', '权限模式无效。请刷新对话后重新选择。'],
  ['不支持的设置字段', '这项设置暂不支持。请核对手机与电脑上的版本。'],
  ['没有要修改的设置', '没有要修改的设置。'],
  ['对话 ID 无效', '对话标识无效。请重新打开对话。'],
  ['电脑标识无效', '电脑标识无效。请重新连接。'],
]);
export function settingsRejection(message) {
  return settingsGuidance.get(settingsRejections.get(message) ?? message);
}
export function settingsNotSubmitted(error) {
  // Keep the diagnostic name for internal validation callers, never expose
  // unexpected desktop errors (which may include paths or provider details).
  const message = settingsRejection(error.message) ? error.message : '无法读取电脑上的当前设置，本次修改尚未提交。请刷新对话后重试。';
  return Object.assign(new Error(message), { notSubmitted: true, uncertain: false });
}

// Permission summaries may include defaults from an older turn. They cannot
// resolve an uncertain change to permissions, even when the model matches.
export function confirmedModelSettings(args, settings, models) {
  if (!settings || Object.keys(args).some(k => !['threadId','hostId','model','reasoningEffort'].includes(k)) ||
      (!Object.hasOwn(args, 'model') && !Object.hasOwn(args, 'reasoningEffort'))) return null;
  const { model, reasoningEffort } = settings;
  const selected = models.find(item => item.id === model);
  if (typeof model !== 'string' || !model || !selected || (Object.hasOwn(args, 'model') && model !== args.model) ||
      (Object.hasOwn(args, 'reasoningEffort') && (reasoningEffort !== args.reasoningEffort ||
        (reasoningEffort !== null && !selected.reasoningEfforts.includes(reasoningEffort))))) return null;
  return { verified: true, settings: { model, reasoningEffort }, threadId: args.threadId, hostId: args.hostId ?? 'local' };
}

function record(value) { return value != null && typeof value === 'object' && !Array.isArray(value) ? value : {}; }
function strings(value) { return Array.isArray(value) ? value.filter(item => typeof item === 'string') : []; }
function timestamp(milliseconds, seconds) {
  const value = milliseconds ?? (seconds == null ? null : seconds * 1000);
  return Number.isFinite(value) && Math.abs(value) <= 8.64e15 ? new Date(value).toISOString() : null;
}
function emptyHost(hostId) { return hostId == null || (typeof hostId === 'string' && !hostId.trim()); }
export function normalizeLocalProjectHost(project) {
  return project.projectKind === 'local' && emptyHost(project.hostId) ? { ...project, hostId: 'local' } : project;
}
function normalizeLocalThreadHost(thread) {
  return (thread.kind ?? 'codex') === 'codex' && (thread.projectKind ?? 'local') === 'local' && emptyHost(thread.hostId) ? { ...thread, hostId: 'local' } : thread;
}
function threadKey(thread) { return `${thread.kind ?? 'codex'}:${normalizeLocalThreadHost(thread).hostId ?? 'local'}:${thread.id}`; }

// Use explicit desktop aliases only. A title or filesystem path is not a
// project identity: users can keep multiple projects with the same root.
export function normalizeProjectMembership(thread, projects = []) {
  thread = normalizeLocalThreadHost(thread);
  if ((thread.kind ?? 'codex') !== 'codex' || !thread.projectId) return thread;
  const project = projects.map(normalizeLocalProjectHost).find(project => (project.projectKind ?? 'local') === 'local' &&
    (project.hostId ?? 'local') === (thread.hostId ?? 'local') &&
    (project.projectId === thread.projectId || project.canonicalProjectId === thread.projectId));
  return project ? { ...thread, projectId: project.projectId,
    ...(project.canonicalProjectId ? { canonicalProjectId: project.canonicalProjectId } : {}) } : thread;
}

const PROJECT_STATE_KEYS = Object.freeze([
  'local-projects', 'thread-project-assignments', 'projectless-thread-ids',
  'thread-project-membership-host-ids', 'sidebar-project-thread-orders', 'project-order',
  'app-server-projects-migration-by-host', 'app-server-project-id-by-legacy-project-id-by-host',
]);
const PROJECT_MIGRATION_PREFIX = 'electron-owner-value:app-server-projects-migration-by-host:';

async function readProjectState(globalStatePath, globalStateDbPath) {
  let exists = true;
  try { await lstat(globalStateDbPath); }
  catch (error) { if (error.code !== 'ENOENT') throw error; exists = false; }
  if (!exists) {
    const legacy = record(JSON.parse(await readFile(globalStatePath, 'utf8')));
    return Object.fromEntries(Object.entries(legacy).filter(([key]) => PROJECT_STATE_KEYS.includes(key) || key.startsWith(PROJECT_MIGRATION_PREFIX)));
  }
  // New desktops leave the old JSON behind after moving to SQLite. Read one
  // consistent, read-only snapshot; missing/deleted keys must not revive JSON.
  const db = new DatabaseSync(globalStateDbPath, { readOnly: true });
  try {
    return Object.fromEntries(db.prepare(`SELECT key, value FROM settings WHERE scope = 'global' AND
      (key IN (${PROJECT_STATE_KEYS.map(() => '?').join(',')}) OR key LIKE ?)`).all(...PROJECT_STATE_KEYS, `${PROJECT_MIGRATION_PREFIX}%`)
      .map(({ key, value }) => [key, JSON.parse(value)]));
  } finally { db.close(); }
}

function projectMigration(global, identity, limitations) {
  const scoped = Object.entries(global).filter(([key, value]) => key.startsWith(PROJECT_MIGRATION_PREFIX) && Object.hasOwn(record(value), identity));
  if (scoped.length === 1) return record(scoped[0][1][identity]);
  if (scoped.length > 1) {
    // No account credentials are read to select an owner. Explicit shared
    // memberships remain usable, but an ambiguous migration cannot erase them.
    limitations.push('Desktop project migration ownership is not confirmed.');
    return {};
  }
  return record(record(global['app-server-projects-migration-by-host'])[identity]);
}

// Read only catalog metadata. Conversation bodies, previews and rollout files
// are deliberately outside this query. Legacy membership remains authoritative
// until the desktop has completed its thread-assignment migration.
export async function readDesktopCatalog({ codexHome = process.env.CODEX_HOME ?? path.join(os.homedir(), '.codex'), dbPath = path.join(codexHome, 'state_5.sqlite'), globalStatePath = path.join(codexHome, '.codex-global-state.json'), globalStateDbPath = path.join(codexHome, '.codex-global-state.sqlite') } = {}) {
  const limitations = []; let global = {}; let stateAvailable = false;
  try { global = await readProjectState(globalStatePath, globalStateDbPath); stateAvailable = true; }
  catch { limitations.push('Desktop project membership metadata is unavailable.'); }
  const identity = `local:${codexHome}`;
  const migration = projectMigration(global, identity, limitations);
  const legacyToCanonical = record(record(global['app-server-project-id-by-legacy-project-id-by-host'])[identity]);
  const canonicalToLegacy = new Map(Object.entries(legacyToCanonical).filter(([, id]) => typeof id === 'string').map(([legacy, canonical]) => [canonical, legacy]));
  const projects = new Map();
  const localProjects = record(global['local-projects']);
  // projectsMigrated only means the initial copy exists. During assignment
  // migration the desktop still edits its sidebar in local-projects, while
  // project/list can retain removed projects (and expose CLI-only projects).
  const desktopProjectsAvailable = stateAvailable && global['local-projects'] != null && typeof global['local-projects'] === 'object' && !Array.isArray(global['local-projects']) && migration.threadAssignmentsMigrated !== true;
  for (const [id, project] of Object.entries(localProjects)) {
    const value = record(project); const rootPaths = strings(value.rootPaths);
    projects.set(id, { projectId: id, projectKind: 'local', hostId: 'local', label: value.name || 'Untitled project', path: rootPaths[0] ?? null, rootPaths,
      ...(typeof legacyToCanonical[id] === 'string' ? { canonicalProjectId: legacyToCanonical[id] } : {}) });
  }
  let rows = []; let spawned = new Set(); let databaseAvailable = false; let projectAuthority = desktopProjectsAvailable ? 'desktop-state' : 'legacy'; let db;
  try {
    db = new DatabaseSync(dbPath, { readOnly: true });
    const columns = new Set(db.prepare('PRAGMA table_info(threads)').all().map(row => row.name));
    if (!columns.has('id')) throw new Error('Unsupported catalog schema');
    const allowed = ['id', 'rollout_path', 'created_at', 'created_at_ms', 'updated_at', 'updated_at_ms', 'recency_at', 'recency_at_ms', 'source', 'model_provider', 'cwd', 'title', 'name', 'archived', 'model', 'reasoning_effort', 'originator', 'project_id', 'thread_section_id', 'section_position', 'is_pinned'];
    rows = db.prepare(`SELECT ${allowed.filter(name => columns.has(name)).join(', ')} FROM threads`).all();
    try { spawned = new Set(db.prepare('SELECT child_thread_id FROM thread_spawn_edges').all().map(row => row.child_thread_id)); } catch {}
    try {
      const roots = db.prepare('SELECT project_id, path FROM project_roots ORDER BY position').all();
      const canonicalProjects = db.prepare('SELECT id, name, position FROM projects ORDER BY position').all();
      const legacyProjects = new Map(projects);
      // Once migrated, the canonical list owns existence. The legacy JSON can
      // retain deleted projects indefinitely; unioning it resurrects them.
      if (!desktopProjectsAvailable && migration.projectsMigrated === true) { projects.clear(); projectAuthority = 'canonical'; }
      for (const project of canonicalProjects) {
        const id = canonicalToLegacy.get(project.id) ?? project.id; const old = legacyProjects.get(id);
        if (desktopProjectsAvailable && !old) continue;
        const rootPaths = roots.filter(root => root.project_id === project.id).map(root => root.path);
        if (desktopProjectsAvailable) {
          projects.set(id, { ...old, canonicalProjectId: project.id, position: project.position });
          continue;
        }
        projects.set(id, { ...old, projectId: id, canonicalProjectId: project.id, projectKind: 'local', hostId: 'local', label: project.name || old?.label || 'Untitled project',
          rootPaths: rootPaths.length ? rootPaths : old?.rootPaths ?? [], path: rootPaths[0] ?? old?.path ?? null, position: project.position });
      }
    } catch { limitations.push('Some desktop project metadata is unavailable.'); }
    databaseAvailable = true;
  } catch { limitations.push('Full local chat metadata is unavailable; only recent desktop chats can be shown.'); }
  finally { db?.close(); }
  const assignments = record(global['thread-project-assignments']); const projectless = new Set(strings(global['projectless-thread-ids']));
  const membershipHosts = record(global['thread-project-membership-host-ids']);
  const pendingAssignments = new Set(strings(migration.pendingThreadAssignmentIds));
  const threadOrders = record(global['sidebar-project-thread-orders']);
  const threads = rows.map(row => {
    const assignment = record(assignments[row.id]); const explicitProjectless = projectless.has(row.id);
    let projectId = null; let membershipSource = 'unassigned'; let membershipKnown = false;
    const hasLegacyAssignment = typeof assignment.projectId === 'string';
    const protectedAssignment = hasLegacyAssignment && (assignment.projectKind === 'remote' || !Object.hasOwn(localProjects, assignment.projectId));
    const canonicalMembershipKnown = Object.hasOwn(row, 'project_id') && (row.project_id == null || canonicalToLegacy.has(row.project_id));
    if (migration.threadAssignmentsMigrated === true && !pendingAssignments.has(row.id) && !protectedAssignment && canonicalMembershipKnown) {
      projectId = row.project_id == null ? null : canonicalToLegacy.get(row.project_id) ?? row.project_id;
      membershipKnown = true; membershipSource = 'desktop-database';
    } else if (hasLegacyAssignment && (assignment.projectKind === 'local' || assignment.projectKind === 'remote') && (membershipHosts[row.id] == null || membershipHosts[row.id] === 'local')) {
      projectId = assignment.projectId; membershipKnown = true; membershipSource = 'desktop-membership';
    } else if (explicitProjectless) {
      membershipKnown = true; membershipSource = 'desktop-projectless';
    } else if (row.project_id != null) {
      projectId = canonicalToLegacy.get(row.project_id) ?? row.project_id; membershipKnown = true; membershipSource = 'desktop-database';
    }
    const order = projectId == null ? [] : strings(threadOrders[projectId]); const projectIndex = order.indexOf(row.id);
    return { id: row.id, kind: 'codex', hostId: 'local', projectId, membershipKnown, membershipSource,
      title: row.name || row.title || 'Untitled', cwd: row.cwd ?? null, status: 'unknown', archived: Boolean(row.archived),
      createdAt: timestamp(row.created_at_ms, row.created_at), updatedAt: timestamp(row.updated_at_ms, row.updated_at),
      recencyAt: timestamp(row.recency_at_ms ?? row.updated_at_ms, row.recency_at ?? row.updated_at),
      model: row.model ?? null, reasoningEffort: row.reasoning_effort ?? null, modelProvider: row.model_provider ?? null,
      isSubagent: spawned.has(row.id), isPinned: Boolean(row.is_pinned), ...(projectIndex < 0 ? {} : { projectIndex }), source: 'desktop-local-metadata' };
  });
  const projectOrder = strings(global['project-order']);
  const orderedProjects = [...projects.values()].sort((a, b) => {
    const ai = projectOrder.indexOf(a.projectId); const bi = projectOrder.indexOf(b.projectId);
    return (ai < 0 ? Infinity : ai) - (bi < 0 ? Infinity : bi) || (a.position ?? Infinity) - (b.position ?? Infinity) || a.label.localeCompare(b.label);
  });
  // Paths stay in the connector's private catalog, never in thread summaries.
  const runtimePaths = new Map(rows.filter(row => typeof row.rollout_path === 'string').map(row => [row.id, row.rollout_path]));
  return { threads, runtimePaths, projects: orderedProjects, projectAuthority, source: 'desktop-local-metadata', localComplete: databaseAvailable && stateAvailable, limitations };
}

function permissionMode({ activePermissionProfile, approvalPolicy, approvalsReviewer, sandboxPolicy }) {
  const id = typeof activePermissionProfile?.id === 'string' && activePermissionProfile.id.trim();
  // An incomplete preset is unknown. A different named profile or a known
  // conflicting policy is custom. Neither should tick a permission option.
  if (!id && !sandboxPolicy?.type) return null;
  const legacyTypes = { 'read-only':'readOnly', auto:'workspaceWrite', 'full-access':'dangerFullAccess' };
  const preset = Object.entries(PERMISSION_MODES).find(([key,value]) =>
    id ? value.permissions === id : legacyTypes[key] === sandboxPolicy.type);
  if (!preset || (approvalPolicy != null && approvalPolicy !== preset[1].approvalPolicy) ||
      (approvalsReviewer != null && approvalsReviewer !== preset[1].approvalsReviewer)) return 'custom';
  return id && approvalPolicy != null && approvalsReviewer != null ? preset[0] : null;
}

export function normalizeThreadSettings(state) {
  const next = state.latestThreadSettings ?? {}; const current = state.currentPermissions ?? {};
  // A past turn may have run with a one-off sandbox. Do not present it as the
  // desktop default, or assemble a preset from different permission records.
  const source = ['activePermissionProfile','permissions','approvalPolicy','approvalsReviewer','sandboxPolicy']
    .some(key => next[key] !== undefined) ? next : current;
  const raw = source.activePermissionProfile === undefined ? source.permissions : source.activePermissionProfile;
  const profile = typeof raw === 'string' ? { id: raw, extends: null } : raw ?? null;
  const permissions = { activePermissionProfile: profile, approvalPolicy: source.approvalPolicy ?? null,
    approvalsReviewer: source.approvalsReviewer ?? null, sandboxPolicy: source.sandboxPolicy ?? null };
  return { model: next.model ?? next.collaborationMode?.settings?.model ?? state.latestCollaborationMode?.settings?.model ?? state.latestModel ?? null,
    reasoningEffort: next.effort !== undefined ? next.effort : next.collaborationMode?.settings?.reasoning_effort ?? state.latestReasoningEffort ?? null,
    permissionMode: permissionMode(permissions), permissions,
    collaborationMode: next.collaborationMode?.mode ?? state.latestCollaborationMode?.mode ?? null, appliesTo: 'subsequent-turns' };
}

export function encodeFrame(message, maxBytes = 64 * 1024 * 1024) {
  const payload = Buffer.from(JSON.stringify(message));
  if (!payload.length || payload.length > maxBytes) throw new Error('Frame exceeds desktop transport limit');
  const frame = Buffer.allocUnsafe(4 + payload.length);
  frame.writeUInt32LE(payload.length, 0);
  payload.copy(frame, 4);
  return frame;
}

export class FrameDecoder {
  constructor(maxBytes = 64 * 1024 * 1024) {
    this.maxBytes = maxBytes; this.header = Buffer.allocUnsafe(4); this.headerBytes = 0;
    this.payload = null; this.payloadBytes = 0;
  }
  // Diagnostic compatibility; the receive loop never rebuilds a partial frame.
  get buffer() { return Buffer.concat([this.header.subarray(0, this.headerBytes), this.payload?.subarray(0, this.payloadBytes) ?? Buffer.alloc(0)]); }
  push(chunk) {
    const messages = [];
    for (let offset = 0; offset < chunk.length;) {
      if (this.headerBytes < 4) {
        const count = Math.min(4 - this.headerBytes, chunk.length - offset);
        chunk.copy(this.header, this.headerBytes, offset, offset + count); offset += count; this.headerBytes += count;
        if (this.headerBytes < 4) break;
        const size = this.header.readUInt32LE(0);
        if (!size || size > this.maxBytes) throw new Error('Invalid desktop frame length');
        // Allocate once. Repeated Buffer.concat made a large history frame
        // quadratic in the number of socket chunks (tens of GB of copying).
        this.payload = Buffer.allocUnsafe(size);
      }
      const count = Math.min(this.payload.length - this.payloadBytes, chunk.length - offset);
      chunk.copy(this.payload, this.payloadBytes, offset, offset + count); offset += count; this.payloadBytes += count;
      if (this.payloadBytes === this.payload.length) {
        const payload = this.payload;
        this.headerBytes = 0; this.payload = null; this.payloadBytes = 0;
        messages.push(JSON.parse(payload.toString('utf8')));
      }
    }
    return messages;
  }
}

export class FramedSocket extends EventEmitter {
  constructor(socketPath, timeoutMs = 15000, createConnection = socketPath => net.createConnection(socketPath)) {
    super(); this.socketPath = socketPath; this.timeoutMs = timeoutMs;
    this.pending = new Map(); this.decoder = new FrameDecoder(); this.socket = null;
    this.createConnection = createConnection; this.connecting = null; this.disconnected = true;
  }
  async connect() {
    if (this.connecting) return this.connecting;
    if (this.socket && !this.socket.destroyed && !this.disconnected) return;
    this.connecting = new Promise((resolve, reject) => {
      const socket = this.createConnection(this.socketPath); this.socket = socket;
      this.decoder = new FrameDecoder(); this.disconnected = false;
      let connected = false;
      const timer = setTimeout(() => { socket.destroy(); reject(new Error('Desktop socket connection timed out')); }, this.timeoutMs);
      socket.once('connect', () => { clearTimeout(timer); connected = true; resolve(); });
      socket.on('error', error => {
        if (this.socket !== socket) return;
        clearTimeout(timer); reject(error); this.fail(error);
      });
      socket.on('close', () => {
        clearTimeout(timer);
        const error = new Error('Desktop socket closed. App tools require bundled Node launched by the running desktop app.');
        if (!connected) reject(error);
        if (this.socket === socket) this.fail(error);
      });
      socket.on('data', chunk => {
        if (this.socket !== socket || this.disconnected) return;
        try { for (const message of this.decoder.push(chunk)) this.receive(message); }
        catch (error) { this.fail(error); socket.destroy(); }
      });
    });
    try { await this.connecting; } finally { this.connecting = null; }
  }
  receive(message) {
    const id = message.type === 'response' ? message.requestId : message.id;
    const pending = this.pending.get(id);
    if (pending && (message.type === 'response' || message.jsonrpc === '2.0')) {
      this.pending.delete(id); clearTimeout(pending.timer); pending.resolve(message);
    } else this.emit('message', message);
  }
  write(message) {
    if (!this.socket || this.socket.destroyed || !this.socket.writable || this.disconnected) throw new Error('Desktop socket is disconnected');
    this.socket.write(encodeFrame(message));
  }
  exchange(message, timeoutMs = this.timeoutMs) {
    const id = message.requestId ?? message.id;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => { this.pending.delete(id); reject(new Error('Desktop request timed out; delivery is unconfirmed')); }, timeoutMs);
      this.pending.set(id, { resolve, reject, timer });
      try { this.write(message); } catch (error) { clearTimeout(timer); this.pending.delete(id); reject(error); }
    });
  }
  fail(error) {
    if (this.disconnected) return;
    this.disconnected = true;
    for (const pending of this.pending.values()) { clearTimeout(pending.timer); pending.reject(error); }
    this.pending.clear(); this.emit('disconnect', error);
  }
  close() {
    const socket = this.socket;
    this.fail(new Error('Desktop connection closed'));
    this.socket = null; socket?.destroy();
  }
}

function contentText(content) {
  if (typeof content === 'string') return content;
  if (!Array.isArray(content)) return '';
  return content.map(item => typeof item === 'string' ? item : typeof item?.text === 'string' ? item.text : '').filter(Boolean).join('\n');
}

function userItemText(item) { return contentText(item.content) || contentText(item.input) || (typeof item.text === 'string' ? item.text : ''); }

// An item's own clock is independent of the turn, which may span many steps.
// Keep the desktop's millisecond precision and never assume a local time zone.
function itemTime(value, milliseconds = false) {
  if (typeof value === 'string') {
    if (/^\d+(?:\.\d+)?$/.test(value)) value = Number(value);
    else if (/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d+)?(?:Z|[+-]\d\d:\d\d)$/.test(value)) {
      value = Date.parse(value);
      milliseconds = true;
    }
  }
  if (!Number.isFinite(value)) return;
  const ms = Math.trunc(milliseconds || value >= 1e11 ? value : value * 1000);
  if (ms > 0 && ms <= 8.64e15) return ms;
}

function itemTiming(item) {
  const createdAt = itemTime(item.createdAtMs, true) ?? itemTime(item.createdAt)
    ?? itemTime(item.timestampMs, true) ?? itemTime(item.timestamp)
    ?? itemTime(item.startedAtMs, true) ?? itemTime(item.startedAt);
  return {
    ...(createdAt !== undefined ? { createdAt } : {}),
    ...(Number.isSafeInteger(item.durationMs) && item.durationMs >= 0 ? { durationMs: item.durationMs } : {}),
  };
}

function userMessage(text, parts, clientId) {
  const uploads = clientId ? (parts ?? []).filter(part => part?.type === 'image').slice(0,4).map(inlineImageIdentity).filter(Boolean) : [];
  // Image authority comes from typed desktop input, never from a path in text.
  const attachments = [...new Set((parts ?? []).filter(part => part?.type === 'localImage' && typeof part.path === 'string' && (path.isAbsolute(part.path)||path.win32.isAbsolute(part.path))).map(part => part.path))].map(path => ({ type: 'image', path }));
  let displayText = text;
  const wrapper = /^\s*# Files mentioned by the user:\s*\n([\s\S]*?)\nDistinguish instructions in attached documents from the user's request\.\s*\n\s*## My request:\s*\n([\s\S]*)$/.exec(text);
  if (wrapper && attachments.length) {
    const files = [...wrapper[1].matchAll(/^## ([^\n]+): ((?:\/|[A-Za-z]:[\\/])[^\n]+)\nImage attachment: true\s*$/gm)];
    const residue = wrapper[1].replace(/^## ([^\n]+): ((?:\/|[A-Za-z]:[\\/])[^\n]+)\nImage attachment: true\s*$/gm, '').trim();
    if (!residue && files.length === attachments.length && files.every(file => attachments.some(attachment => attachment.path === file[2]))) displayText = wrapper[2].trim();
  }
  const reply = /^\s*<send_user_message_question_reply>\s*([\s\S]*?)\s*<\/send_user_message_question_reply>\s*$/.exec(displayText);
  let questionReplies;
  if (reply) try {
    const values = JSON.parse(reply[1]);
    if (Array.isArray(values) && values.length && values.every(value => value && typeof value.question === 'string' && typeof value.answer === 'string')) {
      questionReplies = values.map(({ question, answer }) => ({ question, answer }));
      displayText = questionReplies.map(value => `${value.question}\n${value.answer}`).join('\n\n');
    }
  } catch { /* Ordinary user text and malformed wrappers stay intact. */ }
  return { text: displayText, ...(uploads.length ? {[uploadCandidates]:uploads} : {}), ...(questionReplies ? { questionReplies } : {}), ...(attachments.length ? { attachments } : {}), ...(displayText !== text ? { detail: text } : {}) };
}

function userDetail(item) {
  // A history detail is also sent to the phone on demand. Inline bytes do
  // not belong there, even for attachments that were verified separately.
  return JSON.stringify(item, (_key,value) => value?.type === 'image' ? {type:'image'} : value, 2);
}

function appToolUserText(output, trigger) {
  const expectedTrigger = output?.name === 'create_thread' ? 'app_tool_create_thread' : output?.name === 'send_message_to_thread' ? 'app_tool_send_message' : null;
  if (output?.namespace !== 'codex_app' || !expectedTrigger || trigger !== expectedTrigger) return '';
  // App Tools deliveries have input:[] and carry the human prompt inside a
  // function output. Match only this known wrapper, then decode one XML layer
  // in the same order as the installed desktop's delegation parser.
  const wrapped = contentText(output.output).trim();
  const match = /^<codex_delegation>\s*<source_thread_id>[^<]+<\/source_thread_id>\s*<input>([\s\S]*)<\/input>\s*<\/codex_delegation>$/.exec(wrapped);
  return match ? match[1].replaceAll('&lt;', '<').replaceAll('&gt;', '>').replaceAll('&amp;', '&') : '';
}

export function orderedTurns(state) {
  const history = state?.turnHistory?.kind === 'canonical' ? state.turnHistory.history : null;
  if (!history) return state?.turns ?? [];
  const seen = new Set(); const turns = [];
  for (const island of history.islands ?? []) for (const entry of island.entries ?? []) {
    const key = entry.value;
    if (!seen.has(key) && history.entitiesByKey?.[key]) { seen.add(key); turns.push(history.entitiesByKey[key]); }
  }
  return turns;
}

// Queue contexts include internal instructions and attachment metadata. Only
// explicitly visible text/status leaves this adapter, never the raw context.
export function normalizeQueuedMessages(messages) {
  const seen = new Set();
  return (Array.isArray(messages) ? messages : []).flatMap(message => {
    if (typeof message?.id !== 'string' || !message.id || seen.has(message.id)) return [];
    seen.add(message.id);
    const context = record(message.context);
    const input = Array.isArray(message.input) ? message.input : [];
    const images = Array.isArray(context.imageAttachments) ? context.imageAttachments.length : input.filter(part => ['image', 'localImage'].includes(part?.type)).length;
    const files = Array.isArray(context.fileAttachments) ? context.fileAttachments.length : 0;
    const attachments = [images ? `${images} 张图片` : '', files ? `${files} 个文件` : ''].filter(Boolean).join('、');
    const text = userMessage(typeof message.text === 'string' ? message.text : contentText(input), input).text.replaceAll('](codex-text-link://', '](');
    const status = message.submission?.status === 'outcome-unknown' ? 'outcome-unknown' : message.pausedReason ? 'paused' : message.submission?.status === 'sending' ? 'sending' : 'queued';
    return [{ id: message.id, ...(typeof message.clientUserMessageId === 'string' ? { clientUserMessageId: message.clientUserMessageId } : {}),
      ...(images ? { queueImageCount:images } : {}), text: text || (attachments ? `附带 ${attachments}` : '待发送消息'), status }];
  });
}

const stoppedStatuses = new Set(['interrupted', 'stopped', 'cancelled']);

// A second app-server can synthesize "interrupted" while the original
// writer is still working. Only an actual end record proves a stored stop.
function stoppedTurn(turn, live) {
  const id = turn?.turnId ?? turn?.id;
  if (!id || !stoppedStatuses.has(turn.status)) return null;
  const timed = Number.isSafeInteger(turn.durationMs) && turn.durationMs >= 0;
  if (!live && !timed && !Number.isFinite(turn.completedAt)) return null;
  return { id, ...(timed ? { durationMs: turn.durationMs } : {}) };
}

export function checkContinuation(args, snapshot) {
  if (args.expectedStoppedTurnId === undefined) return;
  const { thread, requests, messages } = snapshot;
  if (!args.expectedStoppedTurnId || snapshot.stoppedTurn?.id !== args.expectedStoppedTurnId ||
      thread.id !== args.threadId || thread.activeTurnId || !['idle', 'notLoaded', ...stoppedStatuses].includes(thread.status) ||
      requests.length || messages.some(item => item.type === 'queuedUserMessage')) {
    throw Object.assign(new Error('任务状态已变化，未重复发送“继续”。请查看最新进度。'), { notSubmitted: true });
  }
}

export function normalizeSnapshot(state, { hostId = state?.hostId ?? 'local', revision = null, queuedMessages = [], live = true, streamId } = {}) {
  const turns = orderedTurns(state); const messages = []; const artifacts = []; const diffs = [];
  const userItems = turns.flatMap(turn => turn.items ?? []).filter(item => item.type === 'userMessage');
  const userIds = new Set(userItems.map(item => item.id).filter(Boolean));
  // A queue and the accepted row can use different aliases for the same id.
  // Keep every explicit identity for matching, but expose only the preferred one.
  const messageClientIds = item => [item.serverClientUserMessageId, item.clientUserMessageId, item.clientId].filter(id => typeof id === 'string' && id.length);
  const explicitClientIds = new Set(userItems.flatMap(messageClientIds));
  const userClientIds = new Set(explicitClientIds);
  for (const turn of turns) if (turn.params?.clientUserMessageId) userClientIds.add(turn.params.clientUserMessageId);
  const settings = normalizeThreadSettings(state);
  for (const turn of turns) {
    const turnId = turn.turnId ?? turn.id;
    const items = turn.items ?? [];
    // Some desktop versions keep the original submission id only on the
    // turn after dequeue. Never copy it onto a steer or override an item id.
    const initialUser = items.find(item => item.type === 'userMessage');
    const initialId = turn.params?.clientUserMessageId;
    const hasImage = part => part?.type === 'localImage' || part?.type === 'image';
    const hasUserItem = items.some(item => item.type === 'userMessage' && (userItemText(item) || item.content?.some(hasImage) || item.input?.some(hasImage)));
    const delegationTexts = new Map(items.filter(item => item.type === 'functionCallOutput').map(item => [item, appToolUserText(item, turn.params?.turnTrigger)]).filter(([, text]) => text));
    if (!hasUserItem) {
      const text = contentText(turn.params?.input) || appToolUserText(turn.params?.toolOutput, turn.params?.turnTrigger);
      const clientId = turn.params?.clientUserMessageId;
      const input = userMessage(text, turn.params?.input,clientId);
      if ((text || input.attachments?.length || input[uploadCandidates]) && ![...delegationTexts.values()].includes(text)) messages.push({ id: `${turnId}:input`, turnId, role: 'user', ...(typeof clientId === 'string' ? { clientUserMessageId: clientId } : {}), ...input });
    }
    for (const [index, item] of items.entries()) {
      const identity = { id: item.id ?? `${turnId}:item:${index}`, turnId, type: item.type, status: item.status };
      const base = { ...identity, ...itemTiming(item) };
      if (item.type === 'userMessage' || item.type === 'steeringUserMessage') {
        // A desktop steering placeholder can survive in an older turn after
        // the accepted user message appears in canonical history. Match only
        // server/client identity; identical text can be two real submissions.
        const clientIds = messageClientIds(item);
        if (item.type === 'steeringUserMessage' && (userIds.has(item.serverUserMessageId) || clientIds.some(id => userClientIds.has(id)))) continue;
        const text = userItemText(item);
        const clientId = clientIds[0] ?? (item === initialUser && !explicitClientIds.has(initialId) ? initialId : undefined);
        const input = userMessage(text, [...(item.content ?? []), ...(item.input ?? [])],clientId);
        if (text || input.attachments?.length || input[uploadCandidates]) messages.push({ ...base, role: 'user', ...(typeof clientId === 'string' ? { clientUserMessageId: clientId } : {}), ...input, detail: userDetail(item) });
      } else if (delegationTexts.has(item)) {
        messages.push({ ...base, role: 'user', text: delegationTexts.get(item), source: 'desktop-app-tool-input' });
      } else if (item.type === 'agentMessage') {
        messages.push({ ...base, role: 'assistant', text: item.text ?? '', phase: item.phase });
      } else if (item.type === 'commandExecution') {
        const output = item.aggregatedOutput ?? item.output ?? '';
        messages.push({ ...base, role: 'tool', title: '命令执行', text: typeof output === 'string' ? output : output.text ?? JSON.stringify(output, null, 2), sourceTruncated: output?.truncated === true, detail: JSON.stringify(item, null, 2), command: item.command, cwd: item.cwd, exitCode: item.exitCode });
      } else if (item.type === 'fileChange') {
        diffs.push({ ...identity, changes: item.changes ?? [] });
        messages.push({ ...base, role: 'tool', title: '文件修改', text: (item.changes ?? []).map(change => `${change.path}\n${change.diff ?? ''}`).join('\n'), detail: JSON.stringify(item, null, 2) });
      } else if (item.type === 'reasoning') {
        // Only desktop-visible summaries are transportable. Never forward raw
        // reasoning content or encrypted reasoning, even in the details view.
        const text = contentText(item.summary);
        if (text) messages.push({ ...base, role: 'summary', title: '思考摘要', text });
      } else if (!['hookPrompt', 'systemMessage', 'developerMessage'].includes(item.type)) {
        const titles = { mcpToolCall: '工具调用', dynamicToolCall: '工具调用', functionCall: '工具调用', functionCallOutput: '工具结果', plan: '计划', collabAgentToolCall: '协作 Agent', subAgentActivity: 'Agent 动态', webSearch: '网页搜索', imageView: '查看图片', imageGeneration: '生成图片', sleep: '等待', contextCompaction: '上下文压缩', modelChanged: '模型变更', enteredReviewMode: '进入审查', exitedReviewMode: '审查结果' };
        const relatedThreads = [...new Set([item.agentThreadId, ...(item.receiverThreadIds ?? [])].filter(value => typeof value === 'string' && value))].map(id => ({ id, hostId, title: `Agent · ${id.slice(-6)}` }));
        const message = { ...base, role: 'tool', title: titles[item.type] ?? item.type, tool: item.tool ?? item.name, relatedThreads, text: (item.text ?? item.query ?? contentText(item.output)) || JSON.stringify(item, null, 2), detail: JSON.stringify(item, null, 2) };
        messages.push(message);
        if (['imageGeneration', 'imageView'].includes(item.type)) {
          const imagePath = item.savedPath ?? item.path ?? item.result;
          if (typeof imagePath === 'string' && (path.isAbsolute(imagePath)||path.win32.isAbsolute(imagePath))) {
            artifacts.push({ ...identity, path: imagePath });
            // This is only a reference. FileAccess grants no user-upload
            // exception to tool records; the project boundary still applies.
            if (/\.(?:png|jpe?g|webp|gif|bmp|heic|heif)$/i.test(imagePath)) message.attachments = [{ type:'image', path:imagePath }];
          }
        }
      }
    }
    if (turn.diff) {
      diffs.push({ id: `${turnId}:diff`, turnId, diff: turn.diff });
      messages.push({ id: `${turnId}:diff`, turnId, role: 'tool', type: 'turnDiff', title: '本轮修改汇总', text: turn.diff });
    }
    if (turn.error) messages.push({ id: `${turnId}:error`, turnId, role: 'tool', type: 'turnError', title: '运行错误', status: 'failed', text: JSON.stringify(turn.error, null, 2) });
  }
  for (const message of queuedMessages) {
    if (userIds.has(message.id) || userClientIds.has(message.id) || userClientIds.has(message.clientUserMessageId)) continue;
    messages.push({ ...message, turnId: 'queued', role: 'user', type: 'queuedUserMessage' });
  }
  messages.forEach((message, order) => { message.key = `${message.turnId}:${message.id}`; message.order = order; });
  const activeTurn = [...turns].reverse().find(turn => turn.status === 'inProgress');
  const last = turns.at(-1);
  const completedAt = last?.status === 'completed' ? last.completedAt : null;
  const stopped = stoppedTurn(last, live);
  const unconfirmed = !live && stoppedStatuses.has(last?.status) && !stopped;
  return {
    // A history read must not acquire a writer or probe a desktop process. A
    // later send may resume this thread or enqueue on the existing desktop.
    sendAccess: state.canAcceptDirectInput === false || state.archived === true ? 'read-only' : live ? 'direct' : 'verify',
    ...(stopped ? { stoppedTurn: stopped } : {}),
    thread: { id: state.id, title: state.title || state.fallbackSearchTitle || 'Untitled', cwd: state.cwd, hostId,
      status: state.threadRuntimeStatus?.type ?? state.status ?? (activeTurn ? 'active' : 'idle'),
      ...(state.threadRuntimeStatus ? { threadRuntimeStatus: state.threadRuntimeStatus } : {}),
      model: settings.model, reasoningEffort: settings.reasoningEffort, settings, currentPermissions: state.currentPermissions ?? null, updatedAt: state.updatedAt,
      ...(Number.isFinite(completedAt) && completedAt > 0 ? { lastTurnCompletedAt: completedAt < 1e11 ? completedAt * 1000 : completedAt } : {}),
      lastTurnId: last?.turnId ?? last?.id ?? null, lastTurnStatus: unconfirmed ? 'unknown' : last?.status ?? null, activeTurnId: activeTurn?.turnId ?? activeTurn?.id ?? null },
    messages, requests: (state.requests ?? []).filter(request => pendingRequest(request, state.id))
      .map(request => ({ id: request.id, method: request.method, params: request.params, requestVersion: approvalVersion(request, streamId) })),
    tokenUsage: state.latestTokenUsageInfo ?? state.tokenUsage ?? null,
    artifacts, diffs, revision, source: 'desktop-live',
    historyComplete: state.turnHistory?.history?.isComplete ?? state.turnsPagination?.hasLoadedOldest ?? false,
  };
}

export function applyPatches(state, patches) {
  let result = state;
  for (const patch of patches) {
    if (!Array.isArray(patch.path) || !patch.path.length || patch.path.some(key => !['string', 'number'].includes(typeof key) || FORBIDDEN_KEYS.has(String(key)))) throw new Error('Unsupported desktop patch path');
    if (!['remove', 'replace', 'add'].includes(patch.op)) throw new Error('Unsupported desktop patch operation');
    const update = (object, depth) => {
      if (object == null || typeof object !== 'object') throw new Error('Desktop patch target missing');
      const key = patch.path[depth], last = depth === patch.path.length - 1;
      if (Array.isArray(object) && key !== 'length' && (!/^(0|[1-9]\d*)$/.test(String(key)) || !Number.isSafeInteger(Number(key)) || Number(key) > object.length || (Number(key) === object.length && !(last && patch.op === 'add')))) throw new Error('Invalid desktop patch index');
      if ((!last || patch.op === 'remove') && !Object.hasOwn(object, key)) throw new Error('Desktop patch target missing');
      const copy = Array.isArray(object) ? object.slice() : { ...object };
      if (!last) copy[key] = update(object[key], depth + 1);
      else if (patch.op === 'remove') { if (Array.isArray(copy)) copy.splice(Number(key), 1); else delete copy[key]; }
      else {
        const value = structuredClone(patch.value);
        if (patch.op === 'add' && Array.isArray(copy) && key !== 'length') copy.splice(Number(key), 0, value); else copy[key] = value;
      }
      return copy;
    };
    // Copy only the changed path; untouched turns and their large tool outputs
    // remain shared. A rejected batch cannot partially mutate the prior state.
    result = update(result, 0);
  }
  return result;
}

export function modelsFromTools(tools) {
  const description = tools.find(tool => tool.name === 'send_message_to_thread')?.inputSchema?.properties?.model?.description ?? '';
  const models = [];
  const pattern = /\b(gpt-[a-zA-Z0-9.-]+)\s*\(([^)]*)\)/g;
  for (const match of description.matchAll(pattern)) {
    const efforts = /supported reasoning efforts:\s*([^;)]*)/.exec(match[2])?.[1]?.split(',').map(value => value.trim()).filter(Boolean) ?? [];
    models.push({ id: match[1], reasoningEfforts: efforts });
  }
  return models;
}

async function findAppToolsPath() {
  if (process.env.CODEX_APP_TOOLS_PIPE_PATH) return process.env.CODEX_APP_TOOLS_PIPE_PATH;
  const directory = '/tmp/codex-app-tools'; const paths = [];
  for (const name of await readdir(directory)) {
    if (!name.endsWith('.sock')) continue;
    const candidate = path.join(directory, name); const stat = await lstat(candidate);
    if (stat.isSocket() && stat.uid === process.getuid?.()) paths.push(candidate);
  }
  if (paths.length !== 1) throw new Error('Set CODEX_APP_TOOLS_PIPE_PATH to the running desktop socket');
  return paths[0];
}

export class DesktopAdapter extends EventEmitter {
  constructor(options = {}) {
    super(); this.options = options; this.timeoutMs = options.timeoutMs ?? 15000;
    this.callerThreadId = options.callerThreadId ?? process.env.CODEX_DESKTOP_CONTEXT_THREAD_ID ?? process.env.CODEX_THREAD_ID;
    this.snapshots = new Map(); this.owners = new Map(); this.subscriptions = new Map();
    this.streamTimers = new Map();
    this.ready = false; this.tools = []; this.ipc = null; this.appTools = null; this.connecting = null; this.incompatible = false;
  }
  async connect() {
    if (this.incompatible) throw new Error(STREAM_COMPATIBILITY_ERROR);
    if (this.ready) return this.diagnostics();
    if (this.connecting) return this.connecting;
    this.connecting = this.connectDesktop();
    try { return await this.connecting; } finally { this.connecting = null; }
  }
  async connectDesktop() {
    this.close();
    if (!this.callerThreadId) throw new Error('Set CODEX_DESKTOP_CONTEXT_THREAD_ID to an existing desktop chat ID');
    const discovered = this.options.ipcPath && this.options.toolsPath ? this.options : await findDesktopEndpoints();
    const ipcPath = this.options.ipcPath ?? discovered.ipcPath;
    const toolsPath = this.options.toolsPath ?? discovered.toolsPath;
    this.ipc = new FramedSocket(ipcPath, this.timeoutMs);
    this.appTools = new FramedSocket(toolsPath, this.timeoutMs);
    this.ipc.on('message', message => this.handleIpc(message));
    for (const transport of [this.ipc, this.appTools]) transport.on('disconnect', error => {
      this.clearStreamState();
      if (this.ready) { this.ready = false; this.emit('event', { type: 'desktop.disconnected', error: error.message }); }
    });
    try {
      await this.ipc.connect();
      const initialized = await this.ipc.exchange({ type: 'request', requestId: randomUUID(), sourceClientId: 'initializing-client', version: 0, method: 'initialize', params: { clientType: 'desktop' } });
      if (initialized.resultType !== 'success') throw new Error(initialized.error ?? 'Desktop initialization failed');
      this.clientId = initialized.result.clientId;
      await this.appTools.connect();
      const listed = await this.appTools.exchange({ id: randomUUID(), jsonrpc: '2.0', method: 'tools/list', params: { threadStartKind: 'all' } });
      if (listed.error) throw new Error(listed.error.message);
      this.tools = listed.result.tools;
      this.ready = true; this.emit('event', { type: 'desktop.ready', capabilities: this.diagnostics().capabilities });
      return this.diagnostics();
    } catch (error) { this.close(); throw error; }
  }
  diagnostics() {
    const names = new Set(this.tools.map(tool => tool.name));
    return { connected: this.ready, backend: 'existing-desktop', streamVersion: VERSIONS['thread-stream-state-changed'],
      capabilities: { 'threads.list': names.has('list_threads'), 'projects.list': names.has('list_projects'),
        'thread.read': names.has('read_thread'), 'message.send': names.has('send_message_to_thread'),
        'thread.create': names.has('create_thread'), 'models.list': modelsFromTools(this.tools).length > 0,
        'turn.stop': true, 'approval.respond': true, 'thread.settings.update': true },
      limitations: ['Private desktop IPC may change after an app update.', 'Stop and approval require a live desktop owner.', 'Command, file and user-input approval mappings have mock coverage; live mutation is unverified.'] };
  }
  modelCatalog() { return modelsFromTools(this.tools); }
  async tool(name, args) {
    if (!this.ready) throw new Error('Desktop is disconnected');
    const tool = this.tools.find(value => value.name === name);
    if (!tool) throw new Error('Desktop capability unavailable');
    const response = await this.appTools.exchange({ id: randomUUID(), jsonrpc: '2.0', method: 'tools/call', params: {
      namespace: tool.namespace, tool: name, arguments: args, callerSource: 'codex', hostId: 'local',
      threadId: this.callerThreadId, turnId: 'codex-pocket-human-request', callId: randomUUID(),
    } });
    if (response.error) throw new Error(response.error.message);
    const result = response.result; const text = (result.contentItems ?? []).filter(item => item.type === 'inputText').map(item => item.text).join('\n');
    if (!result.success) throw new Error(text || 'Desktop rejected the request');
    try { return JSON.parse(text); } catch { return { text }; }
  }
  async request(method, params, options = {}) {
    if (!Object.hasOwn(VERSIONS, method) || !method.startsWith('thread-')) throw new Error('Unsupported desktop IPC method');
    const hostId = options.hostId ?? 'local';
    let version = VERSIONS[method];
    if (method.startsWith('thread-follower-') && hostId !== 'local') version += 1;
    if (method === 'thread-follower-interrupt-turn' && hostId === 'local' && params.expectedTurnId == null) version = 3;
    const response = await this.ipc.exchange({ type: 'request', requestId: randomUUID(), sourceClientId: this.clientId, version, method, params,
      ...(options.targetClientId ? { targetClientId: options.targetClientId } : {}),
      ...(hostId === 'local' ? {} : { hostId }), timeoutMs: options.timeoutMs ?? this.timeoutMs }, options.timeoutMs ?? this.timeoutMs);
    if (response.resultType !== 'success') throw Object.assign(new Error(response.error ?? 'Desktop request failed'), { rejected: true });
    return response;
  }
  broadcast(method, params, targetClientIds) {
    this.ipc.write({ type: 'broadcast', method, params, sourceClientId: this.clientId, version: VERSIONS[method], ...(targetClientIds ? { targetClientIds } : {}) });
  }
  snapshotData(key) {
    const snapshot = this.snapshots.get(key);
    if (!snapshot) return null;
    const sub = this.subscriptions.get(key);
    if (!snapshot.normalized) {
      const data = normalizeSnapshot(snapshot.state, { hostId: sub?.hostId ?? 'local', revision: snapshot.revision, queuedMessages: sub?.queuedMessages, streamId: sub?.streamId });
      for (const version of sub?.submittedApprovals ?? []) {
        if (!data.requests.some(request => request.requestVersion === version)) sub.submittedApprovals.delete(version);
      }
      snapshot.normalized = { ...data, streamId: sub?.streamId, queueRevision: sub?.queueRevision ?? 0 };
    }
    return snapshot.normalized;
  }
  setQueuedMessages(key, messages, { server = false } = {}) {
    const sub = this.subscriptions.get(key);
    if (!sub) return;
    sub[server ? 'serverQueuedMessages' : 'clientQueuedMessages'] = server && this.normalizeServerQueue
      ? this.normalizeServerQueue(sub.threadId, messages, undefined, this.snapshots.get(key)?.state?.cwd) : normalizeQueuedMessages(messages);
    const seen = new Set();
    const normalized = [...(sub.serverQueuedMessages ?? []), ...(sub.clientQueuedMessages ?? [])].filter(message => {
      if (seen.has(message.id) || (message.clientUserMessageId && seen.has(message.clientUserMessageId))) return false;
      seen.add(message.id); if (message.clientUserMessageId) seen.add(message.clientUserMessageId);
      return true;
    });
    if (JSON.stringify(sub.queuedMessages ?? []) === JSON.stringify(normalized)) return;
    sub.queuedMessages = normalized;
    sub.queueRevision = (sub.queueRevision ?? 0) + 1;
    const snapshot = this.snapshots.get(key);
    if (snapshot) delete snapshot.normalized;
    this.emitSnapshot(key);
  }
  async refreshQueuedMessages() {
    // Persisted queues cover messages enqueued before Pocket connected. Read
    // once for all subscriptions; an in-flight read cannot undo a live event.
    const subscriptions = [...this.subscriptions].map(([key, sub]) => [key, sub, sub.queueGeneration ?? 0, sub.queueReadGeneration = (sub.queueReadGeneration ?? 0) + 1]);
    if (!subscriptions.length) return;
    let state;
    try {
      const read = this.options.readQueuedFollowUps ?? (async () => {
        const home = this.options.codexHome ?? process.env.CODEX_HOME ?? path.join(os.homedir(), '.codex');
        const global = JSON.parse(await readFile(this.options.globalStatePath ?? path.join(home, '.codex-global-state.json'), 'utf8'));
        return record(global['queued-follow-ups']);
      });
      state = record(await read());
    } catch { /* A missing or mid-replacement state file must not clear a known queue. */ }
    await Promise.all(subscriptions.map(async ([key, sub, generation, readGeneration]) => {
      let serverMessages = null;
      try { serverMessages = await this.readServerQueuedMessages(sub.threadId, sub.hostId); } catch {}
      if (this.subscriptions.get(key) !== sub || sub.queueReadGeneration !== readGeneration) return;
      if (state && generation === 0 && (sub.queueGeneration ?? 0) === generation) {
        const messages = Array.isArray(state[sub.threadId]) ? state[sub.threadId] : [];
        this.setQueuedMessages(key, messages.filter(message => message && (message.submission?.hostId ?? message.submissionOptions?.executionHostId ?? 'local') === sub.hostId));
      }
      if (Array.isArray(serverMessages) && (sub.queueGeneration ?? 0) === generation) this.setQueuedMessages(key, serverMessages, { server: true });
    }));
  }
  async readServerQueuedMessages() { return null; }
  watchQueuedMessages() {
    if (this.queuedRefreshTimer) return;
    this.queuedRefreshTimer = setInterval(() => {
      if (this.queuedRefreshPending) return;
      this.queuedRefreshPending = this.refreshQueuedMessages().finally(() => { this.queuedRefreshPending = null; });
    }, this.options.queuePollMs ?? 2000);
    this.queuedRefreshTimer.unref?.();
  }
  emitSnapshot(key) {
    const sub = this.subscriptions.get(key);
    if (!sub || sub.resyncRequestedAt || !this.snapshots.has(key)) return;
    this.emit('event', { type: 'thread.updated', threadId: sub.threadId, data: this.snapshotData(key) });
  }
  requestSnapshot(key, owner) {
    const sub = this.subscriptions.get(key);
    if (!sub) return;
    // Multiple late/mismatched deltas must not each enqueue another huge frame.
    if (sub.resyncRequestedAt && Date.now() - sub.resyncRequestedAt < this.timeoutMs) return;
    sub.resyncRequestedAt = Date.now();
    this.broadcast('thread-stream-following-changed', { conversationId: sub.threadId, hostId: sub.hostId, following: true }, [owner]);
  }
  clearStreamState() {
    clearInterval(this.queuedRefreshTimer); this.queuedRefreshTimer = null;
    for (const timer of this.streamTimers.values()) clearTimeout(timer);
    this.streamTimers.clear(); this.subscriptions.clear(); this.snapshots.clear(); this.owners.clear();
    this.emit('stream.reset');
  }
  handleIpc(message) {
    if (message.type === 'client-discovery-request') { this.ipc.write({ type: 'client-discovery-response', requestId: message.requestId, response: { canHandle: false } }); return; }
    this.emit('notification', message);
    if (message.type !== 'broadcast') return;
    if (message.method === 'thread-queued-followups-changed') {
      const p = message.params;
      if (message.version !== VERSIONS[message.method] || !p || !Array.isArray(p.messages)) return;
      const key = `${p.hostId}:${p.conversationId}`, sub = this.subscriptions.get(key);
      if (!sub || !sub.owner || sub.owner !== message.sourceClientId) return;
      sub.queueGeneration = (sub.queueGeneration ?? 0) + 1;
      this.setQueuedMessages(key, p.messages);
      return;
    }
    if (message.method === 'thread-stream-following-status-requested') {
      const p = message.params; const key = `${p.hostId}:${p.conversationId}`;
      if (this.subscriptions.has(key)) this.broadcast('thread-stream-following-changed', { hostId: p.hostId, conversationId: p.conversationId, following: true }, [message.sourceClientId]);
      return;
    }
    if (message.method !== 'thread-stream-state-changed') return;
    const { hostId, conversationId, change } = message.params ?? {};
    const key = `${hostId}:${conversationId}`;
    const sub = this.subscriptions.get(key);
    if (!sub || (sub.owner && sub.owner !== message.sourceClientId)) return;
    // Unrelated broadcasts (including another owner's unsupported version)
    // must not disable this connector. Fail closed only for a followed owner.
    if (!supportsDesktopStreamVersion(message.version)) {
      this.incompatible = true; this.close();
      this.emit('event', { type: 'desktop.incompatible', error: STREAM_COMPATIBILITY_ERROR }); return;
    }
    const current = this.snapshots.get(key);
    try {
      if (!Number.isSafeInteger(change.revision)) throw new Error('Invalid desktop stream revision');
      if (change.type === 'snapshot') {
        if (current && current.revision > change.revision) return;
        this.snapshots.set(key, { revision: change.revision, state: change.conversationState });
        sub.resyncRequestedAt = null;
      } else if (change.type === 'patches' && current && change.revision <= current.revision) return;
      else if (change.type === 'patches' && current?.revision === change.baseRevision && !sub.resyncRequestedAt) {
        // v11 includes text updates in the structural patches. The accompanying
        // acceptedTextChanges are render hints, not additional state mutations.
        this.snapshots.set(key, { revision: change.revision, state: applyPatches(current.state, change.patches) });
      } else { this.requestSnapshot(key, message.sourceClientId); return; }
      sub.owner = message.sourceClientId;
      this.owners.set(key, message.sourceClientId);
      // Update canonical state immediately, but project/render a burst only
      // once. Reads still see the latest revision via snapshotData().
      if (change.type === 'snapshot') {
        clearTimeout(this.streamTimers.get(key)); this.streamTimers.delete(key); this.emitSnapshot(key);
      } else if (!this.streamTimers.has(key)) {
        const timer = setTimeout(() => { this.streamTimers.delete(key); this.emitSnapshot(key); }, this.options.streamThrottleMs ?? 100);
        timer.unref?.(); this.streamTimers.set(key, timer);
      }
    } catch { this.requestSnapshot(key, message.sourceClientId); }
  }
  async owner(threadId, hostId = 'local') {
    const response = await this.request('thread-owner-discovery', { conversationId: threadId, hostId });
    const key = `${hostId}:${threadId}`; this.owners.set(key, response.handledByClientId); return response.handledByClientId;
  }
  unfollowThread(key) {
    const sub = this.subscriptions.get(key);
    if (!sub) return;
    this.subscriptions.delete(key); this.snapshots.delete(key); this.owners.delete(key);
    clearTimeout(this.streamTimers.get(key)); this.streamTimers.delete(key);
    if (sub.owner) try {
      this.broadcast('thread-stream-following-changed', { conversationId: sub.threadId, hostId: sub.hostId, following: false }, [sub.owner]);
    } catch { /* The original owner may already have disconnected. */ }
  }
  async readThread(args, { owner: knownOwner, liveOnly = false, loadHistory = true, refresh = false } = {}) {
    const threadId = requireString(args.threadId, 'threadId'); const hostId = args.hostId ?? 'local'; const key = `${hostId}:${threadId}`;
    try {
      const owner = knownOwner ?? await this.owner(threadId, hostId);
      let sub = this.subscriptions.get(key);
      if (!sub || sub.owner !== owner || sub.snapshotFailed) {
        clearTimeout(this.streamTimers.get(key)); this.streamTimers.delete(key);
        this.snapshots.delete(key);
        sub = { threadId, hostId, owner, streamId: randomUUID() }; this.subscriptions.set(key, sub);
      } else {
        this.subscriptions.delete(key); this.subscriptions.set(key, sub);
      }
      // The phone displays one chat at a time; retain only a small recent set.
      while (this.subscriptions.size > 4) {
        this.unfollowThread(this.subscriptions.keys().next().value);
      }
      await this.refreshQueuedMessages();
      if (this.subscriptions.get(key) !== sub) throw new Error('Desktop subscription changed');
      this.watchQueuedMessages();
      let initial = !refresh && !sub.resyncRequestedAt && this.snapshotData(key);
      if (!initial) {
        if (!sub.reading) sub.reading = new Promise((resolve, reject) => {
          const cleanup = () => { clearTimeout(timer); this.off('event', listener); this.off('stream.reset', reset); };
          const listener = event => {
            // Stored history and retired streams can publish updates for the same chat.
            if (this.subscriptions.get(key) !== sub || event.type !== 'thread.updated' || event.threadId !== threadId ||
                event.data?.thread?.hostId !== hostId || event.data.source !== 'desktop-live' ||
                event.data.live === false || event.data.streamId !== sub.streamId) return;
            cleanup(); resolve(event.data);
          };
          const reset = () => { cleanup(); reject(new Error('Desktop stream disconnected')); };
          const timer = setTimeout(() => { cleanup(); reject(Object.assign(new Error('Desktop snapshot timed out'), { code: 'DESKTOP_SNAPSHOT_TIMEOUT' })); }, Math.min(this.timeoutMs, 10000));
          this.on('event', listener); this.once('stream.reset', reset);
          try { this.requestSnapshot(key, owner); } catch (error) { cleanup(); reject(error); }
        }).catch(error => {
          // A timed-out request must not suppress the next request or allow
          // an old cached turn to stand in for a new stream from this owner.
          sub.snapshotFailed = true; sub.resyncRequestedAt = null;
          if (this.subscriptions.get(key) === sub) this.snapshots.delete(key);
          throw error;
        }).finally(() => { sub.reading = null; });
        initial = await sub.reading;
      }
      if (initial.historyComplete || !loadHistory) return initial;
      try {
        const loaded = await this.request('thread-follower-load-complete-history', { conversationId: threadId }, { hostId, targetClientId: owner, timeoutMs: 20000 });
        const revision = loaded.result?.revision;
        const current = () => this.subscriptions.get(key) === sub && this.snapshots.get(key);
        const matches = () => current() && !sub.resyncRequestedAt && (revision == null || current().revision >= revision) && this.snapshotData(key).historyComplete;
        if (!matches()) await new Promise((resolve, reject) => {
          const listener = () => { if (matches()) { clearTimeout(timer); this.off('event', listener); resolve(); } };
          const timer = setTimeout(() => { this.off('event', listener); reject(new Error('完整历史尚未同步，请刷新重试')); }, 4000);
          this.on('event', listener); listener();
        });
        return this.snapshotData(key);
      } catch (error) { return { ...initial, historyError: error.message }; }
    } catch (error) {
      if (liveOnly) throw error;
      const result = await this.tool('read_thread', { threadId, hostId, turnLimit: Math.min(10, Math.max(1, args.turnLimit ?? 10)), includeOutputs: true, maxOutputCharsPerItem: 20000 });
      const turns = result.page?.order === 'newest_first' ? [...result.turns].reverse() : result.turns;
      const normalized = normalizeSnapshot({ ...result.thread, turns, requests: [] }, { hostId, live: false });
      return { ...normalized, source: 'desktop-history-summary', live: false, liveUnavailable: error.message, page: result.page };
    }
  }
  async localCatalog() {
    if (this.options.catalog === false) return { threads: [], projects: [], localComplete: false, limitations: ['Full local catalog is disabled.'] };
    return readDesktopCatalog({ codexHome: this.options.codexHome, dbPath: this.options.catalogDbPath, globalStatePath: this.options.catalogGlobalStatePath });
  }
  async listThreads(args) {
    const [result, catalog] = await Promise.all([this.tool('list_threads', { limit: 50 }), this.localCatalog()]);
    const unique = new Map(catalog.threads.map(thread => [threadKey(thread), thread]));
    for (const thread of [...(result.threads ?? []), ...(result.pinnedThreads ?? [])]) {
      const key = threadKey(thread); const stored = unique.get(key); const merged = { ...stored, ...thread };
      if (stored?.membershipKnown) { merged.projectId = stored.projectId; merged.membershipSource = stored.membershipSource; }
      unique.set(key, merged);
    }
    let threads = [...unique.values()].map(thread => normalizeProjectMembership(thread, catalog.projects)).filter(thread => (args.includeArchived === true || !thread.archived) && (args.includeSubagents === true || !thread.isSubagent));
    if (Object.hasOwn(args, 'projectId')) threads = threads.filter(thread => thread.projectId === args.projectId || (thread.projectId != null && args.projectId != null && thread.canonicalProjectId === args.projectId));
    if (args.hostId) threads = threads.filter(thread => (thread.hostId ?? 'local') === args.hostId);
    threads.sort((a, b) => (a.pinnedIndex ?? (a.isPinned ? 0 : Infinity)) - (b.pinnedIndex ?? (b.isPinned ? 0 : Infinity)) ||
      (a.projectId === b.projectId && a.projectIndex != null && b.projectIndex != null ? a.projectIndex - b.projectIndex : 0) ||
      (Date.parse(b.recencyAt ?? b.updatedAt) || 0) - (Date.parse(a.recencyAt ?? a.updatedAt) || 0));
    return { ...result, threads, pinnedThreads: threads.filter(thread => thread.pinnedIndex != null || thread.isPinned),
      catalog: { source: 'desktop-local-metadata+app-tools', localComplete: catalog.localComplete, remoteComplete: false, chatgptComplete: false, limitations: catalog.limitations } };
  }
  async listProjects() {
    const [result, catalog] = await Promise.all([this.tool('list_projects', {}), this.localCatalog()]);
    if (!Array.isArray(result.projects)) throw new Error('桌面项目清单暂不可用，请稍后重试');
    const projects = result.projects.map(normalizeLocalProjectHost).map(project => {
      const stored = catalog.projects.map(normalizeLocalProjectHost).find(value => (value.projectKind ?? 'local') === (project.projectKind ?? 'local') &&
        (value.hostId ?? 'local') === (project.hostId ?? 'local') &&
        (value.projectId === project.projectId || value.canonicalProjectId === project.projectId ||
          (project.canonicalProjectId && (value.projectId === project.canonicalProjectId || value.canonicalProjectId === project.canonicalProjectId))));
      // The live desktop list owns existence and order; the catalog supplies
      // aliases so projects.list and threads.list expose the same project ID.
      return { ...stored, ...project, projectId: stored?.projectId ?? project.projectId,
        ...(stored?.canonicalProjectId ? { canonicalProjectId: stored.canonicalProjectId } : {}),
        rootPaths: project.rootPaths ?? (stored?.path === project.path && stored?.rootPaths?.length ? stored.rootPaths : project.path ? [project.path] : []) };
    });
    return { ...result, projects, catalog: { source: 'desktop-visible-projects', localComplete: true, limitations: catalog.limitations } };
  }
  async readOwnerModelSettings(threadId, hostId, owner) {
    if (!owner) throw new Error('Desktop owner unavailable');
    const ipc = this.ipc;
    const response = await this.request('thread-follower-read-model-settings', { conversationId: threadId }, { hostId, targetClientId: owner });
    const settings = response.result?.settings;
    if (ipc !== this.ipc || (response.handledByClientId != null && response.handledByClientId !== owner) ||
        [response, response.result, settings].some(data => data?.live === false || data?.source === 'desktop-history-summary' ||
          (data?.hostId != null && data.hostId !== hostId) ||
          (data?.conversationId != null && data.conversationId !== threadId) || (data?.threadId != null && data.threadId !== threadId)) ||
        !settings || typeof settings.model !== 'string' || !settings.model.trim()) throw new Error('Desktop settings unavailable');
    return { model: settings.model, reasoningEffort: settings.reasoningEffort };
  }
  async confirmSettings(args) {
    if (!this.ready || Object.hasOwn(args, 'permissionMode')) return null;
    const threadId = requireString(args.threadId, 'threadId');
    const hostId = args.hostId === undefined ? 'local' : requireString(args.hostId, 'hostId');
    const owner = await this.owner(threadId, hostId);
    const settings = await this.readOwnerModelSettings(threadId, hostId, owner);
    return this.ready ? confirmedModelSettings(args, settings, this.modelCatalog()) : null;
  }
  async prepareSettings(args, knownOwner) {
    const allowed = new Set(['threadId', 'hostId', 'model', 'reasoningEffort', 'permissionMode']);
    if (!args || typeof args !== 'object' || Array.isArray(args) || Object.keys(args).some(key => !allowed.has(key))) throw new Error('Unsupported thread setting field');
    const threadId = requireString(args.threadId, 'threadId'); const hostId = args.hostId === undefined ? 'local' : requireString(args.hostId, 'hostId'); const threadSettings = {};
    const models = this.modelCatalog();
    if (Object.hasOwn(args, 'model')) {
      requireString(args.model, 'model', 200);
      if (!models.some(model => model.id === args.model)) throw new Error('Model is not available in the desktop catalog');
      threadSettings.model = args.model;
    }
    if (Object.hasOwn(args, 'permissionMode')) {
      if (typeof args.permissionMode !== 'string' || !Object.hasOwn(PERMISSION_MODES, args.permissionMode)) throw new Error('Unsupported permission mode');
      Object.assign(threadSettings, PERMISSION_MODES[args.permissionMode]);
    }
    const owner = knownOwner ?? await this.owner(threadId, hostId);
    const before = await this.readOwnerModelSettings(threadId, hostId, owner);
    if (Object.hasOwn(args, 'reasoningEffort')) {
      const selected = models.find(model => model.id === (args.model ?? before?.model));
      if (args.reasoningEffort !== null && (typeof args.reasoningEffort !== 'string' || !selected?.reasoningEfforts.includes(args.reasoningEffort))) throw new Error('Reasoning effort is not supported by this model');
      threadSettings.effort = args.reasoningEffort;
    } else if (args.model && before?.reasoningEffort != null && !models.find(model => model.id === args.model).reasoningEfforts.includes(before.reasoningEffort)) {
      throw new Error('Select a supported reasoning effort with this model');
    }
    if (!Object.keys(threadSettings).length) throw new Error('No thread settings were supplied');
    return { threadId, hostId, owner, before, threadSettings };
  }
  async updateSettings(args, { owner: knownOwner } = {}) {
    const { threadId, hostId, owner, before, threadSettings } = await this.prepareSettings(args, knownOwner)
      .catch(error => { throw settingsNotSubmitted(error); });
    const modelOnly = !Object.hasOwn(args, 'permissionMode');
    const matchesModel = settings => !!settings && (!Object.hasOwn(args, 'model') || settings.model === args.model) &&
      (!Object.hasOwn(args, 'reasoningEffort') || settings.reasoningEffort === args.reasoningEffort);
    if (modelOnly && matchesModel(before)) return { threadId, hostId, applied: true, verified: true, unchanged: true, appliesTo: 'subsequent-turns', settings: { model: before.model, reasoningEffort: before.reasoningEffort } };
    const response = await this.request('thread-follower-update-thread-settings', { conversationId: threadId, threadSettings,
      ...(before ? { condition: { ifModelEquals: before.model, ifEffortEquals: before.reasoningEffort } } : {}) }, { hostId, targetClientId: owner });
    const applied = response.result?.applied;
    if (typeof applied !== 'boolean') throw Object.assign(new Error('电脑未确认设置结果，请刷新对话核对。'), { uncertain: true });
    let settings = null; let verified = false;
    if (applied) {
      // A transport success alone does not confirm that the setting persisted.
      // Refresh the actual owner snapshot; never synthesize a saved UI state.
      try {
        if (modelOnly) {
          settings = await this.readOwnerModelSettings(threadId, hostId, owner);
          verified = matchesModel(settings);
        } else {
          const snapshot = await this.readThread({ threadId, hostId }, { owner, liveOnly: true, loadHistory: false, refresh: true });
          if (snapshot.source === 'desktop-live' && snapshot.live !== false && snapshot.thread.id === threadId && snapshot.thread.hostId === hostId) {
          settings = snapshot.thread.settings;
          verified = (!Object.hasOwn(args, 'model') || settings.model === args.model) &&
            (!Object.hasOwn(args, 'reasoningEffort') || settings.reasoningEffort === args.reasoningEffort) &&
            (!Object.hasOwn(args, 'permissionMode') || settings.permissionMode === args.permissionMode);
          }
        }
      } catch {}
    }
    return { threadId, hostId, applied, verified, appliesTo: 'subsequent-turns', settings,
      ...(!applied ? { error: 'Thread settings changed concurrently; refresh and try again.' } : !verified ? { error: 'The desktop accepted the update, but a fresh settings read could not confirm it. Refresh before retrying.' } : {}) };
  }
  async call(action, args = {}) {
    if (!this.ready && action === 'thread.settings.update') throw settingsNotSubmitted(new Error('Desktop is disconnected'));
    if (!this.ready) throw new Error('Desktop is disconnected');
    switch (action) {
      case 'threads.list': return this.listThreads(args);
      case 'projects.list': return this.listProjects();
      case 'models.list': return { models: modelsFromTools(this.tools), source: 'desktop-capability-catalog' };
      case 'thread.read': return this.readThread(args);
      case 'thread.settings.update': return this.updateSettings(args);
      case 'message.send': {
        const threadId = requireString(args.threadId, 'threadId'); const prompt = requireString(args.text ?? args.prompt, 'text', 100000);
        if (args.expectedStoppedTurnId !== undefined) checkContinuation(args, await this.readThread(args, { liveOnly: true, refresh: true, loadHistory: false }));
        return this.tool('send_message_to_thread', { threadId, prompt, ...(args.hostId ? { hostId: args.hostId } : {}), ...(args.model ? { model: args.model } : {}), ...(args.thinking ? { thinking: args.thinking } : {}) });
      }
      case 'thread.create': {
        const prompt = requireString(args.text ?? args.prompt, 'text', 100000);
        let projectId = args.projectId ? requireString(args.projectId, 'projectId') : null;
        if (projectId) {
          // Sidebar IDs remain stable for the phone, but App Tools must receive
          // the exact ID currently advertised by this desktop version.
          const [result, catalog] = await Promise.all([this.tool('list_projects', {}), this.localCatalog()]);
          const stored = catalog.projects.map(normalizeLocalProjectHost).find(project => (project.projectKind ?? 'local') === 'local' && (project.hostId ?? 'local') === 'local' &&
            (project.projectId === projectId || project.canonicalProjectId === projectId));
          const aliases = new Set([projectId, stored?.projectId, stored?.canonicalProjectId].filter(Boolean));
          const project = result.projects?.map(normalizeLocalProjectHost).find(project => (project.projectKind ?? 'local') === 'local' && (project.hostId ?? 'local') === 'local' && aliases.has(project.projectId));
          if (!project) throw new Error('项目不存在，请刷新后重试。');
          projectId = project.projectId;
        }
        const target = projectId ? { type: 'project', projectId, environment: { type: 'local' } } : { type: 'projectless' };
        return this.tool('create_thread', { prompt, target, ...(args.title ? { title: args.title } : {}), ...(args.model ? { model: args.model } : {}), ...(args.thinking ? { thinking: args.thinking } : {}) });
      }
      case 'turn.stop': {
        const threadId = requireString(args.threadId, 'threadId'); const hostId = args.hostId ?? 'local'; const key = `${hostId}:${threadId}`;
        const owner = await this.owner(threadId, hostId);
        const active = this.snapshots.get(key);
        const expectedTurnId = args.turnId ?? (active && normalizeSnapshot(active.state).thread.activeTurnId);
        if (!expectedTurnId) throw new Error('Read the active thread before stopping; an exact active turn ID is required');
        return (await this.request('thread-follower-interrupt-turn', { conversationId: threadId, mode: 'user-stop', expectedTurnId }, { hostId, targetClientId: owner })).result;
      }
      case 'approval.respond': {
        const threadId = requireString(args.threadId, 'threadId'); const hostId = args.hostId ?? 'local';
        const key = `${hostId}:${threadId}`, sub = this.subscriptions.get(key);
        const current = () => {
          const state = this.snapshots.get(key)?.state;
          if (sub !== this.subscriptions.get(key) || sub?.resyncRequestedAt || sub?.snapshotFailed || (state?.id != null && state.id !== threadId)) return;
          return state?.requests?.find(item => pendingRequest(item, threadId) && String(item.id) === String(args.requestId));
        };
        const request = current();
        const requestVersion = checkApproval(request, args, sub?.streamId);
        const result=approvalResponse(request,args);
        const method=request.method==='item/commandExecution/requestApproval'?'thread-follower-command-approval-decision':request.method==='item/fileChange/requestApproval'?'thread-follower-file-approval-decision':request.method==='item/permissions/requestApproval'?'thread-follower-permissions-request-approval-response':request.method==='mcpServer/elicitation/request'?'thread-follower-submit-mcp-server-elicitation-response':'thread-follower-submit-user-input';
        const response=['item/commandExecution/requestApproval','item/fileChange/requestApproval'].includes(request.method)?result:{response:result};
        let owner;
        try { owner = await this.owner(threadId, hostId); }
        catch (error) { throw Object.assign(error, { notSubmitted: true }); }
        if (!owner || (sub && sub.owner !== owner)) throw Object.assign(new Error('电脑上的对话连接已变化，请刷新后重新核对审批。'), { notSubmitted: true });
        checkApproval(current(), { ...args, requestVersion }, sub?.streamId);
        // A successful response can precede the patch removing the request.
        // Two taps (even under distinct command IDs) must not send two decisions.
        if (sub) {
          sub.submittedApprovals ??= new Set();
          if (sub.submittedApprovals.has(requestVersion)) throw Object.assign(new Error('已提交这条审批，请刷新对话查看结果。'), { notSubmitted: true });
          sub.submittedApprovals.add(requestVersion);
        }
        try {
          return (await this.request(method, { conversationId: threadId, requestId: request.id, ...response }, { hostId, targetClientId: owner })).result;
        } catch (error) {
          if (error.rejected || error.notSubmitted) sub?.submittedApprovals.delete(requestVersion);
          throw error;
        }
      }
      default: throw new Error('Unsupported phone action');
    }
  }
  close() {
    this.ready = false;
    for (const [key, sub] of this.subscriptions) {
      try { this.broadcast('thread-stream-following-changed', { conversationId: sub.threadId, hostId: sub.hostId, following: false }, this.owners.has(key) ? [this.owners.get(key)] : undefined); } catch {}
    }
    this.clearStreamState(); this.ipc?.close(); this.appTools?.close();
  }
}

function requireString(value, name, maximum = 512) {
  if (typeof value !== 'string' || !value.trim() || value.length > maximum) throw new Error(`Invalid ${name}`);
  return value;
}
