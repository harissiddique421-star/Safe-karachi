import { beforeEach, describe, test } from 'node:test';
import assert from 'node:assert/strict';
import { getAuth, type Auth } from 'firebase-admin/auth';
import { type Deps, handleCallable, handleCron } from '../src/http.js';
import { CONTACT, OWNER, clearDb, db, messenger, outboxCount, seedUsers, uuid } from './helpers.js';

const auth = getAuth();
const deps = (over: Partial<Deps> = {}): Deps => ({
  db, auth, messenger, verifyAppCheck: async (t) => t === 'good-appcheck', appCheckRequired: false,
  cronSecret: 'cron-secret', log: () => {}, ...over,
});

async function tokenFor(uid: string): Promise<string> {
  const email = `${uid}@example.test`;
  try { await auth.createUser({ uid, email, password: 'test-password-1' }); } catch { /* exists */ }
  const host = process.env.FIREBASE_AUTH_EMULATOR_HOST;
  const r = await fetch(`http://${host}/identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=fake`, {
    method: 'POST', headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ email, password: 'test-password-1', returnSecureToken: true }),
  });
  return ((await r.json()) as { idToken: string }).idToken;
}

const post = (data: unknown, token?: string, extra: Record<string, string> = {}) => ({
  method: 'POST', headers: { ...(token ? { authorization: `Bearer ${token}` } : {}), ...extra }, body: { data },
});

const sosInput = () => ({ clientRequestId: uuid(), type: 'personal_safety', locationUnavailableReason: 'permission_denied' });

beforeEach(async () => { await clearDb(); await seedUsers(); });

describe('HTTP callable layer (free Vercel host)', () => {
  test('requires sign-in, a known function and POST', async () => {
    assert.equal((await handleCallable(deps(), 'createSos', post(sosInput()))).status, 401);
    const t = await tokenFor(OWNER);
    assert.equal((await handleCallable(deps(), 'nope', post({}, t))).status, 404);
    assert.equal((await handleCallable(deps(), 'toString', post({}, t))).status, 404);
    assert.equal((await handleCallable(deps(), 'createSos', { ...post({}, t), method: 'GET' })).status, 400);
    assert.equal((await handleCallable(deps(), 'createSos', post({}, 'forged.token.value'))).status, 401);
  });

  test('enforces App Check when required', async () => {
    const t = await tokenFor(OWNER);
    const d = deps({ appCheckRequired: true });
    const missing = await handleCallable(d, 'createSos', post(sosInput(), t));
    assert.equal(missing.status, 401);
    const ok = await handleCallable(d, 'createSos', post(sosInput(), t, { 'x-firebase-appcheck': 'good-appcheck' }));
    assert.equal(ok.status, 200);
  });

  test('createSos sends to accepted contacts before responding', async () => {
    const t = await tokenFor(OWNER);
    const res = await handleCallable(deps(), 'createSos', post(sosInput(), t));
    assert.equal(res.status, 200);
    const incidentId = (res.body as { result: { incidentId: string } }).result.incidentId;
    const recipients = await db.collection(`sosIncidents/${incidentId}/recipients`).get();
    assert.ok(recipients.size > 0);
    for (const r of recipients.docs) assert.equal(r.get('deliveryStatus'), 'sent');   // sent, never "delivered"
    assert.equal(await outboxCount(), recipients.size);
  });

  test('a response is announced once, and only by the recipient', async () => {
    const owner = await tokenFor(OWNER);
    const contact = await tokenFor(CONTACT);
    const created = await handleCallable(deps(), 'createSos', post(sosInput(), owner));
    const incidentId = (created.body as { result: { incidentId: string } }).result.incidentId;
    await db.doc(`sosIncidents/${incidentId}/recipients/${CONTACT}`).update({ responseStatus: 'acknowledged' });
    const before = await outboxCount();
    const first = await handleCallable(deps(), 'notifySosResponse', post({ incidentId }, contact));
    assert.deepEqual((first.body as { result: unknown }).result, { notified: true });
    assert.ok(await outboxCount() > before);
    const again = await handleCallable(deps(), 'notifySosResponse', post({ incidentId }, contact));
    assert.deepEqual((again.body as { result: unknown }).result, { notified: false });
    const byOwner = await handleCallable(deps(), 'notifySosResponse', post({ incidentId }, owner));
    assert.deepEqual((byOwner.body as { result: unknown }).result, { notified: false });
  });

  test('closing is processed once and only for the owner', async () => {
    const owner = await tokenFor(OWNER);
    const contact = await tokenFor(CONTACT);
    const created = await handleCallable(deps(), 'createSos', post(sosInput(), owner));
    const incidentId = (created.body as { result: { incidentId: string } }).result.incidentId;
    await db.doc(`sosIncidents/${incidentId}`).update({ status: 'resolved', locationSharingActive: false, lastLocation: null });
    assert.equal((await handleCallable(deps(), 'notifySosClosed', post({ incidentId }, contact))).status, 404);
    const first = await handleCallable(deps(), 'notifySosClosed', post({ incidentId }, owner));
    assert.deepEqual((first.body as { result: unknown }).result, { processed: true });
    const doc = await db.doc(`sosIncidents/${incidentId}`).get();
    assert.equal(doc.get('closeProcessed'), true);
    assert.ok(doc.get('expireAt'));
    const again = await handleCallable(deps(), 'notifySosClosed', post({ incidentId }, owner));
    assert.deepEqual((again.body as { result: unknown }).result, { processed: false });
  });

  test('scheduled sweep finishes closings the app did not report', async () => {
    const owner = await tokenFor(OWNER);
    const created = await handleCallable(deps(), 'createSos', post(sosInput(), owner));
    const incidentId = (created.body as { result: { incidentId: string } }).result.incidentId;
    await db.doc(`sosIncidents/${incidentId}`).update({ status: 'cancelled', locationSharingActive: false, lastLocation: null });
    assert.equal((await handleCron(deps(), 'daily', { method: 'GET', headers: {}, body: null })).status, 401);
    assert.equal((await handleCron(deps({ cronSecret: '' }), 'daily', { method: 'GET', headers: { authorization: 'Bearer ' }, body: null })).status, 401);
    const res = await handleCron(deps(), 'daily', { method: 'GET', headers: { authorization: 'Bearer cron-secret' }, body: null });
    assert.equal(res.status, 200);
    assert.equal((await db.doc(`sosIncidents/${incidentId}`).get()).get('closeProcessed'), true);
  });

  test('account deletion needs a sign-in from the last 5 minutes', async () => {
    const staleAuth = {
      verifyIdToken: async () => ({ uid: OWNER, auth_time: Math.floor(Date.now() / 1000) - 600 }),
      deleteUser: async () => { throw new Error('must not be called'); },
    } as unknown as Auth;
    const res = await handleCallable(deps({ auth: staleAuth }), 'deleteMyAccount', post({}, 'any'));
    assert.equal(res.status, 400);
    assert.equal((res.body as { error: { status: string } }).error.status, 'FAILED_PRECONDITION');
    assert.ok((await db.doc(`users/${OWNER}`).get()).exists);
  });
});
