import test from 'node:test';
import assert from 'node:assert/strict';
import net from 'node:net';
import { once } from 'node:events';
import { WebSocketServer } from 'ws';
import { RelayConnection } from '../src/relay-connection.mjs';
import { CipherChannel, secret } from '../src/protocol.mjs';

async function until(condition, timeout = 5000) {
  const end = Date.now() + timeout;
  while (!condition()) { if (Date.now() > end) throw new Error('Connection recovery timed out'); await new Promise(resolve => setTimeout(resolve, 10)); }
}

test('an explicit reconnect probes a live socket once and repairs a half-open socket before the next periodic check', async t => {
  const server = new WebSocketServer({ host: '127.0.0.1', port: 0, autoPong: false });
  await once(server, 'listening');
  let opens = 0, pings = 0;
  server.on('connection', socket => {
    opens++;
    socket.on('error', () => {});
    socket.on('ping', data => { pings++; if (opens > 1) socket.pong(data); });
  });
  const link = new RelayConnection(`ws://127.0.0.1:${server.address().port}`, {},
    { pingIntervalMs: 10000, pongTimeoutMs: 100, retryMinMs: 20 });
  t.after(async () => { link.close(); for (const s of server.clients) s.terminate(); await new Promise(resolve => server.close(resolve)); });
  link.start(); await until(() => link.online);
  link.reconnect(); link.reconnect();
  await until(() => opens === 2 && link.online, 2000);
  assert.equal(pings, 1);
  link.reconnect(); await until(() => pings === 2 && !link.pongDeadline);
  assert.equal(opens, 2);
});

test('a superseded connector cannot repeatedly evict the newly opened connector', async t => {
  const server = new WebSocketServer({ port: 0, host: '127.0.0.1' });
  await once(server, 'listening');
  let current, opens = 0;
  server.on('connection', socket => {
    opens++;current?.close(4000, 'Reconnected');current=socket;
    socket.on('error',()=>{});
  });
  const url=`ws://127.0.0.1:${server.address().port}`;
  const timing={retryMinMs:20,retryMaxMs:30,pingIntervalMs:1000};
  const old=new RelayConnection(url,{},timing), next=new RelayConnection(url,{},timing);
  t.after(async()=>{old.close();next.close();for(const socket of server.clients)socket.terminate();await new Promise(resolve=>server.close(resolve));});
  old.start();await until(()=>old.online);
  next.start();await until(()=>next.online&&opens===2);
  await new Promise(resolve=>setTimeout(resolve,200));
  assert.equal(opens,2,'a replaced client must not reconnect and evict its replacement');
  assert.equal(old.state,'replaced');assert.equal(next.online,true);
});

test('revoked WebSocket authorization stops automatic retries but an explicit start is allowed', async t => {
  const server = new WebSocketServer({ port: 0, host: '127.0.0.1' });await once(server,'listening');
  let opens=0;server.on('connection',socket=>{opens++;socket.on('error',()=>{});if(opens===1)socket.close(4003,'Account no longer authorized');});
  const link=new RelayConnection(`ws://127.0.0.1:${server.address().port}`,{},{retryMinMs:20,retryMaxMs:30});
  t.after(async()=>{link.close();for(const s of server.clients)s.terminate();await new Promise(resolve=>server.close(resolve));});
  link.start();await until(()=>link.state==='authorization-failed');await new Promise(resolve=>setTimeout(resolve,100));assert.equal(opens,1);
  link.start();await until(()=>link.online&&opens===2);
});

test('HTTP authorization denial is terminal rather than an endless reconnect loop',async t=>{
  let attempts=0;const sockets=new Set();
  const server=net.createServer(socket=>{sockets.add(socket);socket.on('error',()=>{});socket.once('data',()=>{attempts++;socket.end('HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n')});socket.on('close',()=>sockets.delete(socket));});
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  const link=new RelayConnection(`ws://127.0.0.1:${server.address().port}`,{},{retryMinMs:20,retryMaxMs:30});
  t.after(async()=>{link.close();for(const s of sockets)s.destroy();await new Promise(resolve=>server.close(resolve));});
  link.start();await until(()=>link.state==='authorization-failed');await new Promise(resolve=>setTimeout(resolve,100));assert.equal(attempts,1);
});

test('silent TCP connection is replaced after missing pong and encrypted traffic resumes with the same credentials', async t => {
  const server = new WebSocketServer({ port: 0, host: '127.0.0.1', autoPong: false });
  await once(server, 'listening');
  const token = secret(), hostId = secret().slice(0,32), key = secret();
  const receiver = new CipherChannel(key,hostId,'mobile'), sender = new CipherChannel(key,hostId,'desktop');
  const accepted = [], failures = []; let healthy = false, reply;
  server.on('connection', (socket, request) => {
    accepted.push(request.headers.authorization);
    socket.on('error',()=>{});
    socket.on('ping', data => { if (healthy) socket.pong(data); });
    socket.on('message', data => { const payload=receiver.decrypt(JSON.parse(data));socket.send(JSON.stringify(receiver.encrypt({type:'ack',value:payload.value}))); });
  });
  const link = new RelayConnection(`ws://127.0.0.1:${server.address().port}`,{headers:{Authorization:`Bearer ${token}`}}, {
    pingIntervalMs: 40,pongTimeoutMs: 30,retryMinMs: 20,retryMaxMs: 40,
    onDisconnect: reason => { failures.push(reason);healthy=true; },
    onMessage: bytes => { reply=sender.decrypt(JSON.parse(bytes)); }
  });
  t.after(async()=>{link.close();for(const socket of server.clients)socket.terminate();await new Promise(resolve=>server.close(resolve));});
  link.start();
  await until(()=>accepted.length>=2 && link.online);
  assert.equal(failures[0],'heartbeat-timeout');
  assert(accepted.every(value=>value===`Bearer ${token}`));
  assert(link.send(JSON.stringify(sender.encrypt({type:'read-only-probe',value:'RECOVERED'}))));
  await until(()=>reply);
  assert.equal(reply.value,'RECOVERED');
  await new Promise(resolve=>setTimeout(resolve,160));
  assert.equal(accepted.length,2);assert.equal(link.online,true);
  const count=accepted.length;link.close();await new Promise(resolve=>setTimeout(resolve,100));
  assert.equal(accepted.length,count);assert.equal(link.state,'stopped');
});

test('an upgrade that never replies has a deadline and retry stops on shutdown', async t => {
  const sockets = new Set();let attempts=0;
  const server=net.createServer(socket=>{sockets.add(socket);attempts++;socket.on('error',()=>{});socket.on('data',()=>{});socket.on('close',()=>sockets.delete(socket));});
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  const link=new RelayConnection(`ws://127.0.0.1:${server.address().port}`,{}, {handshakeTimeoutMs:60,retryMinMs:20,retryMaxMs:30});
  t.after(async()=>{link.close();for(const socket of sockets)socket.destroy();await new Promise(resolve=>server.close(resolve));});
  link.start();await until(()=>attempts>=2);
  assert.equal(link.online,false);
  link.close();const count=attempts;await new Promise(resolve=>setTimeout(resolve,130));assert.equal(attempts,count);
});

test('a delayed desktop timer is reported separately from a missing pong and does not replace a healthy socket', async t => {
  const server = new WebSocketServer({ host: '127.0.0.1', port: 0 });
  await once(server, 'listening');
  let offset = 0, opens = 0, pongCount = 0;
  const now = Date.now;
  t.mock.method(Date, 'now', () => now() + offset);
  const delays = [];
  const link = new RelayConnection('ws://127.0.0.1:' + server.address().port, {}, {
    pingIntervalMs: 40, pongTimeoutMs: 500,
    onOpen() { opens++; link.socket.on('pong', () => pongCount++); },
    onTimerDelay(details) { delays.push(details); }
  });
  t.after(async () => { link.close(); await new Promise(resolve => server.close(resolve)); });
  link.start();
  await until(() => link.online);
  offset += 48000;
  await until(() => pongCount >= 2);
  assert.equal(delays.length, 1);
  assert.ok(delays[0].durationMs >= 47990);
  assert.equal(opens, 1);
  assert.ok(link.online);
});
