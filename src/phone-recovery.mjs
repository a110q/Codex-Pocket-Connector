import { createHmac, randomUUID } from 'node:crypto';
import { checkSecret, digest, equalHash } from './protocol.mjs';

const fail = (status, message) => Object.assign(new Error(message), { status });
const stale = () => fail(409, '恢复申请已结束或绑定已变化，请刷新后重试');
const minute = 60_000;
// The code is for matching the phone to a specific request, never a login
// credential. Only the requesting installation can reproduce it after restart.
function confirmationCode(deviceId, id) {
  const bytes = createHmac('sha256', deviceId).update('phone-recovery/v1:' + id).digest();
  return String(bytes.readUInt32BE() % 1_000_000).padStart(6, '0');
}

export class PhoneRecovery {
  constructor(accounts) {
    this.accounts = accounts;
    this.db = accounts.db;
    this.clock = accounts.clock;
    this.db.exec(`CREATE TABLE IF NOT EXISTS phone_verified_hosts (
        host_id TEXT PRIMARY KEY, user_id TEXT NOT NULL, device_hash TEXT NOT NULL, mobile_hash TEXT NOT NULL);
      CREATE INDEX IF NOT EXISTS phone_verified_user ON phone_verified_hosts(user_id);
      CREATE TABLE IF NOT EXISTS phone_recoveries (
        user_id TEXT PRIMARY KEY, id TEXT UNIQUE NOT NULL, method TEXT NOT NULL,
        old_hash TEXT NOT NULL, new_hash TEXT NOT NULL, name TEXT NOT NULL, code_hash TEXT NOT NULL,
        created_at INTEGER NOT NULL, expires_at INTEGER NOT NULL, attempts INTEGER NOT NULL DEFAULT 0,
        state TEXT NOT NULL DEFAULT 'pending');`);
  }

  // Desktop password login and enrollment alone must never establish trust.
  // Called after a verified Android pairing or authenticated mobile connection.
  trust(hostId) {
    this.db.prepare(`INSERT OR REPLACE INTO phone_verified_hosts
      SELECT h.id,a.user_id,p.device_hash,h.mobile_hash FROM hosts h
      JOIN account_hosts a ON a.host_id=h.id JOIN account_phones p ON p.user_id=a.user_id
      WHERE h.id=? AND h.mobile_hash IS NOT NULL`).run(hostId);
  }
  trusted(userId, hostId = null) {
    return !!this.db.prepare(`SELECT 1 FROM phone_verified_hosts v
      JOIN account_hosts a ON a.host_id=v.host_id AND a.user_id=v.user_id
      JOIN hosts h ON h.id=v.host_id AND h.mobile_hash=v.mobile_hash
      JOIN account_phones p ON p.user_id=v.user_id AND p.device_hash=v.device_hash
      WHERE v.user_id=? AND (? IS NULL OR v.host_id=?) LIMIT 1`).get(userId,hostId,hostId);
  }
  invalidate(userId, forgetTrust = false) {
    this.db.prepare('DELETE FROM phone_recoveries WHERE user_id=?').run(userId);
    if (forgetTrust) this.db.prepare('DELETE FROM phone_verified_hosts WHERE user_id=?').run(userId);
  }
  current(userId) {
    return this.db.prepare(`SELECT r.*,a.username FROM phone_recoveries r
      JOIN accounts a ON a.id=r.user_id JOIN account_phones p ON p.user_id=r.user_id AND p.device_hash=r.old_hash
      WHERE r.user_id=? AND a.status='active' AND (a.expires_at IS NULL OR a.expires_at>?)`).get(userId,this.clock());
  }
  pending(row) { return row?.state === 'pending' && row.expires_at > this.clock(); }
  review(row) {
    return { id:row.id, username:row.username, deviceName:row.name, createdAt:row.created_at, expiresAt:row.expires_at };
  }
  desktopRequest(userId, hostId) {
    const row = this.current(userId);
    if (this.pending(row) && row.method === 'computer' && this.trusted(userId,hostId)) return this.review(row);
  }
  adminRequests() {
    return this.db.prepare(`SELECT r.*,a.username FROM phone_recoveries r JOIN accounts a ON a.id=r.user_id
      JOIN account_phones p ON p.user_id=r.user_id AND p.device_hash=r.old_hash
      WHERE r.method='admin' AND r.state='pending' AND r.expires_at>? AND a.role='user'
        AND a.status='active' AND (a.expires_at IS NULL OR a.expires_at>?) ORDER BY r.created_at`).all(this.clock(),this.clock()).map(r=>this.review(r));
  }
  // Only returned after password verification. Do not disclose another
  // installation's request id, matching code or device information.
  options(user, deviceId) {
    const row = this.current(user.id);
    const options = { computer:this.trusted(user.id), admin:user.role === 'user' };
    if (!row) return options;
    if (!equalHash(row.new_hash,digest(deviceId))) return { ...options, occupied:this.pending(row) };
    if (!this.pending(row)) return { ...options, state:row.state === 'pending' ? 'expired' : row.state };
    return { ...options, request:{ id:row.id, method:row.method, expiresAt:row.expires_at, code:confirmationCode(deviceId,row.id) } };
  }
  request(user, phone, body) {
    const { method, deviceId } = body;
    const options = this.options(user,deviceId);
    if (!['computer','admin'].includes(method) || options[method] !== true) throw fail(403,'当前账号无法使用该恢复方式');
    if (options.occupied) throw fail(409,'已有其他手机申请恢复，请联系管理员核实');
    if (options.request) {
      if (options.request.method !== method) throw fail(409,'请先撤回原申请');
      return options;
    }
    const now = this.clock(), previous = this.current(user.id);
    if (previous && now < previous.created_at + minute) throw fail(429,'请在上次申请一分钟后重试');
    const id = randomUUID(), name = String(body.deviceName || 'Android').replace(/[\p{Cc}\p{Cf}]/gu,'').trim().slice(0,80) || 'Android';
    const expires = Math.min(user.expires_at ?? Infinity, now + (method === 'computer' ? 10 : 1440) * minute);
    this.db.prepare(`INSERT OR REPLACE INTO phone_recoveries
      (user_id,id,method,old_hash,new_hash,name,code_hash,created_at,expires_at) VALUES(?,?,?,?,?,?,?,?,?)`)
      .run(user.id,id,method,phone.device_hash,digest(deviceId),name,digest(confirmationCode(deviceId,id)),now,expires);
    this.accounts.event(user.id,user.id,'phone.requested','info','申请恢复手机绑定',{method});
    return this.options(user,deviceId);
  }
  cancel(body) {
    if (!checkSecret(body.deviceId) || typeof body.id !== 'string') throw fail(400,'恢复申请信息无效');
    const row = this.db.prepare('SELECT * FROM phone_recoveries WHERE id=?').get(body.id);
    if (!this.pending(row) || !equalHash(row.new_hash,digest(body.deviceId))) throw stale();
    this.db.prepare("UPDATE phone_recoveries SET state='cancelled' WHERE id=?").run(row.id);
    this.accounts.event(row.user_id,row.user_id,'phone.cancelled','info','已撤回手机恢复申请');
    return {ok:true};
  }
  decide(body, { admin, hostId }) {
    if (typeof body.id !== 'string' || typeof body.accept !== 'boolean') throw fail(400,'请确认恢复申请');
    const target = this.db.prepare('SELECT user_id FROM phone_recoveries WHERE id=?').get(body.id);
    const row = target && this.current(target.user_id);
    if (!this.pending(row) || row.id !== body.id) throw stale();
    if (admin) {
      if (row.method !== 'admin' || this.accounts.row(row.user_id).role !== 'user') throw fail(403,'不能审批该申请');
    } else if (!hostId || row.method !== 'computer' || !this.trusted(row.user_id,hostId)) {
      throw fail(403,'请使用原手机已验证的电脑');
    }
    const details = { method:row.method, hostId };
    const actor = admin?.id ?? row.user_id;
    if (!body.accept) {
      this.db.prepare("UPDATE phone_recoveries SET state='rejected' WHERE id=?").run(row.id);
      this.accounts.event(row.user_id,actor,'phone.rejected','info','已拒绝恢复手机绑定',details);
      return {ok:true};
    }
    if (typeof body.code !== 'string' || !/^\d{6}$/.test(body.code) || !equalHash(row.code_hash,digest(body.code))) {
      const locked = row.attempts >= 4;
      this.db.prepare('UPDATE phone_recoveries SET attempts=attempts+1,state=? WHERE id=?').run(locked?'locked':'pending',row.id);
      if (locked) this.accounts.event(row.user_id,actor,'phone.locked','info','核对码错误次数过多，恢复申请已失效',details);
      throw fail(400,locked?'核对码错误次数过多，请重新申请':'核对码不正确，请核对申请手机上的 6 位数字');
    }
    // Never leave an unbound slot. All phone sessions and pairing credentials
    // change together, and live sockets are disconnected only after commit.
    this.db.exec('BEGIN IMMEDIATE');
    try {
      const live = this.current(row.user_id);
      if (!this.pending(live) || live.id !== row.id || (hostId && !this.trusted(row.user_id,hostId))) throw stale();
      this.db.prepare('UPDATE account_phones SET device_hash=?,name=? WHERE user_id=?').run(row.new_hash,row.name,row.user_id);
      this.db.prepare("UPDATE account_sessions SET revoked_at=? WHERE user_id=? AND client='android' AND revoked_at IS NULL").run(this.clock(),row.user_id);
      this.db.prepare(`UPDATE hosts SET mobile_hash=NULL,mobile_name=NULL,pending_hash=NULL,pending_name=NULL,pair_hash=NULL,pair_expires=NULL
        WHERE id IN (SELECT host_id FROM account_hosts WHERE user_id=?)`).run(row.user_id);
      this.db.prepare('UPDATE hosts SET pending_hash=NULL,pending_name=NULL WHERE id IN (SELECT host_id FROM mobile_claim_hosts WHERE pending_user_id=?)').run(row.user_id);
      this.db.prepare('UPDATE mobile_claim_hosts SET pending_user_id=NULL,pending_session_hash=NULL WHERE pending_user_id=?').run(row.user_id);
      this.db.prepare('DELETE FROM account_legacy_mobile WHERE host_id IN (SELECT host_id FROM account_hosts WHERE user_id=?)').run(row.user_id);
      this.invalidate(row.user_id,true);
      this.accounts.event(row.user_id,actor,'phone.approved','info','已恢复手机绑定，旧手机授权已失效',details);
      this.db.exec('COMMIT');
    } catch (error) { this.db.exec('ROLLBACK'); throw error; }
    this.accounts.changed(row.user_id);
    return {ok:true};
  }
}
