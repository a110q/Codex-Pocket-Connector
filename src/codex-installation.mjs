import path from 'node:path';
import os from 'node:os';
import { existsSync, readFileSync, mkdirSync, writeFileSync, renameSync } from 'node:fs';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { randomUUID } from 'node:crypto';

const execute = promisify(execFile);
export function codexCandidates({ selected = '', env = process.env, executable = process.execPath, platform = process.platform } = {}) {
  const p = platform === 'win32' ? path.win32 : path.posix;
  const windows = platform === 'win32';
  const roots = [];
  if (selected && p.isAbsolute(selected)) {
    // Only ascend through a known application layout. Looking up three arbitrary
    // parents can attach a missing selection to an unrelated sibling's CLI.
    const chosen = p.normalize(selected);
    roots.push(chosen);
    if (windows) {
      if (/^(?:Codex|ChatGPT)\.exe$/i.test(p.basename(chosen))) roots.push(p.dirname(chosen));
      const app = chosen.match(/^(.+)\\resources(?:\\codex-cli(?:\\bin)?)?(?:\\codex\.exe)?\\?$/i)?.[1];
      if (app) roots.push(app);
    } else {
      const bundle = chosen.match(/^(.+\.app)\/Contents(?:\/(?:MacOS\/(?:Codex|ChatGPT)|Resources(?:\/codex-cli(?:\/bin)?)?(?:\/codex)?))?\/?$/i)?.[1];
      if (bundle) roots.push(bundle);
    }
  }
  if(!selected) try { const supplied=JSON.parse(env.POCKET_CODEX_ROOTS || '[]'); if(Array.isArray(supplied)) roots.push(...supplied.filter(x=>typeof x==='string'&&p.isAbsolute(x))); } catch {}
  if (!selected && platform === 'darwin') roots.push('/Applications/Codex.app', '/Applications/ChatGPT.app', p.join(os.homedir(),'Applications/Codex.app'), p.join(os.homedir(),'Applications/ChatGPT.app'));
  if (!selected && windows) {
    if (env.LOCALAPPDATA) for(const r of ['Programs/Codex','Programs/ChatGPT','OpenAI/Codex']) roots.push(p.join(env.LOCALAPPDATA,r));
    if (env.ProgramFiles) for(const r of ['Codex','ChatGPT']) roots.push(p.join(env.ProgramFiles,r));
  }
  if(!selected) roots.push(p.resolve(p.dirname(executable),'..','..'));
  const names = windows ? ['codex.exe'] : ['codex'];
  const layouts = ['Contents/Resources/codex-cli/bin','Contents/Resources/codex-cli','resources/codex-cli/bin','app/resources/codex-cli/bin','resources/codex-cli','app/resources/codex-cli','resources','app/resources','codex-cli/bin','codex-cli'];
  if (platform === 'darwin') layouts.push('Contents/Resources');
  const result = selected ? [] : [env.POCKET_CODEX_CLI];
  for (const root of [...new Set(roots)]) for(const layout of layouts) for(const name of names) result.push(p.join(root,layout,name));
  // Only an explicit file selection may be a standalone CLI. Installed GUI
  // Codex.exe is considered after the known resources layouts, never inferred.
  if (selected && names.includes(p.basename(selected).toLowerCase())) result.push(selected);
  return [...new Set(result.filter(x=>x&&p.isAbsolute(x)))];
}
export function resolveCodexCLI(options = {}) {
  const exists=options.exists ?? existsSync;
  const found=codexCandidates(options).find(exists);
  if (!found) throw new Error('未找到 Codex 运行程序。请选择 Codex 安装目录，或安装并登录 Codex 后重试。');
  return found;
}

export function codexLaunchError(error, platform = process.platform, stage = 'discovery') {
  const code = error?.killed ? 'ETIMEDOUT' : error?.code ?? 'UNKNOWN';
  let message;
  if (code === 'EPERM' || code === 'EACCES') message = `${platform === 'win32' ? 'Windows ' : '系统'}未允许启动 Codex。已检查可用的安装位置，请检查 Codex 的应用权限，或重新选择安装目录。可导出连接诊断协助排查。`;
  else if (code === 'ENOENT' || code === 'ENOTDIR') message = '未找到可运行的 Codex 命令行程序。请确认已安装 Codex，或在下方选择安装目录。';
  else if (code === 'ETIMEDOUT') message = '检查 Codex 运行程序超时。请确认 Codex 可以正常打开后重新连接，也可导出连接诊断。';
  else if (code === 'ENOEXEC' || code === 'EINVAL' || code === 'EISDIR') message = '找到的程序不是 Codex CLI，或无法在当前系统运行。请重新选择 Codex 安装目录。';
  else message = 'Codex 运行程序未能启动。已检查可用的安装位置，请重新选择安装目录，或导出连接诊断协助排查。';
  return Object.assign(new Error(message), { code, stage: error?.stage ?? stage });
}

export function preferredLaunchError(errors, platform) {
  // Keep a real execution denial instead of hiding it behind a later stale path.
  const error = errors.find(error => ['EPERM', 'EACCES'].includes(error.code))
    ?? errors.find(error => error.code === 'ETIMEDOUT') ?? errors.at(-1) ?? { code: 'ENOENT' };
  return codexLaunchError(error, platform);
}

export async function validateCodexCLI(binary, { run = execute, env = process.env, cwd, timeoutMs = 5000 } = {}) {
  const result = await run(binary, ['--version'], { env, ...(cwd ? { cwd } : {}), timeout: timeoutMs, maxBuffer: 16384, windowsHide: true });
  const version = /^codex-cli\s+(\S+)\s*$/m.exec(String(result.stdout ?? ''))?.[1];
  if (!version) throw Object.assign(new Error('不是 Codex CLI'), { code: 'EINVAL' });
  return { binary, version };
}

export class CodexInstallation {
  constructor(state, { platform=process.platform, run=execute, exists=existsSync, env=process.env, executable=process.execPath }={}) {
    Object.assign(this,{file:path.resolve(state,'codex-installation.json'),platform,run,exists,env,executable}); this.busy=false;
  }
  record() { try { return JSON.parse(readFileSync(this.file,'utf8')); } catch { return {}; } }
  selected() { return this.record().selectedPath || ''; }
  candidates(selected = this.selected()) {
    const candidates = codexCandidates({ selected, platform:this.platform, env:this.env, executable:this.executable }).filter(this.exists);
    const record = this.record();
    const preferred = this.confirmedSelection === selected ? this.confirmedBinary : record.selectedPath === selected ? record.binary : null;
    return candidates.includes(preferred) ? [preferred, ...candidates.filter(binary => binary !== preferred)] : candidates;
  }
  binary() {
    const binary = this.candidates()[0];
    if (!binary) throw codexLaunchError({ code:'ENOENT' }, this.platform);
    return binary;
  }
  desktopBinary() {
    // A live connection belongs to the binary that completed initialization.
    // A fresh launch may rediscover alternatives, but a send must not do so.
    if (!this.confirmedBinary) return this.binary();
    if (this.selected() !== this.confirmedSelection || !this.exists(this.confirmedBinary)) {
      throw new Error('已连接的 Codex 安装位置已变更，请重新连接。');
    }
    return this.confirmedBinary;
  }
  confirm(binary) { this.confirmedBinary = binary; this.confirmedSelection = this.selected(); this.startupIssue = null; }
  launchOptions() {
    return {
      platform: this.platform,
      binaryCandidates: () => this.candidates(),
      checkBinary: (binary, options) => validateCodexCLI(binary, { ...options, run:this.run }),
      onBinaryReady: binary => this.confirm(binary),
      onBinaryFailure: error => { this.confirmedBinary = null; this.startupIssue = { code:error.code, stage:error.stage }; },
    };
  }
  state() {
    let binary=''; try {binary=this.binary()} catch {}
    return { selectedPath:this.selected(), binary, detected:!!binary,
      verified:!!binary && binary === this.confirmedBinary && this.selected() === this.confirmedSelection,
      startupIssue:this.startupIssue ?? null };
  }
  async save(selectedPath) {
    if(this.busy) throw new Error('正在检查安装目录，请稍候');
    const p=this.platform==='win32'?path.win32:path.posix;
    if(typeof selectedPath!=='string'||selectedPath.length>4096||!p.isAbsolute(selectedPath)||/[\x00-\x1f]/.test(selectedPath)) throw new Error('请选择完整的 Codex 安装路径');
    this.busy=true;
    try {
      let binary; const failures=[];
      for (const candidate of this.candidates(selectedPath)) {
        try { await validateCodexCLI(candidate, { run:this.run, env:this.env }); binary=candidate; break; }
        catch (error) { failures.push(codexLaunchError(error, this.platform)); }
      }
      if (!binary) throw preferredLaunchError(failures, this.platform);
      mkdirSync(path.dirname(this.file),{recursive:true,mode:0o700});
      const temp=this.file+'.'+randomUUID()+'.tmp';writeFileSync(temp,JSON.stringify({selectedPath,binary},null,2),{mode:0o600,flag:'wx'});renameSync(temp,this.file);
      this.confirm(binary); return this.state();
    } finally { this.busy=false; }
  }
  async pick() {
    let result;
    if(this.platform==='win32') {
      const script="Add-Type -AssemblyName System.Windows.Forms; $d=New-Object System.Windows.Forms.FolderBrowserDialog; $d.Description='Select Codex installation folder'; $d.ShowNewFolderButton=$false; if($d.ShowDialog() -eq 'OK'){[Console]::OutputEncoding=New-Object Text.UTF8Encoding($false);[Console]::Write($d.SelectedPath)}";
      result=await this.run('powershell.exe',['-STA','-NoProfile','-NonInteractive','-EncodedCommand',Buffer.from(script,'utf16le').toString('base64')],{timeout:120000,maxBuffer:16384,windowsHide:true});
    } else if(this.platform==='darwin') {
      try {result=await this.run('/usr/bin/osascript',['-e','POSIX path of (choose folder with prompt "选择 Codex.app 所在的目录，或 Codex.app 安装目录")'],{timeout:120000,maxBuffer:16384});} catch(e) {if(e.stderr?.includes('(-128)'))return {cancelled:true};throw e;}
    } else throw new Error('请在下方输入 Codex 安装路径');
    const selectedPath=result.stdout.trim();return selectedPath ? {selectedPath} : {cancelled:true};
  }
}
