import { after, before, beforeEach, describe, test } from 'node:test';
import { assertFails, assertSucceeds } from '@firebase/rules-unit-testing';
import {
  CONTACT, OWNER, STRANGER, Timestamp,
  adminDb, createEnv, db, minutesAgo, minutesFromNow, seed, serverTime,
} from './helpers.js';

let env;
before(async () => { env = await createEnv(); });
after(async () => { await env.cleanup(); });
beforeEach(async () => { await env.clearFirestore(); });

const newProfile = (uid, overrides = {}) => ({
  uid, displayName: 'Test User', email: null, phoneNumber: null, photoUrl: null,
  preferredLanguage: 'en', accountStatus: 'active', createdAt: serverTime(), updatedAt: serverTime(),
  ...overrides,
});

async function seedProfile(uid) {
  await seed(env, (f) => f.doc(`users/${uid}`).set({
    ...newProfile(uid), createdAt: minutesAgo(10), updatedAt: minutesAgo(10),
  }));
}

describe('users', () => {
  test('user can create own profile', async () => {
    await assertSucceeds(db(env, OWNER).doc(`users/${OWNER}`).set(newProfile(OWNER)));
  });

  test('user cannot create someone else profile', async () => {
    await assertFails(db(env, STRANGER).doc(`users/${OWNER}`).set(newProfile(OWNER)));
  });

  test('user cannot create profile with role or suspended status', async () => {
    await assertFails(db(env, OWNER).doc(`users/${OWNER}`).set(newProfile(OWNER, { role: 'admin' })));
    await assertFails(db(env, OWNER).doc(`users/${OWNER}`).set(newProfile(OWNER, { accountStatus: 'suspended' })));
  });

  test('user cannot store CNIC or other unexpected fields', async () => {
    await assertFails(db(env, OWNER).doc(`users/${OWNER}`).set(newProfile(OWNER, { cnic: '12345' })));
  });

  test('user can update permitted fields only', async () => {
    await seedProfile(OWNER);
    await assertSucceeds(db(env, OWNER).doc(`users/${OWNER}`).update({
      displayName: 'New Name', preferredLanguage: 'ur', updatedAt: serverTime(),
    }));
    await assertFails(db(env, OWNER).doc(`users/${OWNER}`).update({
      accountStatus: 'active', role: 'admin', updatedAt: serverTime(),
    }));
  });

  test('admins cannot read or list profiles directly or change account status', async () => {
    await seedProfile(OWNER);
    await assertFails(adminDb(env).doc(`users/${OWNER}`).get());
    await assertFails(adminDb(env).collection('users').get());
    await assertFails(adminDb(env).doc(`users/${OWNER}`).update({ accountStatus: 'suspended', updatedAt: serverTime() }));
  });

  test('stranger cannot read profile; accepted contact can', async () => {
    await seedProfile(OWNER);
    await assertFails(db(env, STRANGER).doc(`users/${OWNER}`).get());
    await seed(env, (f) => f.doc(`users/${OWNER}/trustedContacts/${CONTACT}`).set({
      contactUserId: CONTACT, displayName: 'C', relationship: 'family', status: 'accepted',
      inviteCode: 'ABCDEFGHJKLM', invitationCreatedAt: minutesAgo(5), acceptedAt: minutesAgo(4),
    }));
    await assertSucceeds(db(env, CONTACT).doc(`users/${OWNER}`).get());
  });

  test('private settings are owner only', async () => {
    const doc = `users/${OWNER}/private/security`;
    await assertSucceeds(db(env, OWNER).doc(doc).set({
      locationSharingEnabled: false, emergencyNotificationsEnabled: true,
      preferredAlertLanguage: 'en', sosCountdownSeconds: 5,
      createdAt: serverTime(), updatedAt: serverTime(),
    }));
    await assertFails(db(env, STRANGER).doc(doc).get());
    await assertFails(db(env, OWNER).doc(doc).set({
      locationSharingEnabled: false, emergencyNotificationsEnabled: true,
      preferredAlertLanguage: 'en', sosCountdownSeconds: 60,
      createdAt: serverTime(), updatedAt: serverTime(),
    }));
  });

  test('FCM tokens are owner only', async () => {
    const doc = `users/${OWNER}/fcmTokens/t1`;
    await assertSucceeds(db(env, OWNER).doc(doc).set({
      token: 'tok', platform: 'android', createdAt: serverTime(), updatedAt: serverTime(),
    }));
    await assertFails(db(env, STRANGER).doc(doc).get());
    await assertFails(db(env, CONTACT).collection(`users/${OWNER}/fcmTokens`).get());
    await assertFails(adminDb(env).doc(doc).get());
  });
});

describe('trusted contact invitations', () => {
  const CODE = 'K7M2Q9X4ZP3R';

  async function ownerCreatesInvite() {
    await assertSucceeds(db(env, OWNER).doc(`invites/${CODE}`).set({
      ownerUid: OWNER, ownerDisplayName: 'Owner', relationship: 'family', status: 'open',
      createdAt: serverTime(), expiresAt: minutesFromNow(48 * 60),
    }));
  }

  async function redeem(asUid, code = CODE) {
    const f = db(env, asUid);
    const invite = await f.doc(`invites/${code}`).get();
    const batch = f.batch();
    batch.set(f.doc(`users/${OWNER}/trustedContacts/${asUid}`), {
      contactUserId: asUid, displayName: 'Contact', relationship: 'family', status: 'accepted',
      inviteCode: code, invitationCreatedAt: invite.data().createdAt, acceptedAt: serverTime(),
    });
    batch.update(f.doc(`invites/${code}`), {
      status: 'redeemed', redeemedBy: asUid, redeemedAt: serverTime(),
    });
    return batch.commit();
  }

  test('contact accepts an invite by redeeming the code', async () => {
    await ownerCreatesInvite();
    await assertSucceeds(redeem(CONTACT));
  });

  test('an invite can be redeemed only once', async () => {
    await ownerCreatesInvite();
    await assertSucceeds(redeem(CONTACT));
    await assertFails(redeem(STRANGER));
  });

  test('expired invite cannot be redeemed', async () => {
    await seed(env, (f) => f.doc(`invites/${CODE}`).set({
      ownerUid: OWNER, ownerDisplayName: 'Owner', relationship: 'family', status: 'open',
      createdAt: minutesAgo(60), expiresAt: minutesAgo(1),
    }));
    await assertFails(redeem(CONTACT));
  });

  test('owner cannot add themselves', async () => {
    await ownerCreatesInvite();
    await assertFails(redeem(OWNER));
  });

  test('nobody can add an accepted contact without an invite', async () => {
    await assertFails(db(env, CONTACT).doc(`users/${OWNER}/trustedContacts/${CONTACT}`).set({
      contactUserId: CONTACT, displayName: 'Contact', relationship: 'family', status: 'accepted',
      inviteCode: 'NOSUCHCODE22', invitationCreatedAt: Timestamp.now(), acceptedAt: serverTime(),
    }));
  });

  test('owner cannot create an accepted contact on behalf of someone', async () => {
    await ownerCreatesInvite();
    await assertFails(db(env, OWNER).doc(`users/${OWNER}/trustedContacts/${CONTACT}`).set({
      contactUserId: CONTACT, displayName: 'Contact', relationship: 'family', status: 'accepted',
      inviteCode: CODE, invitationCreatedAt: Timestamp.now(), acceptedAt: serverTime(),
    }));
  });

  test('invites cannot be enumerated by other users', async () => {
    await ownerCreatesInvite();
    await assertFails(db(env, STRANGER).collection('invites').get());
    await assertSucceeds(db(env, OWNER).collection('invites').where('ownerUid', '==', OWNER).get());
  });

  test('invite expiry longer than 7 days is rejected', async () => {
    await assertFails(db(env, OWNER).doc(`invites/${CODE}`).set({
      ownerUid: OWNER, ownerDisplayName: 'Owner', relationship: 'family', status: 'open',
      createdAt: serverTime(), expiresAt: minutesFromNow(8 * 24 * 60),
    }));
  });

  test('a blocked user cannot redeem the owner invite', async () => {
    await ownerCreatesInvite();
    await assertSucceeds(db(env, OWNER).doc(`users/${OWNER}/blocks/${CONTACT}`).set({ blockedAt: serverTime() }));
    await assertFails(redeem(CONTACT));
  });

  test('blocks are private to the blocker', async () => {
    await seed(env, (f) => f.doc(`users/${OWNER}/blocks/${CONTACT}`).set({ blockedAt: minutesAgo(1) }));
    await assertFails(db(env, CONTACT).doc(`users/${OWNER}/blocks/${CONTACT}`).get());
  });

  test('server-only collections are closed to clients', async () => {
    await assertFails(db(env, OWNER).doc(`rateLimits/${OWNER}_sosCreate`).set({ hits: [] }));
    await assertFails(db(env, OWNER).doc('donorMatches/abc').get());
    await assertFails(db(env, OWNER).doc('sosRequests/abc').get());
  });

  test('either side can remove the relationship; strangers cannot', async () => {
    await ownerCreatesInvite();
    await redeem(CONTACT);
    await assertFails(db(env, STRANGER).doc(`users/${OWNER}/trustedContacts/${CONTACT}`).delete());
    await assertSucceeds(db(env, CONTACT).doc(`users/${OWNER}/trustedContacts/${CONTACT}`).delete());
  });

  test('contact can list who trusts them only with a filter on themselves', async () => {
    await ownerCreatesInvite();
    await redeem(CONTACT);
    await assertSucceeds(db(env, CONTACT).collectionGroup('trustedContacts')
      .where('contactUserId', '==', CONTACT).get());
    await assertFails(db(env, CONTACT).collectionGroup('trustedContacts').get());
  });
});

describe('directories', () => {
  beforeEach(async () => {
    await seed(env, async (f) => {
      await f.doc('medicalFacilities/verified').set({ name: 'Verified Hospital', verificationStatus: 'verified', facilityType: 'hospital' });
      await f.doc('medicalFacilities/pending').set({ name: 'Pending Clinic', verificationStatus: 'pending', facilityType: 'clinic' });
      await f.doc('emergencyServices/s1').set({ name: 'Service', phone: '000', category: 'ambulance', verificationStatus: 'verified', sortOrder: 1 });
    });
  });

  test('verified facility is publicly readable, pending is not', async () => {
    await assertSucceeds(db(env, null).doc('medicalFacilities/verified').get());
    await assertFails(db(env, STRANGER).doc('medicalFacilities/pending').get());
  });

  test('public list must filter on verified', async () => {
    await assertSucceeds(db(env, null).collection('medicalFacilities').where('verificationStatus', '==', 'verified').get());
    await assertFails(db(env, null).collection('medicalFacilities').get());
  });

  test('directories are written only by the audited backend, never by clients', async () => {
    const entry = {
      name: 'New', phone: '111', category: 'ambulance', verificationStatus: 'verified',
      sortOrder: 2, updatedAt: serverTime(),
    };
    await assertFails(db(env, STRANGER).doc('emergencyServices/s2').set(entry));
    await assertFails(adminDb(env).doc('emergencyServices/s2').set(entry));
    await assertFails(adminDb(env).doc('medicalFacilities/verified').update({ verificationStatus: 'pending' }));
  });

  test('admins read pending directory entries; the public does not', async () => {
    await assertSucceeds(adminDb(env).doc('medicalFacilities/pending').get());
    await assertFails(db(env, null).doc('medicalFacilities/pending').get());
  });
});

describe('blood donors and requests', () => {
  const donor = (overrides = {}) => ({
    ownerUid: CONTACT, bloodGroup: 'O+', area: 'Gulshan-e-Iqbal', availability: true,
    consentToContact: true, verificationStatus: 'pending', updatedAt: serverTime(), ...overrides,
  });

  test('donor can register self as pending', async () => {
    await assertSucceeds(db(env, CONTACT).doc(`bloodDonors/${CONTACT}`).set(donor()));
  });

  test('donor cannot self-verify or add phone numbers', async () => {
    await assertFails(db(env, CONTACT).doc(`bloodDonors/${CONTACT}`).set(donor({ verificationStatus: 'verified' })));
    await assertFails(db(env, CONTACT).doc(`bloodDonors/${CONTACT}`).set(donor({ phone: '0300' })));
  });

  test('donor records are never readable by other users', async () => {
    await seed(env, (f) => f.doc(`bloodDonors/${CONTACT}`).set({ ...donor(), updatedAt: minutesAgo(1) }));
    await assertFails(db(env, STRANGER).doc(`bloodDonors/${CONTACT}`).get());
    await assertFails(db(env, null).collection('bloodDonors').get());
    await assertSucceeds(adminDb(env).doc(`bloodDonors/${CONTACT}`).get());
  });

  test('blood requests start pending and are hidden until approved', async () => {
    await assertSucceeds(db(env, OWNER).doc('bloodRequests/r1').set({
      requesterUid: OWNER, bloodGroup: 'B-', area: 'Saddar', urgency: 'urgent',
      status: 'pending_verification', createdAt: serverTime(), updatedAt: serverTime(),
    }));
    await assertFails(db(env, OWNER).doc('bloodRequests/r2').set({
      requesterUid: OWNER, bloodGroup: 'B-', area: 'Saddar', urgency: 'urgent',
      status: 'approved', createdAt: serverTime(), updatedAt: serverTime(),
    }));
    await assertFails(db(env, STRANGER).doc('bloodRequests/r1').get());
  });

  test('approved requests are visible to signed-in users', async () => {
    await seed(env, (f) => f.doc('bloodRequests/r1').set({
      requesterUid: OWNER, bloodGroup: 'B-', area: 'Saddar', urgency: 'urgent',
      status: 'approved', createdAt: minutesAgo(5), updatedAt: minutesAgo(5),
    }));
    await assertSucceeds(db(env, STRANGER).doc('bloodRequests/r1').get());
    await assertFails(db(env, null).doc('bloodRequests/r1').get());
  });

  test('admins cannot moderate requests directly (audited backend only)', async () => {
    await seed(env, (f) => f.doc('bloodRequests/r9').set({
      requesterUid: OWNER, bloodGroup: 'B-', area: 'Saddar', urgency: 'urgent',
      status: 'pending_verification', createdAt: minutesAgo(5), updatedAt: minutesAgo(5),
    }));
    await assertFails(adminDb(env).doc('bloodRequests/r9').update({ status: 'approved', updatedAt: serverTime() }));
  });

  test('donor contact requests are readable only by the donor', async () => {
    await seed(env, (f) => f.doc('donorContactRequests/x').set({ donorUid: CONTACT, requesterUid: OWNER, status: 'pending' }));
    await assertSucceeds(db(env, CONTACT).doc('donorContactRequests/x').get());
    await assertFails(db(env, OWNER).doc('donorContactRequests/x').get());
    await assertFails(db(env, CONTACT).doc('donorContactRequests/x').update({ status: 'accepted' }));
  });

  test('requester cannot approve own request', async () => {
    await seed(env, (f) => f.doc('bloodRequests/r1').set({
      requesterUid: OWNER, bloodGroup: 'B-', area: 'Saddar', urgency: 'urgent',
      status: 'pending_verification', createdAt: minutesAgo(5), updatedAt: minutesAgo(5),
    }));
    await assertFails(db(env, OWNER).doc('bloodRequests/r1').update({ status: 'approved', updatedAt: serverTime() }));
    await assertSucceeds(db(env, OWNER).doc('bloodRequests/r1').update({ status: 'cancelled', updatedAt: serverTime() }));
  });
});

describe('journeys', () => {
  const journey = (overrides = {}) => ({
    ownerUid: OWNER, destinationLabel: 'Home', status: 'active',
    expectedArrivalAt: minutesFromNow(30), startedAt: serverTime(), arrivedAt: null,
    sharingContactIds: [CONTACT], lastLocation: null, escalationMode: 'remind_me_only',
    createdAt: serverTime(), updatedAt: serverTime(), ...overrides,
  });

  test('owner can start a journey', async () => {
    await assertSucceeds(db(env, OWNER).doc('journeys/j1').set(journey()));
  });

  test('journey longer than 24h is rejected', async () => {
    await assertFails(db(env, OWNER).doc('journeys/j1').set(journey({ expectedArrivalAt: minutesFromNow(25 * 60) })));
  });

  test('owner can confirm arrival; contact cannot', async () => {
    await seed(env, (f) => f.doc('journeys/j1').set({
      ...journey(), startedAt: minutesAgo(10), createdAt: minutesAgo(10), updatedAt: minutesAgo(10),
    }));
    await assertFails(db(env, CONTACT).doc('journeys/j1').update({ status: 'arrived', arrivedAt: serverTime(), updatedAt: serverTime() }));
    await assertSucceeds(db(env, OWNER).doc('journeys/j1').update({ status: 'arrived', arrivedAt: serverTime(), updatedAt: serverTime() }));
  });

  test('owner cannot set overdue status (backend only)', async () => {
    await seed(env, (f) => f.doc('journeys/j1').set({
      ...journey(), startedAt: minutesAgo(10), createdAt: minutesAgo(10), updatedAt: minutesAgo(10),
    }));
    await assertFails(db(env, OWNER).doc('journeys/j1').update({ status: 'overdue', updatedAt: serverTime() }));
  });

  test('shared contact must still be an accepted contact to read', async () => {
    await seed(env, (f) => f.doc('journeys/j1').set({
      ...journey(), startedAt: minutesAgo(10), createdAt: minutesAgo(10), updatedAt: minutesAgo(10),
    }));
    await assertFails(db(env, CONTACT).doc('journeys/j1').get());
    await seed(env, (f) => f.doc(`users/${OWNER}/trustedContacts/${CONTACT}`).set({
      contactUserId: CONTACT, displayName: 'C', relationship: 'family', status: 'accepted',
      inviteCode: 'ABCDEFGHJKLM', invitationCreatedAt: minutesAgo(5), acceptedAt: minutesAgo(4),
    }));
    await assertSucceeds(db(env, CONTACT).doc('journeys/j1').get());
    await assertFails(db(env, STRANGER).doc('journeys/j1').get());
  });
});

describe('notifications and unknown paths', () => {
  test('recipient can read own notifications and only mark them read', async () => {
    await seed(env, (f) => f.doc('notifications/n1').set({
      recipientUid: CONTACT, type: 'sos_alert', title: 't', body: 'b', createdAt: minutesAgo(1), readAt: null,
    }));
    await assertSucceeds(db(env, CONTACT).collection('notifications').where('recipientUid', '==', CONTACT).get());
    await assertFails(db(env, STRANGER).doc('notifications/n1').get());
    await assertSucceeds(db(env, CONTACT).doc('notifications/n1').update({ readAt: serverTime() }));
    await assertFails(db(env, CONTACT).doc('notifications/n1').update({ title: 'x' }));
  });

  test('clients cannot create notifications', async () => {
    await assertFails(db(env, OWNER).collection('notifications').add({ recipientUid: CONTACT, title: 'spam' }));
  });

  test('unknown collections are denied', async () => {
    await assertFails(db(env, OWNER).doc('anything/else').set({ a: 1 }));
    await assertFails(adminDb(env).doc('anything/else').get());
  });

  test('audit logs are admin-read only and never client-writable', async () => {
    await assertFails(db(env, OWNER).collection('auditLogs').get());
    await assertSucceeds(adminDb(env).collection('auditLogs').get());
    await assertFails(adminDb(env).collection('auditLogs').add({ a: 1 }));
  });
});
