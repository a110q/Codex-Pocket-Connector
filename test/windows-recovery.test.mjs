import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { resolve, win32 } from 'node:path';
import { CodexInstallation } from '../src/codex-installation.mjs';
import { StandaloneAdapter } from '../src/standalone-adapter.mjs';
import { DesktopSharing } from '../src/desktop-sharing.mjs';
import { AppServerClient } from '../src/app-server-client.mjs';

const family = 'openai.codex_2p2nqsd0c76g0';
const old = 'C:\\Program Files\\WindowsApps\\OpenAI.Codex_26.1.0.0_x64__2p2nqsd0c76g0';
const next = old.replace('26.1.', '26.2.');
const bin = root => win32.join(root, 'app', 'resources', 'codex.exe');
const gui = root => win32.join(root, 'Codex.exe');
const fixture = t => {
  mkdirSync('.private/tests', {recursive:true});
  const dir = mkdtempSync(resolve('.private/tests/win-update-'));
  t.after(() => rmSync(dir, {recursive:true, force:true}));
  const data = {
    files: new Set([bin(next), gui(next)]), registrations: [{family, root:next}],
    launched: [], checks: [], queries: 0, cliOK: true,
  };
  const run = async (file, args) => {
    if (file === 'powershell.exe') {
      data.queries++;
      return {stdout: JSON.stringify(data.registrations)};
    }
    assert.deepEqual(args, ['--version']);
    data.checks.push(file);
    return {stdout:data.cliOK ? 'codex-cli 1.2.3' : 'unrelated program'};
  };
  const env = {POCKET_CODEX_ROOTS: JSON.stringify([old])};
  const create = () => new CodexInstallation(dir, {platform:'win32', env, executable:'C:\\Stub\\node.exe',
    exists:file=>data.files.has(file), run});
  const install = create();
  const saved = value => writeFileSync(install.file, JSON.stringify(value));
  const options = { ...install.launchOptions(), catalog:false, runtimeCatalog:false, sharedDesktop:false,
    spawnProcess(binary, args, options) {
      data.launched.push(binary);
      return spawn(process.execPath, ['test/support/app-server-fixture.mjs'], options);
    }};
  const client = new AppServerClient(options);
  t.after(() => client.closeAndWait());
  return {data, install, create, client, options, saved};
};

for (const [name, choice] of [['automatic', ''], ['manual root',old], ['inner folder',win32.join(old,'app')],
  ['explicit GUI',gui(old)], ['explicit CLI',bin(old)]]) {
  test('a Store move is verified and survives restart for ' + name, async t => {
    const {data, install, saved, client, create} = fixture(t);
    if (choice) saved({selectedPath:choice, binary:bin(old)});
    await client.connect();
    assert.deepEqual(data.launched, [bin(next)]);
    assert.deepEqual(data.checks, [bin(next)]);
    assert.equal(install.state().verified, true);
    assert.equal(install.record().storeFamily, family);
    assert.equal(install.selected(), !choice ? '' : choice === gui(old) ? gui(next) : choice === bin(old) ? bin(next) : next);
    assert.equal(create().binary(), bin(next));
    assert.equal((await client.pages('model/list'))[0].model, 'fixture-model');
    const probe = output => new DesktopSharing(install,{run:async()=>({stdout:output})}).windowsDesktopRunning();
    assert.equal(await probe(gui(next)), true);
    data.files.add(gui(old));
    assert.equal(await probe(gui(old)), false);
    assert.equal(await probe(bin(next)), false);
  });
}

test('a stale manual non-Store path never causes a switch to the Store', async t => {
  const {saved, client, data} = fixture(t);
  saved({selectedPath:'D:\\Programs\\Codex'});
  await assert.rejects(client.connect(), {code:'ENOENT'});
  assert.equal(data.queries,0);
  assert.deepEqual(data.launched,[]);
});

test('ambiguous family, missing registration, and changed publisher keep the original record', async t => {
  const {data, client, saved, install} = fixture(t);
  const original = {selectedPath:old, binary:bin(old)};
  saved(original);
  const third = next.replace('26.2.', '26.3.');
  data.files.add(bin(third));
  for (const registrations of [[], [{family,root:next},{family,root:third}],
    [{family: family.slice(0,-1)+'1', root:next.slice(0,-1)+'1'}]]) {
    data.registrations = registrations;
    install.refreshAfter = 0;
    await assert.rejects(client.connect(), {code:'ENOENT', desktopIssue:'installation-missing'});
    assert.deepEqual(install.record(),original);
    assert.equal(install.state().startupIssue.desktopIssue,'installation-missing');
  }
  assert.deepEqual(data.launched,[]);
});

test('an invalid replacement and a rejected handshake cannot overwrite the pinned path', async t => {
  const {data, client, saved, install} = fixture(t);
  const original = {selectedPath:old, binary:bin(old)};
  saved(original);
  data.cliOK = false;
  await assert.rejects(client.connect(),{code:'EINVAL'});
  assert.deepEqual(data.launched,[]);
  data.cliOK = true;
  client.initialize = async () => { throw Error('handshake failed'); };
  await assert.rejects(client.connect(),/handshake failed/);
  assert.deepEqual(install.record(),original);
  assert.equal(install.confirmedBinary,null);
});

test('a newer manual choice wins if the old launch finishes late', async t => {
  const {client, saved, install} = fixture(t);
  const newer = {selectedPath:'D:\\Programs\\Codex'};
  saved({selectedPath:old});
  const initialize = client.initialize.bind(client);
  client.initialize = async () => { await initialize(); saved(newer); };
  await assert.rejects(client.connect(),/安装位置已变化/);
  assert.deepEqual(install.record(),newer);
  assert.equal(client.child,null);
});

for (const removed of [true,false]) test('live update retains independent writers, waits for pending work, then reconnects (removed='+removed+')', async t => {
  const {data, install, saved, options} = fixture(t);
  data.files.add(bin(old));
  data.registrations = [{family,root:old}];
  saved({selectedPath:old});
  const events = [];
  const adapter = new StandaloneAdapter(options);
  adapter.ensureDesktopIpc = async () => {};
  adapter.startRuntimeMonitor = () => {};
  adapter.startDesktopManagementMonitor = () => {};
  adapter.on('event', e=>events.push(e));
  t.after(async()=>{adapter.close();await adapter.server.closeAndWait();});
  await adapter.connect();
  assert.equal(adapter.ready,true);
  const writer = {close:()=>{throw Error('independent writer closed');}};
  adapter.threadServers.set('independent',writer);
  try {
    if (removed) data.files.delete(bin(old));
    data.registrations = [{family,root:next}];
    install.nextInspection = install.refreshAfter = 0;
    await adapter.refreshInstallation(()=>false);
    assert.equal(adapter.ready,true);
    adapter.threadQueues.set('sending',Promise.resolve());
    await adapter.refreshInstallation(()=>true);
    assert.equal(adapter.ready,true);
    adapter.threadQueues.delete('sending');
    await adapter.refreshInstallation(()=>true);
    assert.equal(adapter.ready,false);
    assert.equal(events.at(-1).desktopIssue,'installation-changed');
    await adapter.connect();
    assert.deepEqual(data.launched,[bin(old),bin(next)]);
    assert.equal(adapter.serverFor('independent'),writer);
    assert.equal(install.desktopBinary(),bin(next));
    assert.equal(events.at(-1).type,'desktop.ready');
    assert.equal(adapter.ready,true);
    assert.equal(readFileSync(install.file,'utf8').includes('26.1.'),false);
  } finally {adapter.threadServers.delete('independent');}
});

test('a secondary client never discovers or confirms a different installation during an update', async t => {
  const {data, client, install, options} = fixture(t);
  await client.connect();
  data.files.delete(bin(next));
  data.files.add(bin(old));
  const secondary = new AppServerClient({...options,...options.connectedLaunch});
  t.after(()=>secondary.closeAndWait());
  await assert.rejects(secondary.connect(), /安装位置已变更/);
  assert.deepEqual(data.launched,[bin(next)]);
  assert.equal(install.confirmedBinary,bin(next));
});

test('automatic outer GUI matches only a fixed conventional install, never an arbitrary parent', async () => {
  const check = (root, running) => new DesktopSharing({
    platform:'win32', env:{ProgramFiles:'D:\\Apps'}, binary:()=>bin(root),
  }, {run:async()=>({stdout:running})}).windowsDesktopRunning();
  const installed = 'D:\\Apps\\Codex';
  assert.equal(await check(installed,gui(installed)),true);
  assert.equal(await check(installed,gui('D:\\Apps\\ChatGPT')),false);
  assert.equal(await check('D:\\Other\\Codex',gui('D:\\Other\\Codex')),false);
  assert.equal(await check(old,gui(old)),false);
});

test('an existing valid relative selection is retained, even when Windows has changed drives', async t => {
  const {data, client, install, saved} = fixture(t);
  const moved = next.replace('C:', 'D:');
  data.files = new Set([bin(moved), win32.join(moved,'app')]);
  data.registrations = [{family,root:moved}];
  saved({selectedPath:win32.join(old,'app')});
  await client.connect();
  assert.equal(install.selected(),win32.join(moved,'app'));
  assert.equal(install.desktopBinary(),bin(moved));
});
