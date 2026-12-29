import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { AppServerClient } from '../src/app-server-client.mjs';
import { StandaloneAdapter } from '../src/standalone-adapter.mjs';
import { normalizeSnapshot } from '../src/desktop-adapter.mjs';
import { validateCommand } from '../src/protocol.mjs';
import { CommandLedger } from '../src/companion.mjs';
import { randomUUID } from 'node:crypto';

const unknown = method => Object.assign(new Error(`Invalid request: unknown variant \`${method}\`, expected one of \`initialize\`, \`thread/list\``), { code: -32600 });
const missing = () => Object.assign(new Error('Method not found'), { code: -32601 });

function fixture(t) {
  const server = new EventEmitter();
  server.connect = async () => {};
  server.close = () => {};
  server.pages = async method => {
    if (method === 'model/list') return [{ model: 'example', supportedReasoningEfforts: [] }];
    if (method === 'project/list') return [{ id: 'fresh', name: '新项目' }];
    throw Error(`Unexpected ${method}`);
  };
  server.request = async () => ({ data: [] });
  const adapter = new StandaloneAdapter({ server, catalog: false, runtimeCatalog: false, sharedDesktop: false, ipcPath: '/no-pocket-ipc.sock' });
  adapter.ensureDesktopIpc = async () => { throw Error('offline'); };
  t.after(() => adapter.close());
  return { server, adapter };
}

async function activeChat(t) {
  const { server, adapter } = fixture(t);
  await adapter.connect();
  const writes = [], data = [];
  const thread = { id:'qa', status:{type:'active'}, turns:[{id:'turn1',status:'inProgress',items:[]}] };
  adapter.ownedThreads.add(thread.id);
  server.request = async (method, params) => {
    if (method === 'thread/read') return {thread};
    if (method === 'thread/queue/list') return {data};
    if (method === 'thread/turns/list') return {data:thread.turns};
    writes.push({method,params});
    if (method === 'thread/queue/add') {
      const queuedSubmission = {id:'queued1',...params};
      data.push(queuedSubmission);
      return {queuedSubmission};
    }
    assert.equal(method, 'turn/steer');
    return {turnId:params.expectedTurnId};
  };
  const args = {threadId:thread.id, expectedTurnId:'turn1', mode:'queue', text:'检查布局', clientUserMessageId:randomUUID()};
  return {adapter,server,thread,args,writes};
}

test('explicit modes are turn-bound and never start a new turn or switch writer',async t=>{
  const {adapter,thread,args,writes}=await activeChat(t);
  const read=()=>adapter.readThread({threadId:thread.id});
  assert.deepEqual((await read()).sendModes,['steer','queue']);
  const command={action:'message.submit',id:randomUUID(),sentAt:Date.now(),args};
  validateCommand(command);
  for(const bad of [{mode:'start'},{expectedTurnId:''},{expectedStoppedTurnId:'stopped'}]) {
    assert.throws(()=>validateCommand({...command,args:{...args,...bad}}));
  }
  const steer={...args,mode:'steer',clientUserMessageId:randomUUID()};
  await adapter.call('message.submit',steer);
  assert.equal(writes[0].params.expectedTurnId,'turn1');
  assert.equal((await adapter.call('message.submit',args)).queued,true);
  thread.turns[0].id='turn2';
  for(const mode of ['steer','queue']) await assert.rejects(adapter.call('message.submit',{...args,mode,clientUserMessageId:randomUUID()}),{notSubmitted:true});
  thread.status.type='idle';
  assert.equal((await read()).sendModes,undefined);
  adapter.ownedThreads.clear();
  await assert.rejects(adapter.call('message.submit',args),{notSubmitted:true});
  assert.deepEqual(writes.map(w=>w.method),['turn/steer','thread/queue/add']);
});

test('an unavailable queue writer is not an invitation to steer',async t=>{
  const {adapter,server,args,writes}=await activeChat(t);
  const request=server.request;
  server.request=(method,p)=>{if(method==='thread/queue/add')throw unknown(method);return request(method,p)};
  await assert.rejects(adapter.call('message.submit',args),{notSubmitted:true});
  assert.deepEqual((await adapter.readThread(args)).sendModes,['steer']);
  assert.deepEqual(writes,[]);
});

test('lost queue acknowledgment reconciles by original id with just one write',async t=>{
  const {adapter,server,args,writes}=await activeChat(t);
  const request=server.request;
  server.request=async(method,p)=>{
    const result=await request(method,p);
    if(method==='thread/queue/add')throw Object.assign(Error('timeout'),{uncertain:true});
    return result;
  };
  const ledger=new CommandLedger(':memory:');t.after(()=>ledger.close());
  const command={action:'message.submit',args,id:args.clientUserMessageId};
  const run=()=>ledger.run(command,()=>adapter.call(command.action,args));
  assert.deepEqual(await run(),{threadId:'qa',queued:true,queuedSubmissionId:'queued1'});
  assert.equal((await ledger.inspect(command)).state,'done');
  await run();assert.equal(writes.length,1);
  const messages=normalizeSnapshot({id:'qa',turns:[{id:'turn1',items:[1,2].map(n=>({id:`msg${n}`,type:'userMessage',clientId:`id${n}`,content:[{type:'text',text:'相同内容'}]}))}]}).messages;
  assert.deepEqual(messages.map(m=>m.clientUserMessageId),['id1','id2']);
});

test('only a successfully completed last turn exposes its completion time in milliseconds', () => {
  const read = (status, completedAt) => normalizeSnapshot({ id: 'qa', turns: [{ id: 'last', status, completedAt }] }).thread;
  for (const at of [1_800_000_000, 1_800_000_000_000]) assert.equal(read('completed', at).lastTurnCompletedAt, 1_800_000_000_000);
  for (const status of ['inProgress', 'failed', 'interrupted']) assert.equal(read(status, 1_800_000_000).lastTurnCompletedAt, undefined);
  assert.equal(read('completed', null).lastTurnCompletedAt, undefined);
});

test('a queued input keeps its turn client id only on its original message, not a later steer', () => {
  const input = [{ type: 'text', text: '好' }];
  const item = { type: 'userMessage', id: 'actual-1', content: input };
  const turn = { id: 'turn-1', params: { input, clientUserMessageId: 'phone-1' } };
  const queuedMessages = [{ id: 'queue-1', clientUserMessageId: 'phone-1', text: '好' }];
  const read = items => normalizeSnapshot({ id: 'qa', turns: [{ ...turn, items }] }, { queuedMessages }).messages;
  assert.deepEqual(read([item]).map(m => [m.id, m.clientUserMessageId]), [['actual-1', 'phone-1']]);
  const second = { ...item, id: 'actual-2' };
  assert.deepEqual(read([item, second]).map(m => m.clientUserMessageId), ['phone-1', undefined]);
  assert.deepEqual(read([item, { ...second, clientId: 'phone-1' }]).map(m => m.clientUserMessageId), [undefined, 'phone-1']);
  assert.deepEqual(read([{ ...item, clientId: 'other' }, second]).map(m => m.clientUserMessageId), ['other', undefined]);
  assert.deepEqual(read([{ ...item, type: 'steeringUserMessage' }]).map(m => m.clientUserMessageId), ['phone-1', undefined]);
});

test('multiple desktop id aliases still replace only the matching queue and steering placeholders', () => {
  const item = { type: 'userMessage', id: 'accepted', clientId: 'older-id', clientUserMessageId: 'phone-id', text: '好' };
  const pending = { type: 'steeringUserMessage', id: 'steering', clientUserMessageId: 'older-id', text: '好' };
  const queuedMessages = [{ id: 'one', clientUserMessageId: 'older-id', text: '好' }, { id: 'two', clientUserMessageId: 'new-id', text: '好' }];
  const result = normalizeSnapshot({ id: 'qa', turns: [{ id: 't', items: [pending, item] }] }, { queuedMessages });
  assert.deepEqual(result.messages.map(m => [m.id, m.clientUserMessageId]), [['accepted', 'phone-id'], ['two', 'new-id']]);
});

for (const unavailable of [missing, unknown]) {
  test(`optional project/list ${unavailable.name}: keep current desktop membership and re-probe on reconnect`, async t => {
    const { server, adapter } = fixture(t);
    let probes = 0;
    server.request = async method => {
      if (method === 'project/list') { probes++; throw unavailable(method); }
      assert.equal(method, 'thread/list'); return { data: [] };
    };
    let projects = [{ projectId: 'local', label: '本地项目', hostId: 'local' }];
    adapter.localCatalog = async () => ({ projectAuthority: 'canonical', projects, threads: [], localComplete: true });
    await adapter.connect();
    assert.equal(adapter.ready, true);
    const result = await adapter.listProjects();
    assert.equal(result.catalog.localComplete, false);
    assert.equal(result.catalog.live, false);
    assert.deepEqual(result.projects, projects);
    projects = [];
    assert.deepEqual((await adapter.listProjects()).projects, []);
    assert.equal(probes, 1);
    server.emit('disconnect', Error('upgrade'));
    server.request = async () => ({ data: [] });
    await adapter.connect();
    assert.equal((await adapter.listProjects()).projects[0].projectId, 'fresh');
  });
}

test('startup does not swallow missing thread/list, invalid parameters, permission errors or timeouts', async t => {
  for (const [method, error] of [['thread/list', missing()], ['project/list', unknown('other')], ['project/list', Object.assign(Error('access denied'), { code: -32600 })], ['project/list', Object.assign(Error('timeout'), { code: 'ETIMEDOUT' })]]) {
    const { server, adapter } = fixture(t);
    server.request = async name => { if (name === method) throw error; return { data: [] }; };
    await assert.rejects(adapter.connect(), err => err === error);
    assert.equal(adapter.ready, false);
  }
});

test('optional project fallback cannot resurrect unverifiable legacy or incomplete project lists', async t => {
  const { server, adapter } = fixture(t);
  server.request = async method => {
    if (method === 'project/list') throw missing();
    return { data: [] };
  };
  await adapter.connect();
  for (const [projectAuthority, localComplete] of [['legacy', true], ['canonical', false]]) {
    adapter.localCatalog = async () => ({ projectAuthority, localComplete, projects: [{ projectId: 'stale' }] });
    await assert.rejects(adapter.listProjects(), /无法核对本地项目/);
  }
});

test('a writer change mid-page discards the incomplete queue instead of combining two servers', async t => {
  const { server, adapter } = fixture(t);
  await adapter.connect();
  let reads = 0;
  server.request = async () => {
    adapter.threadServers.set('qa', { close() {}, async request() { reads++; return { data: [] }; } });
    return { data: [{ id: 'stale' }], nextCursor: 'page2' };
  };
  assert.equal(await adapter.readServerQueuedMessages('qa', 'local'), null);
  assert.equal(reads, 0);
  assert.deepEqual(await adapter.readServerQueuedMessages('qa', 'local'), []);
});

test('a missing queue endpoint is scoped to its server, never a confirmed empty queue', async t => {
  const { adapter } = fixture(t);
  await adapter.connect();
  let calls = 0;
  const writer = { close() {}, async request(method) { calls++; throw unknown(method); } };
  adapter.threadServers.set('old', writer);
  assert.equal(await adapter.readServerQueuedMessages('old', 'local'), null);
  assert.equal(await adapter.readServerQueuedMessages('old', 'local'), null);
  assert.equal(calls, 1);
  assert.deepEqual(await adapter.readServerQueuedMessages('current', 'local'), []);
});

test('another writer and a new connection can read the queue after a method-not-found response', async t => {
  const { server, adapter } = fixture(t);
  await adapter.connect();
  server.request = async () => { throw missing(); };
  assert.equal(await adapter.readServerQueuedMessages('old', 'local'), null);
  adapter.threadServers.set('other', { close() {}, async request() { return { data: [{ id: 'queued' }] }; } });
  assert.deepEqual(await adapter.readServerQueuedMessages('other', 'local'), [{ id: 'queued' }]);
  server.emit('disconnect', Error('update'));
  server.request = async () => ({ data: [] });
  await adapter.connect();
  assert.deepEqual(await adapter.readServerQueuedMessages('old', 'local'), []);
});

test('an invalid later page cannot turn partial history into a successful read', async () => {
  const client = new AppServerClient();
  client.request = async (_, { cursor }) => cursor ? { items: [] } : { data: [{ id: 'first' }], nextCursor: 'more' };
  await assert.rejects(client.pages('thread/turns/list'), { code: 'CODEX_PROTOCOL_MISMATCH' });
  client.request = async () => ({ data: [], nextCursor: 1 });
  await assert.rejects(client.pages('thread/list'), { code: 'CODEX_PROTOCOL_MISMATCH' });
});

test('stored history keeps the last known snapshot on missing turns, changed modes or wrong thread IDs', async t => {
  const { server, adapter } = fixture(t);
  const previous = { id: 'qa', turns: [{ id: 'keep' }] };
  adapter.states.set('qa', previous);
  const diagnostics = [];
  adapter.on('diagnostic', value => diagnostics.push(value));
  for (const thread of [{ id: 'qa' }, { id: 'qa', historyMode: 'future', turns: [] }, { id: 'other', turns: [] }]) {
    server.request = async () => ({ thread });
    await assert.rejects(adapter.storedState('qa'), { code: 'CODEX_PROTOCOL_MISMATCH' });
    assert.equal(adapter.states.get('qa'), previous);
  }
  assert.equal(diagnostics.length, 3);
  assert.deepEqual(diagnostics[0].details, { method: 'thread/read', code: 'CODEX_PROTOCOL_MISMATCH', stage: 'protocol' });
  server.request = async () => ({ thread: { id: 'qa', historyMode: 'legacy', turns: [] } });
  assert.deepEqual((await adapter.storedState('qa')).turns, []);
});
