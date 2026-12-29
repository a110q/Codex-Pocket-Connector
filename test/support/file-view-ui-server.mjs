// Local integration fixture for FileViewIntegrationTest. No desktop session is used.
import { X509Certificate } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { fixture } from './connector-fixture.mjs';
import { digest, secret } from '../../src/protocol.mjs';

// Small self-contained multi-page vector PDF, including a distinct page number.
function document() {
  const objects = ['<< /Type /Catalog /Pages 2 0 R >>', '', '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>'];
  const kids = [];
  for (let n=1; n<=16; n++) {
    kids.push((objects.length+1)+' 0 R');
    objects.push('<< /Type /Page /Parent 2 0 R /MediaBox [0 0 360 540] /Resources << /Font << /F1 3 0 R >> >> /Contents '+(objects.length+2)+' 0 R >>');
    const plot = [
      '0.95 0.97 1 rg 0 0 360 540 re f', '0.12 0.20 0.34 rg',
      'BT /F1 11 Tf 28 494 Td (MATH    /    01      +      STUDY NOTES) Tj ET',
      'BT /F1 29 Tf 28 430 Td (Area under a curve) Tj ET',
      'BT /F1 14 Tf 28 397 Td (A geometric view of the integral) Tj ET',
      '0.72 0.84 1 rg 41 158 m 91 159 193 240 312 348 c 312 158 l f',
      '0.12 0.39 0.81 RG 2.5 w 41 158 m 91 159 193 240 312 348 c S',
      '0.23 0.50 0.89 RG 0.7 w',
      ...Array.from({length:9},(_,i)=> (68+i*27)+' 158 m '+(68+i*27)+' '+(159+Math.round(182*((i+1)/10)**1.55))+' l S'),
      '0.12 0.20 0.34 RG 1 w 41 355 m 41 158 l 321 158 l S 0.12 0.20 0.34 rg',
      'BT /F1 11 Tf 36 142 Td (0) Tj 270 0 Td (1) Tj ET',
      'BT /F1 14 Tf 28 91 Td (Approximation by rectangles) Tj ET',
      'BT /F1 11 Tf 28 39 Td (CALCULUS) Tj 266 0 Td ('+n+' / 16) Tj ET',
    ].join('\n')+'\n';
    objects.push('<< /Length '+plot.length+' >>\nstream\n'+plot+'endstream');
  }
  objects[1]='<< /Type /Pages /Count 16 /Kids ['+kids.join(' ')+'] >>';
  let text='%PDF-1.4\n';
  const offsets=['0000000000 65535 f '];
  objects.forEach((obj,i)=>{
    offsets.push(String(text.length).padStart(10,'0')+' 00000 n ');
    text+=(i+1)+' 0 obj\n'+obj+'\nendobj\n';
  });
  const xref=text.length;
  return Buffer.from(text+'xref\n0 '+offsets.length+'\n'+offsets.join('\n')+'\ntrailer\n<< /Size '+offsets.length+' /Root 1 0 R >>\nstartxref\n'+xref+'\n%%EOF\n');
}

export async function startFileViewFixture() {
  const f = await fixture({ allowPeer: ip => ip === '127.0.0.1', diagnosticSink: () => {} });
  try {
    const { paths, config } = await f.enroll('交付文件测试电脑');
    const mobileToken = secret(), hostId=config.hostId;
    await f.call('/api/pair',{hostId,pairCode:config.pairCode,mobileToken});
    await f.call('/api/pair/decision',{hostId,fingerprint:digest(mobileToken).slice(0,12),accept:true},config.desktopToken);
    const { adapter } = await f.companion(config,paths);
    const cwd=resolve(f.directory,'数学 练习');
    mkdirSync(cwd);
    const pdf=document();
    const name='积分图解 (手机版) #1.pdf';
    writeFileSync(resolve(cwd,name),pdf);
    const thread = { id:'qa-file-view', title:'复习资料', hostId:'local', cwd, status:'idle' };
    const officeThread = { ...thread, id:'qa-office-view', title:'春季读书会' };
    const office = [];
    if(process.env.OFFICE_FIXTURES==='1'){
      execFileSync('python3',[fileURLToPath(new URL('office-samples.py', import.meta.url)),cwd]);
      for(const name of ['共读计划 (春季).docx','阅读记录 #1.xlsx','春季分享.pptx']){
        office.push({ name, sha256:digest(readFileSync(resolve(cwd,name))) });
      }
    }
    const text='已整理好一份 **16 页的竖版讲义**，可以从图形入手，再练习计算。\n\n'+
      ':codex-file-citation{path="./'+name+'" purpose="output"}\n\n'+
      '| 页码 | 学习内容 |\n| --- | --- |\n| 1–5 | 曲线与面积 |\n| 6–10 | 近似计算 |\n| 11–16 | 综合练习 |';
    adapter.call=async(action,args)=>{
      if(action==='threads.list')return { threads:office.length?[thread,officeThread]:[thread] };
      if(action==='projects.list')return { projects:[] };
      if(action==='models.list')return { models:[] };
      if(action==='thread.read' && args.threadId===officeThread.id && office.length)return {
        thread:officeThread, live:true, historyComplete:true, requests:[], messages:[
          { id:'user-office',role:'user',text:'把共读计划、阅读记录和分享课件一起发给我。' },
          { id:'office',role:'assistant',text:'**春季读书会** 的三份资料都已整理好。\n\n'+
              office.map(({name})=>':codex-file-citation{path="./'+name+'" purpose="output"}').join('\n\n') },
        ] };
      if(action==='thread.read' && args.threadId===thread.id)return {
        thread, live:true, historyComplete:true, requests:[], messages:[
          { id:'user',role:'user',text:'请整理一份适合手机阅读的复习讲义。' },
          { id:'reply',role:'assistant',text },
        ] };
      throw Error('只允许读取测试对话');
    };
    const relayPort=Number(new URL(config.relay).port);
    const profile={name:config.name,hostId,key:config.key,relay:config.relay,mobileToken,approved:true,
      pin:new X509Certificate(config.caCert).fingerprint256.replaceAll(':','').toLowerCase()};
    const fixturePath=resolve(f.directory,'view.json');
    writeFileSync(fixturePath,JSON.stringify({profile,sha256:digest(pdf),name,office}),{mode:0o600});
    return { relayPort,fixturePath,stop:()=>f.close() };
  } catch(error){await f.close();throw error;}
}

if(process.argv[1] && resolve(process.argv[1])===fileURLToPath(import.meta.url)){
  const {stop,...info}=await startFileViewFixture();
  console.log('VIEW_READY',JSON.stringify(info));
  let closing=false;
  async function shutdown(){
    if(closing)return;
    closing=true;
    clearTimeout(timer);
    await stop();
  }
  const timer=setTimeout(shutdown,20*60_000);
  for(const signal of ['SIGINT','SIGTERM'])process.once(signal,shutdown);
}
