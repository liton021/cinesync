import { identity, readRoom, sendFcm } from './google.js';

const ROOM = /^[A-Z0-9]{4,8}$/;
const KEY = /^[A-Za-z0-9_-]{1,120}$/;
const CHANNELS = new Set(['stable', 'preview', 'debug']);
const DAY = 86400000;
const DEVICE_TTL = 35 * DAY;
const json = (value, status = 200) => Response.json(value, {
  status, headers: { 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' },
});

export function membership(meta, uid) {
  const members = Object.entries(meta?.members || {}).filter(([, value]) => value === true).map(([key]) => key);
  const auth = Object.entries(meta?.authMembers || {});
  // Fail closed on malformed / overfull rooms. Do not turn the legacy client-side
  // two-phone cap into an arbitrary fan-out service.
  if (members.length < 1 || members.length > 2 || auth.length < 1 || auth.length > 2 ||
      auth.some(([, participant]) => !members.includes(participant)) ||
      new Set(auth.map(([, participant]) => participant)).size !== auth.length) return null;
  const participant = meta.authMembers[uid];
  return members.includes(participant) ? { participant, auth: Object.fromEntries(auth) } : null;
}

export function eventData(body, row, member, now) {
  if (row?.from !== member.participant) return null;
  if (body.kind === 'chat') {
    if (row.type !== 'CHAT' || typeof row.id !== 'string' || !KEY.test(row.id) ||
        typeof row.payload?.text !== 'string' || !row.payload.text.trim()) return null;
    const at = row.pushAt;
    if (!Number.isFinite(at) || now - at < -60000 || now - at > DAY) return null;
    return { v: '1', room: body.room, channel: body.channel, kind: 'chat',
      event: `chat:${row.from}:${row.id}`, sender: row.from,
      name: String(row.payload.name || 'Partner').slice(0, 40),
      body: (row.payload.sticker ? 'Sent a sticker' : row.payload.gif ? 'Sent a GIF' : row.payload.text).slice(0, 500),
      at: String(at) };
  }
  if (row.id !== body.key || !Number.isFinite(row.at) || now - row.at < -60000 || now - row.at > 3600000) return null;
  return { v: '1', room: body.room, channel: body.channel, kind: 'invite', event: `invite:${row.id}`,
    sender: row.from, name: String(row.name || 'Partner').slice(0, 40),
    body: 'Your partner is ready for movie night. Tap to open the room.', at: String(row.at) };
}

/** Dependency injection is only for offline tests; there is no public test bypass. */
export function handler(deps = { identity, readRoom }) {
  return async (request, env) => {
    const path = new URL(request.url).pathname;
    if (request.method === 'GET' && path === '/health') return json({ ok: true, service: 'cinesync-push', protocol: 1,
      configured: Boolean(env.ROOMS && env.FIREBASE_PROJECT_ID && env.FIREBASE_DATABASE_URL && env.FCM_SERVICE_ACCOUNT_JSON),
      revision: env.BUILD_REVISION || 'initial' });
    if (request.method !== 'POST' || !['/v1/register', '/v1/unregister', '/v1/events'].includes(path)) return json({ error: 'not_found' }, 404);
    if (!request.headers.get('content-type')?.startsWith('application/json')) return json({ error: 'json_required' }, 415);
    if (Number(request.headers.get('content-length') || 0) > 8192) return json({ error: 'too_large' }, 413);
    const bearer = request.headers.get('authorization')?.match(/^Bearer ([A-Za-z0-9._-]{100,4096})$/)?.[1];
    if (!bearer) return json({ error: 'unauthorized' }, 401);
    let uid;
    try { uid = await deps.identity(bearer, env); } catch (error) {
      const codes = new Set(['ERR_JWT_EXPIRED', 'ERR_JWT_CLAIM_VALIDATION_FAILED',
        'ERR_JWS_SIGNATURE_VERIFICATION_FAILED', 'ERR_JWKS_NO_MATCHING_KEY', 'ERR_JWKS_TIMEOUT', 'ERR_JOSE_NOT_SUPPORTED']);
      return json({ error: 'unauthorized', reason: codes.has(error.code) ? error.code : 'verification_unavailable' }, 401);
    }
    let body;
    try {
      const reader = request.body?.getReader();
      if (!reader) return json({ error: 'json_required' }, 400);
      const chunks = []; let size = 0;
      while (true) {
        const { value, done } = await reader.read(); if (done) break;
        size += value.byteLength;
        if (size > 8192) { await reader.cancel(); return json({ error: 'too_large' }, 413); }
        chunks.push(value);
      }
      const bytes = new Uint8Array(size); let offset = 0;
      for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.byteLength; }
      body = JSON.parse(new TextDecoder().decode(bytes));
    } catch { return json({ error: 'invalid_json' }, 400); }
    if (!body || typeof body.room !== 'string' || !ROOM.test(body.room) || !CHANNELS.has(body.channel)) return json({ error: 'invalid_request' }, 400);
    if (path === '/v1/register' && (typeof body.token !== 'string' || !/^[A-Za-z0-9:_-]{32,4096}$/.test(body.token))) return json({ error: 'invalid_token' }, 400);
    if (path === '/v1/events' && (!['chat', 'invite'].includes(body.kind) || typeof body.key !== 'string' || !KEY.test(body.key))) return json({ error: 'invalid_event' }, 400);
    let stage = 'room_namespace';
    try {
      const id = env.ROOMS.idFromName(`${body.channel}:${body.room}`);
      const stub = env.ROOMS.get(id);
      // Deletion is safe without current membership: it can only remove the
      // authenticated UID's own private registration, even after a room was deleted.
      if (path === '/v1/unregister') return await stub.fetch('https://private/unregister', {
        method: 'POST', body: JSON.stringify({ uid }),
      });
      stage = 'room_membership';
      const meta = await deps.readRoom(env, body.room, 'meta', bearer);
      const member = membership(meta, uid);
      if (!member) return json({ error: 'not_a_two_phone_member' }, 403);
      stage = 'room_storage';
      if (path === '/v1/register') return await stub.fetch('https://private/register', {
        method: 'POST', body: JSON.stringify({ uid, member, token: body.token, invites: body.invites === true }),
      });
      stage = 'event_read';
      const row = await deps.readRoom(env, body.room,
        body.kind === 'chat' ? `chat/${body.key}` : 'together/plans/invite', bearer);
      if (row === undefined) return json({ error: 'not_a_member' }, 403);
      if (!row) return json({ error: 'event_not_ready' }, 409);
      const data = eventData(body, row, member, Date.now());
      if (!data) return json({ error: 'event_not_eligible' }, 422);
      stage = 'room_storage';
      return await stub.fetch('https://private/event', {
        method: 'POST', body: JSON.stringify({ uid, member, data }),
      });
    } catch (error) {
      const detail = /^database_http_\d{3}$/.test(error.code) ? error.code :
        ['TypeError', 'TimeoutError', 'AbortError', 'SyntaxError'].includes(error.name) ? error.name : 'unavailable';
      return json({ error: 'temporarily_unavailable', stage, detail }, 503);
    }
  };
}

export default { fetch: handler() };

/** Private SQLite-backed, per-room-and-channel mailbox. No public listing API. */
export class PushRoom {
  constructor(ctx, env) { this.ctx = ctx; this.env = env; }
  async load() {
    return await this.ctx.storage.get('state') || { devices: {}, done: [], limits: {} };
  }
  prune(state, now) {
    state.done = state.done.filter(item => now - item.at < DAY).slice(-512);
    for (const [uid, device] of Object.entries(state.devices)) {
      if (now - device.at > DEVICE_TTL) delete state.devices[uid];
    }
    for (const [key, limit] of Object.entries(state.limits)) if (now > limit.until) delete state.limits[key];
  }
  budget(state, key, max, interval, now) {
    const limit = state.limits[key] || { count: 0, until: now + interval };
    if (limit.count >= max && now < limit.until) return false;
    state.limits[key] = { ...limit, count: limit.count + 1 };
    return true;
  }
  async fetch(request) {
    return this.ctx.blockConcurrencyWhile(async () => {
      const body = await request.json();
      const path = new URL(request.url).pathname;
      const now = Date.now(); const state = await this.load(); this.prune(state, now);
      if (path === '/unregister') {
        delete state.devices[body.uid];
        await this.ctx.storage.put('state', state);
        return json({ ok: true });
      }
      // Prune registrations which are no longer members before any fan-out.
      for (const [uid, device] of Object.entries(state.devices)) {
        if (body.member.auth[uid] !== device.participant) delete state.devices[uid];
      }
      if (path === '/register') {
        if (!this.budget(state, `reg:${body.uid}`, 30, 600000, now)) return json({ error: 'rate_limited' }, 429);
        state.devices[body.uid] = { token: body.token, participant: body.member.participant, invites: body.invites, at: now };
        await this.ctx.storage.put('state', state);
        if (!await this.ctx.storage.getAlarm()) await this.ctx.storage.setAlarm(now + DEVICE_TTL);
        return json({ ok: true });
      }
      const event = body.data.event;
      const pending = await this.ctx.storage.get(`job:${event}`);
      if (pending) await this.ctx.storage.setAlarm(Math.max(now + 1000, pending.next));
      if (state.done.some(item => item.id === event) || pending) return json({ ok: true, duplicate: true }, 202);
      const invite = body.data.kind === 'invite';
      if (!this.budget(state, `${invite ? 'invite' : 'chat'}:${body.uid}`, invite ? 6 : 60, invite ? 600000 : 60000, now)) return json({ error: 'rate_limited' }, 429);
      const jobs = await this.ctx.storage.list({ prefix: 'job:', limit: 101 });
      if (jobs.size >= 100) return json({ error: 'queue_full' }, 503);
      const targets = Object.entries(state.devices).filter(([uid, device]) => uid !== body.uid &&
        device.participant !== body.member.participant && body.member.auth[uid] === device.participant &&
        (body.data.kind !== 'invite' || device.invites)).map(([uid]) => uid);
      if (!targets.length) {
        state.done.push({ id: event, at: now });
        await this.ctx.storage.put('state', state);
        return json({ ok: true, queued: false }, 202);
      }
      // Persist BEFORE acknowledging the sender. An alarm owns delivery/retry
      // even if the sending phone goes offline immediately afterwards.
      await this.ctx.storage.put(`job:${event}`, { data: body.data, targets, attempts: 0, next: now,
        expires: Math.min(Number(body.data.at) + (invite ? 3600000 : DAY), now + 15 * 60000) });
      await this.ctx.storage.put('state', state);
      const alarm = await this.ctx.storage.getAlarm();
      if (!alarm || alarm > now + 1000) await this.ctx.storage.setAlarm(now + 1000);
      return json({ ok: true, queued: true }, 202);
    });
  }
  async deliver(token, data) { return sendFcm(this.env, token, data); }
  async alarm() {
    return this.ctx.blockConcurrencyWhile(async () => {
      const state = await this.load(); const now = Date.now(); this.prune(state, now);
      const jobs = await this.ctx.storage.list({ prefix: 'job:' });
      let next = Infinity; let processed = 0;
      for (const [key, job] of jobs) {
        if (job.next > now) { next = Math.min(next, job.next); continue; }
        if (processed++ >= 1) { next = Math.min(next, now + 1000); continue; }
        const remaining = [];
        if (now < job.expires && job.attempts < 8) {
          for (const uid of job.targets) {
            const device = state.devices[uid];
            if (!device) continue;
            const result = await this.deliver(device.token, job.data);
            if (result === 'retry') remaining.push(uid);
            if (result === 'unregistered') delete state.devices[uid];
          }
        }
        if (!remaining.length) {
          state.done.push({ id: job.data.event, at: now });
          await this.ctx.storage.delete(key);
        } else {
          job.targets = remaining; job.attempts++;
          job.next = now + Math.min(300000, 5000 * 2 ** job.attempts);
          next = Math.min(next, job.next); await this.ctx.storage.put(key, job);
        }
      }
      this.prune(state, now);
      await this.ctx.storage.put('state', state);
      if (Number.isFinite(next)) await this.ctx.storage.setAlarm(next);
      else if (Object.keys(state.devices).length || state.done.length) await this.ctx.storage.setAlarm(now + DEVICE_TTL);
      else await this.ctx.storage.deleteAll();
    });
  }
}
