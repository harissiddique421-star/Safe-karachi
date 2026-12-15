import type { DocumentData, Firestore, Query } from 'firebase-admin/firestore';
import { consumeRateLimit } from './rateLimit.js';
import { ApiError } from './sos.js';
import { audit } from './audit.js';

async function deleteQuery(db: Firestore, q: Query) {
  const snap = await q.get();
  for (const d of snap.docs) await db.recursiveDelete(d.ref);
  return snap.size;
}

/**
 * Removes a user's data. Exceptions (documented in docs/data-retention.md):
 *  - SOS incidents with legalHold == true are kept, owned by the deleted uid,
 *    until the hold is lifted.
 *  - Recipient records in other people's incidents are kept but renamed, so
 *    the other person's incident history stays intact.
 *  - Audit log entries are kept for their retention period (uid only).
 */
export async function deleteUserData(db: Firestore, uid: string) {
  const counts: Record<string, number> = {};
  counts.trustedByOthers = await deleteQuery(db, db.collectionGroup('trustedContacts').where('contactUserId', '==', uid));
  counts.invites = await deleteQuery(db, db.collection('invites').where('ownerUid', '==', uid));
  counts.journeys = await deleteQuery(db, db.collection('journeys').where('ownerUid', '==', uid));
  counts.bloodRequests = await deleteQuery(db, db.collection('bloodRequests').where('requesterUid', '==', uid));
  counts.contactRequestsAsDonor = await deleteQuery(db, db.collection('donorContactRequests').where('donorUid', '==', uid));
  counts.contactRequestsAsRequester = await deleteQuery(db, db.collection('donorContactRequests').where('requesterUid', '==', uid));
  counts.donorMatches = await deleteQuery(db, db.collection('donorMatches').where('donorUid', '==', uid));
  counts.notifications = await deleteQuery(db, db.collection('notifications').where('recipientUid', '==', uid));

  const incidents = await db.collection('sosIncidents').where('ownerUid', '==', uid).get();
  counts.incidents = 0;
  for (const inc of incidents.docs) {
    if (inc.get('legalHold') === true) {
      await inc.ref.update({ ownerDisplayName: 'Deleted user', lastLocation: null, locationSharingActive: false, status: inc.get('status') === 'active' ? 'resolved' : inc.get('status') });
      continue;
    }
    await db.recursiveDelete(inc.ref);
    counts.incidents++;
  }

  const asRecipient = await db.collectionGroup('recipients').where('recipientUid', '==', uid).get();
  for (const r of asRecipient.docs) await r.ref.update({ displayName: 'Deleted user' });

  const donor = db.doc(`bloodDonors/${uid}`);
  await donor.delete();
  await db.recursiveDelete(db.doc(`users/${uid}`));
  await audit(db, { action: 'account.deleted', actorUid: uid, details: { incidentsDeleted: counts.incidents } });
  return counts;
}

function plain(data: DocumentData | undefined) {
  if (!data) return null;
  return JSON.parse(JSON.stringify(data, (_k, v) =>
    v && typeof v === 'object' && typeof v.toDate === 'function' ? v.toDate().toISOString() : v));
}

/** Everything the user can already see about themselves, as one JSON object. */
export async function exportUserData(db: Firestore, uid: string) {
  if (!(await consumeRateLimit(db, uid, 'dataExport'))) {
    throw new ApiError('resource-exhausted', 'You can request up to 3 exports per day.');
  }
  const [profile, security, contacts, protecting, incidents, journeys, donor, requests] = await Promise.all([
    db.doc(`users/${uid}`).get(),
    db.doc(`users/${uid}/private/security`).get(),
    db.collection(`users/${uid}/trustedContacts`).get(),
    db.collectionGroup('trustedContacts').where('contactUserId', '==', uid).get(),
    db.collection('sosIncidents').where('ownerUid', '==', uid).get(),
    db.collection('journeys').where('ownerUid', '==', uid).get(),
    db.doc(`bloodDonors/${uid}`).get(),
    db.collection('bloodRequests').where('requesterUid', '==', uid).get(),
  ]);
  const incidentData = [];
  for (const i of incidents.docs) {
    const locations = await i.ref.collection('locations').get();
    const events = await i.ref.collection('events').get();
    incidentData.push({ ...plain(i.data()), locations: locations.docs.map((d) => plain(d.data())), events: events.docs.map((d) => plain(d.data())) });
  }
  await audit(db, { action: 'account.exported', actorUid: uid });
  return {
    exportedAt: new Date().toISOString(),
    profile: plain(profile.data()),
    securitySettings: plain(security.data()),
    myTrustedContacts: contacts.docs.map((d) => ({ contactUid: d.id, ...plain(d.data()) })),
    peopleWhoTrustMe: protecting.docs.map((d) => ({ ownerUid: d.ref.parent.parent?.id, relationship: d.get('relationship') })),
    sosIncidents: incidentData,
    journeys: journeys.docs.map((d) => plain(d.data())),
    donorProfile: plain(donor.data()),
    bloodRequests: requests.docs.map((d) => plain(d.data())),
  };
}
