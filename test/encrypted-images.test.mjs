import test from 'node:test';
import assert from 'node:assert/strict';
import {EventEmitter,once} from 'node:events';
import {randomUUID} from 'node:crypto';
import {readFileSync} from 'node:fs';
import WebSocket from 'ws';
import {fixture} from './support/connector-fixture.mjs';
import {CipherChannel,secret,digest} from '../src/protocol.mjs';
import {StandaloneAdapter} from '../src/standalone-adapter.mjs';

test('actual encrypted companion routes multi-chunk images and text into one adapter call, with replay protection',async t=>{
  const f=await fixture();t.after(()=>f.close());const {paths,config}=await f.enroll('encrypted-images');const mobileToken=secret();
  await f.call('/api/pair',{hostId:config.hostId,pairCode:config.pairCode,mobileToken});
  await f.call('/api/pair/decision',{hostId:config.hostId,fingerprint:digest(mobileToken).slice(0,12),accept:true},config.desktopToken);
  const {adapter}=await f.companion(config,paths);const calls=[];adapter.call=async(action,args)=>{calls.push({action,args});return{submitted:true}};
  const ws=new WebSocket(config.relay.replace('https:','wss:')+'/relay',{ca:config.caCert,headers:{Authorization:`Bearer ${mobileToken}`,'X-Pocket-Host':config.hostId,'X-Pocket-Role':'mobile'}});f.sockets.push(ws);
  const codec=new CipherChannel(config.key,config.hostId,'mobile'),channel=randomUUID(),pending=new Map();
  let helloResolve;const hello=new Promise(r=>helloResolve=r);
  ws.on('message',bytes=>{const raw=JSON.parse(bytes);if(raw.v!==1)return;const payload=codec.decrypt(raw);if(payload.type==='hello')helloResolve();if(payload.type==='response'){const p=pending.get(payload.id);if(p){clearTimeout(p.timer);pending.delete(payload.id);payload.error?p.reject(Error(payload.error)):p.resolve(payload.result)}}});
  await once(ws,'open');ws.send(JSON.stringify(codec.encrypt({type:'hello',channel,sentAt:Date.now()})));await hello;
  const request=(action,args,id=randomUUID())=>new Promise((resolve,reject)=>{const timer=setTimeout(()=>reject(Error('test request timeout')),5000);pending.set(id,{resolve,reject,timer});ws.send(JSON.stringify(codec.encrypt({type:'request',channel,sentAt:Date.now(),action,args,id})));});
  const bytes=Buffer.alloc(400*1024,42);Buffer.from('89504e470d0a1a0a','hex').copy(bytes);const uploadId=randomUUID();
  await request('image.upload.start',{uploadId,threadId:'qa',mime:'image/png',size:bytes.length,sha256:digest(bytes)});
  for(let offset=0;offset<bytes.length;offset+=192*1024)await request('image.upload.chunk',{uploadId,offset,data:bytes.subarray(offset,offset+192*1024).toString('base64')});
  await request('image.upload.finish',{uploadId});const id=randomUUID(),args={threadId:'qa',text:'one image and text',imageUploadIds:[uploadId],imagePaths:['/must-never-reach-adapter']};
  await request('message.send',args,id);await request('message.send',args,id);
  const messages=calls.filter(c=>c.action==='message.send');assert.equal(messages.length,1);assert.equal(messages[0].args.text,args.text);assert.equal(messages[0].args.clientUserMessageId,id);assert.equal(messages[0].args.imagePaths.length,1);assert(readFileSync(messages[0].args.imagePaths[0]).equals(bytes));
  const beforeReceipts=calls.length;
  assert.deepEqual(await request('command.status',{id,action:'message.send',args}),{state:'done',result:{submitted:true}});
  assert.deepEqual(await request('command.status',{id:randomUUID(),action:'message.send',args}),{state:'not_found'});
  assert.equal(calls.length,beforeReceipts,'receipt queries never invoke a desktop command');
  await assert.rejects(request('command.status',{id,action:'message.send',args:{...args,text:'changed'}}),/不同操作/);
  await assert.rejects(request('message.send',{threadId:'other',text:'not this chat',imageUploadIds:[uploadId]}),/不属于/);
  const fileId=randomUUID(),content=Buffer.alloc(400*1024,65);
  await request('file.upload.start',{uploadId:fileId,threadId:'qa',name:'report.txt',mime:'text/plain',size:content.length,sha256:digest(content)});
  for(let offset=0;offset<content.length;offset+=192*1024)await request('file.upload.chunk',{uploadId:fileId,offset,data:content.subarray(offset,offset+192*1024).toString('base64')});
  await request('file.upload.finish',{uploadId:fileId});const fileCommand=randomUUID();const fileArgs={threadId:'qa',text:'review attached',fileUploadIds:[fileId],files:[{name:'forged',path:'/private/forged'}]};
  await request('message.send',fileArgs,fileCommand);await request('message.send',fileArgs,fileCommand);
  const fileMessages=calls.filter(c=>c.action==='message.send'&&c.args.clientUserMessageId===fileCommand);assert.equal(fileMessages.length,1);assert.equal(fileMessages[0].args.files[0].name,'report.txt');assert(readFileSync(fileMessages[0].args.files[0].path).equals(content));
  await assert.rejects(request('message.send',{threadId:'other',text:'',fileUploadIds:[fileId]}),/不属于/);

  // Keep the actual companion, encrypted relay, upload store and queue adapter.
  // Simulate only the local Codex server that receives the queued submission.
  const server=new EventEmitter(),queue=[],items=[];
  server.close=()=>{};
  server.request=async(method,params)=>{
    if(method==='thread/read')return {thread:{id:'qa',status:{type:'active'},turns:[{id:'running',status:'inProgress',items}]}};
    if(method==='thread/queue/list')return {data:structuredClone(queue)};
    if(method==='thread/queue/add') {
      const queuedSubmission={...params,id:randomUUID()};
      queue.push(queuedSubmission);
      return {queuedSubmission};
    }
    assert.fail(method);
  };
  const standalone=new StandaloneAdapter({server,sharedDesktop:false,catalog:false});
  standalone.ready=true;standalone.ownedThreads.add('qa');t.after(()=>standalone.close());
  adapter.call=(action,params)=>standalone.call(action,params);
  const receipt=await request('message.submit',{threadId:'qa',mode:'queue',expectedTurnId:'running',text:'',imageUploadIds:[uploadId]});
  assert.equal(receipt.queued,true);
  const page=await request('thread.read',{threadId:'qa'});
  const image=page.messages.at(-1).attachments[0];
  assert.equal(image.available,true);
  assert.equal(image.path,'pocket-image:'+image.id);
  assert.ok(!JSON.stringify(page).includes(uploadId));
  const file={threadId:'qa',artifactId:image.id}, chunks=[];
  for(let offset=0;offset<bytes.length;) {
    const part=await request('file.read',{...file,offset});
    assert.ok(part.nextOffset>offset);offset=part.nextOffset;
    chunks.push(Buffer.from(part.data,'base64'));
  }
  assert.deepEqual(Buffer.concat(chunks),bytes);
  queue[0].input=[{type:'image',url:'data:image/png;base64,'+bytes.toString('base64')}];
  const converted=await request('thread.read',{threadId:'qa'});
  assert.equal(converted.messages.at(-1).attachments?.[0]?.id,image.id);
  assert.equal(JSON.stringify(converted).includes('base64,'),false);
  assert.deepEqual(await request('file.read',{...file,verifyOnly:true}),{verified:true,total:bytes.length});
  items.push({id:'accepted',type:'userMessage',clientId:queue[0].clientUserMessageId,content:queue[0].input});
  queue.length=0;
  const accepted=await request('thread.read',{threadId:'qa'});
  assert.equal(accepted.messages.length,1);
  assert.equal(accepted.messages[0].type,'userMessage');
  assert.equal(JSON.stringify(accepted).includes('base64,'),false);
  const saved=accepted.messages[0].attachments[0];
  assert.deepEqual(await request('file.read',{threadId:'qa',artifactId:saved.id,verifyOnly:true}),{verified:true,total:bytes.length});
  await assert.rejects(request('file.read',file),/当前会话/);
});
