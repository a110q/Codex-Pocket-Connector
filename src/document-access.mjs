import { randomUUID } from 'node:crypto';
import { lstatSync, realpathSync, statSync } from 'node:fs';
import { basename, extname, normalize } from 'node:path';
import { filePathKey, linkedDocumentPaths } from './file-links.mjs';

export const MAX_DELIVERY_BYTES = 100 * 1024 * 1024;
const formats = new Set('pdf doc docx xls xlsx ppt pptx wps et dps odt ods odp rtf epub csv tsv'.split(' '));
const imageFormats = new Map([['.png','image/png'],['.jpg','image/jpeg'],['.jpeg','image/jpeg'],['.gif','image/gif'],['.webp','image/webp']]);
export function matchesImage(data, mime) {
  return mime === 'image/png' ? data.subarray(0,8).equals(Buffer.from('89504e470d0a1a0a','hex')) :
    mime === 'image/jpeg' ? data[0] === 255 && data[1] === 216 && data[2] === 255 :
    mime === 'image/webp' ? data.toString('latin1',0,4) === 'RIFF' && data.toString('latin1',8,12) === 'WEBP' :
    mime === 'image/gif' && /^GIF8[79]a$/.test(data.toString('latin1',0,6));
}
const lifetime = 120_000;
const explanations = {
  approval_required: '文件在当前对话目录之外。请在电脑连接器确认，只允许手机读取这份文件的当前版本。',
  pending: '请在电脑上的 Codex Pocket 连接器确认。允许后会自动打开。',
  expired: '这次请求已失效，请重新打开文件。',
  denied: '电脑已拒绝这次文件请求。',
  changed: '文件已变更，请重新打开并核对最新版本。',
  missing: '电脑在链接指定的位置找不到文件，请核对文件名或让 Codex 重新交付。',
  unavailable: '电脑无法读取这个文件，请检查文件权限和存储设备。',
  permission: '电脑尚未允许读取此文件。请在 Mac 连接器中检查文件夹权限，或在系统设置的「隐私与安全性」中允许访问。',
  too_large: '文件超过 100 MB 的交付上限，请在电脑上打开或分成较小的文件。',
  unsupported: '无法识别这个本机文件链接，请让 Codex 提供直接指向原件的链接。',
  unsafe: '请选择本机的普通文档，无法通过快捷方式、符号链接或隐藏目录交付。',
  unlinked: '当前对话中找不到对应的交付链接，请刷新对话或让 Codex 重新交付。',
  busy: '电脑还在等待确认另一份文件，请稍后重试。',
  outside: '这个文件在对话目录之外。跨目录打开支持常用图片、PDF 和办公文档。'
};

export function fileIssue(code, path, requestId) {
  return { issue: { code, message: explanations[code], ...(path ? {name:basename(path)} : {}), ...(requestId ? {requestId} : {}) } };
}

export function fileErrorCode(error) {
  if (process.platform === 'darwin' && ['EACCES','EPERM'].includes(error.code)) return 'permission';
  return ['ENOENT','ENOTDIR'].includes(error.code) ? 'missing' : 'unavailable';
}

export function sameDocument(file, stat) {
  return stat.isFile() && stat.dev === file.dev && stat.ino === file.ino && stat.size === file.size &&
    stat.mtimeMs === file.modified && stat.ctimeMs === file.changed;
}

// Only scan assistant prose. No filesystem lookup is allowed for a path supplied
// solely by a client, and a relative path cannot nominate another project's file.
export function referencedDocument(snapshot, key) {
  if (!key) return;
  for (const message of snapshot.messages ?? []) {
    if (message.role !== 'assistant') continue;
    const file = linkedDocumentPaths(message.text, snapshot.thread.cwd).find(path => filePathKey(path) === key);
    if (file) return file;
  }
}

function inspect(path, open = false) {
  const imageMime = open && imageFormats.get(extname(path).toLowerCase());
  if (!imageMime && !formats.has(extname(path).slice(1).toLowerCase())) return fileIssue('outside');
  if (!filePathKey(path) || /[\u202a-\u202e\u2066-\u2069]/u.test(path) ||
      path.split(/[\\/]/).some(part => part.startsWith('.'))) return fileIssue('unsafe');
  try {
    const stat = lstatSync(path);
    if (!stat.isFile() || stat.isSymbolicLink() || filePathKey(realpathSync.native(path)) !== filePathKey(path)) return fileIssue('unsafe');
    if (stat.size > MAX_DELIVERY_BYTES) return fileIssue('too_large', path);
    return { path:normalize(path), ...(imageMime && {imageMime}), size:stat.size, dev:stat.dev, ino:stat.ino, modified:stat.mtimeMs, changed:stat.ctimeMs };
  } catch (error) { return fileIssue(fileErrorCode(error), path); }
}

// Desktop decisions are never RPCs on the phone channel. The manager is the
// only caller of decide(). References, pending requests and grants are distinct.
export class DocumentAccess {
  constructor(now = Date.now) {
    this.now = now;
    this.reset();
  }
  reset() {
    this.pending = null;
    this.receipts = new Map();
    this.grants = new Map();
    this.denied = new Set();
  }
  get request() {
    if (this.pending?.expiresAt <= this.now()) this.pending = null;
    if (!this.pending) return null;
    const { id, threadTitle, file, expiresAt } = this.pending;
    return { id, name:basename(file.path), path:file.path, size:file.size, threadTitle, expiresAt };
  }
  finish(code) {
    const request = this.pending;
    this.pending = null;
    this.receipts.set(request.id, { ...request, code });
    while (this.receipts.size > 16) this.receipts.delete(this.receipts.keys().next().value);
  }
  decide({id,accept}) {
    if (!this.request || this.pending.id !== id || typeof accept !== 'boolean') throw new Error('文件请求已过期或已取消，请核对当前请求。');
    const { file } = this.pending;
    if (!accept) {
      this.denied.add(filePathKey(file.path));
      this.finish('denied');
      return;
    }
    if (!this.matches(file)) {
      this.finish('changed');
      throw new Error('文件已变更，未授予读取权限，请在手机上重新打开。');
    }
    this.denied.delete(filePathKey(file.path));
    this.finish('approved');
  }
  matches(file) {
    try {
      return !lstatSync(file.path).isSymbolicLink() && filePathKey(realpathSync.native(file.path)) === filePathKey(file.path) &&
        sameDocument(file, statSync(file.path));
    } catch { return false; }
  }
  // Pending polls need no Codex history reads. Successful decisions still
  // require a fresh server snapshot before a file handle can be issued.
  poll(args) {
    const { requestId, threadId, link } = args;
    const current = this.request?.id === requestId ? this.pending : this.receipts.get(requestId);
    if (!current || current.threadId !== threadId || current.link !== link ||
        (args.hostId ?? 'local') !== 'local' || current.expiresAt <= this.now()) return fileIssue('expired');
    if (args.access === 'cancel') {
      if (current === this.pending) this.pending = null;
      this.receipts.delete(requestId);
      return fileIssue('expired');
    }
    if (current === this.pending) return fileIssue('pending', current.file.path, requestId);
    if (current.code !== 'approved') return fileIssue(current.code, current.file.path);
    return null;
  }
  find(threadId, key) {
    for (const grant of this.grants.values()) {
      if (grant.threadId !== threadId || filePathKey(grant.file.path) !== key) continue;
      if (this.matches(grant.file)) return grant;
      this.grants.delete(grant.id);
    }
  }
  issueGrant(grant) {
    this.grants.set(grant.id, grant);
    if (this.grants.size > 64) this.grants.delete(this.grants.keys().next().value);
    return { grant };
  }
  resolve(snapshot, args, path) {
    const {access,threadId,link,requestId} = args;
    if ((args.hostId ?? 'local') !== 'local' || (snapshot.thread.hostId ?? 'local') !== 'local' ||
        threadId !== snapshot.thread.id) return fileIssue('unlinked');
    const key = filePathKey(path);
    if (access === 'poll') {
      const issue = this.poll(args);
      if (issue) return issue;
      const approved = this.receipts.get(requestId);
      if (approved.file.path !== path || !this.matches(approved.file)) return fileIssue('changed', path);
      return this.issueGrant(approved);
    }
    const grant = this.find(threadId, key);
    if (grant) return { grant };
    // Only the paired phone's explicit open action can create a direct grant.
    // FileAccess supplies the exact assistant reference from a fresh snapshot.
    // Never turn a legacy refusal or an in-flight review into an acceptance.
    if (access === 'open') {
      if (this.denied.has(key)) return fileIssue('denied', path);
      if (this.request && filePathKey(this.pending.file.path) === key) return fileIssue('busy', path);
      const file = inspect(path,true);
      if (file.issue) return file;
      // Do not grant on extension alone. FileAccess checks the opened file
      // and its signature before this candidate can become a readable handle.
      if (file.imageMime) return { photoCandidate:file };
      return this.issueGrant({ id:randomUUID(), threadId, file });
    }
    if (access !== 'request') {
      return fileIssue(formats.has(extname(path).slice(1).toLowerCase()) ? 'approval_required' : 'outside', path);
    }
    if (this.request) {
      if (this.pending.threadId === threadId && this.pending.link === link) return fileIssue('pending', path, this.pending.id);
      return fileIssue('busy');
    }
    const file = inspect(path);
    if (file.issue) return file;
    const id = randomUUID();
    this.pending = { id, threadId, link, file, expiresAt:this.now()+lifetime,
      threadTitle:String(snapshot.thread.title || '当前对话').replace(/[\x00-\x1f\x7f-\x9f\u202a-\u202e\u2066-\u2069]/gu,' ').slice(0,160) };
    return fileIssue('pending', path, id);
  }
}
