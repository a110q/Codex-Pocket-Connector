import test from 'node:test';
import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { matchStorePackage, queryWindowsPackages, storeSelection } from '../src/windows-codex.mjs';

const family = 'openai.codex_2p2nqsd0c76g0';
const root = 'C:\\Program Files\\WindowsApps\\OpenAI.Codex_26.123.4567.0_x64__2p2nqsd0c76g0';
const next = 'D:\\WindowsApps\\OpenAI.Codex_26.124.200.0_arm64__2p2nqsd0c76g0';
const sibling = { family: family.replace('codex', 'chatgpt'), root: root.replace('Codex', 'ChatGPT') };

test('legacy Windows Store selections preserve only a recognized path within a complete package identity', () => {
  for (const relative of ['', 'app', 'Codex.exe', 'app\\Codex.exe', 'resources', 'resources\\codex.exe',
    'app\\resources\\codex.exe', 'app\\resources\\codex-cli', 'app\\resources\\codex-cli\\bin',
    'app\\resources\\codex-cli\\bin\\codex.exe', 'codex-cli\\bin\\codex.exe']) {
    const selection = relative ? root + '\\' + relative : root;
    for (const file of [selection, '\\\\?\\' + selection, selection.replaceAll('\\', '/')]) {
      assert.deepEqual(storeSelection(file), { family, root, relative });
    }
  }
  assert.deepEqual(storeSelection(next + '\\'), { family, root: next, relative: '' });
  assert.equal(storeSelection(sibling.root + '\\app\\ChatGPT.exe').family, sibling.family);
  assert.equal(storeSelection(sibling.root.replace('ChatGPT', 'ChatGPT-Desktop')).family, sibling.family.replace('chatgpt', 'chatgpt-desktop'));
});

test('unrelated, ambiguous or malformed installation paths cannot select a package', () => {
  for (const selection of [null, 3, {}, '', 'C:\\Program Files\\Codex\\Codex.exe', root.slice(2), root.replace(':\\', ':'),
    root.replace('C:', '\\\\server\\share'), root.replace('C:', '\\\\.\\C:'), root.replace('C:', '\\\\?\\UNC\\host'),
    root.replace('Program Files', 'Tools'), root.replace('OpenAI.', 'Unrelated.'), root.replace('26.123', '99999.123'),
    root.replace('26.123.4567.0', '1.0'), root.replace('x64__', 'x64_en-us_'), root.replace('x64__', 'bad__'),
    root.slice(0, -1), root + 'a', root + '\\app\\..\\resources', root + '\\.\\app', root + '\\app\\Other.exe',
    root + '\\app\\Codex.exe\\', root + '\\node.exe', root + '\\resources\\another\\codex.exe',
    root + '\\app\\codex.exe:stream', root + '\\app\\codex.exe\n', root + '\\temp\\app']) {
    assert.equal(storeSelection(selection), null, String(selection));
  }
});

test('a move is matched by family including publisher, never by latest version or similar product name', () => {
  const current = { family, root: next };
  const differentPublisher = { family: family.slice(0, -1) + '1', root: next.slice(0, -1) + '1' };
  assert.deepEqual(matchStorePackage([differentPublisher, sibling, current], family.toUpperCase()), current);
  assert.deepEqual(matchStorePackage([current, { family: family.toUpperCase(), root: next.toLowerCase() }], family), current);
  for (const rows of [null, [], [differentPublisher, sibling], [current, { family, root }],
    [{ family, root: sibling.root }], [{ family, root: next + '\\app' }], [current, { family, root: 'D:\\Tools' }]]) {
    assert.equal(matchStorePackage(rows, family), null);
  }
});

test('query only current-user registrations and validate family against the returned package root', async () => {
  const packages = await queryWindowsPackages(async (file, args, options) => {
    assert.equal(file, 'powershell.exe');
    assert.deepEqual(args.slice(0, 3), ['-NoProfile', '-NonInteractive', '-EncodedCommand']);
    const command = Buffer.from(args.at(-1), 'base64').toString('utf16le');
    assert.match(command, /Get-AppxPackage -Name \$name/);
    assert.match(command, /PackageFullName/);
    assert.match(command, /PackageFamilyName/);
    assert.doesNotMatch(command, /-AllUsers|-User\b|Get-ChildItem|Start-Process|WindowsApps/i);
    assert.ok(options.windowsHide && options.timeout > 0 && options.timeout <= 5000 && options.maxBuffer <= 65536);
    return { stdout: JSON.stringify([{ family: family.toUpperCase(), root: next }, sibling,
      { family, root: sibling.root }, { family, root: 'C:\\tools' }, null]) };
  });
  assert.deepEqual(packages, [{ family, root: next }, sibling]);
  assert.deepEqual(await queryWindowsPackages(async () => ({ stdout: '[]' })), []);
});

test('a failed query is distinguishable from no packages and never leaks command output', async () => {
  for (const [run, code] of [
    [async () => ({ stdout: 'not JSON ' + root }), 'EIO'],
    [async () => ({ stdout: '{}' }), 'EIO'],
    [async () => { throw Object.assign(new Error(root), { killed: true }); }, 'ETIMEDOUT'],
  ]) {
    await assert.rejects(queryWindowsPackages(run), error =>
      error.code === code && error.stage === 'discovery' && !error.message.includes('WindowsApps'));
  }
});

// On Windows exercise the production PowerShell and JSON conversion. Replace
// only Get-AppxPackage in this child so no installed applications are queried.
if (process.platform === 'win32') test('PowerShell preserves empty, singleton and multiple registrations as arrays', async () => {
  const mock = [
    'function Get-AppxPackage {',
    '  [CmdletBinding()] param([string]$Name)',
    '  $rows = ConvertFrom-Json -InputObject $env:POCKET_TEST_APPX_RECORDS',
    '  foreach ($row in $rows) { if ($row.Name -eq $Name) { $row } }',
    '}',
  ].join('\n');
  const current = { family, root: next };
  const registration = ({ family, root }) => ({
    Name: family.split('_')[0], PackageFamilyName: family, PackageFullName: root.split('\\').at(-1), InstallLocation: root + '\\',
  });
  for (const expected of [[], [current], [current, sibling]]) {
    const rows = [...expected.map(registration), { ...registration(current), PackageFullName: 'wrong' }];
    const result = await queryWindowsPackages((file, args, options) => {
      const script = mock + '\n' + Buffer.from(args.at(-1), 'base64').toString('utf16le');
      return promisify(execFile)(file, [...args.slice(0, -1), Buffer.from(script, 'utf16le').toString('base64')], {
        ...options, env: { ...process.env, POCKET_TEST_APPX_RECORDS: JSON.stringify(rows) },
      });
    });
    assert.deepEqual(result, expected);
  }
});
