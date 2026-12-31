import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import net from 'node:net';
import { gunzipSync } from 'node:zlib';
import { PreviewTunnel } from '../src/preview-tunnel.mjs';

async function collect(tunnel, args) {
  const parts = [];
  for (let n = 0; n < 50; n++) {
    const part = await tunnel.read(args); parts.push(Buffer.from(part.data, 'base64'));
    if (part.done) return Buffer.concat(parts);
  }
  throw new Error('Response did not finish');
}
test('preview transports real HTTP forms, cookies and large bodies without rewriting website content', async () => {
  const server = http.createServer(async (req, res) => {
    const chunks = []; for await (const part of req) chunks.push(part);
    res.setHeader('Set-Cookie', 'qa=passed; HttpOnly'); res.setHeader('Connection', 'close');
    res.end(JSON.stringify({ method: req.method, body: Buffer.concat(chunks).toString(), cookie: req.headers.cookie }));
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const tunnel = new PreviewTunnel();
  try {
    const { previewId } = tunnel.open({ url: `http://127.0.0.1:${server.address().port}/` });
    const { socketId } = await tunnel.connect({ previewId, host: '127.0.0.1', port: server.address().port });
    const args = { previewId, socketId }, body = 'field=hello%20phone';
    await tunnel.write({ ...args, data: Buffer.from(`POST /submit HTTP/1.1\r\nHost: localhost\r\nCookie: session=qa\r\nContent-Length: ${body.length}\r\n\r\n${body}`).toString('base64') });
    const response = (await collect(tunnel, args)).toString();
    assert.match(response, /200 OK/); assert.match(response, /Set-Cookie: qa=passed/);
    assert.match(response, /"method":"POST"/); assert.match(response, /field=hello%20phone/); assert.match(response, /session=qa/);
    await assert.rejects(tunnel.connect({ previewId, host: '127.0.0.1', port: 22 }), /本地服务/);
    await assert.rejects(tunnel.connect({ previewId: 'unauthorized', host: '127.0.0.1', port: server.address().port }), /已断开/);
  } finally { tunnel.close(); await new Promise(resolve => server.close(resolve)); }
});
test('preview preserves binary streams for TLS and WebSockets; replacing session closes old sockets', async () => {
  const server = net.createServer(socket => socket.pipe(socket));
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const tunnel = new PreviewTunnel();
  try {
    const { previewId } = tunnel.open({ url: `https://127.0.0.1:${server.address().port}/` });
    const { socketId } = await tunnel.connect({ previewId, host: '127.0.0.1', port: server.address().port });
    const data = Buffer.alloc(192 * 1024, 128); data[0] = 0; data[1] = 255;
    await tunnel.write({ previewId, socketId, data: data.toString('base64') });
    const chunks = []; let size = 0;
    while (size < data.length) { const part = await tunnel.read({ previewId, socketId }); const b = Buffer.from(part.data, 'base64'); chunks.push(b); size += b.length; }
    assert.deepEqual(Buffer.concat(chunks), data);
    tunnel.open({ url: 'https://example.com' });
    assert.equal(tunnel.sockets.size, 0);
    await assert.rejects(tunnel.read({ previewId, socketId }), /已断开/);
    assert.throws(() => tunnel.open({ url: 'file:///etc/passwd' }), /HTTP/);
    assert.throws(() => tunnel.open({ url: 'http://localhost:43785' }), /管理端口/);
  } finally { tunnel.close(); await new Promise(resolve => server.close(resolve)); }
});

test('concurrent DNS completions cannot exceed the preview connection limit', async () => {
  const server = net.createServer(socket => socket.on('error', () => {}));
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const tunnel = new PreviewTunnel();
  try {
    const { previewId } = tunnel.open({ url: `http://127.0.0.1:${server.address().port}` });
    const results = await Promise.allSettled(Array.from({ length: 20 }, () => tunnel.connect({ previewId, host: '127.0.0.1', port: server.address().port })));
    assert.equal(results.filter(r => r.status === 'fulfilled').length, 16);
    assert.equal(tunnel.sockets.size, 16);
    for (const r of results.filter(r => r.status === 'rejected')) assert.match(r.reason.message, /连接过多/);
  } finally { tunnel.close(); await new Promise(resolve => server.close(resolve)); }
});

test('websites cannot reach unspecified, mapped, private, or shared network targets', async () => {
  const tunnel = new PreviewTunnel();
  try {
    const { previewId } = tunnel.open({ url: 'https://example.com' });
    for (const host of ['::', '::1', '::ffff:127.0.0.1', '100.64.0.1', '169.254.169.254', '192.168.1.1', '224.0.0.1']) {
      await assert.rejects(tunnel.connect({ previewId, host, port: 80 }), /内网/);
    }
    assert.equal(tunnel.sockets.size, 0);
  } finally { tunnel.close(); }
});

test('opt-in compression preserves a large module byte-for-byte and old phones still get raw bytes', async () => {
  const source=Buffer.from('export const data='+JSON.stringify(Array.from({length:12000},(_,i)=>({id:i,label:'Module fixture'})))+';');
  const server=net.createServer(socket=>socket.end(source));
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  const tunnel=new PreviewTunnel();
  try {
    for(const encoding of [undefined,'gzip']) {
      const {previewId}=tunnel.open({url:`http://127.0.0.1:${server.address().port}/`});
      const {socketId}=await tunnel.connect({previewId,host:'127.0.0.1',port:server.address().port});
      const parts=[];let transferred=0,compressed=0;
      while(true){
        const part=await tunnel.read({previewId,socketId,encoding});const bytes=Buffer.from(part.data,'base64');transferred+=bytes.length;
        if(part.encoding){assert.equal(part.encoding,'gzip');assert.equal(encoding,'gzip');compressed++;parts.push(gunzipSync(bytes));}else parts.push(bytes);
        if(part.done)break;
      }
      assert.deepEqual(Buffer.concat(parts),source);
      if(encoding){assert(compressed>0);assert(transferred<source.length/5);}else assert.equal(transferred,source.length);
    }
  }finally{tunnel.close();await new Promise(resolve=>server.close(resolve));}
});

test('negotiated GET returns the first bytes in connect and keeps subsequent reads bounded and ordered', async () => {
  const source = Buffer.from('一段测试内容'.repeat(90000));
  const requests = [];
  const server = http.createServer((req, res) => {
    requests.push([req.method, req.url, req.headers.cookie]);
    res.setHeader('Connection', 'close');
    res.end(source);
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const tunnel = new PreviewTunnel();
  try {
    const port = server.address().port;
    const { previewId, httpFirstRead } = tunnel.open({ url: 'http://127.0.0.1:' + port });
    assert.equal(httpFirstRead, true);
    const initialRequest = Buffer.from('GET /module?q=1 HTTP/1.1\r\nHost: localhost\r\nCookie: fixture=one\r\nConnection: close\r\n\r\n').toString('base64');
    const args = { previewId, host: '127.0.0.1', port, maxBytes: 512 * 1024, encoding: 'gzip' };
    const first = await tunnel.connect({ ...args, initialRequest });
    assert.ok(first.data?.length);
    const chunks = [];
    for (let part = first; ; part = await tunnel.read({ ...args, socketId: first.socketId })) {
      const data = Buffer.from(part.data, 'base64');
      const bytes = part.encoding ? gunzipSync(data) : data;
      assert.ok(bytes.length <= args.maxBytes);
      chunks.push(bytes);
      if (part.done) break;
    }
    const response = Buffer.concat(chunks);
    assert.deepEqual(response.subarray(response.indexOf('\r\n\r\n') + 4), source);
    assert.deepEqual(requests, [['GET', '/module?q=1', 'fixture=one']]);
    assert.equal(tunnel.sockets.size, 0);
    await assert.rejects(tunnel.connect({ ...args, initialRequest, port: 43785 }), /无效/);
    await assert.rejects(tunnel.connect({ ...args, initialRequest, previewId: 'old' }), /断开/);
    for (const data of ['POST / HTTP/1.1\r\n\r\n', 'GET / HTTP/1.1\r\nUpgrade: websocket\r\n\r\n',
        'GET / HTTP/1.1\r\n\r\nextra', 'GET / HTTP/1.1\r\nX: ' + 'x'.repeat(65536) + '\r\n\r\n']) {
      await assert.rejects(tunnel.connect({ ...args, initialRequest: Buffer.from(data).toString('base64') }), /请求头/);
    }
    assert.equal(tunnel.sockets.size, 0);
    assert.equal(requests.length, 1);
  } finally { tunnel.close(); server.closeAllConnections(); await new Promise(resolve => server.close(resolve)); }
});

test('preview disconnect during a pending combined read cannot return old bytes to the next page', {timeout: 5000}, async () => {
  let started;
  const incoming = new Promise(resolve => { started = resolve; });
  const server = http.createServer(() => started());
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const tunnel = new PreviewTunnel();
  try {
    const port = server.address().port, url = 'http://127.0.0.1:' + port;
    const { previewId, httpFirstRead } = tunnel.open({ url });
    assert.equal(httpFirstRead, true);
    const initialRequest = Buffer.from('HEAD / HTTP/1.1\r\nHost: localhost\r\n\r\n').toString('base64');
    const pending = tunnel.connect({ previewId, host: '127.0.0.1', port, initialRequest });
    await incoming;
    const socketId = [...tunnel.sockets.keys()][0];
    await assert.rejects(tunnel.read({ previewId, socketId }), /同时读取/);
    tunnel.open({ url });
    await assert.rejects(pending, /断开|关闭/);
    assert.equal(tunnel.sockets.size, 0);
  } finally { tunnel.close(); server.closeAllConnections(); await new Promise(resolve => server.close(resolve)); }
});
