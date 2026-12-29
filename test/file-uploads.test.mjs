import test from 'node:test';
import assert from 'node:assert/strict';
import fs, {mkdtempSync,mkdirSync,rmSync,readFileSync,writeFileSync,statSync,createReadStream,appendFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {createHash,randomUUID} from 'node:crypto';
import {FileUploads,attachmentText} from '../src/file-uploads.mjs';
import {FileAccess} from '../src/companion.mjs';
import {digest,validateCommand} from '../src/protocol.mjs';
const MB = 1024 * 1024, CHUNK = 192 * 1024;
function fixture(t){
  mkdirSync('.private/tests',{recursive:true});
  const dir=mkdtempSync(resolve('.private/tests/files-'));
  if(process.env.POCKET_KEEP_FILE_FIXTURES!=='1') t.after(()=>rmSync(dir,{force:true,recursive:true}));
  return dir;
}
test('ordinary files survive restart and retries, verify hash, and remain scoped to the chat',async t=>{
 const dir=fixture(t),bytes=Buffer.alloc(400*1024,42),id=randomUUID(),args={uploadId:id,threadId:'t',size:bytes.length,name:'报告.txt',mime:'text/plain',sha256:digest(bytes)};let u=new FileUploads(dir);
 u.start(args);const chunk={uploadId:id,offset:0,data:bytes.subarray(0,192*1024).toString('base64')};u.chunk(chunk);assert.equal(u.chunk(chunk).nextOffset,192*1024);
 u=new FileUploads(dir);assert.equal(u.start(args).nextOffset,192*1024);assert.throws(()=>u.resolve([id],'t'),/未上传完成/);await assert.rejects(u.finish({uploadId:id}),/完整性/);
 for(let offset=192*1024;offset<bytes.length;offset+=192*1024)u.chunk({uploadId:id,offset,data:bytes.subarray(offset,offset+192*1024).toString('base64')});await u.finish({uploadId:id});await u.finish({uploadId:id});assert(u.start(args).done);assert(readFileSync(u.resolve([id],'t')[0].path).equals(bytes));
 assert.throws(()=>u.resolve([id],'other'),/不属于/);assert.throws(()=>u.resolve([id,id],'t'),/最多/);assert.throws(()=>u.start({...args,threadId:'other'}),/其他文件/);
 const bad={...args,uploadId:randomUUID(),sha256:'a'.repeat(64),size:3};u.start(bad);u.chunk({uploadId:bad.uploadId,offset:0,data:'YWJj'});await assert.rejects(u.finish(bad),/完整性/);u.cancel(bad);assert.throws(()=>u.load(bad.uploadId),/失效/);
});
test('uploads reject unsafe names, oversized files/chunks and pending quota exhaustion',t=>{
 const u=new FileUploads(fixture(t)),args={threadId:'t',size:1,name:'ok.txt',sha256:digest('a')};
 for(const name of ['../escape','bad\nname','name.','C:foo','CON','NUL.txt','COM1.log'])assert.throws(()=>u.start({...args,name}),/名称/);
 assert.throws(()=>u.start({...args,size:50*1024*1024+1}),/大小/);assert.throws(()=>u.start({...args,uploadId:'../x'}),/标识/);
 const id=u.start(args).uploadId;assert.throws(()=>u.chunk({uploadId:id,offset:0,data:'!'}),/分片/);assert.throws(()=>u.chunk({uploadId:id,offset:1,data:'YQ=='}),/分片/);assert.throws(()=>u.chunk({uploadId:id,offset:0,data:Buffer.alloc(192*1024+1).toString('base64')}),/分片/);
 for(let i=1;i<12;i++)u.start(args);assert.throws(()=>u.start(args),/过多/);
});
test('the connector alone sets a positive 32-bit integer MB limit with a 50 MB fallback',t=>{
  const uploads = new FileUploads(fixture(t));
  const args = {threadId:'t', name:'报告.pdf', size:50*MB, sha256:digest('a')};
  assert.equal(uploads.maxFileMB, 50);
  assert.throws(()=>{uploads.maxFileMB = 100;}, TypeError);
  assert.throws(()=>uploads.call('file.upload.setMaxFileMB',100), /不支持/);
  assert.throws(()=>uploads.call('file.upload.start',{...args, size:50*MB+1, maxFileMB:100}), /50 MB/);
  assert.equal(uploads.start(args).nextOffset, 0);
  for(const value of [undefined,null,0,-1,2147483648,1.5,'60',true,NaN,Infinity,{},[72]]) {
    uploads.setMaxFileMB(99);
    uploads.setMaxFileMB(value);
    assert.equal(uploads.maxFileMB, 50);
  }
  uploads.setMaxFileMB(1);
  assert.equal(uploads.maxFileMB, 1);
  assert.equal(uploads.start({...args,size:MB}).nextOffset, 0);
  for(const size of [MB+1,-1,1.5,'2',NaN,undefined]) assert.throws(()=>uploads.start({...args,size}), /1 MB/);
});
test('the pending byte budget grows above 200 MB and still reserves all outstanding files',t=>{
  const uploads = new FileUploads(fixture(t));
  uploads.setMaxFileMB(512);
  const args = {threadId:'t', name:'素材.zip', size:201*MB, sha256:digest('a')};
  const first = uploads.start(args);
  const second = uploads.start({...args,size:311*MB});
  assert.throws(()=>uploads.start({...args,size:1}), /过多/);
  assert.deepEqual(uploads.cancel(first),{cancelled:true});
  assert.deepEqual(uploads.cancel(second),{cancelled:true});
  assert.throws(()=>uploads.start({...args,size:512*MB+1}), /512 MB/);
  const full = uploads.start({...args,size:512*MB});
  const resumed = new FileUploads(uploads.directory);
  assert.throws(()=>resumed.start({...args,...full,size:512*MB}), /50 MB/);
  assert.throws(()=>resumed.start({...args,size:1}), /过多/);
  resumed.setMaxFileMB(512);
  assert.deepEqual(resumed.start({...args,...full,size:512*MB}),full);
});
test('declarations and offsets stay exact across 2 GiB up to the positive Int MB boundary',t=>{
  // The filesystem is only asked for available space. Never create a multi-GB payload.
  t.mock.method(fs,'statfsSync',()=>({bavail:2147483647n,bsize:BigInt(MB)}));
  for (const limit of [201,1024,2048,2049,2147483647]) {
    const uploads = new FileUploads(fixture(t));
    uploads.setMaxFileMB(limit);
    assert.equal(uploads.maxFileMB,limit);
    const args = {threadId:'t', name:'原始资料.zip', size:limit*MB, sha256:digest('a')};
    assert.throws(()=>uploads.start({...args,size:args.size+1}), /文件大小/);
    const {uploadId} = uploads.start(args);
    assert.equal(uploads.load(uploadId).size,args.size);
    assert.equal(statSync(uploads.path(uploadId,'part')).size,0);
    assert.throws(()=>uploads.chunk({uploadId,offset:args.size,data:'YQ=='}), /分片大小/);
    if(limit>2048) assert.throws(()=>uploads.chunk({uploadId,offset:2048*MB,data:'YQ=='}), /顺序/);
  }
});
test('disk checks reserve only unwritten bytes and recheck on resume and append',t=>{
  const uploads = new FileUploads(fixture(t));
  let available = 10n;
  t.mock.method(fs,'statfsSync',()=>({bsize:1n,bavail:available,bfree:1000n}));
  const args = {threadId:'t', name:'草稿.txt', uploadId:randomUUID(), size:8, sha256:digest('abcdefgh')};
  assert.throws(()=>uploads.start({...args,size:11}), /磁盘空间不足/);
  uploads.start(args);
  const extra = {...args,uploadId:randomUUID(),size:3};
  assert.throws(()=>uploads.start(extra), /磁盘空间不足/);
  const chunk = {uploadId:args.uploadId,offset:0,data:'YWJj'};
  assert.equal(uploads.chunk(chunk).nextOffset,3);
  available = 4n;
  assert.throws(()=>uploads.start(args), /磁盘空间不足/);
  assert.throws(()=>uploads.chunk({...chunk,offset:3}), /磁盘空间不足/);
  assert.equal(uploads.chunk(chunk).nextOffset,3);
  available = 5n;
  assert.equal(uploads.start(args).nextOffset,3);
  available = 8n;
  assert.equal(uploads.start(extra).nextOffset,0);
});
test('unsupported space queries fall back to filesystem writes with readable errors',async t=>{
  const uploads = new FileUploads(fixture(t));
  t.mock.method(fs,'statfsSync',()=>{throw Object.assign(Error(),{code:'ENOSYS'});});
  const args = {threadId:'t', name:'文档.md', size:1, sha256:digest('a')};
  const {uploadId} = uploads.start(args);
  const chunk = {uploadId,offset:0,data:'YQ=='};
  for(const code of ['ENOSPC','EDQUOT','EFBIG']) {
    const failed = t.mock.method(fs,'appendFileSync',()=>{throw Object.assign(Error(),{code});});
    assert.throws(()=>uploads.chunk(chunk),code==='EFBIG'?/存储设备支持的大小/:/磁盘空间不足/);
    failed.mock.restore();
  }
  assert.equal(uploads.chunk(chunk).nextOffset,1);
  assert.equal((await uploads.finish({uploadId})).done,true);
});
test('running out of space while saving upload metadata leaves bytes resumable after restart',async t=>{
  const dir = fixture(t);
  const uploads = new FileUploads(dir);
  const args = {threadId:'t', name:'记录.txt', uploadId:randomUUID(), size:3, sha256:digest('abc')};
  const full = ()=>{ throw Object.assign(Error(),{code:'ENOSPC'}); };
  const initial = t.mock.method(fs,'writeFileSync',full);
  assert.throws(()=>uploads.start(args), /磁盘空间不足/);
  initial.mock.restore();
  const reserve = t.mock.method(fs,'renameSync',full);
  assert.throws(()=>uploads.start(args), /磁盘空间不足/);
  reserve.mock.restore();
  assert.equal(uploads.start(args).nextOffset,0);
  uploads.chunk({uploadId:args.uploadId,offset:0,data:'YWJj'});
  const publish = t.mock.method(fs,'renameSync',full);
  await assert.rejects(uploads.finish(args), /磁盘空间不足/);
  publish.mock.restore();
  const resumed = new FileUploads(dir);
  assert.deepEqual(resumed.start(args),{uploadId:args.uploadId,nextOffset:3,done:false});
  assert.equal((await resumed.finish(args)).done,true);
  const [file] = resumed.resolve([args.uploadId],'t');
  assert.equal(readFileSync(file.path,'utf8'),'abc');
});
test('cancelling an asynchronous verification cannot finalize a reused upload ID',async t=>{
  const uploads = new FileUploads(fixture(t));
  const args = {threadId:'t', name:'文档.md', uploadId:randomUUID(), size:1, sha256:digest('a')};
  uploads.start(args);
  uploads.chunk({uploadId:args.uploadId,offset:0,data:'YQ=='});
  const pending = uploads.finish(args);
  assert.deepEqual(uploads.cancel(args),{cancelled:true});
  uploads.start(args);
  await assert.rejects(pending,/已取消/);
  assert.equal(uploads.load(args.uploadId).done,false);
  assert.equal(uploads.start(args).nextOffset,0);
});
test('lowering the limit preserves pending reservations until explicitly cancelled',async t=>{
  const uploads = new FileUploads(fixture(t));
  const args = {uploadId:randomUUID(), threadId:'t', name:'资料.zip', size:200*MB, sha256:digest('a')};
  uploads.setMaxFileMB(200);
  assert.equal(uploads.maxFileMB, 200);
  assert.throws(()=>uploads.start({...args,size:200*MB+1}), /200 MB/);
  uploads.start(args);
  const chunk = {uploadId:args.uploadId, offset:0, data:'YQ=='};
  assert.equal(uploads.chunk(chunk).nextOffset, 1);
  uploads.setMaxFileMB(1);
  assert.throws(()=>uploads.start(args), /1 MB/);
  assert.throws(()=>uploads.chunk(chunk), /1 MB/);
  assert.throws(()=>uploads.chunk({...chunk,offset:1,maxFileMB:200}), /1 MB/);
  await assert.rejects(uploads.finish(args), /1 MB/);
  const small = {...args,uploadId:randomUUID(),size:1};
  assert.throws(()=>uploads.start(small), /过多/);
  assert.deepEqual(uploads.call('file.upload.cancel',args),{cancelled:true});
  assert.throws(()=>uploads.load(args.uploadId), /失效/);
  assert.equal(uploads.start(small).nextOffset, 0);
});
test('a real 51 MB upload resumes, retries a late chunk, and keeps its verified bytes across policy changes',async t=>{
  const dir = fixture(t), size = 51*MB, uploadId = randomUUID();
  let uploads = new FileUploads(dir);
  const buffer = Buffer.alloc(CHUNK);
  const expected = createHash('sha256');
  for(let i=0;i<size/CHUNK;i++) expected.update(buffer.fill(i%251));
  const args = {uploadId,threadId:'t',name:'归档.zip',size,sha256:expected.digest('hex')};
  assert.throws(()=>uploads.start(args), /50 MB/);
  uploads.setMaxFileMB(51);
  uploads.start(args);
  for(let offset=0;offset<size;offset+=CHUNK) {
    const data = buffer.fill((offset/CHUNK)%251).toString('base64');
    assert.equal(uploads.chunk({uploadId,offset,data}).nextOffset, offset+CHUNK);
    if(offset===0) {
      uploads = new FileUploads(dir);
      assert.throws(()=>uploads.start(args), /50 MB/);
      uploads.setMaxFileMB(51);
      assert.equal(uploads.start(args).nextOffset, CHUNK);
    }
  }
  const last = {uploadId,offset:size-CHUNK,data:buffer.toString('base64')};
  assert.equal(uploads.chunk(last).nextOffset,size);
  buffer[CHUNK-1] ^= 1;
  assert.throws(()=>uploads.chunk({...last,data:buffer.toString('base64')}), /顺序/);
  uploads.setMaxFileMB();
  await assert.rejects(uploads.finish(args), /50 MB/);
  uploads.setMaxFileMB(51);
  const started = uploads.call('file.upload.finish',args);
  uploads.setMaxFileMB(50);
  await assert.rejects(started, /50 MB/);
  assert.equal(uploads.load(uploadId).done,false);
  uploads.setMaxFileMB(51);
  const verified = uploads.finish(args);
  assert.equal(uploads.finish(args),verified);
  assert.equal((await verified).done,true);
  const [file] = uploads.resolve([uploadId],'t');
  uploads.setMaxFileMB(10);
  assert.throws(()=>uploads.start(args), /10 MB/);
  assert.throws(()=>uploads.chunk(last), /10 MB/);
  await assert.rejects(uploads.finish(args), /10 MB/);
  assert.throws(()=>uploads.resolve([uploadId],'t'), /10 MB/);
  assert.deepEqual(uploads.cancel(args),{done:true});
  assert.equal(statSync(file.path).size,size);
  uploads.setMaxFileMB(51);
  assert.equal(uploads.chunk(last).nextOffset,size);
  assert.deepEqual(uploads.resolve([uploadId],'t'),[file]);
  const actual = createHash('sha256');
  for await(const block of createReadStream(file.path)) actual.update(block);
  assert.equal(actual.digest('hex'),args.sha256);
});
test('resolution checks the current file size and allows at most four distinct uploads',async t=>{
  const uploads = new FileUploads(fixture(t));
  uploads.setMaxFileMB(1);
  const ids = await Promise.all(Array.from({length:5},async ()=>{
    const {uploadId} = uploads.start({threadId:'t',name:'空文件.txt',size:0,sha256:digest('')});
    await uploads.finish({uploadId});
    return uploadId;
  }));
  const files = uploads.resolve(ids.slice(0,4),'t');
  assert.equal(files.length,4);
  assert.throws(()=>uploads.resolve(ids,'t'), /最多添加 4/);
  appendFileSync(files[0].path, 'a');
  assert.throws(()=>uploads.resolve([ids[0]],'t'), /完整性/);
  appendFileSync(files[0].path, Buffer.alloc(MB));
  assert.throws(()=>uploads.resolve([ids[0]],'t'), /1 MB/);
});
test('native attachment wrapper grants preview only for controlled uploaded paths and preserves prompt text',async t=>{
 const dir=fixture(t),uploads=new FileUploads(resolve(dir,'uploads')),bytes=Buffer.from('hello'),id=uploads.start({threadId:'t',name:'code.txt',size:5,sha256:digest(bytes)}).uploadId;
 uploads.chunk({uploadId:id,offset:0,data:bytes.toString('base64')});await uploads.finish({uploadId:id});const [file]=uploads.resolve([id],'t');
 const access=new FileAccess(uploads.directory),text=attachmentText('分析文档',[file]);const snapshot={thread:{id:'t'},messages:[{id:'u',role:'user',text}]};const result=access.decorate(snapshot);
 assert.equal(result.messages[0].text,'分析文档');assert.equal(result.messages[0].attachments[0].type,'file');assert.equal(result.messages[0].attachments[0].available,true);assert.equal(result.artifacts[0].name,'code.txt');
 const outside=resolve(dir,'private.txt');writeFileSync(outside,'not shared');const blocked=access.decorate({...snapshot,messages:[{role:'user',text:attachmentText('x',[{name:'private.txt',path:outside}])}]});assert.equal(blocked.artifacts.length,0);assert.equal(blocked.messages[0].attachments,undefined);
 const cmd={id:randomUUID(),sentAt:Date.now(),action:'message.send',args:{threadId:'t',text:'',fileUploadIds:[id]}};assert.equal(validateCommand(cmd),cmd);assert.throws(()=>validateCommand({...cmd,args:{...cmd.args,fileUploadIds:[outside]}}),/标识/);
});
