import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { resolve } from 'node:path';
import { randomUUID } from 'node:crypto';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync, renameSync, symlinkSync } from 'node:fs';
import { CommandLedger, FileAccess } from '../src/companion.mjs';
import { StandaloneAdapter } from '../src/standalone-adapter.mjs';
import { normalizeSnapshot } from '../src/desktop-adapter.mjs';
import { HistoryStore } from '../src/history.mjs';
import { digest, validateCommand } from '../src/protocol.mjs';
import { ImageUploads } from '../src/image-uploads.mjs';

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

function queuedUpload(t) {
  const {thread,adapter,row,queue}=fixture(t);
  const bytes=readFileSync(resolve('android/app/src/androidTest/assets/desktop-attachment.jpg'));
  mkdirSync('.private/tests',{recursive:true});
  const root=mkdtempSync(resolve('.private/tests/queued-'));
  const dir=resolve(root,'image-uploads');
  t.after(()=>rmSync(root,{recursive:true,force:true}));
  let peer=digest(randomUUID());
  const uploads=new ImageUploads(dir,()=>peer);
  const files=new FileAccess(undefined,uploads);
  const uploadId=randomUUID(), clientId=randomUUID();
  uploads.start({uploadId,threadId:'qa',size:bytes.length,mime:'image/jpeg',sha256:digest(bytes)});
  for(let offset=0;offset<bytes.length;offset+=192*1024) {
    uploads.chunk({uploadId,offset,data:bytes.subarray(offset,offset+192*1024).toString('base64')});
  }
  uploads.finish({uploadId});
  const [path]=uploads.resolve([uploadId],'qa',clientId);
  row.clientUserMessageId=clientId;
  row.input.push({type:'localImage',path});
  thread.cwd=resolve('test');
  const page=async(access=files)=>new HistoryStore().put(access.decorate(await adapter.readThread({threadId:'qa'})));
  return {files,bytes,queue,thread,row,path,uploadId,uploads,page,dir,root,peer,repair:()=>{peer=digest(randomUUID())}};
}

test('a queued phone upload is readable only in its message and can transition to normal history',async t=>{
  const {files,bytes,thread,row,path,page,dir,peer}=queuedUpload(t);
  const first=await page(), queued=first.messages.at(-1);
  assert.equal(queued.queueImageCount,1);
  assert.equal(queued.attachments?.length,1);
  const [image]=queued.attachments;
  assert.equal(image.available,true); assert.equal(image.mime,'image/jpeg');
  assert.equal(image.path,'pocket-image:'+image.id);
  assert.equal(first.artifacts.length,0);
  assert.ok(!JSON.stringify(first).includes(dir));assert.ok(!JSON.stringify(first).includes(peer));
  const args={threadId:'qa',artifactId:image.id};
  const chunks=[];
  for(let offset=0;offset<bytes.length;) {
    const part=files.read({...args,offset});
    assert.ok(part.nextOffset>offset);offset=part.nextOffset;
    chunks.push(Buffer.from(part.data,'base64'));
  }
  assert.deepEqual(Buffer.concat(chunks),bytes);
  assert.throws(()=>files.read({...args,threadId:'other'}));
  assert.throws(()=>files.read({...args,hostId:'other'}));
  const restarted=new FileAccess(undefined,new ImageUploads(dir,()=>peer));
  assert.equal((await page(restarted)).messages.at(-1).attachments[0].id,image.id);
  const clientId=row.clientUserMessageId;
  row.clientUserMessageId=randomUUID();
  assert.equal((await page()).messages.at(-1).attachments,undefined);
  assert.throws(()=>files.read(args));
  row.clientUserMessageId=clientId;
  assert.equal((await page()).messages.at(-1).attachments[0].id,image.id);
  thread.turns[0].items.push({type:'userMessage',id:'accepted',clientUserMessageId:clientId,content:[{type:'localImage',path}]});
  const accepted=await page();
  assert.equal(accepted.messages.length,1);assert.equal(accepted.messages[0].type,'userMessage');
  assert.equal(accepted.messages[0].attachments[0].available,true);
  assert.throws(()=>files.read(args));
});

test('queued phone previews expire on removal, disconnect, or a different pairing',async t=>{
  const {files,row,queue,page,repair,uploads,uploadId}=queuedUpload(t);
  const image=(await page()).messages.at(-1).attachments?.[0];
  assert.ok(image?.available);
  const args={threadId:'qa',artifactId:image.id};
  queue.length=0;await page();
  assert.throws(()=>files.read(args));
  queue.push(row);await page();files.resetDocuments();
  assert.throws(()=>files.read(args));
  await page();repair();
  assert.throws(()=>files.read(args));
  assert.equal((await page()).messages.at(-1).attachments,undefined);
  assert.throws(()=>uploads.resolve([uploadId],'qa',randomUUID()));
});

test('queued phone previews reject lookalike paths, symlinks and same-size replacements',async t=>{
  const {files,bytes,row,path,page}=queuedUpload(t);
  const image=(await page()).messages.at(-1).attachments?.[0];
  assert.ok(image?.available);
  const args={threadId:'qa',artifactId:image.id};
  row.input[1].path=resolve('test','..',path.split(/[\\/]/).at(-1));
  assert.equal((await page()).messages.at(-1).attachments,undefined);
  row.input[1].path=path;await page();
  renameSync(path,path+'.original');
  symlinkSync(path+'.original',path);
  assert.throws(()=>files.read(args));
  assert.equal((await page()).messages.at(-1).attachments,undefined);
  renameSync(path,path+'.link');writeFileSync(path,Buffer.alloc(bytes.length));
  assert.equal((await page()).messages.at(-1).attachments,undefined);
});

test('including the connector directory in a project never converts private uploads to project files',async t=>{
  const {thread,row,root,bytes,page,repair,uploads,uploadId}=queuedUpload(t);
  thread.cwd=root;
  mkdirSync(resolve(root,'.private'));
  const hidden=resolve(root,'.private','hidden.jpg');
  writeFileSync(hidden,bytes);
  row.input.push({type:'localImage',path:hidden});
  const result=await page();
  assert.equal(result.artifacts.length,0);
  assert.equal(result.messages.at(-1).attachments.length,1);
  assert.ok(!JSON.stringify(result.messages).includes(root));
  repair();
  assert.equal((await page()).messages.at(-1).attachments,undefined);
  assert.throws(()=>uploads.cancel({uploadId}),/配对/);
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

test('Codex inline queue images require exact bytes bound to this connection, message and original upload',async t=>{
  const {row,bytes,page,path,dir,peer,repair}=queuedUpload(t);
  const clientId=row.clientUserMessageId;
  const inline='data:image/jpeg;base64,'+bytes.toString('base64');
  row.input=[{type:'image',url:inline}];
  const first=await page();
  const image=first.messages.at(-1).attachments?.[0];
  assert.ok(image?.available);
  assert.equal(image.size,bytes.length);
  assert.ok(!JSON.stringify(first).includes('base64,'));
  const restarted=new FileAccess(undefined,new ImageUploads(dir,()=>peer));
  assert.equal((await page(restarted)).messages.at(-1).attachments[0].id,image.id);
  row.clientUserMessageId=randomUUID();
  assert.equal((await page()).messages.at(-1).attachments,undefined);
  row.clientUserMessageId=clientId;
  for (const url of [inline.slice(0,45)+'xx'+inline.slice(47), inline.replace('jpeg','png'), 'https://example.invalid/a.jpg', inline+'!']) {
    row.input=[{type:'image',url}];
    assert.equal((await page()).messages.at(-1).attachments,undefined);
  }
  row.input=[{type:'image',url:inline}];
  repair();
  assert.equal((await page()).messages.at(-1).attachments,undefined);
  renameSync(path,path+'.saved');writeFileSync(path,bytes);
  assert.equal((await page(restarted)).messages.at(-1).attachments,undefined);
});

test('an image-only submission survives dequeue and reopening without publishing inline data or reviving its queue grant',async t=>{
  const {files,bytes,thread,row,page,dir,peer,repair}=queuedUpload(t);
  const clientId=row.clientUserMessageId;
  row.input=[{type:'image',url:'data:image/jpeg;base64,'+bytes.toString('base64')}];
  const queued=(await page()).messages.at(-1).attachments[0];
  const item={type:'userMessage',id:'sent',clientId,content:row.input};
  thread.turns[0].items.push(item);
  const snapshot=normalizeSnapshot(thread);
  assert.ok(!JSON.stringify(snapshot).includes('base64,'));
  assert.ok(!snapshot.messages[0].detail.includes('base64,'));
  const sent=await page();
  assert.equal(sent.messages.length,1);
  const attachment=sent.messages[0].attachments[0];
  assert.equal(attachment.available,true);
  assert.notEqual(attachment.id,queued.id);
  assert.throws(()=>files.read({threadId:'qa',artifactId:queued.id}));
  assert.equal((await files.readAsync({threadId:'qa',artifactId:attachment.id,verifyOnly:true})).total,bytes.length);
  const restarted=new FileAccess(undefined,new ImageUploads(dir,()=>peer));
  assert.equal((await page(restarted)).messages[0].attachments[0].id,attachment.id);
  item.clientId=randomUUID();
  assert.ok(!(await page()).messages.find(m=>m.type==='userMessage')?.attachments);
  item.clientId=clientId;
  repair();
  assert.ok(!(await page()).messages[0]?.attachments);
  assert.throws(()=>files.read({threadId:'qa',artifactId:attachment.id}));
});
