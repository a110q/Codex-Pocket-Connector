import { randomBytes, randomUUID, createHash, hkdfSync, createCipheriv, createDecipheriv, timingSafeEqual } from 'node:crypto';

export const PROTOCOL = 1;
export const MAX_FRAME = 2 * 1024 * 1024;
// Ordinary attachments only. Whole MB must fit Android Int and byte counts
// must stay exact in JavaScript. Presets in the phone UI are not limits.
export const DEFAULT_UPLOAD_MB = 50;
export const MAX_UPLOAD_MB = 2_147_483_647;
export function validUploadMB(value) {
  return Number.isInteger(value) && value >= 1 && value <= MAX_UPLOAD_MB;
}
export const secret = () => randomBytes(32).toString('base64url');
export const digest = value => createHash('sha256').update(value).digest('hex');
export function equalHash(a, b) {
  return typeof a === 'string' && typeof b === 'string' && a.length === b.length && timingSafeEqual(Buffer.from(a), Buffer.from(b));
}
export function checkSecret(value) { return typeof value === 'string' && /^[A-Za-z0-9_-]{43}$/.test(value); }
export function checkHost(value) { return typeof value === 'string' && /^[A-Za-z0-9_-]{16,64}$/.test(value); }

// Standard HKDF-SHA256 and AES-256-GCM; separate keys for the two directions.
export function deriveKey(pairKey, hostId, direction) {
  return Buffer.from(hkdfSync('sha256', Buffer.from(pairKey, 'base64url'), Buffer.from(hostId), Buffer.from(`codex-pocket/v1/${direction}`), 32));
}
export class CipherChannel {
  constructor(pairKey, hostId, role) {
    if (!checkSecret(pairKey) || !checkHost(hostId) || !['desktop', 'mobile'].includes(role)) throw new Error('Invalid channel configuration');
    this.hostId = hostId;
    this.outgoing = role === 'desktop' ? 'desktop-to-mobile' : 'mobile-to-desktop';
    this.incoming = role === 'desktop' ? 'mobile-to-desktop' : 'desktop-to-mobile';
    this.sendKey = deriveKey(pairKey, hostId, this.outgoing);
    this.receiveKey = deriveKey(pairKey, hostId, this.incoming);
    this.sid = randomUUID(); this.seq = 0; this.received = new Map();
  }
  aad(direction, sid, seq) { return Buffer.from(`codex-pocket/v1|${this.hostId}|${direction}|${sid}|${seq}`); }
  encrypt(payload) {
    const seq = ++this.seq, iv = randomBytes(12);
    const cipher = createCipheriv('aes-256-gcm', this.sendKey, iv);
    cipher.setAAD(this.aad(this.outgoing, this.sid, seq));
    const content = Buffer.concat([cipher.update(JSON.stringify(payload)), cipher.final(), cipher.getAuthTag()]);
    if (content.length > MAX_FRAME - 1024) throw new Error('Message is too large');
    return { v: 1, sid: this.sid, seq, iv: iv.toString('base64url'), data: content.toString('base64url') };
  }
  decrypt(frame) {
    if (frame?.v !== 1 || typeof frame.sid !== 'string' || frame.sid.length > 64 || !Number.isSafeInteger(frame.seq) || frame.seq < 1) throw new Error('Invalid encrypted frame');
    if ((this.received.get(frame.sid) ?? 0) >= frame.seq) throw new Error('Replayed frame');
    const iv = Buffer.from(frame.iv ?? '', 'base64url'), data = Buffer.from(frame.data ?? '', 'base64url');
    if (iv.length !== 12 || data.length < 16 || data.length > MAX_FRAME) throw new Error('Invalid ciphertext');
    const cipher = createDecipheriv('aes-256-gcm', this.receiveKey, iv);
    cipher.setAAD(this.aad(this.incoming, frame.sid, frame.seq));
    cipher.setAuthTag(data.subarray(-16));
    const plaintext = Buffer.concat([cipher.update(data.subarray(0, -16)), cipher.final()]);
    const payload = JSON.parse(plaintext.toString('utf8'));
    this.received.set(frame.sid, frame.seq);
    if (this.received.size > 64) this.received.delete(this.received.keys().next().value);
    return payload;
  }
}

export const ACTIONS = new Set(['command.status','thread.rename', 'workspace.list','workspace.search','workspace.read','git.status','git.diff','git.commit','git.push','git.pr.create','review.start','extensions.list','skill.read','skill.save','skill.delete','skill.set','plugin.list','plugin.install','plugin.uninstall','plugin.set','automations.list','automation.save','automation.delete','automation.run','account.usage','mcp.list','mcp.login','file.upload.start', 'file.upload.chunk', 'file.upload.finish', 'file.upload.cancel', 'image.upload.start', 'image.upload.chunk', 'image.upload.finish', 'image.upload.cancel', 'threads.list', 'projects.list', 'models.list', 'thread.read', 'thread.history', 'message.read', 'thread.create', 'message.send', 'turn.stop', 'approval.respond', 'file.read', 'thread.settings.update', 'thread.archive', 'thread.unarchive', 'thread.delete', 'preview.open', 'preview.close', 'preview.connect', 'preview.write', 'preview.read', 'preview.disconnect']);
export const MUTATIONS = new Set(['thread.rename','git.commit','git.push','git.pr.create','review.start','skill.save','skill.delete','skill.set','plugin.install','plugin.uninstall','plugin.set','automation.save','automation.delete','automation.run','mcp.login','thread.create', 'message.send', 'turn.stop', 'approval.respond', 'thread.settings.update', 'thread.archive', 'thread.unarchive', 'thread.delete']);
ACTIONS.add('file.resolve');
ACTIONS.add('thread.search');
ACTIONS.add('preview.file.open');
ACTIONS.add('preview.workspace.open');
// An older connector must reject a mode it cannot honor, not silently send now.
ACTIONS.add('message.submit');
MUTATIONS.add('message.submit');
ACTIONS.add('queue.manage');
MUTATIONS.add('queue.manage');
// This is a distinct, user-confirmed operation. An old connector must not
// interpret it as an edit of the original conversation or as a new message.
ACTIONS.add('thread.settings.fork');
MUTATIONS.add('thread.settings.fork');
export const isMessage = action => action === 'message.send' || action === 'message.submit';
export function validateCommand(command) {
  if (!command || !/^[a-f0-9-]{36}$/i.test(command.id ?? '') || !ACTIONS.has(command.action)) throw new Error('Unsupported request');
  if (!Number.isFinite(command.sentAt) || Math.abs(Date.now() - command.sentAt) > 5 * 60_000) throw new Error('请求已过期，请重新操作');
  if (!command.args || typeof command.args !== 'object' || Array.isArray(command.args)) throw new Error('Invalid request arguments');
  if (command.action === 'command.status') {
    if (!MUTATIONS.has(command.args.action)) throw new Error('Invalid operation receipt request');
    validateCommand({ ...command.args, sentAt: command.sentAt });
  }
  if (command.action === 'message.submit') {
    const { threadId, expectedTurnId, mode, expectedStoppedTurnId, model, thinking } = command.args;
    if (typeof threadId !== 'string' || !threadId.trim() || typeof expectedTurnId !== 'string' || !expectedTurnId.trim() ||
        !['queue', 'steer'].includes(mode) || expectedStoppedTurnId !== undefined || model !== undefined || thinking !== undefined) {
      throw new Error('发送方式或任务标识无效，请刷新对话。');
    }
  }
  if (command.action === 'queue.manage') {
    const { threadId, queuedSubmissionId, operation, version, expectedTurnId, text } = command.args;
    const validId = value => typeof value === 'string' && value.trim() && value.length <= 256;
    const fields = ['threadId','hostId','queuedSubmissionId','operation','version'];
    if (operation === 'edit') fields.push('text');
    if (operation === 'steer') fields.push('expectedTurnId');
    if (Object.keys(command.args).some(key => !fields.includes(key)) || !validId(threadId) || !validId(queuedSubmissionId) || !['edit','remove','steer','side'].includes(operation) ||
        typeof version !== 'string' || !/^[a-f0-9]{64}$/.test(version) || (operation === 'steer' && !validId(expectedTurnId)) ||
        (operation === 'edit' && (typeof text !== 'string' || !text.trim() || text.length > 4000))) throw new Error('排队操作无效，请刷新对话。');
  }
  if (isMessage(command.action) || command.action === 'thread.create') {
    if (typeof command.args.text !== 'string' || (!command.args.text.trim() && !command.args.imageUploadIds?.length && !command.args.fileUploadIds?.length) || command.args.text.length > 100_000) throw new Error('消息不能为空或过长');
  }
  if (command.args.imageUploadIds !== undefined && (!Array.isArray(command.args.imageUploadIds) || command.args.imageUploadIds.length > 4 || command.args.imageUploadIds.some(id => typeof id !== 'string' || !/^[a-f0-9-]{36}$/i.test(id)))) throw new Error('图片上传标识无效');
  if (command.args.fileUploadIds !== undefined && (!Array.isArray(command.args.fileUploadIds) || command.args.fileUploadIds.length > 4 || command.args.fileUploadIds.some(id => typeof id !== 'string' || !/^[a-f0-9-]{36}$/i.test(id)))) throw new Error('文件上传标识无效');
  if (['thread.read','thread.history','message.read','message.send','turn.stop','approval.respond','file.read','file.resolve','preview.file.open','thread.settings.update','thread.archive','thread.unarchive','thread.delete'].includes(command.action) && typeof command.args.threadId !== 'string') throw new Error('Missing thread');
  if (command.action === 'thread.search') {
    if (typeof command.args.threadId !== 'string' || !command.args.threadId.length) throw new Error('Missing thread');
    if (typeof command.args.query !== 'string' || !command.args.query.trim() || command.args.query.length > 256) throw new Error('请输入 1–256 个字符的搜索词');
    if (command.args.cursor != null && (typeof command.args.cursor !== 'object' || Array.isArray(command.args.cursor) || typeof command.args.cursor.version !== 'string' || !Number.isSafeInteger(command.args.cursor.offset) || command.args.cursor.offset < 0)) throw new Error('搜索位置无效，请重新搜索');
  }
  if (command.action === 'file.resolve' && (typeof command.args.link !== 'string' || !command.args.link.length || command.args.link.length > 8192)) throw new Error('无效的文件链接');
  if (command.action === 'file.resolve' && command.args.access !== undefined) {
    const { access, requestId, hostId, threadId } = command.args;
    const polling = access === 'poll' || access === 'cancel';
    if (!['check','open','request','poll','cancel'].includes(access) || !threadId.trim() || threadId.length > 256 ||
        (hostId !== undefined && (typeof hostId !== 'string' || !hostId || hostId.length > 256)) ||
        (polling ? typeof requestId !== 'string' || !/^[a-f0-9-]{36}$/i.test(requestId) : requestId !== undefined) ||
        Object.keys(command.args).some(key => !['threadId','hostId','link','access','requestId'].includes(key))) {
      throw new Error('文件请求无效，请重新打开。');
    }
  }
  if (command.action === 'preview.workspace.open' && (typeof command.args.path !== 'string' || !command.args.path.length || command.args.path.length > 4096)) throw new Error('无效的项目文件');
  if (command.action === 'preview.file.open' && (typeof command.args.artifactId !== 'string' || !/^[a-f0-9]{32}$/.test(command.args.artifactId))) throw new Error('无效的文件标识');
  if (command.args.fileReferences !== undefined && (!Array.isArray(command.args.fileReferences) || command.args.fileReferences.length>20 || command.args.fileReferences.some(p=>typeof p!=='string'||p.length>4096))) throw new Error('项目文件引用无效');
  return command;
}
