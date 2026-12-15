import { after, before, beforeEach, describe, test } from 'node:test';
import { assertFails, assertSucceeds } from '@firebase/rules-unit-testing';
import {
  ADMIN, CONTACT, CONTACT_2, OWNER, STRANGER,
  adminDb, createEnv, db, location, minutesAgo, seed, seedActiveIncident, serverTime,
} from './helpers.js';

let env;
before(async () => { env = await createEnv(); });
after(async () => { await env.cleanup(); });
beforeEach(async () => {
  await env.clearFirestore();
  await seedActiveIncident(env);
});

describe('sosIncidents: read access', () => {
  test('owner can read own incident', async () => {
    await assertSucceeds(db(env, OWNER).doc('sosIncidents/inc-1').get());
  });

  test('accepted contact with recipient record can read active incident', async () => {
    await assertSucceeds(db(env, CONTACT).doc('sosIncidents/inc-1').get());
  });

  test('stranger cannot read incident', async () => {
    await assertFails(db(env, STRANGER).doc('sosIncidents/inc-1').get());
  });

  test('unauthenticated user cannot read incident', async () => {
    await assertFails(db(env, null).doc('sosIncidents/inc-1').get());
  });

  test('contact whose trust was revoked loses access immediately', async () => {
    await seed(env, (f) => f.doc(`users/${OWNER}/trustedContacts/${CONTACT}`).delete());
    await assertFails(db(env, CONTACT).doc('sosIncidents/inc-1').get());
  });

  test('pending (not accepted) contact cannot read incident', async () => {
    await env.clearFirestore();
    await seedActiveIncident(env, 'inc-1', { acceptedContact: false });
    await assertFails(db(env, CONTACT).doc('sosIncidents/inc-1').get());
  });

  test('recipient cannot read incident closed more than 24h ago', async () => {
    await seed(env, (f) => f.doc('sosIncidents/inc-1').update({
      status: 'resolved', resolvedAt: minutesAgo(25 * 60), lastLocation: null,
      locationAvailable: false, locationSharingActive: false,
    }));
    await assertFails(db(env, CONTACT).doc('sosIncidents/inc-1').get());
    await assertSucceeds(db(env, OWNER).doc('sosIncidents/inc-1').get());
  });

  test('recipient can read incident resolved recently', async () => {
    await seed(env, (f) => f.doc('sosIncidents/inc-1').update({
      status: 'resolved', resolvedAt: minutesAgo(10), lastLocation: null,
      locationAvailable: false, locationSharingActive: false,
    }));
    await assertSucceeds(db(env, CONTACT).doc('sosIncidents/inc-1').get());
  });

  test('owner can list own incidents only with ownerUid filter', async () => {
    await assertSucceeds(db(env, OWNER).collection('sosIncidents').where('ownerUid', '==', OWNER).get());
    await assertFails(db(env, OWNER).collection('sosIncidents').get());
  });

  test('admins cannot read incidents or locations directly (backend review only)', async () => {
    await assertFails(adminDb(env).doc('sosIncidents/inc-1').get());
    await assertFails(adminDb(env).collection('sosIncidents/inc-1/locations').get());
  });
});

describe('sosIncidents: writes', () => {
  test('clients cannot create incidents directly (backend only)', async () => {
    await assertFails(db(env, OWNER).doc('sosIncidents/inc-2').set({
      incidentId: 'inc-2', ownerUid: OWNER, incidentType: 'personal_safety', status: 'active',
      createdAt: serverTime(), updatedAt: serverTime(), resolvedAt: null,
      locationSharingActive: true, lastLocation: null, locationAvailable: false,
    }));
  });

  test('owner can resolve incident and location is cleared', async () => {
    await assertSucceeds(db(env, OWNER).doc('sosIncidents/inc-1').update({
      status: 'resolved', resolvedAt: serverTime(), updatedAt: serverTime(),
      locationSharingActive: false, lastLocation: null, locationAvailable: false,
    }));
  });

  test('owner cannot resolve while keeping location shared', async () => {
    await assertFails(db(env, OWNER).doc('sosIncidents/inc-1').update({
      status: 'resolved', resolvedAt: serverTime(), updatedAt: serverTime(),
      locationSharingActive: true,
    }));
  });

  test('recipient cannot resolve incident', async () => {
    await assertFails(db(env, CONTACT).doc('sosIncidents/inc-1').update({
      status: 'resolved', resolvedAt: serverTime(), updatedAt: serverTime(),
      locationSharingActive: false, lastLocation: null, locationAvailable: false,
    }));
  });

  test('owner cannot change ownerUid or incident type', async () => {
    await assertFails(db(env, OWNER).doc('sosIncidents/inc-1').update({ ownerUid: STRANGER }));
    await assertFails(db(env, OWNER).doc('sosIncidents/inc-1').update({ incidentType: 'medical' }));
  });

  test('owner can update location with valid data', async () => {
    await assertSucceeds(db(env, OWNER).doc('sosIncidents/inc-1').update({
      lastLocation: location(), locationAvailable: true, updatedAt: serverTime(),
    }));
  });

  test('location updates are rate limited', async () => {
    await seed(env, (f) => f.doc('sosIncidents/inc-1').update({ updatedAt: minutesAgo(0) }));
    await assertFails(db(env, OWNER).doc('sosIncidents/inc-1').update({
      lastLocation: location(), locationAvailable: true, updatedAt: serverTime(),
    }));
  });

  test('invalid coordinates are rejected', async () => {
    await assertFails(db(env, OWNER).doc('sosIncidents/inc-1').update({
      lastLocation: location({ latitude: 123 }), locationAvailable: true, updatedAt: serverTime(),
    }));
    await assertFails(db(env, OWNER).doc('sosIncidents/inc-1').update({
      lastLocation: { ...location(), extra: 'x' }, locationAvailable: true, updatedAt: serverTime(),
    }));
  });

  test('nobody can delete an incident', async () => {
    await assertFails(db(env, OWNER).doc('sosIncidents/inc-1').delete());
    await assertFails(adminDb(env).doc('sosIncidents/inc-1').delete());
  });
});

describe('recipients: delivery and acknowledgement', () => {
  const myRecord = (uid = CONTACT) => `sosIncidents/inc-1/recipients/${uid}`;

  test('recipient can mark own alert as delivered on device receipt', async () => {
    await assertSucceeds(db(env, CONTACT).doc(myRecord()).update({
      deliveryStatus: 'delivered', deliveredAt: serverTime(), lastUpdatedAt: serverTime(),
    }));
  });

  test('recipient cannot mark delivery failed or sent (backend only)', async () => {
    await assertFails(db(env, CONTACT).doc(myRecord()).update({
      deliveryStatus: 'failed', lastUpdatedAt: serverTime(),
    }));
  });

  test('recipient can mark alert as seen', async () => {
    await assertSucceeds(db(env, CONTACT).doc(myRecord()).update({
      responseStatus: 'seen', seenAt: serverTime(), lastUpdatedAt: serverTime(),
    }));
  });

  test('recipient can acknowledge (responding)', async () => {
    await assertSucceeds(db(env, CONTACT).doc(myRecord()).update({
      responseStatus: 'acknowledged', responseType: 'responding',
      acknowledgedAt: serverTime(), seenAt: serverTime(), lastUpdatedAt: serverTime(),
    }));
  });

  test('recipient can say unable to help', async () => {
    await assertSucceeds(db(env, CONTACT).doc(myRecord()).update({
      responseStatus: 'unable_to_help', responseType: 'unable_to_help',
      acknowledgedAt: serverTime(), lastUpdatedAt: serverTime(),
    }));
  });

  test('response and delivery fields cannot be changed together', async () => {
    await assertFails(db(env, CONTACT).doc(myRecord()).update({
      responseStatus: 'acknowledged', responseType: 'responding', acknowledgedAt: serverTime(),
      lastUpdatedAt: serverTime(), deliveryStatus: 'delivered',
    }));
  });

  test('mismatched response status and type is rejected', async () => {
    await assertFails(db(env, CONTACT).doc(myRecord()).update({
      responseStatus: 'acknowledged', responseType: 'unable_to_help',
      acknowledgedAt: serverTime(), lastUpdatedAt: serverTime(),
    }));
  });

  test('recipient cannot modify another recipient record', async () => {
    await assertFails(db(env, CONTACT).doc(myRecord(CONTACT_2)).update({
      responseStatus: 'acknowledged', responseType: 'responding',
      acknowledgedAt: serverTime(), lastUpdatedAt: serverTime(),
    }));
  });

  test('owner cannot forge an acknowledgement', async () => {
    await assertFails(db(env, OWNER).doc(myRecord()).update({
      responseStatus: 'acknowledged', responseType: 'responding',
      acknowledgedAt: serverTime(), lastUpdatedAt: serverTime(),
    }));
  });

  test('client-supplied timestamps are rejected', async () => {
    await assertFails(db(env, CONTACT).doc(myRecord()).update({
      responseStatus: 'acknowledged', responseType: 'responding',
      acknowledgedAt: minutesAgo(30), lastUpdatedAt: serverTime(),
    }));
  });

  test('recipient cannot acknowledge after incident is resolved', async () => {
    await seed(env, (f) => f.doc('sosIncidents/inc-1').update({
      status: 'resolved', resolvedAt: minutesAgo(1), lastLocation: null,
      locationAvailable: false, locationSharingActive: false,
    }));
    await assertFails(db(env, CONTACT).doc(myRecord()).update({
      responseStatus: 'acknowledged', responseType: 'responding',
      acknowledgedAt: serverTime(), lastUpdatedAt: serverTime(),
    }));
  });

  test('recipients can see who else acknowledged', async () => {
    await assertSucceeds(db(env, CONTACT).collection('sosIncidents/inc-1/recipients').get());
  });

  test('stranger cannot read recipient list', async () => {
    await assertFails(db(env, STRANGER).collection('sosIncidents/inc-1/recipients').get());
  });

  test('clients cannot create recipient records', async () => {
    await assertFails(db(env, STRANGER).doc(myRecord(STRANGER)).set({
      recipientUid: STRANGER, deliveryStatus: 'queued', responseStatus: 'pending',
    }));
  });

  test('collection-group query for my alerts works only when filtered to me', async () => {
    await assertSucceeds(db(env, CONTACT).collectionGroup('recipients').where('recipientUid', '==', CONTACT).get());
    await assertFails(db(env, CONTACT).collectionGroup('recipients').get());
  });
});

describe('events: append only, no forged actors', () => {
  const events = 'sosIncidents/inc-1/events';

  test('recipient can log an event as themselves', async () => {
    await assertSucceeds(db(env, CONTACT).collection(events).add({
      eventType: 'incident_viewed', actorUid: CONTACT, createdAt: serverTime(), metadata: {},
    }));
  });

  test('recipient cannot log an event as someone else', async () => {
    await assertFails(db(env, CONTACT).collection(events).add({
      eventType: 'resolved_by_owner', actorUid: OWNER, createdAt: serverTime(), metadata: {},
    }));
  });

  test('stranger cannot log events', async () => {
    await assertFails(db(env, STRANGER).collection(events).add({
      eventType: 'incident_viewed', actorUid: STRANGER, createdAt: serverTime(), metadata: {},
    }));
  });

  test('unknown event types are rejected', async () => {
    await assertFails(db(env, OWNER).collection(events).add({
      eventType: 'sos_created', actorUid: OWNER, createdAt: serverTime(), metadata: {},
    }));
  });

  test('events cannot be edited or deleted', async () => {
    await seed(env, (f) => f.doc(`${events}/e1`).set({
      eventType: 'incident_viewed', actorUid: CONTACT, createdAt: minutesAgo(1), metadata: {},
    }));
    await assertFails(db(env, CONTACT).doc(`${events}/e1`).update({ eventType: 'responding' }));
    await assertFails(db(env, CONTACT).doc(`${events}/e1`).delete());
  });
});

describe('location trail', () => {
  const locations = 'sosIncidents/inc-1/locations';
  const point = () => ({
    ...location(), receivedAt: serverTime(), expireAt: new Date(Date.now() + 30 * 86_400_000),
  });

  test('owner can append a location while active', async () => {
    await assertSucceeds(db(env, OWNER).collection(locations).add(point()));
  });

  test('recipient cannot write locations', async () => {
    await assertFails(db(env, CONTACT).collection(locations).add(point()));
  });

  test('recipient can read trail while active, stranger cannot', async () => {
    await assertSucceeds(db(env, CONTACT).collection(locations).get());
    await assertFails(db(env, STRANGER).collection(locations).get());
  });

  test('retention longer than 31 days is rejected', async () => {
    await assertFails(db(env, OWNER).collection(locations).add({
      ...point(), expireAt: new Date(Date.now() + 60 * 86_400_000),
    }));
  });

  test('no location writes after resolution', async () => {
    await seed(env, (f) => f.doc('sosIncidents/inc-1').update({
      status: 'resolved', resolvedAt: minutesAgo(1), lastLocation: null,
      locationAvailable: false, locationSharingActive: false,
    }));
    await assertFails(db(env, OWNER).collection(locations).add(point()));
    await assertFails(db(env, CONTACT).collection(locations).get());
  });
});

describe('admin claims', () => {
  test('a user cannot become admin by writing adminRoles', async () => {
    await assertFails(db(env, STRANGER).doc(`adminRoles/${STRANGER}`).set({
      role: 'admin', permissions: ['manage_directory'], active: true,
    }));
  });

  test('an adminRoles document does not grant admin access', async () => {
    await seed(env, (f) => f.doc(`adminRoles/${STRANGER}`).set({ role: 'admin', active: true }));
    await assertFails(db(env, STRANGER).doc('sosIncidents/inc-1').get());
  });

  test('admin claim grants directory reads but not incident data', async () => {
    await seed(env, (f) => f.doc('medicalFacilities/p').set({ name: 'P', verificationStatus: 'pending' }));
    await assertSucceeds(adminDb(env).doc('medicalFacilities/p').get());
    await assertFails(db(env, ADMIN).doc('medicalFacilities/p').get());
    await assertFails(adminDb(env).doc('sosIncidents/inc-1').get());
  });
});
