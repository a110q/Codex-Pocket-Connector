import WebSocket from 'ws';

// TCP can remain ESTABLISHED after Wi-Fi loss or sleep. Bound both the
// upgrade handshake and each ping/pong exchange instead of waiting for close.
export class RelayConnection {
  constructor(url, options, { onMessage = () => {}, onOpen = () => {}, onDisconnect = () => {}, onConnect = () => {}, onTimerDelay = () => {}, pingIntervalMs = 6000, pongTimeoutMs = 6000, handshakeTimeoutMs = 12000, retryMinMs = 1000, retryMaxMs = 15000 } = {}) {
    this.url = url; this.options = options; this.callbacks = { onMessage, onOpen, onDisconnect, onConnect, onTimerDelay };
    this.timing = { pingIntervalMs, pongTimeoutMs, handshakeTimeoutMs, retryMinMs, retryMaxMs };
    this.socket = null; this.stopped = true; this.retry = null; this.heartbeat = null; this.pongDeadline = null;
    this.state = 'stopped'; this.failures = 0;
  }
  get online() { return this.state === 'online' && this.socket?.readyState === WebSocket.OPEN; }
  isCurrent(socket) { return !this.stopped && this.socket === socket; }
  start() { if (!this.stopped) return; this.stopped = false; this.connect(); }
  reconnect() {
    if (this.stopped) return this.start();
    if (this.online) return this.probe(this.socket);
    if (this.retry) this.connect();
  }
  probe(socket) {
    if (!this.isCurrent(socket) || !this.online || this.pongDeadline) return;
    this.pongDeadline = setTimeout(() => {
      if (this.isCurrent(socket)) this.disconnect(socket, 'heartbeat-timeout');
    }, this.timing.pongTimeoutMs);
    socket.ping();
  }
  clearHeartbeat() { clearInterval(this.heartbeat); clearTimeout(this.pongDeadline); this.heartbeat = null; this.pongDeadline = null; }
  connect() {
    if (this.stopped) return;
    clearTimeout(this.retry); this.retry = null; this.state = 'connecting';
    this.callbacks.onConnect({ attempt: this.failures + 1 });
    const socket = new WebSocket(this.url, { ...this.options, handshakeTimeout: this.timing.handshakeTimeoutMs });
    this.socket = socket;
    socket.on('open', () => {
      if (!this.isCurrent(socket)) return socket.terminate();
      this.state = 'online'; this.failures = 0;
      // Report delayed scheduling (including sleep) separately from a lost
      // network reply. Neither a late tick nor incoming data extends a probe.
      const { pingIntervalMs } = this.timing;
      let expected = Date.now() + pingIntervalMs;
      this.heartbeat = setInterval(() => {
        if (!this.isCurrent(socket)) return;
        const now = Date.now(), durationMs = now - expected;
        expected = now + pingIntervalMs;
        if (durationMs >= 1000) this.callbacks.onTimerDelay({ durationMs });
        this.probe(socket);
      }, pingIntervalMs);
      this.callbacks.onOpen();
    });
    socket.on('pong', () => { if (this.isCurrent(socket)) { clearTimeout(this.pongDeadline); this.pongDeadline = null; } });
    socket.on('message', data => { if (this.isCurrent(socket)) this.callbacks.onMessage(data, socket); });
    socket.on('unexpected-response', (request, response) => {
      response.resume();
      const denied = response.statusCode === 401 || response.statusCode === 403;
      this.disconnect(socket, denied ? 'authorization-failed' : 'transport-error', !denied, { httpStatus: response.statusCode });
    });
    socket.on('error', error => this.disconnect(socket, 'transport-error', true, { code: error.code }));
    socket.on('close', code => {
      if (code === 4000) this.disconnect(socket, 'replaced', false, { closeCode: code });
      else if (code === 4001 || code === 4003) this.disconnect(socket, 'authorization-failed', false, { closeCode: code });
      else this.disconnect(socket, 'transport-closed', true, { closeCode: code });
    });
  }
  disconnect(socket, reason, retry = true, details = {}) {
    if (!this.isCurrent(socket)) return;
    this.socket = null; this.clearHeartbeat(); this.state = retry ? 'reconnecting' : reason;
    if (!retry) this.stopped = true;
    // Fence the old connection before terminate emits error/close callbacks.
    socket.terminate(); this.callbacks.onDisconnect(reason, details);
    const delay = Math.min(this.timing.retryMaxMs, this.timing.retryMinMs * 2 ** Math.min(this.failures++, 5));
    if (!this.stopped) this.retry = setTimeout(() => this.connect(), delay);
  }
  send(text) { if (!this.online) return false; this.socket.send(text); return true; }
  close() {
    this.stopped = true; clearTimeout(this.retry); this.retry = null; this.clearHeartbeat();
    const socket = this.socket; this.socket = null; this.state = 'stopped'; socket?.terminate();
  }
}
