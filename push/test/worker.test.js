import test from 'node:test';
import assert from 'node:assert/strict';
import { handler, membership, eventData, PushRoom } from '../src/worker.js';

const meta = { members: { phoneA: true, phoneB: true }, authMembers: { alice: 'phoneA', bob: 'phoneB' } };
const member = membership(meta, 'alice');
const token = 'a'.repeat(160);
const deviceToken = 'fcm_'.repeat(40);
const data = { v: '1', room: 'ABCDEF', kind: 'chat', channel: 'preview', event: 'chat:phoneA:message_1',
  sender: 'phoneA', name: 'A', body: 'hello', at: String(Date.now()) };
class Storage {
  values = new Map(); alarm = null;
  async get(key) { return structuredClone(this.values.get(key)); }
  async put(key, value) { this.values.set(key, structuredClone(value)); }
  async delete(key) { this.values.delete(key); }
  async deleteAll() { this.values.clear(); this.alarm = null; }
  async list({ prefix, limit = Infinity }) { return new Map([...this.values].filter(([key]) => key.startsWith(prefix)).slice(0, limit).map(([k, v]) => [k, structuredClone(v)])); }
  async setAlarm(time) { this.alarm = time; }
  async getAlarm() { return this.alarm; }
}
function room() {
  const storage = new Storage(); let lock = Promise.resolve();
  const object = new PushRoom({ storage, blockConcurrencyWhile: fn => {
    const result = lock.then(fn); lock = result.catch(() => {}); return result;
  } }, {});
  object.calls = []; object.outcomes = [];
  object.deliver = async (token, data) => { object.calls.push({ token, data }); return object.outcomes.shift() || 'sent'; };
  return { object, storage, post: (path, body) => object.fetch(new Request(`https://private/${path}`, { method: 'POST', body: JSON.stringify(body) })) };
}
async function registered() {
  const r = room();
  await r.post('register', { uid: 'alice', member, token: 'sender-token', invites: false });
  await r.post('register', { uid: 'bob', member: membership(meta, 'bob'), token: deviceToken, invites: true });
  return r;
}
const enqueue = r => r.post('event', { uid: 'alice', member, data });

test('membership fails closed for outsiders, duplicate identities and overfull rooms', () => {
  assert.equal(membership(meta, 'mallory'), null);
  assert.equal(membership({ ...meta, authMembers: { alice: 'phoneA', eve: 'phoneA' } }, 'alice'), null);
  assert.equal(membership({ members: { a: true, b: true, c: true }, authMembers: { alice: 'a' } }, 'alice'), null);
  assert.equal(membership({ members: { a: true }, authMembers: { alice: 'missing' } }, 'alice'), null);
  assert.equal(member.participant, 'phoneA');
});

test('only fresh persisted source rows can generate bounded notification content', () => {
  const now = Date.now(); const body = { room: 'ABCDEF', channel: 'preview', kind: 'chat', key: 'row' };
  const row = { id: 'msg_1', from: 'phoneA', type: 'CHAT', pushAt: now, payload: { name: 'A', text: 'x'.repeat(3000) } };
  assert.equal(eventData(body, row, member, now).body.length, 500);
  for (const invalid of [{ ...row, from: 'phoneB' }, { ...row, type: 'PLAY' }, { ...row, pushAt: now - 86400001 }, { ...row, pushAt: null }]) {
    assert.equal(eventData(body, invalid, member, now), null);
  }
  assert.equal(eventData({ ...body, kind: 'invite', key: 'invite_1' }, { id: 'different', from: 'phoneA', at: now }, member, now), null);
});

test('public API rejects unauthenticated, invalid, oversized and outsider requests', async () => {
  const seen = []; const env = { ROOMS: { idFromName: x => x, get: id => ({ fetch: async (_, init) => {
    seen.push({ id, body: JSON.parse(init.body) }); return Response.json({ ok: true });
  } }) } };
  const fetch = handler({ identity: async () => 'alice', readRoom: async () => meta });
  const req = (body, headers = {}) => new Request('https://push/v1/register', { method: 'POST',
    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}`, ...headers }, body: JSON.stringify(body) });
  assert.equal((await fetch(req({ room: 'ABCDEF', channel: 'preview', token: deviceToken }, { Authorization: '' }), env)).status, 401);
  assert.equal((await fetch(req({ room: '../secret', channel: 'preview', token: deviceToken }), env)).status, 400);
  assert.equal((await fetch(req({ room: 'ABCDEF', channel: 'preview', token: 'x'.repeat(9000) }), env)).status, 413);
  assert.equal((await fetch(req({ room: 'ABCDEF', channel: 'preview', token: deviceToken }), env)).status, 200);
  assert.equal(seen[0].id, 'preview:ABCDEF');
  assert.equal(seen[0].body.uid, 'alice');
  const outsider = handler({ identity: async () => 'outsider', readRoom: async () => meta });
  assert.equal((await outsider(req({ room: 'ABCDEF', channel: 'preview', token: deviceToken }), env)).status, 403);
});

test('API ignores attacker-supplied content and target tokens on event requests', async () => {
  let forwarded;
  const now = Date.now();
  const fetch = handler({ identity: async () => 'alice', readRoom: async (_, __, path) => path === 'meta' ? meta :
    { id: 'message_1', type: 'CHAT', from: 'phoneA', pushAt: now, payload: { text: 'Saved content', name: 'Saved name' } } });
  const env = { ROOMS: { idFromName: x => x, get: () => ({ fetch: async (_, init) => {
    forwarded = JSON.parse(init.body); return Response.json({ ok: true });
  } }) } };
  await fetch(new Request('https://push/v1/events', { method: 'POST', headers: {
    Authorization: `Bearer ${token}`, 'Content-Type': 'application/json',
  }, body: JSON.stringify({ room: 'ABCDEF', channel: 'preview', kind: 'chat', key: 'row',
    body: 'Injected content', target: 'arbitrary-token', uid: 'bob' }) }), env);
  assert.equal(forwarded.data.body, 'Saved content');
  assert.equal(forwarded.uid, 'alice');
  assert.equal(forwarded.target, undefined);
});

test('private registrations are never returned, and only the partner receives', async () => {
  const r = await registered(); const response = await enqueue(r);
  assert.equal(response.status, 202);
  assert.deepEqual(await response.json(), { ok: true, queued: true });
  assert.ok(r.storage.alarm);
  await r.object.alarm();
  assert.equal(r.object.calls.length, 1);
  assert.equal(r.object.calls[0].token, deviceToken);
  assert.equal((await r.storage.list({ prefix: 'job:' })).size, 0);
});

test('concurrent retries and retries after restart enqueue/send only one job', async () => {
  const r = await registered();
  const responses = await Promise.all(Array.from({ length: 20 }, () => enqueue(r)));
  const results = await Promise.all(responses.map(r => r.json()));
  assert.equal(results.filter(r => r.duplicate).length, 19);
  assert.equal((await r.storage.list({ prefix: 'job:' })).size, 1);
  await r.object.alarm();
  assert.equal((await (await enqueue(r)).json()).duplicate, true);
  await r.object.alarm();
  assert.equal(r.object.calls.length, 1);
});

test('FCM transient failures persist a retry, then recover with the rotated token', async () => {
  const r = await registered(); r.object.outcomes = ['retry', 'sent'];
  await enqueue(r); await r.object.alarm();
  const [key, job] = [...(await r.storage.list({ prefix: 'job:' }))][0];
  assert.equal(job.attempts, 1); assert.ok(r.storage.alarm > Date.now());
  await r.post('register', { uid: 'bob', member: membership(meta, 'bob'), token: 'rotated-token', invites: true });
  job.next = Date.now() - 1; await r.storage.put(key, job);
  await r.object.alarm();
  assert.equal(r.object.calls.at(-1).token, 'rotated-token');
  assert.equal((await r.storage.list({ prefix: 'job:' })).size, 0);
});

test('unregistering before an alarm cancels pending delivery without membership access', async () => {
  const r = await registered(); await enqueue(r);
  await r.post('unregister', { uid: 'bob' }); await r.object.alarm();
  assert.equal(r.object.calls.length, 0);
});

test('unregistered FCM tokens are removed; a permanent rejection is not retried', async () => {
  for (const outcome of ['unregistered', 'rejected']) {
    const r = await registered(); r.object.outcomes = [outcome]; await enqueue(r); await r.object.alarm();
    const state = await r.storage.get('state');
    assert.equal(Boolean(state.devices.bob), outcome !== 'unregistered');
    assert.equal((await r.storage.list({ prefix: 'job:' })).size, 0);
  }
});

test('invitations require recipient opt-in, and removed members are pruned', async () => {
  const r = await registered();
  await r.post('register', { uid: 'bob', member: membership(meta, 'bob'), token: deviceToken, invites: false });
  const invite = { ...data, kind: 'invite', event: 'invite:new_1' };
  assert.equal((await (await r.post('event', { uid: 'alice', member, data: invite })).json()).queued, false);
  const onlyAlice = membership({ members: { phoneA: true }, authMembers: { alice: 'phoneA' } }, 'alice');
  await r.post('register', { uid: 'alice', member: onlyAlice, token: 'own-token', invites: true });
  assert.equal((await r.storage.get('state')).devices.bob, undefined);
});

test('rate limiting and bounded retry/expiry prevent unbounded sends', async () => {
  const r = await registered();
  for (let i = 0; i < 6; i++) assert.equal((await r.post('event', { uid: 'alice', member,
    data: { ...data, kind: 'invite', event: `invite:rate_${i}` } })).status, 202);
  assert.equal((await r.post('event', { uid: 'alice', member,
    data: { ...data, kind: 'invite', event: 'invite:rate_7' } })).status, 429);
  for (const [key, job] of await r.storage.list({ prefix: 'job:' })) {
    job.expires = Date.now() - 1; await r.storage.put(key, job);
  }
  for (let i = 0; i < 6; i++) await r.object.alarm();
  assert.equal(r.object.calls.length, 0);
  assert.equal((await r.storage.list({ prefix: 'job:' })).size, 0);
});
