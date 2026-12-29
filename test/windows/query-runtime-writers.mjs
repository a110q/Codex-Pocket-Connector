import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import path from 'node:path';
import { readRuntimeWriters } from '../../src/rollout-runtime.mjs';

const [filename, expectedPidText, startedAtText] = process.argv.slice(2);
const expectedPid = Number(expectedPidText);
const expectedStart = Date.parse(startedAtText);
assert.equal(process.platform, 'win32');
assert.ok(filename && Number.isSafeInteger(expectedPid));

function verify(rows) {
  assert.equal(rows.length, expectedPid ? 1 : 0, 'live writer count');
  if (expectedPid) {
    assert.equal(rows[0].pid, expectedPid, 'writer process identity');
    assert.ok(Math.abs(rows[0].startedAt - expectedStart) <= 1, 'writer process start time');
  }
}

// Call the actual exported production path, including process and path checks.
const observed = await readRuntimeWriters([filename]);
assert.ok(observed.has(filename), 'Unicode path is preserved');
verify(observed.get(filename));

const powershell = path.win32.join(process.env.SystemRoot, 'System32/WindowsPowerShell/v1.0/powershell.exe');
const helper = path.resolve(import.meta.dirname, '../../scripts/read-runtime-writers.ps1');
for (const bom of ['', '\uFEFF']) {
  const result = spawnSync(powershell, ['-NoLogo', '-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File', helper], {
    input: bom + JSON.stringify([filename]), encoding: 'utf8', windowsHide: true, timeout: 10000,
  });
  assert.ifError(result.error);
  assert.equal(result.status, 0, result.stderr);
  const rows = JSON.parse(result.stdout);
  for (const row of rows) assert.equal(row.path, filename, 'helper preserves the Unicode path');
  verify(rows.map(row => ({ ...row, startedAt: Date.parse(row.startedAt) })));
}
console.log(`PASS: production query and UTF-8 inputs ${expectedPid ? 'identify the live writer' : 'report the exited writer absent'}`);
