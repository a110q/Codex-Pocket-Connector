import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { DatabaseSync } from 'node:sqlite';
import WebSocket from 'ws';
import { fixture } from './support/connector-fixture.mjs';
import { secret, digest, CipherChannel } from '../src/protocol.mjs';
import { ConnectorAccount, Enrollment, readJson } from '../src/connector-core.mjs';
import { relayRequest } from '../src/companion.mjs';
import { existsSync, readFileSync } from 'node:fs';
import { EventEmitter } from 'node:events';
import { setTimeout as delay } from 'node:timers/promises';
import { startConnector } from '../src/connector-server.mjs';
import { ConnectorRuntime } from '../src/connector-runtime.mjs';

const pass = 'Test-only-long-password-429';
async function setup(t) {
  const f=await fixture();t.after(()=>f.close());
  const post=async(path,body,token)=>{try{return{status:200,body:await f.call(path,body,token)}}catch(e){return{status:e.statusCode,error:e.message}}};
  assert.equal((await post('/api/admin/bootstrap',{username:'owner',password:pass,displayName:'Owner'},secret())).status,401);
  await f.call('/api/admin/bootstrap',{username:'owner',password:pass,displayName:'Owner'},f.admin);
  const deviceId=secret();const root=await f.call('/api/account/login',{username:'owner',password:pass,client:'android',deviceId});
  const register=async(name)=>{const user=(await f.call('/api/account/register',{username:name,password:pass,displayName:name,reason:'Independent account test',role:'admin',status:'active'})).user;const deviceId=secret();const phone=await f.call('/api/account/login',{username:name,password:pass,deviceId,client:'android'});return{user,phone,deviceId}};
  const approve=async(user)=>{const result=await f.call('/api/admin/users/decision',{userId:user.id,action:'approve',days:30},root.token);await f.call('/api/admin/users/computers',{userId:user.id,limit:1},root.token);return result};
  const desktop=async(name)=>f.call('/api/account/login',{username:name,password:pass,client:'desktop',deviceId:secret()});
  const host=()=>({hostId:secret().slice(0,32),desktopToken:secret(),pairCode:secret(),name:'Independent test PC'});
  return Object.assign(f,{post,root,register,approve,desktop,host});
}

test('admin user pages include older accounts once, retain device ownership and enforce authorization',async t=>{
  const f=await setup(t),visitor=await f.register('page_visitor');
  const db=new DatabaseSync(f.dbPath);
  try {
    const root=db.prepare('SELECT * FROM accounts WHERE id=?').get(f.root.user.id);
    const insert=db.prepare('INSERT INTO accounts(id,username,display_name,password_hash,role,status,reason,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?)');
    db.exec('BEGIN');
    for(let n=0;n<505;n++)insert.run(`page-${n}`,`page_${String(n).padStart(3,'0')}`,`分页测试 ${n}`,root.password_hash,'user','pending','隔离分页测试',root.created_at-1000,root.created_at-1000);
    db.exec('COMMIT');
  } finally { db.close(); }
  const first=await f.call('/api/admin/users',{limit:100},f.root.token);
  assert.equal(first.total,507);assert.equal(first.users.length,100);assert.equal(first.nextOffset,100);
  const users=[...first.users];let next=first.nextOffset;
  while(next!==null){const page=await f.call('/api/admin/users',{offset:next,limit:100},f.root.token);users.push(...page.users);next=page.nextOffset;}
  const second=await f.call('/api/admin/users',{offset:500},f.root.token);
  assert.equal(second.users.length,7);assert.equal(second.nextOffset,null);
  const ids=users.map(u=>u.id);
  assert.equal(new Set(ids).size,507);assert(ids.includes('page-0'));
  const phone=users.find(u=>u.id===visitor.user.id);
  assert(Array.isArray(phone.computers));assert.equal(phone.phone,null);
  assert(!JSON.stringify(first).includes('password_hash'));
  assert.equal((await f.post('/api/admin/users',{offset:500},visitor.phone.token)).status,403);
  assert.equal((await f.post('/api/admin/users',{offset:500})).status,401);
  for(const offset of [-1,1.5,'500',Number.MAX_SAFE_INTEGER+1])assert.equal((await f.post('/api/admin/users',{offset},f.root.token)).status,400);
  for(const limit of [0,501,1.5,'100'])assert.equal((await f.post('/api/admin/users',{limit},f.root.token)).status,400);
  assert.deepEqual((await f.call('/api/admin/users',{offset:507},f.root.token)).users,[]);
  await f.restartRelay();
  assert.equal((await f.call('/api/admin/users',{offset:500},f.root.token)).users.length,7);
});

test('admin computer presence follows each desktop socket, never mobile-only pairing or stored bindings',async t=>{
  const f=await setup(t),alice=await f.register('presence');await f.approve(alice.user);
  await f.call('/api/account/me',{},alice.phone.token);
  await f.call('/api/admin/users/computers',{userId:alice.user.id,limit:2},f.root.token);
  const desktop=await f.desktop('presence'),a=f.host(),b={...f.host(),name:'Other computer'};
  for(const host of [a,b])await f.call('/api/account/hosts/enroll',host,desktop.token);
  const computers=async()=>(await f.call('/api/admin/users',{},f.root.token)).users.find(u=>u.id===alice.user.id).computers;
  const online=async host=>(await computers()).find(c=>c.id===host.hostId)?.online;
  const waitOnline=async(host,expected)=>{const deadline=Date.now()+3000;while(await online(host)!==expected){assert(Date.now()<deadline,'Presence did not follow socket state');await delay(10)}};
  assert.equal(await online(a),false);assert.equal(await online(b),false);
  const mobileToken=secret();await f.call('/api/pair',{hostId:a.hostId,pairCode:a.pairCode,mobileToken},alice.phone.token);
  await f.call('/api/pair/decision',{hostId:a.hostId,fingerprint:digest(mobileToken).slice(0,12),accept:true},a.desktopToken);
  const connect=async(host,role='desktop',token=host.desktopToken)=>{
    const ws=new WebSocket(f.defaults.relay.replace('https:','wss:')+'/relay',{ca:f.defaults.caCert,headers:{Authorization:`Bearer ${token}`,'X-Pocket-Host':host.hostId,'X-Pocket-Role':role,...(role==='mobile'?{'X-Pocket-Session':alice.phone.token}:{})}});
    f.sockets.push(ws);await once(ws,'open');return ws;
  };
  await connect(a,'mobile',mobileToken);assert.equal(await online(a),false,'A connected phone does not mean the desktop is online');
  const first=await connect(a);await waitOnline(a,true);assert.equal(await online(b),false);
  const replaced=once(first,'close'),second=await connect(a);await replaced;
  assert.equal(await online(a),true,'Closing a replaced socket must not clear the current connection');
  const disconnected=once(second,'close');second.terminate();await disconnected;await waitOnline(a,false);
  await connect(b);await waitOnline(b,true);assert.equal(await online(a),false);
  await f.restartRelay();assert.equal(await online(b),false,'Restart must not reuse persisted online flags');
  await connect(a);await waitOnline(a,true);
  await f.call('/api/admin/users/decision',{userId:alice.user.id,action:'enable',days:1},f.root.token);
  await connect(a);await waitOnline(a,true);
  f.advance(2*86400_000);assert.equal(await online(a),false,'An expired account must not retain an online indication');
});

test('accounts require server-side approval, protect admin routes, survive restart and never expose passwords',async t=>{
  const f=await setup(t),alice=await f.register('alice');
  assert.equal(alice.user.role,'user');assert.equal(alice.user.accessState,'pending');
  assert.equal((await f.post('/api/admin/users',{},alice.phone.token)).status,403);
  assert.equal((await f.post('/api/account/hosts/enroll',f.host(),(await f.desktop('alice')).token)).status,403);
  assert.equal((await f.post('/api/account/login',{username:'alice',password:pass+'wrong',deviceId:secret(),client:'android'})).status,401);
  await f.approve(alice.user);assert.equal((await f.call('/api/account/me',{},alice.phone.token)).user.accessState,'active');
  const differentPhone=await f.post('/api/account/login',{username:'alice',password:pass,deviceId:secret(),client:'android'});assert.equal(differentPhone.status,409);
  const accounts=await f.call('/api/admin/users',{},f.root.token);assert(!JSON.stringify(accounts).includes(pass));assert(!JSON.stringify(accounts).includes('password_hash'));
  await f.restartRelay();assert.equal((await f.call('/api/account/me',{},alice.phone.token)).user.accessState,'active');
  assert.equal((await f.post('/api/admin/bootstrap',{username:'otherroot',password:pass},f.admin)).status,409);
  const db=new DatabaseSync(f.dbPath);const stored=db.prepare('SELECT * FROM accounts WHERE id=?').get(alice.user.id);assert(stored.password_hash.startsWith('scrypt1$'));assert(!stored.password_hash.includes(pass));assert.equal(db.prepare('SELECT * FROM account_sessions WHERE token_hash=?').get(digest(alice.phone.token)).user_id,alice.user.id);db.close();
});

test('upload settings require a current Android admin session and only active accounts receive the policy', async t => {
  const f = await setup(t), path = '/api/admin/upload-settings';
  const member = await f.register('upload_member'), desktop = await f.desktop('owner');
  const me = token => f.call('/api/account/me', {}, token);
  const pending = await me(member.phone.token);
  assert.equal(pending.user.accessState, 'pending');
  assert(!('maxFileMB' in pending) && !('uploadRevision' in pending));
  const denied = async (token, status) => {
    for (const body of [{}, { maxFileMB: 25, revision: 0 }]) {
      assert.equal((await f.post(path, body, token)).status, status);
    }
  };
  await denied(undefined, 401);
  await denied(f.admin, 401);
  await denied(desktop.token, 403);
  await denied(member.phone.token, 403);
  await f.approve(member.user);
  const approved = await me(member.phone.token);
  assert.equal(approved.maxFileMB, 50);
  assert.equal(approved.uploadRevision, 0);
  assert.equal(approved.host, null);
  assert.deepEqual(approved.hosts, []);
  await denied(member.phone.token, 403);
  assert.deepEqual(await f.call(path, {}, f.root.token), { maxFileMB: 50, revision: 0 });
  await f.call('/api/account/logout', {}, f.root.token);
  await denied(f.root.token, 401);
});

test('upload settings refuse an active Android admin session with no corresponding phone binding', async t => {
  const f = await fixture();
  t.after(() => f.close());
  const credentials = { username: 'upload_admin', password: pass };
  await f.call('/api/admin/bootstrap', credentials, f.admin);
  const db = new DatabaseSync(f.dbPath);
  try {
    // Simulate a missing binding without changing any stored device or session.
    db.exec('CREATE TRIGGER omit_phone BEFORE INSERT ON account_phones BEGIN SELECT RAISE(IGNORE); END');
    const admin = await f.call('/api/account/login', { ...credentials, client: 'android', deviceId: secret() });
    assert.equal(admin.user.role, 'admin');
    assert.equal(admin.user.accessState, 'active');
    assert.equal(db.prepare('SELECT COUNT(*) AS n FROM account_phones').get().n, 0);
    for (const body of [{}, { maxFileMB: 100, revision: 0 }]) {
      await assert.rejects(f.call('/api/admin/upload-settings', body, admin.token), { statusCode: 403 });
    }
    assert.equal(db.prepare('SELECT COUNT(*) AS n FROM upload_settings').get().n, 0);
  } finally { db.close(); }
});

test('the upload table enforces integers and remains readable by pre-STRICT backup tools', async t => {
  const f = await setup(t);
  const db = new DatabaseSync(f.dbPath);
  try {
    const { sql } = db.prepare("SELECT sql FROM sqlite_master WHERE type='table' AND name='upload_settings'").get();
    assert.doesNotMatch(sql, /\bSTRICT\b/i);
    const insert = db.prepare('INSERT INTO upload_settings(id,max_file_mb,revision) VALUES(?,?,?)');
    for (const row of [[2, 50, 0], [1, 0, 0], [1, 2_147_483_648, 0], [1, 2.5, 0],
      [1, 'bad', 0], [1, 51, -1], [1, 51, 0.1], [1, 51, 'bad'], [1, 51, Number.MAX_SAFE_INTEGER + 1]]) {
      assert.throws(() => insert.run(...row), /CHECK constraint failed/);
    }
    assert.equal(db.prepare('SELECT COUNT(*) AS n FROM upload_settings').get().n, 0);
  } finally { db.close(); }
});

test('upload settings validate exact fields, persist custom limits and audit only committed changes', async t => {
  const f = await setup(t), path = '/api/admin/upload-settings';
  const member = await f.register('upload_owner');
  await f.approve(member.user);
  const desktop = await f.desktop(member.user.username), computer = f.host();
  await f.call('/api/account/hosts/enroll', computer, desktop.token);
  const me = token => f.call('/api/account/me', {}, token);
  const before = await me(member.phone.token);
  const read = () => f.call(path, {}, f.root.token);
  const save = body => f.post(path, body, f.root.token);
  const db = new DatabaseSync(f.dbPath, { readOnly: true });
  try {
    assert.deepEqual(await read(), { maxFileMB: 50, revision: 0 });
    for (const body of [
      [], { maxFileMB: 1 }, { revision: 0 }, { unknown: 1 }, { maxFileMB: 1, revision: 0, extra: 9 },
      ...[0, -1, 2_147_483_648, 1.5, '80', null, true, [2], {}].map(maxFileMB => ({ maxFileMB, revision: 0 })),
      ...[-1, 0.1, '0', null, false, [], {}, Number.MAX_SAFE_INTEGER + 1].map(revision => ({ maxFileMB: 1, revision }))
    ]) assert.equal((await save(body)).status, 400);
    assert.equal((await save({ maxFileMB: 2, revision: 1 })).status, 409);
    assert.equal(db.prepare('SELECT COUNT(*) AS n FROM upload_settings').get().n, 0);
    assert.deepEqual((await save({ maxFileMB: 1, revision: 0 })).body, { maxFileMB: 1, revision: 1 });
    assert.deepEqual(await read(), { maxFileMB: 1, revision: 1 });
    assert.equal((await save({ maxFileMB: 199, revision: 0 })).status, 409);
    const custom = [200, 201, 512, 1024, 2_147_483_647, 2048];
    for (const [i, maxFileMB] of custom.entries()) {
      assert.deepEqual((await save({ maxFileMB, revision: i + 1 })).body, { maxFileMB, revision: i + 2 });
      assert.deepEqual(await read(), { maxFileMB, revision: i + 2 });
    }
    assert.equal(db.prepare('SELECT COUNT(*) AS n FROM upload_settings').get().n, 1);
    const events = db.prepare("SELECT actor_id,details FROM account_events WHERE type='uploads.limit.updated' ORDER BY rowid").all();
    assert.deepEqual(events.map(e => e.actor_id), Array(custom.length + 1).fill(f.root.user.id));
    assert.deepEqual(events.map(e => JSON.parse(e.details)), [
      { previousMaxFileMB: 50, maxFileMB: 1, revision: 1 },
      ...custom.map((maxFileMB,i) => ({ previousMaxFileMB: custom[i-1] ?? 1, maxFileMB, revision: i + 2 }))
    ]);
  } finally { db.close(); }
  await f.restartRelay();
  assert.deepEqual(await read(), { maxFileMB: 2048, revision: 7 });
  for (const token of [member.phone.token, desktop.token]) {
    assert.deepEqual(await me(token), { ...before, maxFileMB: 2048, uploadRevision: 7 });
  }
  assert.equal(before.host.id, computer.hostId);
  assert.deepEqual(before.hosts, [before.host]);
});

test('upload settings serialize competing writes and roll back the policy when auditing fails', async t => {
  const f = await setup(t), path = '/api/admin/upload-settings';
  const save = (maxFileMB, revision) => f.post(path, { maxFileMB, revision }, f.root.token);
  const replies = await Promise.all([save(10, 0), save(80, 0)]);
  assert.deepEqual(replies.map(r => r.status).sort(), [200, 409]);
  const winner = { maxFileMB: replies[0].status === 200 ? 10 : 80, revision: 1 };
  const read = () => f.call(path, {}, f.root.token);
  assert.deepEqual(await read(), winner);
  const db = new DatabaseSync(f.dbPath);
  try {
    db.exec(`CREATE TRIGGER reject_upload_audit BEFORE INSERT ON account_events
      WHEN NEW.type='uploads.limit.updated' BEGIN SELECT RAISE(ABORT, 'test audit failure'); END`);
    assert.equal((await save(120, 1)).status, 500);
    assert.deepEqual(await read(), winner);
    assert.equal(db.prepare("SELECT COUNT(*) AS n FROM account_events WHERE type='uploads.limit.updated'").get().n, 1);
  } finally { db.close(); }
});

test('computer enrollment is idempotent, rolls back quota failures and refuses cross-account pairing',async t=>{
  const f=await setup(t),alice=await f.register('alice'),bob=await f.register('bob');await f.approve(alice.user);await f.approve(bob.user);
  await f.call('/api/account/me',{},alice.phone.token);await f.call('/api/account/me',{},bob.phone.token);
  const desktop=await f.desktop('alice'),computer=f.host();
  await f.call('/api/account/hosts/enroll',computer,desktop.token);await f.call('/api/account/hosts/enroll',computer,desktop.token);
  assert.equal((await f.post('/api/account/hosts/enroll',f.host(),desktop.token)).status,409);
  assert.equal((await f.post('/api/account/hosts/enroll',computer,(await f.desktop('bob')).token)).status,409);
  const pair={hostId:computer.hostId,pairCode:computer.pairCode,mobileToken:secret()};
  assert.equal((await f.post('/api/pair',pair)).status,401);assert.equal((await f.post('/api/pair',pair,bob.phone.token)).status,403);
  await f.call('/api/pair',pair,alice.phone.token);await f.call('/api/pair/decision',{hostId:computer.hostId,fingerprint:digest(pair.mobileToken).slice(0,12),accept:true},computer.desktopToken);
  assert.equal((await f.call('/api/pair/status',pair,alice.phone.token)).state,'approved');
  assert.equal((await f.post('/api/pair/status',pair,bob.phone.token)).status,403);
  const db=new DatabaseSync(f.dbPath);assert.equal(db.prepare('SELECT count(*) AS n FROM hosts').get().n,1);assert.equal(db.prepare('SELECT user_id FROM account_hosts WHERE host_id=?').get(computer.hostId).user_id,alice.user.id);db.close();
});

test('disabled and expired accounts cannot keep routing encrypted traffic; removed computers never become legacy hosts',async t=>{
  const f=await setup(t),alice=await f.register('alice');await f.approve(alice.user);await f.call('/api/account/me',{},alice.phone.token);
  const desktop=await f.desktop('alice'),computer=f.host();await f.call('/api/account/hosts/enroll',computer,desktop.token);
  const mobileToken=secret();await f.call('/api/pair',{hostId:computer.hostId,pairCode:computer.pairCode,mobileToken},alice.phone.token);await f.call('/api/pair/decision',{hostId:computer.hostId,fingerprint:digest(mobileToken).slice(0,12),accept:true},computer.desktopToken);
  const connect=async(role,token,session)=>{const ws=new WebSocket(f.defaults.relay.replace('https:','wss:')+'/relay',{ca:f.defaults.caCert,headers:{Authorization:`Bearer ${token}`,'X-Pocket-Host':computer.hostId,'X-Pocket-Role':role,...(session?{'X-Pocket-Session':session}:{})}});f.sockets.push(ws);await once(ws,'open');return ws};
  const reject=async(session)=>{const ws=new WebSocket(f.defaults.relay.replace('https:','wss:')+'/relay',{ca:f.defaults.caCert,headers:{Authorization:`Bearer ${mobileToken}`,'X-Pocket-Host':computer.hostId,'X-Pocket-Role':'mobile',...(session?{'X-Pocket-Session':session}:{})}});f.sockets.push(ws);ws.on('error',()=>{});const [,r]=await once(ws,'unexpected-response');assert([401,403].includes(r.statusCode));r.resume();ws.terminate()};
  await reject();const d=await connect('desktop',computer.desktopToken),m=await connect('mobile',mobileToken,alice.phone.token);
  const key=secret(),sender=new CipherChannel(key,computer.hostId,'mobile'),receiver=new CipherChannel(key,computer.hostId,'desktop');
  const got=new Promise(resolve=>d.on('message',data=>{const j=JSON.parse(data);if(j.v===1)resolve(receiver.decrypt(j))}));m.send(JSON.stringify(sender.encrypt({private:'test'})));assert.equal((await got).private,'test');
  const closed=once(m,'close');await f.call('/api/admin/users/decision',{userId:alice.user.id,action:'disable'},f.root.token);assert.equal((await closed)[0],4003);await reject(alice.phone.token);
  await f.call('/api/admin/users/decision',{userId:alice.user.id,action:'enable',days:1},f.root.token);const active=await connect('mobile',mobileToken,alice.phone.token);active.terminate();
  f.advance(2*86400_000);assert.equal((await f.call('/api/account/me',{},alice.phone.token)).user.accessState,'expired');await reject(alice.phone.token);
  await f.call('/api/admin/users/decision',{userId:alice.user.id,action:'enable',days:30},f.root.token);await f.call('/api/admin/devices/remove',{userId:alice.user.id,device:'computer'},f.root.token);
  assert.equal((await f.post('/api/hosts/status',{hostId:computer.hostId},computer.desktopToken)).status,401);
  await f.call('/api/account/hosts/enroll',f.host(),desktop.token);assert.equal((await f.call('/api/account/me',{},alice.phone.token)).host.name,computer.name);
});

test('security signals create deduplicated admin alerts; user cannot read or acknowledge other users events',async t=>{
  const f=await setup(t),alice=await f.register('alice');
  const report={signals:['signature_mismatch','signature_mismatch','not_a_signal'],certificate:'a'.repeat(64),version:'0.6.0'};
  assert.equal((await f.call('/api/account/security/report',report,alice.phone.token)).reported,1);assert.equal((await f.call('/api/account/security/report',report,alice.phone.token)).reported,0);
  assert.equal((await f.post('/api/admin/events',{},alice.phone.token)).status,403);
  const events=await f.call('/api/admin/events',{},f.root.token);assert.equal(events.pending,1);assert.equal(events.alerts,1);
  const alert=events.events.find(e=>e.type==='security.signature_mismatch');assert.equal(alert.userId,alice.user.id);assert.equal(alert.details.evidence,'client-reported; may be spoofed or unavailable');
  assert.equal((await f.post('/api/admin/events/ack',{id:alert.id},alice.phone.token)).status,403);
  await f.call('/api/admin/events/ack',{id:alert.id},f.root.token);assert.equal((await f.call('/api/admin/events',{},f.root.token)).alerts,0);
  await f.restartRelay();assert((await f.call('/api/admin/events',{},f.root.token)).events.some(e=>e.id===alert.id&&e.acknowledgedAt));
});

test('connector account enrollment recovers lost responses and revokes sessions on logout and password changes',async t=>{
  const f=await setup(t),alice=await f.register('alice');await f.approve(alice.user);
  const paths=f.paths('account-client'),client=new ConnectorAccount({paths,defaults:f.defaults});
  await client.login({username:'alice',password:pass});assert.equal((await client.state()).user.accessState,'active');
  const session=readJson(paths.account);assert(!readFileSync(paths.account,'utf8').includes(pass));let lost=true;
  const uncertain=async(...args)=>{const r=await relayRequest(...args);if(lost&&args[1]==='/api/account/hosts/enroll'){lost=false;throw new Error('lost account enrollment response')}return r};
  await assert.rejects(new Enrollment({paths,defaults:f.defaults,request:uncertain}).registerAccount({token:session.token,user:session.user}),/lost account/);
  assert(!existsSync(paths.config));const pending=readJson(paths.enrollment).config;
  await new Enrollment({paths,defaults:f.defaults}).registerAccount({token:session.token,user:session.user});assert.equal(readJson(paths.config).hostId,pending.hostId);
  await client.logout();assert.equal((await client.state()).loggedIn,false);assert.equal((await f.post('/api/account/me',{},session.token)).status,401);
  await client.login({username:'alice',password:pass});const next=readJson(paths.account);assert.equal(next.deviceId,session.deviceId);
  await f.call('/api/account/password',{currentPassword:pass,password:pass+'changed'},alice.phone.token);
  assert.equal((await f.post('/api/account/me',{},next.token)).status,401);assert.equal((await f.call('/api/account/me',{},alice.phone.token)).user.accessState,'active');
  await f.call('/api/admin/password/reset',{userId:alice.user.id,password:pass+'reset'},f.root.token);assert.equal((await f.post('/api/account/me',{},alice.phone.token)).status,401);
});

test('legacy host claim preserves credentials and limits migration to the original phone until account upgrade',async t=>{
  const f=await fixture();t.after(()=>f.close());const legacy=await f.enroll('legacy'),c=legacy.config,mobile=secret();
  await f.call('/api/pair',{hostId:c.hostId,pairCode:c.pairCode,mobileToken:mobile});await f.call('/api/pair/decision',{hostId:c.hostId,fingerprint:digest(mobile).slice(0,12),accept:true},c.desktopToken);
  const db=new DatabaseSync(f.dbPath);t.after(()=>db.close());const before=db.prepare('SELECT desktop_hash,mobile_hash FROM hosts WHERE id=?').get(c.hostId);
  await f.call('/api/admin/bootstrap',{username:'owner',password:pass},f.admin);const root=await f.call('/api/account/login',{username:'owner',password:pass,client:'android',deviceId:secret()});
  await f.call('/api/account/hosts/claim',{hostId:c.hostId,desktopToken:c.desktopToken},root.token);
  assert.deepEqual(db.prepare('SELECT desktop_hash,mobile_hash FROM hosts WHERE id=?').get(c.hostId),before);
  assert.equal(db.prepare('SELECT mobile_hash FROM account_legacy_mobile WHERE host_id=?').get(c.hostId).mobile_hash,digest(mobile));
  const connect=async(session)=>{const ws=new WebSocket(f.defaults.relay.replace('https:','wss:')+'/relay',{ca:f.defaults.caCert,headers:{Authorization:`Bearer ${mobile}`,'X-Pocket-Host':c.hostId,'X-Pocket-Role':'mobile',...(session?{'X-Pocket-Session':session}:{})}});f.sockets.push(ws);await once(ws,'open');return ws};
  (await connect()).terminate();(await connect(root.token)).terminate();assert.equal(db.prepare('SELECT count(*) AS n FROM account_legacy_mobile').get().n,0);
  const bad=new WebSocket(f.defaults.relay.replace('https:','wss:')+'/relay',{ca:f.defaults.caCert,headers:{Authorization:`Bearer ${mobile}`,'X-Pocket-Host':c.hostId,'X-Pocket-Role':'mobile'}});f.sockets.push(bad);bad.on('error',()=>{});const [,r]=await once(bad,'unexpected-response');assert.equal(r.statusCode,401);r.resume();bad.terminate();
});

test('relay compares the reported certificate with its configured release certificate',async t=>{
  const f=await fixture({androidCertificate:'a'.repeat(64)});t.after(()=>f.close());await f.call('/api/admin/bootstrap',{username:'owner',password:pass},f.admin);
  const root=await f.call('/api/account/login',{username:'owner',password:pass,client:'android',deviceId:secret()});
  assert.equal((await f.call('/api/account/security/report',{certificate:'a'.repeat(64),signals:[],version:'0.6.0'},root.token)).reported,0);
  assert.equal((await f.call('/api/account/security/report',{certificate:'b'.repeat(64),signals:[],version:'repacked-test'},root.token)).reported,1);
  assert.equal((await f.call('/api/admin/events',{},root.token)).alerts,1);
});

test('desktop prepares without login; only an active Android account can claim after computer approval',async t=>{
  const f=await setup(t),alice=await f.register('mobileclaim'),bob=await f.register('otherclaim'),h=f.host();
  await f.call('/api/desktop/prepare',h);
  assert.equal((await f.call('/api/desktop/prepare',h,h.desktopToken)).recovered,true);
  assert.equal((await f.post('/api/desktop/prepare',h,secret())).status,401);
  const pair={hostId:h.hostId,pairCode:h.pairCode,mobileToken:secret()};
  assert.equal((await f.post('/api/pair',pair)).status,401);
  assert.equal((await f.post('/api/pair',pair,alice.phone.token)).status,403);
  assert.equal((await f.call('/api/account/me',{},alice.phone.token)).user.accessState,'pending');
  await f.approve(alice.user);
  assert.equal((await f.call('/api/account/me',{},alice.phone.token)).user.accessState,'active');
  assert.equal((await f.post('/api/pair',pair,(await f.desktop('mobileclaim')).token)).status,403);
  assert.equal((await f.post('/api/pair',{...pair,pairCode:secret()},alice.phone.token)).status,401);
  await f.call('/api/pair',pair,alice.phone.token);
  assert.equal((await f.call('/api/account/me',{},alice.phone.token)).host,null,'pending does not consume computer quota');
  await f.approve(bob.user);await f.call('/api/account/me',{},bob.phone.token);
  assert.equal((await f.post('/api/pair/status',pair,bob.phone.token)).status,403);
  await f.restartRelay();
  assert.equal((await f.call('/api/pair/status',pair,alice.phone.token)).state,'pending');
  await f.call('/api/pair/decision',{hostId:h.hostId,fingerprint:digest(pair.mobileToken).slice(0,12),accept:true},h.desktopToken);
  assert.equal((await f.call('/api/account/me',{},alice.phone.token)).host.id,h.hostId);
  assert.equal((await f.call('/api/pair/status',pair,alice.phone.token)).state,'approved');
  assert.equal((await f.post('/api/pair/status',pair)).status,401);
  assert.equal((await f.post('/api/pair/status',pair,bob.phone.token)).status,403);
  const second=f.host();await f.call('/api/desktop/prepare',second);
  assert.equal((await f.post('/api/pair',{...pair,hostId:second.hostId,pairCode:second.pairCode},alice.phone.token)).status,409);
  const db=new DatabaseSync(f.dbPath);assert.equal(db.prepare('SELECT user_id FROM account_hosts WHERE host_id=?').get(h.hostId).user_id,alice.user.id);assert.equal(db.prepare('SELECT count(*) n FROM mobile_claim_hosts WHERE host_id=?').get(h.hostId).n,0);db.close();
  await f.call('/api/admin/users/decision',{userId:alice.user.id,action:'disable'},f.root.token);
  assert.equal((await f.post('/api/pair/status',pair,alice.phone.token)).status,403);
});

test('rejecting a phone leaves the computer unowned; revocation and quota races cannot bypass final approval',async t=>{
  const f=await setup(t),alice=await f.register('revokedclaim');await f.approve(alice.user);await f.call('/api/account/me',{},alice.phone.token);
  const h=f.host();await f.call('/api/desktop/prepare',h);const pair={hostId:h.hostId,pairCode:h.pairCode,mobileToken:secret()};
  const decision={hostId:h.hostId,fingerprint:digest(pair.mobileToken).slice(0,12),accept:true};
  await f.call('/api/pair',pair,alice.phone.token);
  await f.call('/api/pair/decision',{...decision,accept:false},h.desktopToken);
  assert.equal((await f.call('/api/account/me',{},alice.phone.token)).host,null);
  await f.call('/api/pair',pair,alice.phone.token);await f.call('/api/account/logout',{},alice.phone.token);
  assert.equal((await f.post('/api/pair/decision',decision,h.desktopToken)).status,403);
  const fresh=await f.call('/api/account/login',{username:'revokedclaim',password:pass,client:'android',deviceId:alice.deviceId});
  await f.call('/api/pair',pair,fresh.token);
  const other=f.host();await f.call('/api/account/hosts/enroll',other,(await f.desktop('revokedclaim')).token);
  assert.equal((await f.post('/api/pair/decision',decision,h.desktopToken)).status,409);
  const db=new DatabaseSync(f.dbPath);assert.equal(db.prepare('SELECT mobile_hash FROM hosts WHERE id=?').get(h.hostId).mobile_hash,null);assert.equal(db.prepare('SELECT count(*) n FROM account_hosts WHERE host_id=?').get(h.hostId).n,0);db.close();
});

test('anonymous computer preparation persists identity after response loss without storing an account',async t=>{
  const f=await setup(t),paths=f.paths('prepare-recovery');let lost=true;
  const request=async(...args)=>{const result=await relayRequest(...args);if(lost&&args[1]==='/api/desktop/prepare'){lost=false;throw Error('lost prepare response')}return result};
  await assert.rejects(new Enrollment({paths,defaults:f.defaults,request}).prepare(),/lost prepare/);
  const before=readJson(paths.enrollment).config;
  await new Enrollment({paths,defaults:f.defaults}).prepare();
  const after=readJson(paths.config);assert.equal(after.hostId,before.hostId);assert.equal(after.key,before.key);assert.equal(after.mobileClaim,true);assert(!existsSync(paths.account));
  await new Enrollment({paths,defaults:f.defaults}).prepare();
  const db=new DatabaseSync(f.dbPath);assert.equal(db.prepare('SELECT count(*) n FROM hosts').get().n,1);assert.equal(db.prepare('SELECT count(*) n FROM account_hosts').get().n,0);db.close();
});

test('removed computers reconnect with fresh credentials and can be approved under a different phone account',async t=>{
  const f=await setup(t),alice=await f.register('rebinduser');await f.approve(alice.user);await f.call('/api/account/me',{},alice.phone.token);
  const paths=f.paths('rebind-computer');await new Enrollment({paths,defaults:f.defaults}).prepare({name:'Transfer PC'});
  const old=readJson(paths.config),oldPhone=secret();
  await f.call('/api/pair',{hostId:old.hostId,pairCode:old.pairCode,mobileToken:oldPhone},alice.phone.token);
  await f.call('/api/pair/decision',{hostId:old.hostId,fingerprint:digest(oldPhone).slice(0,12),accept:true},old.desktopToken);
  class Adapter extends EventEmitter {
    async connect(){this.ready=true}
    diagnostics(){return{capabilities:Object.fromEntries(['threads.list','projects.list','thread.read','message.send','thread.create','models.list'].map(key=>[key,true]))}}
    close(){this.ready=false}
  }
  const runtime=new ConnectorRuntime({createAdapter:()=>new Adapter()});
  const app=await startConnector({paths,defaults:f.defaults,port:0,runtime,installation:{binary:()=>null,state:()=>({detected:true})}});t.after(()=>app.close());
  const api=async(path,body)=>{
    const res=await fetch(`http://127.0.0.1:${app.server.address().port}${path}`,{method:body?'POST':'GET',headers:{Authorization:`Bearer ${app.token}`,'Content-Type':'application/json'},body:body?JSON.stringify(body):undefined});
    const json=await res.json();assert.equal(res.status,200,json.error);return json;
  };
  const until=async predicate=>{for(let i=0;i<200;i++){const state=await api('/api/state');if(predicate(state))return state;await delay(20)}assert.fail('Connector state did not settle')};
  await api('/api/connect',{});await until(state=>state.connected);const oldPort=runtime.port(old);
  await f.call('/api/admin/devices/remove',{userId:alice.user.id,device:'computer',hostId:old.hostId},f.root.token);
  await api('/api/mode',{mode:'cloud'});
  const fresh=readJson(paths.config);
  for(const field of ['hostId','desktopToken','pairCode','key','managerToken'])assert.notEqual(fresh[field],old[field],field+' must rotate');
  assert.equal(fresh.name,'Transfer PC');assert.equal(fresh.mobileClaim,true);assert(!existsSync(paths.account));
  assert.equal((await api('/api/state')).rebindRequired,true);
  await assert.rejects(fetch(`http://127.0.0.1:${oldPort}/api/status`),/fetch failed/);
  await api('/api/connect',{});await until(state=>state.connected);
  const qr=await api('/api/pairing'),pairing=JSON.parse(Buffer.from(new URL(qr.link).searchParams.get('data'),'base64url'));
  assert.equal(pairing.hostId,fresh.hostId);assert.equal(pairing.key,fresh.key);assert.equal(pairing.claimFromMobile,true);
  await f.call('/api/pair',{hostId:fresh.hostId,pairCode:fresh.pairCode,mobileToken:secret()},f.root.token);
  const pending=await until(state=>!!state.pairRequest);
  const db=new DatabaseSync(f.dbPath);t.after(()=>db.close());
  assert.equal(db.prepare('SELECT user_id FROM account_hosts WHERE host_id=?').get(fresh.hostId),undefined,'scan alone cannot change ownership');
  await api('/api/pair/decision',{accept:true,fingerprint:pending.pairRequest.fingerprint});
  assert.equal((await f.call('/api/account/me',{},alice.phone.token)).hosts.length,0);
  assert((await f.call('/api/account/me',{},f.root.token)).hosts.some(host=>host.id===fresh.hostId));
  assert.equal((await f.post('/api/hosts/status',{hostId:old.hostId},old.desktopToken)).status,401);
  assert.equal(db.prepare('SELECT mobile_hash FROM hosts WHERE id=?').get(old.hostId).mobile_hash,null);
  await new Enrollment({paths,defaults:f.defaults}).prepare();assert.equal(readJson(paths.config).hostId,fresh.hostId);
});

test('legacy account computers retain a staged replacement across response loss and restart',async t=>{
  const f=await setup(t),alice=await f.register('legacyrebind');await f.approve(alice.user);
  const session=await f.desktop('legacyrebind'),paths=f.paths('legacy-rebind');
  await new Enrollment({paths,defaults:f.defaults}).registerAccount({name:'Legacy PC',token:session.token,user:(await f.call('/api/account/me',{},session.token)).user});
  const oldText=readFileSync(paths.config,'utf8'),old=readJson(paths.config);
  await f.call('/api/admin/devices/remove',{userId:alice.user.id,device:'computer',hostId:old.hostId},f.root.token);
  let lost=true;
  const request=async(...args)=>{const result=await relayRequest(...args);if(lost&&args[1]==='/api/desktop/prepare'){lost=false;throw Error('lost replacement response')}return result};
  await assert.rejects(new Enrollment({paths,defaults:f.defaults,request}).prepare(),/lost replacement/);
  assert.equal(readFileSync(paths.config,'utf8'),oldText,'no unverified replacement may overwrite the local identity');
  const staged=readJson(paths.enrollment);assert.equal(staged.replacesHostId,old.hostId);
  assert.equal((await new Enrollment({paths,defaults:f.defaults}).prepare()).rebindRequired,true);
  const fresh=readJson(paths.config);assert.equal(fresh.hostId,staged.config.hostId);assert.equal(fresh.key,staged.config.key);assert.equal(fresh.mobileClaim,true);
  const db=new DatabaseSync(f.dbPath);assert.equal(db.prepare('SELECT count(*) n FROM hosts').get().n,2);db.close();
});

test('account denials and uncertain network failures never reset a healthy computer identity',async t=>{
  const f=await setup(t),alice=await f.register('deniedrebind');await f.approve(alice.user);await f.call('/api/account/me',{},alice.phone.token);
  const paths=f.paths('denied-rebind');await new Enrollment({paths,defaults:f.defaults}).prepare();const config=readJson(paths.config),mobileToken=secret();
  await f.call('/api/pair',{hostId:config.hostId,pairCode:config.pairCode,mobileToken},alice.phone.token);
  await f.call('/api/pair/decision',{hostId:config.hostId,fingerprint:digest(mobileToken).slice(0,12),accept:true},config.desktopToken);
  const original=()=>[readFileSync(paths.config,'utf8'),readFileSync(paths.enrollment,'utf8')],before=original();
  await f.call('/api/admin/users/decision',{userId:alice.user.id,action:'disable'},f.root.token);
  await assert.rejects(new Enrollment({paths,defaults:f.defaults}).prepare(),error=>error.statusCode===403);
  assert.deepEqual(original(),before);
  for(const error of [Error('network timeout'),Object.assign(Error('server unavailable'),{statusCode:503})]){
    await assert.rejects(new Enrollment({paths,defaults:f.defaults,request:async()=>{throw error}}).prepare(),e=>e===error);
    assert.deepEqual(original(),before);
  }
});

test('multiple computers preserve ownership, enforce configurable quotas and revoke the selected computer',async t=>{
  const f=await setup(t),alice=await f.register('multicomputer'),bob=await f.register('outside');
  assert.equal(alice.user.maxComputers,5);await f.approve(alice.user);await f.approve(bob.user);await f.call('/api/account/me',{},alice.phone.token);
  assert.equal((await f.post('/api/admin/users/computers',{userId:alice.user.id,limit:3},alice.phone.token)).status,403);
  await f.call('/api/admin/users/computers',{userId:alice.user.id,limit:3},f.root.token);
  const computers=[f.host(),f.host(),f.host()];
  for(const [i,h]of computers.entries()){
    h.name='Computer '+i;await f.call('/api/desktop/prepare',h);const pair={hostId:h.hostId,pairCode:h.pairCode,mobileToken:secret()};
    await f.call('/api/pair',pair,alice.phone.token);await f.call('/api/pair/decision',{hostId:h.hostId,fingerprint:digest(pair.mobileToken).slice(0,12),accept:true},h.desktopToken);
    assert.equal((await f.call('/api/pair/status',pair,alice.phone.token)).state,'approved');
    assert.equal((await f.post('/api/pair/status',pair,bob.phone.token)).status,403);
  }
  const listed=(await f.call('/api/account/me',{},alice.phone.token)).hosts;assert.deepEqual(new Set(listed.map(h=>h.id)),new Set(computers.map(h=>h.hostId)));
  const fourth=f.host();await f.call('/api/desktop/prepare',fourth);
  assert.equal((await f.post('/api/pair',{hostId:fourth.hostId,pairCode:fourth.pairCode,mobileToken:secret()},alice.phone.token)).status,409);
  assert.equal((await f.post('/api/admin/users/computers',{userId:alice.user.id,limit:2},f.root.token)).status,409);
  await f.restartRelay();assert.equal((await f.call('/api/account/me',{},alice.phone.token)).hosts.length,3);
  await f.call('/api/admin/devices/remove',{userId:alice.user.id,device:'computer',hostId:computers[1].hostId},f.root.token);
  assert.equal((await f.call('/api/account/me',{},alice.phone.token)).hosts.length,2);
  assert.equal((await f.post('/api/hosts/status',{hostId:computers[1].hostId},computers[1].desktopToken)).status,401);
  assert.equal((await f.call('/api/hosts/status',{hostId:computers[0].hostId},computers[0].desktopToken)).registered,true);
  const db=new DatabaseSync(f.dbPath);assert.equal(db.prepare('SELECT count(*) n FROM account_hosts WHERE user_id=?').get(alice.user.id).n,2);db.close();
});

test('admins remove only the selected computer including their own without disrupting other routes',async t=>{
  const f=await setup(t),alice=await f.register('selective');await f.approve(alice.user);await f.call('/api/account/me',{},alice.phone.token);
  const desktop=await f.desktop('owner'),hosts=[f.host(),f.host()];
  for(const h of hosts)await f.call('/api/account/hosts/enroll',h,desktop.token);
  const sockets=[];
  for(const h of hosts){const ws=new WebSocket(f.defaults.relay.replace('https:','wss:')+'/relay',{ca:f.defaults.caCert,headers:{Authorization:`Bearer ${h.desktopToken}`,'X-Pocket-Host':h.hostId,'X-Pocket-Role':'desktop'}});f.sockets.push(ws);await once(ws,'open');sockets.push(ws)}
  const body={userId:f.root.user.id,device:'computer',hostId:hosts[0].hostId};
  assert.equal((await f.post('/api/admin/devices/remove',body,alice.phone.token)).status,403);
  assert.equal((await f.post('/api/admin/devices/remove',{...body,userId:alice.user.id},f.root.token)).status,404);
  assert.equal((await f.post('/api/admin/devices/remove',{userId:f.root.user.id,device:'computer'},f.root.token)).status,400);
  assert.equal((await f.post('/api/admin/devices/remove',{userId:f.root.user.id,device:'phone'},f.root.token)).status,403);
  const close=once(sockets[0],'close');await f.call('/api/admin/devices/remove',body,f.root.token);assert.equal((await close)[0],4003);
  await delay(150);assert.equal(sockets[1].readyState,WebSocket.OPEN);
  const pong=once(sockets[1],'pong');sockets[1].ping();await pong;
  assert.deepEqual((await f.call('/api/account/me',{},f.root.token)).hosts.map(h=>h.id),[hosts[1].hostId]);
  assert.equal((await f.post('/api/hosts/status',{hostId:hosts[0].hostId},hosts[0].desktopToken)).status,401);
  assert.equal((await f.call('/api/hosts/status',{hostId:hosts[1].hostId},hosts[1].desktopToken)).registered,true);
  assert.equal((await f.post('/api/admin/devices/remove',body,f.root.token)).status,404);
  const event=(await f.call('/api/admin/events',{},f.root.token)).events.find(e=>e.type==='device.removed');
  assert.deepEqual(event.details.hostIds,[hosts[0].hostId]);
});

test('account deletion requires an administrator and exact account confirmation, and protects the administrator',async t=>{
  const f=await setup(t),alice=await f.register('deleteguard');
  const body={userId:alice.user.id,confirmUsername:'deleteguard'};
  assert.equal((await f.post('/api/admin/users/delete',body)).status,401);
  assert.equal((await f.post('/api/admin/users/delete',body,alice.phone.token)).status,403);
  assert.equal((await f.post('/api/admin/users/delete',{},f.root.token)).status,400);
  assert.equal((await f.post('/api/admin/users/delete',{...body,userId:'missing'},f.root.token)).status,404);
  assert.equal((await f.post('/api/admin/users/delete',{...body,confirmUsername:'other'},f.root.token)).status,400);
  assert.equal((await f.post('/api/admin/users/delete',{userId:f.root.user.id,confirmUsername:'owner'},f.root.token)).status,403);
  assert((await f.call('/api/admin/users',{},f.root.token)).users.some(user=>user.id===alice.user.id));
  await f.call('/api/admin/users/delete',body,f.root.token);
  assert(!(await f.call('/api/admin/users',{},f.root.token)).users.some(user=>user.id===alice.user.id));
  assert.equal((await f.post('/api/admin/users/delete',body,f.root.token)).status,404);
  assert.equal((await f.call('/api/account/me',{},f.root.token)).user.role,'admin');
});

test('deleting an account atomically removes credentials, closes its routes, clears pending claims and never restores legacy access',async t=>{
  const f=await setup(t),alice=await f.register('deleteduser'),bob=await f.register('keptuser');
  await f.approve(alice.user);await f.approve(bob.user);
  await f.call('/api/admin/users/computers',{userId:alice.user.id,limit:3},f.root.token);
  await f.call('/api/account/me',{},alice.phone.token);await f.call('/api/account/me',{},bob.phone.token);
  const desktop=await f.desktop('deleteduser'),computers=[f.host(),f.host()],other=f.host();
  for(const computer of computers)await f.call('/api/account/hosts/enroll',computer,desktop.token);
  await f.call('/api/account/hosts/enroll',other,(await f.desktop('keptuser')).token);
  const mobile=secret();await f.call('/api/pair',{hostId:computers[0].hostId,pairCode:computers[0].pairCode,mobileToken:mobile},alice.phone.token);
  await f.call('/api/pair/decision',{hostId:computers[0].hostId,fingerprint:digest(mobile).slice(0,12),accept:true},computers[0].desktopToken);
  const anonymous=f.host(),pending=secret();await f.call('/api/desktop/prepare',anonymous);
  await f.call('/api/pair',{hostId:anonymous.hostId,pairCode:anonymous.pairCode,mobileToken:pending},alice.phone.token);
  await f.call('/api/account/security/report',{signals:['signature_mismatch'],certificate:'a'.repeat(64),version:'deletion-test'},alice.phone.token);
  const connect=async(host,role,token,session)=>{
    const ws=new WebSocket(f.defaults.relay.replace('https:','wss:')+'/relay',{ca:f.defaults.caCert,headers:{Authorization:`Bearer ${token}`,'X-Pocket-Host':host.hostId,'X-Pocket-Role':role,...(session?{'X-Pocket-Session':session}:{})}});
    f.sockets.push(ws);await once(ws,'open');return ws;
  };
  const sockets=[await connect(computers[0],'desktop',computers[0].desktopToken),await connect(computers[0],'mobile',mobile,alice.phone.token),await connect(computers[1],'desktop',computers[1].desktopToken)];
  const kept=await connect(other,'desktop',other.desktopToken);
  const db=new DatabaseSync(f.dbPath);t.after(()=>db.close());
  db.prepare('INSERT INTO account_legacy_mobile VALUES(?,?)').run(computers[0].hostId,digest(mobile));
  const closed=sockets.map(ws=>once(ws,'close'));
  await f.call('/api/admin/users/delete',{userId:alice.user.id,confirmUsername:'deleteduser'},f.root.token);
  for(const close of closed)assert.equal((await close)[0],4003);
  assert.equal(kept.readyState,WebSocket.OPEN);const pong=once(kept,'pong');kept.ping();await pong;
  for(const token of [alice.phone.token,desktop.token])assert.equal((await f.post('/api/account/me',{},token)).status,401);
  assert.equal((await f.post('/api/account/login',{username:'deleteduser',password:pass,client:'desktop',deviceId:secret()})).status,401);
  assert.equal(db.prepare('SELECT * FROM accounts WHERE id=?').get(alice.user.id),undefined);
  for(const table of ['account_sessions','account_phones','account_security_dedup'])assert.equal(db.prepare(`SELECT count(*) n FROM ${table} WHERE user_id=?`).get(alice.user.id).n,0);
  for(const computer of computers){
    const host=db.prepare('SELECT * FROM hosts WHERE id=?').get(computer.hostId);
    assert.notEqual(host.desktop_hash,digest(computer.desktopToken));
    for(const key of ['mobile_hash','mobile_name','pending_hash','pending_name','pair_hash','pair_expires'])assert.equal(host[key],null);
    assert(db.prepare('SELECT user_id FROM account_hosts WHERE host_id=?').get(computer.hostId).user_id.startsWith('revoked:'));
    assert.equal((await f.post('/api/hosts/status',{hostId:computer.hostId},computer.desktopToken)).status,401);
  }
  assert.equal(db.prepare('SELECT count(*) n FROM account_legacy_mobile').get().n,0);
  const claim=db.prepare('SELECT * FROM mobile_claim_hosts WHERE host_id=?').get(anonymous.hostId);
  assert.equal(claim.pending_user_id,null);assert.equal(claim.pending_session_hash,null);
  assert.equal(db.prepare('SELECT pending_hash FROM hosts WHERE id=?').get(anonymous.hostId).pending_hash,null);
  assert.equal((await f.post('/api/pair/decision',{hostId:anonymous.hostId,fingerprint:digest(pending).slice(0,12),accept:true},anonymous.desktopToken)).status,409);
  const events=await f.call('/api/admin/events',{},f.root.token),event=events.events.find(e=>e.type==='account.deleted');
  assert.equal(event.userId,alice.user.id);assert.equal(event.details.username,'deleteduser');assert.equal(event.details.computers,2);assert.equal(events.alerts,0);
  await f.restartRelay();
  assert.equal((await f.post('/api/account/me',{},alice.phone.token)).status,401);
  const recreated=await f.register('deleteduser');assert.notEqual(recreated.user.id,alice.user.id);assert.equal(recreated.user.accessState,'pending');
  assert.deepEqual((await f.call('/api/account/me',{},recreated.phone.token)).hosts,[]);
  assert.equal((await f.call('/api/account/me',{},bob.phone.token)).hosts[0].id,other.hostId);
});

test('a failed account deletion rolls back every credential change and keeps connections alive',async t=>{
  const f=await setup(t),alice=await f.register('rollbackdelete');await f.approve(alice.user);
  const desktop=await f.desktop('rollbackdelete'),computer=f.host();await f.call('/api/account/hosts/enroll',computer,desktop.token);
  const ws=new WebSocket(f.defaults.relay.replace('https:','wss:')+'/relay',{ca:f.defaults.caCert,headers:{Authorization:`Bearer ${computer.desktopToken}`,'X-Pocket-Host':computer.hostId,'X-Pocket-Role':'desktop'}});
  f.sockets.push(ws);await once(ws,'open');
  const db=new DatabaseSync(f.dbPath);t.after(()=>db.close());
  db.exec("CREATE TRIGGER reject_deletion BEFORE DELETE ON accounts BEGIN SELECT RAISE(ABORT,'simulated write failure'); END");
  const body={userId:alice.user.id,confirmUsername:'rollbackdelete'};
  assert.equal((await f.post('/api/admin/users/delete',body,f.root.token)).status,500);
  assert.equal((await f.call('/api/account/me',{},alice.phone.token)).user.id,alice.user.id);
  assert.equal((await f.call('/api/hosts/status',{hostId:computer.hostId},computer.desktopToken)).registered,true);
  assert.equal(db.prepare('SELECT user_id FROM account_hosts WHERE host_id=?').get(computer.hostId).user_id,alice.user.id);
  assert.equal(ws.readyState,WebSocket.OPEN);
  assert(!(await f.call('/api/admin/events',{},f.root.token)).events.some(e=>e.type==='account.deleted'));
  db.exec('DROP TRIGGER reject_deletion');await f.call('/api/admin/users/delete',body,f.root.token);
});

test('phone admin extends the original deadline exactly once, preserves pairing and resumes expired users', async t => {
  const f = await setup(t), a = await f.register('extenduser'), day = 86400_000;
  const approved = await f.approve(a.user);
  const me = async () => f.call('/api/account/me', {}, a.phone.token);
  const before = (await me()).user;
  const payload = {userId:before.id, expectedExpiresAt:before.expiresAt, days:30};
  const path = '/api/admin/users/extend';
  const post = (body, token=f.root.token) => f.post(path,body,token);
  const desktop = await f.desktop('owner');
  assert.equal((await post(payload,desktop.token)).status,403);
  assert.equal((await post(payload,a.phone.token)).status,403);
  assert.equal((await post({...payload,userId:f.root.user.id})).status,403);
  for (const days of [0,-1,1.5,'30',3651,null,undefined]) assert.equal((await post({...payload,days})).status,400);
  for (const expectedExpiresAt of [null,undefined,1.5,'1']) assert.equal((await post({...payload,expectedExpiresAt})).status,400);
  assert.equal((await me()).user.expiresAt,approved.user.expiresAt);
  const host=f.host();
  await f.call('/api/account/hosts/enroll',host,(await f.desktop('extenduser')).token);
  f.advance(day*5);
  const results=await Promise.all([post(payload),post(payload)]);
  assert.deepEqual(results.map(r=>r.status).sort(),[200,409]);
  const after=(await me()).user;
  assert.equal(after.expiresAt,before.expiresAt+day*30);
  assert.equal(after.maxComputers,before.maxComputers);
  assert.equal((await me()).host.id,host.hostId);
  const list=await f.call('/api/admin/users',{},f.root.token);
  assert.equal(list.users.find(u=>u.id===before.id).phoneBound,true);
  const events=(await f.call('/api/admin/events',{},f.root.token)).events.filter(e=>e.type==='account.extend');
  assert.equal(events.length,1);
  assert.equal(events[0].details.previousExpiresAt,before.expiresAt);
  assert.equal(events[0].details.expiresAt,after.expiresAt);
  await f.restartRelay();
  assert.equal((await me()).user.expiresAt,after.expiresAt);
  const b=await f.register('expireduser');
  const short=await f.call('/api/admin/users/decision',{userId:b.user.id,action:'approve',days:1},f.root.token);
  f.advance(3*day);
  const expired=(await f.call('/api/account/me',{},b.phone.token)).user;
  assert.equal(expired.accessState,'expired');
  const renewed=await f.call(path,{userId:b.user.id,expectedExpiresAt:short.user.expiresAt,days:7},f.root.token);
  assert.equal(renewed.user.expiresAt,expired.expiresAt+day*9);
  assert.equal((await f.call('/api/account/me',{},b.phone.token)).user.accessState,'active');
  await f.call('/api/admin/users/decision',{userId:before.id,action:'disable'},f.root.token);
  assert.equal((await post({...payload,expectedExpiresAt:after.expiresAt})).status,409);
  assert.equal((await me()).user.accessState,'disabled');
  const pending=await f.register('pendinguser');
  assert.equal((await post({...payload,userId:pending.user.id})).status,409);
  await f.call('/api/admin/users/decision',{userId:pending.user.id,action:'reject'},f.root.token);
  assert.equal((await post({...payload,userId:pending.user.id})).status,409);
});
