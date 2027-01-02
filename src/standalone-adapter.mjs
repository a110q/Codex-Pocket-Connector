import { approvalResponse, APPROVAL_METHODS, checkApproval, pendingRequest } from './approvals.mjs';
import { ExtensionTools } from './extensions-tools.mjs';
import { WorkspaceTools } from './workspace-tools.mjs';
import { attachmentText } from './file-uploads.mjs';
import path from 'node:path';
import os from 'node:os';
import { randomUUID } from 'node:crypto';
import { digest } from './protocol.mjs';
import { inlineImageIdentity, isUploadImage, uploadCandidates } from './image-uploads.mjs';
import { lstatSync, mkdirSync, readFileSync, realpathSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { isDeepStrictEqual } from 'node:util';
import { DesktopAdapter, FramedSocket, normalizeSnapshot, normalizeThreadSettings, normalizeQueuedMessages, orderedTurns, normalizeProjectMembership, normalizeLocalProjectHost, checkContinuation, confirmedModelSettings, settingsNotSubmitted } from './desktop-adapter.mjs';
import { AppServerClient, protocolMismatch } from './app-server-client.mjs';
import { localCodexHome, localControlSocket } from './desktop-sharing.mjs';
import { DesktopOwnerBridge } from './desktop-owner-bridge.mjs';
import { CompatibleDesktopRuntime } from './desktop-runtime.mjs';

const modes = { 'read-only': { permissions: ':read-only', approvalPolicy: 'on-request', approvalsReviewer: 'user' }, auto: { permissions: ':workspace', approvalPolicy: 'on-request', approvalsReviewer: 'user' }, 'full-access': { permissions: ':danger-full-access', approvalPolicy: 'never', approvalsReviewer: 'user' } };
const string = (value, label, length = 100000) => { if (typeof value !== 'string' || !value.trim() || value.length > length) throw new Error(`${label}无效`); return value; };
const writerConflictId = error => /^thread ([\w-]+) already has an active writer[.!]?$/i.exec(error.message)?.[1];
const writerConflict = error => !!writerConflictId(error);
// Some Codex versions reject an unknown top-level method while decoding the
// request enum. Other -32600 errors (including invalid params) are not optional.
const methodUnavailable = (error, method) => error.code === -32601 ||
  (error.code === -32600 && error.message?.startsWith(`Invalid request: unknown variant \`${method}\`, expected `));
const isPendingManagement = entry => entry?.phase === 'waiting' || entry?.phase === 'verify';
const managementReason = entry => entry.phase === 'verify' ? 'verifying' : entry.reason ?? 'retrying';
const nativeManagementEvents = new Map([
  ['thread/archived', 'thread.archive'], ['thread/unarchived', 'thread.unarchive'], ['thread/deleted', 'thread.delete'],
]);
const managementActions = new Set(['thread.archive', 'thread.unarchive', 'thread.delete']);
const missingThread = (error, id) => error.code === -32600 &&
  [`thread not loaded: ${id}`, `no rollout found for thread id ${id}`].includes(error.message);
const notSubmitted = error => Object.assign(error, { notSubmitted: true, uncertain: false });
const discoveryTimeout = error => error?.code === 'ETIMEDOUT' || /timed? ?out|timeout/i.test(error?.message ?? '');

// Only typed, project-local queue photos may become preview candidates. Keep
// clipboard paths, external URLs and private client metadata off the wire.
function queuedPhoto(part, cwd) {
  const file = part?.path;
  if (part?.type !== 'localImage' || typeof file !== 'string' || !path.isAbsolute(file) ||
      !/\.(?:png|jpe?g|webp|gif|bmp|heic|heif)$/i.test(file) || typeof cwd !== 'string' || !path.isAbsolute(cwd)) return false;
  const inside = (base, target) => {
    const rel = path.relative(base, target);
    return rel && !rel.split(path.sep).some(part => part.startsWith('.')) && !path.isAbsolute(rel);
  };
  // A project can include the connector's data directory. Its private images
  // still need the upload binding and cannot be regular project attachments.
  if (!inside(cwd, file) || (isUploadImage(file) && path.basename(path.dirname(file)).toLowerCase() === 'image-uploads')) return false;
  try {
    const root = realpathSync(cwd);
    if (root === path.parse(root).root || root === os.homedir() || realpathSync(file) !== path.resolve(root,path.relative(cwd,file))) return false;
    const stat = lstatSync(file);
    return stat.isFile() && stat.size <= 100 * 1024 * 1024;
  } catch { return false; }
}
// Some local Codex versions omit the archive flag from thread/read. The
// rollout still moves into archived_sessions. Never resume it as an idle tab.
const isArchived = thread => thread?.archived === true ||
  (typeof thread?.path === 'string' && /(?:^|[\\/])archived_sessions[\\/][^\\/]+$/i.test(thread.path));
const threadHasActiveWork = state => state.status?.type === 'active' ||
  (state.status?.type !== 'idle' && state.turns?.some(turn => turn.status === 'inProgress')) ||
  state.requests?.some(request => !request.completed);
const approvalFlags = new Set(['waitingOnApproval', 'waitingForApproval', 'awaitingApproval']);
const awaitingApproval = status => approvalFlags.has(status?.type) ||
  (status?.type === 'active' && Array.isArray(status.activeFlags) && status.activeFlags.some(flag => approvalFlags.has(flag?.type ?? flag)));

export class StandaloneAdapter extends DesktopAdapter {
  constructor(options = {}) {
    super(options); this.server = options.server ?? new AppServerClient(options);
    this.models = []; this.ownedThreads = new Set(); this.createdThreads = new Set(); this.catalogRefreshTimers = new Map(); this.states = new Map(); this.approvals = new Map(); this.refreshTimers = new Map(); this.ipcAvailable = false;
    this.ipcConnecting = null; this.ownerErrors = new Map(); this.threadQueues = new Map(); this.releaseTimers = new Map(); this.threadServers = new Map();
    this.nextAutomaticReset = 0;
    this.sharedDesktop = null; this.sharedConnecting = null; this.sharedRetryAt = 0; this.sharedGeneration = 0;
    this.sharedThreads = new Set(); this.sharedAttachments = new Map(); this.approvalServers = new Map();
    this.joiningApprovals = new Map();
    this.queueUnsupportedServers = new WeakSet();
    this.queueWriteUnsupported = new WeakSet();
    this.largeHistories = new Map();
    this.queueSessions = new WeakMap();
    this.runtimeReader = options.runtimeReader ?? null; this.runtimeRetryAt = 0;
    this.runtimeCache = new Map(); this.runtimeRefresh = null; this.runtimeTimer = null; this.runtimeMonitoring = false;
    this.runtimeStream = randomUUID(); this.runtimeSequence = 0; this.runtimeGeneration = 0;
    this.runtimeAvailability = 'pending';
    this.projectReader = options.projectReader ?? null;
    this.threadManagementPath = options.threadManagementPath;
    this.threadManagement = new Map(); this.managementGeneration = 0;
    this.managementInFlight = new Set(); this.managementWakeups = new Set();
    if (this.threadManagementPath) {
      try {
        const entries = JSON.parse(readFileSync(this.threadManagementPath, 'utf8'));
        for (const [id, entry] of entries) if (typeof id === 'string' && managementActions.has(entry?.action) && ['waiting', 'verify', 'failed', 'done'].includes(entry.phase)) this.threadManagement.set(id, entry);
      } catch (error) { if (error.code !== 'ENOENT') throw new Error('无法读取电脑已保存的对话操作。', { cause: error }); }
    }
    this.ownerBridge = new DesktopOwnerBridge(this);
    this.workspace = new WorkspaceTools(this);
    this.extensions = new ExtensionTools(this);
    this.server.on('notification', message => this.onServerEvent(message));
    this.server.on('request', message => this.onServerRequest(message));
    this.server.on('diagnostic', diagnostic => this.emit('diagnostic', diagnostic));
    this.server.on('disconnect', error => {
      this.stopRuntimeMonitor();
      this.stopDesktopManagementMonitor();
      this.forgetApprovals(this.server);
      for (const id of this.ownedThreads) if (!this.threadServers.has(id)) this.ownedThreads.delete(id);
      if (this.ready) { this.ready = false; this.emit('event', { type: 'desktop.disconnected', error: error.message }); }
    });
  }
  async refreshInstallation(idle) {
    if (!this.ready || !this.options.installationChanged || this.inspectingInstallation) return;
    const session = this.initializationAttempt;
    this.inspectingInstallation = true;
    try {
      if (!await this.options.installationChanged()) return;
      // Recheck after the asynchronous package lookup. Only retire Pocket's idle
      // catalog/proxy. Never touch a user process, a thread writer or an approval.
      if (!this.ready || session !== this.initializationAttempt || !idle() || this.connecting ||
          this.threadQueues.size || this.managementInFlight.size || this.approvals.size ||
          this.sharedConnecting || this.sharedAttachments.size || this.server.pending?.size ||
          this.sharedDesktop?.pending?.size || [...this.ownedThreads].some(id => this.serverFor(id) === this.server)) return;
      this.ready = false;
      this.stopRuntimeMonitor();
      this.stopDesktopManagementMonitor();
      if (this.sharedDesktop) this.disconnectSharedDesktop(this.sharedDesktop);
      this.sharedRetryAt = 0;
      this.ipcAvailable = false;
      this.ipc?.close();
      this.clearStreamState();
      this.ownerBridge.reset();
      this.server.close();
      this.emit('event', { type: 'desktop.disconnected', desktopIssue: 'installation-changed',
        error: 'Codex 安装位置已变化，正在重新连接。请勿重复发送。' });
    } finally { this.inspectingInstallation = false; }
  }
  async connectDesktop() {
    const attempt = Symbol('Codex initialization'); this.initializationAttempt = attempt;
    const current = () => { if (this.initializationAttempt !== attempt) throw new Error('Codex 初始化已取消'); };
    let deadline;
    const initialize = async () => {
      await this.server.connect(); current();
      const [models, , projectListAvailable] = await Promise.all([
        this.server.pages('model/list'),
        this.server.request('thread/list', { limit: 1, useStateDbOnly: true, modelProviders: [] }),
        this.server.request('project/list', { limit: 1 }).then(() => true, error => {
          if (!methodUnavailable(error, 'project/list')) throw error;
          return false;
        }),
      ]);
      current();
      this.projectListUnavailable = !projectListAvailable;
      this.queueUnsupportedServers = new WeakSet();
      this.queueSessions = new WeakMap();
      this.queueWriteUnsupported = new WeakSet();
      this.models = models.filter(model => !model.hidden).map(model => ({ id: model.model, reasoningEfforts: model.supportedReasoningEfforts.map(value => value.reasoningEffort) }));
      if (!this.models.length) throw Object.assign(new Error('Codex 尚未提供可用模型，请先登录并配置模型。'), { code: 'NO_MODELS', stage: 'catalog' });
      try { await this.ensureDesktopIpc(); } catch (error) { this.emit('diagnostic', { event: 'desktop.ipc.unavailable', details: { code: error.code, stage: 'desktop-ipc' } }); /* Stored history remains available while the desktop is closed. */ }
      current();
      this.ready = true;
      this.startRuntimeMonitor();
      this.startDesktopManagementMonitor();
      this.wakeThreadManagement();
      this.emit('event', { type: 'desktop.ready', capabilities: this.diagnostics().capabilities });
      return this.diagnostics();
    };
    try {
      return await Promise.race([initialize(), new Promise((_, reject) => {
        deadline = setTimeout(() => reject(Object.assign(new Error('Codex 初始化超时，正在自动重连'), { code: 'ETIMEDOUT', stage: 'connect' })), this.options.connectTimeoutMs ?? 25000);
      })]);
    } catch (error) {
      if (this.initializationAttempt === attempt) {
        this.initializationAttempt = null; this.ready = false; this.server.close();
        // A catalog failure must not stop independent running conversations.
      }
      throw error;
    } finally { clearTimeout(deadline); }
  }
  diagnostics() {
    return { connected: this.ready, backend: 'codex-app-server', desktopWindowConnected: this.ipcAvailable,
      capabilities: Object.fromEntries(['threads.list','projects.list','thread.read','message.send','thread.create','models.list','turn.stop','approval.respond','thread.settings.update','turn.settings.update','thread.archive','thread.unarchive','thread.delete','thread.rename','workspace.list','workspace.search','workspace.read','git.status','git.diff','git.commit','git.push','git.pr.create','review.start','extensions.list','skill.read','skill.set','skill.save','skill.delete','plugin.list','plugin.install','plugin.uninstall','plugin.set','account.usage','mcp.list','mcp.login'].map(key => [key, true])),
      limitations: ['仅支持当前电脑 Codex 账号下的本地项目和对话，不包含远程主机或 ChatGPT 对话。', ...(!this.ipcAvailable && !this.sharedThreads.size ? ['尚未确认桌面对话的实时控制入口；历史记录和手机新建对话仍可使用。'] : [])] };
  }
  modelCatalog() { return this.models; }
  serverFor(threadId) { return this.threadServers.get(threadId) ?? (this.sharedThreads.has(threadId) ? this.sharedDesktop : null) ?? this.server; }
  sharedDesktopClient() {
    if (this.options.sharedDesktop === false) return null;
    if (this.options.createSharedClient) return this.options.createSharedClient();
    if ((this.options.platform ?? process.platform) !== 'win32') return null;
    // Node on Windows cannot attach to the daemon's AF_UNIX socket directly.
    // The installed CLI owns discovery and permission checks for this endpoint.
    const env = { ...(this.options.env ?? process.env) };
    if (this.options.codexHome) env.CODEX_HOME = this.options.codexHome;
    return new AppServerClient({ ...this.options, ...this.options.connectedLaunch, env, controlSocket: undefined, proxy: true, timeoutMs: this.options.sharedTimeoutMs ?? 2500 });
  }
  forgetApprovals(client, threadId) {
    for (const [key, server] of this.approvalServers) if (server === client && (threadId == null || this.approvals.get(key)?.params?.threadId === threadId)) {
      this.approvals.delete(key); this.approvalServers.delete(key);
    }
  }
  forgetSharedThread(threadId, client) {
    if (this.sharedThreads.delete(threadId)) {
      // A subsequent history read must not inherit the retired writer's defaults.
      const state = this.states.get(threadId);
      if (state) { delete state.latestThreadSettings; delete state.currentPermissions; }
    }
    this.forgetApprovals(client, threadId);
  }
  disconnectSharedDesktop(client) {
    if (!client || this.sharedDesktop !== client) return;
    this.sharedGeneration++; this.sharedDesktop = null;
    this.joiningApprovals.clear();
    for (const id of this.sharedThreads) this.forgetSharedThread(id, client);
    client.close();
  }
  async connectSharedDesktop({ recover = false, writerChanged = false } = {}) {
    if (this.options.sharedDesktop === false) return null;
    const localMac = (this.options.platform ?? process.platform) === 'darwin' && !this.options.createSharedClient;
    // The Mac control socket is a fallback for an existing chat only. Do not
    // redirect new conversations just because another chat needed recovery.
    if (localMac && !recover) return null;
    if (this.sharedConnecting) return this.sharedConnecting;
    if (this.sharedDesktop) return this.sharedDesktop;
    if (!this.ready || (!writerChanged && Date.now() < this.sharedRetryAt)) return null;
    let client;
    try { client = localMac ? this.desktopManagementClient() : this.sharedDesktopClient(); }
    catch { return null; }
    if (!client) return null;
    this.sharedDesktop = client;
    const generation = this.sharedGeneration;
    const transport = localMac ? 'shared-socket' : 'shared-proxy';
    const diagnostic = (event, error) => this.emit('diagnostic', { event, details: { stage: transport, transport, ...(error?.code != null ? { code: error.code } : {}) } });
    client.on('diagnostic', value => this.emit('diagnostic', value));
    client.on('notification', message => {
      if (this.sharedDesktop !== client) return;
      const replay = this.joiningApprovals.get(message.params?.threadId);
      if (message.method === 'serverRequest/resolved') replay?.delete(String(message.params?.requestId));
      if (message.method === 'turn/completed') replay?.clear();
      // macOS normally has an independent observer. The joined transport
      // also delivers these events on Windows and while the observer is down.
      if (nativeManagementEvents.has(message.method)) {
        if (!this.desktopManagementMonitor?.listening) this.onDesktopManagement(message);
        return;
      }
      this.onServerEvent(message, client);
    });
    client.on('request', message => {
      // Do not reject desktop requests we do not implement or have not joined.
      if (this.sharedDesktop !== client || !APPROVAL_METHODS.has(message.method)) return;
      const id = message.params?.threadId;
      if (this.sharedThreads.has(id)) this.onServerRequest(message, client);
      else this.joiningApprovals.get(id)?.set(String(message.id), message);
    });
    client.on('disconnect', error => {
      if (this.sharedDesktop !== client) return;
      diagnostic('desktop.shared.disconnected', error);
      this.sharedRetryAt = Date.now() + (this.options.sharedRetryMs ?? 5000);
      this.disconnectSharedDesktop(client);
    });
    diagnostic('desktop.shared.connect.start');
    const connecting = (async () => {
      try {
        await client.connect();
        if (!this.ready || generation !== this.sharedGeneration || this.sharedDesktop !== client) { client.close(); return null; }
        diagnostic('desktop.shared.ready'); return client;
      } catch (error) {
        diagnostic('desktop.shared.unavailable', error);
        this.sharedRetryAt = Date.now() + (this.options.sharedRetryMs ?? 5000);
        this.disconnectSharedDesktop(client); return null;
      }
    })();
    this.sharedConnecting = connecting;
    try { return await connecting; } finally { if (this.sharedConnecting === connecting) this.sharedConnecting = null; }
  }
  async attachSharedThread(threadId, { recover = false, writerChanged = false, restoreIdle = false, originalBeforeConnect } = {}) {
    if (this.ownedThreads.has(threadId)) return false;
    while (this.sharedAttachments.has(threadId)) {
      const pending = this.sharedAttachments.get(threadId);
      // A history read started before writer discovery is not a fresh check.
      if (!writerChanged && !restoreIdle) return pending.catch(() => false);
      if (await pending && !originalBeforeConnect) return true;
    }
    const attaching = (async () => {
      // Once an existing conversation established the shared connection,
      // other loaded conversations can use it too. Do not open a new service
      // just to read history or change the route for newly created chats.
      const client = await this.connectSharedDesktop({ recover: recover || !!this.sharedDesktop, writerChanged: writerChanged || restoreIdle });
      if (!client) return false;
      const stage = client.controlSocket ? 'shared-socket' : 'shared-proxy';
      const current = () => this.ready && this.sharedDesktop === client;
      let restoring = false;
      try {
        // A daemon may belong to an unrelated CLI session. Its existence alone
        // must never be treated as proof that it holds this desktop conversation.
        if (originalBeforeConnect && (!client.controlSocket || !await this.options.verifyDesktopSocket(client.controlSocket) || !current())) return false;
        const loaded = await client.pages('thread/loaded/list');
        if (!current()) return false;
        let original;
        const alreadyLoaded = loaded.includes(threadId);
        if (!alreadyLoaded) this.forgetSharedThread(threadId, client);
        if (!alreadyLoaded || originalBeforeConnect) {
          // A newly reopened desktop may have no tabs loaded. Only an explicit
          // send or settings change may load an idle original on the verified desktop connection.
          if (!restoreIdle || !client.controlSocket || !this.options.verifyDesktopSocket ||
              (!originalBeforeConnect && !await this.options.verifyDesktopSocket(client.controlSocket)) || !current()) {
            this.emit('diagnostic', { event: 'desktop.shared.thread.unavailable', details: { stage } });
            return false;
          }
          restoring = true;
          original = await this.storedState(threadId, this.server);
          if ((originalBeforeConnect && (original.path !== originalBeforeConnect.path || original.cwd !== originalBeforeConnect.cwd)) ||
              threadHasActiveWork(original) || awaitingApproval(original.status) || (original.hostId ?? 'local') !== 'local' || original.ephemeral ||
              original.archived || original.canAcceptDirectInput === false) throw this.ownerUnavailable(threadId);
          const { thread } = await client.request('thread/read', { threadId, includeTurns: false });
          if (!current() || original.id !== threadId || thread?.id !== threadId || !original.path ||
              thread.path !== original.path || !original.cwd || thread.cwd !== original.cwd ||
              (thread.hostId ?? 'local') !== 'local' || thread.ephemeral || isArchived(thread) ||
              threadHasActiveWork(thread) || awaitingApproval(thread.status) || thread.canAcceptDirectInput === false) {
            throw new Error('无法核对电脑上的原对话。');
          }
        }
        // Joining an already-loaded thread subscribes this client to the same
        // writer. No second app-server process or new thread is created.
        if (!this.sharedThreads.has(threadId)) {
          // JSON-RPC can deliver an existing request before resolving resume.
          // Keep it private until this exact connection and chat are verified.
          const replay = new Map();
          this.joiningApprovals.set(threadId, replay);
          let response;
          try { response = await client.request('thread/resume', { threadId, excludeTurns: true }); }
          finally { if (this.joiningApprovals.get(threadId) === replay) this.joiningApprovals.delete(threadId); }
          if (!current()) return false;
          if (response.thread?.id !== threadId || (original && (response.thread.path !== original.path || response.thread.cwd !== original.cwd))) throw new Error('Codex 返回的对话与请求不一致。');
          this.sharedThreads.add(threadId);
          this.rememberSettings(response);
          for (const message of replay.values()) this.onServerRequest(message, client);
          this.emit('diagnostic', { event: 'desktop.shared.thread.attached', details: { stage } });
        }
        this.ownerErrors.delete(`local:${threadId}`);
        return true;
      } catch (error) {
        if (current()) this.forgetSharedThread(threadId, client);
        this.emit('diagnostic', { event: 'desktop.shared.thread.unavailable', details: { stage, code: error.code } });
        if (restoring && !writerConflict(error)) throw this.ownerUnavailable(threadId);
        return false;
      }
    })();
    this.sharedAttachments.set(threadId, attaching);
    try { return await attaching; } finally { if (this.sharedAttachments.get(threadId) === attaching) this.sharedAttachments.delete(threadId); }
  }
  async createThreadServer() {
    const client = this.options.createThreadServer?.() ?? (this.options.server ? this.server : new AppServerClient({ ...this.options, ...this.options.connectedLaunch }));
    if (client !== this.server) {
      client.on('notification', message => this.onServerEvent(message, client));
      client.on('request', message => this.onServerRequest(message, client));
      client.on('disconnect', () => {
        this.forgetApprovals(client);
        for (const [id, server] of this.threadServers) if (server === client) {
          this.threadServers.delete(id); this.ownedThreads.delete(id);
          this.wakeThreadManagement(id);
        }
      });
    }
    await client.connect?.(); return client;
  }
  async ensureDesktopIpc(timeoutMs = 2500) {
    if (this.ipcAvailable) return;
    if (this.ipcConnecting) return this.ipcConnecting;
    this.ipcConnecting = (async () => {
      this.ipc?.close(); this.clearStreamState(); this.ownerBridge.reset();
      const ipcPath = this.options.ipcPath ?? process.env.POCKET_CODEX_IPC_PATH ?? (process.platform === 'win32' ? '\\\\.\\pipe\\codex-ipc' : path.join(this.options.codexHome ?? process.env.CODEX_HOME ?? path.join(os.homedir(), '.codex'), 'ipc/ipc.sock'));
      const transport = new FramedSocket(ipcPath, timeoutMs); this.ipc = transport;
      transport.on('message', message => { if (this.ipc === transport) this.handleIpc(message); });
      transport.on('disconnect', () => { if (this.ipc === transport) { this.ipcAvailable = false; this.clearStreamState(); this.ownerBridge.reset(); } });
      try {
        await transport.connect();
        const response = await transport.exchange({ type: 'request', requestId: randomUUID(), sourceClientId: 'initializing-client', version: 0, method: 'initialize', params: { clientType: 'desktop' } });
        if (this.ipc !== transport) throw new Error('Desktop IPC initialization cancelled');
        if (response.resultType !== 'success') throw new Error('Desktop IPC unavailable');
        this.clientId = response.result.clientId; this.ipcAvailable = true;
        for (const conversationId of this.ownedThreads) this.broadcast('thread-stream-following-status-requested', { hostId: 'local', conversationId });
      } catch (error) { transport.close(); throw error; }
    })();
    try { return await this.ipcConnecting; } finally { this.ipcConnecting = null; }
  }
  handleIpc(message) {
    if (!this.ownerBridge?.handle(message)) super.handleIpc(message);
    if (message.type === 'broadcast' && message.method === 'client-status-changed' && message.params?.status === 'disconnected') {
      for (const [id] of this.threadManagement) if (this.owners.get(`local:${id}`) === message.params.clientId) this.wakeThreadManagement(id);
    }
  }
  announceThread(threadId, { removed = false, cwd } = {}) {
    if (!this.ipcAvailable) return false;
    try {
      // This observed desktop event reloads persisted metadata into its sidebar.
      // It does not write the thread archive state or bypass App Tools trust.
      this.ipc.write({ type: 'broadcast', method: removed ? 'thread-archived' : 'thread-unarchived', params: { hostId: 'local', conversationId: threadId, ...(removed ? { cwd: cwd ?? '/' } : {}) }, sourceClientId: this.clientId, version: removed ? 2 : 1 });
      return true;
    } catch { return false; }
  }
  async listThreads(args = {}) {
    const catalog = await this.localCatalog();
    const [values, runtime] = await Promise.all([
      this.server.pages('thread/list', { useStateDbOnly: true, modelProviders: [], ...(args.includeArchived ? {} : { archived: false }) }),
      this.desktopRuntime(catalog),
    ]);
    if (args.includeArchived) values.push(...(await this.server.pages('thread/list', { useStateDbOnly: true, modelProviders: [], archived: true })).map(value=>({...value,_pocketArchived:true})));
    const threads = new Map(catalog.threads.map(thread => [thread.id, thread]));
    for (const value of values) {
      const old = threads.get(value.id) ?? {};
      threads.set(value.id, { ...old, id: value.id, kind: 'codex', hostId: 'local', title: value.name || old.title || value.preview || '新对话', cwd: value.cwd,
        projectId: old.membershipKnown ? old.projectId : value.projectId, archived: value._pocketArchived ?? old.archived ?? false,
        // The catalog may be the only status source for an unopened desktop chat.
        // Keep its waiting flag for the workspace; only a live read can supply the request.
        status: awaitingApproval(value.status) ? 'waitingForApproval' : value.status?.type ?? 'unknown',
        model: value.model, reasoningEffort: value.reasoningEffort,
        updatedAt: new Date(value.updatedAt * 1000).toISOString(), recencyAt: new Date((value.recencyAt ?? value.updatedAt) * 1000).toISOString() });
    }
    for (const [id, status] of runtime) {
      const thread = threads.get(id);
      if (thread && !thread.archived) threads.set(id, { ...thread, ...status });
    }
    // A catalog read started before a verified delete must not resurrect it.
    const completedManagement = [...this.threadManagement].filter(([, entry]) => entry.phase === 'done').map(([threadId, entry]) => ({ threadId, action: entry.action }));
    for (const { threadId, action } of completedManagement) if (action === 'thread.delete') threads.delete(threadId);
    let result = [...threads.values()].map(thread => normalizeProjectMembership(thread, catalog.projects)).filter(t => (args.includeArchived || !t.archived) && (args.includeSubagents || !t.isSubagent) && (!Object.hasOwn(args, 'projectId') || t.projectId === args.projectId || (t.projectId != null && args.projectId != null && t.canonicalProjectId === args.projectId)) && (!args.hostId || args.hostId === 'local'));
    result = result.map(thread => {
      const operation = this.threadManagement.get(thread.id);
      return operation && operation.phase !== 'done' ? { ...thread, managementAction: operation.action, managementStatus: operation.phase === 'failed' ? 'failed' : 'pending', ...(isPendingManagement(operation) ? { managementReason: managementReason(operation) } : {}) } : thread;
    });
    result.sort((a,b) => Number(!!b.isPinned) - Number(!!a.isPinned) || (Date.parse(b.recencyAt ?? b.updatedAt) || 0) - (Date.parse(a.recencyAt ?? a.updatedAt) || 0));
    return { threads: result, completedManagement, pinnedThreads: result.filter(t => t.isPinned), runtimeStatus: this.runtimeSnapshot(), catalog: { localComplete: catalog.localComplete, remoteComplete: false, chatgptComplete: false, source: 'codex-app-server+desktop-membership' } };
  }
  async desktopRuntime(catalog, { fresh = false } = {}) {
    if (!fresh && this.runtimeMonitoring && this.runtimeSequence) return new Map(this.runtimeCache);
    if (this.runtimeRefresh) return this.runtimeRefresh;
    const generation = this.runtimeGeneration;
    const previous = new Map(this.runtimeCache);
    const previousAvailability = this.runtimeAvailability;
    const invalidated = this.runtimeInvalidations = new Set();
    const operation = this.readDesktopRuntime(catalog).then(runtime => {
      if (generation !== this.runtimeGeneration) return new Map();
      // A poll started before archive or restore can finish after the new
      // catalog has arrived. Retain only observations made after management.
      for (const id of invalidated) runtime.delete(id);
      // A status pushed while this sample was in flight is newer than the
      // sample's original cache, including an idle writer that just exited.
      for (const [id, status] of this.runtimeCache) {
        if (previous.get(id) !== status) runtime.set(id, status);
      }
      const changed = previousAvailability !== this.runtimeAvailability || JSON.stringify([...runtime]) !== JSON.stringify([...this.runtimeCache]);
      for (const [id, status] of runtime) this.wakeOnRuntimeChange(id, this.runtimeCache.get(id), status);
      this.runtimeCache = runtime;
      if (changed || !this.runtimeSequence) {
        this.runtimeSequence++;
        this.emit('event', this.runtimeSnapshot());
      }
      return new Map(runtime);
    });
    this.runtimeRefresh = operation;
    try { return await operation; } finally {
      if (this.runtimeRefresh === operation) {
        this.runtimeRefresh = null;
        this.runtimeInvalidations = null;
      }
    }
  }
  runtimeSnapshot() {
    if (!this.runtimeSequence) return null;
    return { type: 'threads.status', source: 'desktop-runtime', streamId: this.runtimeStream, revision: this.runtimeSequence, availability: this.runtimeAvailability,
      threads: [...this.runtimeCache].map(([id, status]) => ({ id, hostId: 'local', ...status })) };
  }
  runtimeUnavailable() {
    this.runtimeAvailability = 'unavailable';
    this.runtimeSequence++;
    this.emit('event', this.runtimeSnapshot());
    this.emit('event', { type: 'runtime.unavailable', streamId: this.runtimeStream, revision: this.runtimeSequence, error: '桌面运行状态暂不可用，正在自动重试' });
  }
  startRuntimeMonitor() {
    if (this.runtimeMonitoring) return;
    this.runtimeMonitoring = true;
    const generation = this.runtimeGeneration;
    const poll = async () => {
      try {
        const catalog = await this.localCatalog();
        // The monitor must sample fresh evidence, while simultaneous phone
        // queries join the same request instead of starting another scan.
        if (generation !== this.runtimeGeneration) return;
        await this.desktopRuntime(catalog, { fresh: true });
      } catch (error) { if (generation === this.runtimeGeneration) this.runtimeUnavailable(); }
      finally {
        if (generation === this.runtimeGeneration && this.runtimeMonitoring) {
          this.runtimeTimer = setTimeout(poll, this.options.runtimePollMs ?? 1000); this.runtimeTimer.unref?.();
        }
      }
    };
    void poll();
  }
  stopRuntimeMonitor() {
    this.runtimeGeneration++; this.runtimeMonitoring = false; clearTimeout(this.runtimeTimer); this.runtimeTimer = null;
    if (this.runtimeReader?.read) this.runtimeReader.close();
    this.runtimeRefresh = null; this.runtimeInvalidations = null; this.runtimeCache.clear(); this.runtimeSequence = 0; this.runtimeStream = randomUUID(); this.runtimeAvailability = 'pending';
  }
  async readDesktopRuntime(catalog) {
    const generation = this.runtimeGeneration;
    let runtime = new Map(this.runtimeCache);
    // A separate App Server reports desktop-owned chats as notLoaded. Keep
    // runtime projections from the desktop follower stream warm independently
    // of phone navigation. No thread/resume or second writer is involved.
    if ((this.runtimeReader || (this.options.runtimeCatalog !== false && this.options.catalog !== false)) && Date.now() >= this.runtimeRetryAt) {
      try {
        if (!this.runtimeReader) {
          this.runtimeReader = new CompatibleDesktopRuntime(this.options);
          this.runtimeReader.on('changed', statuses => {
            if (!this.runtimeMonitoring) return;
            for (const [id, status] of statuses) if (!this.ownedThreads.has(id)) {
              this.wakeOnRuntimeChange(id, this.runtimeCache.get(id), status);
              this.runtimeCache.set(id, status);
            }
            this.runtimeAvailability = this.runtimeReader.availability ?? 'available';
            this.runtimeSequence++; this.emit('event', this.runtimeSnapshot());
          });
          this.runtimeReader.on('unavailable', () => this.runtimeUnavailable());
        }
        await this.runtimeReader.connect();
        if (generation !== this.runtimeGeneration) return new Map();
        if (this.runtimeReader.read) {
          runtime = await this.runtimeReader.read({ ...catalog, threads: catalog.threads.filter(({ id }) => !this.ownedThreads.has(id)) });
        } else {
        const schema = this.runtimeReader.tools?.find(tool => tool.name === 'list_threads')?.inputSchema;
        const supportsHistory = !schema || !!schema.properties?.mode;
        const seen = new Set(); let cursor;
        do {
        const result = await this.runtimeReader.tool('list_threads', supportsHistory ? { mode: 'history', source: 'codex', hostId: 'local', archived: false, limit: 50, ...(cursor ? { cursor } : {}) } : { limit: 50 });
        for (const thread of [...(result.threads ?? []), ...(result.pinnedThreads ?? [])]) {
          if ((thread.kind ?? 'codex') !== 'codex' || (thread.hostId ?? 'local') !== 'local' || !thread.id) continue;
          if (['unknown', 'notLoaded', undefined, null].includes(thread.status)) continue;
          runtime.set(thread.id, { status: thread.status });
        }
        cursor = supportsHistory ? result.nextCursor : null;
        if (cursor && seen.has(cursor)) throw new Error('桌面状态分页游标重复');
        if (cursor) seen.add(cursor);
        } while (cursor);
        }
        if (generation !== this.runtimeGeneration) return new Map();
        this.runtimeAvailability = this.runtimeReader.availability ?? 'available';
      } catch (error) {
        if (generation !== this.runtimeGeneration) return new Map();
        this.runtimeReader?.close(); this.runtimeRetryAt = Date.now() + 5000;
        // Retain evidence on a transient failure, and make the missing source
        // observable instead of silently presenting an incomplete status list.
        for (const [id, status] of this.runtimeCache) if (!runtime.has(id)) runtime.set(id, status);
        this.runtimeUnavailable();
      }
    }
    // Read metadata from each attached writer so completion replaces a previous
    // active observation, including shared chats without legacy desktop IPC.
    await Promise.all([...new Set([...this.ownedThreads, ...this.sharedThreads])].map(async id => {
      try {
        const { thread } = await this.serverFor(id).request('thread/read', { threadId: id, includeTurns: false }, 2000);
        if ((this.ownedThreads.has(id) || this.sharedThreads.has(id)) && thread?.status?.type && thread.status.type !== 'notLoaded') runtime.set(id, { status: thread.status.type, threadRuntimeStatus: thread.status });
      } catch {}
    }));
    return runtime;
  }
  async listProjects() {
    let catalog = await this.localCatalog();
    let liveUnavailable = false;
    if (this.options.catalog !== false || this.projectReader) {
      try {
        if (!this.projectReader) this.projectReader = new DesktopAdapter({ ...this.options, timeoutMs: 2000, callerThreadId: this.callerThreadId || catalog.threads[0]?.id });
        await this.projectReader.connect();
        return await this.projectReader.listProjects();
      } catch (error) {
        this.projectReader?.close();
        // IPC may take seconds to fail. The sidebar can add/delete projects or
        // finish migration during that wait; discard the pre-request snapshot.
        catalog = await this.localCatalog();
        liveUnavailable = true;
        if (!['desktop-state', 'canonical'].includes(catalog.projectAuthority)) throw error;
      }
    }
    if (catalog.projectAuthority === 'desktop-state') return { projects: catalog.projects.map(normalizeLocalProjectHost),
      catalog: { localComplete: !liveUnavailable && catalog.localComplete === true, live: false, source: 'desktop-visible-projects-state',
        limitations: [...(catalog.limitations ?? []), ...(liveUnavailable ? ['桌面实时项目清单暂不可用，当前显示已保存的本地清单，完整性尚未确认。'] : [])] } };
    if (this.projectListUnavailable) {
      // Legacy catalogs can still contain deleted projects. Never revive them.
      if (catalog.projectAuthority !== 'canonical' || catalog.localComplete !== true) {
        throw new Error('电脑上的 Codex 暂不提供项目列表，且无法核对本地项目。请打开 Codex 并检查连接器更新。');
      }
      return { projects: catalog.projects.map(normalizeLocalProjectHost), catalog: { localComplete: false, live: false,
        source: 'desktop-local-metadata', limitations: [...(catalog.limitations ?? []), '当前显示电脑已保存的项目，实时项目列表暂不可用。'] } };
    }
    const values = await this.server.pages('project/list');
    const projects = catalog.projectAuthority === 'canonical' ? [] : [...catalog.projects];
    for (const value of values) {
      const stored = catalog.projects.find(p => p.canonicalProjectId === value.id || p.projectId === value.id);
      const current = { ...stored, projectId: stored?.projectId ?? value.id, canonicalProjectId: value.id, projectKind: 'local', hostId: 'local', label: value.name, path: value.roots?.[0]?.path ?? null, rootPaths: (value.roots ?? []).map(root => root.path) };
      const index = projects.findIndex(p => p.canonicalProjectId === value.id || p.projectId === value.id);
      if (index < 0) projects.push(current); else projects[index] = current;
    }
    return { projects, catalog: { localComplete: true, source: 'codex-app-server+desktop-membership' } };
  }
  async owner(threadId, hostId = 'local', timeoutMs = this.options.ownerTimeoutMs ?? 6000) {
    await this.ensureDesktopIpc();
    const response = await this.request('thread-owner-discovery', { conversationId: threadId, hostId }, { timeoutMs });
    if (!response.handledByClientId) throw new Error('no-client-found');
    this.ownerErrors.delete(`${hostId}:${threadId}`);
    this.owners.set(`${hostId}:${threadId}`, response.handledByClientId); return response.handledByClientId;
  }
  resetStalledIpc({ automatic = false } = {}) {
    if (!this.ready || !this.ipcAvailable || this.ipcConnecting || this.ipc?.pending?.size ||
        [...this.subscriptions.values()].some(sub => sub.reading)) return false;
    if (automatic && Date.now() < this.nextAutomaticReset) return false;
    this.nextAutomaticReset = Date.now() + 30000;
    this.ipcAvailable = false;
    this.ipc?.close();
    return true;
  }
  async desktopOwner(threadId, hostId = 'local', { recover = false, interactive = false } = {}) {
    // Only discovery is retried. A timed-out send may already have reached the
    // owner and must go through the operation receipt path, never a resend.
    const key = `${hostId}:${threadId}`;
    const stalled = recover && discoveryTimeout(this.ownerErrors.get(key));
    // Once discovery has timed out, retry on a fresh router immediately.
    // Leave delivery deadlines and pending requests on other chats untouched.
    if (stalled) this.resetStalledIpc();
    const timeout = interactive || recover ? (this.options.ownerTimeoutMs ?? 1800) : undefined;
    for (let attempt = 0; attempt < (recover && !stalled ? 3 : 1); attempt++) {
      if (attempt) {
        await new Promise(resolve => setTimeout(resolve, this.options.ownerRetryDelayMs ?? 100 * attempt));
        // A writable socket can still belong to an unresponsive desktop
        // router. Reinitialize it instead of trusting ipcAvailable forever.
        this.resetStalledIpc();
      }
      if (!this.ready) return null;
      try { return await this.owner(threadId, hostId, timeout); }
      catch (error) {
        this.ownerErrors.set(key, error);
        if (discoveryTimeout(error) && attempt > 0) break;
      }
    }
    return null;
  }
  ownerUnavailable(threadId, sendReason = 'owner-unavailable') {
    const cause = this.ownerErrors.get(`local:${threadId}`);
    const desktopPlatform = this.options.platform ?? process.platform;
    const refusal = message => notSubmitted(Object.assign(new Error(message), { code: 'DESKTOP_OWNER_UNAVAILABLE', sendReason, desktopPlatform }));
    const guidance = {
      'desktop-not-verified': '未能确认对应的桌面应用正在运行。请核对连接器选择的安装位置，并在电脑上打开原对话。',
      'thread-changed': '原对话的状态或位置已变化，请刷新对话后核对。',
      'queue-unsupported': '当前电脑上的 Codex 不支持排队，请更新 Codex 或在电脑原对话中发送。',
      'queue-unavailable': '暂时无法使用电脑的消息队列，请在电脑上检查原对话。',
    }[sendReason];
    if (guidance) return refusal(`消息尚未发送，草稿已保留。${guidance}`);
    if (desktopPlatform === 'darwin' && !this.ipcAvailable && this.options.sharedDesktop !== false) {
      return refusal('消息尚未发送，草稿已保留。请在 Mac 上打开原对话再试。若桌面版本不支持排队，可在下次启动时通过连接器开启跨端同步。');
    }
    const reason = /timed? ?out|timeout/i.test(cause?.message ?? '') ? '桌面 Codex 响应超时' :
      /ENOENT|ECONNREFUSED|closed|disconnected/i.test(cause?.message ?? '') ? '桌面 Codex 本地连接已断开' : '桌面 Codex 暂未提供这条对话的控制连接';
    return refusal(`${reason}。消息尚未发送，草稿已保留。请在电脑的 Codex 中打开这条对话，再点手机上的“刷新对话”。`);
  }
  async withThread(threadId, operation) {
    const previous = this.threadQueues.get(threadId) ?? Promise.resolve();
    const pending = previous.catch(() => {}).then(operation); this.threadQueues.set(threadId, pending);
    try { return await pending; } finally { if (this.threadQueues.get(threadId) === pending) this.threadQueues.delete(threadId); }
  }
  hasPendingApproval(threadId) {
    return this.pendingApprovals(threadId).length > 0;
  }
  pendingApprovals(threadId) {
    return [...this.approvals.values()].filter(request => request.params?.threadId === threadId && !request.completed);
  }
  async releaseThread(threadId) {
    return this.withThread(threadId, () => this.releaseThreadLocked(threadId));
  }
  async releaseThreadLocked(threadId) {
    if (!this.ownedThreads.has(threadId)) return false;
    let idle;
    if (!this.serverFor(threadId).closing) {
      // A follower is a reader, not proof of active work. Even an open
      // desktop view must not leave an idle writer locked indefinitely.
      if (this.hasPendingApproval(threadId)) return false;
      const { thread } = await this.serverFor(threadId).request('thread/read', { threadId, includeTurns: false });
      if (thread.status?.type === 'active') return false;
      // Known-idle status is authoritative; don't load pages of history just
      // to release a writer on a completed turn.
      if (thread.status?.type === 'idle') idle = thread.status;
      else if (threadHasActiveWork(await this.storedState(threadId))) return false;
      if (this.hasPendingApproval(threadId)) return false;
    }
    const generation = this.runtimeGeneration;
    await this.closeThreadWriter(threadId);
    // After the writer exits, a separate App Server can only report notLoaded.
    // Publish the observed idle evidence before losing the runtime source.
    if (idle && generation === this.runtimeGeneration) {
      const status = { status: 'idle', threadRuntimeStatus: idle };
      if (JSON.stringify(this.runtimeCache.get(threadId)) !== JSON.stringify(status)) {
        this.runtimeCache.set(threadId, status);
        this.runtimeSequence++;
        this.emit('event', this.runtimeSnapshot());
      }
    }
    this.announceThread(threadId);
    this.wakeThreadManagement(threadId);
    return true;
  }
  async closeThreadWriter(threadId) {
    const client = this.serverFor(threadId);
    // Unsubscribe alone does not release the engine's writer lock. Wait for
    // the dedicated process to exit, without stopping any other conversation.
    if (client.closeAndWait) await client.closeAndWait(); else client.close();
    this.threadServers.delete(threadId); this.ownedThreads.delete(threadId); this.ownerBridge.forget(threadId);
  }
  scheduleRelease(threadId, attempt = 0, expedite = false) {
    if (this.releaseTimers.has(threadId)) {
      if (!expedite) return;
      clearTimeout(this.releaseTimers.get(threadId));
    }
    const timer = setTimeout(async () => {
      this.releaseTimers.delete(threadId);
      if (!this.ready) return;
      try { if (await this.releaseThread(threadId)) return; } catch {}
      if (this.ready && this.ownedThreads.has(threadId)) this.scheduleRelease(threadId, attempt + 1);
    }, Math.min(250 * 2 ** Math.min(attempt, 5), this.options.releaseMaxDelayMs ?? 5000));
    timer.unref?.();
    this.releaseTimers.set(threadId, timer);
  }
  // Never rebuild a >64 MiB history in memory by joining all its pages. Read
  // newest first and bound the work even if the history is changing live.
  async recentTurns(threadId, server, profile) {
    const turns = [], seen = new Set(), deferred = new Map();
    let cursor, bytes = 0, complete = true;
    let known = profile.deferred.get(cursor), view = known?.view ?? 'full';
    for (let pages = 0; pages < 8 && turns.length < 40 && bytes < 12 * 1024 * 1024;) {
      let page;
      try {
        page = await server.request('thread/turns/list', { threadId, sortDirection: 'desc',
          limit: profile.limit, itemsView: view, ...(view === 'summary' ? { deferImages: true } : {}), ...(cursor ? { cursor } : {}) });
      } catch (error) {
        if (methodUnavailable(error, 'thread/turns/list')) throw new Error('此对话较大，当前 Codex 不支持分段读取。请更新电脑上的 Codex，其他对话仍可使用。');
        if (error.code !== 'FRAME_TOO_LARGE') throw error;
        if (profile.limit > 1) profile.limit = Math.max(1, Math.floor(profile.limit / 4));
        else if (view === 'full') view = 'summary';
        else if (view === 'summary') view = 'notLoaded';
        else throw error;
        continue;
      }
      if (!Array.isArray(page?.data) || (page.nextCursor != null && typeof page.nextCursor !== 'string') ||
          page.data.some(turn => !turn?.id || !Array.isArray(turn.items))) throw protocolMismatch();
      // A cursor (especially the first page) can point at a different turn
      // after a new reply. Do not keep newer turns or adjacent pages in
      // summary mode just because one previous result was enormous.
      if (known && page.data[0]?.id !== known.id) {
        known = null; view = 'full'; continue;
      }
      if (view !== 'full' && page.data.length === 1) deferred.set(cursor, {id:page.data[0].id, view});
      if (view !== 'full' || page.data.some(turn => turn.itemsView && turn.itemsView !== 'full')) complete = false;
      turns.push(...page.data); pages++; cursor = page.nextCursor;
      if (!cursor) break;
      if (seen.has(cursor)) throw protocolMismatch();
      seen.add(cursor); bytes += Buffer.byteLength(JSON.stringify(page.data));
      known = profile.deferred.get(cursor); view = known?.view ?? 'full';
    }
    if (!turns.length && cursor) throw protocolMismatch();
    profile.deferred = deferred;
    return { turns: turns.reverse(), hasLoadedOldest: complete && !cursor };
  }
  async storedState(threadId, server = this.serverFor(threadId)) {
    const profile = this.largeHistories.get(threadId);
    let thread, turns, hasLoadedOldest = true;
    try {
      thread = (await server.request('thread/read', { threadId, includeTurns: !profile }))?.thread;
      if (!profile && thread?.id === threadId && thread.historyMode === 'paginated') {
        turns = await server.pages('thread/turns/list', { threadId, itemsView: 'full', sortDirection: 'asc' });
      }
    } catch (error) {
      if (profile || error.code !== 'FRAME_TOO_LARGE') throw error;
      this.largeHistories.set(threadId, { limit: 8, deferred: new Map() });
      return this.storedState(threadId, server);
    }
    // Paginated histories explicitly require the turns endpoint. Do not silently
    // present an empty metadata response as complete history.
    if (!thread || thread.id !== threadId || ![undefined, 'legacy', 'paginated'].includes(thread.historyMode) ||
        (!profile && thread.historyMode !== 'paginated' && !Array.isArray(thread.turns))) {
      const error = protocolMismatch();
      this.emit('diagnostic', { event: 'appserver.protocol.error', details: { method: 'thread/read', code: error.code, stage: error.stage } });
      throw error;
    }
    if (profile) ({ turns, hasLoadedOldest } = await this.recentTurns(threadId, server, profile));
    else if (thread.historyMode !== 'paginated') turns = thread.turns;
    if (!Array.isArray(turns)) throw protocolMismatch();
    const old = this.states.get(threadId) ?? {};
    const state = { ...old, ...thread, archived: isArchived(thread), title: thread.name || old.title || thread.preview || '新对话', turns, threadRuntimeStatus: thread.status, turnsPagination: { hasLoadedOldest }, requests: this.pendingApprovals(threadId), latestModel: thread.model ?? old.latestModel, latestReasoningEffort: thread.reasoningEffort ?? old.latestReasoningEffort };
    this.states.set(threadId, state); return state;
  }
  // Only annotate the projection. Historical inProgress and synthetic interrupted
  // turns are not a receipt authorizing "continue" on the desktop writer.
  threadWithInterruption(snapshot, live, lastStatus = snapshot.thread.lastTurnStatus) {
    const { thread, requests, stoppedTurn } = snapshot;
    const runtime = this.runtimeCache.get(thread.id);
    if (!runtime?.interruptionReason || this.runtimeAvailability === 'unavailable' ||
        runtime.lastTurnStatus !== 'interrupted' || !runtime.lastTurnId || runtime.lastTurnId !== thread.lastTurnId ||
        requests.length || !['idle', 'notLoaded'].includes(thread.status) ||
        (thread.activeTurnId && thread.activeTurnId !== thread.lastTurnId)) return thread;
    if (lastStatus !== 'interrupted' && (live || lastStatus !== 'inProgress')) return thread;
    if ((live || stoppedTurn) && runtime.interruptionReason !== 'desktopExit') return thread;
    return { ...thread, interruptionReason: runtime.interruptionReason, lastTurnStatus: 'interrupted', activeTurnId: null };
  }
  async readThread(args, options = {}) {
    const threadId = string(args.threadId, '对话 ID', 200);
    if (args.hostId && args.hostId !== 'local') throw new Error('独立连接暂不支持远程主机上的对话。');
    const recover = args.recoverLive === true;
    const settingsWriter = args.refreshSettings === true && (this.ownedThreads.has(threadId) || this.sharedThreads.has(threadId))
      ? this.serverFor(threadId) : null;
    const shared = !this.ownedThreads.has(threadId) && await this.attachSharedThread(threadId, {
      recover: recover || (args.refreshLive === true && !this.ipcAvailable),
    });
    if (!this.ownedThreads.has(threadId) && !shared) {
      // The existing desktop remains the owner; never resume its running turn
      // in a second app-server merely to read or send a message.
      const key = `local:${threadId}`;
      const previous = this.subscriptions.get(key);
      // A normal saved chat may have no desktop window. Only repair a failed
      // subscription or an active conversation, never all idle history reads.
      if (recover && previous?.snapshotFailed) this.resetStalledIpc({ automatic: true });
      let owner = options.owner ?? await this.desktopOwner(threadId, args.hostId);
      if (!owner && recover && (previous || threadHasActiveWork(this.states.get(threadId) ?? {})) &&
          this.resetStalledIpc({ automatic: true })) owner = await this.desktopOwner(threadId, args.hostId);
      if (owner) try {
        const snapshot = await super.readThread(args, { ...options, ...(args.tailOnly === true ? { loadHistory: false } : {}),
          refresh: options.refresh || recover || args.refreshLive === true, owner, liveOnly: true });
        return { ...snapshot, thread: this.threadWithInterruption(snapshot, true), live: true };
      } catch (error) { if (options.liveOnly || !this.ready) throw error; }
      else if (options.liveOnly) throw this.ownerUnavailable(threadId);
    }
    // Read the queue before history. If the writer consumes an item between
    // the two reads, normalizeSnapshot keeps only the canonical message.
    const server = this.serverFor(threadId);
    // Initial attachment already read defaults. Recheck a previously attached
    // writer on panel open, without loading an idle chat or applying overrides.
    if (settingsWriter === server && this.controlsQueue(threadId, server)) {
      const previous = this.states.get(threadId)?.latestThreadSettings;
      const response = await server.request('thread/resume', { threadId, excludeTurns: true });
      if (!this.controlsQueue(threadId, server) || response.thread?.id !== threadId ||
          (response.thread.hostId ?? 'local') !== 'local') throw protocolMismatch();
      // A concurrent settings notification supersedes the older request.
      if (previous === this.states.get(threadId)?.latestThreadSettings) this.rememberSettings(response);
    }
    const queue = shared || this.ownedThreads.has(threadId) || this.canUseDesktopQueue()
      ? await this.readServerQueuedMessages(threadId, 'local') : [];
    const state = await this.storedState(threadId);
    const live = this.ownedThreads.has(threadId) || (shared && this.sharedThreads.has(threadId) && !!this.sharedDesktop);
    if (!live && options.liveOnly) throw this.ownerUnavailable(threadId);
    if (shared && live && this.sharedDesktop === server) {
      // Some writers only report the waiting flag to a late subscriber. Only
      // the original owner's live snapshot can supply an actionable request.
      const key = `local:${threadId}`;
      if (!state.requests?.length && awaitingApproval(state.status)) {
        const owner = await this.desktopOwner(threadId);
        if (owner && this.sharedDesktop === server && !this.hasPendingApproval(threadId)) try {
          const snapshot = await super.readThread(args, { owner, liveOnly: true, loadHistory: false, refresh: true });
          if (snapshot.requests.length && !this.hasPendingApproval(threadId)) return { ...snapshot, live: true };
        } catch (error) { if (!this.ready) throw error; }
        if (!this.ready || this.serverFor(threadId) !== server) throw new Error('审批连接已变化，请刷新对话。');
        // The shared request can arrive while the desktop owner is being found.
        state.requests = this.pendingApprovals(threadId);
      }
      this.unfollowThread(key);
    }
    const queuedMessages = server === this.serverFor(threadId) ? this.normalizeServerQueue(threadId, queue, state) : [];
    const snapshot = normalizeSnapshot(state, { queuedMessages, live });
    if (!state.archived) snapshot.thread = this.threadWithInterruption(snapshot, live, state.turns.at(-1)?.status);
    if (state.turnsPagination?.hasLoadedOldest === false) {
      snapshot.historyLimited = true; snapshot.historyComplete = false;
    }
    if (live && server === this.serverFor(threadId) && this.activeSubmissionTurn(state)) {
      snapshot.sendModes = queue !== null && !this.queueWriteUnsupported.has(server) ? ['steer', 'queue'] : ['steer'];
    }
    if (live && snapshot.stoppedTurn && queue === null) snapshot.queueUnavailable = true;
    return { ...snapshot, tokenUsage:this.extensions.tokens.get(threadId)??snapshot.tokenUsage, source: 'codex-app-server', live, ...(!live ? { liveUnavailable: '正在定时读取对话，实时连接会自动重试' } : {}) };
  }
  get serverQueueUnsupported() { return this.queueUnsupportedServers.has(this.server); }
  controlsQueue(threadId, server) {
    return this.ready && !server.closing && this.serverFor(threadId) === server &&
      (this.ownedThreads.has(threadId) || (this.sharedThreads.has(threadId) && this.sharedDesktop === server));
  }
  normalizeServerQueue(threadId, queue, state, cwd = state?.cwd) {
    const server = this.serverFor(threadId);
    if (!this.queueSessions.has(server)) this.queueSessions.set(server, randomUUID());
    const byId = new Map((queue ?? []).map(row => [row?.id, row]));
    return normalizeQueuedMessages(queue).map(message => {
      const row = byId.get(message.id);
      if (!row?.clientUserMessageId || !Array.isArray(row.input) || message.status !== 'queued' || state?.archived || state?.ephemeral) return message;
      const queueVersion = digest(JSON.stringify([this.queueSessions.get(server), threadId, row.id, row.clientUserMessageId, row.input, row.responsesapiClientMetadata]));
      const queueActions = ['remove'];
      const localImages = row.input.filter(part => part?.type === 'localImage' && typeof part.path === 'string').slice(0, 8);
      const photos = localImages.filter(part => queuedPhoto(part, cwd));
      const uploads = localImages.filter(part => !photos.includes(part) && isUploadImage(part.path)).map(part => part.path);
      uploads.push(...row.input.filter(part => part?.type === 'image').slice(0,4).map(inlineImageIdentity).filter(Boolean));
      const attachments = [...new Set(photos.map(part => part.path))].map(path => ({type:'image',path}));
      const input = row.input.find(part => part?.type === 'text');
      // The phone edits only a single plain text part. Photos stay in the
      // original array on the computer; never copy them into a text draft.
      if (row.input.length === photos.length + 1 && input && input.text === message.text && input.text.length <= 4000 &&
          !input.text_elements?.length && !input.textElements?.length && !input.text.includes('# Files mentioned by the user:')) {
        queueActions.push('edit');
        if (!photos.length && state && this.controlsQueue(threadId, server)) {
          if (this.activeSubmissionTurn(state) && !Object.keys(row.responsesapiClientMetadata ?? {}).length) queueActions.push('steer');
          if (state.historyMode === 'paginated') queueActions.push('side');
        }
      }
      return { ...message, queueVersion, queueActions, ...(attachments.length ? {attachments} : {}),
        ...(uploads.length ? {[uploadCandidates]:uploads} : {}) };
    });
  }
  async manageQueue({threadId, queuedSubmissionId, operation, version, expectedTurnId, text}) {
    const server = this.serverFor(threadId);
    const current = () => this.ready && !server.closing && server === this.serverFor(threadId);
    const changed = () => notSubmitted(new Error('电脑上的排队消息或任务已变化，请刷新后再操作。'));
    const controlled = operation === 'steer' || operation === 'side';
    let row, state, sideServer;
    try {
      if (controlled) {
        if (!this.controlsQueue(threadId, server)) throw changed();
        state = await this.storedState(threadId, server);
        if (operation === 'steer' && this.activeSubmissionTurn(state) !== expectedTurnId) throw changed();
        if (operation === 'side') sideServer = server === this.sharedDesktop ? server : await this.createThreadServer();
      } else {
        // A queue may outlive its chat in the UI. Recheck without acquiring
        // a writer or loading an entire history to edit one pending message.
        state = (await server.request('thread/read', {threadId, includeTurns:false}))?.thread;
        if (state?.id !== threadId || state.archived || state.ephemeral) throw changed();
      }
      const queue = await this.readServerQueuedMessages(threadId, 'local');
      const matches = queue?.filter(item => item?.id === queuedSubmissionId);
      if (!current() || matches?.length !== 1 || (controlled && !this.controlsQueue(threadId, server))) throw changed();
      [row] = matches;
      const [message] = this.normalizeServerQueue(threadId, matches, state);
      if (message?.queueVersion !== version || !message.queueActions?.includes(operation)) throw changed();
      if (operation === 'edit') string(text, '排队消息', 4000);
    } catch (error) {
      if (sideServer && sideServer !== server && sideServer !== this.server) sideServer.close();
      throw notSubmitted(error);
    }
    const target = { threadId, queuedSubmissionId };
    const editedInput = operation === 'edit' ? row.input.map(part => part.type === 'text' ? {...part,text} : part) : null;
    let result;
    try {
      if (operation === 'side') {
        // An attached fork is a separate draft, not a second submission.
        result = await sideServer.request('thread/fork', { threadId, attachToSource:true, excludeTurns:true });
        const side = result?.thread;
        if (!current() || !side?.id || side.id === threadId || side.attachedToThreadId !== threadId) throw Object.assign(protocolMismatch(), {uncertain:true});
        if (sideServer === this.sharedDesktop) this.sharedThreads.add(side.id);
        else { this.threadServers.set(side.id, sideServer); this.ownedThreads.add(side.id); this.scheduleRelease(side.id); }
        this.rememberSettings(result);
        return { threadId, sideThreadId:side.id };
      }
      result = operation === 'edit'
        ? await server.request('thread/queue/update', { ...target, input:editedInput })
        : await server.request('thread/queue/delete', target);
    } catch (error) {
      if (sideServer && sideServer !== server && sideServer !== this.server) sideServer.close();
      if (error.uncertain) throw error;
      throw notSubmitted(new Error('电脑未接受这次排队操作，请刷新对话并确认 Codex 版本。'));
    }
    if (operation !== 'edit' && result?.deleted === false) throw changed();
    const after = current() && await this.readServerQueuedMessages(threadId, 'local');
    const found = after && after.find(item => item?.id === queuedSubmissionId || item?.clientUserMessageId === row.clientUserMessageId);
    if (operation === 'edit') {
      const matches = item => item?.id === queuedSubmissionId && item.clientUserMessageId === row.clientUserMessageId && isDeepStrictEqual(item.input,editedInput);
      if (matches(result?.queuedSubmission) && matches(found)) return { threadId, edited:true };
    } else if (result?.deleted === true && after && !found) {
      if (operation === 'remove') return { threadId, removed:true };
      // There is no atomic conversion API. Never steer before confirmed
      // removal, never re-enqueue on failure, and never start a new turn.
      let submitted = false;
      try {
        if (!this.controlsQueue(threadId, server)) throw changed();
        const latest = await this.storedState(threadId, server);
        if (!this.controlsQueue(threadId, server) || this.activeSubmissionTurn(latest) !== expectedTurnId) throw changed();
        submitted = true;
        const reply = await server.request('turn/steer', {threadId,expectedTurnId,input:row.input,clientUserMessageId:row.clientUserMessageId});
        if (reply?.turnId === expectedTurnId) return {threadId, removed:true, steered:true};
      } catch (error) {
        if (!submitted || error.notSubmitted || Number.isInteger(error.code)) return {threadId, removed:true, steered:false};
      }
    }
    throw Object.assign(new Error('排队操作结果待核对，请查看电脑上的原对话，不要重复提交。'), {uncertain:true});
  }
  get desktopQueueProbe() {
    const platform = this.options.platform ?? process.platform;
    if (platform === 'darwin') return this.options.privateDesktopRunning;
    if (platform === 'win32') return this.options.windowsDesktopRunning;
  }
  canUseDesktopQueue() {
    return this.options.sharedDesktop !== false && typeof this.desktopQueueProbe === 'function' && !this.serverQueueUnsupported;
  }
  async readServerQueuedMessages(threadId, hostId) {
    if (!this.ready || hostId !== 'local') return null;
    const server = this.serverFor(threadId), unsupported = this.queueUnsupportedServers;
    if (unsupported.has(server)) return null;
    const messages = [], seen = new Set(); let cursor = null;
    try {
      do {
        // Listing a queue does not resume the thread or acquire its writer.
        const page = await server.request('thread/queue/list', { threadId, cursor, limit: 100 }, 3000);
        if (!this.ready || unsupported !== this.queueUnsupportedServers || server !== this.serverFor(threadId)) return null;
        if (!Array.isArray(page?.data) || (page.nextCursor != null && typeof page.nextCursor !== 'string')) return null;
        messages.push(...page.data); cursor = page.nextCursor;
        if (cursor != null && seen.has(cursor)) throw new Error('Repeated queue cursor');
        seen.add(cursor);
      } while (cursor != null);
      return messages;
    } catch (error) {
      if (methodUnavailable(error, 'thread/queue/list') && !unsupported.has(server)) {
        unsupported.add(server);
        this.emit('diagnostic', { event: 'appserver.request.failed', details: { method: 'thread/queue/list', code: error.code, stage: 'protocol' } });
      }
      return null;
    }
  }
  async tool(name, args) {
    if (name !== 'read_thread') throw new Error('此独立连接不使用桌面工具管道。');
    const state = await this.storedState(args.threadId);
    return { thread: state, turns: state.turns, page: { order: 'oldest_first' } };
  }
  rememberSettings(response) {
    const value = response.thread;
    const state = this.states.get(value.id) ?? value;
    state.latestThreadSettings = { model: response.model, effort: response.reasoningEffort, approvalPolicy: response.approvalPolicy,
      approvalsReviewer: response.approvalsReviewer, activePermissionProfile: response.activePermissionProfile,
      permissions: response.permissions, sandboxPolicy: response.sandbox ?? response.sandboxPolicy, collaborationMode: response.collaborationMode };
    this.states.set(value.id, state);
  }
  async openForOriginal(state) {
    if (!state.path || !state.cwd || state.ephemeral || (state.hostId ?? 'local') !== 'local' ||
        state.canAcceptDirectInput === false || threadHasActiveWork(state) || awaitingApproval(state.status) ||
        this.hasPendingApproval(state.id)) throw this.ownerUnavailable(state.id);
    // The connector checks the remembered opt-in and the selected application.
    // Share a single launch between simultaneous actions on different chats.
    if (!this.sharedOpening) {
      this.sharedOpening = Promise.resolve().then(() => this.options.openSharedIfAllowed())
        .catch(() => 'unconfirmed').finally(() => { this.sharedOpening = null; });
    }
    const result = await this.sharedOpening;
    if (result === null) return this.options.desktopControlState();
    if (result === 'connected' || result === 'running') return result;
    throw notSubmitted(Object.assign(new Error('对话控制连接不可用'), { controlState:'open-failed' }));
  }
  async resume(threadId, { restoreIdle = false, allowLaunch = false } = {}) {
    if (!this.ready) throw notSubmitted(new Error('Codex 连接已关闭，消息尚未发送。'));
    if (this.ownedThreads.has(threadId)) return;
    if (await this.attachSharedThread(threadId, { recover: true, restoreIdle })) return;
    const state = await this.storedState(threadId);
    if (state.archived) throw notSubmitted(new Error('这条对话已归档，请先恢复对话。'));
    if (state.status?.type === 'active' || (state.status?.type !== 'idle' && state.turns.some(t => t.status === 'inProgress'))) throw Object.assign(notSubmitted(new Error('这条对话正在电脑运行，桌面连接尚未恢复。请保持 Codex 打开后重试，消息尚未发送。')), { desktopOwned: true });
    // A private resume itself takes the desktop's write lock, even if no turn
    // follows. While the GUI is open, use only its existing writer or its queue.
    if (this.options.desktopControlState) {
      const session = this.queueUnsupportedServers;
      let desktop = await this.options.desktopControlState();
      if (!this.ready || session !== this.queueUnsupportedServers) throw this.ownerUnavailable(threadId);
      if (allowLaunch && restoreIdle && this.options.sharedDesktop !== false &&
          (this.options.platform ?? process.platform) === 'darwin' && this.options.openSharedIfAllowed &&
          (desktop === 'closed' || this.sharedOpening)) {
        desktop = await this.openForOriginal(state);
        if (!this.ready || session !== this.queueUnsupportedServers) throw this.ownerUnavailable(threadId);
      }
      // The socket may have appeared after the initial probe, with or without
      // a launch. Rediscover the original once, before submitting any mutation.
      if (restoreIdle && desktop === 'connected' && await this.attachSharedThread(threadId, {
        recover:true, writerChanged:true, restoreIdle:true, originalBeforeConnect:state,
      })) return;
      if (desktop !== 'closed') {
        // Never downgrade a failed shared join to a private writer or queue.
        throw Object.assign(notSubmitted(new Error('对话控制连接不可用')), {
          desktopOwned: desktop === 'running', controlState: desktop === 'connected' ? 'unavailable' : desktop,
        });
      }
    }
    const server = await this.createThreadServer(); let result;
    try {
      result = await server.request('thread/resume', { threadId, excludeTurns: true });
      if (!this.ready || result.thread?.id !== threadId) throw this.ownerUnavailable(threadId);
    }
    catch (error) { if (server !== this.server) server.close(); throw error; }
    this.threadServers.set(threadId, server);
    this.ownedThreads.add(threadId); this.rememberSettings(result);
    this.scheduleRelease(threadId);
  }
  async sendMessage(args, { allowLaunch = true } = {}) {
    return this.withThread(args.threadId, () => this.sendMessageLocked(args, false, allowLaunch));
  }
  async confirmMessage({ threadId, clientUserMessageId }) {
    if (!threadId || !clientUserMessageId) return null;
    const match = turns => turns.flatMap(turn => turn.items ?? []).find(item =>
      (item.type === 'userMessage' && (item.clientId === clientUserMessageId || item.clientUserMessageId === clientUserMessageId)) ||
      (item.type === 'steeringUserMessage' && item.status === 'accepted' && item.serverUserMessageId && (item.serverClientUserMessageId ?? item.clientUserMessageId) === clientUserMessageId));
    let item = match(orderedTurns(this.snapshots.get(`local:${threadId}`)?.state));
    if (!item) try {
      const page = await this.serverFor(threadId).request('thread/turns/list', { threadId, limit: 5, itemsView: 'full', sortDirection: 'desc' }, 3000);
      item = match(page.data ?? []);
    } catch {}
    if (item) return { threadId, submitted: true, confirmed: true, messageId: item.serverUserMessageId ?? item.id };
    if (this.ownedThreads.has(threadId) || this.sharedThreads.has(threadId) || this.canUseDesktopQueue()) {
      const queue = await this.readServerQueuedMessages(threadId, 'local');
      const queued = queue?.find(m => m.id && m.clientUserMessageId === clientUserMessageId);
      if (queued) return { threadId, queued: true, queuedSubmissionId: queued.id };
    }
    return null;
  }
  async queueForDesktop(args, input, conflict) {
    const { threadId, clientUserMessageId } = args;
    // An interrupt pauses automatic queue processing. Only the original
    // writer can restart it; a queued receipt would not mean "continue".
    if (args.expectedStoppedTurnId !== undefined) {
      throw notSubmitted(new Error('任务已停止，请在电脑的原对话中继续。手机没有重复发送。'));
    }
    const original = this.states.get(threadId);
    // Only a phone submission refused before turn/start may use the existing
    // writer's queue. Never try to take its lock or start the queued turn.
    if (this.serverQueueUnsupported || this.queueWriteUnsupported.has(this.server)) throw this.ownerUnavailable(threadId, 'queue-unsupported');
    if (!this.canUseDesktopQueue() || !clientUserMessageId || !this.ready || original?.id !== threadId ||
        !original.path || !original.cwd || (!conflict.desktopOwned && writerConflictId(conflict) !== threadId)) {
      throw this.ownerUnavailable(threadId);
    }
    const server = this.server, session = this.queueUnsupportedServers;
    const available = () => this.ready && server === this.server && session === this.queueUnsupportedServers &&
      !this.ownedThreads.has(threadId) && !this.sharedThreads.has(threadId);
    // A stale in-progress turn alone cannot identify a shared writer. Recheck
    // thread identity and permissions after the potentially slow process probe.
    const activeWriter = conflict.desktopOwned === true && original.status?.type === 'active';
    const confirmedWriter = writerConflictId(conflict) === threadId || activeWriter;
    let verified = false;
    const probe = this.desktopQueueProbe;
    for (let attempt = 0; attempt < 2; attempt++) {
      if (attempt) {
        await new Promise(resolve => setTimeout(resolve, this.options.ownerRetryDelayMs ?? 250));
        if (!available() || this.desktopQueueProbe !== probe) throw this.ownerUnavailable(threadId, 'thread-changed');
      }
      try { verified = await probe({ confirmedWriter }); } catch { verified = false; }
      if (verified === true || !confirmedWriter || !available()) break;
    }
    if (!available()) throw this.ownerUnavailable(threadId, 'thread-changed');
    let thread;
    try {
      ({ thread } = await server.request('thread/read', { threadId, includeTurns: false }));
    } catch { throw this.ownerUnavailable(threadId, 'queue-unavailable'); }
    if (!available() || thread?.id !== threadId || thread.path !== original.path || thread.cwd !== original.cwd ||
        [thread, original].some(t => (t.hostId ?? 'local') !== 'local' || t.canAcceptDirectInput === false || t.ephemeral || t.archived)) throw this.ownerUnavailable(threadId, 'thread-changed');
    if ((args.model && args.model !== thread.model) || (args.thinking && args.thinking !== thread.reasoningEffort)) {
      throw notSubmitted(new Error('排队消息沿用电脑的模型和推理设置。请先在电脑上确认设置，再发送。'));
    }
    const queue = await this.readServerQueuedMessages(threadId, 'local');
    if (!available()) throw this.ownerUnavailable(threadId, 'thread-changed');
    if (!queue) throw this.ownerUnavailable(threadId, this.serverQueueUnsupported ? 'queue-unsupported' : 'queue-unavailable');
    // A read-only receipt for this exact submission survives a desktop exit.
    // Never enqueue a second copy to recover a missing acknowledgement.
    const matches = queue.filter(m => m?.clientUserMessageId === clientUserMessageId);
    if (matches.length) {
      const [existing] = matches;
      if (matches.length !== 1 || !existing.id || (existing.threadId != null && existing.threadId !== threadId)) {
        throw Object.assign(new Error('无法核对原消息的排队结果，请勿重复发送。'), { uncertain: true });
      }
      return { threadId, queued: true, queuedSubmissionId: existing.id };
    }
    if (activeWriter && thread.status?.type !== 'active') throw this.ownerUnavailable(threadId, 'thread-changed');
    if (verified !== true) throw this.ownerUnavailable(threadId, 'desktop-not-verified');
    return this.addToQueue(server, threadId, input, clientUserMessageId);
  }
  async addToQueue(server, threadId, input, clientUserMessageId, explicit = false) {
    try {
      const { queuedSubmission } = await server.request('thread/queue/add', { threadId, input, clientUserMessageId });
      if (queuedSubmission?.id && queuedSubmission.clientUserMessageId === clientUserMessageId) {
        return { threadId, queued: true, queuedSubmissionId: queuedSubmission.id };
      }
    } catch (error) {
      if (!error.uncertain && methodUnavailable(error, 'thread/queue/add')) {
        this.queueWriteUnsupported.add(server);
        if (!explicit) throw this.ownerUnavailable(threadId, 'queue-unsupported');
        throw notSubmitted(new Error('当前 Codex 不支持排队，草稿已保留。请重新选择发送方式。'));
      }
      if (error.notSubmitted || (!error.uncertain && [-32600, -32601, -32602].includes(error.code))) throw this.ownerUnavailable(threadId, 'queue-unavailable');
    }
    const receipt = await this.confirmMessage({ threadId, clientUserMessageId });
    if (receipt) return receipt;
    throw Object.assign(new Error('正在确认电脑是否已接收这条消息，请勿重复发送。'), { uncertain: true });
  }
  activeSubmissionTurn(state) {
    if (state.status?.type !== 'active' || state.canAcceptDirectInput === false || state.ephemeral || state.archived) return null;
    const last = state.turns.at(-1);
    return last?.status === 'inProgress' && typeof last.id === 'string' ? last.id : null;
  }
  async submitActive(args, input) {
    const { threadId, expectedTurnId, clientUserMessageId, mode } = args;
    const server = this.serverFor(threadId);
    const available = () => this.ready && server === this.serverFor(threadId) && !server.closing &&
      (this.ownedThreads.has(threadId) || (this.sharedThreads.has(threadId) && this.sharedDesktop === server));
    // Never acquire another writer, resume the thread or fall back to turn/start.
    try {
      if (!available() || !clientUserMessageId || !expectedTurnId || !['queue', 'steer'].includes(mode)) throw this.ownerUnavailable(threadId);
      if (mode === 'queue') {
        const queue = await this.readServerQueuedMessages(threadId, 'local');
        if (!queue || this.queueWriteUnsupported.has(server)) throw new Error('无法确认电脑的排队状态，消息未发送。');
        const existing = queue.find(m => m.id && m.clientUserMessageId === clientUserMessageId);
        if (existing) return { threadId, queued: true, queuedSubmissionId: existing.id };
      }
      const state = await this.storedState(threadId, server);
      if (!available() || this.activeSubmissionTurn(state) !== expectedTurnId) throw new Error('当前任务已变化，消息未发送。请核对对话后再发。');
    } catch (error) { throw notSubmitted(error); }
    if (mode === 'queue') return this.addToQueue(server, threadId, input, clientUserMessageId, true);
    return server.request('turn/steer', { threadId, expectedTurnId, input, clientUserMessageId });
  }
  async sendMessageLocked(args, explicit = false, allowLaunch = false) {
    let threadId, text;
    try {
      if (!this.ready) throw new Error('Codex 连接已关闭，消息尚未发送。');
      threadId = string(args.threadId, '对话 ID', 200); text = (args.imagePaths?.length || args.files?.length) && !(args.text ?? args.prompt)?.trim() ? '' : string(args.text ?? args.prompt, '消息');
      if (args.hostId && args.hostId !== 'local') throw new Error('此连接仅支持本机对话。');
    } catch (error) { throw notSubmitted(error); }
    try { args = { ...args, files: [...(args.files ?? []), ...await this.workspace.references(args)] }; } catch (e) { throw notSubmitted(e); }
    const inputText=attachmentText(text,args.files);
    const input = [...(inputText ? [{ type: 'text', text:inputText, text_elements: [] }] : []), ...(args.imagePaths ?? []).map(path => ({ type: 'localImage', path }))];
    if (explicit) return this.submitActive(args, input);
    const shared = !this.ownedThreads.has(threadId) && await this.attachSharedThread(threadId);
    let sharedClient = shared ? this.sharedDesktop : null;
    if (!this.ready) throw notSubmitted(new Error('Codex 连接已关闭，消息尚未发送。'));
    let owner = !this.ownedThreads.has(threadId) && !shared ? await this.desktopOwner(threadId, 'local', { interactive: true }) : null;
    if (!owner && !shared) {
      try { await this.resume(threadId, { restoreIdle: !!this.options.verifyDesktopSocket, allowLaunch }); }
      catch (error) {
        // A refused resume has not submitted a turn. The desktop may have
        // opened the chat after discovery, or its IPC may just have reconnected.
        if (!writerConflict(error) && !error.desktopOwned) throw notSubmitted(error);
        owner = await this.desktopOwner(threadId, 'local', { recover: true });
        // The desktop may now own the chat on the shared server, even if the
        // pre-resume list was empty or its old socket was cooling down.
        if (!owner) {
          if (!await this.attachSharedThread(threadId, { recover: true, writerChanged: true })) return this.queueForDesktop(args, input, error);
          sharedClient = this.sharedDesktop;
        }
      }
    }
    if (owner) {
      let snapshot;
      try {
        if (args.model || args.thinking) {
          const result = await this.updateSettingsLocked({ threadId, ...(args.model ? { model: args.model } : {}), ...(args.thinking ? { reasoningEffort: args.thinking } : {}) }, owner);
          if (!result.verified) throw new Error(result.error ?? '模型设置尚未确认，消息尚未发送，请重试。');
        }
        const readCurrent = () => super.readThread({ threadId }, { owner, liveOnly: true, loadHistory: false, refresh: true });
        try { snapshot = await readCurrent(); }
        catch (error) {
          // Only retry the read. Once a turn is submitted we can only check its receipt.
          if (error.code !== 'DESKTOP_SNAPSHOT_TIMEOUT' || !this.ready) throw error;
          this.resetStalledIpc({ automatic: true });
          const currentOwner = await this.desktopOwner(threadId);
          if (!currentOwner || (currentOwner !== owner && (args.model || args.thinking))) throw this.ownerUnavailable(threadId);
          owner = currentOwner;
          try { snapshot = await readCurrent(); }
          catch { throw this.ownerUnavailable(threadId); }
        }
        if (snapshot.source !== 'desktop-live') throw new Error('桌面实时连接尚未恢复，消息尚未发送，请稍后重试。');
        checkContinuation(args, snapshot);
      } catch (error) { throw notSubmitted(error); }
      const clientUserMessageId = args.clientUserMessageId ?? randomUUID();
      let method, params;
      if (snapshot.thread.activeTurnId) {
        method = 'thread-follower-steer-turn';
        params = { conversationId: threadId, input, clientUserMessageId, restoreMessage: { id: clientUserMessageId, text, cwd: snapshot.thread.cwd, createdAt: Date.now(), context: { prompt: text, addedFiles: [], fileAttachments: (args.files ?? []).map(file => ({ label:file.name, path:file.path, fsPath:file.path })), ideContext: null, imageAttachments: (args.imagePaths ?? []).map(path => ({ path })), workspaceRoots: snapshot.thread.cwd ? [snapshot.thread.cwd] : [] } } };
      } else {
        method = 'thread-follower-start-turn';
        params = { conversationId: threadId, turnStart: { request: { threadId, input, clientUserMessageId }, context: { inheritThreadSettings: true } } };
      }
      try { return (await this.request(method, params, { targetClientId: owner })).result; }
      catch (error) {
        if (error.rejected && writerConflict(error)) throw notSubmitted(new Error('电脑会话占用暂未释放，消息尚未发送，请稍后重试。'));
        const receipt = await this.confirmMessage({ threadId, clientUserMessageId });
        if (receipt) return { ...receipt, recovered: true };
        error.uncertain = true; throw error;
      }
    }
    let state;
    if (!this.ownedThreads.has(threadId) && !this.sharedThreads.has(threadId)) throw notSubmitted(new Error('Codex 共享连接已断开，消息尚未发送。'));
    try {
      if (this.sharedThreads.has(threadId) && (args.model || args.thinking)) {
        const result = await this.updateSettingsLocked({ threadId, ...(args.model ? { model: args.model } : {}), ...(args.thinking ? { reasoningEffort: args.thinking } : {}) });
        if (!result.verified) throw new Error('模型设置尚未确认，消息尚未发送。');
      }
    } catch (error) { throw notSubmitted(error); }
    const server = sharedClient ?? this.serverFor(threadId);
    if (args.expectedStoppedTurnId !== undefined) {
      const queue = await this.readServerQueuedMessages(threadId, 'local');
      if (!queue) throw notSubmitted(new Error('暂时无法确认排队状态，未发送“继续”。请稍后重试。'));
      if (queue.length) throw notSubmitted(new Error('已有消息排队，未重复发送“继续”。'));
    }
    try { state = await this.storedState(threadId, server); } catch (error) { throw notSubmitted(error); }
    if (state.id !== threadId || state.canAcceptDirectInput === false) throw this.ownerUnavailable(threadId);
    if (args.expectedStoppedTurnId !== undefined) checkContinuation(args, normalizeSnapshot(state));
    const active = state.status?.type === 'idle' ? null : state.turns.findLast(t => t.status === 'inProgress');
    if (state.turnsPagination?.hasLoadedOldest === false && !active && !['idle', 'notLoaded'].includes(state.status?.type)) {
      throw notSubmitted(new Error('暂时无法确认当前任务，消息尚未发送。请刷新后再试。'));
    }
    if (!this.ready || this.serverFor(threadId) !== server || (!this.ownedThreads.has(threadId) && !this.sharedThreads.has(threadId))) throw notSubmitted(new Error('Codex 共享连接已断开，消息尚未发送。'));
    const clientUserMessageId = args.clientUserMessageId ?? randomUUID();
    try {
      return active ? await server.request('turn/steer', { threadId, expectedTurnId: active.id, input, clientUserMessageId }) : await server.request('turn/start', { threadId, input, clientUserMessageId, ...(args.model ? { model: args.model } : {}), ...(args.thinking ? { effort: args.thinking } : {}) });
    } catch (error) {
      if (error.uncertain) {
        const receipt = await this.confirmMessage({ threadId, clientUserMessageId });
        if (receipt) return { ...receipt, recovered: true };
      }
      // A shared backend may have accepted the turn before its proxy closed.
      // Never switch transports or replay a submitted mutation here.
      throw error;
    }
  }
  async createThread(args) {
    let text, title, cwd, project, sharedClient;
    try {
      if (!this.ready) throw new Error('Codex 尚未连接，请先连接电脑。');
      text = (args.imagePaths?.length || args.files?.length) && !(args.text ?? args.prompt)?.trim() ? '' : string(args.text ?? args.prompt, '消息');
      title = args.title ? string(args.title, '标题', 200) : text.trim().split('\n')[0].slice(0, 80) || (args.files?.length ? '文件对话' : '图片对话');
      if (args.projectId) {
        project = (await this.listProjects()).projects.find(p => p.projectId === args.projectId);
        if (!project?.path) throw new Error('项目不存在，请刷新后重试。');
      }
      sharedClient = await this.connectSharedDesktop();
      if (!sharedClient && this.options.verifyDesktopSocket && await this.options.desktopControlState?.() === 'connected') {
        const client = await this.connectSharedDesktop({ recover: true, writerChanged: true });
        if (!client?.controlSocket || !await this.options.verifyDesktopSocket(client.controlSocket) ||
            this.sharedDesktop !== client) throw new Error('跨端同步连接已变化，请刷新后重试。');
        sharedClient = client;
      }
      // New chats use the authenticated App Server even when a desktop build
      // no longer provides private IPC. IPC only refreshes the older sidebar.
      if (!sharedClient) try { await this.ensureDesktopIpc(this.timeoutMs); } catch {}
      if (!this.ready) throw new Error('Codex 连接已关闭，对话尚未创建。');
      // The desktop recognizes dated Documents/Codex workspaces as independent
      // chats. The old undated Pocket folder was mistaken for an unknown project.
      cwd = project?.path ?? path.join(this.options.projectlessDirectory ?? path.join(os.homedir(), 'Documents', 'Codex'), new Date().toISOString().slice(0, 10), `pocket-${randomUUID()}`);
      if (!project) mkdirSync(cwd, { recursive: true });
    } catch (error) { error.notSubmitted = true; throw error; }
    let result, server;
    try {
      server = sharedClient ?? await this.createThreadServer();
    } catch (error) { error.notSubmitted = true; throw error; }
    try {
      if (!this.ready || (sharedClient && sharedClient !== this.sharedDesktop)) throw notSubmitted(new Error('Codex 连接已关闭，对话尚未创建。'));
      result = await server.request('thread/start', { cwd, threadSource: 'user', ...(project ? { projectId: project.canonicalProjectId ?? project.projectId } : {}), ...(args.model ? { model: args.model } : {}) });
      const threadId = result.thread.id;
      if (sharedClient) this.sharedThreads.add(threadId);
      else { this.threadServers.set(threadId, server); this.ownedThreads.add(threadId); this.scheduleRelease(threadId); }
      this.createdThreads.add(threadId); this.rememberSettings(result);
      const turn = await this.withThread(threadId, async () => {
        await server.request('thread/name/set', { threadId, name: title });
        return server.request('turn/start', { threadId, input: [...(attachmentText(text,args.files) ? [{ type: 'text', text:attachmentText(text,args.files), text_elements: [] }] : []), ...(args.imagePaths ?? []).map(path => ({ type: 'localImage', path }))], ...(args.clientUserMessageId ? { clientUserMessageId: args.clientUserMessageId } : {}), ...(args.thinking ? { effort: args.thinking } : {}) });
      });
      this.announceThread(threadId);
      const timer = setTimeout(() => { this.catalogRefreshTimers.delete(threadId); this.announceThread(threadId); }, 1000);
      this.catalogRefreshTimers.set(threadId, timer);
      return { threadId, hostId: 'local', ...turn };
    } catch (error) {
      if (!result && server !== this.server && server !== sharedClient) server.close();
      // Once thread/start succeeded the overall create is already submitted,
      // even if the first message could not be written. Retrying the whole
      // create would otherwise leave a second conversation behind.
      if (result) { error.notSubmitted = false; error.uncertain = true; }
      else if (!error.notSubmitted) error.uncertain = true;
      throw error;
    }
  }
  async updateSettings(args) {
    const result = await this.withThread(args.threadId, () => this.updateSettingsLocked(args));
    try { await this.releaseThread(args.threadId); } catch { /* Retain ownership if release was not confirmed. */ }
    return result;
  }
  async confirmSettings(args) {
    if (!this.ready || (args.hostId !== undefined && args.hostId !== 'local') || Object.hasOwn(args, 'permissionMode')) return null;
    const threadId = string(args.threadId, '对话 ID', 200);
    if (!this.sharedThreads.has(threadId) && !this.ownedThreads.has(threadId)) return super.confirmSettings(args);
    // A receipt lookup must never resume a thread, acquire a writer, or merge
    // cached next-turn settings into a fresh but unrelated history record.
    const server = this.serverFor(threadId);
    if (!this.controlsQueue(threadId, server)) return null;
    const response = await server.request('thread/read', { threadId, includeTurns: false });
    const thread = response.thread;
    if (!this.controlsQueue(threadId, server) || thread?.id !== threadId || response.live === false ||
        thread.live === false || thread.archived || thread.source === 'desktop-history-summary' ||
        (thread.hostId ?? 'local') !== 'local' || !['idle','active'].includes(thread.status?.type)) return null;
    return confirmedModelSettings(args, thread, this.models);
  }
  async prepareLocalSettings(args, knownOwner) {
    if (!this.ready || (args.hostId !== undefined && args.hostId !== 'local')) throw new Error('电脑标识无效');
    const threadId = string(args.threadId, '对话 ID', 200);
    if (Object.keys(args).some(key => !['threadId','hostId','model','reasoningEffort','permissionMode','turnId'].includes(key))) throw new Error('不支持的设置字段');
    if (Object.hasOwn(args, 'turnId')) string(args.turnId, '任务 ID', 256);
    // Reject invalid changes before they can open a desktop or load a tab.
    const settings = {};
    if (Object.hasOwn(args, 'model')) { if (!this.models.some(m => m.id === args.model)) throw new Error('模型不可用'); settings.model = args.model; }
    if (Object.hasOwn(args, 'reasoningEffort')) {
      if (args.reasoningEffort !== null && !this.models.some(m => (!settings.model || m.id === settings.model) &&
          m.reasoningEfforts.includes(args.reasoningEffort))) throw new Error('思考强度不可用');
      settings.effort = args.reasoningEffort;
    }
    if (Object.hasOwn(args, 'permissionMode')) { if (typeof args.permissionMode !== 'string' || !Object.hasOwn(modes, args.permissionMode)) throw new Error('权限模式无效'); Object.assign(settings, modes[args.permissionMode]); }
    if (!Object.keys(settings).length) throw new Error('没有要修改的设置');
    if (!this.ownedThreads.has(threadId) && !await this.attachSharedThread(threadId, { recover: !!args.turnId })) {
      const owner = knownOwner ?? await this.desktopOwner(threadId, args.hostId, { interactive: true });
      if (owner) return { owner };
      if (args.turnId) throw new Error('对话控制连接不可用');
    }
    // A turn-specific action must not load an idle tab in between the
    // initial join and checking that exact turn. Its writer is already known.
    try {
      if (!args.turnId) await this.resume(threadId, { restoreIdle: !!this.options.verifyDesktopSocket, allowLaunch:true });
    } catch (error) {
      // Discovery and joining an existing writer are safe before the first
      // settings write. Never retry the update itself or take over a live turn.
      if (writerConflictId(error) !== threadId && !error.desktopOwned) throw error;
      const owner = await this.desktopOwner(threadId, 'local', { recover: true });
      if (owner) return { owner };
      if (!await this.attachSharedThread(threadId, { recover: true, writerChanged: true })) {
        throw new Error('对话控制连接不可用');
      }
    }
    if (!settings.model && settings.effort != null) {
      const current = this.states.get(threadId)?.latestThreadSettings?.model;
      if (!this.models.find(m => m.id === current)?.reasoningEfforts.includes(settings.effort)) throw new Error('思考强度不可用');
    }
    return { server: this.serverFor(threadId), settings };
  }
  async updateSettingsLocked(args, knownOwner) {
    const { owner, server, settings } = await this.prepareLocalSettings(args, knownOwner)
      .catch(async error => {
        const refusal = settingsNotSubmitted(error);
        if (refusal.message === '对话控制连接不可用') {
          refusal.desktopPlatform = this.options.platform ?? process.platform;
          let status = error.controlState;
          if (!status && this.options.desktopControlState) {
            try { status = await this.options.desktopControlState(); } catch { status = 'unconfirmed'; }
          }
          refusal.controlState = status === 'connected' ? 'unavailable' :
            ['running','unconfirmed','unavailable','open-failed'].includes(status) ? status : 'unsupported';
        }
        throw refusal;
      });
    if (owner) {
      // The legacy desktop follower can save thread defaults only.
      const { turnId, ...defaults } = args;
      if (turnId) {
        const live = await super.readThread({ threadId: args.threadId }, { owner, liveOnly: true, refresh: true, loadHistory: false })
          .catch(error => { throw settingsNotSubmitted(error); });
        if (live.thread.id !== args.threadId || live.thread.activeTurnId !== turnId) throw settingsNotSubmitted(new Error('当前任务已变化'));
      }
      const result = await super.updateSettings(defaults, { owner });
      return turnId ? { ...result, activeTurn: 'unsupported' } : result;
    }
    if (args.turnId) {
      const state = await this.storedState(args.threadId, server).catch(error => { throw settingsNotSubmitted(error); });
      const last = state.turns.at(-1);
      if (state.status?.type !== 'active' || state.archived || state.ephemeral ||
          last?.id !== args.turnId || last.status !== 'inProgress') throw settingsNotSubmitted(new Error('当前任务已变化'));
    }
    if (!this.controlsQueue(args.threadId, server)) throw notSubmitted(new Error('Codex 连接已关闭，设置尚未发送。'));
    await server.request('thread/settings/update', { threadId: args.threadId, ...settings });
    // Resume reads the server's persisted next-turn settings, without overrides.
    const response = await server.request('thread/resume', { threadId: args.threadId, excludeTurns: true })
      .catch(() => { throw Object.assign(new Error('电脑已接收设置，暂时无法重新读取。请刷新对话核对。'), { uncertain: true }); });
    if (!this.controlsQueue(args.threadId, server) || response.thread?.id !== args.threadId || (response.thread.hostId ?? 'local') !== 'local') throw protocolMismatch();
    this.rememberSettings(response);
    const current = normalizeThreadSettings({ latestThreadSettings: this.states.get(args.threadId).latestThreadSettings });
    const verified = (!args.model || current.model === args.model) && (!Object.hasOwn(args, 'reasoningEffort') ||
      (response.reasoningEffort !== undefined && current.reasoningEffort === args.reasoningEffort)) && (!args.permissionMode || current.permissionMode === args.permissionMode);
    const result = { threadId: args.threadId, hostId: 'local', applied: true, verified, settings: current, appliesTo: 'subsequent-turns' };
    if (!verified || !args.turnId || (!settings.model && !settings.effort)) return result;
    // Codex atomically checks BOTH ids. It can change later steps, never an
    // in-flight inference, its sandbox, or an approval already on screen.
    // A failed second write must not undo or replay the verified first one.
    const target = { threadId: args.threadId, turnId: args.turnId };
    if (settings.model) target.model = settings.model;
    if (settings.effort) target.effort = settings.effort;
    try {
      const live = await server.request('turn/settings/update', target);
      if (!this.controlsQueue(args.threadId, server)) return { ...result, activeTurn: 'unconfirmed' };
      if (live?.status === 'applied') return { ...result, activeTurn: 'applied', turnId: args.turnId };
      if (live?.status === 'targetUnavailable') return { ...result, activeTurn: 'ended' };
    } catch (error) {
      // A different tool review requirement is a definitive refusal for
      // this turn. Keep the verified defaults without retrying the mutation.
      const reviewMismatch = error.code === -32600 &&
        error.message === 'the destination changes the admitted node REPL review requirement';
      if (!error.uncertain && (methodUnavailable(error, 'turn/settings/update') ||
          reviewMismatch || error.message?.includes('step_model_switching'))) return { ...result, activeTurn: 'unsupported' };
    }
    return { ...result, activeTurn: 'unconfirmed' };
  }
  onServerEvent({ method, params }, source = this.server) {
    this.extensions?.onEvent({method,params});
    const threadId = params?.threadId ?? params?.thread?.id;
    if (method === 'thread/settings/updated') {
      const state = this.states.get(threadId), settings = params.threadSettings;
      if (!state || !this.controlsQueue(threadId, source) || !settings || typeof settings !== 'object' || Array.isArray(settings)) return;
      // A writer can publish just the changed field. An old profile must
      // never mask a newly supplied permissions string or custom sandbox.
      const next = { ...state.latestThreadSettings };
      if (['activePermissionProfile','permissions','sandboxPolicy','sandbox'].some(key => Object.hasOwn(settings,key))) {
        delete next.activePermissionProfile; delete next.permissions; delete next.sandboxPolicy;
      }
      if (Object.hasOwn(settings,'reasoningEffort')) next.effort = settings.reasoningEffort;
      if (Object.hasOwn(settings,'sandbox')) next.sandboxPolicy = settings.sandbox;
      state.latestThreadSettings = { ...next, ...settings };
    }
    if(method==='serverRequest/resolved')for(const [key,request]of this.approvals)if(String(request.id)===String(params?.requestId)&&request.params?.threadId===threadId){this.approvals.delete(key);this.approvalServers.delete(key);}
    if (threadId && (method === 'turn/completed' || (method === 'thread/status/changed' && params?.status?.type === 'idle'))) this.wakeThreadManagement(threadId);
    if (method === 'thread/status/changed' && this.ownedThreads.has(threadId)) this.scheduleRelease(threadId, 0, params?.status?.type === 'idle');
    if (method === 'turn/completed' && (this.ownedThreads.has(threadId) || this.sharedThreads.has(threadId))) {
      for (const [id, request] of this.approvals) if (request.params?.threadId === threadId) { this.approvals.delete(id); this.approvalServers.delete(id); }
      if (this.ownedThreads.has(threadId)) this.scheduleRelease(threadId, 0, true);
    }
    if (!threadId || (!this.ownedThreads.has(threadId) && !this.sharedThreads.has(threadId)) || this.refreshTimers.has(threadId)) return;
    const timer = setTimeout(async () => {
      this.refreshTimers.delete(threadId);
      try {
        const data = await this.readThread({ threadId });
        if (!this.ownedThreads.has(threadId) && !this.sharedThreads.has(threadId)) return;
        this.emit('event', { type: 'thread.updated', threadId, data });
        if (this.ownedThreads.has(threadId)) await this.ownerBridge.publish(threadId);
      } catch {}
    }, 150);
    this.refreshTimers.set(threadId, timer);
  }
  onServerRequest(message, server = this.server) {
    if (!APPROVAL_METHODS.has(message.method)) {
      server.send({ id: message.id, error: { code: -32601, message: 'Codex Pocket does not support this request type.' } }); return;
    }
    const threadId = message.params?.threadId;
    if (!threadId || message.id == null) return;
    const key = `${threadId}:${message.id}`;
    if (!pendingRequest(message, threadId)) {
      // A closed replay may retire a prior request only on its original connection.
      if (this.approvalServers.get(key) !== server) return;
      this.approvals.delete(key);
      this.approvalServers.delete(key);
    } else {
      this.approvals.set(key, { ...message });
      this.approvalServers.set(key, server);
    }
    this.onServerEvent({ params: message.params });
  }
  saveThreadManagement(threadId, entry) {
    const next = new Map(this.threadManagement);
    next.delete(threadId);
    if (entry) next.set(threadId, entry);
    const completed = [...next].filter(([, value]) => value.phase === 'done');
    for (const [id] of completed.slice(0, Math.max(0, completed.length - 128))) next.delete(id);
    if (this.threadManagementPath) {
      const temporary = `${this.threadManagementPath}.${randomUUID()}.tmp`;
      try {
        mkdirSync(path.dirname(temporary), { recursive: true, mode: 0o700 });
        writeFileSync(temporary, JSON.stringify([...next]), { flag: 'wx', mode: 0o600, flush: true });
        renameSync(temporary, this.threadManagementPath);
      } catch (error) {
        throw new Error('电脑无法保存待处理的对话操作，请检查连接器本地存储。', { cause: error });
      } finally { try { rmSync(temporary, { force: true }); } catch {} }
    }
    this.threadManagement = next;
    if (!isPendingManagement(entry)) this.managementWakeups.delete(threadId);
  }
  wakeOnRuntimeChange(threadId, previous, next) {
    if (previous?.status !== next.status && ['idle', 'notLoaded'].includes(next.status)) this.wakeThreadManagement(threadId);
  }
  wakeThreadManagement(threadId) {
    const ids = threadId === undefined ? this.threadManagement.keys() : [threadId];
    for (const id of ids) if (isPendingManagement(this.threadManagement.get(id))) this.managementWakeups.add(id);
    this.scheduleThreadManagement();
  }
  managementDueAt(threadId, entry) {
    return this.managementWakeups.has(threadId) ? 0 : entry.retryAt ?? 0;
  }
  scheduleThreadManagement() {
    const limit = 4;
    let dueAt = Infinity;
    if (this.ready && this.managementInFlight.size < limit) {
      for (const [id, entry] of this.threadManagement) {
        if (isPendingManagement(entry) && !this.managementInFlight.has(id)) dueAt = Math.min(dueAt, this.managementDueAt(id, entry));
      }
    }
    if (this.managementTimer && dueAt === this.managementTimerAt) return;
    clearTimeout(this.managementTimer); this.managementTimer = null; this.managementTimerAt = dueAt;
    if (!Number.isFinite(dueAt)) return;
    this.managementTimer = setTimeout(() => {
      this.managementTimer = null;
      void this.retryThreadManagement({ dueOnly: true });
    }, Math.max(0, dueAt - Date.now()));
    this.managementTimer.unref?.();
  }
  async retryThreadManagement({ dueOnly = false } = {}) {
    if (!this.ready) return;
    const generation = this.managementGeneration;
    const pending = [...this.threadManagement].filter(([id, entry]) =>
      isPendingManagement(entry) && !this.managementInFlight.has(id) && (!dueOnly || this.managementDueAt(id, entry) <= Date.now()));
    pending.sort(([a, entryA], [b, entryB]) => this.managementDueAt(a, entryA) - this.managementDueAt(b, entryB));
    const running = pending.slice(0, Math.max(0, 4 - this.managementInFlight.size)).map(async ([threadId, saved]) => {
      this.managementInFlight.add(threadId);
      this.managementWakeups.delete(threadId);
      try {
        await this.withThread(threadId, async () => {
          if (!this.ready || generation !== this.managementGeneration || this.threadManagement.get(threadId) !== saved) return;
          const result = await this.executeThreadManagement(threadId, saved, generation);
          if (result.pending && result.managementReason && result.managementReason !== managementReason(saved) && this.ready && generation === this.managementGeneration) {
            this.emit('event', { type: 'catalog.updated' });
          }
        });
      } catch {
        // Preserve the saved operation on connection or storage failures;
        // don't spin on the same expired deadline if local storage is down.
        const entry = this.threadManagement.get(threadId);
        if (generation === this.managementGeneration && isPendingManagement(entry)) entry.retryAt = Date.now() + 3000;
      } finally {
        this.managementInFlight.delete(threadId);
        this.scheduleThreadManagement();
      }
    });
    this.scheduleThreadManagement();
    await Promise.all(running);
  }
  pendingThreadManagement(threadId, entry, phase, reason) {
    const failures = Math.min((entry.failures ?? 0) + 1, 8);
    const interval = this.options.managementRetryMs ?? 500;
    const retryAt = Date.now() + Math.min(interval * 2 ** (failures - 1), this.options.managementRetryMaxMs ?? Math.max(interval, 3000));
    const next = { ...entry, phase, reason, failures, retryAt };
    this.saveThreadManagement(threadId, next);
    this.scheduleThreadManagement();
    return { threadId, pending: true, verified: false, managementReason: managementReason(next) };
  }
  async managementReached(threadId, action, acknowledged) {
    if (action === 'thread.delete') {
      // A state-db list may omit an existing rollout. For an uncertain RPC,
      // require a specific not-found response, never a timeout or disconnect.
      try {
        await this.server.request('thread/read', { threadId, includeTurns: false });
        return false;
      } catch (error) {
        if (!missingThread(error, threadId)) return false;
      }
      if (!acknowledged && (await this.localCatalog()).threads.some(t => t.id === threadId)) return false;
    }
    const query = { useStateDbOnly: true, modelProviders: [], includedThreadIds: [threadId] };
    const [active, archived] = await Promise.all([false, true].map(archived => this.server.pages('thread/list', { ...query, archived })));
    const isActive = active.some(t => t.id === threadId), isArchived = archived.some(t => t.id === threadId);
    return action === 'thread.delete' ? !isActive && !isArchived : action === 'thread.archive' ? isArchived && !isActive : isActive && !isArchived;
  }
  desktopManagementClient() {
    if ((this.options.platform ?? process.platform) === 'win32') return this.sharedDesktopClient();
    const controlSocket = localControlSocket(this.options.codexHome ?? localCodexHome(this.options.env));
    if (!controlSocket) return null;
    return new AppServerClient({ ...this.options, controlSocket, timeoutMs: Math.min(this.options.timeoutMs ?? 2000, 2000) });
  }
  invalidateManagedThread(threadId, deleted) {
    // Archive unloads the thread in Codex. A restored tab must subscribe
    // again, even when the same server connection and thread ID survive.
    if (this.sharedThreads.has(threadId)) this.forgetSharedThread(threadId, this.sharedDesktop);
    this.joiningApprovals.delete(threadId);
    for (const timers of [this.catalogRefreshTimers, this.refreshTimers, this.releaseTimers]) {
      if (timers === this.releaseTimers && this.ownedThreads.has(threadId)) continue;
      clearTimeout(timers.get(threadId)); timers.delete(threadId);
    }
    for (const [key, request] of this.approvals) if (request.params?.threadId === threadId) {
      this.approvals.delete(key); this.approvalServers.delete(key);
    }
    this.states.delete(threadId); this.snapshots.delete(`local:${threadId}`); this.owners.delete(`local:${threadId}`); this.subscriptions.delete(`local:${threadId}`);
    this.runtimeInvalidations?.add(threadId);
    if (this.runtimeCache.delete(threadId)) {
      this.runtimeSequence++;
      this.emit('event', this.runtimeSnapshot());
    }
    if (deleted) { this.createdThreads.delete(threadId); this.largeHistories.delete(threadId); }
  }
  onDesktopManagement({ method, params }) {
    const action = nativeManagementEvents.get(method), threadId = params?.threadId;
    if (!this.ready || !action || typeof threadId !== 'string' || !threadId) return;
    const pending = this.threadManagement.get(threadId);
    if (isPendingManagement(pending)) {
      // Our own operations still require authoritative catalog readback.
      this.wakeThreadManagement(threadId); return;
    }
    this.invalidateManagedThread(threadId, action === 'thread.delete');
    this.emit('event', { type: 'thread.managed', action, threadId, deleted: action === 'thread.delete', archived: action === 'thread.archive', verified: true });
  }
  startDesktopManagementMonitor() {
    if (!process.getuid || this.desktopManagementMonitor) return;
    const monitor = { client: null, timer: null };
    this.desktopManagementMonitor = monitor;
    const retry = () => {
      if (this.desktopManagementMonitor !== monitor) return;
      monitor.timer = setTimeout(connect, 2500); monitor.timer.unref?.();
    };
    const connect = async () => {
      if (this.desktopManagementMonitor !== monitor) return;
      let client;
      try { client = this.desktopManagementClient(); } catch {}
      if (!client) { retry(); return; }
      monitor.client = client;
      const disconnected = () => {
        if (monitor.client !== client) return;
        monitor.listening = false; monitor.client = null; client.close(); retry();
      };
      client.once('disconnect', disconnected);
      client.on('notification', message => {
        if (this.desktopManagementMonitor === monitor && monitor.client === client) this.onDesktopManagement(message);
      });
      try {
        await client.connect();
        if (monitor.client === client) monitor.listening = true;
      } catch { disconnected(); }
    };
    void connect();
  }
  stopDesktopManagementMonitor() {
    const monitor = this.desktopManagementMonitor;
    this.desktopManagementMonitor = null;
    if (!monitor) return;
    clearTimeout(monitor.timer); monitor.client?.close();
  }
  async archiveWaitReason(server, threadId) {
    // Codex accepts archive even on its own active writer and interrupts the
    // turn. Check that writer, not a cached list or a separate reader.
    if (this.hasPendingApproval(threadId)) return 'writer-busy';
    let thread;
    try {
      ({ thread } = await server.request('thread/read', { threadId, includeTurns: false }));
    } catch (error) {
      if (missingThread(error, threadId)) throw error;
      return writerConflict(error) ? 'writer-busy' : 'retrying';
    }
    if (thread?.id !== threadId) return 'retrying';
    if (threadHasActiveWork(thread) || awaitingApproval(thread.status) || this.hasPendingApproval(threadId)) return 'writer-busy';
    // notLoaded is normal on the catalog reader. A separate writer can still
    // refuse this request, in which case we check the desktop itself below.
    return ['idle', 'notLoaded', 'systemError'].includes(thread.status?.type) ? null : 'retrying';
  }
  async executeThreadManagement(threadId, entry, generation) {
    const { action } = entry;
    const deleted = action === 'thread.delete', archived = action === 'thread.archive';
    const method = action.replace('.', '/');
    const current = () => this.ready && this.managementGeneration === generation;
    const pending = () => ({ threadId, pending: true, verified: false });
    if (!current()) return pending();
    if (entry.phase === 'waiting') {
      const owner = this.serverFor(threadId);
      const submit = async server => {
        if (archived) {
          const reason = await this.archiveWaitReason(server, threadId);
          if (!current()) return pending();
          if (reason) return this.pendingThreadManagement(threadId, entry, 'waiting', reason);
        }
        // Save only at the mutation boundary. An interrupted read-only probe
        // is safe to retry; an uncertain mutation may only be read back.
        const attempt = { ...entry, phase: 'verify' };
        this.saveThreadManagement(threadId, attempt);
        entry = attempt;
        await server.request(method, { threadId });
      };
      try {
        try {
          // A Pocket-owned thread goes to its own writer. Never resume a
          // second writer while trying to delete or archive the thread.
          const waiting = await submit(owner);
          if (waiting) return waiting;
        } catch (error) {
          if (!writerConflict(error) || this.ownedThreads.has(threadId) || !current()) throw error;
          let desktop;
          try { desktop = this.desktopManagementClient(); } catch { throw error; }
          if (!desktop) throw error;
          try {
            // The first server definitively refused the mutation.
            const rejected = { ...entry, phase: 'waiting' };
            this.saveThreadManagement(threadId, rejected);
            entry = rejected;
            let loaded;
            try {
              await desktop.connect();
              loaded = await desktop.pages('thread/loaded/list');
            } catch { throw error; }
            // A socket's existence isn't proof: Desktop may be using stdio.
            if (!loaded.includes(threadId) || !current()) throw error;
            const waiting = await submit(desktop);
            if (waiting) return waiting;
          } finally {
            // Disconnect only this client; the daemon and desktop stay online.
            desktop.close();
          }
        }
        if (!current()) return pending();
        entry = { ...entry, acknowledged: true };
        this.saveThreadManagement(threadId, entry);
      } catch (error) {
        if (!current()) return pending();
        if (writerConflict(error) || error.notSubmitted) {
          // Some builds refuse management even on the owning worker. Try to
          // release only our own idle writer on the normal handoff path.
          const result = this.pendingThreadManagement(threadId, entry, 'waiting', writerConflict(error) ? 'writer-busy' : 'retrying');
          if (this.ownedThreads.has(threadId)) this.scheduleRelease(threadId, 0, true);
          return result;
        }
        if (deleted && missingThread(error, threadId)) {
          // Check both catalogs before treating an already absent ID as done.
        } else if (!error.uncertain && Number.isInteger(error.code)) {
          // The API may reject an archive/restore that another client already
          // applied. Reconcile once before surfacing a definite failure.
          let reached = false;
          try { reached = await this.managementReached(threadId, action, false); } catch {}
          if (!current()) return pending();
          if (!reached) {
            this.saveThreadManagement(threadId, { ...entry, phase: 'failed' });
            this.emit('event', { type: 'catalog.updated' });
            return { threadId, verified: false, failed: true, error: '电脑上的 Codex 未能完成这次对话操作。你可以重试。' };
          }
        }
      }
    }
    let verified = false;
    try { verified = await this.managementReached(threadId, action, entry.acknowledged); } catch {}
    if (!current()) return pending();
    if (!verified) return this.pendingThreadManagement(threadId, entry, 'verify');
    if (this.ownedThreads.has(threadId)) {
      try { await this.closeThreadWriter(threadId); } catch { this.scheduleRelease(threadId, 0, true); }
      if (!current()) return pending();
    }
    this.saveThreadManagement(threadId, { action, phase: 'done' });
    this.invalidateManagedThread(threadId, deleted);
    const desktopNotified = this.announceThread(threadId, { removed: deleted || archived, cwd: entry.cwd });
    const result = { threadId, deleted, archived, verified: true, desktopNotified };
    this.emit('event', { type: 'thread.managed', action, ...result });
    this.emit('event', { type: 'catalog.updated' });
    return result;
  }
  async manageThread(action, args) {
    const threadId = string(args.threadId, '对话 ID', 200);
    const generation = this.managementGeneration;
    return this.withThread(threadId, async () => {
      if (!this.ready || generation !== this.managementGeneration) throw notSubmitted(new Error('电脑已断开，请重新连接。'));
      const pending = this.threadManagement.get(threadId);
      if (pending?.action === action && isPendingManagement(pending)) {
        this.scheduleThreadManagement();
        return { threadId, verified: false, pending: true, managementReason: managementReason(pending) };
      }
      // Permanent deletion dominates a pending archive or restore: it removes
      // the thread from either location and neither operation can recreate it.
      if (pending?.phase === 'verify' && (action !== 'thread.delete' || pending.action === 'thread.delete')) return { threadId, verified: false, pending: true, pendingAction: pending.action, managementReason: managementReason(pending) };
      const entry = { action, phase: 'waiting', cwd: typeof args.cwd === 'string' && args.cwd.length <= 4096 && !args.cwd.includes('\0') ? args.cwd : undefined };
      this.saveThreadManagement(threadId, entry);
      const result = await this.executeThreadManagement(threadId, entry, generation);
      if (result.pending && this.ready && generation === this.managementGeneration) this.emit('event', { type: 'catalog.updated' });
      return result;
    });
  }
  async renameThread(args) {
    const threadId=string(args.threadId,'对话 ID',200),name=string(args.name,'对话名称',60).trim();
    return this.withThread(threadId,async()=>{
      const metadata=(await this.listThreads({includeArchived:true})).threads.find(t=>t.id===threadId);
      await this.server.request('thread/name/set',{threadId,name});
      this.announceThread(threadId,{removed:metadata?.archived===true,cwd:metadata?.cwd});
      const {thread}=await this.server.request('thread/read',{threadId,includeTurns:false});
      this.emit('event',{type:'catalog.updated'});
      return {verified:thread.name===name,name:thread.name??name};
    });
  }
  async startReview(args) {
    const threadId=string(args.threadId,'对话 ID',200),target=args.target??{type:'uncommittedChanges'};
    const labels={uncommittedChanges:'审查当前工作区所有未提交的修改（含暂存、未暂存和新文件）。',baseBranch:`审查当前分支相对基础分支 ${target.branch??''} 的修改。`,commit:`审查提交 ${target.sha??''} 的修改。`,custom:target.instructions};
    if(!Object.hasOwn(labels,target.type))throw notSubmitted(new Error('审查类型无效'));
    if(target.type==='baseBranch')string(target.branch,'基础分支',200);
    if(target.type==='commit'&&!/^[a-f0-9]{7,64}$/i.test(target.sha??''))throw notSubmitted(new Error('提交 ID 无效'));
    const instruction=string(labels[target.type],'审查说明',10000);
    // Send through the current writer, including desktop-owned conversations.
    // This is the same turn/start workflow used by the installed desktop review UI.
    return this.sendMessage({...args,text:`请进行代码审查。${instruction}\n只报告可操作的问题，注明严重程度、文件与行号，解释影响并给出修复建议。不要直接修改文件。`,fileReferences:[],files:[],imagePaths:[]}, {allowLaunch:false});
  }
  async call(action, args = {}) {
    if (action === 'thread.settings.fork') throw notSubmitted(new Error('仅支持在原对话修改设置。'));
    if (action === 'thread.settings.update' && (!this.ready || (args.hostId !== undefined && args.hostId !== 'local'))) {
      throw notSubmitted(new Error(!this.ready ? 'Codex 尚未连接，设置尚未发送。' : '独立连接只支持本机 Codex。'));
    }
    if (!this.ready) throw new Error('Codex 尚未连接');
    if (args.hostId && args.hostId !== 'local') throw new Error('独立连接只支持本机 Codex。');
    if (['extensions.list','skill.read','skill.set','skill.save','skill.delete','plugin.list','plugin.install','plugin.uninstall','plugin.set','account.usage','mcp.list','mcp.login'].includes(action)) return this.extensions.call(action,args);
    if (action.startsWith('workspace.') || action.startsWith('git.')) return this.workspace.call(action,args);
    switch (action) {
      case 'threads.list': return this.listThreads(args);
      case 'projects.list': return this.listProjects();
      case 'models.list': return { models: this.models, source: 'codex-app-server' };
      case 'thread.read': {
        const snapshot = await this.readThread(args);
        if (args.includeContextUsage !== true || snapshot.thread.id !== args.threadId ||
            (snapshot.tokenUsage?.modelContextWindow > 0 && snapshot.tokenUsage?.last?.totalTokens != null)) return snapshot;
        // Reuse the path returned by this computer. A chat read should never
        // poll the account's quota endpoint or start a second thread/read.
        const usage = await this.extensions.storedTokens(args.threadId, this.states.get(args.threadId)?.path ?? null);
        return usage ? { ...snapshot, tokenUsage: usage } : snapshot;
      }
      case 'thread.rename': return this.renameThread(args);
      case 'review.start': return this.startReview(args);
      case 'message.send': return this.sendMessage(args);
      case 'message.submit': return this.withThread(args.threadId, () => this.sendMessageLocked(args, true));
      case 'queue.manage': return this.withThread(args.threadId, () => this.manageQueue(args));
      case 'thread.create': return this.createThread(args);
      case 'thread.settings.update': return this.updateSettings(args);
      case 'thread.archive': case 'thread.unarchive': case 'thread.delete': return this.manageThread(action, args);
      case 'turn.stop': {
        if (!this.ownedThreads.has(args.threadId) && !await this.attachSharedThread(args.threadId, { recover: true })) return super.call(action, args);
        const server = this.serverFor(args.threadId);
        const state = await this.storedState(args.threadId, server), turnId = state.turns.findLast(t => t.status === 'inProgress')?.id;
        if (!turnId || (args.turnId != null && args.turnId !== turnId)) throw notSubmitted(new Error('当前任务已变化，请刷新对话后再停止。'));
        if (!this.ready || this.serverFor(args.threadId) !== server) throw notSubmitted(new Error('Codex 连接已断开，停止请求尚未发送。'));
        return server.request('turn/interrupt', { threadId: args.threadId, turnId });
      }
      case 'approval.respond': {
        const key = `${args.threadId}:${args.requestId}`;
        const pending = this.approvals.get(key);
        if (!pending) {
          if (!this.snapshots.has(`local:${args.threadId}`) && [...this.approvals.values()].some(p => String(p.id) === String(args.requestId))) {
            throw notSubmitted(new Error('权限请求属于其他对话'));
          }
          return super.call(action, args);
        }
        checkApproval(pending, args);
        const result=approvalResponse(pending,args);
        const server = this.approvalServers.get(key);
        if (!server || server !== this.serverFor(args.threadId)) throw notSubmitted(new Error('审批连接已变化，请刷新对话后重新核对。'));
        server.send({ id: pending.id, result });
        this.approvals.delete(key); this.approvalServers.delete(key); this.onServerEvent({ params: pending.params }); return { submitted: true };
      }
      default: return super.call(action, args);
    }
  }
  close() {
    this.sharedGeneration++;
    if (this.sharedDesktop) this.disconnectSharedDesktop(this.sharedDesktop);
    this.sharedAttachments.clear(); this.sharedThreads.clear(); this.joiningApprovals.clear(); this.approvalServers.clear(); this.approvals.clear();
    this.managementGeneration++; clearTimeout(this.managementTimer); this.managementTimer = null; this.managementWakeups.clear();
    this.initializationAttempt = null;
    this.stopRuntimeMonitor();
    this.stopDesktopManagementMonitor();
    this.runtimeReader?.close(); this.runtimeRetryAt = 0;
    this.projectReader?.close();
    for (const timer of this.refreshTimers?.values() ?? []) clearTimeout(timer);
    this.refreshTimers?.clear(); this.server?.close(); this.ipcAvailable = false;
    for (const server of new Set(this.threadServers.values())) if (server !== this.server) server.close();
    this.threadServers.clear(); this.ownedThreads.clear();
    this.ownerBridge.reset();
    for (const timer of this.catalogRefreshTimers.values()) clearTimeout(timer);
    for (const timer of this.releaseTimers.values()) clearTimeout(timer);
    this.releaseTimers.clear(); this.catalogRefreshTimers.clear(); super.close();
  }
}
