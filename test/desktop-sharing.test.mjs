import test from 'node:test';
import assert from 'node:assert/strict';
import { DesktopSharing, hasDesktopSocket } from '../src/desktop-sharing.mjs';

const bundle = '/Applications/ChatGPT.app';
const binary = `${bundle}/Contents/Resources/codex-cli/bin/codex`;
const socket = '/private/tmp/test socket';
const sockets = `ChatGPT   27  user  5u  unix 0x123      0t0      ->0xaaa
codex     45  user  6u  unix 0xaaa      0t0      ${socket}\n`;

function fixture({ platform = 'darwin', pids = [null, null, 27], reports = sockets, fail = '', selectedBinary = binary, processList = '' } = {}) {
  const commands = [], probes = [];
  const service = new DesktopSharing({ platform, binary: () => selectedBinary, env: { CODEX_HOME: '/test-home', CODEX_THREAD_ID: 'unrelated' } }, {
    getSocket(home) { assert.equal(home, '/test-home'); return socket; },
    async run(file, args, options) {
      commands.push({ file, args, options });
      if (file === fail) throw new Error('private diagnostics');
      if (file === '/usr/bin/lsappinfo') return { stdout: args[0] === 'find' ? (pids.shift() === 27 ? 'ASN:test\n' : '\n') : 'pid = 27\n' };
      if (file === '/usr/bin/pgrep') { assert.deepEqual(args, ['-P', '27']); return { stdout: '28\n29\n' }; }
      if (file === '/bin/ps') return { stdout: processList };
      return { stdout: file === '/usr/sbin/lsof' ? reports : '' };
    },
    client(endpoint) { assert.equal(endpoint, socket); return { async connect() { probes.push('connected'); }, close() { probes.push('closed'); } }; },
    async wait() {}, attempts: 2,
  });
  return { service, commands, probes };
}

test('ChatGPT may own the verified socket through its direct Codex helper, never another app or parent', async () => {
  const helper = `${bundle}/Contents/Frameworks/Codex (Aperitif).app/Contents/MacOS/Codex (Aperitif)`;
  const reports = sockets.replace('ChatGPT   27', 'Codex     28');
  for (const [line, expected] of [[`28 27 ${helper}`, 'connected'], [`28 39 ${helper}`, 'running'],
    [`28 27 /Other.app/Contents/Frameworks/Codex`, 'running'], [`28 27 ${helper} Helper`, 'running']]) {
    const { service, commands } = fixture({ reports, pids: [27, 27], processList: line });
    assert.equal(await service.status(socket), expected);
    assert.equal((await service.open()).status, expected);
    assert(!commands.some(c => c.file === binary || c.file === '/usr/bin/open'));
  }
});

test('checking desktop sharing is read-only and binds verification to the published socket', async () => {
  const { service, commands } = fixture({ pids: [null, 27, 27] });
  assert.equal(await service.status(), 'closed');
  assert.equal(await service.status(socket + '-old'), 'unconfirmed');
  assert.equal(await service.status(socket), 'connected');
  assert.deepEqual([...new Set(commands.map(c => c.file))], ['/usr/bin/lsappinfo', '/usr/sbin/lsof']);
});

test('launches the chosen Mac app without forcing a second instance and verifies attachment', async () => {
  const { service, commands, probes } = fixture();
  assert.deepEqual(await service.open(), { status: 'connected' });
  assert.deepEqual(probes, ['connected', 'closed']);
  const daemon = commands.find(c => c.file === binary && c.args[0] === 'app-server');
  assert.deepEqual(daemon.args, ['app-server', 'daemon', 'start']);
  assert.equal(daemon.options.env.CODEX_THREAD_ID, undefined);
  assert.deepEqual(commands.find(c => c.file === '/usr/bin/open').args, ['-a', bundle, '--env', 'CODEX_HOME=/test-home', '--env', 'CODEX_APP_SERVER_WS_URL=ws+unix://localhost/private/tmp/test%20socket:/rpc']);
});

test('an open private or shared desktop stays running without a relaunch', async () => {
  for (const [reports, status] of [['', 'running'], [sockets, 'connected']]) {
    const { service, commands, probes } = fixture({ pids: [27], reports });
    assert.deepEqual(await service.open(), { status });
    assert(probes.length === 0 && commands.every(c => c.file !== binary && c.file !== '/usr/bin/open'));
  }
});

test('opening the app does not claim success without a matching peer socket', async () => {
  const { service } = fixture({ reports: sockets.replace('->0xaaa', '->0xbb2') });
  assert.deepEqual(await service.open(), { status: 'unconfirmed' });
  assert(!hasDesktopSocket(sockets, 50, socket));
  assert(!hasDesktopSocket(sockets, 27, `${socket}2`));
});

test('desktop opened during preparation is not restarted; daemon and launch errors are safe to retry', async () => {
  const race = fixture({ pids: [null, 27], reports: '' });
  assert.deepEqual(await race.service.open(), { status: 'running' });
  assert(!race.commands.some(c => c.file === '/usr/bin/open'));
  for (const [fail, message] of [[binary, /无法启动/], ['/usr/bin/open', /未能打开/]]) {
    const {service} = fixture({fail}); await assert.rejects(service.open(), message); assert.equal(service.busy, false);
  }
});

test('non-Mac and CLI-only selections never launch an app or daemon', async () => {
  for (const options of [{ platform: 'win32' }, { selectedBinary: '/opt/codex' }]) {
    const { service, commands } = fixture(options); await assert.rejects(service.open(), /仅支持 macOS|安装位置/); assert.deepEqual(commands, []);
  }
});

test('Windows queue probe only accepts the desktop executable from the selected installation, not a CLI or another copy', async () => {
  const root = String.raw`D:\应用 O'Brien\OpenAI.Codex\app`;
  let selected = `${root}\\resources\\codex-cli\\bin\\codex.exe`, processes = '';
  let probes = 0;
  const service = new DesktopSharing({ platform: 'win32', binary: () => selected }, {
    async run(exe, args, options) {
      probes++;
      assert.equal(exe, 'powershell.exe'); assert.equal(options.windowsHide, true);
      assert.ok(args.includes('-NoProfile') && args.includes('-NonInteractive'));
      const script = Buffer.from(args.at(-1), 'base64').toString('utf16le');
      assert(!script.includes(root)); assert.match(script, /SessionId/);
      if (processes === null) throw new Error('unavailable');
      return { stdout: processes };
    },
  });
  for (const list of ['', selected, `C:\\Other\\Codex.exe`, `${root}\\tools\\Codex.exe`, null]) {
    processes = list;
    assert.equal(await service.windowsDesktopRunning(), false);
  }
  processes = `${selected}\r\n${root.toUpperCase()}\\CODEX.EXE\r\n`;
  assert.equal(await service.windowsDesktopRunning(), true);
  selected = `${root}\\resources\\codex.exe`;
  processes = `${root}\\ChatGPT.exe\r\n`;
  assert.equal(await service.windowsDesktopRunning(), true);
  selected = `${root}\\codex.exe`;
  assert.equal(await service.windowsDesktopRunning(), false, 'a standalone executable is not a desktop installation');
  assert.equal(probes, 7);
});

test('shared startup opts in to per-step changes only on a CLI advertising that exact feature', async () => {
  for (const [output,supported] of [['step_model_switching  under development  false',true],['other_step_model_switching  stable  true',false],['',false]]) {
    const {service,commands} = fixture();
    const run = service.run;
    service.run = (file,args,opts) => file === binary && args[0] === 'features'
      ? Promise.resolve({stdout:output}) : run(file,args,opts);
    await service.open();
    assert.deepEqual(commands.filter(c=>c.file===binary).map(c=>c.args),
      [['app-server','daemon','start',...(supported ? ['--enable','step_model_switching'] : [])]]);
  }
});
