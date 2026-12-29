import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { randomUUID } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import { existsSync } from 'node:fs';
import WebSocket from 'ws';
import { fixture } from './support/connector-fixture.mjs';
import { searchSnapshot } from './support/search-fixture.mjs';
import { CipherChannel, digest, secret } from '../src/protocol.mjs';

const until=async(condition)=>{const end=Date.now()+5000;while(!condition()){assert(Date.now()<end,'Timed out waiting for encrypted search');await new Promise(r=>setTimeout(r,10))}};
test('authorized encrypted search routes only to its computer, reads old originals and never writes a command',async()=>{
  const f=await fixture();let db;
  try{
    const computers=[];
    for(const name of ['甲','乙']){
      const c=await f.enroll(name),{adapter}=await f.companion(c.config,c.paths);c.phone=secret();c.adapter=adapter;computers.push(c);
      adapter.call=async(action,args)=>{adapter.calls.push(action);assert.equal(action,'thread.read');return searchSnapshot(args.threadId,args.hostId,name)};
      await f.call('/api/pair',{hostId:c.config.hostId,pairCode:c.config.pairCode,mobileToken:c.phone});
      await f.call('/api/pair/decision',{hostId:c.config.hostId,fingerprint:digest(c.phone).slice(0,12),accept:true},c.config.desktopToken);
    }
    const [a,b]=computers;const codec=new CipherChannel(a.config.key,a.config.hostId,'mobile'),channel=randomUUID(),received=[];
    const ws=new WebSocket(f.defaults.relay.replace('https:','wss:')+'/relay',{ca:f.defaults.caCert,headers:{Authorization:`Bearer ${a.phone}`,'X-Pocket-Host':a.config.hostId,'X-Pocket-Role':'mobile'}});f.sockets.push(ws);
    const send=payload=>ws.send(JSON.stringify(codec.encrypt({...payload,channel})));
    ws.on('message',raw=>{const frame=JSON.parse(raw);if(frame.type==='status'){if(frame.peerOnline)send({type:'hello',sentAt:Date.now()})}else received.push(codec.decrypt(frame))});
    await until(()=>received.some(r=>r.type==='hello'));assert.equal(received.find(r=>r.type==='hello').capabilities['thread.search'],true);
    const rpc=async(action,args)=>{const id=randomUUID();send({type:'request',id,action,args,sentAt:Date.now()});await until(()=>received.some(r=>r.id===id));const response=received.find(r=>r.id===id);assert(!response.error,response.error);return response.result};
    const found=await rpc('thread.search',{threadId:'search-qa',query:'电脑甲专属'});assert.equal(found.total,1);assert.equal((await rpc('thread.search',{threadId:'search-qa',query:'电脑乙专属'})).total,0);
    assert.equal(b.adapter.calls.length,0);
    const long=await rpc('thread.search',{threadId:'archived',query:'深处关键词'}),hit=long.results[0];
    for(let i=0;i<8;i++)a.adapter.emit('event',{type:'thread.updated',threadId:'background-'+i,data:searchSnapshot('background-'+i)});
    const page=await rpc('thread.history',{threadId:'archived',around:hit.key});assert(page.messages.some(m=>m.key===hit.key));
    const original=await rpc('message.read',{threadId:'archived',messageKey:hit.key,mode:hit.mode,version:hit.version,offset:hit.offset});assert(original.text.startsWith('深处关键词'));
    const bad=new WebSocket(f.defaults.relay.replace('https:','wss:')+'/relay',{ca:f.defaults.caCert,headers:{Authorization:`Bearer ${a.phone}`,'X-Pocket-Host':b.config.hostId,'X-Pocket-Role':'mobile'}});f.sockets.push(bad);bad.on('error',()=>{});
    const [,response]=await once(bad,'unexpected-response');assert.equal(response.statusCode,401);response.resume();bad.terminate();
    db=new DatabaseSync(f.dbPath,{readOnly:true});const rows=db.prepare('SELECT id,mobile_hash FROM hosts').all();
    assert.equal(rows.find(r=>r.id===a.config.hostId).mobile_hash,digest(a.phone));assert.equal(rows.find(r=>r.id===b.config.hostId).mobile_hash,digest(b.phone));db.close();db=null;
    const ledger=new DatabaseSync(a.paths.state+'/commands.sqlite',{readOnly:true});assert.equal(ledger.prepare('SELECT COUNT(*) AS n FROM commands').get().n,0);ledger.close();
    assert(a.adapter.calls.every(action=>action==='thread.read'));
  }finally{db?.close();await f.close()}
  assert.equal(existsSync(f.directory),false,'isolated accounts, grants and test databases removed');
});
