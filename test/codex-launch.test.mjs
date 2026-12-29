import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { EventEmitter } from 'node:events';
import { PassThrough } from 'node:stream';
import { mkdirSync, mkdtempSync, writeFileSync, chmodSync, readFileSync, rmSync } from 'node:fs';
import { resolve } from 'node:path';
import { AppServerClient } from '../src/app-server-client.mjs';
import { CodexInstallation } from '../src/codex-installation.mjs';

const first = 'C:\\Test Codex A\\resources\\codex.exe';
const second = 'D:\\Test Codex B\\resources\\codex.exe';
const checkBinary = async () => ({ version: '1.2.3' });
const fixtureProcess = options => spawn(process.execPath, ['test/support/app-server-fixture.mjs'], options);
function temporary(t) {
  mkdirSync('.private/tests', { recursive: true });
  const directory = mkdtempSync(resolve('.private/tests/launch-'));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  return directory;
}

test('synchronous EPERM advances to a verified candidate and actually initializes it', async t => {
  const attempts = [], diagnostics = []; let confirmed;
  const client = new AppServerClient({ binary: first, binaryCandidates: [first, second], checkBinary,
    onBinaryReady: binary => { confirmed = binary; },
    spawnProcess: (binary, args, options) => {
      attempts.push(binary);
      if (binary === first) throw Object.assign(new Error('spawn EPERM PRIVATE-PATH'), { code: 'EPERM' });
      return fixtureProcess(options);
    } });
  t.after(() => client.closeAndWait()); client.on('diagnostic', row => diagnostics.push(row));
  await client.connect();
  assert.deepEqual(attempts, [first, second]); assert.equal(confirmed, second);
  assert.deepEqual((await client.pages('model/list')).map(item => item.model), ['fixture-model']);
  assert(diagnostics.some(row => row.event === 'appserver.spawn.failed' && row.details.code === 'EPERM'));
  assert(!JSON.stringify(diagnostics).includes('PRIVATE-PATH'));
});

test('asynchronous Windows spawn denial also tries the next candidate', async t => {
  const attempts = [];
  const client = new AppServerClient({ binary: first, binaryCandidates: [first, second], checkBinary,
    spawnProcess: (binary, args, options) => {
      attempts.push(binary);
      if (binary !== first) return fixtureProcess(options);
      const child = new EventEmitter();
      child.stdin = new PassThrough(); child.stdout = new PassThrough(); child.stderr = new PassThrough();
      queueMicrotask(() => child.emit('error', Object.assign(new Error('spawn EPERM'), { code: 'EPERM' })));
      return child;
    } });
  t.after(() => client.closeAndWait());
  client.on('disconnect', () => client.close());
  await client.connect(); assert.deepEqual(attempts, [first, second]);
  assert((await client.request('test/pages')).data.length > 0);
});

test('all blocked candidates preserve the meaningful code and show a Chinese error', async () => {
  let starts = 0, failure;
  const client = new AppServerClient({ binaryCandidates: [first, second],
    checkBinary: async binary => { throw Object.assign(new Error('PRIVATE-PATH PRIVATE-TOKEN'), { code: binary === first ? 'EPERM' : 'EINVAL' }); },
    onBinaryFailure: error => { failure = error; }, spawnProcess: () => { starts++; throw Error('must not spawn'); } });
  await assert.rejects(client.connect(), error => error.code === 'EPERM' && /未允许启动 Codex/.test(error.message) && !/PRIVATE|spawn EPERM/.test(error.message));
  assert.equal(starts, 0); assert.equal(failure.code, 'EPERM');
});

test('closing during a version check cannot spawn a late child', async () => {
  let checked, release; let starts = 0;
  const started = new Promise(resolve => { checked = resolve; });
  const pending = new Promise(resolve => { release = resolve; });
  const client = new AppServerClient({ binaryCandidates: [first], checkBinary: async () => { checked(); await pending; },
    spawnProcess: () => { starts++; throw Error('late child'); } });
  const connecting = client.connect(); await started; client.close(); release();
  await assert.rejects(connecting, /连接已取消/); assert.equal(starts, 0);
});

test('a protocol rejection after a real process starts never changes installation', async t => {
  const attempts = [];
  const source = `import readline from 'node:readline';
    for await (const line of readline.createInterface({input:process.stdin})) {
      const value=JSON.parse(line);
      if(value.id!=null)process.stdout.write(JSON.stringify({id:value.id,error:{code:-32600,message:'initialize rejected'}})+'\\n');
    }`;
  const client = new AppServerClient({ binary: first, binaryCandidates: [first, second], checkBinary,
    spawnProcess: (binary, args, options) => { attempts.push(binary); return spawn(process.execPath, ['--input-type=module', '-e', source], options); } });
  t.after(() => client.closeAndWait());
  await assert.rejects(client.connect(), error => error.code === -32600);
  assert.deepEqual(attempts, [first]);
});

test('selected installation skips a real non-executable CLI and reloads the verified selection', async t => {
  const state = temporary(t), root = resolve(state, '中文 空格 Codex.app');
  const blocked = resolve(root, 'Contents/Resources/codex-cli/bin/codex');
  const working = resolve(root, 'Contents/Resources/codex-cli/codex');
  for (const file of [blocked, working]) {
    mkdirSync(resolve(file, '..'), { recursive: true });
    writeFileSync(file, '#!/bin/sh\nprintf "codex-cli 1.2.3\\n"\n');
  }
  chmodSync(blocked, 0o600); chmodSync(working, 0o700);
  const install = new CodexInstallation(state, { env: {}, platform: 'darwin', executable: '/not/node' });
  const result = await install.save(root);
  assert.equal(result.binary, working); assert.equal(result.verified, true);
  const saved = JSON.parse(readFileSync(resolve(state, 'codex-installation.json'), 'utf8'));
  assert.equal(saved.selectedPath, root); assert.equal(saved.binary, working);
  assert.equal(new CodexInstallation(state, { platform: 'darwin' }).binary(), working);
  chmodSync(working, 0o600);
  await assert.rejects(install.save(root), error => error.code === 'EACCES' && !error.message.includes(state));
  assert.equal(JSON.parse(readFileSync(resolve(state, 'codex-installation.json'), 'utf8')).binary, working);
});
