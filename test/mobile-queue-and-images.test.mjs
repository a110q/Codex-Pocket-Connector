import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { resolve } from 'node:path';
import { randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { CommandLedger, FileAccess } from '../src/companion.mjs';
import { StandaloneAdapter } from '../src/standalone-adapter.mjs';
import { normalizeSnapshot } from '../src/desktop-adapter.mjs';
import { HistoryStore } from '../src/history.mjs';
import { validateCommand } from '../src/protocol.mjs';

test('tool pictures survive compact history, can be read in chunks and never grant an upload exception', () => {
  const cwd = resolve('android/app/src/androidTest/assets'), path = resolve(cwd,'desktop-attachment.jpg');
  const view = {type:'imageView',id:'v',path};
  const records = [view,{type:'imageGeneration',id:'g',savedPath:path},{...view,id:'m',path:resolve(cwd,'丢失.jpg')},
    {...view,id:'u',path:'https://example.invalid/test.jpg'},{...view,id:'n',path:resolve('package.json')}];
  const page = (root, files) => new HistoryStore().put(files.decorate(normalizeSnapshot({id:'qa', cwd:root, turns:[{id:'t',items:records}]})));
  const files = new FileAccess(), snapshot = page(cwd,files), [a,b,missing,url,nonimage] = snapshot.messages;
  assert.equal(a.attachments[0].available,true); assert.equal(b.attachments[0].id,a.attachments[0].id);
  assert.ok(a.hasDetail); assert.equal(a.role,'tool'); assert.equal(missing.attachments[0].available,false);
  assert.equal(url.attachments,undefined); assert.equal(nonimage.attachments,undefined);
  const artifactId = a.attachments[0].id;
  const data = [];
  for(let offset=0;;) {
    const part = files.read({threadId:'qa',artifactId,offset}); data.push(Buffer.from(part.data,'base64'));
    if (part.done) break;
    offset = part.nextOffset;
  }
  assert.deepEqual(Buffer.concat(data),readFileSync(path));
  assert.throws(()=>files.read({threadId:'other',artifactId}));
  const outside = new FileAccess();
  assert.equal(page(resolve('test'),outside).messages[0].attachments[0].available,false);
  assert.throws(()=>outside.read({threadId:'qa',artifactId}));
});

function fixture(t) {
  const server = new EventEmitter(); server.close=()=>{};
  const adapter = new StandaloneAdapter({server,sharedDesktop:false,catalog:false}); adapter.ready=true; adapter.ownedThreads.add('qa');
  const ledger = new CommandLedger(':memory:'); t.after(()=>{adapter.close();ledger.close()});
  const thread = {id:'qa',status:{type:'active'},historyMode:'paginated',turns:[{id:'run',status:'inProgress',items:[]}]};
  const row = {id:'q',clientUserMessageId:'client',input:[{type:'text',text:'原消息',text_elements:[]}]};
  const queue = [row]; const writes=[];
  server.pages=async()=>structuredClone(thread.turns);
  server.request=async(method,p)=>{
    if(method==='thread/read') return {thread:structuredClone(thread)};
    if(method==='thread/queue/list')return {data:structuredClone(queue)};
    writes.push({method,p});
    if(method==='thread/queue/update'){row.input=p.input;return{queuedSubmission:structuredClone(row)}}
    if(method==='thread/queue/delete')return {deleted:!!queue.shift()};
    if(method==='turn/steer')return{turnId:p.expectedTurnId};
    if(method==='thread/fork')return {thread:{id:'side',attachedToThreadId:p.threadId}};
    assert.fail(method);
  };
  const read=async()=>new HistoryStore().put(await adapter.readThread({threadId:'qa'})).messages.at(-1);
  const command=(message,operation,extra={})=>({id:randomUUID(),action:'queue.manage',sentAt:Date.now(),args:{threadId:'qa',queuedSubmissionId:'q',operation,version:message.queueVersion,...extra}});
  const run=op=>ledger.run(validateCommand(op),()=>adapter.call(op.action,op.args));
  return {server,thread,writes,row,queue,read,run,command,adapter};
}

test('editing reads back the same queue entry; stale edits, empty edits and consumed rows cannot remove anything',async t=>{
  const {read,run,command,row,queue,writes}=fixture(t);
  row.responsesapiClientMetadata={internal:'private context'};
  const first=await read(); assert.ok(!JSON.stringify(first).includes('private context'));
  assert.throws(()=>run(command(first,'edit',{text:'  '})));
  assert.equal((await run(command(first,'edit',{text:'已修改'}))).edited,true);
  assert.equal((await read()).text,'已修改'); assert.equal(row.responsesapiClientMetadata.internal,'private context');
  await assert.rejects(run(command(first,'remove')),{notSubmitted:true});
  const next=await read(); queue.length=0; await assert.rejects(run(command(next,'remove')),{notSubmitted:true});
  assert.deepEqual(writes.map(w=>w.method),['thread/queue/update']);
});

test('steer takes the original message out exactly once and never starts a second turn',async t=>{
  const {read,run,command,writes,queue}=fixture(t);
  const first=await read(); const op=command(first,'steer',{expectedTurnId:'run'});
  await assert.rejects(run(command(first,'steer',{expectedTurnId:'stale'})),{notSubmitted:true});
  for(const result of await Promise.all([run(op),run(op)]))assert.ok(result.steered);
  assert.equal(queue.length,0); assert.deepEqual(writes.map(w=>w.method),['thread/queue/delete','turn/steer']);
  assert.equal(writes[1].p.clientUserMessageId,'client'); assert.equal(writes[1].p.expectedTurnId,'run');
});

test('an intervening task change after confirmed removal is reported, not re-sent',async t=>{
  const {server,thread,read,run,command,writes}=fixture(t); const request=server.request;
  server.request=async(m,p)=>{const r=await request(m,p);if(m==='thread/queue/delete')thread.turns[0].id='next';return r};
  const result=await run(command(await read(),'steer',{expectedTurnId:'run'}));
  assert.deepEqual(result,{threadId:'qa',removed:true,steered:false}); assert.equal(writes.length,1);
});

test('side chat is attached and keeps the original queued; complex inputs never become editable text',async t=>{
  const {row,read,run,command,writes,queue}=fixture(t);
  const result=await run(command(await read(),'side')); assert.equal(result.sideThreadId,'side');
  assert.equal(writes[0].p.attachToSource,true); assert.equal(queue.length,1);
  row.input.push({type:'localImage',path:'/private/image.png'});
  const photo=await read(); assert.deepEqual(photo.queueActions,['remove']);
  await assert.rejects(run(command(photo,'edit',{text:'x'})),{notSubmitted:true});
  assert.equal((await run(command(photo,'remove'))).removed,true);assert.equal(queue.length,0);
  assert.deepEqual(writes.map(w=>w.method),['thread/fork','thread/queue/delete']);
});

test('queued project photos can be read and editing one text part preserves original image positions and details',async t=>{
  const {row,thread,adapter,run,command,writes}=fixture(t);
  thread.cwd=resolve('android/app/src/androidTest/assets');
  const image={type:'localImage',path:resolve(thread.cwd,'desktop-attachment.jpg'),detail:'original'};
  row.input.unshift(image);
  const files=new FileAccess();
  const page=async()=>new HistoryStore().put(files.decorate(await adapter.readThread({threadId:'qa'}))).messages.at(-1);
  const first=await page();
  assert.equal(first.queueImageCount,1);
  assert.deepEqual(first.queueActions,['remove','edit']);
  const [photo]=first.attachments;
  assert.equal(photo.available,true);
  assert.equal(photo.mime,'image/jpeg');
  assert.ok(files.read({threadId:'qa',artifactId:photo.id,offset:0}).data.length>0);
  await assert.rejects(run(command(first,'steer',{expectedTurnId:'run'})),{notSubmitted:true});
  await assert.rejects(run(command(first,'side')),{notSubmitted:true});
  assert.equal((await run(command(first,'edit',{text:'修改说明'}))).edited,true);
  assert.deepEqual(row.input,[image,{type:'text',text:'修改说明',text_elements:[]}]);
  const updated=await page();assert.equal(updated.attachments[0].id,photo.id);
  assert.equal(updated.text,'修改说明');assert.equal(writes.length,1);
  row.input[1].text_elements=[{byteRange:{start:0,end:3}}];
  assert.deepEqual((await page()).queueActions,['remove']);
});

test('queued images never act as explicit uploads; private paths and inline content stay on the computer',async t=>{
  const {row,thread,adapter}=fixture(t); thread.cwd=resolve('test');
  const path=resolve('android/app/src/androidTest/assets/desktop-attachment.jpg');
  row.input.push({type:'localImage',path},{type:'image',url:'data:image/jpeg;base64,privateContent'});
  const files=new FileAccess();
  const page=new HistoryStore().put(files.decorate(await adapter.readThread({threadId:'qa'})));
  const queued=page.messages.at(-1);assert.equal(queued.queueImageCount,2);
  assert.deepEqual(queued.queueActions,['remove']);assert.equal(queued.attachments,undefined);
  assert.ok(!JSON.stringify(page).includes(path));assert.ok(!JSON.stringify(page).includes('privateContent'));
  const forged={...queued,attachments:[{type:'image',path}]};
  const reread=files.decorate({thread,messages:[forged]});
  assert.equal(reread.artifacts.length,0);assert.equal(reread.messages[0].attachments[0].available,false);
  assert.equal(files.files.size,0);
});

test('a stale queue menu cannot alter an archived thread or attach unrelated inputs',async t=>{
  const {thread,read,run,command,writes}=fixture(t);
  const first=await read();
  assert.throws(()=>run(command(first,'remove',{text:'extra'})));
  assert.throws(()=>run(command(first,'edit',{text:'x',imageUploadIds:[]})));
  thread.archived=true;
  await assert.rejects(run(command(first,'edit',{text:'changed'})),{notSubmitted:true});
  await assert.rejects(run(command(first,'remove')),{notSubmitted:true});
  assert.equal(writes.length,0);
});
