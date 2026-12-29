import test from 'node:test';
import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import { fixture } from './support/connector-fixture.mjs';
import { secret } from '../src/protocol.mjs';

const password = 'Isolated-recovery-test-password';
async function setup(t) {
  const f = await fixture(); t.after(() => f.close());
  await f.call('/api/admin/bootstrap', { username:'owner', password, displayName:'恢复测试管理员' }, f.admin);
  const root = await f.call('/api/account/login', { username:'owner', password, client:'desktop', deviceId:secret() });
  const create = async name => (await f.call('/api/admin/users/create', { username:name, password, displayName:'恢复测试用户', days:7 }, root.token)).user;
  const login = (name, client='android', extra={}) => f.call('/api/account/login', { username:name, password, client, deviceId:secret(), ...extra });
  const remove = user => f.call('/api/admin/users/delete', { userId:user.id, confirmUsername:user.username }, root.token);
  const deleted = () => f.call('/api/admin/users/deleted', {}, root.token);
  const restore = (id, extra={}) => f.call('/api/admin/users/restore', { recoveryId:id, ...extra }, root.token);
  return Object.assign(f, { root, create, login, remove, deleted, restore });
}

test('deletion and restoration preserve account data across restarts without restoring devices or old sessions', async t => {
  const f=await setup(t), user=await f.create('recoverable');
  await f.call('/api/admin/users/computers', { userId:user.id, limit:3 }, f.root.token);
  const phone=await f.login(user.username), desktop=await f.login(user.username,'desktop');
  const host={hostId:secret().slice(0,32),desktopToken:secret(),pairCode:secret(),name:'被解绑的测试电脑'};
  await f.call('/api/account/hosts/enroll',host,desktop.token);
  const before=(await f.call('/api/account/me',{},desktop.token)).user;
  assert.equal((await f.remove(user)).recoverable,true);
  assert(!(await f.call('/api/admin/users',{},f.root.token)).users.some(row=>row.id===user.id));
  let list=await f.deleted();assert.equal(list.total,1);
  const record=list.users[0];assert.equal(record.recoveryMode,'complete');assert.equal(record.userId,user.id);
  assert(!/password|snapshot|device_hash|token_hash/.test(JSON.stringify(list)));
  await f.restartRelay();list=await f.deleted();assert.equal(list.users[0].id,record.id);
  await f.restore(record.id);await f.restartRelay();
  assert.equal((await f.deleted()).total,0);
  const current=(await f.call('/api/admin/users',{},f.root.token)).users.find(row=>row.id===user.id);
  for(const key of ['id','username','displayName','status','expiresAt','createdAt','maxComputers'])assert.equal(current[key],before[key]);
  assert.equal(current.phoneBound,false);assert.deepEqual(current.computers,[]);
  for(const token of [phone.token,desktop.token])await assert.rejects(f.call('/api/account/me',{},token),e=>e.statusCode===401);
  await assert.rejects(f.call('/api/hosts/status',{hostId:host.hostId},host.desktopToken),e=>e.statusCode===401);
  const fresh=await f.login(user.username);assert.equal(fresh.user.id,user.id);
  assert.deepEqual((await f.call('/api/account/me',{},fresh.token)).hosts,[]);
  await f.remove(user);assert.equal((await f.deleted()).total,1);
  await assert.rejects(f.restore(record.id),e=>e.statusCode===404);
  const latest=(await f.deleted()).users[0];assert.notEqual(latest.id,record.id);
  await f.restore(latest.id);assert.equal((await f.deleted()).total,0);
});

test('historical deletion records require an explicitly chosen new password and duration', async t => {
  const f=await setup(t),user=await f.create('historical');await f.remove(user);
  const db=new DatabaseSync(f.dbPath);t.after(()=>db.close());
  db.prepare('DELETE FROM account_recycle WHERE user_id=?').run(user.id);
  await f.restartRelay();
  const record=(await f.deleted()).users[0];assert.equal(record.recoveryMode,'history');
  await assert.rejects(f.restore(record.id),e=>e.statusCode===400);
  await assert.rejects(f.restore(record.id,{password:'New-recovery-password-456'}),e=>e.statusCode===400);
  const newPassword='New-recovery-password-456';
  const restored=await f.restore(record.id,{password:newPassword,days:14});
  assert.equal(restored.user.id,user.id);assert.equal(restored.user.displayName,user.displayName);
  assert.equal(restored.user.maxComputers,5);assert.equal(restored.user.accessState,'active');
  assert.equal(restored.user.expiresAt-restored.user.updatedAt,14*86400_000);
  await f.restartRelay();assert.equal((await f.deleted()).total,0);
  await assert.rejects(f.login(user.username),e=>e.statusCode===401);
  assert.equal((await f.login(user.username,'android',{password:newPassword})).user.id,user.id);
});

test('recovery requires an active administrator and never replaces a reused username', async t => {
  const f=await setup(t), user=await f.create('reused'), visitor=await f.create('visitor');
  const visitorSession=await f.login(visitor.username);await f.remove(user);
  const record=(await f.deleted()).users[0];
  for(const token of [undefined,visitorSession.token])for(const path of ['/api/admin/users/deleted','/api/admin/users/restore'])
    await assert.rejects(f.call(path,{recoveryId:record.id},token),e=>e.statusCode===(token?403:401));
  const newer=await f.create(user.username);assert.notEqual(newer.id,user.id);
  assert.equal((await f.deleted()).users[0].usernameInUse,true);
  await assert.rejects(f.restore(record.id),e=>e.statusCode===409);
  assert((await f.call('/api/admin/users',{},f.root.token)).users.some(row=>row.id===newer.id));
  for(const body of [{offset:-1},{limit:501},{limit:'50'}])await assert.rejects(f.call('/api/admin/users/deleted',body,f.root.token),e=>e.statusCode===400);
});

test('deleted account pagination includes older history beyond five hundred records and excludes restored entries',async t=>{
  const f=await setup(t),db=new DatabaseSync(f.dbPath);t.after(()=>db.close());
  const insert=db.prepare("INSERT INTO account_events(id,user_id,actor_id,type,severity,summary,details,created_at) VALUES(?,?,?,'account.deleted','info','隔离测试历史删除',?,?)");
  db.exec('BEGIN');
  for(let n=0;n<503;n++)insert.run('deletion-'+n,'historical-'+n,f.root.user.id,JSON.stringify({username:'history_'+n,displayName:'历史用户 '+n}),Date.now()-n);
  db.exec('COMMIT');
  const rows=[];let offset=0;
  do{const page=await f.call('/api/admin/users/deleted',{offset,limit:100},f.root.token);assert.equal(page.total,503);rows.push(...page.users);offset=page.nextOffset;}while(offset!==null);
  assert.equal(rows.length,503);assert.equal(new Set(rows.map(row=>row.id)).size,503);assert.equal(rows.at(-1).username,'history_502');
  await f.restore(rows.at(-1).id,{password:'History-page-recovery-password',days:7});
  const tail=await f.call('/api/admin/users/deleted',{offset:500,limit:100},f.root.token);assert.equal(tail.total,502);assert.equal(tail.users.length,2);assert.equal(tail.nextOffset,null);assert(!tail.users.some(row=>row.username==='history_502'));
});

test('account snapshots and restoration roll back as a unit when a database write fails', async t => {
  const f=await setup(t),user=await f.create('rollback'),phone=await f.login(user.username);
  const db=new DatabaseSync(f.dbPath);t.after(()=>db.close());
  db.exec("CREATE TRIGGER reject_recycle BEFORE INSERT ON account_recycle BEGIN SELECT RAISE(ABORT,'isolated snapshot failure'); END");
  await assert.rejects(f.remove(user));
  assert.equal((await f.call('/api/account/me',{},phone.token)).user.id,user.id);
  assert.equal((await f.deleted()).total,0);
  db.exec('DROP TRIGGER reject_recycle');await f.remove(user);
  const record=(await f.deleted()).users[0];
  db.exec("CREATE TRIGGER reject_restore BEFORE INSERT ON account_events WHEN NEW.type='account.restored' BEGIN SELECT RAISE(ABORT,'isolated restore failure'); END");
  await assert.rejects(f.restore(record.id));
  assert.equal(db.prepare('SELECT id FROM accounts WHERE id=?').get(user.id),undefined);
  assert.equal((await f.deleted()).total,1);
  db.exec('DROP TRIGGER reject_restore');await f.restore(record.id);assert.equal((await f.deleted()).total,0);
});

test('restoration preserves disabled and expired access instead of silently granting a new term', async t => {
  const f=await setup(t),disabled=await f.create('disabled'),expired=await f.create('expired');
  await f.call('/api/admin/users/decision',{userId:disabled.id,action:'disable'},f.root.token);
  f.advance(8*86400_000);
  for(const user of [disabled,expired]){await f.remove(user);const record=(await f.deleted()).users.find(row=>row.userId===user.id);await f.restore(record.id);}
  const list=(await f.call('/api/admin/users',{},f.root.token)).users;
  assert.equal(list.find(row=>row.id===disabled.id).accessState,'disabled');
  assert.equal(list.find(row=>row.id===expired.id).accessState,'expired');
});

test('an empty phone model remains visibly bound until the administrator removes it', async t => {
  const f=await setup(t),user=await f.create('unnamedphone');
  const phone=await f.login(user.username,'android',{deviceName:''});
  let row=(await f.call('/api/admin/users',{},f.root.token)).users.find(row=>row.id===user.id);
  assert.equal(row.phoneBound,true);
  await assert.rejects(f.login(user.username),e=>e.statusCode===409);
  await f.call('/api/admin/devices/remove',{userId:user.id,device:'phone'},f.root.token);
  row=(await f.call('/api/admin/users',{},f.root.token)).users.find(row=>row.id===user.id);assert.equal(row.phoneBound,false);
  await assert.rejects(f.call('/api/account/me',{},phone.token),e=>e.statusCode===401);
  assert.equal((await f.login(user.username)).user.id,user.id);
});
