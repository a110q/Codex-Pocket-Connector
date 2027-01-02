import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import { mkdirSync, mkdtempSync, readFileSync, realpathSync, rmSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import { runInNewContext } from 'node:vm';
import WebSocket from 'ws';
import { startConnector } from '../src/connector-server.mjs';
import { CipherChannel, digest, secret } from '../src/protocol.mjs';
import { fixture } from './support/connector-fixture.mjs';

async function waitFor(get) {
  const deadline = Date.now() + 7500;
  while (Date.now() < deadline) {
    const result = get();
    if (result) return result;
    await delay(15);
  }
  assert.fail('等待本机测试连接超时');
}

async function phone(f, config) {
  const mobileToken = secret();
  await f.call('/api/pair', { hostId:config.hostId, pairCode:config.pairCode, mobileToken });
  await f.call('/api/pair/decision', { hostId:config.hostId, fingerprint:digest(mobileToken).slice(0,12), accept:true }, config.desktopToken);
  return connectPhone(f, config, mobileToken);
}

async function connectPhone(f, config, mobileToken) {
  const codec = new CipherChannel(config.key, config.hostId, 'mobile');
  const channel = randomUUID(), replies = new Map();
  const socket = new WebSocket(f.defaults.relay.replace('https:', 'wss:') + '/relay', {
    ca:f.defaults.caCert, headers:{ Authorization:'Bearer ' + mobileToken, 'X-Pocket-Host':config.hostId, 'X-Pocket-Role':'mobile' }
  });
  f.sockets.push(socket);
  const send = payload => socket.send(JSON.stringify(codec.encrypt({ ...payload, channel })));
  socket.on('message', raw => {
    const frame = JSON.parse(raw);
    if (frame.type === 'status') {
      if (frame.peerOnline) send({ type:'hello', sentAt:Date.now() });
    } else {
      const message = codec.decrypt(frame);
      replies.set(message.id ?? message.type, message);
    }
  });
  const { capabilities } = await waitFor(() => replies.get('hello'));
  const rpc = async (action, args, id = randomUUID(), raw = false) => {
    replies.delete(id);
    send({ type:'request', id, action, args, sentAt:Date.now() });
    const result = await waitFor(() => replies.get(id));
    if (raw) return result;
    if (result.error) throw new Error(result.error);
    return result.result;
  };
  const reconnect = async () => {
    await new Promise(resolve => { socket.once('close', resolve); socket.close(); });
    return connectPhone(f, config, mobileToken);
  };
  return { rpc, capabilities, reconnect };
}

function sampleDocument(t) {
  // Hidden directories cannot be used for cross-directory document delivery.
  const parent = resolve(import.meta.dirname, '../output/qa-0.9.36-file-review');
  mkdirSync(parent, { recursive:true });
  const dir = realpathSync(mkdtempSync(resolve(parent, 'qa-file-review-')));
  t.after(() => rmSync(dir, { recursive:true, force:true }));
  const cwd = resolve(dir, 'project');
  mkdirSync(cwd);
  const name = '工作说明 (例子) #1%.pdf', path = resolve(dir, name);
  const source = '%PDF-1.4\nfixture\n%%EOF';
  writeFileSync(path, source);
  const link = path.replaceAll('\\', '/').split('/').map(section => encodeURIComponent(section).replace('%3A', ':')).join('/');
  return { cwd, name, path, source, link };
}

async function desktop(t) {
  const f = await fixture();
  t.after(() => f.close());
  const { config, paths } = await f.enroll('desktop-file-review');
  const companion = await f.companion(config, paths);
  const connector = await startConnector({ paths, defaults:f.defaults, port:0, managerPort:companion.port,
    installation:{state:() => ({detected:true}), platform:'test'} });
  t.after(() => connector.close());
  const base = 'http://127.0.0.1:' + connector.server.address().port;
  const manager = 'http://127.0.0.1:' + companion.port;
  const ask = async (origin, path, token, body) => {
    const response = await fetch(origin + path, {
      method:body ? 'POST' : 'GET',
      headers:{ Authorization:'Bearer ' + token, 'Content-Type':'application/json' },
      body:body ? JSON.stringify(body) : undefined
    });
    return { status:response.status, data:await response.json() };
  };
  const state = async () => (await ask(base, '/api/state', connector.token)).data;
  const decide = body => ask(base, '/api/file/decision', connector.token, body);
  return { f, config, companion, base, manager, ask, state, decide };
}

test('desktop file decisions require local authentication, target only the live request and reach the paired phone', async t => {
  const { f, config, companion, base, manager, ask, state, decide } = await desktop(t);
  const page = await fetch(base), html = await page.text(), managerHtml = await (await fetch(manager)).text();
  const script = html.match(/<script>([\s\S]*?)<\/script>/)[1];
  assert(page.headers.get('content-security-policy').includes("'sha256-" + createHash('sha256').update(script).digest('base64') + "'"));
  for (const source of [html, managerHtml]) {
    assert.equal(source.match(/id="file-request"/g)?.length, 1);
    assert.match(source, /id="file-allow"[^>]*disabled/);
    assert.match(source, /function createFileReview\(/);
    assert(!source.includes('POCKET_FILE_REVIEW_'));
    assert.doesNotThrow(() => new Function(source.match(/<script>([\s\S]*?)<\/script>/)[1]));
  }
  assert.equal((await state()).fileRequest, null);
  const { cwd, name, path, source, link } = sampleDocument(t);
  const threadId = 'review-check', title = '核对计算结果';
  companion.adapter.call = async action => {
    assert.equal(action, 'thread.read');
    return {thread:{ id:threadId, cwd, title }, messages:[{ role:'assistant', id:'answer', text:'[工作说明](' + link + ')' }]};
  };
  const { rpc, capabilities } = await phone(f, config);
  assert.equal(capabilities['file.approval'], true);
  const resolveFile = (access, requestId) => rpc('file.resolve', { threadId, link, access, requestId });
  const first = await resolveFile('request');
  assert.equal(first.issue.code, 'pending');
  const request = (await state()).fileRequest;
  assert.equal(request.id, first.issue.requestId);
  assert.equal(request.name, name);
  assert.equal(request.path, path);
  assert.equal(request.threadTitle, title);
  assert.equal(request.size, Buffer.byteLength(source));
  assert(request.expiresAt > Date.now() && request.expiresAt <= Date.now() + 120000);
  assert.deepEqual((await ask(manager, '/api/status', config.managerToken)).data.fileRequest, request);
  const id = request.id;
  assert.equal((await ask(base, '/api/state', secret())).status, 401);
  for (const origin of [base, manager]) {
    assert.equal((await ask(origin, '/api/file/decision', secret(), {id,accept:true})).status, 401);
  }
  for (const body of [{id}, {id,accept:'true'}, {id,accept:true,path}, {id:randomUUID(),accept:true}]) {
    assert.notEqual((await decide(body)).status, 200);
  }
  assert.equal((await resolveFile('poll', id)).issue.code, 'pending');
  assert.equal((await resolveFile('open')).issue.code, 'busy');
  assert.equal((await state()).fileRequest.id, id);
  assert.deepEqual((await decide({id,accept:false})).data, {ok:true});
  assert.equal((await resolveFile('poll', id)).issue.code, 'denied');
  assert.equal((await resolveFile('open')).issue.code, 'denied');
  assert.equal((await state()).fileRequest, null);
  const next = (await resolveFile('request')).issue.requestId;
  assert.notEqual(next, id);
  assert.notEqual((await decide({id,accept:true})).status, 200);
  assert.equal((await state()).fileRequest.id, next);
  assert.deepEqual((await decide({id:next,accept:true})).data, {ok:true});
  assert.equal((await state()).fileRequest, null);
  assert.notEqual((await decide({id:next,accept:true})).status, 200);
  const { artifact } = await resolveFile('poll', next);
  const result = await rpc('file.read', { threadId, artifactId:artifact.id, offset:0 });
  assert.equal(Buffer.from(result.data, 'base64').toString(), source);
  assert.equal((await state()).mobileOnline, true);
});

test('paired phone directly opens only a fresh assistant link with no desktop request, scoped to this connection, thread and version', async t => {
  const { f, config, companion, state, ask, manager } = await desktop(t);
  const { cwd, name, path, source, link } = sampleDocument(t);
  const threadId = 'direct-open', thread = { id:threadId, cwd, hostId:'local' };
  const answer = { id:'answer', role:'assistant', text:'[核对原件](' + link + ')' };
  let messages = [answer], reads = 0;
  companion.adapter.call = async (action, args) => {
    assert.equal(action, 'thread.read');
    assert.equal(args.threadId, threadId);
    reads++;
    return { thread, messages };
  };
  const { rpc, capabilities, reconnect } = await phone(f, config);
  assert.equal(capabilities['file.directOpen'], true);
  const check = { threadId, link, access:'check' };
  const open = { ...check, access:'open' };
  assert.equal((await rpc('file.resolve', check)).issue.code, 'approval_required');
  assert.deepEqual((await rpc('thread.read', { threadId })).artifacts, []);
  assert.equal((await state()).fileRequest, null);

  // The cached answer still links the PDF. The current transcript has only
  // the user's copy and an assistant link to another file with the same name.
  const cachedReads = reads;
  messages = [{ ...answer, id:'question', role:'user' },
    { ...answer, text:answer.text.replace(link, link.replace(/[^/]+$/, 'other/$&')) }];
  assert.equal((await rpc('file.resolve', open)).issue.code, 'unlinked');
  assert.equal(reads, cachedReads + 1);
  assert.equal((await state()).fileRequest, null);

  messages = [answer];
  const { artifact } = await rpc('file.resolve', open);
  assert.equal(reads, cachedReads + 2);
  assert.equal(artifact.name, name);
  assert.equal(artifact.path, path);
  assert.equal(artifact.size, Buffer.byteLength(source));
  assert.equal((await state()).fileRequest, null);
  assert.equal((await ask(manager, '/api/status', config.managerToken)).data.fileRequest, null);
  const read = { threadId, artifactId:artifact.id, offset:0 };
  const result = await rpc('file.read', read);
  assert.equal(result.done, true);
  assert.equal(Buffer.from(result.data, 'base64').toString(), source);
  assert.deepEqual((await rpc('file.resolve', check)).artifact, artifact);
  await assert.rejects(rpc('file.read', { ...read, threadId:'different' }), /授权/);

  // Even an already opened document must not satisfy a new tap from history.
  messages = [];
  assert.equal((await rpc('file.resolve', open)).issue.code, 'unlinked');
  messages = [answer];
  const next = await reconnect();
  await assert.rejects(next.rpc('file.read', read), /授权/);
  assert.equal((await next.rpc('file.resolve', check)).issue.code, 'approval_required');
  const reopened = (await next.rpc('file.resolve', open)).artifact;
  assert.notEqual(reopened.id, artifact.id);
  writeFileSync(path, source + '\nupdated');
  await assert.rejects(next.rpc('file.read', { ...read, artifactId:reopened.id }), /变化/);
  assert.equal((await state()).fileRequest, null);
});

test('the shared review card isolates stale controls, preserves the scroll position and expires without consent', async () => {
  const html = readFileSync(new URL('../src/web/manager.html', import.meta.url), 'utf8');
  const script = html.split('/* FILE_REVIEW_SCRIPT */')[1].split('/* END_FILE_REVIEW_SCRIPT */')[0];
  const nodes = new Map(), decisions = [];
  let now = 10000, tick, finish, refreshes = 0;
  function element(id) {
    return {
      hidden:false, textContent:'', scrollTop:0, clientHeight:120, scrollHeight:120,
      setAttribute() {}, toggleAttribute() {}, cloneNode() { return element(id); },
      replaceWith(next) { nodes.set(id, next); }
    };
  }
  const byId = id => nodes.get('file-' + id);
  for (const [,id] of html.matchAll(/id="(file-[a-z-]+)"/g)) nodes.set(id, element(id));
  const review = runInNewContext(script + '\ncreateFileReview(api,refresh)', {
    document:{ getElementById:id => nodes.get(id) }, window:{ addEventListener() {} },
    Date:{now:() => now}, setInterval(fn) { tick = fn; }, clearInterval() {},
    setTimeout() {}, clearTimeout() {}, refresh() { refreshes++; },
    api(path, body) {
      decisions.push([path, body.id, body.accept]);
      return new Promise(resolve => { finish = resolve; });
    }
  });
  const file = {id:'first',name:'示例\u202e.pdf',path:'/资料/\n<script>example.pdf',threadTitle:'合同\r\n核对',size:10,expiresAt:now+120000};
  byId('details').scrollHeight = 300;
  review.display(file, review.epoch);
  assert.equal(byId('request').hidden, false);
  assert.equal(byId('name').textContent, '示例〔U+202E〕.pdf');
  assert.equal(byId('path').textContent, '/资料/〔U+000A〕<script>example.pdf');
  assert.equal(byId('thread').textContent, '合同〔U+000D〕〔U+000A〕核对');
  assert.equal(byId('warning').hidden, false);
  assert.equal(byId('countdown').textContent, '剩余 2:00');
  assert.equal(byId('allow').disabled, true);
  await byId('allow').onclick();
  assert.equal(decisions.length, 0);
  byId('details').scrollTop = 180;
  byId('details').onscroll();
  assert.equal(byId('allow').disabled, false);
  const first = byId('allow');
  review.display({ ...file }, review.epoch);
  assert.equal(byId('details').scrollTop, 180);
  assert.equal(byId('allow'), first);
  byId('fold').onclick();
  assert.equal(byId('body').hidden, true);
  review.display({ ...file,id:'next' }, review.epoch);
  assert.equal(byId('body').hidden, false);
  assert.equal(byId('details').scrollTop, 0);
  await first.onclick();
  assert.equal(decisions.length, 0);
  const stale = review.epoch;
  const pending = byId('reject').onclick();
  await byId('reject').onclick();
  assert.deepEqual(decisions, [['/api/file/decision', 'next', false]]);
  finish({ok:true});
  await pending;
  assert.equal(refreshes, 1);
  review.display(file, stale);
  assert.equal(byId('request').hidden, true);
  byId('details').scrollHeight = 120;
  review.display({ ...file, id:'stale', size:null }, review.epoch);
  assert.equal(byId('allow').disabled, true);
  review.display({ ...file, id:'last' }, review.epoch);
  assert.equal(byId('allow').disabled, false);
  now += 120001;
  tick();
  await byId('allow').onclick();
  assert.equal(byId('request').hidden, true);
  assert.equal(byId('path').textContent, '');
  assert.equal(decisions.length, 1);
});

test('encrypted image reads reuse a current project link, bound chunks and recheck file identity',async t=>{
  const {f,config,companion}=await desktop(t);
  const {cwd}=sampleDocument(t), threadId='photo';
  const data=Buffer.alloc(640*1024,5), path=resolve(cwd,'图片.png');
  writeFileSync(path,data);
  let calls=0;
  companion.adapter.call=async()=>{calls++;return {thread:{id:threadId,cwd},messages:[{id:'a',role:'assistant',text:'[图片](图片.png)'}]};};
  const {rpc,capabilities}=await phone(f,config);
  assert.equal(capabilities['file.largeChunks'],true);
  assert.equal(capabilities['file.revalidate'],true);
  const photo=(await rpc('thread.read',{threadId})).artifacts[0];
  const args={threadId,artifactId:photo.id};
  const open={threadId,link:'图片.png',access:'open'};
  assert.deepEqual((await rpc('file.resolve',open)).artifact,photo);
  assert.equal(calls,1);
  assert.equal((await rpc('file.read',args)).nextOffset,192*1024);
  const first=await rpc('file.read',{...args,maxBytes:512*1024});
  assert.equal(first.nextOffset,512*1024);
  assert.equal(first.done,false);
  const end=await rpc('file.read',{...args,maxBytes:512*1024,offset:first.nextOffset});
  assert.deepEqual(Buffer.concat([first,end].map(part=>Buffer.from(part.data,'base64'))),data);
  assert.deepEqual(await rpc('file.read',{...args,verifyOnly:true}),{verified:true,total:data.length});
  await assert.rejects(rpc('file.read',{...args,verifyOnly:true,threadId:'other'}),/授权/);
  await assert.rejects(rpc('file.read',{...args,maxBytes:9999999}),/分块/);
  writeFileSync(path,'new data');
  await assert.rejects(rpc('file.read',{...args,verifyOnly:true}),/变化/);
  assert.notEqual((await rpc('file.resolve',open)).artifact.id,photo.id);
  assert.equal(calls,2);
});

test('desktop control refusal survives encrypted response and status lookup without exposing private details',async t=>{
  const {f,config,companion}=await desktop(t);
  const {rpc}=await phone(f,config);
  let count=0;
  companion.adapter.call=async()=>{count++;throw Object.assign(new Error('对话控制连接不可用'),{notSubmitted:true,controlState:'running',desktopPlatform:'darwin',detail:'private'});};
  const id=randomUUID();
  const response=await rpc('thread.settings.update',{threadId:'photo',model:'gpt-5'},id,true);
  const info={errorCode:'ORIGINAL_THREAD_UNAVAILABLE',controlState:'running',desktopPlatform:'darwin'};
  assert.deepEqual(response.result,info);
  assert.deepEqual(await rpc('command.status',{id,action:'thread.settings.update',args:{threadId:'photo',model:'gpt-5'}}),{...info,error:response.error,state:'rejected'});
  assert.deepEqual((await rpc('thread.settings.update',{threadId:'photo',model:'gpt-5'},id,true)).result,info);
  assert.equal(count,1);
});
