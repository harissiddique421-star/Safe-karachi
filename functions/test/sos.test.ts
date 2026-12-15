import { beforeEach, describe, test } from 'node:test';
import assert from 'node:assert/strict';
import { createSosIncident, fanOutToRecipient, onIncidentClosed, onRecipientResponded, ApiError } from '../src/sos.js';
import { CONTACT, CONTACT_2, OWNER, PENDING_CONTACT, clearDb, db, messenger, outboxCount, seedUsers, uuid } from './helpers.js';

const loc = () => ({ latitude: 24.86, longitude: 67.0, accuracyMeters: 10, capturedAtMillis: Date.now() });

beforeEach(async () => { await clearDb(); await seedUsers(); });

describe('createSosIncident', () => {
  test('creates incident with recipients for accepted contacts only', async () => {
    const r = await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety', location: loc() });
    assert.equal(r.recipientsQueued, 2);
    const recipients = await db.collection(`sosIncidents/${r.incidentId}/recipients`).get();
    assert.deepEqual(recipients.docs.map((d) => d.id).sort(), [CONTACT, CONTACT_2].sort());
    assert.ok(!recipients.docs.some((d) => d.id === PENDING_CONTACT));
    for (const d of recipients.docs) {
      assert.equal(d.get('deliveryStatus'), 'queued');
      assert.equal(d.get('responseStatus'), 'pending');
    }
    const inc = await db.doc(`sosIncidents/${r.incidentId}`).get();
    assert.equal(inc.get('status'), 'active');
    assert.equal(inc.get('locationAvailable'), true);
  });

  test('same clientRequestId is idempotent', async () => {
    const id = uuid();
    const a = await createSosIncident(db, OWNER, { clientRequestId: id, type: 'medical' });
    const b = await createSosIncident(db, OWNER, { clientRequestId: id, type: 'medical' });
    assert.equal(a.incidentId, b.incidentId);
    assert.equal(b.duplicate, true);
    assert.equal((await db.collection('sosIncidents').count().get()).data().count, 1);
  });

  test('a second SOS while one is active returns the active one', async () => {
    const a = await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety' });
    const b = await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety' });
    assert.equal(b.incidentId, a.incidentId);
    assert.equal(b.duplicate, true);
  });

  test('missing location is allowed and recorded with a reason', async () => {
    const r = await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety', locationUnavailableReason: 'permission_denied' });
    const inc = await db.doc(`sosIncidents/${r.incidentId}`).get();
    assert.equal(inc.get('locationAvailable'), false);
    assert.equal(inc.get('locationUnavailableReason'), 'permission_denied');
  });

  test('no trusted contacts still creates the incident with zero recipients', async () => {
    await db.recursiveDelete(db.collection(`users/${OWNER}/trustedContacts`));
    const r = await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety' });
    assert.equal(r.recipientsQueued, 0);
  });

  test('invalid input is rejected', async () => {
    await assert.rejects(createSosIncident(db, OWNER, { clientRequestId: 'x', type: 'personal_safety' }), ApiError);
    await assert.rejects(createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'party' }), ApiError);
    await assert.rejects(createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'medical', location: { ...loc(), latitude: 200 } }), ApiError);
  });

  test('suspended accounts cannot create incidents', async () => {
    await db.doc(`users/${OWNER}`).update({ accountStatus: 'suspended' });
    await assert.rejects(createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'medical' }), /not active/);
  });

  test('rate limit applies to new incidents only', async () => {
    for (let i = 0; i < 5; i++) {
      const r = await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety' });
      await db.doc(`sosIncidents/${r.incidentId}`).update({ status: 'cancelled' });
    }
    await assert.rejects(createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety' }), /Too many alerts/);
  });
});

describe('fan-out', () => {
  test('marks sent (not delivered) when FCM accepts', async () => {
    const r = await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety' });
    await fanOutToRecipient(db, messenger, r.incidentId, CONTACT);
    const rec = await db.doc(`sosIncidents/${r.incidentId}/recipients/${CONTACT}`).get();
    assert.equal(rec.get('deliveryStatus'), 'sent');
    assert.equal(rec.get('deliveredAt'), null);
    const out = await db.collection('_emulatorOutbox').get();
    assert.equal(out.size, 1);
    const data = out.docs[0].get('data');
    assert.equal(data.incidentId, r.incidentId);
    assert.ok(!JSON.stringify(data).includes('24.86'), 'push payload must not contain coordinates');
  });

  test('is idempotent', async () => {
    const r = await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety' });
    await fanOutToRecipient(db, messenger, r.incidentId, CONTACT);
    await fanOutToRecipient(db, messenger, r.incidentId, CONTACT);
    assert.equal(await outboxCount(), 1);
  });

  test('no device tokens marks failed', async () => {
    await db.recursiveDelete(db.collection(`users/${CONTACT}/fcmTokens`));
    const r = await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety' });
    await fanOutToRecipient(db, messenger, r.incidentId, CONTACT);
    const rec = await db.doc(`sosIncidents/${r.incidentId}/recipients/${CONTACT}`).get();
    assert.equal(rec.get('deliveryStatus'), 'failed');
    assert.equal(rec.get('failureReason'), 'no_tokens');
  });

  test('invalid tokens are removed', async () => {
    await db.doc(`users/${CONTACT}/fcmTokens/t1`).update({ token: 'invalid-123' });
    const r = await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety' });
    await fanOutToRecipient(db, messenger, r.incidentId, CONTACT);
    assert.equal((await db.doc(`users/${CONTACT}/fcmTokens/t1`).get()).exists, false);
  });

  test('contact removed before sending is not alerted', async () => {
    const r = await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety' });
    await db.doc(`users/${OWNER}/trustedContacts/${CONTACT}`).delete();
    await fanOutToRecipient(db, messenger, r.incidentId, CONTACT);
    assert.equal(await outboxCount(), 0);
    assert.equal((await db.doc(`sosIncidents/${r.incidentId}/recipients/${CONTACT}`).get()).get('deliveryStatus'), 'failed');
  });

  test('incident closed before sending expires the delivery', async () => {
    const r = await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety' });
    await db.doc(`sosIncidents/${r.incidentId}`).update({ status: 'cancelled' });
    await fanOutToRecipient(db, messenger, r.incidentId, CONTACT);
    assert.equal((await db.doc(`sosIncidents/${r.incidentId}/recipients/${CONTACT}`).get()).get('deliveryStatus'), 'expired');
  });
});

describe('responses and closing', () => {
  test('acknowledgement notifies owner and the other recipients', async () => {
    const r = await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety' });
    await onRecipientResponded(db, messenger, r.incidentId, CONTACT, { responseStatus: 'seen' }, { responseStatus: 'acknowledged' });
    const tokens = (await db.collection('_emulatorOutbox').get()).docs.map((d) => d.get('token')).sort();
    assert.deepEqual(tokens, [`token-${CONTACT_2}`, `token-${OWNER}`].sort());
    const events = await db.collection(`sosIncidents/${r.incidentId}/events`).where('eventType', '==', 'recipient_responding').get();
    assert.equal(events.size, 1);
  });

  test('closing expires queued deliveries and notifies recipients', async () => {
    const r = await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety' });
    await fanOutToRecipient(db, messenger, r.incidentId, CONTACT);   // CONTACT_2 stays queued
    await onIncidentClosed(db, messenger, r.incidentId, { status: 'active' }, { status: 'resolved', ownerUid: OWNER });
    assert.equal((await db.doc(`sosIncidents/${r.incidentId}/recipients/${CONTACT_2}`).get()).get('deliveryStatus'), 'expired');
    const inc = await db.doc(`sosIncidents/${r.incidentId}`).get();
    assert.ok(inc.get('expireAt'), 'retention expiry set');
    assert.equal((await db.collection('auditLogs').where('action', '==', 'sos.resolved').get()).size, 1);
  });
});
