import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdir, symlink, readFile } from 'node:fs/promises';
import { runInNewContext } from 'node:vm';
import { resolve } from 'node:path';
import { startConnector } from '../src/connector-server.mjs';
import { fixture } from './support/connector-fixture.mjs';

test('pairing view hides unused QR codes, prioritizes approvals and never renews on refresh',async()=>{
  const html=await readFile(new URL('../src/web/connector.html',import.meta.url),'utf8');
  const view=html.match(/function renderPairing\(\)\{[\s\S]+?\n\}/u);
  assert.ok(view,'pairing view should react to connection changes');
  const state={connected:true,mobileOnline:true},controls=new Map();
  const $=id=>{
    if(!controls.has(id))controls.set(id,{hidden:true,setAttribute(key,value){this[key]=value}});
    return controls.get(id);
  };
  const events=[];
  const context={state,$,active:3,qrExpanded:false,fingerprint:'',pairing:()=>events.push('read'),clearPairing:()=>events.push('clear')};
  const render=runInNewContext('('+view[0]+')',context);
  render();
  assert.equal($('#pair-code').hidden,true);
  assert.equal($('#phone-connected').hidden,false);
  context.qrExpanded=true;
  render();render();
  assert.deepEqual(events,['read']);
  context.fingerprint='pending';
  render();
  assert.equal($('#phone-request').hidden,false);
  assert.equal($('#pair-code').hidden,true);
  context.fingerprint='';
  render();
  assert.equal($('#pair-code').hidden,true);
  state.mobileOnline=false;
  render();render();
  assert.equal($('#pair-code').hidden,false);
  state.mobileOnline=true;
  render();
  assert.deepEqual(events,['read','clear','read','clear']);
});

async function setup(t) {
  const f = await fixture();
  t.after(() => f.close());
  const { paths } = await f.enroll('remote-preparation');
  const binary = '/Applications/ChatGPT.app/Contents/Resources/codex-cli/bin/codex';
  const control = { state:'running', launches:0, binary, probes:[] };
  const installation = { platform:'darwin', state:() => ({ binary:control.binary, detected:true }), binary:() => control.binary };
  const desktopSharing = {
    async status() { return control.state; },
    async open() { control.launches++; return {status:'connected'}; }
  };
  const runtime = { port:()=>0, async connect(_,options) { control.options = options; return {started:true}; }, async stop() {} };
  let app;
  async function open() {
    await app?.close();
    app = await startConnector({ paths, defaults:f.defaults, port:0, installation, desktopSharing, runtime, status:async()=>null,
      checkFolder:async name => {
        control.probes.push(name);
        if (control.wait) { control.started.resolve(); await control.wait.promise; }
        if (name==='Documents' && !control.accept) throw Object.assign(new Error('private'), {code:'EPERM'});
      } });
  }
  await open();
  t.after(()=>app.close());
  const api = async (path,body,auth=true) => {
    const response = await fetch(new URL('/api/'+path,app.url),{method:body?'POST':'GET',headers:{Authorization:auth?'Bearer '+app.token:'none'},body:JSON.stringify(body)});
    return {status:response.status,...await response.json()};
  };
  return {api,open,control,binary,paths};
}

test('only an explicit local preparation checks the three Mac folders, polling and restart do not prompt', async t => {
  const {api,control,open}=await setup(t);
  assert.equal((await api('state')).preparation.folders,null);
  assert.equal((await api('preparation/folders',{},false)).status,401);
  assert.equal((await api('preparation/folders',{path:'/'})).status,400);
  assert.deepEqual(control.probes,[]);
  const result=await api('preparation/folders',{});
  assert.deepEqual(control.probes,['Desktop','Documents','Downloads']);
  assert.deepEqual(result.folders,{Desktop:'allowed',Documents:'denied',Downloads:'allowed'});
  await open();
  assert.deepEqual((await api('state')).preparation.folders,result.folders);
  assert.equal(control.probes.length,3);
  control.accept=true;
  assert.equal((await api('preparation/folders',{})).folders.Documents,'allowed');
  assert.equal(control.probes.length,6);
});

test('a pending Mac privacy prompt leaves status and connection responsive and rejects a second check',async t=>{
  const {api,control}=await setup(t);
  control.started=Promise.withResolvers();
  control.wait=Promise.withResolvers();
  const pending=api('preparation/folders',{});
  try {
    await control.started.promise;
    assert.equal((await api('state')).preparation.checking,true);
    assert.equal((await api('connect',{})).status,200);
    assert.equal((await api('preparation/folders',{})).status,400);
    assert.deepEqual(control.probes,['Desktop']);
  } finally { control.wait.resolve(); }
  assert.equal((await pending).status,200);
  assert.deepEqual(control.probes,['Desktop','Documents','Downloads']);
  assert.equal((await api('state')).preparation.checking,false);
});

test('remote shared startup requires explicit consent for this installation and current connection, can be revoked',async t=>{
  const {api,control,open,binary}=await setup(t);
  assert.equal((await api('connect',{})).status,200);
  const launch=()=>control.options.openSharedIfAllowed();
  assert.equal(await launch(),null);
  const allow={enabled:true,expectedBinary:binary};
  assert.equal((await api('preparation/sharing',allow,false)).status,401);
  assert.equal((await api('preparation/sharing',{...allow,expectedBinary:'wrong'})).status,400);
  assert.equal((await api('preparation/sharing',allow)).status,200);
  assert.equal(await launch(),'running');
  control.state='unconfirmed';
  assert.equal(await launch(),'unconfirmed');
  await open();
  await api('connect',{});
  assert.equal((await api('state')).preparation.autoOpen,true);
  assert.equal(control.launches,0);
  control.state='closed';
  assert.equal(await launch(),'connected');
  control.binary='/other';
  assert.equal(await launch(),null);
  control.binary=binary;
  assert.equal((await api('preparation/sharing',{...allow,enabled:false})).status,200);
  assert.equal(await launch(),null);
  assert.equal(control.launches,1);
  assert.deepEqual(control.probes,[]);
});

test('folder check opens only a direct directory without following a symlink',async t=>{
  const {paths}=await setup(t);
  const { checkMacFolder } = await import('../src/remote-preparation.mjs');
  await mkdir(resolve(paths.state,'Downloads'));
  await symlink(resolve(paths.state,'Downloads'),resolve(paths.state,'Desktop'),'junction');
  await checkMacFolder('Downloads',paths.state);
  await assert.rejects(checkMacFolder('Desktop',paths.state));
  await assert.rejects(checkMacFolder('../',paths.state));
});
