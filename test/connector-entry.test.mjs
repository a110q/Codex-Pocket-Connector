import test from 'node:test';
import assert from 'node:assert/strict';
import { copyFileSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { resolve } from 'node:path';
import { pathToFileURL } from 'node:url';

const root = resolve(import.meta.dirname, '..');
function launch(t) {
  const base = resolve(root, '.private/tests');
  mkdirSync(base, { recursive: true });
  const fixture = mkdtempSync(resolve(base, 'entry-'));
  t.after(() => rmSync(fixture, { recursive: true, force: true }));
  const state = resolve(fixture, 'local state');
  mkdirSync(state);
  const descriptor = resolve(state, 'ready.json');
  const config = resolve(state, 'connector.json');
  const run = entry => {
    // Node 22 labels SQLite experimental. Keep the stderr assertion focused
    // on the app's diagnostic without ignoring other child-process warnings.
    const child = spawnSync(process.execPath, ['--disable-warning=ExperimentalWarning', entry, '--native', '--descriptor', descriptor], {
      cwd: fixture, env: { ...process.env, POCKET_STATE_DIR: state, POCKET_MANAGER_PORT: '43787' }, encoding: 'utf8', timeout: 15000,
    });
    assert.ifError(child.error);
    assert.equal(child.stdout, '');
    assert(!existsSync(descriptor));
    return child;
  };
  return { fixture, config, run };
}

test('native connector executes its entry point through a directory alias', t => {
  const { fixture, config, run } = launch(t);
  const alias = resolve(fixture, 'Codex Pocket alias');
  // Use an NTFS junction on Windows, where symlinks can require elevation.
  symlinkSync(root, alias, process.platform === 'win32' ? 'junction' : 'dir');
  const corrupt = '{"token":"diagnostic-must-not-disclose-this",';
  writeFileSync(config, corrupt);
  const child = run(resolve(alias, 'src/connector.mjs'));
  assert.equal(child.status, 1);
  assert.equal(child.stderr.trim(), 'POCKET_STARTUP_ERROR:LOCAL_CONFIG:INVALID_JSON');
  assert.equal(readFileSync(config, 'utf8'), corrupt);
});

test('native connector reports a missing module without leaking the absolute path', t => {
  const { fixture, run } = launch(t);
  const entry = resolve(fixture, 'src/connector.mjs');
  mkdirSync(resolve(fixture, 'src'));
  copyFileSync(resolve(root, 'src/connector.mjs'), entry);
  const child = run(entry);
  assert.equal(child.status, 1);
  assert.equal(child.stderr.trim(), 'POCKET_STARTUP_ERROR:BACKEND_IMPORT:ERR_MODULE_NOT_FOUND');
});

// Run this on the Windows runner as well as on Unix, using a real local volume.
test('native connector reads reviewed and directly opened documents across directories on a local volume', async t => {
  const { FileAccess } = await import('../src/companion.mjs');
  const parent = resolve(root, 'output/qa-0.9.36-file-review');
  mkdirSync(parent, { recursive: true });
  const fixture = mkdtempSync(resolve(parent, 'native-'));
  t.after(() => rmSync(fixture, { recursive: true, force: true }));
  const cwd = resolve(fixture, 'Codex', '独立对话');
  mkdirSync(cwd, { recursive: true });
  const file = resolve(fixture, '讲义 (上册) #1.pdf');
  const other = resolve(fixture, '讲义 (下册) #2.pdf');
  writeFileSync(file, 'original document');
  writeFileSync(other, 'second document');
  const link = pathToFileURL(file).pathname;
  const thread = { id: 'local-files', cwd };
  const snapshot = { thread, messages: [{ role: 'assistant',
    text: `[上册](${link})\n[下册](${pathToFileURL(other).href})` }] };
  const files = new FileAccess();
  const args = { threadId: thread.id, link, access: 'check' };
  assert.equal(files.resolve(snapshot, args).issue.code, 'approval_required');
  const { issue } = files.resolve(snapshot, { ...args, access: 'request' });
  assert.equal(issue.code, 'pending');
  assert.equal(files.documents.request.path, file);
  files.documents.decide({ id: issue.requestId, accept: true });
  const { artifact } = files.resolve(snapshot, { ...args, access: 'poll', requestId: issue.requestId });
  const read = { threadId: thread.id, artifactId: artifact.id };
  assert.equal(Buffer.from(files.read(read).data, 'base64').toString(), 'original document');
  const otherArgs = { ...args, link: pathToFileURL(other).href };
  assert.equal(files.resolve(snapshot, otherArgs).issue.code, 'approval_required');
  assert.equal(files.documents.request, null);
  const opened = files.resolve(snapshot, { ...otherArgs, access: 'open' }).artifact;
  assert.equal(opened.path, other);
  assert.equal(files.documents.request, null);
  const directRead = { threadId: thread.id, artifactId: opened.id };
  assert.equal(Buffer.from(files.read(directRead).data, 'base64').toString(), 'second document');
  assert.throws(() => files.read({ ...directRead, threadId: 'other-thread' }), /授权/);
  files.resetDocuments();
  assert.throws(() => files.read(read), /授权/);
  assert.throws(() => files.read(directRead), /授权/);
});
