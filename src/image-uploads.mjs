import { mkdirSync, existsSync, readFileSync, writeFileSync, statSync, lstatSync, realpathSync, readdirSync, rmSync, renameSync, appendFileSync } from 'node:fs';
import { basename, resolve } from 'node:path';
import { randomUUID } from 'node:crypto';
import { digest } from './protocol.mjs';
import { sameDocument, matchesImage } from './document-access.mjs';

// Local upload candidates are intentionally absent from JSON, including the
// snapshot sent to the phone. Only FileAccess may promote a verified upload.
export const uploadCandidates = Symbol('uploadCandidates');
const uploadName = /^([a-f0-9-]{36})\.(png|jpg|webp|gif)$/i;
export const isUploadImage = path => uploadName.test(basename(path));

const MAX_IMAGE = 10 * 1024 * 1024, MAX_CHUNK = 192 * 1024;
const extensions = { 'image/png': 'png', 'image/jpeg': 'jpg', 'image/webp': 'webp', 'image/gif': 'gif' };

// Codex can replace a localImage with a data URL when it accepts a queue
// entry. Keep only a fingerprint. The data URL itself never grants access.
export function inlineImageIdentity(part) {
  if (part?.type !== 'image' || typeof part.url !== 'string') return;
  const prefix = /^data:(image\/(?:jpeg|png|webp|gif));base64,/.exec(part.url);
  if (!prefix) return;
  const body = part.url.slice(prefix[0].length);
  if (body.length < 16 || body.length > Math.ceil(MAX_IMAGE / 3) * 4 || body.length % 4) return;
  const bytes = Buffer.from(body,'base64');
  if (bytes.length > MAX_IMAGE || bytes.toString('base64') !== body) return;
  return {mime:prefix[1],size:bytes.length,sha256:digest(bytes)};
}

function uploadKey(pairing,threadId,clientId,image) {
  return JSON.stringify([pairing,threadId,clientId,image.mime,image.size,image.sha256]);
}
// Only opaque upload IDs cross the encrypted channel. Never accept a phone's
// filesystem path as a Codex attachment. Finished images remain for chat history.
export class ImageUploads {
  constructor(directory, pairing = () => '') {
    this.directory = resolve(directory);
    this.pairing = pairing;
    mkdirSync(this.directory, { recursive: true, mode: 0o700 });
    this.root = realpathSync(this.directory);
    this.boundImages = new Map();
    this.prune(true);
  }
  path(id, suffix) { if (!/^[a-f0-9-]{36}$/i.test(id ?? '')) throw Error('图片上传标识无效'); return resolve(this.directory, `${id}.${suffix}`); }
  load(id) { try { return JSON.parse(readFileSync(this.path(id, 'json'), 'utf8')); } catch { throw Error('图片上传已失效，请重新选择图片'); } }
  owned(id) {
    const meta = this.load(id);
    if (meta.id !== id || (meta.pairing && meta.pairing !== this.pairing())) throw Error('图片不属于当前配对，请重新选择图片');
    return meta;
  }
  save(meta) { const file = this.path(meta.id, 'json'); writeFileSync(`${file}.tmp`, JSON.stringify(meta), { mode: 0o600 }); renameSync(`${file}.tmp`, file); }
  indexUpload(meta) {
    if (!meta.done || !meta.identity || !meta.pairing || !Array.isArray(meta.messages) || !Object.hasOwn(extensions,meta.mime)) return;
    for (const clientId of meta.messages.slice(-16)) {
      this.boundImages.set(uploadKey(meta.pairing,meta.threadId,clientId,meta),this.path(meta.id,extensions[meta.mime]));
    }
  }
  prune(rebuildIndex = false) {
    for (const name of readdirSync(this.directory).filter(n => /^[a-f0-9-]{36}\.json$/i.test(n))) {
      const meta = this.load(name.slice(0, -5));
      if (rebuildIndex && name === meta.id + '.json') this.indexUpload(meta);
      if (!meta.done && Date.now() - meta.createdAt > 24 * 3600_000) this.#discardPartial(name.slice(0,-5));
    }
  }
  start({ uploadId = randomUUID(), threadId, size, mime, sha256 }) {
    this.path(uploadId, 'json');
    if (typeof threadId !== 'string' || !threadId || threadId.length > 200 || !Number.isSafeInteger(size) || size < 12 || size > MAX_IMAGE || !extensions[mime] || !/^[a-f0-9]{64}$/.test(sha256 ?? '')) throw Error('图片格式或大小无效（支持 PNG、JPEG、WebP、GIF，单张最多 10 MB）');
    if (existsSync(this.path(uploadId, 'json'))) {
      const old = this.owned(uploadId);
      if (old.threadId !== threadId || old.size !== size || old.mime !== mime || old.sha256 !== sha256) throw Error('图片上传标识已用于其他图片');
      return { uploadId, nextOffset: statSync(this.path(uploadId, old.done ? extensions[mime] : 'part')).size, done: !!old.done };
    }
    this.prune();
    const partials = readdirSync(this.directory).filter(n => n.endsWith('.part'));
    if (partials.length >= 12 || partials.reduce((n, name) => n + statSync(resolve(this.directory, name)).size, 0) + size > 100 * 1024 * 1024) throw Error('未完成的图片过多，请稍后重试');
    writeFileSync(this.path(uploadId, 'part'), Buffer.alloc(0), { mode: 0o600, flag: 'wx' });
    this.save({ id: uploadId, threadId, size, mime, sha256, pairing:this.pairing(), createdAt: Date.now(), done: false });
    return { uploadId, nextOffset: 0, done: false };
  }
  chunk({ uploadId, offset, data }) {
    const meta = this.owned(uploadId), file = this.path(uploadId, meta.done ? extensions[meta.mime] : 'part'), current = statSync(file).size;
    if (!Number.isSafeInteger(offset) || offset < 0 || typeof data !== 'string' || data.length > MAX_CHUNK * 4 / 3 + 4 || !/^[A-Za-z0-9+/]*={0,2}$/.test(data)) throw Error('图片分片无效');
    const bytes = Buffer.from(data, 'base64');
    if (!bytes.length || bytes.length > MAX_CHUNK || offset + bytes.length > meta.size) throw Error('图片分片大小无效');
    if (offset < current && offset + bytes.length <= current && readFileSync(file).subarray(offset, offset + bytes.length).equals(bytes)) return { uploadId, nextOffset: current };
    if (meta.done || offset !== current) throw Error('图片分片顺序不一致，请重新上传');
    appendFileSync(file, bytes); return { uploadId, nextOffset: current + bytes.length };
  }
  finish({ uploadId }) {
    const meta = this.owned(uploadId), file = this.path(uploadId, meta.done ? extensions[meta.mime] : 'part');
    const before = lstatSync(file);
    if (!before.isFile()) throw Error('图片路径已变化，请重新选择图片');
    const bytes = readFileSync(file);
    if (bytes.length !== meta.size || digest(bytes) !== meta.sha256 || !matchesImage(bytes, meta.mime)) throw Error('图片完整性校验失败，请重新选择图片');
    if (!meta.done) {
      const path = this.path(uploadId, extensions[meta.mime]);
      renameSync(file, path);
      const stat = lstatSync(path);
      if (!stat.isFile() || stat.ino !== before.ino || stat.dev !== before.dev || stat.mtimeMs !== before.mtimeMs || stat.size !== meta.size) throw Error('图片内容已变化，请重新选择图片');
      meta.done = true;
      meta.identity = {dev:stat.dev, ino:stat.ino, modified:stat.mtimeMs, changed:stat.ctimeMs, size:stat.size};
      this.save(meta);
    }
    return { uploadId, done: true };
  }
  cancel({ uploadId }) {
    const meta = this.owned(uploadId);
    if (meta.done) return { done: true };
    return this.#discardPartial(uploadId);
  }
  #discardPartial(uploadId) {
    rmSync(this.path(uploadId, 'part'), { force: true }); rmSync(this.path(uploadId, 'json'), { force: true }); return { cancelled: true };
  }
  resolve(ids = [], threadId, clientId) {
    if (!Array.isArray(ids) || ids.length > 4 || new Set(ids).size !== ids.length) throw Error('每条消息最多添加 4 张图片');
    const images = ids.map(id => {
      const meta = this.owned(id);
      if (!meta.done || meta.threadId !== threadId) throw Error('图片未上传完成或不属于当前对话');
      const path = this.path(id, extensions[meta.mime]);
      if (meta.identity && !sameDocument(meta.identity,lstatSync(path))) throw Error('图片已变化，请重新选择图片');
      return {meta,path};
    });
    for (const {meta} of images) if (clientId && meta.pairing && meta.identity && !meta.messages?.includes(clientId)) {
      // A retry can reuse an upload. Keep only recent bounded request IDs.
      if (meta.messages?.length >= 16) this.boundImages.delete(uploadKey(meta.pairing,threadId,meta.messages[0],meta));
      meta.messages = [...(meta.messages ?? []).slice(-15), clientId];
      this.save(meta);
      this.indexUpload(meta);
    }
    return images.map(image => image.path);
  }
  boundImage(candidate, threadId, clientId, scope) {
    if (!clientId || !candidate) return;
    const inline = typeof candidate !== 'string';
    const path = inline ? this.boundImages.get(uploadKey(this.pairing(),threadId,clientId,candidate)) : candidate;
    if (!path) return;
    const match = uploadName.exec(basename(path));
    if (!match) return;
    const [,id,extension] = match;
    try {
      // Check the exact connector-owned name before touching the filesystem.
      if (path !== this.path(id,extension)) return;
      const meta = this.owned(id);
      if (inline && (candidate.sha256 !== meta.sha256 || candidate.size !== meta.size || candidate.mime !== meta.mime)) return;
      if (!meta.done || !meta.pairing || !meta.identity || meta.threadId !== threadId || !meta.messages?.includes(clientId) ||
          path !== this.path(id,extensions[meta.mime]) || !sameDocument(meta.identity,lstatSync(path))) return;
      const canonical = realpathSync(path);
      if (canonical !== resolve(this.root,basename(path))) return;
      const artifactId = digest(JSON.stringify([scope,meta.pairing,threadId,clientId,id,meta.sha256])).slice(0,32);
      return {artifact:{id:artifactId,type:'image',available:true,mime:meta.mime,name:'图片.'+extensions[meta.mime],size:meta.size,path:'pocket-image:'+artifactId},
        file:{...meta.identity,path:canonical,sourcePath:path,root:this.root,pairing:meta.pairing}};
    } catch { /* Missing, stale and foreign uploads remain count-only. */ }
  }
  call(action, args) { const method = action.replace('image.upload.', ''); if (!['start', 'chunk', 'finish', 'cancel'].includes(method)) throw Error('不支持的图片操作'); return this[method](args); }
}
