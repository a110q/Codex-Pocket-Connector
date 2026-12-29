// Loopback-only relay + real companion/history implementation. No user data.
import { mkdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import http from 'node:http';
import { fixture } from './connector-fixture.mjs';
import { digest, secret } from '../../src/protocol.mjs';
import { searchSnapshot } from './search-fixture.mjs';
const base=resolve('.private/mobile-batch3-20261211');mkdirSync(base,{recursive:true,mode:0o700});
const f=await fixture();const peers=[],profiles=[];const controlToken=secret();
for(const name of ['甲','乙']){
  const {config,paths}=await f.enroll('搜索验收电脑'+name),{adapter}=await f.companion(config,paths),mobileToken=secret();
  await f.call('/api/pair',{hostId:config.hostId,pairCode:config.pairCode,mobileToken});
  await f.call('/api/pair/decision',{hostId:config.hostId,fingerprint:digest(mobileToken).slice(0,12),accept:true},config.desktopToken);
  const snapshots=new Map();
  adapter.call=async(action,args)=>{
    if(action==='thread.read'){
      if(args.threadId==='error')throw Error('隔离测试：历史暂时不可读，请重试');
      if(args.threadId==='slow')await new Promise(r=>setTimeout(r,1200));
      const key=JSON.stringify([args.hostId??'local',args.threadId]);if(!snapshots.has(key))snapshots.set(key,searchSnapshot(args.threadId,args.hostId,name));return snapshots.get(key);
    }
    if(action==='threads.list')return{threads:['search-qa','archived','partial'].map(id=>searchSnapshot(id,'local',name).thread)};
    if(action==='projects.list')return{projects:[]};
    if(action==='models.list')return{models:[]};
    throw Error('Unsupported isolated test action');
  };
  peers.push({adapter,snapshots});profiles.push({relay:config.relay,hostId:config.hostId,key:config.key,pin:config.pin,mobileToken,approved:true,name:'搜索验收电脑'+name});
}
const control=http.createServer((req,res)=>{
  if(req.headers.authorization!==`Bearer ${controlToken}`){res.writeHead(401);res.end();return}
  const url=new URL(req.url,'http://localhost');
  if(req.method!=='POST'||url.pathname!=='/append'){res.writeHead(404);res.end();return}
  const peer=peers[0],key=JSON.stringify(['local','search-qa']),old=peer.snapshots.get(key)??searchSnapshot();
  const next={...old,revision:old.revision+1,messages:[...old.messages,{id:'live-'+old.revision,key:'t:live-'+old.revision,turnId:'t',order:old.messages.length,role:'assistant',type:'agentMessage',text:'刚收到的新回复，不应打断历史阅读。'}]};
  peer.snapshots.set(key,next);peer.adapter.emit('event',{type:'thread.updated',threadId:'search-qa',data:next});res.end(JSON.stringify({revision:next.revision,total:next.messages.length}));
});
await new Promise(r=>control.listen(0,'127.0.0.1',r));
writeFileSync(resolve(base,'search-fixture.json'),JSON.stringify({profiles,relayPort:new URL(profiles[0].relay).port,controlPort:control.address().port,controlToken,directory:f.directory}),{mode:0o600});
console.log('SEARCH_FIXTURE_READY');
for(const signal of ['SIGINT','SIGTERM'])process.once(signal,async()=>{await new Promise(r=>control.close(r));await f.close();console.log('SEARCH_FIXTURE_CLOSED');process.exit(0)});
