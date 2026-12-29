import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { DatabaseSync } from 'node:sqlite';
import WebSocket from 'ws';
import { fixture } from './support/connector-fixture.mjs';
import { secret, digest } from '../src/protocol.mjs';
import { Enrollment, writePrivate } from '../src/connector-core.mjs';
import { startConnector } from '../src/connector-server.mjs';

async function setup(t) {
  const f=await fixture();t.after(()=>f.close());const password='Isolated-device-binding-password';
  await f.call('/api/admin/bootstrap',{username:'owner',password,displayName:'本机管理测试管理员'},f.admin);
  const root=await f.call('/api/account/login',{username:'owner',password,client:'desktop',deviceId:secret()});
  const user=(await f.call('/api/admin/users/create',{username:'deviceuser',password,displayName:'当前电脑测试用户',days:30},root.token)).user;
  const session=await f.call('/api/account/login',{username:user.username,password,client:'desktop',deviceId:secret()});
  const hosts=Array.from({length:2},(_,n)=>({hostId:secret().slice(0,32),desktopToken:secret(),pairCode:secret(),name:'测试电脑 '+n}));
  for(const host of hosts)await f.call('/api/account/hosts/enroll',host,session.token);
  return Object.assign(f,{root,user,session,hosts});
}

test('this computer can inspect and remove its real account binding without a desktop account login',async t=>{
  const f=await setup(t),[host,other]=f.hosts;
  const body={hostId:host.hostId};
  const listed=await f.call('/api/hosts/accounts',body,host.desktopToken);
  assert.equal(listed.accounts[0].id,f.user.id);assert.equal(listed.accounts[0].username,'deviceuser');
  assert(!/password|device_hash|token_hash|reason/.test(JSON.stringify(listed)));
  for(const token of [undefined,secret(),other.desktopToken,f.session.token])
    await assert.rejects(f.call('/api/hosts/accounts',body,token),e=>e.statusCode===401);
  await assert.rejects(f.call('/api/hosts/accounts/remove',{...body,userId:f.root.user.id},host.desktopToken),e=>e.statusCode===409);
  const ws=new WebSocket(f.defaults.relay.replace('https:','wss:')+'/relay',{ca:f.defaults.caCert,headers:{Authorization:'Bearer '+host.desktopToken,'X-Pocket-Host':host.hostId,'X-Pocket-Role':'desktop'}});
  f.sockets.push(ws);await once(ws,'open');const closed=once(ws,'close');
  await f.call('/api/hosts/accounts/remove',{...body,userId:f.user.id},host.desktopToken);
  assert.equal((await closed)[0],4003);
  await f.restartRelay();
  await assert.rejects(f.call('/api/hosts/accounts',body,host.desktopToken),e=>e.statusCode===401);
  const me=await f.call('/api/account/me',{},f.session.token);assert.equal(me.hosts.length,1);assert.equal(me.hosts[0].id,other.hostId);
  assert.equal((await f.call('/api/hosts/accounts',{hostId:other.hostId},other.desktopToken)).accounts[0].id,f.user.id);
});

test('disabled accounts do not prevent the local device owner from releasing this computer',async t=>{
  const f=await setup(t),host=f.hosts[0];
  await f.call('/api/admin/users/decision',{userId:f.user.id,action:'disable'},f.root.token);
  assert.equal((await f.call('/api/hosts/accounts',{hostId:host.hostId},host.desktopToken)).accounts[0].accessState,'disabled');
  await f.call('/api/hosts/accounts/remove',{hostId:host.hostId,userId:f.user.id},host.desktopToken);
  assert.equal((await f.call('/api/admin/users',{},f.root.token)).users.find(u=>u.id===f.user.id).computers.length,1);
});

test('failed local unbinding keeps credentials and ownership intact',async t=>{
  const f=await setup(t),host=f.hosts[0],db=new DatabaseSync(f.dbPath);t.after(()=>db.close());
  db.exec("CREATE TRIGGER fail_unbind BEFORE INSERT ON account_events WHEN NEW.type='computer.unbound' BEGIN SELECT RAISE(ABORT,'isolated unbind failure'); END");
  await assert.rejects(f.call('/api/hosts/accounts/remove',{hostId:host.hostId,userId:f.user.id},host.desktopToken));
  assert.equal(db.prepare('SELECT desktop_hash FROM hosts WHERE id=?').get(host.hostId).desktop_hash,digest(host.desktopToken));
  assert.equal((await f.call('/api/hosts/accounts',{hostId:host.hostId},host.desktopToken)).accounts[0].id,f.user.id);
});

test('the protected local connector rereads revoked state and keeps its config until explicit reconnection',async t=>{
  const f=await setup(t),host=f.hosts[0],paths=f.paths('local-bindings');
  const config={...f.defaults,...host,key:secret(),managerToken:secret(),mobileClaim:true};writePrivate(paths.config,config);
  const app=await startConnector({paths,defaults:f.defaults,port:0,status:async()=>null});t.after(()=>app.close());
  const local=async(path,body,token=app.token)=>{
    const response=await fetch(new URL(path,app.url),{method:body?'POST':'GET',headers:{Authorization:'Bearer '+token,...(body?{'Content-Type':'application/json'}:{})},...(body?{body:JSON.stringify(body)}:{})});
    return {status:response.status,body:await response.json()};
  };
  assert.equal((await local('/api/bindings',null,'wrong')).status,401);
  assert.equal((await local('/api/bindings')).body.accounts[0].id,f.user.id);
  const db=new DatabaseSync(f.dbPath);t.after(()=>db.close());
  db.exec("CREATE TRIGGER reject_local_unbind BEFORE INSERT ON account_events WHEN NEW.type='computer.unbound' BEGIN SELECT RAISE(ABORT,'isolated local unbind failure'); END");
  const failed=await local('/api/bindings/remove',{userId:f.user.id});assert.notEqual(failed.status,200);assert.equal(failed.body.error,'中继暂时无法解除绑定，请稍后重试');
  assert.equal((await local('/api/bindings')).body.accounts[0].id,f.user.id);db.exec('DROP TRIGGER reject_local_unbind');
  const result=await local('/api/bindings/remove',{userId:f.user.id});assert.equal(result.status,200);assert.equal(result.body.bindings.revoked,true);
  assert.equal((await new Enrollment({paths,defaults:f.defaults}).bindings()).revoked,true);
  const prepared=await new Enrollment({paths,defaults:f.defaults}).prepare();assert.equal(prepared.rebindRequired,true);
  assert.deepEqual((await new Enrollment({paths,defaults:f.defaults}).bindings()).accounts,[]);
});
