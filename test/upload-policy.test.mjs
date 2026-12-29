import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter, on, once } from 'node:events';
import { mkdirSync, mkdtempSync } from 'node:fs';
import { resolve } from 'node:path';
import { randomUUID } from 'node:crypto';
import { setTimeout as wait } from 'node:timers/promises';
import WebSocket from 'ws';
import { generateLanCertificate } from '../src/lan.mjs';
import { createRelay } from '../src/relay.mjs';
import { relayRequest, startCompanion } from '../src/companion.mjs';
import { connectorPaths, Enrollment, readJson } from '../src/connector-core.mjs';
import { CipherChannel, digest, secret } from '../src/protocol.mjs';

const MB = 1024 * 1024;
const loopback = '127.0.0.1';
const policy = ({ maxFileMB, uploadRevision }) => ({ maxFileMB, uploadRevision });
const file = size => ({ uploadId:randomUUID(), threadId:'sample', name:'资料.bin', size, sha256:digest('sample') });

// One loopback relay serves account-managed and pairing-only computers concurrently.
// The relay database is in memory. Only the connector state uses a private test directory.
async function setup(t) {
  const { cert, key } = generateLanCertificate([loopback]);
  const adminToken = secret(), apps = [], sockets = [];
  const relay = createRelay({ cert, key, adminToken, allowPairingOnly:true, allowPeer:ip=>ip===loopback, diagnosticSink:()=>{} });
  relay.server.listen(0,loopback);
  await once(relay.server,'listening');
  t.after(async ()=>{
    for (const ws of sockets) ws.terminate();
    try { for (const app of apps) await app.close(); } finally { await relay.close(); }
  });
  const defaults = { relay:'https://127.0.0.1:'+relay.server.address().port, caCert:cert };
  const call = (path,body,token) => relayRequest(defaults,path,body,token);
  const login = user => call('/api/account/login',{...user,deviceId:secret(),client:'android'});
  const owner = { username:'policy_admin', password:secret() };
  await call('/api/admin/bootstrap',owner,adminToken);
  const admin = await login(owner);
  const member = { username:'policy_member', password:secret() };
  const { user } = await call('/api/account/register',{...member,reason:'本机附件测试'});
  await call('/api/admin/users/decision',{userId:user.id,action:'approve',days:1},admin.token);
  await call('/api/admin/users/computers',{userId:user.id,limit:1},admin.token);
  const phone = await login(member);
  const settings = (body={}) => call('/api/admin/upload-settings',body,admin.token);
  async function computer(pairingOnly=false) {
    const base = resolve('.private/tests');
    mkdirSync(base,{recursive:true,mode:0o700});
    const paths = connectorPaths(mkdtempSync(resolve(base,'upload-policy-')));
    await new Enrollment({paths,defaults,pairingOnly}).prepare({name:pairingOnly?'免账号电脑':'受管电脑'});
    const config = readJson(paths.config), { hostId, pairCode, desktopToken } = config;
    const mobileToken = secret(), session = pairingOnly ? undefined : phone.token;
    await call('/api/pair',{hostId,pairCode,mobileToken},session);
    await call('/api/pair/decision',{hostId,fingerprint:digest(mobileToken).slice(0,12),accept:true},desktopToken);
    assert.equal((await call('/api/hosts/status',{hostId},desktopToken)).accountManaged,!pairingOnly);
    const adapter = Object.assign(new EventEmitter(),{ready:true, diagnostics:()=>({capabilities:{}}), close(){}});
    const app = await startCompanion(config,{adapter,port:0,statePath:resolve(paths.state,'commands.sqlite'),configPath:paths.config});
    apps.push(app);
    const deadline = Date.now()+5000;
    while (!app.status().relayOnline && Date.now()<deadline) await wait(10);
    assert.equal(app.status().relayOnline,true);
    return () => connect(config,mobileToken,session,sockets);
  }
  return { computer, settings, me:()=>call('/api/account/me',{},phone.token) };
}

async function connect(config,mobileToken,session,sockets) {
  const channel = randomUUID(), codec = new CipherChannel(config.key,config.hostId,'mobile');
  const ws = new WebSocket(config.relay.replace('https:','wss:')+'/relay',{ca:config.caCert,headers:{
    Authorization:'Bearer '+mobileToken, 'X-Pocket-Host':config.hostId, 'X-Pocket-Role':'mobile',
    ...(session && {'X-Pocket-Session':session})
  }});
  sockets.push(ws);
  const stream = on(ws,'message',{close:['close'],signal:AbortSignal.timeout(10000)});
  const updates = [], statuses = [];
  async function receive(matches) {
    for (;;) {
      const frame = await stream.next();
      assert.equal(frame.done,false,'连接意外关闭');
      const raw = JSON.parse(frame.value[0]);
      if (raw.v!==1) { if(raw.type==='status') statuses.push(raw); continue; }
      const payload = codec.decrypt(raw);
      assert.ok(payload.channel===channel,'回复应属于当前手机通道');
      if (payload.event?.type==='file.upload.limit') updates.push(policy(payload.event));
      if (matches(payload)) return payload;
    }
  }
  async function exchange(message,outer={}) {
    const frame = codec.encrypt({...message,channel,sentAt:Date.now()});
    ws.send(JSON.stringify({...frame,...outer}));
    const reply = await receive(p=>message.type==='hello'?p.type==='hello':p.type==='response'&&p.id===message.id);
    if (reply.error) throw Error(reply.error);
    return message.type==='hello' ? policy(reply) : reply.result;
  }
  await once(ws,'open');
  return {
    hello:outer=>exchange({type:'hello'},outer),
    start:(args,outer)=>exchange({type:'request',id:randomUUID(),action:'file.upload.start',args},outer),
    nextLimit:async()=>policy((await receive(p=>p.type==='event'&&p.event?.type==='file.upload.limit')).event),
    close:async()=>{ const closed=once(ws,'close');ws.close();await closed; },
    updates, statuses
  };
}

test('managed uploads apply live policy revisions and receive the latest limit at reconnect',async t=>{
  const f = await setup(t), connectManaged = await f.computer(), mobile = await connectManaged();
  const connectAnonymous = await f.computer(true), anonymous = await connectAnonymous();
  const defaults = {maxFileMB:50,uploadRevision:null};
  assert.deepEqual(await mobile.hello(),{maxFileMB:50,uploadRevision:0});
  assert.deepEqual(await anonymous.hello(),defaults);
  await assert.rejects(mobile.start(file(50*MB+1)),/50 MB/);
  const increased = {maxFileMB:537,uploadRevision:1};
  assert.deepEqual(await f.settings({maxFileMB:537,revision:0}),{maxFileMB:537,revision:1});
  assert.deepEqual(await mobile.nextLimit(),increased);
  assert.deepEqual(policy(await f.me()),increased);
  await assert.rejects(mobile.start(file(537*MB+1)),/537 MB/);
  const pending = file(201*MB);
  assert.equal((await mobile.start(pending)).nextOffset,0);
  await assert.rejects(anonymous.start(file(50*MB+1)),/50 MB/);
  const reduced = {maxFileMB:12,uploadRevision:2};
  assert.deepEqual(await f.settings({maxFileMB:12,revision:1}),{maxFileMB:12,revision:2});
  assert.deepEqual(await mobile.nextLimit(),reduced);
  assert.deepEqual(policy(await f.me()),reduced);
  await assert.rejects(mobile.start(pending),/12 MB/);
  await assert.rejects(mobile.start(file(12*MB+1)),/12 MB/);
  assert.deepEqual(mobile.updates,[increased,reduced]);
  assert.equal(mobile.statuses.length,1,'同步额度时不应要求手机重新握手');
  assert.equal((await anonymous.start(file(50*MB))).nextOffset,0);
  assert.deepEqual(await anonymous.hello(),defaults);
  assert.deepEqual(anonymous.updates,[]);
  await mobile.close();
  const resumed = await connectManaged();
  assert.deepEqual(await resumed.hello(),reduced);
  await assert.rejects(resumed.start(pending),/12 MB/);
  await resumed.close();
  assert.deepEqual(await f.settings({maxFileMB:315,revision:2}),{maxFileMB:315,revision:3});
  const reconnected = await connectManaged();
  assert.deepEqual(await reconnected.hello(),{maxFileMB:315,uploadRevision:3});
  assert.equal((await reconnected.start(pending)).nextOffset,0);
  await assert.rejects(reconnected.start(file(315*MB+1)),/315 MB/);
});

test('extra metadata on a valid encrypted mobile frame cannot change relay upload settings',async t=>{
  const f = await setup(t), connectManaged = await f.computer();
  await f.settings({maxFileMB:16,revision:0});
  const mobile = await connectManaged(), expected = {maxFileMB:16,uploadRevision:1};
  assert.deepEqual(await mobile.hello(),expected);
  const metadata = {type:'status',peerOnline:true,maxFileMB:768,uploadRevision:99};
  const args = {...file(16*MB+1),maxFileMB:768,uploadRevision:99};
  await assert.rejects(mobile.start(args,metadata),/16 MB/);
  assert.deepEqual(await mobile.hello(metadata),expected);
  assert.equal((await mobile.start(file(16*MB))).nextOffset,0);
  assert.deepEqual(mobile.updates,[]);
  assert.deepEqual(await f.settings(),{maxFileMB:16,revision:1});
  assert.deepEqual(await f.settings({maxFileMB:21,revision:1}),{maxFileMB:21,revision:2});
  assert.deepEqual(await mobile.nextLimit(),{maxFileMB:21,uploadRevision:2});
  assert.equal((await mobile.start(file(21*MB))).nextOffset,0);
  await assert.rejects(mobile.start(file(21*MB+1)),/21 MB/);
});
