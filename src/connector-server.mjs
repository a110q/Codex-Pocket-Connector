import { PRODUCT_VERSION } from './version.mjs';
import http from 'node:http';
import { readFileSync, existsSync } from 'node:fs';
import { resolve } from 'node:path';
import { createHash } from 'node:crypto';
import { hostname } from 'node:os';
import { Enrollment, ConnectorAccount, connectorPaths, readJson, writePrivate, validateDefaults, connectionCommand, companionStatus, missingCapabilities, diagnose } from './connector-core.mjs';
import { openBrowser } from './platform.mjs';
import { lanAddresses, prepareLan } from './lan.mjs';
import { secret, digest, equalHash } from './protocol.mjs';
import { CodexInstallation } from './codex-installation.mjs';
import { RemotePreparation } from './remote-preparation.mjs';
import { DesktopSharing } from './desktop-sharing.mjs';
import { RelayProfiles } from './relay-profiles.mjs';
import { ConnectorRuntime } from './connector-runtime.mjs';
import { UpdateManager, loadUpdateConfig, revealUpdate } from './updates.mjs';
import { collectConnectionDiagnostics, saveConnectionDiagnostics, safeDiagnosticDetails } from './connection-diagnostics.mjs';

const ROOT = resolve(import.meta.dirname, '..');
const hashScript = html => createHash('sha256').update(html.match(/<script>([\s\S]*?)<\/script>/)[1]).digest('base64');
export async function startConnector({ paths = connectorPaths(), defaults, port = 43786, managerPort = 43787, root = ROOT, request, status = companionStatus, runtime = new ConnectorRuntime(), installation = new CodexInstallation(paths.state), desktopSharing = new DesktopSharing(installation), updates = new UpdateManager({ config:loadUpdateConfig(root), directory:resolve(paths.state,'updates') }), revealDiagnostics = revealUpdate, checkFolder, onShutdown } = {}) {
  const profiles = new RelayProfiles(paths, defaults);
  const enrollments=new Map(), accounts=new Map();
  const enrollment = () => { const key=profiles.paths().state; if(!enrollments.has(key))enrollments.set(key,new Enrollment({ paths:profiles.paths(), defaults:profiles.defaults(), pairingOnly:!profiles.info().builtin, ...(request ? { request } : {}) }));return enrollments.get(key); };
  const account = () => { const key=profiles.paths().state;if(!accounts.has(key))accounts.set(key,new ConnectorAccount({ paths:profiles.paths(), defaults:profiles.defaults(), ...(request ? { request } : {}) }));return accounts.get(key); };
  let rebindHostId='', lanPairingChanged=false;
  const prepareCloud = async options => {
    const result=await enrollment().prepare(options);
    if(result.rebindRequired) rebindHostId=readJson(profiles.paths().config).hostId;
    return result;
  };
  const token = secret();
  const mode=()=>existsSync(paths.setup)&&readJson(paths.setup).mode==='lan'?'lan':'cloud';
  const activePaths=()=>mode()==='lan'?connectorPaths(resolve(paths.state,'lan')):profiles.paths();
  const diagnosticReport = async (directory = activePaths().state) => {
    const report = await collectConnectionDiagnostics(directory), detected = installation.state();
    report.installation = { detected: !!detected.detected, verified: !!detected.verified,
      startupIssue: detected.startupIssue ? safeDiagnosticDetails(detected.startupIssue) : null };
    return report;
  };
  const currentPort = config => runtime.port(config) ?? managerPort;
  const currentStatus = config => status(config, currentPort(config));
  const platform = installation.platform ?? process.platform;
  const canCheckSharing = platform === 'darwin' && typeof desktopSharing.status === 'function';
  const preparation = canCheckSharing ? new RemotePreparation(paths.state, checkFolder) : null;
  let sharingCheck;
  function sharingStatus(binary) {
    if (!canCheckSharing || !binary) return null;
    if (desktopSharing.busy) return 'opening';
    // Cache only the UI indicator. A send must verify the actual socket afresh.
    if (sharingCheck?.binary !== binary || Date.now() >= sharingCheck.until) {
      sharingCheck = { binary, until: Date.now() + 5000, result: desktopSharing.status().catch(() => 'unconfirmed') };
    }
    return sharingCheck.result;
  }
  const managerRequest = async (path, body) => {
    const config = readJson(activePaths().config);
    const response = await fetch(`http://127.0.0.1:${currentPort(config)}${path}`, { method: body ? 'POST' : 'GET', headers: { Authorization: `Bearer ${config.managerToken}`, ...(body ? { 'Content-Type': 'application/json' } : {}) }, ...(body ? { body: JSON.stringify(body) } : {}), signal: AbortSignal.timeout(5000) });
    const data = await response.json(); if (!response.ok) throw new Error(data.error || '配对服务尚未就绪'); return data;
  };
  let html = readFileSync(resolve(root, 'src/web/connector.html'), 'utf8').replace('/* POCKET_GLASS_OPTICS */', () => readFileSync(resolve(root, 'src/web/liquid-glass.js'), 'utf8'));
  // Both local pages use one review component. Insert only the static fragments
  // before hashing the script; filenames and request data never enter the HTML.
  const manager = readFileSync(resolve(root, 'src/web/manager.html'), 'utf8');
  for (const kind of ['STYLE', 'MARKUP', 'SCRIPT']) {
    const marker = name => kind === 'MARKUP' ? '<!-- ' + name + ' -->' : '/* ' + name + ' */';
    const key = 'FILE_REVIEW_' + kind;
    const fragment = manager.split(marker(key))[1]?.split(marker('END_' + key));
    const placeholder = marker('POCKET_' + key);
    if (fragment?.length !== 2 || !html.includes(placeholder)) throw new Error('电脑连接器缺少文件确认界面，请重新安装完整版本。');
    html = html.replace(placeholder, () => fragment[0]);
  }
  const origin = () => `http://127.0.0.1:${server.address().port}`;
  const server = http.createServer(async (req, res) => {
    res.setHeader('Cache-Control', 'no-store'); res.setHeader('X-Content-Type-Options', 'nosniff'); res.setHeader('Referrer-Policy', 'no-referrer');
    res.setHeader('Content-Security-Policy', `default-src 'self'; script-src 'sha256-${hashScript(html)}'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'`);
    const host = req.headers.host;
    if (host !== `127.0.0.1:${server.address().port}` && host !== `localhost:${server.address().port}`) { res.writeHead(403).end(); return; }
    if (req.headers.origin && req.headers.origin !== origin() && req.headers.origin !== `http://localhost:${server.address().port}`) { res.writeHead(403).end(); return; }
    const url = new URL(req.url, origin());
    if (req.method === 'GET' && url.pathname === '/') { res.setHeader('Content-Type', 'text/html; charset=utf-8'); return res.end(html); }
    if (req.method === 'GET' && url.pathname === '/assets/logo.png') { res.setHeader('Content-Type', 'image/png'); return res.end(readFileSync(resolve(root, 'design/brand/codex-pocket-logo.png'))); }
    res.setHeader('Content-Type', 'application/json; charset=utf-8');
    if (!equalHash(digest(req.headers.authorization ?? ''), digest(`Bearer ${token}`))) { res.writeHead(401).end(JSON.stringify({ error: '请重新打开 Codex Pocket 电脑连接器，以获取当前管理链接。' })); return; }
    try {
      if (req.method === 'GET' && url.pathname === '/api/state') {
        const active=activePaths();const config = existsSync(active.config) ? readJson(active.config) : null;
        let current = null;
        if (config) try { current = await currentStatus(config); } catch {}
        if(current?.mobileOnline && config?.hostId===rebindHostId) rebindHostId='';
        const missing = missingCapabilities(current);
        const detected = installation.state();
        const sharing = current?.desktopReady ? await sharingStatus(detected.binary) : null;
        return res.end(JSON.stringify({ version: PRODUCT_VERSION, mode:mode(),relayService:profiles.info(),lanAddresses:lanAddresses(),platform, installation: detected, desktopSharing: sharing, preparation:preparation?.summary(detected.binary,active), registered: !!config, name: config?.name ?? hostname(),  connected: !!(current?.desktopReady && current?.relayOnline && !missing.length), serviceRunning: !!current,
          connecting: runtime.busy || !!(current && !current.desktopReady && (current.desktopConnecting || !current.error)), lanPairingChanged: mode()==='lan'&&lanPairingChanged, rebindRequired: !!config && config.hostId===rebindHostId, mobileOnline: !!current?.mobileOnline, pairRequest: current?.pairRequest ?? null, fileRequest: current?.fileRequest ?? null, error: current?.desktopReady && missing.length ? `当前 Codex 版本缺少所需接口：${missing.join('、')}，请更新连接器。` : current?.error || runtime.error || '',  pending: existsSync(active.enrollment) && !readJson(active.enrollment).completed && !readJson(active.enrollment).rejected }));
      }
      if (req.method === 'GET' && url.pathname === '/api/pairing') {
        const active=activePaths();
        if(!existsSync(active.config)) throw new Error('请先连接 Codex');
        const current=await currentStatus(readJson(active.config));
        if(!current?.desktopReady || !current?.relayOnline || missingCapabilities(current).length) throw new Error('请先完成第二步，成功连接 Codex 后再配对手机');
        return res.end(JSON.stringify(await managerRequest('/api/pairing')));
      }
      if (req.method === 'GET' && url.pathname === '/api/diagnostics') return res.end(JSON.stringify(await diagnose({ paths:activePaths(), defaults: profiles.defaults(), managerPort, status:currentStatus, ...(request ? { request } : {}) })));
      if (req.method === 'GET' && url.pathname === '/api/diagnostics/export') {
        return res.end(JSON.stringify(await diagnosticReport()));
      }
      if (req.method === 'GET' && url.pathname === '/api/bindings') {
        if(mode()==='lan')return res.end(JSON.stringify({mode:'lan',accounts:[]}));
        return res.end(JSON.stringify({mode:'cloud',service:profiles.info().builtin?'默认公网服务':profiles.info().relay,...await enrollment().bindings()}));
      }
      if (req.method === 'GET' && url.pathname === '/api/updates') return res.end(JSON.stringify(updates.state()));
      if (req.method !== 'POST') { res.writeHead(404).end('{}'); return; }
      let text = ''; for await (const part of req) { text += part; if (Buffer.byteLength(text) > 32768) throw new Error('输入内容过长'); }
      const body = JSON.parse(text || '{}');
      if (!body || typeof body !== 'object' || Array.isArray(body)) throw new Error('输入内容无效');
      if (url.pathname === '/api/diagnostics/save') {
        const directory = activePaths().state, report = await diagnosticReport(directory);
        const path = await saveConnectionDiagnostics(directory, report);
        let revealed = false; try { await revealDiagnostics(path); revealed = true; } catch {}
        return res.end(JSON.stringify({ path, revealed, entries: report.entries.length, readIssues: report.readIssues.length }));
      }
      if (url.pathname === '/api/updates/automatic') return res.end(JSON.stringify(await updates.checkAutomatically()));
      if (url.pathname === '/api/updates/decision') { if(typeof body.accept!=='boolean')throw Error('请选择是否更新'); return res.end(JSON.stringify(updates.decide(body.accept))); }
      if (url.pathname === '/api/updates/check') return res.end(JSON.stringify(await updates.check()));
      if (url.pathname === '/api/updates/download') return res.end(JSON.stringify(updates.download()));
      if (url.pathname === '/api/updates/open') return res.end(JSON.stringify(updates.open()));
      if (url.pathname === '/api/relay') {
        if(runtime.busy)throw new Error('正在连接，请稍后切换中继');
        const selected=await profiles.validate(body);
        await runtime.stop(); const relayService=profiles.select(selected);
        return res.end(JSON.stringify({relayService}));
      }
      if (url.pathname === '/api/mode') {
        if(!['cloud','lan'].includes(body.mode))throw new Error('连接模式无效');
        if(runtime.busy)throw new Error('正在连接，请稍后切换。');
        await runtime.stop();
        if(body.mode==='lan')lanPairingChanged=prepareLan(paths.state,{address:body.address,renew:body.renew===true}).pairingChanged||lanPairingChanged;
        else await prepareCloud({name:body.name});
        writePrivate(paths.setup,{...(existsSync(paths.setup)?readJson(paths.setup):{}),mode:body.mode});
        return res.end(JSON.stringify({mode:body.mode}));
      }
      if (preparation && url.pathname === '/api/preparation/folders') {
        if (Object.keys(body).length) throw new Error('只能检查 Mac 常用文件夹。');
        return res.end(JSON.stringify(await preparation.check()));
      }
      if (preparation && url.pathname === '/api/preparation/sharing') {
        if (Object.keys(body).length !== 2 || typeof body.enabled !== 'boolean' ||
            installation.busy || !body.expectedBinary || body.expectedBinary !== installation.binary()) {
          throw new Error('请核对当前 Codex 安装位置。');
        }
        preparation.setAutoOpen(body.enabled,body.expectedBinary,activePaths());
        return res.end(JSON.stringify({autoOpen:body.enabled}));
      }
      if (url.pathname === '/api/connect') {
        if (mode() === 'cloud') await prepareCloud();
        else { const prepared=prepareLan(paths.state); if(prepared.pairingChanged){lanPairingChanged=true;await runtime.stop();} }
        const options = installation.launchOptions?.() ?? { binary: installation.binary() };
        if (canCheckSharing) {
          const binary = installation.state().binary, profile = activePaths();
          const permitted = () => !!binary && !installation.busy && activePaths().state === profile.state &&
            binary === installation.state().binary && preparation.allowed(binary,profile);
          options.openSharedIfAllowed = async () => {
            if (!permitted()) return null;
            const state = await desktopSharing.status();
            if (state !== 'closed') return state;
            if (!permitted()) return null;
            try { return (await desktopSharing.open()).status; }
            finally { sharingCheck = null; }
          };
          options.desktopControlState = () => desktopSharing.status();
          options.verifyDesktopSocket = async socket => (await desktopSharing.status(socket)) === 'connected';
          options.privateDesktopRunning = async ({ confirmedWriter = false } = {}) => {
            // A connected desktop also has a verified PID in this installation.
            // Its socket alone cannot establish ownership of a particular chat.
            const state = await desktopSharing.status();
            return state === 'running' || (state === 'connected' && confirmedWriter === true);
          };
        } else if (platform === 'win32' && typeof desktopSharing.windowsDesktopRunning === 'function') {
          options.windowsDesktopRunning = () => desktopSharing.windowsDesktopRunning();
          options.desktopControlState = async () => await desktopSharing.windowsDesktopRunning() ? 'running' : 'closed';
        }
        return res.end(JSON.stringify(await runtime.connect(activePaths(), options)));
      }
      if (url.pathname === '/api/codex/open-shared') {
        if (installation.busy || (body.expectedBinary && body.expectedBinary !== installation.binary())) throw new Error('Codex 安装位置已变更，请重新确认。');
        try { return res.end(JSON.stringify(await desktopSharing.open())); }
        finally { sharingCheck = null; }
      }
      if(url.pathname === '/api/codex/pick') return res.end(JSON.stringify(await installation.pick()));
      if(url.pathname === '/api/codex/installation') {
        if(runtime.busy || desktopSharing.busy) throw new Error('正在连接，请稍后更改安装位置');
        const result=await installation.save(body.selectedPath); await runtime.stop();
        return res.end(JSON.stringify(result));
      }
      if (url.pathname === '/api/shutdown' && onShutdown) { res.end(JSON.stringify({stopping:true})); onShutdown(); return; }
      if (url.pathname === '/api/disconnect') { if(runtime.busy)throw new Error('正在连接，请稍候。');await runtime.stop(); return res.end(JSON.stringify({ stopped: true })); }
      if (url.pathname === '/api/pair/decision') return res.end(JSON.stringify(await managerRequest('/api/decision', body)));
      if (url.pathname === '/api/file/decision') {
        const { id, accept } = body;
        if (Object.keys(body).length !== 2 || typeof id !== 'string' || !id.trim() || id.length > 256 || typeof accept !== 'boolean') {
          throw new Error('文件确认信息无效，请核对当前请求。');
        }
        return res.end(JSON.stringify(await managerRequest('/api/file/decision', { id, accept })));
      }
      if (url.pathname === '/api/pair/renew') return res.end(JSON.stringify(await managerRequest('/api/reset', {})));
      if (url.pathname === '/api/bindings/phone-recovery') {
        if(mode()!=='cloud'||!profiles.info().builtin)throw new Error('仅公网账号支持恢复手机绑定');
        return res.end(JSON.stringify(await enrollment().reviewPhoneRecovery(body)));
      }
      if (url.pathname === '/api/bindings/remove') {
        if(mode()==='lan')throw new Error('局域网连接没有账号绑定');
        if(runtime.busy)throw new Error('正在连接，请稍后解除绑定');
        await enrollment().removeBinding(body.userId);
        await runtime.stop();
        return res.end(JSON.stringify({ok:true,bindings:await enrollment().bindings()}));
      }
      if (url.pathname === '/api/register') return res.end(JSON.stringify(await enrollment().register(body)));
      if (url.pathname === '/api/login') return res.end(JSON.stringify(await account().login(body)));
      if (url.pathname === '/api/logout') return res.end(JSON.stringify(await account().logout()));
      if (url.pathname === '/api/register-account') {
        if (!profiles.info().builtin) throw new Error('自建中继无需登录账号，请使用扫码配对');
        const current = await account().state();
        if (!current.loggedIn || current.verified === false || current.user?.accessState !== 'active') throw new Error('请先登录已批准的账号');
        return res.end(JSON.stringify(await enrollment().registerAccount({name:body.name,token:readJson(profiles.paths().account).token,user:current.user})));
      }
      if (url.pathname === '/api/command') return res.end(JSON.stringify({ command: connectionCommand(root, activePaths(), body.contextThreadId ?? '') }));
      if (url.pathname === '/api/manager') {
        const active=activePaths();if (!existsSync(active.config)) throw new Error('请先配置电脑');
        const config = readJson(active.config); await currentStatus(config);
        return res.end(JSON.stringify({ url: `http://127.0.0.1:${currentPort(config)}/#${config.managerToken}` }));
      }
      res.writeHead(404).end('{}');
    } catch (e) { res.writeHead(400).end(JSON.stringify({ error: e.message })); }
  });
  server.requestTimeout = 20000;
  await new Promise((resolve, reject) => { server.once('error', reject); server.listen(port, '127.0.0.1', resolve); });
  return { server, token, url: `${origin()}/#${token}`, runtime, close: async () => { await updates.close(); await runtime.stop(); await new Promise(resolve => server.close(resolve)); } };
}

export async function runConnector(args) {
  const native = args.includes('--native');
  const descriptor = native ? args.indexOf('--descriptor') : -1;
  let stage = 'OPTIONS', app;
  try {
    const paths = connectorPaths(); const port = native ? 0 : Number(process.env.POCKET_SETUP_PORT ?? 43786), managerPort = Number(process.env.POCKET_MANAGER_PORT ?? 43787);
    if ((!native && (!Number.isInteger(port) || port < 1024 || port > 65535)) || !Number.isInteger(managerPort) || managerPort < 1024 || managerPort > 65535 || port === managerPort) throw new Error('连接器端口无效');
    const open = url => { if (process.env.POCKET_NO_OPEN !== '1') openBrowser(url); };
    stage = 'LOCAL_CONFIG';
    const previous = existsSync(paths.setup) ? readJson(paths.setup) : {};
    if (!native && previous.root === ROOT && previous.port === port) {
      try {
        const r = await fetch(`http://127.0.0.1:${port}/api/state`, { headers: { Authorization: `Bearer ${previous.token}` }, signal: AbortSignal.timeout(1500) });
        if (r.ok) { open(`http://127.0.0.1:${port}/#${previous.token}`); return; }
      } catch {}
    }
    stage = 'PACKAGE';
    const defaults = validateDefaults(readJson(resolve(ROOT, 'connector-defaults.json')));
    stage = 'LISTENER';
    app = await startConnector({ paths, defaults, port, managerPort, onShutdown:()=>setTimeout(()=>app.close().then(()=>process.exit(0)),10) });
    stage = 'STATE_WRITE';
    writePrivate(paths.setup, { ...previous, root: ROOT, port:app.server.address().port, token: app.token, pid: process.pid });
    stage = 'DESCRIPTOR';
    if (native) {
      if (descriptor >= 0 && args[descriptor + 1]) writePrivate(resolve(args[descriptor + 1]), { event: 'ready', url: app.url });
      else process.stdout.write(JSON.stringify({ event: 'ready', url: app.url })+'\n');
    } else open(app.url);
    for (const signal of ['SIGINT', 'SIGTERM']) process.on(signal, () => app.close().then(() => process.exit(0)));
  } catch (error) {
    if (app) await app.close().catch(() => {});
    if (descriptor === -1) console.error(error.message);
    if (native) {
      // A JSON parse failure can include the input (including a token). Never
      // put raw Windows startup exceptions into the shareable diagnostic.
      const code = ['EACCES','EPERM','ENOENT','EEXIST','ENOTDIR','EISDIR','ENOSPC','EADDRINUSE','ERR_INVALID_URL'].includes(error.code)
        ? error.code : error instanceof SyntaxError ? 'INVALID_JSON' : 'UNKNOWN';
      console.error(`POCKET_STARTUP_ERROR:${stage}:${code}`);
    }
    process.exitCode = 1;
  }
}
