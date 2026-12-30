import path from 'node:path';
import os from 'node:os';
import { existsSync, readFileSync, mkdirSync, writeFileSync, renameSync } from 'node:fs';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { randomUUID } from 'node:crypto';
import { storeSelection, matchStorePackage, queryWindowsPackages } from './windows-codex.mjs';

const execute = promisify(execFile);
export function standardWindowsRoots(env) {
  const roots = [];
  if (env.LOCALAPPDATA) for (const name of ['Programs/Codex', 'Programs/ChatGPT', 'OpenAI/Codex']) {
    roots.push(path.win32.join(env.LOCALAPPDATA, name));
  }
  if (env.ProgramFiles) for (const name of ['Codex', 'ChatGPT']) roots.push(path.win32.join(env.ProgramFiles, name));
  return roots;
}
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
  if (!selected && windows) roots.push(...standardWindowsRoots(env));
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
    // A verified auto-discovery can outlive the launcher's snapshot of WindowsApps.
    if (!selected && this.platform === 'win32') {
      const saved = this.record();
      if (saved.storeFamily && saved.storeFamily === storeSelection(saved.binary)?.family && this.exists(saved.binary)) {
        return [saved.binary, ...candidates.filter(file => file !== saved.binary)];
      }
    }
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
  confirm(binary, registeredRoot) {
    this.confirmedBinary = binary; this.confirmedSelection = this.selected(); this.startupIssue = null;
    this.registeredRoot = registeredRoot; this.pendingReplacement = null;
  }
  persist(record) {
    mkdirSync(path.dirname(this.file), { recursive: true, mode: 0o700 });
    const temp = this.file + '.' + randomUUID() + '.tmp';
    writeFileSync(temp, JSON.stringify(record, null, 2), { mode: 0o600, flag: 'wx' });
    renameSync(temp, this.file);
  }
  async registrations() {
    // Coalesce a timer tick and a simultaneous reconnect. Never cache a failed lookup for long.
    if (!this.discovery || Date.now() >= this.refreshAfter) {
      this.refreshAfter = Date.now() + 5000;
      this.discovery = queryWindowsPackages(this.run).catch(() => null);
    }
    return this.discovery;
  }
  async installationChanged() {
    const binary = this.confirmedBinary;
    const current = storeSelection(binary);
    if (!current || this.busy || this.selected() !== this.confirmedSelection) return false;
    if (!this.exists(binary)) {
      // A package can disappear immediately after launch. Force the next
      // launch to re-enumerate rather than reusing that startup response.
      this.refreshAfter = 0;
      return true;
    }
    if (this.pendingReplacement === binary) return true;
    if (Date.now() < this.nextInspection) return false;
    this.nextInspection = Date.now() + 90000;
    const found = matchStorePackage(await this.registrations(), current.family);
    if (found && found.root.toLowerCase() !== current.root.toLowerCase() &&
        this.confirmedBinary === binary && !this.busy && this.selected() === this.confirmedSelection) {
      this.pendingReplacement = binary;
      return true;
    }
    return false;
  }
  async windowsLaunch() {
    const saved = this.record(), selected = saved.selectedPath || '';
    const candidates = this.candidates(selected);
    const pinned = selected || (saved.storeFamily && saved.binary) || this.confirmedBinary;
    let target = storeSelection(pinned || candidates[0]);
    if (!target && (selected || candidates.length)) return { candidates };
    if (!target) {
      // The Store may already have removed the launcher's only known package.
      let roots = [];
      try { roots = JSON.parse(this.env.POCKET_CODEX_ROOTS || '[]'); } catch {}
      const old = Array.isArray(roots) ? roots.map(storeSelection).filter(Boolean) : [];
      if (new Set(old.map(row => row.family)).size === 1) target = old[0];
    }
    const missing = () => Object.assign(new Error('未找到更新后的 Codex，请在电脑连接器中检查安装位置。'),
      { code: 'ENOENT', stage: 'discovery', desktopIssue: 'installation-missing' });
    if (saved.storeFamily && saved.storeFamily !== target?.family) throw missing();
    const packages = await this.registrations();
    if (!target) {
      if (!packages?.length) return { candidates };
      const families = new Set(packages.map(row => row.family));
      if (families.size !== 1) throw missing();
      target = packages[0];
    }
    const registered = matchStorePackage(packages, target.family);
    if (!registered) {
      // If PowerShell is unavailable, the original working path is still usable.
      const original = candidates.filter(file => storeSelection(file)?.root.toLowerCase() === target.root.toLowerCase());
      if (original.length && !packages?.some(row => row.family === target.family)) return { candidates: original };
      throw missing();
    }
    const root = registered.root;
    const equivalent = path.win32.join(root, target.relative || '');
    const fromRoot = codexCandidates({ selected: root, platform: 'win32' }).filter(this.exists);
    const valid = new Set(fromRoot.map(file => file.toLowerCase()));
    const preferred = selected ? codexCandidates({ selected: equivalent, platform:'win32' }) : candidates;
    const matched = [...new Set([...preferred.filter(file => valid.has(file.toLowerCase()) && this.exists(file)), ...fromRoot])];
    if (!matched.length) throw missing();
    // Persist only after the CLI identifies itself and the app-server handshake succeeds.
    const explicitApp = /^(?:app\\)?(codex|chatgpt)\.exe$/i.exec(target.relative);
    let newSelection = selected ? root : '';
    if (selected && target.relative && preferred.includes(matched[0]) &&
        (this.exists(equivalent) || equivalent.toLowerCase() === matched[0].toLowerCase())) {
      newSelection = equivalent;
    }
    if (selected && explicitApp) {
      const gui = [equivalent, path.win32.join(root, explicitApp[1] + '.exe'),
        path.win32.join(root, 'app', explicitApp[1] + '.exe')].find(this.exists);
      if (!gui) throw missing();
      newSelection = gui;
    }
    return { candidates: matched, saved, selectedPath: newSelection, storeFamily: registered.family };
  }
  launchOptions() {
    let plan;
    const windows = this.platform === 'win32';
    return {
      platform: this.platform,
      ...(windows ? {
        installationChanged: () => this.installationChanged(),
        // Proxy and per-thread processes must use the established installation.
        connectedLaunch: { binaryCandidates: () => [this.desktopBinary()], onBinaryReady: undefined, onBinaryFailure: undefined },
      } : {}),
      binaryCandidates: windows ? async () => {
        plan = await this.windowsLaunch();
        return plan.candidates;
      } : () => this.candidates(),
      checkBinary: (binary, options) => validateCodexCLI(binary, { ...options, run:this.run }),
      onBinaryReady: binary => {
        if (plan?.storeFamily) {
          const record = this.record();
          if (this.busy || record.selectedPath !== plan.saved.selectedPath || record.binary !== plan.saved.binary ||
              record.storeFamily !== plan.saved.storeFamily || !plan.candidates.includes(binary) || !this.exists(binary)) {
            throw new Error('Codex 安装位置已变化，正在重新连接。请勿重复发送。');
          }
          const { selectedPath, storeFamily } = plan;
          if (record.selectedPath !== selectedPath || record.binary !== binary || record.storeFamily !== storeFamily) {
            try { this.persist({selectedPath, binary, storeFamily}); }
            catch { throw new Error('无法保存 Codex 安装位置，请检查连接器的写入权限。'); }
          }
          this.nextInspection = Date.now() + 90000;
        }
        this.confirm(binary, plan?.storeFamily ? storeSelection(binary)?.root : undefined);
      },
      onBinaryFailure: error => { this.confirmedBinary = null; this.startupIssue = { code:error.code, stage:error.stage, ...(error.desktopIssue && {desktopIssue:error.desktopIssue}) }; },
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
      this.persist({selectedPath, binary});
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
