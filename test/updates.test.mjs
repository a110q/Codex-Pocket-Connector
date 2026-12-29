import test from 'node:test';
import assert from 'node:assert/strict';
import { resolve } from 'node:path';
import { readFileSync, existsSync, writeFileSync, rmSync } from 'node:fs';
import { compareVersions } from '../src/version.mjs';
import { UpdateManager, verifyRelease, updateRequest, revealUpdate } from '../src/updates.mjs';
import { updateFixture } from './support/update-fixture.mjs';
import { fixture } from './support/connector-fixture.mjs';
import { startConnector } from '../src/connector-server.mjs';

test('update versions compare numeric third and fourth components without treating a prefix as equal',()=>{
  for(const [a,b]of[['0.9.10','0.9.9.3'],['0.9.9.10','0.9.9.3'],['0.10.0','0.9.99.99'],['1.0.0','0.99.99.99']]){assert.equal(compareVersions(a,b),1);assert.equal(compareVersions(b,a),-1)}
  assert.equal(compareVersions('0.9.10','0.9.10.0'),0);
  for(const value of ['v0.9.10','0.9','0.9.10-beta','0.09.10','1.2.3.4.5'])assert.throws(()=>compareVersions(value,'0.9.10'));
});
test('real pinned TLS and signed release select Mac and Windows downloads; latest and ahead remain distinct',async t=>{
  const f=await updateFixture();t.after(()=>f.close());
  for(const platform of ['darwin','win32']){
    const updater=new UpdateManager({config:f.config,directory:resolve(f.directory,platform),platform,version:'0.9.9.3',build:35});t.after(()=>updater.close());
    const result=await updater.check();assert.equal(result.status,'available');assert.equal(result.release.version,'0.9.10');assert.equal(result.currentVersion,'0.9.9.3');assert.equal(result.asset.kind,platform==='darwin'?'zip':'exe');
  }
  for(const [current,ahead]of[['0.9.10',false],['0.9.10.1',true]]){
    const updater=new UpdateManager({config:f.config,directory:f.directory,platform:'darwin',version:current});
    const result=await updater.check();assert.equal(result.status,'current');assert.equal(result.ahead,ahead);
    assert.throws(()=>updater.download(),/检测更新/);
  }
  f.build=35;
  const invalid=new UpdateManager({config:f.config,directory:f.directory,platform:'darwin',version:'0.9.9.3',build:35});
  assert.equal((await invalid.check()).status,'error');assert.match(invalid.state().error,/构建号/);
  assert(f.requests.every(r=>r.authorization===undefined),'updates never receive account credentials');
});
test('failed checks can retry; unsigned, wrong-origin and wrong-platform releases are rejected',async t=>{
  const f=await updateFixture();t.after(()=>f.close());const u=new UpdateManager({config:f.config,directory:f.directory,platform:'darwin',version:'0.9.9.3',build:35});t.after(()=>u.close());
  for(const [mode,message]of[['tampered','验签失败'],['foreign','格式无效'],['missing','当前系统'],['unavailable','暂不可用']]){f.mode=mode;const value=await u.check();assert.equal(value.status,'error');assert(value.error.includes(message),value.error);assert.equal(value.release,null);assert.throws(()=>u.download())}
  f.mode='normal';assert.equal((await u.check()).status,'available');
  const unsigned=f.envelope(f.payload());unsigned.signature='';assert.throws(()=>verifyRelease(Buffer.from(JSON.stringify(unsigned)),f.config),/验签/);
  await assert.rejects(updateRequest(f.config.manifestUrl,{...f.config,pin:'0'.repeat(64)}),/证书不匹配/);
  await assert.rejects(updateRequest(f.config.manifestUrl,{...f.config,caCert:undefined}));
});
test('downloads enforce size/hash and refuse redirects, remove partial files, retry and open only verified files',async t=>{
  const f=await updateFixture();t.after(()=>f.close());let opened='';const u=new UpdateManager({config:f.config,directory:resolve(f.directory,'download'),platform:'win32',version:'0.9.9.3',build:35,reveal:file=>opened=file});t.after(()=>u.close());
  const state=await u.check(),destination=resolve(f.directory,'download',state.release.version,state.asset.name);
  assert.throws(()=>u.open(),/完成下载/);
  for(const mode of ['corrupt','redirect','broken']){
    f.mode=mode;u.download();await u.job;assert.equal(u.state().download,'error');assert(!existsSync(destination));assert(!existsSync(destination+'.partial'));
  }
  f.mode='normal';u.download();await u.job;assert.equal(u.state().download,'ready');assert.deepEqual(readFileSync(destination),f.package);u.open();assert.equal(opened,destination);
  writeFileSync(destination,'changed');assert.throws(()=>u.open(),/已改变/);
  assert.match(u.state().error,/已改变/);assert.equal(u.state().download,'error');
  u.download();await u.job;rmSync(destination);assert.throws(()=>u.open(),/已移除/);
  assert.match(u.state().error,/已移除/);assert.equal(u.state().download,'error');
  u.download();await u.job;assert.equal(u.state().download,'ready');u.open();assert.equal(u.state().error,'');
});

test('an older running connector rediscovers only the signed matching download; a new app never asks to switch back',async t=>{
  const f=await updateFixture();t.after(()=>f.close());
  for(const platform of ['darwin','win32']){
    const options={config:f.config,directory:resolve(f.directory,platform),platform,version:'0.9.9.3',build:35};
    const first=new UpdateManager(options);await first.check();first.download();await first.job;
    const file=first.state().downloadPath;await first.close();
    const old=new UpdateManager(options);t.after(()=>old.close());
    const restored=await old.checkAutomatically();
    assert.equal(restored.currentVersion,options.version);assert.equal(restored.download,'ready');
    assert.equal(restored.downloadPath,file);assert.equal(restored.prompt,false);
    assert.equal(restored.status,'available');assert.equal(restored.received,f.package.length);
    const updated=new UpdateManager({...options,version:f.version,build:f.build});t.after(()=>updated.close());
    const current=await updated.checkAutomatically();assert.equal(current.status,'current');assert.equal(current.downloadPath,null);
    f.mode='tampered';assert.equal((await old.check()).status,'error');assert.equal(old.state().downloadPath,null);f.mode='normal';
    writeFileSync(file,Buffer.alloc(f.package.length));
    const changed=await old.check();assert.equal(changed.download,'idle');assert.equal(changed.downloadPath,null);
    assert.throws(()=>old.open(),/先完成下载/);
  }
  assert.equal(f.requests.filter(req=>req.url.startsWith('/packages/')).length,2);
});

test('opening a folder failure preserves the verified download and exposes its path for manual opening',async t=>{
  const f=await updateFixture();t.after(()=>f.close());let fail=true;
  const u=new UpdateManager({config:f.config,directory:resolve(f.directory,'reveal-failure'),platform:'win32',version:'0.9.9.3',build:35,reveal:()=>{if(fail)throw Error('无法自动打开安装包位置。请按下载路径手动打开。')}});t.after(()=>u.close());
  assert.equal(u.state().downloadPath,null);await u.check();u.download();await u.job;
  const path=u.state().downloadPath;assert(path);assert(existsSync(path));const count=f.requests.length;
  assert.throws(()=>u.open(),/手动打开/);assert.equal(u.state().download,'ready');assert.equal(u.state().downloadPath,path);assert.deepEqual(readFileSync(path),f.package);
  fail=false;u.open();assert.equal(u.state().error,'');assert.equal(f.requests.length,count);
  writeFileSync(path,'changed');assert.throws(()=>u.open(),/已改变/);assert.equal(u.state().downloadPath,null);
});

test('Windows reveal falls back through the shell broker, handles exit failures, and never executes the installer',()=>{
  const file=String.raw`C:\Users\测试 O'Brien\AppData\Local\Codex Pocket\updates\0.9.16.1\Codex-Pocket.exe`;
  const calls=[];const run=(...args)=>{calls.push(args);return calls.length===1?{status:1}:{status:0}};
  revealUpdate(file,{platform:'win32',run});
  assert.equal(calls[0][0],'explorer.exe');assert.deepEqual(calls[0][1],['/select,',file]);
  assert.equal(calls[1][0],'powershell.exe');assert.equal(calls[1][2].env.POCKET_UPDATE_DIRECTORY,String.raw`C:\Users\测试 O'Brien\AppData\Local\Codex Pocket\updates\0.9.16.1`);
  const script=Buffer.from(calls[1][1].at(-1),'base64').toString('utf16le');assert(script.includes('Shell.Application'));assert(!script.includes(file));assert(!script.includes('Start-Process'));
  for(const result of [{status:1},{status:null,error:Error('blocked')},{status:null,signal:'SIGTERM'}])assert.throws(()=>revealUpdate(file,{platform:'win32',run:()=>result}),/文件已保留.*无需重新下载/);
  let launches=0;revealUpdate(file,{platform:'win32',run:()=>{launches++;return {status:0}}});assert.equal(launches,1);
  assert.throws(()=>revealUpdate('/download/app.zip',{platform:'darwin',run:()=>({status:1})}),/手动打开/);
});
test('connector update actions require local authentication and do not stop its connection runtime',async t=>{
  const f=await updateFixture();t.after(()=>f.close());const relay=await fixture();t.after(()=>relay.close());
  const u=new UpdateManager({config:f.config,directory:resolve(f.directory,'connector'),platform:'darwin',version:'0.9.9.3',build:35});
  const app=await startConnector({paths:relay.paths('updates'),defaults:relay.defaults,port:0,updates:u});t.after(()=>app.close());
  const base=`http://127.0.0.1:${app.server.address().port}`;
  assert.equal((await fetch(base+'/api/updates')).status,401);
  const headers={Authorization:`Bearer ${app.token}`,'Content-Type':'application/json'};
  assert.equal((await fetch(base+'/api/updates/check',{method:'POST',headers:{...headers,Origin:'https://foreign.example'},body:'{}'})).status,403);
  f.delay=50;
  const calls=await Promise.all([1,2].map(()=>fetch(base+'/api/updates/check',{method:'POST',headers,body:'{}'}).then(r=>r.json())));
  assert(calls.some(s=>s.status==='available'));assert.equal(f.requests.filter(r=>r.url==='/updates/stable.json').length,1);
  assert.equal((await fetch(base+'/api/updates',{headers}).then(r=>r.json())).status,'available');
  const response=await fetch(base+'/api/updates/download',{method:'POST',headers,body:'{}'});assert.equal(response.status,200);await u.job;assert.equal(u.state().download,'ready');assert.equal(app.runtime.busy,false);
});

test('automatic checks prompt only for verified newer releases and wait for user consent',async t=>{
  const f=await updateFixture();t.after(()=>f.close());let time=1000000000;
  const options={config:f.config,directory:resolve(f.directory,'automatic'),platform:'darwin',version:'0.9.9.3',build:35,now:()=>time};
  const u=new UpdateManager(options);t.after(()=>u.close());
  assert.equal((await u.checkAutomatically()).prompt,true);assert.equal(u.state().download,'idle');assert.equal(f.requests.length,1);
  await u.checkAutomatically();assert.equal(f.requests.length,1);
  assert.equal(u.decide(false).prompt,false);assert.equal(u.state().download,'idle');
  const reopened=new UpdateManager(options);t.after(()=>reopened.close());assert.equal((await reopened.checkAutomatically()).prompt,false);
  await reopened.checkAutomatically();assert.equal(f.requests.length,2);
  time+=25*60*60*1000;
  const next=new UpdateManager(options);t.after(()=>next.close());assert.equal((await next.checkAutomatically()).prompt,true);
  next.decide(true);await next.job;assert.equal(next.state().download,'ready');assert.equal(next.state().prompt,false);
  const count=f.requests.length;time+=7*60*60*1000;await next.checkAutomatically();assert.equal(f.requests.length,count);assert.equal(next.state().download,'ready');
});
test('automatic failures retry after a short interval; current or invalid releases never prompt',async t=>{
  const f=await updateFixture();t.after(()=>f.close());let time=1000000000;
  const u=new UpdateManager({config:f.config,directory:f.directory,platform:'darwin',version:'0.9.9.3',build:35,now:()=>time});t.after(()=>u.close());
  f.mode='tampered';assert.equal((await u.checkAutomatically()).prompt,false);assert.equal(u.state().status,'error');
  f.mode='normal';await u.checkAutomatically();assert.equal(f.requests.length,1);
  time+=16*60*1000;assert.equal((await u.checkAutomatically()).prompt,true);
  u.decide(false);f.version='0.9.11';time+=7*60*60*1000;assert.equal((await u.checkAutomatically()).prompt,true);
  const current=new UpdateManager({config:f.config,directory:resolve(f.directory,'current'),platform:'win32',version:'0.9.11',build:36});t.after(()=>current.close());
  assert.equal((await current.checkAutomatically()).prompt,false);assert.equal(current.state().status,'current');
});
test('automatic update API requires authentication and explicit acceptance before downloading',async t=>{
  const f=await updateFixture();t.after(()=>f.close());const relay=await fixture();t.after(()=>relay.close());
  const u=new UpdateManager({config:f.config,directory:resolve(f.directory,'consent'),platform:'win32',version:'0.9.9.3',build:35});
  const app=await startConnector({paths:relay.paths('consent'),defaults:relay.defaults,port:0,updates:u});t.after(()=>app.close());
  const base=`http://127.0.0.1:${app.server.address().port}`,headers={Authorization:`Bearer ${app.token}`,'Content-Type':'application/json'};
  assert.equal((await fetch(base+'/api/updates/automatic',{method:'POST',body:'{}'})).status,401);
  const request=(path,body)=>fetch(base+'/api/updates/'+path,{method:'POST',headers,body:JSON.stringify(body)});
  assert.equal((await(await request('automatic',{})).json()).prompt,true);assert.equal(u.state().download,'idle');
  assert.equal((await request('decision',{})).status,400);assert.equal(u.state().download,'idle');
  await request('decision',{accept:true});await u.job;assert.equal(u.state().download,'ready');assert.equal(app.runtime.busy,false);
});
