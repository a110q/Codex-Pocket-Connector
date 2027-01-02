import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, realpathSync, renameSync, rmSync, symlinkSync, writeFileSync, truncateSync } from 'node:fs';
import { resolve } from 'node:path';
import { pathToFileURL } from 'node:url';
import { randomUUID } from 'node:crypto';
import { FileAccess } from '../src/companion.mjs';
import { DocumentAccess, MAX_DELIVERY_BYTES } from '../src/document-access.mjs';
import { validateCommand } from '../src/protocol.mjs';

function fixture(t, ext='pdf') {
  const parent=resolve('output/qa-0.9.36-file-review');
  mkdirSync(parent,{recursive:true});
  const base=realpathSync(mkdtempSync(resolve(parent,'documents-')));
  t.after(()=>rmSync(base,{recursive:true,force:true}));
  const cwd=resolve(base,'Documents/Codex/2026-12-28/chat');
  mkdirSync(cwd,{recursive:true});
  const file=resolve(base,'文档 (上册) 100% #1.'+ext);
  writeFileSync(file,'第一份文件');
  const link=pathToFileURL(file).href;
  const args={threadId:'intro',hostId:'local',link};
  const snapshot={thread:{id:args.threadId,cwd,title:'复习资料'},live:false,messages:[
    {role:'assistant',text:'- [阅读 '+ext+']('+link+')'},
  ]};
  const files=new FileAccess();
  const lookup=(access='check',requestId,overrides={})=>files.resolve(snapshot,{...args,access,requestId,...overrides});
  const request=()=>{
    const {issue}=lookup('request');
    assert.equal(issue.code,'pending');
    assert.equal(files.documents.request.id,issue.requestId);
    return issue.requestId;
  };
  return {files,lookup,request,args,snapshot,file,cwd,base};
}

test('only the reviewed version is available in this connection and this local thread',t=>{
  const {files,lookup,request,args,snapshot,file}=fixture(t);
  const original=files.decorate(snapshot);
  assert.deepEqual(original.artifacts,[]);
  assert.equal(lookup().issue.code,'approval_required');
  assert.equal(files.documents.request,null);
  const id=request();
  assert.equal(lookup('request').issue.requestId,id);
  assert.equal(lookup('poll',id,{hostId:'remote'}).issue.code,'unlinked');
  assert.equal(lookup('poll',id,{threadId:'different'}).issue.code,'unlinked');
  assert.equal(lookup('poll',id,{link:args.link+'.pdf'}).issue.code,'expired');
  assert.equal(files.files.size,0);
  files.documents.decide({id,accept:true});
  assert.equal(files.documents.request,null);
  assert.equal(files.files.size,0);
  const {artifact}=lookup('poll',id);
  const read={threadId:args.threadId,artifactId:artifact.id};
  assert.equal(Buffer.from(files.read(read).data,'base64').toString(),'第一份文件');
  assert.deepEqual(lookup().artifact,artifact);
  const cached=files.decorate(original);
  assert.deepEqual(cached.artifacts,[artifact]);
  assert.throws(()=>files.read({...read,threadId:'different'}),/授权/);
  files.resetDocuments();
  assert.throws(()=>files.read(read),/授权/);
  assert.deepEqual(files.decorate(cached).artifacts,[]);
  assert.equal(lookup('poll',id).issue.code,'expired');
  const next=request();
  files.documents.decide({id:next,accept:true});
  const current=lookup('poll',next).artifact;
  assert.notEqual(current.id,artifact.id);
  renameSync(file,file+'.prior');
  writeFileSync(file,'第二份文件');
  assert.throws(()=>files.read({...read,artifactId:current.id}),/变化/);
  assert.equal(lookup().issue.code,'approval_required');
});

test('review expires, can be cancelled and is bound to the exact assistant reference',t=>{
  const {files,lookup,request,snapshot,file}=fixture(t);
  let now=100;
  files.documents=new DocumentAccess(()=>now);
  const a=request();
  now+=120000;
  assert.equal(files.documents.request,null);
  assert.throws(()=>files.documents.decide({id:a,accept:true}),/过期/);
  assert.equal(lookup('poll',a).issue.code,'expired');
  const b=request();
  lookup('cancel',b);
  assert.throws(()=>files.documents.decide({id:b,accept:true}),/取消/);
  const c=request();
  writeFileSync(file,'更新后的文件');
  assert.throws(()=>files.documents.decide({id:c,accept:true}),/变更/);
  assert.equal(lookup('poll',c).issue.code,'changed');
  const d=request();
  files.documents.decide({id:d,accept:true});
  snapshot.messages[0].role='user';
  assert.equal(lookup('poll',d).issue.code,'unlinked');
  assert.equal(files.files.size,0);
});

test('an assistant link is required, file type and path restrictions apply before an approval can be requested',t=>{
  const {files,snapshot,lookup,args,file,base}=fixture(t);
  const body=snapshot.messages[0].text;
  for (const role of ['user','tool','summary']) {
    snapshot.messages=[{role,text:body}];
    assert.equal(lookup('request').issue.code,'unlinked');
    assert.equal(lookup('open').issue.code,'unlinked');
  }
  snapshot.messages=[{role:'assistant',text:'~~~\n'+body+'\n~~~'}];
  assert.equal(lookup('request').issue.code,'unlinked');
  for (const [name,code] of [['nonexistent.pdf','missing'],['run.exe','outside'],['page.html','outside'],['.hidden.pdf','unsafe'],['too-large.pdf','too_large']]) {
    const path=resolve(base,name),link=pathToFileURL(path).href;
    if (name!=='nonexistent.pdf') writeFileSync(path,'sample');
    if (name==='too-large.pdf') truncateSync(path,MAX_DELIVERY_BYTES+1);
    snapshot.messages=[{role:'assistant',text:'[查看]('+link+')'}];
    assert.equal(lookup('request',null,{link}).issue.code,code);
    assert.equal(lookup('open',undefined,{link}).issue.code,code);
  }
  if(process.platform!=='win32'){
    const path=resolve(base,'shortcut.pdf');
    symlinkSync(file,path);
    const link=pathToFileURL(path).href;
    snapshot.messages=[{role:'assistant',text:'[查看]('+link+')'}];
    assert.equal(lookup('request',null,{link}).issue.code,'unsafe');
    assert.equal(lookup('open',undefined,{link}).issue.code,'unsafe');
  }
  assert.equal(files.documents.request,null);
  const cmd={id:randomUUID(),sentAt:Date.now(),action:'file.resolve'};
  assert.doesNotThrow(()=>validateCommand({...cmd,args:{...args,access:'open'}}));
  for (const extra of [{access:'open',requestId:randomUUID()},{access:'open',accept:true},{access:'approve'},{access:'request',accept:true},{access:'poll'},{access:'cancel',requestId:'invalid'}]) {
    assert.throws(()=>validateCommand({...cmd,args:{...args,...extra}}),/文件请求无效/);
  }
});

test('legacy review remains available for output citations in independent conversations',t=>{
  for(const extension of ['docx','xlsx','pptx','doc','xls','ppt','wps','et','dps','csv','odt','odp','ods']){
    const {files,snapshot,lookup,request,file}=fixture(t,extension);
    delete snapshot.thread.cwd;
    snapshot.messages[0].text=':codex-file-citation{path="'+file.replaceAll('\\','/')+'" purpose="output"}';
    assert.equal(lookup().issue.code,'approval_required');
    const id=request();
    files.documents.decide({id,accept:true});
    assert.equal(lookup('poll',id).artifact.path,file);
  }
});

test('a tap opens only the linked local document for its thread, file version and connection',t=>{
  const {files,lookup,args,snapshot,file,cwd}=fixture(t);
  const other=resolve(cwd,'..','other');
  mkdirSync(other);
  const sameName=resolve(other,'文档 (上册) 100% #1.pdf');
  writeFileSync(sameName,'其他资料');
  const link=pathToFileURL(sameName).href;
  snapshot.artifacts=[{path:sameName}];
  assert.equal(lookup('open',undefined,{link}).issue.code,'unlinked');
  assert.equal(lookup('open',undefined,{threadId:'other'}).issue.code,'unlinked');
  snapshot.thread.hostId='remote';
  assert.equal(lookup('open',undefined,{hostId:'remote'}).issue.code,'unlinked');
  delete snapshot.thread.hostId;
  assert.equal(lookup('check').issue.code,'approval_required');
  assert.equal(files.documents.grants.size,0);
  assert.equal(files.documents.request,null);
  const {artifact}=lookup('open');
  assert.equal(artifact.path,file);
  assert.equal(lookup('open').artifact.id,artifact.id);
  assert.equal(files.documents.request,null);
  assert.equal(files.documents.receipts.size,0);
  const read={threadId:args.threadId,artifactId:artifact.id};
  assert.throws(()=>files.read({...read,threadId:'other'}),/授权/);
  assert.throws(()=>files.read({...read,hostId:'remote'}),/授权/);
  assert.equal(Buffer.from(files.read(read).data,'base64').toString(),'第一份文件');
  const previous=files.decorate(snapshot);
  snapshot.messages=[];
  assert.equal(lookup('open').issue.code,'unlinked');
  snapshot.messages=previous.messages;
  renameSync(file,file+'.old');
  writeFileSync(file,'第二份文件');
  assert.throws(()=>files.read(read),/变化/);
  assert.equal(lookup('check').issue.code,'approval_required');
  const next=lookup('open').artifact.id;
  assert.notEqual(next,artifact.id);
  files.resetDocuments();
  assert.throws(()=>files.read({...read,artifactId:next}),/授权/);
  assert.deepEqual(files.decorate(previous).artifacts,[]);
});

test('an explicit open never accepts an in-flight or rejected desktop review',t=>{
  const {files,lookup,request}=fixture(t);
  const id=request();
  assert.equal(lookup('open').issue.code,'busy');
  files.documents.decide({id,accept:false});
  assert.equal(lookup('open').issue.code,'denied');
  lookup('cancel',id);
  assert.equal(lookup('open').issue.code,'denied');
  assert.equal(files.documents.grants.size,0);
  const next=request();
  files.documents.decide({id:next,accept:true});
  assert.ok(lookup('poll',next).artifact);
});

test('only explicit document outputs in assistant prose can be opened without a desktop review',t=>{
  for (const ext of ['pdf','DOCX','xlsx','pptx','doc','xls','ppt','wps','et','dps','csv','tsv','odt','odp','ods','rtf','epub']) {
    const {files,snapshot,lookup,file}=fixture(t,ext);
    delete snapshot.thread.cwd;
    const citation=':codex-file-citation{path="'+file.replaceAll('\\','/')+'" purpose="output"}';
    const link=snapshot.messages[0].text;
    for (const text of [citation.replace('output','input'),'<!-- '+link+' -->','~~~\n'+link+'\n~~~','`'+citation+'`',link.replace('[','![')]) {
      snapshot.messages[0].text=text;
      assert.equal(lookup('open').issue.code,'unlinked');
    }
    snapshot.messages[0].text=citation;
    assert.equal(lookup('open').artifact.path,file);
    assert.equal(files.documents.request,null);
  }
});

test('explicit cross-directory photos require a matching real image and assistant output',t=>{
  const samples={png:'89504e470d0a1a0a',jpg:'ffd8ff',jpeg:'ffd8ff',webp:'524946460000000057454250',gif:'474946383961'};
  for (const [ext,header] of Object.entries(samples)) {
    const {lookup,args,snapshot,file,files}=fixture(t,ext);
    delete snapshot.thread.cwd;
    assert.equal(lookup('open').issue.code,'outside');
    writeFileSync(file,Buffer.from(header,'hex'));
    assert.equal(lookup('request').issue.code,'outside');
    const answer=snapshot.messages[0].text;
    for (const text of [answer.replace('[','!['),'`'+answer+'`']) {
      snapshot.messages[0].text=text;
      assert.equal(lookup('open').issue.code,'unlinked');
    }
    snapshot.messages=[{role:'user',text:answer}];
    assert.equal(lookup('open').issue.code,'unlinked');
    snapshot.messages=[{role:'assistant',text:answer}];
    const {artifact}=lookup('open');
    assert.equal(artifact.mime,'image/'+(ext==='jpg'?'jpeg':ext));
    assert.equal(files.documents.request,null);
    assert.equal(lookup('open').artifact.id,artifact.id);
    const read={...args,artifactId:artifact.id,verifyOnly:true};
    assert.deepEqual(files.read(read),{verified:true,total:header.length/2});
    files.resetDocuments();
    assert.throws(()=>files.read(read),/授权/);
  }
});
