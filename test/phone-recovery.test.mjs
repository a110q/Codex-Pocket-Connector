import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import WebSocket from 'ws';
import { createRelay } from '../src/relay.mjs';
import { secret, digest } from '../src/protocol.mjs';

const login = '/api/account/login', request = '/api/account/phone-recovery/request';
const review = '/api/admin/phone-recovery/decision', desktopReview = '/api/hosts/phone-recovery/decision';
const computer = () => ({hostId:secret().slice(0,32), desktopToken:secret(), name:'测试电脑', pairCode:secret()});
async function setup(t) {
  const adminToken=secret(); let now=Date.now();
  const relay = createRelay({adminToken,dbPath:':memory:',allowInsecureLocal:true,clock:()=>now,diagnosticSink:()=>{}});
  t.after(()=>relay.close());
  relay.server.listen(0,'127.0.0.1'); await once(relay.server,'listening');
  const base=`http://127.0.0.1:${relay.server.address().port}`;
  async function call(path,body={},token,status=200) {
    const response=await fetch(base+path,{method:'POST',headers:token?{authorization:`Bearer ${token}`}:{},body:JSON.stringify(body)});
    const result=await response.json();assert.equal(response.status,status,`${path}: ${result.error || response.status}`);return result;
  }
  const owner={username:'fixture_admin',password:secret(),deviceId:secret(),client:'android'};
  await call('/api/admin/bootstrap',owner,adminToken);
  const root=(await call(login,owner)).token;
  const old={username:'fixture_user',password:secret(),deviceId:secret(),deviceName:'同型号手机',client:'android'};
  const user=(await call('/api/admin/users/create',old,root)).user;
  const phone=(await call(login,old)).token;
  const fresh={...old,deviceId:secret()};
  async function pair(host,token=phone,prepare=true) {
    if(prepare)await call('/api/desktop/prepare',host);
    const mobileToken=secret(), {hostId,pairCode}=host;
    await call('/api/pair',{hostId,pairCode,mobileToken},token);
    await call('/api/pair/decision',{hostId,fingerprint:digest(mobileToken).slice(0,12),accept:true},host.desktopToken);
    return mobileToken;
  }
  return {base,call,root,owner,user,old,phone,fresh,pair,advance:ms=>{now+=ms;}};
}

test('logout preserves binding; only the requesting installation can resume, withdraw and sign in after admin verification',async t=>{
  const {call,root,owner,user,old,phone,fresh,advance}=await setup(t);
  await call('/api/account/logout',{},phone);
  const again=await call(login,old);assert.equal(again.user.id,user.id);
  const conflict=await call(login,fresh,null,409);
  assert.equal(conflict.error,'账号已绑定另一部手机，请联系管理员移除旧设备');
  assert.deepEqual(conflict.phoneRecovery,{computer:false,admin:true});
  const ask={...fresh,method:'admin'};
  assert.equal((await call(request,{...ask,password:secret()},null,401)).phoneRecovery,undefined);
  await call(request,{...ask,client:'desktop'},null,403);
  await call(request,{...ask,method:'computer'},null,403);
  advance(61000);
  const one=(await call(request,ask)).phoneRecovery.request;
  assert.match(one.code,/^\d{6}$/);
  assert.deepEqual((await call(request,ask)).phoneRecovery.request,one);
  assert.deepEqual((await call(login,fresh,null,409)).phoneRecovery.request,one);
  const third={...fresh,deviceId:secret()};
  const other=(await call(login,third,null,409)).phoneRecovery;
  assert.equal(other.occupied,true);assert.equal(other.request,undefined);
  await call('/api/account/phone-recovery/cancel',{id:one.id,deviceId:third.deviceId},null,409);
  await call('/api/account/phone-recovery/cancel',{id:one.id,deviceId:fresh.deviceId});
  await call(review,{...one,accept:true},root,409);
  advance(61000);
  const two=(await call(request,ask)).phoneRecovery.request;
  const decision={id:two.id,code:two.code,accept:true};
  const inbox=await call('/api/admin/events',{},root);
  assert.equal(inbox.phoneRecoveries.length,1);assert.equal(inbox.phoneRecoveries[0].id,two.id);
  assert.equal(inbox.phoneRecoveries[0].code,undefined);assert(!JSON.stringify(inbox).includes(fresh.deviceId));
  await call(review,decision,again.token,403);
  const adminDesktop=await call(login,{...owner,client:'desktop'});
  await call(review,decision,adminDesktop.token,403);
  await call(review,{...decision,code:'bad'},root,400);
  assert.equal((await call('/api/account/me',{},again.token)).user.id,user.id);
  await call(review,decision,root);await call(review,decision,root,409);
  await call('/api/account/me',{},again.token,401);
  await call(login,old,null,409);await call(login,third,null,409);
  assert.equal((await call(login,fresh)).user.id,user.id);
  assert.equal((await call('/api/admin/events',{},root)).phoneRecoveries.length,0);
});

test('only an originally verified computer can approve; old sockets close, hosts remain and a new pairing works',async t=>{
  const {call,base,user,old,phone,fresh,pair,root}=await setup(t);
  const trusted=computer(), unrelated=computer();
  const token=await pair(trusted);await pair(unrelated,root);
  const socket=new WebSocket(base.replace('http:','ws:')+'/relay',{headers:{authorization:'Bearer '+token,'x-pocket-role':'mobile','x-pocket-host':trusted.hostId,'x-pocket-session':phone}});
  await once(socket,'open');
  const otherDesktop=(await call(login,{...old,client:'desktop'})).token;
  const extra=computer();await call('/api/account/hosts/enroll',extra,otherDesktop);
  const {id,code}=(await call(request,{...fresh,method:'computer'})).phoneRecovery.request;
  const details=host=>call('/api/hosts/accounts',{hostId:host.hostId},host.desktopToken);
  const visible=(await details(trusted)).phoneRecovery;
  assert.equal(visible.id,id);assert.equal(visible.code,undefined);assert.equal((await details(extra)).phoneRecovery,undefined);
  const decide=(host,status=200)=>call(desktopReview,{hostId:host.hostId,id,code,accept:true},host.desktopToken,status);
  await decide(extra,403);await decide(unrelated,403);
  await call(desktopReview,{id,code,accept:true,hostId:trusted.hostId},otherDesktop,401);
  await call(review,{id,code,accept:true},root,403);
  const closed=once(socket,'close');await decide(trusted);assert.equal((await closed)[0],4003);
  await decide(trusted,409);
  assert.equal((await details(trusted)).pairedPhone,null);
  assert.equal((await details(trusted)).accounts[0].id,user.id);
  await call('/api/account/me',{},phone,401);
  const next=await call(login,fresh);
  assert.equal((await call('/api/account/me',{},next.token)).hosts.length,2);
  await call('/api/pair/status',{hostId:trusted.hostId,mobileToken:token},next.token,401);
  await call('/api/pair',{hostId:extra.hostId,pairCode:extra.pairCode,mobileToken:secret()},next.token,401);
  trusted.pairCode=secret();await call('/api/pair/reset',{hostId:trusted.hostId,pairCode:trusted.pairCode},trusted.desktopToken);
  await pair(trusted,next.token,false);assert.ok((await details(trusted)).pairedPhone);
});

test('rejection, expired/locked requests, password or account changes cannot authorize a new device',async t=>{
  const {call,root,owner,phone,user,fresh,advance}=await setup(t);
  await call(request,{...owner,method:'admin',deviceId:secret()},null,403);
  const ask=async()=>{advance(61000);const {id,code}=(await call(request,{...fresh,method:'admin'})).phoneRecovery.request;return {id,code,accept:true};};
  let d=await ask();await call(review,{id:d.id,accept:false},root);await call(review,d,root,409);
  assert.equal((await call(login,fresh,null,409)).phoneRecovery.state,'rejected');
  d=await ask();advance(86400000);await call(review,d,root,409);
  d=await ask();for(let i=0;i<5;i++) await call(review,{...d,code:d.code==='123456'?'654321':'123456'},root,400);
  await call(review,d,root,409);
  d=await ask();await call('/api/admin/users/decision',{userId:user.id,action:'disable'},root);
  await call('/api/admin/users/decision',{userId:user.id,action:'enable'},root);await call(review,d,root,409);
  d=await ask();await call('/api/account/password',{currentPassword:fresh.password,password:secret()},phone);await call(review,d,root,409);
  assert.equal((await call('/api/account/me',{},phone)).user.id,user.id);
});

test('existing desktop ownership alone is not verification; a phone connection proves the pairing and reset revokes it',async t=>{
  const {base,call,old,fresh,phone,pair,advance}=await setup(t);
  const host=computer(), {hostId,desktopToken}=host;
  const desktop=(await call(login,{...old,client:'desktop'})).token;
  await call('/api/account/hosts/enroll',host,desktop);
  const token=await pair(host,desktop,false);
  assert.equal((await call(login,fresh,null,409)).phoneRecovery.computer,false);
  const ask={...fresh,method:'computer'};
  await call(request,ask,null,403);
  const socket=new WebSocket(base.replace('http:','ws:')+'/relay',{headers:{authorization:'Bearer '+token,'x-pocket-role':'mobile','x-pocket-host':hostId,'x-pocket-session':phone}});
  await once(socket,'open');
  const first=(await call(request,ask)).phoneRecovery.request;
  advance(600000);
  await call(desktopReview,{hostId,id:first.id,code:first.code,accept:true},desktopToken,409);
  const next=(await call(request,ask)).phoneRecovery.request;
  const closed=once(socket,'close');
  await call('/api/pair/reset',{hostId,pairCode:secret()},desktopToken);
  assert.equal((await closed)[0],4001);
  assert.equal((await call('/api/hosts/accounts',{hostId},desktopToken)).phoneRecovery,undefined);
  await call(desktopReview,{hostId,id:next.id,code:next.code,accept:true},desktopToken,403);
  assert.equal((await call(login,fresh,null,409)).phoneRecovery.computer,false);
  await call('/api/account/phone-recovery/cancel',{id:next.id,deviceId:fresh.deviceId});
  advance(61000);
  assert.equal((await call(request,{...fresh,method:'admin'})).phoneRecovery.request.method,'admin');
});

test('manual removal invalidates pending approvals, even if the original installation binds again',async t=>{
  const {call,root,user,old,phone,fresh,pair}=await setup(t);
  const host=computer();await pair(host);
  const {id,code}=(await call(request,{...fresh,method:'admin'})).phoneRecovery.request;
  await call('/api/admin/devices/remove',{userId:user.id,device:'phone'},root);
  await call('/api/account/me',{},phone,401);
  assert.equal((await call(login,old)).user.id,user.id);
  assert.equal((await call('/api/admin/events',{},root)).phoneRecoveries.length,0);
  await call(review,{id,code,accept:true},root,409);
  assert.deepEqual((await call(login,fresh,null,409)).phoneRecovery,{computer:false,admin:true});
});

test('the administrator can recover only through an already verified computer, never the admin inbox',async t=>{
  const {call,root,owner,pair}=await setup(t);
  const replacement={...owner,deviceId:secret()};
  assert.deepEqual((await call(login,replacement,null,409)).phoneRecovery,{computer:false,admin:false});
  const host=computer();await pair(host,root);
  await call(request,{...replacement,method:'admin'},null,403);
  const {id,code}=(await call(request,{...replacement,method:'computer'})).phoneRecovery.request;
  assert.equal((await call('/api/admin/events',{},root)).phoneRecoveries.length,0);
  await call(review,{id,code,accept:true},root,403);
  await call(desktopReview,{hostId:host.hostId,id,code,accept:true},host.desktopToken);
  await call('/api/admin/events',{},root,401);
  const renewed=await call(login,replacement);
  assert.equal((await call('/api/account/me',{},renewed.token)).user.role,'admin');
  await call('/api/admin/users',{},renewed.token);
});
