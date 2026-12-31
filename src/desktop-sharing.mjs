import { execFile } from 'node:child_process';
import { lstatSync, realpathSync, statSync } from 'node:fs';
import { homedir } from 'node:os';
import path from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import { promisify } from 'node:util';
import { AppServerClient } from './app-server-client.mjs';
import { standardWindowsRoots } from './codex-installation.mjs';
import { storeSelection } from './windows-codex.mjs';

const execute = promisify(execFile);
export const localCodexHome = (env = process.env) => path.resolve(env.CODEX_HOME || path.join(env.HOME || homedir(), '.codex'));

function windowsDrivePath(file) {
  // The packaged CLI or the process API can return a native extended drive path.
  // Do not turn a network share, device name or drive-relative path into a match.
  const local = file.replace(/^\\\\\?\\(?=[a-z]:\\)/i, '');
  if (!/^[a-z]:[\\/]/i.test(local) || /[\x00-\x1f]/.test(local)) return '';
  return path.win32.normalize(local).replace(/\\$/, '').toLowerCase();
}

function windowsGuiPaths(binary, selection, registeredRoot, env) {
  const cli = windowsDrivePath(binary);
  const app = cli.match(/^([a-z]:\\.+)\\resources\\(?:codex-cli\\(?:bin\\)?)?codex\.exe$/)?.[1];
  if (!app) return [];
  const selected = windowsDrivePath(selection);
  if (selection && !selected) return [];
  const explicitGui = selected !== cli && /\\(?:codex|chatgpt)\.exe$/.test(selected);
  const directory = explicitGui ? path.win32.dirname(selected) : selected;
  const roots = [app];
  // A selected outer executable may ship its CLI inside app\resources.
  // An automatically selected outer GUI requires a registered package root.
  const registered = registeredRoot && windowsDrivePath(registeredRoot);
  if (registered && path.win32.join(registered, 'app') === app && storeSelection(cli)?.root === registered) roots.push(registered);
  if (!selection && !registered && env) {
    // A conventional installation can also place the GUI above app. Accept
    // that layout only under the same fixed local roots as CLI discovery.
    const defaults = standardWindowsRoots(env).map(windowsDrivePath);
    const parent = path.win32.dirname(app);
    if (path.win32.basename(app) === 'app' && defaults.includes(parent)) roots.push(parent);
  }
  if (directory && path.win32.join(directory, 'app') === app) roots.push(directory);
  else if (directory && directory !== app && directory !== cli && !cli.startsWith(directory + '\\')) return [];
  const names = roots.flatMap(root => ['codex.exe', 'chatgpt.exe'].map(name => path.win32.join(root, name)));
  return explicitGui ? names.filter(name => name === selected) : names;
}

// Discover only the official daemon's fixed, current-user Unix endpoint.
export function localControlSocket(home) {
  if (!process.getuid) return null;
  const directory = path.join(home, 'app-server-control');
  const published = path.join(directory, 'app-server-control.sock');
  const owner = process.getuid();
  const dir = lstatSync(directory, { throwIfNoEntry: false });
  if (!dir?.isDirectory() || dir.uid !== owner || (dir.mode & 0o022) !== 0) return null;
  const entry = lstatSync(published, { throwIfNoEntry: false });
  if (!entry || entry.uid !== owner) return null;
  // macOS sun_path may require an indirection to a shorter socket path.
  const socket = entry.isSymbolicLink() ? realpathSync(published) : published;
  const target = statSync(socket, { throwIfNoEntry: false });
  return target?.isSocket() && target.uid === owner && (target.mode & 0o022) === 0 ? socket : null;
}

export function hasDesktopSocket(output, pid, socket) {
  const clients = new Set(Array.isArray(pid) ? pid : [pid]);
  const peers = new Set(), accepted = new Set();
  for (const line of output.split('\n')) {
    // In Darwin lsof, the table's DEVICE column has the kernel socket ID;
    // field-mode `D` omits this ID for Unix-domain sockets.
    const row = line.match(/^.*?\s+(\d+)\s+\S+\s+\S+\s+unix\s+(0x[0-9a-f]+)\s+\S+\s+(.+)$/i);
    if (!row) continue;
    const [, processId, device, name] = row;
    if (clients.has(Number(processId)) && /^->0x[0-9a-f]+$/i.test(name)) peers.add(name.slice(2));
    if (!clients.has(Number(processId)) && name === socket) accepted.add(device);
  }
  return [...peers].some(peer => accepted.has(peer));
}

export class DesktopSharing {
  constructor(installation, { run = execute, getSocket = localControlSocket, uid = process.getuid?.(),
    client = controlSocket => new AppServerClient({ controlSocket, timeoutMs: 2000 }), wait = delay, attempts = 20 } = {}) {
    Object.assign(this, { installation, run, getSocket, uid, client, wait, attempts });
    this.busy = false;
  }
  async desktopPid(bundle) {
    const { stdout } = await this.run('/usr/bin/lsappinfo', ['find', `bundlepath=${bundle}`], { timeout: 3000 });
    if (!stdout.trim()) return null;
    if (/[\r\n]/.test(stdout.trim())) throw new Error('无法确认唯一的 Codex 桌面进程。');
    const details = await this.run('/usr/bin/lsappinfo', ['info', '-only', 'pid', '-app', stdout.trim()], { timeout: 3000 });
    // Some macOS versions return a full report even with "-only pid".
    // Its bundle fields can be NULL, so verify the process independently.
    const report = details.stdout.trim();
    const field = report.match(/^[ \t]*(?:pid|"pid")[ \t]*=[ \t]*(\d+)(?:[ \t]+(?:!|[a-z]+[ \t]*=).*)?[ \t]*$/im);
    const pid = Number(field?.[1]);
    const invalid = () => new Error('无法确认 Codex 桌面进程，请稍后重试。');
    if (!Number.isSafeInteger(pid) || pid < 1 || report.match(/(?:^|\s)(?:pid|"pid")[ \t]*=/gi)?.length !== 1) throw invalid();
    if (!/^(?:pid|"pid")[ \t]*=[ \t]*\d+$/i.test(report)) {
      const { stdout: processInfo } = await this.run('/bin/ps', ['-p', String(pid), '-o', 'uid=,comm='], { timeout: 1500 });
      const processRow = processInfo.trim().match(/^(\d+)[ \t]+(.+)$/);
      if (!processRow || Number(processRow[1]) !== this.uid ||
          !['ChatGPT', 'Codex'].some(name => processRow[2] === `${bundle}/Contents/MacOS/${name}`)) throw invalid();
    }
    if (this.target().bundle !== bundle) throw invalid();
    return pid;
  }
  async windowsDesktopRunning() {
    if (this.installation.platform !== 'win32') return false;
    try {
      // The CLI we started is also called codex.exe. Only count a GUI from
      // the same installation and Windows session, never the CLI itself.
      const binary = this.installation.desktopBinary?.() ?? this.installation.binary();
      const executables = windowsGuiPaths(binary, this.installation.selected?.() ?? '', this.installation.registeredRoot, this.installation.env);
      if (!executables.length) return false;
      const script = `
        [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
        $session = [Diagnostics.Process]::GetCurrentProcess().SessionId
        $userSid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
        $filter = "SessionId=$session AND (Name='Codex.exe' OR Name='ChatGPT.exe')"
        Get-CimInstance -ClassName Win32_Process -Filter $filter -Property ProcessId,SessionId,ExecutablePath -ErrorAction Stop |
          ForEach-Object {
            $app = $_
            $gui = Get-Process -Id $app.ProcessId -ErrorAction SilentlyContinue
            if ($gui -and $gui.SessionId -eq $session -and $gui.MainWindowHandle -ne [IntPtr]::Zero -and $app.ExecutablePath) {
              $owner = Invoke-CimMethod -InputObject $app -MethodName GetOwnerSid -ErrorAction SilentlyContinue
              if ($owner -and $owner.ReturnValue -eq 0 -and $owner.Sid -eq $userSid) {
                [Console]::WriteLine($app.ExecutablePath)
              }
            }
          }
        exit 0`;
      const { stdout } = await this.run('powershell.exe', ['-NoProfile', '-NonInteractive', '-EncodedCommand',
        Buffer.from(script, 'utf16le').toString('base64')], { windowsHide: true, timeout: 2500, maxBuffer: 32768 });
      if (this.installation.desktopBinary && this.installation.desktopBinary() !== binary) return false;
      return stdout.split(/\r?\n/).some(file => executables.includes(windowsDrivePath(file)) &&
        (!this.installation.exists || this.installation.exists(file)));
    } catch { return false; }
  }
  async attached(pid, socket, bundle) {
    if (!pid || !socket) return false;
    try {
      const { stdout } = await this.run('/usr/sbin/lsof', ['-nP', '-a', '-U', '-w', '-u', String(process.getuid())], { timeout: 3000, maxBuffer: 4 * 1024 * 1024 });
      if (hasDesktopSocket(stdout, pid, socket)) return true;
      if (!bundle) return false;
      // ChatGPT hosts Codex in a separate signed-in helper. Only consider its
      // direct Codex child inside the selected application, never another app.
      const children = await this.run('/usr/bin/pgrep', ['-P', String(pid)], { timeout: 1500 });
      const ids = children.stdout.trim().split(/\s+/).filter(id => /^\d+$/.test(id));
      if (!ids.length) return false;
      const processes = await this.run('/bin/ps', ['-p', ids.join(','), '-o', 'pid=,ppid=,comm='], { timeout: 1500 });
      const clients = [];
      for (const line of processes.stdout.split('\n')) {
        const match = line.match(/^\s*(\d+)\s+(\d+)\s+(.+)$/);
        if (!match || Number(match[2]) !== pid || !match[3].startsWith(`${bundle}/Contents/Frameworks/`)) continue;
        if (/^Codex(?: \(Aperitif\))?$/.test(path.basename(match[3]))) clients.push(Number(match[1]));
      }
      return hasDesktopSocket(stdout, clients, socket);
    } catch { return false; }
  }
  target() {
    if (this.installation.platform !== 'darwin') throw new Error('跨端同步启动目前仅支持 macOS。');
    const binary = this.installation.desktopBinary?.() ?? this.installation.binary();
    const bundle = binary.match(/^(.+?\.app)\/Contents\/Resources\/(?:codex-cli\/)?(?:bin\/)?codex$/i)?.[1];
    if (!bundle) throw new Error('请选择 Codex 或 ChatGPT 桌面应用的安装位置，再开启跨端同步。');
    return { binary, bundle, home: localCodexHome(this.installation.env) };
  }
  async status(expectedSocket) {
    try {
      const { bundle, home } = this.target();
      const pid = await this.desktopPid(bundle);
      if (!pid) return 'closed';
      const socket = this.getSocket(home);
      if (expectedSocket && expectedSocket !== socket) return 'unconfirmed';
      return await this.attached(pid, socket, bundle) ? 'connected' : 'running';
    } catch { return 'unconfirmed'; }
  }
  async open() {
    if (this.busy) throw new Error('正在打开 Codex，请稍候。');
    this.busy = true;
    try {
      const { binary, bundle, home } = this.target();
      const env = { ...this.installation.env, CODEX_HOME: home };
      for (const key of ['CODEX_THREAD_ID', 'CODEX_DESKTOP_CONTEXT_THREAD_ID', 'CODEX_APP_TOOLS_PIPE_PATH']) delete env[key];
      const checkedSocket = () => { try { return this.getSocket(home); } catch { return null; } };
      const running = async () => {
        const pid = await this.desktopPid(bundle);
        if (!pid) return null;
        return { status: await this.attached(pid, checkedSocket(), bundle) ? 'connected' : 'running' };
      };
      const existing = await running();
      if (existing) return existing;
      try {
        // Scope the optional feature to a newly requested shared launch.
        // Never edit config.toml, restart a daemon or change a running process.
        const args = ['app-server', 'daemon', 'start'];
        try {
          const { stdout } = await this.run(binary, ['features', 'list'], { env, timeout: 3000, maxBuffer: 64 * 1024 });
          if (/^step_model_switching[ \t]+.+[ \t]+(?:true|false)\s*$/m.test(stdout)) {
            args.push('--enable', 'step_model_switching');
          }
        } catch { /* Older CLIs may have no feature catalog. */ }
        await this.run(binary, args, { env, timeout: 20000, maxBuffer: 64 * 1024 });
      } catch { throw new Error('无法启动 Codex 共享服务，请确认桌面应用已更新，然后重试。'); }
      const socket = checkedSocket();
      if (!socket) throw new Error('没有找到可用的 Codex 共享服务。');
      const probe = this.client(socket);
      try { await probe.connect(); }
      catch { throw new Error('Codex 共享服务未能连接，请稍后重试。'); }
      finally { probe.close(); }
      // Recheck after waiting for the daemon. Never terminate or force a new
      // instance, or apply environment settings globally to the desktop.
      const launchedMeanwhile = await running();
      if (launchedMeanwhile) return launchedMeanwhile;
      const endpoint = `ws+unix://localhost${socket.split('/').map(encodeURIComponent).join('/')}:/rpc`;
      try {
        await this.run('/usr/bin/open', ['-a', bundle, '--env', `CODEX_HOME=${home}`, '--env', `CODEX_APP_SERVER_WS_URL=${endpoint}`], { timeout: 10000 });
      } catch { throw new Error('未能打开 Codex 桌面应用，请检查安装位置。'); }
      for (let i = 0; i < this.attempts; i++) {
        const pid = await this.desktopPid(bundle);
        if (await this.attached(pid, socket, bundle)) return { status: 'connected' };
        await this.wait(400);
      }
      return { status: 'unconfirmed' };
    } finally { this.busy = false; }
  }
}
