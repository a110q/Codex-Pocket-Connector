import test from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';
import { CodexInstallation, resolveCodexCLI } from '../src/codex-installation.mjs';
import { DesktopSharing } from '../src/desktop-sharing.mjs';

// All process reports and paths below are synthetic; never inspect the host's apps.
function probeWindows({ selected, binary, running, inspect }) {
  const installation = { platform: 'win32', binary: () => binary, selected: () => selected };
  return new DesktopSharing(installation, {
    async run(file, args) {
      assert.equal(file, 'powershell.exe');
      inspect?.(Buffer.from(args.at(-1), 'base64').toString('utf16le'));
      return { stdout: running + '\r\n' };
    },
  }).windowsDesktopRunning();
}

test('Windows accepts the selected outer GUI when its CLI lives under app/resources', async () => {
  const root = 'D:\\软件 安装\\Codex';
  for (const name of ['Codex.exe', 'ChatGPT.exe']) {
    const selected = path.win32.join(root, name);
    const binary = path.win32.join(root, 'app', 'resources', 'codex.exe');
    assert.equal(resolveCodexCLI({ platform: 'win32', selected, exists: file => file === binary }), binary);
    for (const choice of [selected, root]) {
      assert.equal(await probeWindows({ selected: choice, binary, running: selected.toUpperCase() }), true);
    }
    for (const running of [binary, 'D:\\其他\\' + name, path.win32.join(root, 'tools', name),
      path.win32.join(root, name === 'Codex.exe' ? 'ChatGPT.exe' : 'Codex.exe')]) {
      assert.equal(await probeWindows({ selected, binary, running }), false);
    }
  }
});

test('Windows accepts only a local absolute path, including an extended drive prefix, for the selected app', async () => {
  const folder = 'C:\\Program Files\\WindowsApps\\OpenAI.Codex_1.0\\app';
  const binary = path.win32.join(folder, 'resources', 'codex-cli', 'bin', 'codex.exe');
  const selected = path.win32.join(folder, 'Codex.exe');
  const extended = '\\\\?\\';
  assert.equal(await probeWindows({ selected, binary, running: extended + selected }), true);
  assert.equal(await probeWindows({ selected, binary: extended + binary, running: selected }), true);
  for (const running of ['Codex.exe', '\\\\machine\\share\\Codex.exe', binary, path.win32.join(folder, 'ChatGPT.exe')]) {
    assert.equal(await probeWindows({ selected, binary, running }), false);
  }
  assert.equal(await probeWindows({ selected: 'D:\\Other\\Codex.exe', binary, running: selected }), false);
});

test('the Windows query checks both owner and interactive session without exposing paths in script text', async () => {
  const selected = "D:\\应用 O'Brien\\Codex.exe";
  const binary = path.win32.join(path.win32.dirname(selected), 'resources', 'codex.exe');
  let script;
  assert.equal(await probeWindows({ selected, binary, running: selected, inspect: value => { script=value; } }), true);
  assert.match(script, /SessionId/);
  assert.match(script, /WindowsIdentity/);
  assert.match(script, /GetOwnerSid/i);
  assert.doesNotMatch(script, /O'Brien|CommandLine|Start-Process|Stop-Process/);
});

test('macOS can discover the direct Resources CLI and verify the selected app with a quoted PID field', async () => {
  for (const bundle of ['/Applications/Codex.app', '/Applications/ChatGPT.app']) {
    const binary = bundle + '/Contents/Resources/codex';
    assert.equal(resolveCodexCLI({ platform: 'darwin', selected: bundle, exists: file => file === binary }), binary);
    const commands = [];
    const service = new DesktopSharing({ platform: 'darwin', binary: () => binary, env: { HOME: '/fixture' } }, {
      getSocket: () => null,
      async run(file, args) {
        commands.push([file, ...args]);
        return { stdout: args[0] === 'find' ? 'ASN:fixture\n' : '"pid" = 124\n' };
      },
    });
    assert.equal(await service.status(), 'running');
    assert.deepEqual(commands, [['/usr/bin/lsappinfo', 'find', 'bundlepath=' + bundle],
      ['/usr/bin/lsappinfo', 'info', '-only', 'pid', '-app', 'ASN:fixture']]);
  }
});

test('macOS full lsappinfo reports require one PID and the selected user’s actual desktop executable', async () => {
  const bundle = '/Applications/Test Apps/ChatGPT.app';
  const binary = bundle + '/Contents/Resources/codex-cli/bin/codex';
  const uid = process.getuid?.() ?? 501;
  const processLine = `  ${uid} ${bundle}/Contents/MacOS/ChatGPT\n`;
  const report = ' [ NULL ]  [ NULL ]\n    bundle path=[ NULL ]\n    pid = 124 !cgsConnection !signalled type=[ NULL ]  Arch=!!none \n';
  async function check({ details = report, ps = processLine, found = 'ASN:test\n', change = false } = {}) {
    let selected = binary;
    const service = new DesktopSharing({ platform: 'darwin', binary: () => selected, env: { HOME: '/fixture' } }, {
      getSocket: () => null, uid,
      async run(file, args) {
        if (file === '/usr/bin/lsappinfo') return { stdout: args[0] === 'find' ? found : details };
        assert.equal(file, '/bin/ps');
        assert.deepEqual(args, ['-p', '124', '-o', 'uid=,comm=']);
        if (change) selected = '/Applications/Codex.app/Contents/Resources/codex';
        return { stdout: ps };
      },
    });
    return service.status();
  }
  assert.equal(await check(), 'running');
  assert.equal(await check({ details: '  "pid" = 124 !signalled\r\n' }), 'running');
  for (const details of [report + 'pid = 456\n', report + 'pid = 124\n', 'ppid = 124', 'pid = 124abc',
    'pid = 0', 'pid = -124', 'pid = 124.0', 'pid = 124 456', 'pid = 124 pid = 456', 'pid = 9007199254740992']) {
    assert.equal(await check({ details }), 'unconfirmed', details);
  }
  for (const ps of ['', processLine + processLine, processLine.replace(String(uid), String(uid + 1)),
    processLine.replace('Test Apps', 'Other'), processLine.replace('MacOS/ChatGPT', 'MacOS/ChatGPT Helper'),
    processLine.replace('MacOS/ChatGPT', 'Resources/codex-cli/bin/codex')]) {
    assert.equal(await check({ ps }), 'unconfirmed');
  }
  assert.equal(await check({ change: true }), 'unconfirmed');
  assert.equal(await check({ found: 'ASN:a\nASN:b' }), 'unconfirmed');
});

test('a selected app must not borrow a resources directory from a parent', () => {
  for (const [platform, selected, foreign] of [
    ['darwin', '/Applications/Other.app', '/Applications/resources/codex'],
    ['win32', 'D:\\Apps\\Missing\\Codex.exe', 'D:\\Apps\\resources\\codex.exe'],
  ]) {
    assert.throws(() => resolveCodexCLI({ platform, selected, exists: file => file === foreign }), /未找到/);
  }
});

test('the current desktop check cannot silently switch to another installation after a CLI disappears', async () => {
  const first = '/Applications/Codex.app/Contents/Resources/codex-cli/bin/codex';
  const next = first.replace('Codex.app', 'ChatGPT.app');
  let available = true;
  const installation = new CodexInstallation('.private/tests/desktop-detection', {
    platform: 'darwin', env: {}, exists: file => (file === first && available) || file === next,
  });
  installation.record = () => ({});
  installation.confirm(first);
  available = false;
  const commands = [];
  const service = new DesktopSharing(installation, {
    getSocket: () => null,
    async run(file, args) { commands.push(file); return { stdout: args[0] === 'find' ? 'ASN:other' : 'pid = 42' }; },
  });
  assert.equal(await service.status(), 'unconfirmed');
  assert.deepEqual(commands, []);
});
