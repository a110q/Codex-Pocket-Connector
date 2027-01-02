import { lstat, opendir } from 'node:fs/promises';
import { homedir } from 'node:os';
import { resolve } from 'node:path';
import { readJson, writePrivate } from './connector-core.mjs';

const folders = ['Desktop','Documents','Downloads'];
// Run in the same process that will later read the file. No enumeration, no
// client-supplied paths and no probing system privacy settings on page load.
export async function checkMacFolder(name, home = homedir()) {
  if (!folders.includes(name)) throw new Error('未知文件夹');
  const path = resolve(home,name);
  if (!(await lstat(path)).isDirectory()) throw new Error('请检查此文件夹的位置');
  const directory = await opendir(path);
  await directory.close();
}

function saved(path) {
  try { return readJson(path) ?? {}; } catch { return {}; }
}

export class RemotePreparation {
  constructor(state, checkFolder = checkMacFolder) {
    this.path = resolve(state,'folder-checks.json');
    this.checkFolder = checkFolder;
  }
  // A last check is a UI hint only. Every actual access still goes through
  // macOS, the paired connection, the thread reference and the file checks.
  summary(binary, paths) {
    const last = saved(this.path);
    const statuses = folders.map(name => last.folders?.[name]);
    const valid = statuses.every(status => ['allowed','denied','missing','unavailable'].includes(status));
    return { checking:!!this.checking, folders:valid ? Object.fromEntries(folders.map((name,i)=>[name,statuses[i]])) : null,
      autoOpen:this.allowed(binary,paths) };
  }
  async check() {
    if (this.checking) throw new Error('正在检查，请在 Mac 上处理系统提示。');
    this.checking = true;
    try {
      const result = {};
      for (const name of folders) {
        try { await this.checkFolder(name); result[name]='allowed'; }
        catch (error) { result[name]=['EACCES','EPERM'].includes(error.code) ? 'denied' : error.code==='ENOENT' ? 'missing' : 'unavailable'; }
      }
      const record = {folders:result};
      writePrivate(this.path,record);
      return record;
    } finally { this.checking=false; }
  }
  allowed(binary, paths) {
    if (!binary) return false;
    const consent = saved(resolve(paths.state,'shared-startup.json'));
    return consent.binary === binary && !!consent.hostId && consent.hostId === saved(paths.config).hostId;
  }
  setAutoOpen(enabled,binary,paths) {
    const hostId = saved(paths.config).hostId;
    if (enabled && (!hostId || !binary)) throw new Error('请先连接 Codex。');
    writePrivate(resolve(paths.state,'shared-startup.json'),enabled ? {binary,hostId} : {});
  }
}
