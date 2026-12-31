import test from 'node:test';
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { mkdirSync, writeFileSync, symlinkSync, renameSync, rmSync } from 'node:fs';
import { resolve } from 'node:path';
import { CommandLedger, FileAccess, boundedSnapshot } from '../src/companion.mjs';

test('receipt inspection never executes an unknown operation and can confirm a delayed acknowledgement',async t=>{
  const directory=resolve('.private/tests',randomUUID());mkdirSync(directory,{recursive:true});const path=resolve(directory,'commands.sqlite');
  let ledger=new CommandLedger(path);t.after(()=>ledger.close());
  const command={id:randomUUID(),action:'message.send',args:{threadId:'qa',text:'once'}};
  let writes=0,release;
  assert.deepEqual(await ledger.inspect(command,()=>{assert.fail('unknown operations must not be reconciled')}),{state:'not_found'});
  const pending=ledger.run(command,async()=>{writes++;await new Promise(resolve=>release=resolve);throw Error('IPC receipt lost')});
  await new Promise(resolve=>setImmediate(resolve));
  assert.deepEqual(await ledger.inspect(command),{state:'running'});
  await assert.rejects(ledger.inspect({...command,args:{threadId:'other',text:'once'}}),/不同操作/);
  const receipt={submitted:true,messageId:'matched-by-client-id'};
  assert.deepEqual(await ledger.inspect(command,async()=>receipt),{state:'done',result:receipt});
  release();assert.deepEqual(await pending,receipt);assert.equal(writes,1);
  ledger.close();ledger=new CommandLedger(path);assert.deepEqual(await ledger.inspect(command),{state:'done',result:receipt});
  assert.deepEqual(await ledger.run(command,()=>{writes++;return{}}),receipt);assert.equal(writes,1);
  const rejected={...command,id:randomUUID()};await assert.rejects(ledger.run(rejected,()=>{throw Object.assign(Error('not sent'),{notSubmitted:true})}));
  assert.deepEqual(await ledger.inspect(rejected),{state:'rejected',error:'not sent'});
});

test('an owner refusal survives reconnect and restart without retrying the draft', async t => {
  const directory=resolve('.private/tests',randomUUID());mkdirSync(directory,{recursive:true});
  const file=resolve(directory,'commands.sqlite');
  const command={id:randomUUID(),action:'message.send',args:{threadId:'original',text:'draft'}};
  let ledger=new CommandLedger(file);t.after(()=>ledger.close());
  const code='DESKTOP_OWNER_UNAVAILABLE';
  await assert.rejects(ledger.run(command,()=>{throw Object.assign(Error('not sent'),{code,notSubmitted:true})}),{code});
  ledger.close();ledger=new CommandLedger(file);
  assert.deepEqual(await ledger.inspect(command),{state:'rejected',error:'not sent',errorCode:code});
  await assert.rejects(ledger.run(command,()=>assert.fail('must not resend')), {code,notSubmitted:true,uncertain:false});
});

test('mutation retries share one execution and stay deduplicated after restarting the ledger', async () => {
  const directory = resolve('.private/tests', randomUUID()); mkdirSync(directory, { recursive: true });
  const path = `${directory}/commands.sqlite`; let ledger = new CommandLedger(path), count = 0;
  const command = { id: randomUUID(), action: 'message.send', args: { threadId: 'test', text: 'hello' } };
  const execute = async () => { count++; await new Promise(resolve => setTimeout(resolve, 10)); return { sent: true }; };
  assert.deepEqual(await Promise.all([ledger.run(command, execute), ledger.run(command, execute)]), [{ sent: true }, { sent: true }]);
  assert.equal(count, 1); ledger.close(); ledger = new CommandLedger(path);
  assert.deepEqual(await ledger.run(command, execute), { sent: true }); assert.equal(count, 1);
  await assert.rejects(ledger.run({ ...command, args: { text: 'different' } }, execute), /不同操作/);
  const interrupted = { ...command, id: randomUUID() };
  await assert.rejects(ledger.run(interrupted, async () => { throw new Error('network interrupted after write'); }));
  ledger.close(); ledger = new CommandLedger(path);
  await assert.rejects(ledger.run(interrupted, execute), /不会重复执行/); assert.equal(count, 1); ledger.close();
});
test('a failure explicitly known to precede submission is cached as rejected rather than pending', async () => {
  const directory = resolve('.private/tests', randomUUID()); mkdirSync(directory, { recursive: true });
  const path = `${directory}/commands.sqlite`; let ledger = new CommandLedger(path), attempts = 0;
  const command = { id: randomUUID(), action: 'thread.create', args: { text: 'one prompt' } };
  const reject = async () => { attempts++; throw Object.assign(new Error('desktop not connected'), { notSubmitted: true }); };
  await assert.rejects(ledger.run(command, reject), e => e.uncertain === false && e.notSubmitted === true);
  ledger.close(); ledger = new CommandLedger(path);
  await assert.rejects(ledger.run(command, reject), e => e.uncertain === false && e.message === 'desktop not connected');
  assert.equal(attempts, 1);
  assert.deepEqual(await ledger.run({ ...command, id: randomUUID() }, async () => ({ threadId: 'new-thread' })), { threadId: 'new-thread' });
  ledger.close();
});

test('confirming a legacy refused writer acquisition clears pending without resending, while ambiguous errors stay pending', async () => {
  const directory = resolve('.private/tests', randomUUID()); mkdirSync(directory, { recursive: true });
  const ledger = new CommandLedger(`${directory}/commands.sqlite`);
  let executions = 0;
  for (const [error, certain] of [['thread existing-id already has an active writer', true], ['request timed out after sending', false], ['provider returned an error', false]]) {
    const command = { id: randomUUID(), action: 'message.send', args: { threadId: 'existing-id', text: 'original draft' } };
    await assert.rejects(ledger.run(command, async () => { executions++; throw Error(error); }));
    assert.equal((await ledger.inspect(command)).state, certain ? 'rejected' : 'uncertain');
    await assert.rejects(ledger.run(command, async () => { executions++; return { sent: true }; }), e => certain ? e.notSubmitted === true && e.uncertain === false : e.uncertain === true);
  }
  assert.equal(executions, 3); ledger.close();
});

test('only real linked artifacts inside the selected project are readable', () => {
  const directory = resolve('.private/tests', randomUUID()); mkdirSync(`${directory}/project`, { recursive: true });
  writeFileSync(`${directory}/project/result.txt`, 'verified output'); writeFileSync(`${directory}/outside.txt`, 'private');
  symlinkSync(`${directory}/outside.txt`, `${directory}/project/escape.txt`);
  const files = new FileAccess();
  const snapshot = files.decorate({ thread: { id: 't1', cwd: `${directory}/project` }, messages: [{ role: 'assistant', text: `[result](${directory}/project/result.txt) [escape](${directory}/project/escape.txt)` }] });
  assert.equal(snapshot.artifacts.length, 1);
  const result = files.read({ threadId: 't1', artifactId: snapshot.artifacts[0].id });
  assert.equal(Buffer.from(result.data, 'base64').toString(), 'verified output'); assert.equal(result.done, true);
  assert.throws(() => files.read({ threadId: 'other', artifactId: snapshot.artifacts[0].id }));
  assert.throws(() => files.read({ threadId: 't1', artifactId: snapshot.artifacts[0].id, offset: -1 }));
  writeFileSync(`${directory}/project/result.txt`, 'changed');
  assert.throws(() => files.read({ threadId: 't1', artifactId: snapshot.artifacts[0].id }), /变化/);
});
test('large history is bounded without dropping pending approvals', () => {
  const snapshot = boundedSnapshot({ thread: { id: 't' }, requests: [{ id: 1 }], messages: Array.from({ length: 200 }, (_, id) => ({ id, role: 'tool', text: 'a'.repeat(20000) })) });
  assert(Buffer.byteLength(JSON.stringify(snapshot)) < 1024 * 1024);
  assert.equal(snapshot.history.hasEarlier, true); assert.equal(snapshot.history.total, 200); assert.equal(snapshot.messages[0].textComplete, false); assert.equal(snapshot.requests.length, 1);
});

test('only explicitly attached desktop images can be read outside the project and survive history paging', () => {
  const directory = resolve('.private/tests', randomUUID()); mkdirSync(`${directory}/project`, { recursive: true });
  const image = `${directory}/clipboard.jpg`, other = `${directory}/other.jpg`, doc = `${directory}/private.txt`;
  writeFileSync(image, 'image bytes'); writeFileSync(other, 'other'); writeFileSync(doc, 'private');
  symlinkSync(other, `${directory}/escape.jpg`);
  const files = new FileAccess();
  const snapshot = files.decorate({ thread: { id: 'pictures', cwd: `${directory}/project` }, messages: [
    { role: 'user', id: 'u', turnId: 'turn', text: 'hello', attachments: [image, doc, `${directory}/escape.jpg`, `${directory}/missing.png`].map(path => ({ type: 'image', path })) },
    { role: 'assistant', text: `[other](${other})` },
  ] });
  assert.equal(snapshot.artifacts.length, 1);
  const attachments = boundedSnapshot(snapshot).messages[0].attachments;
  assert.deepEqual(attachments.map(image => image.available), [true, false, false, false]);
  assert.equal(Buffer.from(files.read({ threadId: 'pictures', artifactId: attachments[0].id }).data, 'base64').toString(), 'image bytes');
  assert.throws(() => files.read({ threadId: 'other-thread', artifactId: attachments[0].id }));
  const unsafeRoot = files.decorate({ thread: { id: 'home', cwd: '/' }, messages: [{ role: 'assistant', text: `[image](${other})` }] });
  assert.equal(unsafeRoot.artifacts.length, 0);
  renameSync(image, `${directory}/moved.jpg`); symlinkSync(other, image);
  assert.throws(() => files.read({ threadId: 'pictures', artifactId: attachments[0].id }), /变化/);
});

test('an uncertain delivery can be reconciled with its client ID after restart without executing again',async()=>{
  const dir=resolve('.private/tests',randomUUID());mkdirSync(dir,{recursive:true});const path=resolve(dir,'commands.sqlite');let ledger=new CommandLedger(path),sends=0;
  const cmd={id:randomUUID(),action:'message.send',args:{threadId:'t',text:'one prompt'}};
  await assert.rejects(ledger.run(cmd,()=>{sends++;throw Error('receipt lost')}));ledger.close();ledger=new CommandLedger(path);
  const receipt={submitted:true,confirmed:true,messageId:'canonical'};
  assert.deepEqual(await ledger.run(cmd,()=>{sends++;},()=>receipt),receipt);
  assert.deepEqual(await ledger.run(cmd,()=>{sends++;}),receipt);assert.equal(sends,1);ledger.close();
});

test('a same-thread settings change has one durable receipt across duplicate requests and reconnects', async t => {
  const directory=resolve('.private/tests',randomUUID());
  mkdirSync(directory,{recursive:true});
  const path=resolve(directory,'commands.sqlite');
  let ledger=new CommandLedger(path);
  t.after(()=>ledger.close());
  const command={id:randomUUID(),action:'thread.settings.update',args:{
    threadId:'original',hostId:'local',turnId:'task',model:'example',reasoningEffort:'high',permissionMode:'read-only'
  }};
  const receipt={threadId:'original',hostId:'local',verified:true,activeTurn:'applied'};
  let writes=0;
  const execute=async()=>{writes++;return receipt;};
  assert.deepEqual(await Promise.all([ledger.run(command,execute),ledger.run(command,execute)]),[receipt,receipt]);
  ledger.close();
  ledger=new CommandLedger(path);
  assert.deepEqual(await ledger.inspect(command),{state:'done',result:receipt});
  assert.deepEqual(await ledger.run(command,execute),receipt);
  await assert.rejects(ledger.run({...command,args:{...command.args,permissionMode:'full-access'}},execute),/不同操作/);
  assert.equal(writes,1);
});

test('large chat decoration lets sockets run between batches, keeps file checks and cancels a superseded channel', async t => {
  const root = resolve('.private/tests', randomUUID());
  mkdirSync(root, { recursive: true });
  t.after(() => rmSync(root, { recursive: true, force: true }));
  writeFileSync(resolve(root, 'visible.md'), 'visible');
  const files = new FileAccess();
  const snapshot = { thread: { id: 'batch', cwd: root }, messages: Array.from({length: 350}, (_, i) => ({
    role: 'assistant', id: String(i), text: i + ' [报告](./visible.md) [外部](../other.md)'
  })) };
  let ran = false;
  setImmediate(() => { ran = true; });
  const decorated = await files.decorateAsync(snapshot);
  assert.ok(ran);
  assert.deepEqual(decorated, files.decorate(snapshot));
  assert.deepEqual(decorated.artifacts.map(a => a.name), ['visible.md']);
  let current = true;
  setImmediate(() => { current = false; });
  await assert.rejects(files.decorateAsync(snapshot, () => current), /连接已变化/);
});
