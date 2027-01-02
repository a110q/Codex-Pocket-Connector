import http from 'node:http';
import { open } from 'node:fs/promises';
import https from 'node:https';
import { readFileSync, writeFileSync, mkdirSync, existsSync, realpathSync, statSync, lstatSync, openSync, readSync, closeSync, fstatSync } from 'node:fs';
import { dirname, resolve, basename, relative, extname, isAbsolute } from 'node:path';
import { fileURLToPath } from 'node:url';
import { randomUUID, X509Certificate } from 'node:crypto';
import { hostname, homedir } from 'node:os';
import { setImmediate as yieldToIO } from 'node:timers/promises';
import { DatabaseSync } from 'node:sqlite';
import QRCode from 'qrcode';
import { DesktopAdapter, settingsRejection } from './desktop-adapter.mjs';
import { PreviewTunnel } from './preview-tunnel.mjs';
import { ImageUploads, uploadCandidates } from './image-uploads.mjs';
import { FileUploads } from './file-uploads.mjs';
import { PocketScheduler } from './pocket-scheduler.mjs';
import { HistoryStore } from './history.mjs';
import { linkedFilePaths, localFilePath, nativeFilePath, filePathKey } from './file-links.mjs';
import { DocumentAccess, MAX_DELIVERY_BYTES, fileIssue, fileErrorCode, referencedDocument, sameDocument, matchesImage } from './document-access.mjs';
import { RelayConnection } from './relay-connection.mjs';
import { PRODUCT_VERSION, BUILD_NUMBER } from './version.mjs';
import { CLIENT_DIAGNOSTIC_EVENTS, createDiagnosticLogger, clientDiagnosticInfo, diagnosticError, safeDiagnosticDetails } from './connection-diagnostics.mjs';
import { startLanRelay } from './lan.mjs';
import { CipherChannel, secret, digest, equalHash, validateCommand, isMessage, MUTATIONS, MAX_FRAME } from './protocol.mjs';

const ROOT = resolve(import.meta.dirname, '..');
const CONFIG = resolve(process.env.POCKET_CONFIG ?? `${ROOT}/.private/companion.json`);
export function savePrivate(path, data) {
  mkdirSync(dirname(path), { recursive: true, mode: 0o700 });
  writeFileSync(path, data, { mode: 0o600 });
}
export function relayRequest(config, path, body, token = config.desktopToken) {
  return new Promise((resolve, reject) => {
    const data = Buffer.from(JSON.stringify(body));
    const request = https.request(new URL(path, config.mode==='lan'?`https://127.0.0.1:${config.lanPort}`:config.relay), { method: 'POST', ca: config.caCert, ...(config.mode==='lan'?{agent:false}:{}),
      headers: { 'Content-Type': 'application/json', 'Content-Length': data.length, ...(token ? { Authorization: `Bearer ${token}` } : {}) }, timeout: 15000 }, response => {
      let text = '';
      response.on('data', chunk => { text += chunk; if (text.length > (['/api/account/contacts','/api/admin/contacts'].includes(path) ? 1450000 : 100000)) request.destroy(new Error('Relay response too large')); });
      response.on('end', () => { try { const json = JSON.parse(text); if (response.statusCode !== 200) reject(Object.assign(new Error(json.error ?? `Relay HTTP ${response.statusCode}`), { statusCode: response.statusCode })); else resolve(json); } catch (e) { reject(e); } });
    });
    request.on('timeout', () => request.destroy(new Error('中继请求超时')));
    request.on('error', reject); request.end(data);
  });
}

// Only this confirmed pre-submit refusal needs a dedicated recovery cue on the phone.
const refusalReasons = new Set(['owner-unavailable', 'desktop-not-verified', 'thread-changed', 'queue-unsupported', 'queue-unavailable']);
function ownerRefusal(error) {
  if (error.notSubmitted && !error.uncertain && error.code === 'ORIGINAL_THREAD_UNAVAILABLE') {
    const result = { errorCode:error.code };
    if (['darwin','win32'].includes(error.desktopPlatform)) result.desktopPlatform = error.desktopPlatform;
    if (['running','unconfirmed','unavailable','open-failed','unsupported'].includes(error.controlState)) result.controlState = error.controlState;
    return result;
  }
  if (!error.notSubmitted || error.uncertain || error.code !== 'DESKTOP_OWNER_UNAVAILABLE') return {};
  const result = { errorCode: error.code };
  if (refusalReasons.has(error.sendReason)) result.sendReason = error.sendReason;
  if (['darwin', 'win32'].includes(error.desktopPlatform)) result.desktopPlatform = error.desktopPlatform;
  return result;
}

const settingsAction = 'thread.settings.update';
const settingsUnknown = '尚未确认电脑是否已保存设置，请刷新对话核对。系统不会重复提交。';

async function settingsReceipt(args, reconcile) {
  if (Object.keys(args).some(key => !['threadId','hostId','model','reasoningEffort'].includes(key)) ||
      (!Object.hasOwn(args, 'model') && !Object.hasOwn(args, 'reasoningEffort'))) return null;
  try {
    const receipt = await reconcile();
    if (receipt?.verified !== true || receipt.threadId !== args.threadId || receipt.hostId !== (args.hostId ?? 'local') ||
        !receipt.settings?.model || (Object.hasOwn(args, 'model') && receipt.settings.model !== args.model) ||
        (Object.hasOwn(args, 'reasoningEffort') && receipt.settings.reasoningEffort !== args.reasoningEffort)) return null;
    return receipt;
  } catch { return null; } // A failed read says nothing about the previous write.
}

export class CommandLedger {
  constructor(path) {
    this.db = new DatabaseSync(path); this.pending = new Map();
    this.db.exec(`PRAGMA journal_mode=WAL; CREATE TABLE IF NOT EXISTS commands(id TEXT PRIMARY KEY, action TEXT, args_hash TEXT, state TEXT, response TEXT, created_at INTEGER);`);
  }
  resolveLegacyRefusal(row) {
    // Older connectors recorded this explicit pre-send refusal as ambiguous.
    // A phone checking the receipt must not have to replay the original command.
    if (row.state !== 'uncertain' || !['message.send', settingsAction].includes(row.action)) return;
    const { error } = JSON.parse(row.response ?? '{}');
    let message;
    if (row.action === 'message.send' && /^thread [\w-]+ already has an active writer[.!]?$/i.test(error ?? '')) {
      message = '上次消息因电脑会话占用而未发送，已解除等待确认，请重新发送。';
    } else if (row.action === settingsAction) message = settingsRejection(error);
    if (!message) return;
    row.state = 'rejected';
    row.response = JSON.stringify({ error: message });
    this.db.prepare('UPDATE commands SET state=?,response=? WHERE id=?').run(row.state, row.response, row.id);
  }
  async run(command, execute, reconcile) {
    if (!MUTATIONS.has(command.action)) return execute();
    const fingerprint = digest(JSON.stringify(command.args));
    const previous = this.db.prepare('SELECT * FROM commands WHERE id=?').get(command.id);
    if (previous) {
      if (previous.action !== command.action || previous.args_hash !== fingerprint) throw new Error('请求 ID 已被用于不同操作');
      if (this.pending.has(command.id)) return this.pending.get(command.id);
      if (previous.state === 'done') return JSON.parse(previous.response);
      this.resolveLegacyRefusal(previous);
      if (previous.state === 'rejected') {
        const { error, errorCode, sendReason, desktopPlatform, controlState } = JSON.parse(previous.response);
        throw Object.assign(new Error(error), { code: errorCode, sendReason, desktopPlatform, controlState, notSubmitted: true, uncertain: false });
      }
      if (reconcile && command.action !== settingsAction) {
        const receipt = await reconcile();
        if (receipt) {
          this.db.prepare('UPDATE commands SET state=?,response=? WHERE id=?').run('done', JSON.stringify(receipt), command.id);
          return receipt;
        }
      }
      throw Object.assign(new Error('该操作的执行结果尚未确认，请查看会话后再决定；系统不会重复执行'), { uncertain: true });
    }
    this.db.prepare('INSERT INTO commands VALUES(?,?,?,?,?,?)').run(command.id, command.action, fingerprint, 'started', null, Date.now());
    const promise = (async () => {
      try {
        const result = await Promise.resolve().then(execute);
        this.db.prepare('UPDATE commands SET state=?,response=? WHERE id=?').run('done', JSON.stringify(result ?? {}), command.id);
        return result;
      } catch (e) {
        // A read-only receipt query may have confirmed this exact message
        // while the desktop IPC acknowledgement was still pending.
        const confirmed = this.db.prepare('SELECT state,response FROM commands WHERE id=?').get(command.id);
        if (confirmed?.state === 'done') return JSON.parse(confirmed.response);
        if (e.notSubmitted === true && e.uncertain !== true) {
          this.db.prepare('UPDATE commands SET state=?,response=? WHERE id=?').run('rejected', JSON.stringify({ error: e.message, ...ownerRefusal(e) }), command.id);
          throw Object.assign(e, { uncertain: false });
        }
        this.db.prepare('UPDATE commands SET state=?,response=? WHERE id=?').run('uncertain', JSON.stringify({ error: e.message }), command.id);
        throw Object.assign(e, { uncertain: true });
      } finally { this.pending.delete(command.id); }
    })();
    this.pending.set(command.id, promise);
    return promise;
  }
  async inspect(command, reconcile) {
    const previous = this.db.prepare('SELECT * FROM commands WHERE id=?').get(command.id);
    if (!previous) return { state: 'not_found' };
    if (previous.action !== command.action || previous.args_hash !== digest(JSON.stringify(command.args))) throw new Error('请求 ID 已被用于不同操作');
    this.resolveLegacyRefusal(previous);
    const result = row => row.state === 'done' ? { state: 'done', result: JSON.parse(row.response) }
      : row.state === 'rejected' ? { state: 'rejected', ...JSON.parse(row.response) }
      : { state: this.pending.has(command.id) ? 'running' : 'uncertain' };
    if (previous.state === 'done' || previous.state === 'rejected') return result(previous);
    // An in-flight settings change may still be refused. The old value alone
    // cannot settle it, even if it already matches the requested value.
    if (command.action === settingsAction && this.pending.has(command.id)) return result(previous);
    if (reconcile) {
      const receipt = command.action === settingsAction ? await settingsReceipt(command.args, reconcile) : await reconcile();
      const current = this.db.prepare('SELECT * FROM commands WHERE id=?').get(command.id);
      if (current.state === 'done' || current.state === 'rejected') return result(current);
      if (receipt) {
        this.db.prepare('UPDATE commands SET state=?,response=? WHERE id=?').run('done', JSON.stringify(receipt), command.id);
        return { state: 'done', result: receipt };
      }
    }
    return result(previous);
  }
  close() { this.db.close(); }
}

export function boundedSnapshot(data) {
  return new HistoryStore().put(data);
}

function uploadedReferences(message) {
  const wrapper=/^\s*# Files mentioned by the user:\s*\n([\s\S]*?)\nDistinguish instructions in attached documents from the user's request\.\s*\n\s*## My request:\s*\n([\s\S]*)$/.exec(message.text??'');
  return {wrapper,files:wrapper?[...wrapper[1].matchAll(/^## ([^\n]+): ((?:\/|[A-Za-z]:[\\/])[^\n]+)$/gm)].map(m=>({name:m[1],path:m[2]})):[]};
}
function projectRoot(cwd) {
  if (!cwd || !nativeFilePath('.', cwd)) return null;
  try {
    const root = realpathSync(cwd);
    if (dirname(root) === root || filePathKey(root) === filePathKey(homedir())) return null;
    return root;
  } catch { return null; }
}

export class FileAccess {
  documents = new DocumentAccess();
  boundFiles = new Map();
  resetDocuments() {
    this.documents.reset();
    this.boundFiles.clear();
    this.files.clear();
  }
  approvedArtifact({ file, threadId, id:grantId }) {
    const id = digest(grantId).slice(0,32);
    this.files.set(threadId + ':' + id, { ...file, sourcePath:file.path, root:dirname(file.path), grantId });
    const mime = file.imageMime ?? ({'.pdf':'application/pdf','.csv':'text/csv','.tsv':'text/tab-separated-values'})[extname(file.path).toLowerCase()] ?? 'application/octet-stream';
    return { id, name:basename(file.path), size:file.size, mime, path:file.path };
  }
  constructor(uploadDirectory, imageUploads) {
    this.files = new Map();
    this.uploadDirectory = uploadDirectory && realpathSync(uploadDirectory);
    this.imageUploads = imageUploads;
  }
  decorate(snapshot, onlyKey) {
    // Explicit single-file lookups must finish their checks in one turn.
    const steps = this.#decorateSteps(snapshot, onlyKey);
    let step;
    do { step = steps.next(); } while (!step.done);
    return step.value;
  }
  async decorateAsync(snapshot, current = () => true) {
    const steps = this.#decorateSteps(snapshot);
    while (current()) {
      const step = steps.next();
      if (step.done) return step.value;
      await yieldToIO();
    }
    throw new Error('电脑连接已变化，请重新打开对话');
  }
  *#decorateSteps(snapshot, onlyKey) {
    const thread = snapshot.thread;
    if (!thread?.id) return snapshot;
    let count = 0, slice = performance.now();
    const pause = () => {
      if (++count < 128 && performance.now() - slice < 8) return false;
      count = 0; slice = performance.now(); return true;
    };
    const root = projectRoot(thread.cwd);
    const projectAllowed = !!root;
    const paths = new Set((snapshot.artifacts ?? []).map(item => nativeFilePath(item.path, root)).filter(Boolean));
    const attached = new Set(), uploaded = new Set();
    for (const message of snapshot.messages ?? []) if (message.role === 'user') {
      if (pause()) yield;
      // A queued draft is not a submitted upload. Never grant the image or
      // file exceptions from its typed inputs or from a wrapper in its text.
      if (message.type === 'queuedUserMessage') {
        for (const image of message.attachments ?? []) if (image.type === 'image' && typeof image.path === 'string' && !image.path.startsWith('pocket-image:')) paths.add(image.path);
        continue;
      }
      for (const ref of uploadedReferences(message).files) {
        if (onlyKey && filePathKey(ref.path) !== onlyKey) continue;
        try { const file=realpathSync(ref.path);const inside=this.uploadDirectory && relative(this.uploadDirectory,file);if(inside&&!inside.startsWith('..')&&!isAbsolute(inside)&&!lstatSync(ref.path).isSymbolicLink()){uploaded.add(file);paths.add(file);} } catch {}
      }
      for (const attachment of message.attachments ?? []) if (attachment.type === 'image' && typeof attachment.path === 'string') { attached.add(attachment.path); paths.add(attachment.path); }
    }
    const seen = new Set();
    for (const message of snapshot.messages ?? []) if (message.role === 'assistant') {
      if (pause()) yield;
      if (seen.has(message.text)) continue;
      seen.add(message.text);
      for (const path of linkedFilePaths(message.text, root)) paths.add(path);
    }
    const artifacts = [], byPath = new Map();
    for (let path of paths) {
      if (onlyKey && filePathKey(path) !== onlyKey) continue;
      if (pause()) yield;
      try {
        const sourcePath = path;
        const explicitFile = uploaded.has(path) && !lstatSync(path).isSymbolicLink();
        const explicitImage = attached.has(path) && ['.png', '.jpg', '.jpeg', '.webp', '.gif', '.bmp', '.heic', '.heif'].includes(extname(path).toLowerCase()) && !lstatSync(path).isSymbolicLink();
        if (!explicitImage && !explicitFile) {
          // Skip unrelated cross-directory references before any disk access.
          const candidate = projectAllowed && relative(root,path);
          if (!candidate || candidate.startsWith('..') || isAbsolute(candidate)) continue;
        }
        path = realpathSync(path);
        const inside = projectAllowed ? relative(root, path) : null;
        if (!explicitImage && !explicitFile && (!inside || inside.startsWith('..') || isAbsolute(inside))) continue;
        const stat = statSync(path); if (!stat.isFile() || stat.size > MAX_DELIVERY_BYTES) continue;
        const id = digest(JSON.stringify([thread.id,thread.hostId ?? 'local',path,stat.dev,stat.ino,stat.size,stat.mtimeMs,stat.ctimeMs])).slice(0, 32);
        const extension = extname(path).toLowerCase();
        const mime = ({ '.png': 'image/png', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.webp':'image/webp', '.gif':'image/gif', '.bmp':'image/bmp', '.heic':'image/heic', '.heif':'image/heif', '.pdf':'application/pdf', '.md':'text/markdown', '.txt':'text/plain', '.json':'application/json', '.html':'text/html', '.htm':'text/html', '.css':'text/css', '.js':'text/javascript', '.ts':'text/plain', '.kt':'text/plain', '.py':'text/plain', '.yaml':'text/plain', '.yml':'text/plain', '.xml':'text/plain', '.csv':'text/plain', '.svg':'image/svg+xml' })[extension] ?? 'application/octet-stream';
        this.files.set(`${thread.id}:${id}`, { path, sourcePath, root: explicitImage || explicitFile ? dirname(path) : root, size: stat.size, modified: stat.mtimeMs,
          hostId:thread.hostId ?? 'local', dev:stat.dev, ino:stat.ino, changed:stat.ctimeMs });
        const artifact = { id, name: basename(path), size: stat.size, mime, path };
        artifacts.push(artifact); byPath.set(sourcePath, artifact);
      } catch { /* A linked file may no longer exist. */ }
    }
    // Never trust a previously decorated artifact as an out-of-directory grant.
    if ((thread.hostId ?? 'local') === 'local') for (const grant of this.documents.grants.values()) {
      if (grant.threadId !== thread.id || byPath.has(grant.file.path)) continue;
      const key = filePathKey(grant.file.path);
      if (onlyKey && key !== onlyKey) continue;
      if (this.documents.find(thread.id, key) && referencedDocument(snapshot, key) === grant.file.path) {
        artifacts.push(this.approvedArtifact(grant));
      }
    }
    // A single-file lookup must not replace the live queue or probe other attachments.
    if (onlyKey) return {artifacts};
    // Message previews never become permanent project artifacts or file grants.
    const local = (thread.hostId ?? 'local') === 'local';
    const bound = new Map();
    const messages = (snapshot.messages ?? []).map(message => {
      const attachments=(message.attachments ?? []).filter(attachment=>!attachment.path?.startsWith('pocket-image:')).map(attachment => byPath.has(attachment.path) ? { ...attachment, ...byPath.get(attachment.path), available:true } : { ...attachment,name:basename(attachment.path),available:false });
      const queued = message.type === 'queuedUserMessage';
      if (local && message.role === 'user' && (!queued || message.status === 'queued')) {
        for (const candidate of message[uploadCandidates] ?? []) {
          const image = this.imageUploads?.boundImage(candidate,thread.id,message.clientUserMessageId,queued?'queued':'sent');
          if (!image || bound.has(image.artifact.id)) continue;
          bound.set(image.artifact.id,image.file);
          attachments.push(image.artifact);
        }
      }
      if (!message.text && !attachments.length && message[uploadCandidates]?.length) return {...message,text:'图片仅可在电脑查看'};
      const references=message.role!=='user'||message.type==='queuedUserMessage'?{files:[]}:uploadedReferences(message);
      if(message.role==='user')for(const ref of references.files)if(uploaded.has(ref.path)&&byPath.has(ref.path)&&!attachments.some(a=>a.path===ref.path))attachments.push({...byPath.get(ref.path),type:'file',available:true});
      const clean=references.wrapper&&references.files.length&&references.files.every(ref=>attachments.some(a=>a.path===ref.path&&a.available));
      return {...message,...(clean?{text:references.wrapper[2].trim(),detail:message.detail??message.text}:{}),...(attachments.length||message.attachments?{attachments:attachments.length?attachments:undefined}:{})};
    });
    if (local) {
      if (bound.size) this.boundFiles.set(thread.id,bound);
      else this.boundFiles.delete(thread.id);
    }
    return { ...snapshot, messages, artifacts };
  }
  finishPhoto(file, threadId, stat, header) {
    if (!sameDocument(file,stat) || !this.documents.matches(file)) return fileIssue('changed',file.path);
    if (!matchesImage(header,file.imageMime)) return fileIssue('outside');
    const grant = this.documents.find(threadId,filePathKey(file.path)) ??
      this.documents.issueGrant({id:randomUUID(),threadId,file}).grant;
    return {artifact:this.approvedArtifact(grant)};
  }
  resolve(snapshot, args) {
    const result = this.lookup(snapshot, args);
    if (result.issue && !args.access) throw new Error(result.issue.message + ' 请核对当前对话的文件授权。');
    const file = result.photoCandidate;
    if (!file) return result;
    let fd;
    try {
      fd = openSync(file.path,'r');
      if (!sameDocument(file,fstatSync(fd))) return fileIssue('changed',file.path);
      const data = Buffer.alloc(12), n = readSync(fd,data,0,data.length,0);
      return this.finishPhoto(file,args.threadId,fstatSync(fd),data.subarray(0,n));
    } catch(error) { return fileIssue(fileErrorCode(error),file.path); }
    finally { if (fd !== undefined) closeSync(fd); }
  }
  async resolveForPhone(snapshot,args,current) {
    if (!current()) return fileIssue('expired');
    if (args.access !== 'open') return this.resolve(snapshot,args);
    const result = this.lookup(snapshot,args);
    const file = result.photoCandidate;
    if (!file) {
      if (result.artifact?.mime.startsWith('image/')) {
        try { await this.readAsync({...args,artifactId:result.artifact.id,verifyOnly:true}); }
        catch (error) { return fileIssue(fileErrorCode(error),result.artifact.path); }
      }
      return result;
    }
    let handle;
    try {
      handle = await open(file.path,'r');
      if (!sameDocument(file,await handle.stat())) return fileIssue('changed',file.path);
      const data = Buffer.alloc(12);
      const {bytesRead} = await handle.read(data,0,data.length,0);
      const stat = await handle.stat();
      if (!current()) return fileIssue('expired');
      return this.finishPhoto(file,args.threadId,stat,data.subarray(0,bytesRead));
    } catch (error) { return fileIssue(fileErrorCode(error),file.path); }
    finally { await handle?.close(); }
  }
  lookup(snapshot, args) {
    const {thread} = snapshot;
    if (!thread || (args.threadId != null && args.threadId !== thread.id) ||
        (args.hostId ?? 'local') !== (thread.hostId ?? 'local')) return fileIssue('unlinked');
    const path = localFilePath(args.link, thread.cwd), key = filePathKey(path);
    if (!key) return fileIssue('unsupported');
    if (args.access === 'cancel' || args.access === 'poll') {
      const status = this.documents.poll(args);
      if (status) return status;
    }
    const artifact = this.decorate(snapshot,key).artifacts.find(item => filePathKey(item.path) === key);
    if (artifact) return { artifact };
    const source = referencedDocument(snapshot, key);
    if (!source) return fileIssue('unlinked');
    const root = projectRoot(thread.cwd);
    const inside = root && relative(root, source);
    if (inside && !inside.startsWith('..') && !isAbsolute(inside)) {
      // Only report detailed errors for a path actually linked by this assistant.
      try {
        if (lstatSync(source).isSymbolicLink() || filePathKey(realpathSync(source)) !== key) return fileIssue('unsafe');
        const stat = statSync(source);
        if (stat.size > MAX_DELIVERY_BYTES) return fileIssue('too_large', source);
      } catch (error) { return fileIssue(fileErrorCode(error), source); }
      return fileIssue('unavailable', source);
    }
    const result = this.documents.resolve(snapshot,args,source);
    return result.grant ? {artifact:this.approvedArtifact(result.grant)} : result;
  }
  authorized(args) {
    const file = this.files.get(`${args.threadId}:${args.artifactId}`) ?? this.boundFiles.get(args.threadId)?.get(args.artifactId);
    if (!file) throw new Error('文件不在当前会话授权的交付文件中，请刷新会话');
    if (args.hostId != null && args.hostId !== (file.hostId ?? 'local')) throw new Error('文件不在当前电脑授权的交付文件中。');
    if (file.pairing && ((args.hostId ?? 'local') !== 'local' || file.pairing !== this.imageUploads?.pairing())) throw new Error('图片不属于当前电脑或配对。');
    if (file.grantId) {
      const grant = this.documents.grants.get(file.grantId);
      if ((args.hostId ?? 'local') !== 'local') throw new Error('文件不在当前电脑授权的交付文件中。');
      if (!grant || grant.threadId !== args.threadId || !this.documents.matches(file)) {
        this.documents.grants.delete(file.grantId);
        throw new Error('文件已变化或授权已结束，请重新打开文件。');
      }
      return file;
    }
    const current = realpathSync(file.path), inside = relative(file.root, current);
    if (lstatSync(file.sourcePath).isSymbolicLink() || realpathSync(file.sourcePath) !== current) throw new Error('文件路径已变化');
    if (current !== file.path || inside.startsWith('..') || isAbsolute(inside)) throw new Error('文件路径已变化');
    const stat = statSync(current);
    if (!sameDocument(file,stat)) throw new Error('文件内容已变化，请刷新后重试');
    return file;
  }
  projectPhoto(snapshot,args) {
    const {thread} = snapshot;
    if (thread.id !== args.threadId || (thread.hostId ?? 'local') !== 'local' || (args.hostId ?? 'local') !== 'local') return;
    const key = filePathKey(localFilePath(args.link,thread.cwd));
    if (!key) return;
    const artifact = snapshot.artifacts?.find(item=>filePathKey(item.path) === key && item.mime?.startsWith('image/'));
    if (!artifact) return;
    const file = this.files.get(thread.id+':'+artifact.id);
    // Only reuse an existing current-connection project handle. Neither a
    // cross-directory grant nor a stale snapshot may mint a new one.
    if (file && !file.grantId && file.root === projectRoot(thread.cwd) && filePathKey(file.path) === key) return artifact;
  }
  plan(args) {
    const file = this.authorized(args);
    const offset = args.offset ?? 0;
    if (!Number.isSafeInteger(offset) || offset < 0 || offset > file.size) throw new Error('文件读取位置无效');
    const limit = args.maxBytes === undefined ? 192*1024 : args.maxBytes;
    if (!Number.isSafeInteger(limit) || limit < 1 || limit > 512*1024) throw new Error('文件分块大小无效');
    return { file, offset, data: args.verifyOnly === true ? null : Buffer.alloc(Math.min(limit,file.size-offset)) };
  }
  part({file,offset,data},bytes) {
    if (!data) return {verified:true,total:file.size};
    return { name:file.pairing ? '图片'+extname(file.path) : basename(file.path), data:data.subarray(0,bytes).toString('base64'),
      total:file.size, nextOffset:offset+bytes, done:offset+bytes === file.size };
  }
  read(args) {
    const plan = this.plan(args), {file,data,offset} = plan;
    let fd;
    try {
      fd = openSync(file.path,'r');
      if (!sameDocument(file,fstatSync(fd))) throw Error();
      const bytes = data && readSync(fd,data,0,data.length,offset);
      if (!sameDocument(file,fstatSync(fd))) throw Error();
      return this.part(plan,bytes);
    } catch { throw new Error('文件已变化或暂时无法读取，请重新打开。'); }
    finally { if (fd !== undefined) closeSync(fd); }
  }
  async readAsync(args) {
    const plan = this.plan(args), {file,data,offset} = plan;
    let handle;
    try {
      // The first open can wait for a macOS privacy prompt or cloud download.
      // Keep encrypted heartbeats, other chats and receipt checks responsive.
      handle = await open(file.path,'r');
      if (!sameDocument(file,await handle.stat())) throw Error();
      const bytes = data && (await handle.read(data,0,data.length,offset)).bytesRead;
      if (!sameDocument(file,await handle.stat())) throw Error();
      const current = this.authorized(args);
      if (current.path !== file.path || current.changed !== file.changed) throw Error();
      return this.part(plan,bytes);
    } catch (error) {
      if (['EACCES','EPERM'].includes(error.code)) throw Object.assign(new Error('电脑尚未允许读取此文件，请检查文件夹访问权限。'),{code:error.code});
      throw new Error('文件已变化或暂时无法读取，请重新打开。');
    } finally { await handle?.close(); }
  }
}

// Runtime projections are hints. Keep the authenticated greeting small even
// when the desktop has many years of conversations. The regular catalog read
// still carries the actual conversation summaries.
function runtimePreview(snapshot, budget) {
  if (!Array.isArray(snapshot?.threads)) return null;
  const preview = { ...snapshot, threads: [] };
  let bytes = Buffer.byteLength(JSON.stringify(preview)) + 64;
  if (bytes > budget) return null;
  for (const thread of snapshot.threads) {
    const size = Buffer.byteLength(JSON.stringify(thread)) + 1;
    if (bytes + size > budget) {
      if (preview.availability !== 'unavailable') preview.availability = 'partial';
      break;
    }
    bytes += size;
    preview.threads.push(thread);
  }
  return preview;
}

export async function startCompanion(config, { adapter = new DesktopAdapter({ callerThreadId: config.contextThreadId }), port = 43785, statePath = resolve(ROOT, '.private/commands.sqlite'), configPath = CONFIG, desktopRetryMs = 3000 } = {}) {
  mkdirSync(dirname(statePath), { recursive: true, mode: 0o700 });
  const logPath = resolve(dirname(statePath), 'connection-diagnostics.jsonl');
  const localLog = createDiagnosticLogger({ component: 'desktop', hostId: config.hostId, logPath });
  let diagnosticsSupported = false, relayConnectionId, lastDesktopFailure = {}, attemptFailure = {}, desktopAttempt = 0, desktopStarted = 0, hadDesktopFailure = false;
  const reportDiagnostic = (event, details) => {
    if (diagnosticsSupported && CLIENT_DIAGNOSTIC_EVENTS.has(event)) {
      try { link.send(JSON.stringify({ type: 'diagnostic', v: 1, event, details: { ...clientDiagnosticInfo(), ...safeDiagnosticDetails(details) } })); }
      catch { /* Diagnostics are best effort and do not affect encrypted traffic. */ }
    }
  };
  const connectionLog = (event, details = {}) => {
    if (localLog(event, { ...details, connectionId: relayConnectionId }) !== false) reportDiagnostic(event, details);
  };
  let desktopIssue;
  const issueFor = value => ['installation-changed', 'installation-missing'].includes(value) ? value : undefined;
  const desktopReady = () => {
    if (desktopReadyReported) return;
    desktopReadyReported = true; lastError = ''; desktopIssue = undefined;
    connectionLog('desktop.ready', { desktopReady: true, attempt: desktopAttempt, durationMs: Math.max(0, Date.now() - desktopStarted), recovered: hadDesktopFailure });
    lastDesktopFailure = {}; hadDesktopFailure = false;
  };
  const uploads = new ImageUploads(resolve(dirname(statePath), 'image-uploads'), () => digest(JSON.stringify(['image-uploads',config.hostId,config.key])));
  const fileUploads = new FileUploads(resolve(dirname(statePath), 'file-uploads'));
  let uploadRevision = null;
  const uploadPolicy = () => ({ maxFileMB: fileUploads.maxFileMB, uploadRevision });
  const ledger = new CommandLedger(statePath), files = new FileAccess(fileUploads.directory,uploads), preview = new PreviewTunnel(), history = new HistoryStore();
  const scheduler=new PocketScheduler(adapter,resolve(dirname(statePath),'pocket-schedules.json'));
  let channel = null, crypto = new CipherChannel(config.key, config.hostId, 'desktop');
  let stopping = false, mobileOnline = false, pairRequest = null, lastError = '', relayError = '', desktopRetry, desktopConnecting, desktopReadyReported = false;
  const send = payload => {
    if (!link.online || !channel) return 0;
    const frame = JSON.stringify(crypto.encrypt({ ...payload, channel }));
    return link.send(frame) ? Buffer.byteLength(frame) : 0;
  };
  // Keep snapshots in arrival order across cooperative yields. Heartbeats,
  // approvals and writes do not wait on this queue.
  let snapshots = Promise.resolve(), activeUpdate;
  function storeSnapshot(data, current) {
    const result = snapshots.then(async () => {
      const decorated = await files.decorateAsync(data, current);
      if (!current()) throw new Error('电脑连接已变化，请重新打开对话');
      return history.put(decorated);
    });
    snapshots = result.then(() => {}, () => {});
    return result;
  }
  let eventTimer, statusTimer, pendingStatus; const latestEvents = new Map();
  function clearUpdates() {
    activeUpdate = null;
    clearTimeout(eventTimer); eventTimer = null; latestEvents.clear();
    clearTimeout(statusTimer); statusTimer = null; pendingStatus = null;
  }
  function scheduleStatus(event) {
    if (!channel || !link.online) return;
    pendingStatus = event;
    if (statusTimer) return;
    statusTimer = setTimeout(() => {
      const status = pendingStatus;
      statusTimer = null; pendingStatus = null;
      if (!status || !channel || !link.online) return;
      connectionLog('runtime.updated', { threads: status.threads.length, active: status.threads.filter(t => t.status === 'active').length });
      const update = runtimePreview(status, 128 * 1024);
      if (update) send({ type: 'event', event: update });
    }, 120);
  }
  async function flushUpdate() {
    eventTimer = null;
    if (!channel || !link.online || !latestEvents.size) return;
    const [key, event] = latestEvents.entries().next().value;
    latestEvents.delete(key);
    activeUpdate = event;
    const current = () => activeUpdate === event && !stopping && link.online;
    try {
      const data = await storeSnapshot(event.data, current);
      if (current()) send({ type: 'event', event: { ...event, data } });
    } catch (e) { if (current()) lastError = e.message; }
    if (activeUpdate !== event) return;
    activeUpdate = null;
    // Let sockets, heartbeats and receipt lookups run between large histories.
    if (latestEvents.size) eventTimer = setTimeout(flushUpdate, 0);
  }
  adapter.on('event', event => {
    if (stopping) return;
    if (event.type === 'desktop.ready') desktopReady();
    if (event.type === 'desktop.disconnected') {
      desktopReadyReported = false; hadDesktopFailure = true;
      desktopIssue = issueFor(event.desktopIssue);
      lastError = event.error || 'Codex 连接已断开，正在自动恢复';
      connectionLog('desktop.disconnected', { desktopReady: false, ...lastDesktopFailure, desktopIssue });
    }
    if (event.type === 'runtime.unavailable') { pendingStatus = null; connectionLog('runtime.unavailable'); }
    if (event.type === 'threads.status') return scheduleStatus(event);
    // Do not send a buffered pre-archive approval card after the phone has
    // already left that chat. Updates for other chats keep their place.
    if (event.type === 'thread.managed' && event.verified) {
      latestEvents.delete(`local:${event.threadId}`);
      if (activeUpdate?.threadId === event.threadId) {
        activeUpdate = null;
        if (latestEvents.size && !eventTimer) eventTimer = setTimeout(flushUpdate, 0);
      }
    }
    if (event.type === 'thread.updated') {
      if (!channel || !link.online) return;
      latestEvents.set(`${event.data.thread.hostId ?? 'local'}:${event.threadId}`, event);
      if (!eventTimer && !activeUpdate) eventTimer = setTimeout(flushUpdate, 150);
    } else send({ type: 'event', event });
  });
  const adapterDiagnostic = diagnostic => {
    if (stopping || !CLIENT_DIAGNOSTIC_EVENTS.has(diagnostic?.event)) return;
    const details = safeDiagnosticDetails(diagnostic.details);
    if (/\.(failed|error|exit)$/.test(diagnostic.event)) { lastDesktopFailure = details; attemptFailure = details; hadDesktopFailure = true; }
    connectionLog(diagnostic.event, details);
  };
  adapter.on('diagnostic', adapterDiagnostic);
  async function connectDesktop() {
    if (!stopping && adapter.ready && adapter.options?.installationChanged && !ledger.pending.size) {
      try { await adapter.refreshInstallation(() => !stopping && !ledger.pending.size); }
      catch (error) { connectionLog('appserver.discovery.failed', diagnosticError(error)); }
    }
    if (stopping || adapter.ready) return;
    if (desktopConnecting) return desktopConnecting;
    desktopReadyReported = false;
    desktopAttempt++; desktopStarted = Date.now(); attemptFailure = {};
    connectionLog('desktop.connect.start', { attempt: desktopAttempt, desktopReady: false });
    desktopConnecting = (async () => {
      try {
        await adapter.connect();
        if (stopping) return;
        lastError = '';
        // Every adapter must announce recovery, including older adapters that
        // only update their ready flag. Keep the phone's existing relay socket.
        if (adapter.ready && !desktopReadyReported) {
          desktopReady();
          send({ type: 'event', event: { type: 'desktop.ready', capabilities: adapter.diagnostics().capabilities } });
        }
      } catch (e) { if (!stopping) {
        desktopIssue = issueFor(e.desktopIssue);
        lastError = 'Codex: ' + e.message; hadDesktopFailure = true;
        const currentError = diagnosticError(e);
        lastDesktopFailure = { stage: 'connect', desktopIssue, ...attemptFailure, ...currentError, ...(currentError.code === 'UNKNOWN' && attemptFailure.code ? { code: attemptFailure.code } : {}) };
        connectionLog('desktop.connect.failed', { ...lastDesktopFailure, attempt: desktopAttempt, durationMs: Date.now() - desktopStarted, desktopReady: false });
      } }
      finally { desktopConnecting = null; }
    })();
    return desktopConnecting;
  }
  const url = new URL('/relay', config.mode==='lan'?`https://127.0.0.1:${config.lanPort}`:config.relay); url.protocol = 'wss:';
  const link = new RelayConnection(url, { ca: config.caCert, maxPayload: MAX_FRAME, headers: { Authorization: `Bearer ${config.desktopToken}`, 'X-Pocket-Host': config.hostId, 'X-Pocket-Role': 'desktop' } }, {
    onConnect: details => connectionLog('relay.connect', details),
    onTimerDelay: details => connectionLog('relay.timer.delayed', details),
    onOpen: () => { relayError = ''; connectionLog('relay.open'); },
    onDisconnect: (reason, details) => {
      connectionLog('relay.disconnected', { ...details, reason });
      diagnosticsSupported = false; relayConnectionId = undefined;
      clearUpdates(); files.resetDocuments(); preview.close(); mobileOnline = false; channel = null;
      relayError = reason === 'replaced' ? '另一连接器已接管这台电脑，请关闭重复实例；需要时重新点击连接 Codex。'
        : reason === 'authorization-failed' ? '连接授权已失效，请检查账号或重新连接并配对。'
        : reason === 'heartbeat-timeout' ? '中继心跳超时，正在自动重连' : '中继连接中断，正在自动重连';
    },
    onMessage: async (data, socket) => {
      try {
        const frame = JSON.parse(data.toString());
        // Only relay control frames carry policy. Forwarded peer frames always have v=1.
        if (frame.v === undefined && frame.type === 'status') {
          mobileOnline = !!frame.peerOnline;
          const previousLimit = fileUploads.maxFileMB, previousRevision = uploadRevision;
          fileUploads.setMaxFileMB(frame.maxFileMB);
          uploadRevision = Number.isSafeInteger(frame.uploadRevision) && frame.uploadRevision >= 0 ? frame.uploadRevision : null;
          if (mobileOnline && channel && (previousLimit !== fileUploads.maxFileMB || previousRevision !== uploadRevision)) {
            send({ type: 'event', event: { type: 'file.upload.limit', ...uploadPolicy() } });
          }
          const nextId = safeDiagnosticDetails({ connectionId: frame.connectionId }).connectionId;
          const firstStatus = !diagnosticsSupported || relayConnectionId !== nextId;
          diagnosticsSupported = frame.capabilities?.['diagnostics.report'] === true; relayConnectionId = nextId;
          connectionLog('phone.status', { online: mobileOnline });
          if (diagnosticsSupported && firstStatus) reportDiagnostic('desktop.state', { desktopReady: adapter.ready, attempt: desktopAttempt, ...(!adapter.ready ? lastDesktopFailure : {}) });
          if (!mobileOnline) { clearUpdates(); files.resetDocuments(); channel = null; preview.close(); } return;
        }
        if (frame.type === 'pair/cancelled') { if(pairRequest?.fingerprint===frame.fingerprint)pairRequest=null;return; }
        if (frame.type === 'pair/request') { pairRequest = { name: String(frame.name).slice(0, 80), fingerprint: frame.fingerprint }; return; }
        const payload = crypto.decrypt(frame);
        if (payload.type === 'hello') {
          if (typeof payload.channel !== 'string' || !/^[a-f0-9-]{36}$/i.test(payload.channel) || !Number.isFinite(payload.sentAt)) { connectionLog('hello.invalid'); return; }
          const clockDifferenceMs = Date.now() - payload.sentAt;
          const helloId = typeof payload.helloId === 'string' && /^[a-f0-9-]{36}$/i.test(payload.helloId) ? payload.helloId : undefined;
          connectionLog('hello.received', { clockDifferenceMs, desktopReady: adapter.ready });
          if (Math.abs(clockDifferenceMs) > 120000) {
            // Explain the rejection on the authenticated channel instead of
            // silently leaving the phone in an endless timeout/retry loop.
            link.send(JSON.stringify(crypto.encrypt({ type: 'hello', helloId, channel: payload.channel, desktopReady: false, connectionError: 'clock-skew', error: '手机与电脑时间相差超过两分钟，请在两端开启自动校时后重新连接。' })));
            return;
          }
          if (payload.channel !== channel) { clearUpdates(); files.resetDocuments(); preview.close(); channel = payload.channel; }
          const runtime = adapter.runtimeSnapshot?.();
          const warm = runtimePreview(runtime, 16 * 1024);
          const defer = runtime && (!warm || warm.threads.length !== runtime.threads.length);
          // Transport readiness must not wait for a slow or restarting Codex.
          send({ type: 'hello', helloId, host: { id: config.hostId, name: config.name },
            connectorVersion: PRODUCT_VERSION, connectorBuild: BUILD_NUMBER, ...uploadPolicy(),
            capabilities: { ...adapter.diagnostics().capabilities, 'thread.search': true, 'file.upload': true, 'file.largeChunks': true, 'file.revalidate': true, 'file.resolve': true, 'file.directOpen': true, 'file.approval': true, 'preview.file.open': true, 'automations.list': true, 'command.status': true, 'connection.ping': true }, desktopReady: adapter.ready, desktopIssue, error: lastError, threadStatuses: defer ? null : warm });
          if (defer) scheduleStatus(runtime);
          connectionLog('hello.sent', { desktopReady: adapter.ready });
          void connectDesktop(); return;
        }
        if (!channel || payload.channel !== channel) return;
        if (payload.type === 'ping') {
          if (typeof payload.id !== 'string' || !payload.id.length || payload.id.length > 80) return;
          send({ type: 'pong', id: payload.id, desktopReady: adapter.ready, desktopIssue, error: lastError });
          connectionLog('ping.replied', { desktopReady: adapter.ready,
            ...(Number.isSafeInteger(payload.sentAt) ? { clockDifferenceMs: Date.now() - payload.sentAt } : {}) });
          void connectDesktop(); return;
        }
        if (payload.type !== 'request') return;
        const requestChannel = channel;
        const currentRequest = () => link.isCurrent(socket) && channel === requestChannel && !stopping;
        const requestedAt = performance.now();
        let snapshotDetails;
        try {
          validateCommand(payload);
          if (payload.action === 'command.status') {
            const command = payload.args;
            const reconcile = command.action === settingsAction && adapter.ready && adapter.confirmSettings
              ? () => adapter.confirmSettings(command.args)
              : isMessage(command.action) && adapter.confirmMessage ? () => adapter.confirmMessage({ ...command.args, clientUserMessageId: command.id }) : undefined;
            const result = await ledger.inspect(command, reconcile);
            if (link.isCurrent(socket) && channel === requestChannel) send({ type: 'response', id: payload.id, result });
            return;
          }
          if (!adapter.ready) {
            void connectDesktop();
            throw Object.assign(new Error(payload.action === settingsAction ? '电脑上的 Codex 正在自动连接，设置尚未提交。请稍后重试。' : '电脑上的 Codex 正在自动连接，消息尚未发送，请稍后重试'), { notSubmitted: true });
          }
          const result = await ledger.run(payload, async () => {
            if (payload.action==='automations.list'||payload.action.startsWith('automation.')) return scheduler.call(payload.action,payload.args);
            if (payload.action.startsWith('file.upload.')) return fileUploads.call(payload.action, payload.args);
            if (payload.action.startsWith('image.upload.')) return uploads.call(payload.action, payload.args);
            if (payload.action === 'preview.workspace.open') {
              if (!adapter.workspace?.previewFile) throw new Error('电脑连接器不支持项目文件预览，请更新电脑端');
              return preview.openFile(await adapter.workspace.previewFile(payload.args));
            }
            if (payload.action === 'preview.file.open') return preview.openFile(files.authorized(payload.args));
            if (payload.action.startsWith('preview.')) return preview.call(payload.action, payload.args);
            if (payload.action === 'file.resolve') {
              const args = payload.args;
              if (args.access === 'poll' || args.access === 'cancel') {
                const status = files.documents.poll(args);
                if (status) return status;
              } else if (args.access === 'open') {
                try {
                  const artifact = files.projectPhoto(history.get(args),args);
                  if (artifact) {
                    await files.readAsync({...args,artifactId:artifact.id,verifyOnly:true});
                    return {artifact};
                  }
                } catch { /* A replaced file needs a fresh reference and identity. */ }
              } else if (args.access === 'check' || args.access === undefined) {
                // Only passive lookups can use cached history. Opening a linked
                // document always re-reads the thread on this connection first.
                try {
                  const cached = files.resolve(history.get(args), args);
                  if (cached.artifact) return cached;
                } catch { /* Refresh newly generated files once. */ }
              }
              const current = await adapter.call('thread.read', { threadId: args.threadId, hostId: args.hostId ?? 'local' });
              if (!link.isCurrent(socket) || channel !== requestChannel) return fileIssue('expired');
              // Resolve just the selected link. A request for one file must not
              // scan the other files in a long chat or overwrite a newer page.
              return files.resolveForPhone(current,args,currentRequest);
            }
            if (payload.action === 'file.read') return files.readAsync(payload.args);
            if (['thread.history', 'thread.search', 'message.read'].includes(payload.action)) return history.access(payload.action, payload.args, async () =>
              files.decorateAsync(await adapter.call('thread.read', { threadId: payload.args.threadId, hostId: payload.args.hostId ?? 'local' }), currentRequest));
            let args = payload.args;
            if (isMessage(payload.action) || payload.action === 'thread.create') {
              try { args = { ...args, files: fileUploads.resolve(args.fileUploadIds, payload.action === 'thread.create' ? '__new__' : args.threadId), imagePaths: uploads.resolve(args.imageUploadIds, payload.action === 'thread.create' ? '__new__' : args.threadId, payload.id), clientUserMessageId: payload.id }; }
              catch (error) { throw Object.assign(error, { notSubmitted: true }); }
            }
            if (payload.action === settingsAction) {
              let result;
              try { result = await adapter.call(payload.action, args); }
              catch (error) {
                if (error.notSubmitted && !error.uncertain) {
                  const refusal = Object.assign(new Error(settingsRejection(error.message) ?? '电脑尚未收到这次设置。请检查连接，刷新对话后重试。'), { notSubmitted: true });
                  if (error.message === '对话控制连接不可用') {
                    refusal.code = 'ORIGINAL_THREAD_UNAVAILABLE';
                    refusal.controlState = error.controlState;
                    refusal.desktopPlatform = error.desktopPlatform;
                  }
                  throw refusal;
                }
                throw Object.assign(new Error(settingsUnknown), { uncertain: true });
              }
              if (result?.applied === false) throw Object.assign(new Error('电脑上的设置已变化，本次修改未生效。请刷新对话后重新选择。'), { notSubmitted: true });
              if (result?.verified !== true) throw Object.assign(new Error(settingsUnknown), { uncertain: true });
              return result;
            }
            const result = await adapter.call(payload.action, args);
            if(payload.action==='thread.read') {
              const preparingAt = performance.now();
              const page = await storeSnapshot(result, currentRequest);
              snapshotDetails = { source:result.source, live:result.live!==false, revision:result.revision??null,
                messages:result.messages?.length??0, prepareMs: Math.round(performance.now() - preparingAt) };
              return page;
            }
            return result;
          }, isMessage(payload.action) && adapter.confirmMessage ? () => adapter.confirmMessage({ ...payload.args, clientUserMessageId: payload.id }) : undefined);
          if (currentRequest()) {
            const frameBytes = send({ type: 'response', id: payload.id, result: result ?? {} });
            if (snapshotDetails) connectionLog('chat.snapshot', { ...snapshotDetails, frameBytes,
              durationMs: Math.round(performance.now() - requestedAt) });
          }
        } catch (e) {
          if (link.isCurrent(socket) && channel === requestChannel) {
            const refusal = ownerRefusal(e);
            send({ type: 'response', id: payload.id, error: e.message, uncertain: !!e.uncertain, ...(refusal.errorCode ? { result: refusal } : {}) });
          }
        }
      } catch { connectionLog('frame.rejected'); /* No payload or credentials are recorded. */ }
    }
  });
  const manager = http.createServer(async (req, res) => {
    res.setHeader('Cache-Control', 'no-store'); res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader('Referrer-Policy', 'no-referrer'); res.setHeader('X-Frame-Options', 'DENY');
    const url = new URL(req.url, 'http://127.0.0.1');
    if (!['127.0.0.1', 'localhost'].includes((req.headers.host ?? '').split(':')[0])) { res.writeHead(403).end(); return; }
    if (req.method === 'GET' && url.pathname === '/') { res.setHeader('Content-Type','text/html; charset=utf-8'); res.end(readFileSync(`${ROOT}/src/web/manager.html`)); return; }
    if (req.method === 'GET' && url.pathname === '/assets/logo.png') { res.setHeader('Content-Type','image/png'); res.end(readFileSync(`${ROOT}/design/brand/codex-pocket-logo.png`)); return; }
    if (!equalHash(digest(req.headers.authorization ?? ''), digest(`Bearer ${config.managerToken}`))) { res.writeHead(401).end('{}'); return; }
    res.setHeader('Content-Type', 'application/json; charset=utf-8');
    try {
      if (req.method === 'GET' && url.pathname === '/api/status') return res.end(JSON.stringify({ name: config.name, relayOnline: link.online, relayState: link.state, mobileOnline, desktopReady: adapter.ready, desktopConnecting: !!desktopConnecting, error: relayError || lastError, pairRequest, fileRequest:files.documents.request, capabilities: { ...adapter.diagnostics().capabilities, 'file.upload': true, 'file.largeChunks': true, 'file.revalidate': true, 'automations.list': true } }));
      if (req.method === 'GET' && url.pathname === '/api/pairing') {
        const pairing = { claimFromMobile:config.mobileClaim === true, v:1, mode:['lan','selfhost'].includes(config.mode)?config.mode:'cloud', relay:config.relay, hostId:config.hostId, name:config.name, pairCode:config.pairCode, key:config.key, pin:config.pin, expiresAt:config.pairExpires };
        const link = 'codexpocket://pair?data=' + Buffer.from(JSON.stringify(pairing)).toString('base64url');
        return res.end(JSON.stringify({ link, qr: await QRCode.toDataURL(link, { width: 420, margin: 2 }), expiresAt: config.pairExpires }));
      }
      if (req.method === 'POST') {
        let body = ''; for await (const part of req) { body += part; if (body.length > 4096) throw new Error('Request too large'); }
        const json = JSON.parse(body || '{}');
        if (url.pathname === '/api/file/decision') {
          files.documents.decide(json);
          return res.end(JSON.stringify({ok:true}));
        }
        if (url.pathname === '/api/decision') {
          if (!pairRequest || json.fingerprint !== pairRequest.fingerprint) throw new Error('配对请求已变化，请刷新');
          await relayRequest(config, '/api/pair/decision', { hostId: config.hostId, fingerprint: json.fingerprint, accept: json.accept === true }); pairRequest = null;
          return res.end(JSON.stringify({ ok: true }));
        }
        if (url.pathname === '/api/reset') {
          const nextCode = secret(), nextKey = secret();
          await relayRequest(config, '/api/pair/reset', { hostId: config.hostId, pairCode: nextCode });
          config.pairCode = nextCode; config.key = nextKey; config.pairExpires = Date.now() + 10 * 60_000;
          files.resetDocuments(); pairRequest = null; channel = null; crypto = new CipherChannel(config.key, config.hostId, 'desktop');
          savePrivate(configPath, JSON.stringify(config, null, 2));
          return res.end(JSON.stringify({ ok: true }));
        }
      }
      res.writeHead(404).end('{}');
    } catch (e) { res.writeHead(400).end(JSON.stringify({ error: e.message })); }
  });
  await new Promise((resolve, reject) => { manager.once('error', reject); manager.listen(port, '127.0.0.1', resolve); });
  connectionLog('connector.started', { mode: config.mode ?? 'cloud' });
  link.start(); void connectDesktop(); desktopRetry = setInterval(connectDesktop, desktopRetryMs);
  return { manager, adapter, reconnect: () => { if (!stopping) { link.reconnect(); void connectDesktop(); } }, status: () => ({ relayOnline: link.online, relayState: link.state, mobileOnline, desktopReady: adapter.ready }), close: async () => {
    connectionLog('connector.stopped');
    stopping = true; adapter.off('diagnostic', adapterDiagnostic); scheduler.close(); preview.close(); clearUpdates(); clearInterval(desktopRetry); link.close(); adapter.close();
    await new Promise(resolve => manager.close(resolve)); ledger.close();
  } };
}

async function main() {
  const command = process.argv[2] ?? 'start';
  if (command === 'init') {
    if (existsSync(CONFIG)) throw new Error('配置已存在；为避免误撤销设备，不会覆盖');
    const arg = key => process.argv[process.argv.indexOf(key) + 1];
    const relay = arg('--relay'), certFile = arg('--cert'), adminFile = arg('--admin-file');
    if (!relay?.startsWith('https://') || !certFile || !adminFile) throw new Error('init --relay https://host:port --cert cert.pem --admin-file admin-token.txt');
    const caCert = readFileSync(certFile, 'utf8'), certificate = new X509Certificate(caCert);
    const config = { relay, name: hostname(), hostId: secret().slice(0, 32), desktopToken: secret(), pairCode: secret(), key: secret(), managerToken: secret(), caCert,
      pin: certificate.fingerprint256.replaceAll(':','').toLowerCase(), contextThreadId: process.env.CODEX_DESKTOP_CONTEXT_THREAD_ID ?? process.env.CODEX_THREAD_ID, pairExpires: Date.now() + 10 * 60_000 };
    if (!config.contextThreadId) throw new Error('需要现有桌面聊天 ID：CODEX_DESKTOP_CONTEXT_THREAD_ID');
    await relayRequest(config, '/api/hosts', { hostId: config.hostId, name: config.name, desktopToken: config.desktopToken, pairCode: config.pairCode }, readFileSync(adminFile, 'utf8').trim());
    savePrivate(CONFIG, JSON.stringify(config, null, 2)); console.log('电脑已注册，配置保存在本机私有目录。'); return;
  }
  const config = JSON.parse(readFileSync(CONFIG, 'utf8'));
  if (command === 'manager-url') { console.log(`http://127.0.0.1:43785/#${config.managerToken}`); return; }
  if (command !== 'start') throw new Error('Supported commands: init, start, manager-url');
  const port = Number(process.env.POCKET_MANAGER_PORT ?? 43785);
  if (!Number.isInteger(port) || port < 1024 || port > 65535) throw new Error('Invalid manager port');
  const lan = config.mode==='lan'?await startLanRelay(config,{dbPath:resolve(dirname(CONFIG),'lan-relay.sqlite')}):null;
  let app;
  try { app = await startCompanion(config, { port, statePath: resolve(dirname(CONFIG), 'commands.sqlite'), configPath: CONFIG }); }
  catch(e){await lan?.close();throw e}
  console.log(`Codex Pocket companion running. Local manager: http://127.0.0.1:${port}`);
  let closing=false;
  for (const signal of ['SIGINT','SIGTERM']) process.on(signal, async () => {if(closing)return;closing=true;await app.close();await lan?.close();process.exit(0)});
}
if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) main().catch(e => { console.error(e.message); process.exitCode = 1; });
