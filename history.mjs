import { digest } from './protocol.mjs';

const PAGE_BYTES = 384 * 1024;
const keyOf = message => message.key ?? `${message.turnId}:${message.id}`;
const storeKey = args => JSON.stringify([args.hostId ?? 'local', args.threadId]);
function compact(message) {
  const text = String(message.text ?? ''), detail = message.detail ?? text;
  const end = text.length > 4000 && /[\uD800-\uDBFF]/.test(text[3999]) ? 3999 : 4000;
  return { id: message.id, key: keyOf(message), turnId: message.turnId, order: message.order, role: message.role, type: message.type, status: message.status, title: message.title, tool: message.tool,
    ...(Number.isSafeInteger(message.createdAt) && message.createdAt > 0 && message.createdAt <= 8.64e15 ? { createdAt: message.createdAt } : {}),
    ...(Number.isSafeInteger(message.durationMs) && message.durationMs >= 0 ? { durationMs: message.durationMs } : {}),
    ...(message.type === 'queuedUserMessage' && message.queueVersion ? { queueVersion: message.queueVersion, queueActions: message.queueActions } : {}),
    ...(message.type === 'queuedUserMessage' && message.queueImageCount ? { queueImageCount: message.queueImageCount } : {}),
    ...(message.role === 'user' && typeof message.clientUserMessageId === 'string' && message.clientUserMessageId.length <= 256
      ? { clientUserMessageId: message.clientUserMessageId } : {}),
    text: text.slice(0, end), attachments: message.attachments, questionReplies: text.length <= 4000 ? message.questionReplies : undefined, textComplete: text.length <= 4000, textLength: text.length, sourceTruncated: message.sourceTruncated === true, contentVersion: digest(text), detailVersion: digest(detail), hasDetail: message.detail != null, relatedThreads: message.relatedThreads, command: message.command?.slice(0, 500), exitCode: message.exitCode };
}

// Keep complete desktop snapshots locally; only bounded, explicitly paged
// records cross the relay. No text or tool result is silently discarded.
export class HistoryStore {
  constructor() { this.snapshots = new Map(); this.loading = new Map(); }
  put(snapshot) {
    const key = storeKey({ hostId: snapshot.thread.hostId, threadId: snapshot.thread.id });
    const current = this.snapshots.get(key);
    if (current?.source === 'desktop-live' && snapshot.source === current.source && snapshot.streamId === current.streamId && Number.isSafeInteger(current.revision) && Number.isSafeInteger(snapshot.revision) && (current.revision > snapshot.revision || (current.revision === snapshot.revision && (current.queueRevision ?? 0) > (snapshot.queueRevision ?? 0)))) return this.page({ hostId: current.thread.hostId, threadId: current.thread.id });
    this.snapshots.delete(key); this.snapshots.set(key, snapshot);
    while (this.snapshots.size > 4) this.snapshots.delete(this.snapshots.keys().next().value);
    return this.page({ hostId: snapshot.thread.hostId, threadId: snapshot.thread.id });
  }
  get(args) {
    const snapshot = this.snapshots.get(storeKey(args));
    if (!snapshot) throw new Error('会话缓存已更新，请重新打开对话');
    return snapshot;
  }
  async access(action, args, load) {
    const key = storeKey(args);
    let snapshot = this.snapshots.get(key);
    if (!snapshot || (action === 'thread.search' && args.cursor == null)) {
      let pending = this.loading.get(key);
      if (!pending) {
        pending = Promise.resolve().then(load).then(value => {
          if (storeKey({ threadId: value.thread.id, hostId: value.thread.hostId }) !== key) throw new Error('会话身份不匹配，请重试');
          this.put(value); return this.get(args);
        });
        this.loading.set(key, pending);
      }
      try { snapshot = await pending; } finally { if (this.loading.get(key) === pending) this.loading.delete(key); }
    }
    // Use the retained reference: another background notification may evict
    // this entry while a concurrent recovery is completing.
    if (action === 'thread.search') return this.search(args, snapshot);
    return action === 'thread.history' ? this.page(args, snapshot) : this.read(args, snapshot);
  }
  page(args, snapshot = this.get(args)) {
    const all = snapshot.messages ?? [];
    if ([args.before, args.after, args.around].filter(value => value != null).length > 1) throw new Error('历史位置无效');
    const indexOf = key => {
      const index = all.findIndex(message => keyOf(message) === key);
      if (index < 0) throw new Error('历史位置已变化，请重新搜索或刷新会话');
      return index;
    };
    let end = all.length;
    if (args.before != null) {
      end = indexOf(args.before);
    }
    const messages = []; let bytes = 0, start = end;
    if (args.after != null || args.around != null) {
      start = args.around != null ? indexOf(args.around) : indexOf(args.after) + 1;
      end = start;
      // Put the target in the page first; large preceding records cannot push
      // it out of the byte budget. Eight earlier records provide context.
      if (args.around != null) {
        const target = compact(all[end++]); messages.push(target); bytes += Buffer.byteLength(JSON.stringify(target));
        while (start > 0 && messages.length < 9) {
          const message = compact(all[start - 1]), size = Buffer.byteLength(JSON.stringify(message));
          if (bytes + size > PAGE_BYTES) break;
          messages.unshift(message); bytes += size; start--;
        }
      }
      while (end < all.length && messages.length < 40) {
        const message = compact(all[end]), size = Buffer.byteLength(JSON.stringify(message));
        if (messages.length && bytes + size > PAGE_BYTES) break;
        messages.push(message); bytes += size; end++;
      }
    } else while (start > 0 && messages.length < 40) {
      const message = compact(all[start - 1]); const size = Buffer.byteLength(JSON.stringify(message));
      if (messages.length && bytes + size > PAGE_BYTES) break;
      messages.unshift(message); bytes += size; start--;
    }
    // Diffs are part of the timeline; their full form is read via message.read.
    return { ...snapshot, messages, diffs: [], history: { total: all.length, hasEarlier: start > 0, before: messages[0]?.key ?? null, hasLater: end < all.length, after: messages.at(-1)?.key ?? null, complete: snapshot.historyComplete === true }, truncated: false };
  }
  search(args, snapshot = this.get(args)) {
    const query = typeof args.query === 'string' ? args.query.trim() : '';
    if (!query || query.length > 256) throw new Error('请输入 1–256 个字符的搜索词');
    const pattern = new RegExp(query.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'iu');
    const matches = [];
    for (const message of snapshot.messages ?? []) {
      // Only normalized, desktop-visible text enters this store. Private
      // reasoning and hidden system/developer records never enter the index.
      for (const mode of ['text', 'detail']) {
        const text = String((mode === 'text' ? message.text : message.detail) ?? '');
        const match = pattern.exec(text);
        if (!match) continue;
        let start = Math.max(0, match.index - 65), end = Math.min(text.length, match.index + match[0].length + 110);
        if (start > 0 && /[\uDC00-\uDFFF]/.test(text[start])) start--;
        if (end < text.length && /[\uD800-\uDBFF]/.test(text[end - 1])) end++;
        const prefix = start > 0 ? '…' : '';
        let contextOffset = Math.max(0, match.index - 160), lines = 0;
        for (let index = match.index - 1; index >= contextOffset; index--) {
          if (text[index] === '\n' && ++lines === 3) { contextOffset = index + 1; break; }
        }
        if (contextOffset > 0 && /[\uDC00-\uDFFF]/.test(text[contextOffset])) contextOffset--;
        matches.push({ key: keyOf(message), id: message.id, turnId: message.turnId, order: message.order,
          role: message.role, title: message.title, mode, offset: match.index, contextOffset, version: digest(text),
          snippet: prefix + text.slice(start, end) + (end < text.length ? '…' : ''),
          matchStart: prefix.length + match.index - start, matchEnd: prefix.length + match.index - start + match[0].length });
        break; // One result per record; prefer its visible text over detail.
      }
    }
    const records = snapshot.messages ?? [], truncatedRecords = records.filter(message => message.sourceTruncated).length;
    const complete = snapshot.historyComplete === true && truncatedRecords === 0;
    const version = digest(JSON.stringify([storeKey(args), query, records.length, complete, matches.map(m => [m.key, m.mode, m.version])]));
    const offset = args.cursor?.offset ?? 0;
    if (args.cursor != null && (args.cursor.version !== version || !Number.isSafeInteger(offset) || offset < 0 || offset >= matches.length)) throw new Error('对话内容已更新，请重新搜索');
    const results = matches.slice(offset, offset + 40), next = offset + results.length;
    return { query, results, total: matches.length, searchedRecords: records.length, complete, truncatedRecords,
      nextCursor: next < matches.length ? { version, offset: next } : null };
  }
  read(args, snapshot = this.get(args)) {
    const message = snapshot.messages.find(message => keyOf(message) === args.messageKey);
    if (!message) throw new Error('记录已变化，请刷新会话');
    const mode = args.mode ?? 'text';
    if (!['text', 'detail'].includes(mode)) throw new Error('Invalid content mode');
    const text = String(mode === 'detail' ? message.detail ?? message.text ?? '' : message.text ?? '');
    const version = digest(text);
    if (args.version !== version) throw new Error('内容正在更新，请关闭详情后重新打开');
    let offset = args.offset ?? 0;
    if (!Number.isSafeInteger(offset) || offset < 0 || offset > text.length) throw new Error('Invalid content offset');
    // Search may start in the middle of a UTF-16 pair; include the full symbol.
    if (offset > 0 && /[\uDC00-\uDFFF]/.test(text[offset]) && /[\uD800-\uDBFF]/.test(text[offset - 1])) offset--;
    let end = Math.min(offset + 24000, text.length);
    if (end < text.length && /[\uD800-\uDBFF]/.test(text[end - 1])) end--;
    return { text: text.slice(offset, end), offset, nextOffset: end, total: text.length, done: end === text.length, version };
  }
}
