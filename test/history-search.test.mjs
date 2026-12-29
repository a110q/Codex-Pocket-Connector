import test from 'node:test';
import assert from 'node:assert/strict';
import { HistoryStore } from '../src/history.mjs';
import { normalizeSnapshot } from '../src/desktop-adapter.mjs';
import { validateCommand, MUTATIONS, MAX_FRAME } from '../src/protocol.mjs';
import { randomUUID } from 'node:crypto';
import { searchSnapshot } from './support/search-fixture.mjs';

test('search finds unloaded historical messages and text beyond the 4000-character phone excerpt', () => {
  const store = new HistoryStore(), full = searchSnapshot(), tail = store.put(full);
  assert(!tail.messages.some(m => m.order === 3));
  for (const [query, order, mode] of [['蓝鲸',3,'text'],['深处关键词',25,'text'],['工具深层证据',28,'detail'],['[a+b].*',25,'text'],['🦊',25,'text']]) {
    const result = store.search({ threadId: full.thread.id, query });
    assert.equal(result.total,1); assert.equal(result.complete,true); assert.equal(result.searchedRecords,164);
    const hit = result.results[0]; assert.equal(hit.order,order); assert.equal(hit.mode,mode);
    assert.equal(hit.snippet.slice(hit.matchStart,hit.matchEnd),query);
    const context=full.messages[order][mode].slice(hit.contextOffset,hit.offset);
    assert(context.length<=161);assert(context.split('\n').length<=3);
    const located=store.page({threadId:full.thread.id,around:hit.key});
    assert(located.messages.some(m=>m.key===hit.key)); assert.equal(located.history.hasLater,true);
    const chunk=store.read({threadId:full.thread.id,messageKey:hit.key,mode,version:hit.version,offset:hit.contextOffset});
    assert(chunk.text.includes(query)); assert(Buffer.byteLength(JSON.stringify(result))<MAX_FRAME);
  }
});

test('results paginate exactly once and changed query, content or host invalidates a cursor', () => {
  const store=new HistoryStore(), full=searchSnapshot();store.put(full);
  const args={threadId:full.thread.id,query:'记录'}, first=store.search(args), collected=[...first.results];let page=first;
  assert.equal(page.results.length,40);
  while(page.nextCursor){page=store.search({...args,cursor:page.nextCursor});collected.push(...page.results)}
  assert.equal(collected.length,161);assert.equal(new Set(collected.map(m=>m.key)).size,161); // 164 records minus the three special messages.
  assert.throws(()=>store.search({...args,query:'历史',cursor:first.nextCursor}),/重新搜索/);
  store.put({...full,thread:{...full.thread,hostId:'other'}});
  assert.throws(()=>store.search({...args,hostId:'other',cursor:first.nextCursor}),/重新搜索/);
  store.put({...full,messages:full.messages.map(m=>m.order===150?{...m,text:'记录内容已经更新'}:m)});
  assert.throws(()=>store.search({...args,cursor:first.nextCursor}),/重新搜索/);
});

test('search excerpts and originals keep Unicode pairs intact at arbitrary start and page boundaries', () => {
  const store=new HistoryStore(), text='x'.repeat(3999)+'🦊'+'a'.repeat(159)+'关键词'+'中文🦊'.repeat(8000);
  const page=store.put({thread:{id:'unicode'},historyComplete:true,messages:[{id:'m',key:'t:m',turnId:'t',order:0,role:'assistant',text}]});
  assert.equal(page.messages[0].text,'x'.repeat(3999));
  const hit=store.search({threadId:'unicode',query:'关键词'}).results[0];
  let offset=hit.offset-160, output='';assert.equal(offset,4000);
  do {
    const chunk=store.read({threadId:'unicode',messageKey:hit.key,version:hit.version,offset});
    assert(chunk.text.isWellFormed());assert(chunk.nextOffset>offset);output+=chunk.text;offset=chunk.nextOffset;
    if(chunk.done)break;
  } while(true);
  assert.equal(output,text.slice(3999));
});

test('around, before and after form one continuous history and bounded pages', () => {
  const store=new HistoryStore(), full=searchSnapshot();store.put(full);
  const args={threadId:full.thread.id};const center=store.page({...args,around:'t:m80'}), records=[...center.messages];let page=center;
  while(page.history.hasEarlier){page=store.page({...args,before:page.history.before});records.unshift(...page.messages)}
  page=center;while(page.history.hasLater){page=store.page({...args,after:page.history.after});records.push(...page.messages);assert(Buffer.byteLength(JSON.stringify(page))<512*1024)}
  assert.deepEqual(records.map(m=>m.key),full.messages.map(m=>m.key));
  assert.equal(store.page({...args,around:'t:m0'}).messages[0].key,'t:m0');
  assert.equal(store.page({...args,around:'t:m163'}).history.hasLater,false);
  assert.throws(()=>store.page({...args,around:'missing'}),/位置已变化/);
  assert.throws(()=>store.page({...args,before:'t:m3',after:'t:m4'}),/位置无效/);
});

test('partial and shortened history is labelled, archived search works and private records stay excluded', () => {
  const store=new HistoryStore();store.put(searchSnapshot('partial'));
  assert.equal(store.search({threadId:'partial',query:'不存在'}).complete,false);
  const full=searchSnapshot('archived');full.messages[0].sourceTruncated=true;store.put(full);
  const archived=store.search({threadId:'archived',query:'归档证据'});assert.equal(archived.total,1);assert.equal(archived.complete,false);assert.equal(archived.truncatedRecords,1);
  store.put(normalizeSnapshot({id:'private-check',turns:[{id:'t',items:[{id:'u',type:'userMessage',content:[{type:'text',text:'Public NEEDLE'}]},{id:'r',type:'reasoning',summary:['公开摘要'],content:['PRIVATE_NEEDLE']},{id:'d',type:'developerMessage',text:'PRIVATE_NEEDLE'}]}]}));
  assert.equal(store.search({threadId:'private-check',query:'private_needle'}).total,0);
  assert.equal(store.search({threadId:'private-check',query:'public needle'}).total,1);
});

test('a new search refreshes cached history and cache eviction reloads the correct thread', async () => {
  const store=new HistoryStore(), full=searchSnapshot();store.put({...full,messages:[]});let loads=0;
  const load=async()=>{loads++;return full};const args={threadId:full.thread.id,query:'蓝鲸'};
  assert.equal((await store.access('thread.search',args,load)).total,1);assert.equal(loads,1);
  for(let i=0;i<5;i++)store.put(searchSnapshot(`other-${i}`));
  assert.equal((await store.access('thread.history',{threadId:full.thread.id,around:'t:m3'},load)).messages[3].key,'t:m3');
  assert.equal(loads,2);
  await assert.rejects(store.access('thread.search',{...args,threadId:'wrong'},load),/身份不匹配/);
  assert.equal(store.loading.size,0);
});

test('search is read-only and rejects invalid terms or malformed pagination', () => {
  const command={id:randomUUID(),sentAt:Date.now(),action:'thread.search',args:{threadId:'qa',query:'中文'}};
  assert.equal(validateCommand(command),command);assert(!MUTATIONS.has(command.action));
  for(const args of [{query:'x'},{threadId:'qa',query:' '},{threadId:'qa',query:'x'.repeat(257)},{threadId:'qa',query:'x',cursor:{version:'v',offset:-1}}])assert.throws(()=>validateCommand({...command,args}));
});
