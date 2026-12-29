import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import http from 'node:http';
import { collectConnectionDiagnostics } from '../src/connection-diagnostics.mjs';
import { startConnector } from '../src/connector-server.mjs';
import { writePrivate } from '../src/connector-core.mjs';
import { fixture } from './support/connector-fixture.mjs';

function temporary(t) {
  mkdirSync('.private/tests', { recursive: true });
  const directory = mkdtempSync(resolve('.private/tests/diagnostic-export-'));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  return directory;
}
const entry = (event = 'appserver.spawn.failed') => ({ at: '2026-12-10T01:02:03.000Z',
  event, component: 'desktop', version: '0.9.22.3', build: 72, platform: 'win32', arch: 'x64',
  nodeMajor: 22, hostRef: '123456abcdef', code: 'EPERM', stage: 'spawn', attempt: 1 });
const logPath = directory => resolve(directory, 'connection-diagnostics.jsonl');

test('export revalidates both real log files and never includes arbitrary local content', async t => {
  const directory = temporary(t), privateText = 'PRIVATE-TOKEN-PATH-AND-CHAT';
  writeFileSync(logPath(directory) + '.previous', JSON.stringify(entry('desktop.connect.failed')) + '\n');
  writeFileSync(logPath(directory), [JSON.stringify({ ...entry(), message: privateText, path: privateText,
    token: privateText, stderr: privateText, constructor: privateText }),
    JSON.stringify({ ...entry(), event: privateText }),
    JSON.stringify({ ...entry(), at: privateText }),
    JSON.stringify({ ...entry(), component: privateText, version: privateText, hostRef: privateText }),
    '{"broken":', '',
  ].join('\n'));
  writeFileSync(resolve(directory, 'config.json'), JSON.stringify({ desktopToken: privateText }));
  const report = await collectConnectionDiagnostics(directory);
  assert.equal(report.format, 'codex-pocket-connection-diagnostics');
  assert.equal(report.entries.length, 3);
  assert(report.entries.some(row => row.event === 'desktop.connect.failed'));
  assert(report.entries.every(row => row.code === 'EPERM' && row.stage === 'spawn'));
  assert(!JSON.stringify(report).includes(privateText));
  assert.deepEqual(report.readIssues, [{ file: 'current', code: 'INVALID_RECORD', count: 3 }]);
  const saved = resolve(directory, 'export.json'); writeFileSync(saved, JSON.stringify(report));
  assert.deepEqual(JSON.parse(readFileSync(saved, 'utf8')), report);
});

test('export bounds reads, tolerates damaged lines and reports non-files without exposing paths', async t => {
  const directory = temporary(t), privateText = 'PRIVATE-OVERSIZED-CONTENT';
  writeFileSync(logPath(directory), privateText.repeat(20000) + '\n' + JSON.stringify(entry()) + '\n');
  mkdirSync(logPath(directory) + '.previous');
  const report = await collectConnectionDiagnostics(directory);
  assert.equal(report.entries.length, 1);
  assert(report.readIssues.some(row => row.file === 'current' && row.code === 'TRUNCATED'));
  assert(report.readIssues.some(row => row.file === 'previous' && row.code === 'EINVAL'));
  assert(!JSON.stringify(report).includes(directory)); assert(!JSON.stringify(report).includes(privateText));
});

test('a symbolic link is never followed as a diagnostic file', async t => {
  const directory = temporary(t), target = resolve(directory, 'unrelated.json');
  writeFileSync(target, JSON.stringify(entry()) + '\n');
  try { symlinkSync(target, logPath(directory)); }
  catch (error) { if (process.platform === 'win32' && error.code === 'EPERM') return t.skip('Windows file symlinks require elevation or developer mode'); throw error; }
  const report = await collectConnectionDiagnostics(directory);
  assert.deepEqual(report.entries, []);
  assert.deepEqual(report.readIssues, [{ file: 'current', code: 'EINVAL' }]);
});

test('authenticated export uses the active connection directory and strips installation paths', async t => {
  const f = await fixture(); t.after(() => f.close());
  const paths = f.paths('export'), privateText = 'PRIVATE-ACCOUNT-AND-PATH';
  mkdirSync(paths.state, { recursive: true });
  writeFileSync(logPath(paths.state), JSON.stringify(entry('desktop.ready')) + '\n');
  const lan = resolve(paths.state, 'lan'); mkdirSync(lan);
  writePrivate(paths.setup, { mode: 'lan' });
  writeFileSync(logPath(lan), JSON.stringify({ ...entry(), token: privateText }) + '\n');
  writeFileSync(logPath(lan) + '.previous', JSON.stringify(entry('desktop.connect.failed')) + '\n');
  let networkRequests = 0;
  const app = await startConnector({ paths, defaults: f.defaults, port: 0,
    request: () => { networkRequests++; throw Error('export must not probe network'); },
    installation: { state: () => ({ detected: true, verified: false, binary: privateText, selectedPath: privateText,
      startupIssue: { code: 'EPERM', stage: 'spawn', message: privateText } }) } });
  t.after(() => app.close());
  const url = `http://127.0.0.1:${app.server.address().port}/api/diagnostics/export`;
  assert.equal((await fetch(url)).status, 401);
  const headers = { Authorization: `Bearer ${app.token}` };
  assert.equal((await fetch(url, { headers: { ...headers, Origin: 'https://other.example' } })).status, 403);
  const foreignHost = await new Promise((resolve, reject) => {
    http.get(url, { headers: { ...headers, Host: 'other.example' } }, response => {
      response.resume(); resolve(response.statusCode);
    }).on('error', reject);
  });
  assert.equal(foreignHost, 403);
  const response = await fetch(url, { headers }); assert.equal(response.status, 200);
  const report = await response.json(); assert.equal(report.entries.length, 2);
  assert(!report.entries.some(row => row.event === 'desktop.ready'));
  assert.deepEqual(report.installation, { detected: true, verified: false, startupIssue: { code: 'EPERM', stage: 'spawn' } });
  assert(!JSON.stringify(report).includes(privateText)); assert(!JSON.stringify(report).includes(app.token));
  assert.equal(networkRequests, 0);
});

test('an unconnected installation can export an honestly empty report', async t => {
  const f = await fixture(); t.after(() => f.close());
  const app = await startConnector({ paths: f.paths('never-connected'), defaults: f.defaults, port: 0,
    installation: { state: () => ({ detected: false }) } });
  t.after(() => app.close());
  const response = await fetch(`http://127.0.0.1:${app.server.address().port}/api/diagnostics/export`,
    { headers: { Authorization: `Bearer ${app.token}` } });
  assert.equal(response.status, 200);
  const report = await response.json(); assert.deepEqual(report.entries, []); assert.deepEqual(report.readIssues, []);
  assert.deepEqual(report.installation, { detected: false, verified: false, startupIssue: null });
});

test('native export saves a new copy, rereads it, and reveals only the generated file', async t => {
  const f = await fixture(); t.after(() => f.close());
  const paths = f.paths('native-export'), revealed = [];
  mkdirSync(paths.state, { recursive: true });
  writeFileSync(logPath(paths.state), JSON.stringify({ ...entry(), token: 'PRIVATE-TOKEN' }) + '\n');
  const app = await startConnector({ paths, defaults: f.defaults, port: 0,
    installation: { state: () => ({ detected: true }) },
    revealDiagnostics: file => { assert(JSON.parse(readFileSync(file, 'utf8')).entries.length); revealed.push(file); } });
  t.after(() => app.close());
  const url = `http://127.0.0.1:${app.server.address().port}/api/diagnostics/save`;
  const headers = { Authorization: `Bearer ${app.token}`, 'Content-Type': 'application/json' };
  assert.equal((await fetch(url, { method: 'POST', body: '{}' })).status, 401);
  assert.equal((await fetch(url, { method: 'POST', headers: { ...headers, Origin: 'https://other.example' }, body: '{}' })).status, 403);
  const response = await fetch(url, { method: 'POST', headers, body: JSON.stringify({ path: '/ignored/arbitrary/path', text: 'PRIVATE-TOKEN' }) });
  assert.equal(response.status, 200); const saved = await response.json();
  assert.equal(saved.revealed, true); assert.equal(saved.entries, 1);
  assert.equal(resolve(saved.path, '..'), resolve(paths.state, 'diagnostics'));
  assert.deepEqual(revealed, [saved.path]);
  const content = readFileSync(saved.path, 'utf8'); assert(!content.includes('PRIVATE-TOKEN'));
  const second = await (await fetch(url, { method: 'POST', headers, body: '{}' })).json();
  assert.notEqual(saved.path, second.path); assert.equal(readFileSync(saved.path, 'utf8'), content);
  assert.equal(JSON.parse(readFileSync(second.path, 'utf8')).entries.length, 1);
});

test('folder reveal failure preserves the real export and reports that the folder did not open', async t => {
  const f = await fixture(); t.after(() => f.close());
  const app = await startConnector({ paths: f.paths('reveal-fails'), defaults: f.defaults, port: 0,
    installation: { state: () => ({ detected: false }) }, revealDiagnostics: () => { throw Error('PRIVATE-RAW-SHELL-ERROR'); } });
  t.after(() => app.close());
  const response = await fetch(`http://127.0.0.1:${app.server.address().port}/api/diagnostics/save`,
    { method: 'POST', headers: { Authorization: `Bearer ${app.token}` }, body: '{}' });
  assert.equal(response.status, 200); const saved = await response.json();
  assert.equal(saved.revealed, false); assert.deepEqual(JSON.parse(readFileSync(saved.path, 'utf8')).entries, []);
  assert(!JSON.stringify(saved).includes('PRIVATE-RAW-SHELL-ERROR'));
});

test('a real write failure reports an error instead of returning a saved path', async t => {
  const f = await fixture(); t.after(() => f.close());
  const paths = f.paths('save-fails'); mkdirSync(paths.state, { recursive: true });
  writeFileSync(resolve(paths.state, 'diagnostics'), 'preserve-this-existing-file');
  let reveals = 0;
  const app = await startConnector({ paths, defaults: f.defaults, port: 0,
    installation: { state: () => ({ detected: false }) }, revealDiagnostics: () => { reveals++; } });
  t.after(() => app.close());
  const response = await fetch(`http://127.0.0.1:${app.server.address().port}/api/diagnostics/save`,
    { method: 'POST', headers: { Authorization: `Bearer ${app.token}` }, body: '{}' });
  assert.equal(response.status, 400); const result = await response.json();
  assert.match(result.error, /无法保存连接诊断/); assert.equal(result.path, undefined); assert.equal(reveals, 0);
  assert(!result.error.includes(paths.state));
  assert.equal(readFileSync(resolve(paths.state, 'diagnostics'), 'utf8'), 'preserve-this-existing-file');
});
