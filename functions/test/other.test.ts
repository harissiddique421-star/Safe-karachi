import { beforeEach, describe, test } from 'node:test';
import assert from 'node:assert/strict';
import { Timestamp } from 'firebase-admin/firestore';
import type { Auth } from 'firebase-admin/auth';
import { sweepJourneys, purgeExpiredIncidents } from '../src/journeys.js';
import { deleteUserData, exportUserData } from '../src/account.js';
import { searchDonors, requestDonorContact, respondDonorContact } from '../src/donors.js';
import { adminAction, adminListIncidents, adminQueue } from '../src/admin.js';
import { createSosIncident } from '../src/sos.js';
import { CONTACT, CONTACT_2, OWNER, ago, clearDb, db, messenger, outboxCount, seedUsers, uuid } from './helpers.js';

beforeEach(async () => { await clearDb(); await seedUsers(); });

const journey = (overrides: Record<string, unknown>) => ({
  ownerUid: OWNER, destinationLabel: 'Home', status: 'active', expectedArrivalAt: ago(1),
  sharingContactIds: [CONTACT], escalationMode: 'remind_me_only', createdAt: ago(60), ...overrides,
});

describe('journeys', () => {
  test('missed arrival marks overdue and reminds the owner only', async () => {
    await db.doc('journeys/j1').set(journey({}));
    const r = await sweepJourneys(db, messenger);
    assert.equal(r.markedOverdue, 1);
    assert.equal((await db.doc('journeys/j1').get()).get('status'), 'overdue');
    const tokens = (await db.collection('_emulatorOutbox').get()).docs.map((d) => d.get('token'));
    assert.deepEqual(tokens, [`token-${OWNER}`]);
  });

  test('contacts are notified only with the escalation setting and after grace', async () => {
    await db.doc('journeys/j1').set(journey({ status: 'overdue', expectedArrivalAt: ago(20), escalationMode: 'notify_contacts_after_grace' }));
    await db.doc('journeys/j2').set(journey({ status: 'overdue', expectedArrivalAt: ago(20), escalationMode: 'remind_me_only' }));
    await db.doc('journeys/j3').set(journey({ status: 'overdue', expectedArrivalAt: ago(5), escalationMode: 'notify_contacts_after_grace' }));
    const r = await sweepJourneys(db, messenger);
    assert.equal(r.contactsNotified, 1);
    // runs again without notifying twice
    const again = await sweepJourneys(db, messenger);
    assert.equal(again.contactsNotified, 0);
  });

  test('contacts who are no longer accepted are not notified', async () => {
    await db.doc(`users/${OWNER}/trustedContacts/${CONTACT}`).delete();
    await db.doc('journeys/j1').set(journey({ status: 'overdue', expectedArrivalAt: ago(20), escalationMode: 'notify_contacts_after_grace' }));
    assert.equal((await sweepJourneys(db, messenger)).contactsNotified, 0);
  });
});

describe('retention and account deletion', () => {
  test('expired closed incidents are purged unless on legal hold', async () => {
    await db.doc('sosIncidents/a').set({ status: 'resolved', expireAt: ago(1) });
    await db.doc('sosIncidents/a/locations/l1').set({ latitude: 1 });
    await db.doc('sosIncidents/b').set({ status: 'resolved', expireAt: ago(1), legalHold: true });
    assert.equal(await purgeExpiredIncidents(db), 1);
    assert.equal((await db.doc('sosIncidents/a/locations/l1').get()).exists, false);
    assert.equal((await db.doc('sosIncidents/b').get()).exists, true);
  });

  test('deleting an account removes personal data and trust links', async () => {
    const r = await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety' });
    await db.doc(`users/${CONTACT}/trustedContacts/${OWNER}`).set({ contactUserId: OWNER, status: 'accepted' });
    await db.doc(`bloodDonors/${OWNER}`).set({ ownerUid: OWNER, bloodGroup: 'O+' });
    await deleteUserData(db, OWNER);
    assert.equal((await db.doc(`users/${OWNER}`).get()).exists, false);
    assert.equal((await db.doc(`users/${OWNER}/fcmTokens/t1`).get()).exists, false);
    assert.equal((await db.doc(`users/${CONTACT}/trustedContacts/${OWNER}`).get()).exists, false);
    assert.equal((await db.doc(`bloodDonors/${OWNER}`).get()).exists, false);
    assert.equal((await db.doc(`sosIncidents/${r.incidentId}`).get()).exists, false);
    assert.equal((await db.collection('auditLogs').where('action', '==', 'account.deleted').get()).size, 1);
  });

  test('export contains own data', async () => {
    await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'medical' });
    const data = await exportUserData(db, OWNER);
    assert.equal(data.profile.uid, OWNER);
    assert.equal(data.sosIncidents.length, 1);
    assert.equal(data.myTrustedContacts.length, 3);
  });
});

describe('blood donors', () => {
  beforeEach(async () => {
    const base = { bloodGroup: 'O+', area: 'Saddar', availability: true, consentToContact: true, verificationStatus: 'verified' };
    await db.doc(`bloodDonors/${CONTACT}`).set({ ownerUid: CONTACT, ...base });
    await db.doc(`bloodDonors/${CONTACT_2}`).set({ ownerUid: CONTACT_2, ...base, consentToContact: false });
    await db.doc('bloodDonors/d3').set({ ownerUid: 'd3', ...base, verificationStatus: 'pending' });
  });

  test('search returns only consenting verified donors, with no identity', async () => {
    const { matches } = await searchDonors(db, OWNER, 'O+', 'Saddar');
    assert.equal(matches.length, 1);
    const text = JSON.stringify(matches);
    assert.ok(!text.includes(CONTACT), 'no donor uid in results');
    assert.deepEqual(Object.keys(matches[0]).sort(), ['area', 'bloodGroup', 'matchToken', 'verified']);
  });

  test('contact request needs your own approved blood request', async () => {
    const { matches } = await searchDonors(db, OWNER, 'O+', 'Saddar');
    await db.doc('bloodRequests/r1').set({ requesterUid: OWNER, bloodGroup: 'O+', area: 'Saddar', urgency: 'urgent', status: 'pending_verification' });
    await assert.rejects(requestDonorContact(db, messenger, OWNER, matches[0].matchToken, 'r1'), /approved/);
    await db.doc('bloodRequests/r1').update({ status: 'approved' });
    await requestDonorContact(db, messenger, OWNER, matches[0].matchToken, 'r1');
    assert.equal(await outboxCount(), 1);
    await assert.rejects(requestDonorContact(db, messenger, CONTACT_2, matches[0].matchToken, 'r1'), /expired/);
  });

  test('only the donor can answer, and only they see the requester contact', async () => {
    const { matches } = await searchDonors(db, OWNER, 'O+', 'Saddar');
    await db.doc('bloodRequests/r1').set({ requesterUid: OWNER, bloodGroup: 'O+', area: 'Saddar', urgency: 'urgent', status: 'approved' });
    await requestDonorContact(db, messenger, OWNER, matches[0].matchToken, 'r1');
    const reqId = `r1_${CONTACT}`;
    await assert.rejects(respondDonorContact(db, OWNER, reqId, true), /not found/);
    await respondDonorContact(db, CONTACT, reqId, true);
    assert.equal((await db.doc(`donorContactRequests/${reqId}`).get()).get('requesterContact').displayName, OWNER);
  });
});

describe('admin', () => {
  const fakeAuth = {} as Auth;
  const directoryAdmin = { uid: 'adm', claims: { admin: true, permissions: ['manage_directory'] } };

  test('non-admins and admins without permission are refused', async () => {
    await assert.rejects(adminAction(db, fakeAuth, { uid: OWNER, claims: {} }, { action: 'upsertEmergencyService' }), /Requires/);
    await assert.rejects(adminAction(db, fakeAuth, { uid: 'adm', claims: { admin: true, permissions: ['review_requests'] } },
      { action: 'upsertEmergencyService' }), /Requires manage_directory/);
  });

  test('verifying a directory entry needs a source and is audit-logged', async () => {
    const entry = { action: 'upsertEmergencyService', id: 's1', name: 'Rescue', phone: '1122', category: 'rescue', verificationStatus: 'verified' };
    await assert.rejects(adminAction(db, fakeAuth, directoryAdmin, entry), /source/);
    await adminAction(db, fakeAuth, directoryAdmin, { ...entry, source: 'Called the service on 2026-12-15' });
    const doc = await db.doc('emergencyServices/s1').get();
    assert.equal(doc.get('verifiedBy'), 'adm');
    assert.ok(doc.get('lastVerifiedAt') instanceof Timestamp);
    const logs = await db.collection('auditLogs').where('action', '==', 'upsertEmergencyService').get();
    assert.equal(logs.size, 1);
    assert.equal(logs.docs[0].get('actorUid'), 'adm');
  });

  test('incident review never returns location', async () => {
    await createSosIncident(db, OWNER, { clientRequestId: uuid(), type: 'personal_safety',
      location: { latitude: 24.86, longitude: 67.0, accuracyMeters: 5, capturedAtMillis: Date.now() } });
    const list = await adminListIncidents(db, { uid: 'adm', claims: { admin: true, permissions: ['review_incidents'] } });
    assert.equal(list.length, 1);
    assert.ok(!JSON.stringify(list).includes('24.86'));
    assert.equal((await db.collection('auditLogs').where('action', '==', 'admin.listIncidents').get()).size, 1);
  });

  test('moderation queues need their own permission and never expose the requester', async () => {
    await db.doc('bloodRequests/r1').set({ requesterUid: OWNER, bloodGroup: 'O+', area: 'Saddar', urgency: 'urgent',
      facilityName: null, status: 'pending_verification', createdAt: ago(5), updatedAt: ago(5) });
    await db.doc('bloodRequests/r2').set({ requesterUid: OWNER, bloodGroup: 'A+', area: 'Saddar', urgency: 'urgent',
      facilityName: null, status: 'approved', createdAt: ago(5), updatedAt: ago(5) });
    await assert.rejects(adminQueue(db, directoryAdmin, 'bloodRequests'), /Requires review_requests/);
    await assert.rejects(adminQueue(db, directoryAdmin, 'everything'), /unknown queue/);
    const reviewer = { uid: 'rev', claims: { admin: true, permissions: ['review_requests'] } };
    const { items } = await adminQueue(db, reviewer, 'bloodRequests');
    assert.deepEqual(items.map((i) => i.id), ['r1']);
    assert.ok(!JSON.stringify(items).includes(OWNER));
    assert.equal((await db.collection('auditLogs').where('action', '==', 'admin.queue.bloodRequests').get()).size, 1);
  });

  test('admins cannot change their own role or status', async () => {
    const boss = { uid: 'boss', claims: { admin: true, permissions: ['manage_admins', 'moderate_users'] } };
    await assert.rejects(adminAction(db, fakeAuth, boss, { action: 'setAdminRole', uid: 'boss', permissions: ['manage_admins'] }), /own role/);
    await assert.rejects(adminAction(db, fakeAuth, boss, { action: 'setUserStatus', uid: 'boss', status: 'active' }), /own status/);
  });
});
