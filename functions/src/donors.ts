import { randomBytes } from 'node:crypto';
import type { Firestore } from 'firebase-admin/firestore';
import { FieldValue, Timestamp } from 'firebase-admin/firestore';
import { consumeRateLimit } from './rateLimit.js';
import { ApiError } from './sos.js';
import type { Messenger } from './messenger.js';
import { sendWithRetry } from './messenger.js';
import { template } from './templates.js';

const BLOOD_GROUPS = ['A+', 'A-', 'B+', 'B-', 'AB+', 'AB-', 'O+', 'O-'];
const MATCH_TTL_MS = 24 * 3600_000;

/**
 * Returns anonymous matches: blood group, approximate area and a short-lived
 * token. Never names, phone numbers, addresses or locations. Only verified,
 * available donors who consented to be contacted are included.
 */
export async function searchDonors(db: Firestore, uid: string, bloodGroup: unknown, area: unknown) {
  if (typeof bloodGroup !== 'string' || !BLOOD_GROUPS.includes(bloodGroup)) throw new ApiError('invalid-argument', 'invalid blood group');
  if (typeof area !== 'string' || area.length === 0 || area.length > 80) throw new ApiError('invalid-argument', 'invalid area');
  if (!(await consumeRateLimit(db, uid, 'donorSearch'))) throw new ApiError('resource-exhausted', 'Too many searches. Try again later.');

  const snap = await db.collection('bloodDonors')
    .where('bloodGroup', '==', bloodGroup).where('area', '==', area)
    .where('availability', '==', true).where('consentToContact', '==', true)
    .where('verificationStatus', '==', 'verified').limit(20).get();

  const batch = db.batch();
  const matches = [];
  for (const d of snap.docs) {
    if (d.id === uid) continue;
    const token = randomBytes(16).toString('hex');
    batch.set(db.doc(`donorMatches/${token}`), {
      donorUid: d.id, searcherUid: uid, createdAt: FieldValue.serverTimestamp(),
      expireAt: Timestamp.fromMillis(Date.now() + MATCH_TTL_MS),
    });
    matches.push({ matchToken: token, bloodGroup, area, verified: true });
  }
  await batch.commit();
  return { matches };
}

/** Asks a matched donor for consent to share the requester's contact details with them. */
export async function requestDonorContact(
  db: Firestore, messenger: Messenger, uid: string, matchToken: unknown, bloodRequestId: unknown,
) {
  if (typeof matchToken !== 'string' || !/^[0-9a-f]{32}$/.test(matchToken)) throw new ApiError('invalid-argument', 'invalid token');
  if (typeof bloodRequestId !== 'string' || bloodRequestId.length > 128) throw new ApiError('invalid-argument', 'invalid request');
  const match = await db.doc(`donorMatches/${matchToken}`).get();
  if (!match.exists || match.get('searcherUid') !== uid
    || (match.get('expireAt') as Timestamp).toMillis() < Date.now()) {
    throw new ApiError('not-found', 'This match has expired. Search again.');
  }
  const request = await db.doc(`bloodRequests/${bloodRequestId}`).get();
  if (!request.exists || request.get('requesterUid') !== uid || request.get('status') !== 'approved') {
    throw new ApiError('failed-precondition', 'Only your own approved blood requests can be used.');
  }
  if (!(await consumeRateLimit(db, uid, 'donorContact'))) throw new ApiError('resource-exhausted', 'Daily contact request limit reached.');

  const donorUid = match.get('donorUid') as string;
  const ref = db.doc(`donorContactRequests/${bloodRequestId}_${donorUid}`);
  const created = await db.runTransaction(async (tx) => {
    if ((await tx.get(ref)).exists) return false;
    tx.set(ref, {
      donorUid, requesterUid: uid, bloodRequestId,
      bloodGroup: request.get('bloodGroup'), area: request.get('area'), urgency: request.get('urgency'),
      facilityName: request.get('facilityName') ?? null,
      status: 'pending', createdAt: FieldValue.serverTimestamp(),
      expireAt: Timestamp.fromMillis(Date.now() + 7 * 86400_000),
    });
    return true;
  });
  if (created) {
    const tokens = await db.collection(`users/${donorUid}/fcmTokens`).limit(10).get();
    const text = template('donor_contact_request', undefined);
    for (const t of tokens.docs) {
      const o = await sendWithRetry(messenger, t.get('token'), {
        data: { type: 'donor_request', requestId: ref.id, title: text.title, body: text.body }, ttlSeconds: 86400,
      });
      if (o.kind === 'invalid_token') await t.ref.delete();
    }
  }
  return { status: 'requested' };
}

/** Donor accepts or declines. On accept, the donor (only) sees the requester's contact. */
export async function respondDonorContact(db: Firestore, uid: string, requestId: unknown, accept: unknown) {
  if (typeof requestId !== 'string' || typeof accept !== 'boolean') throw new ApiError('invalid-argument', 'invalid input');
  const ref = db.doc(`donorContactRequests/${requestId}`);
  const snap = await ref.get();
  if (!snap.exists || snap.get('donorUid') !== uid) throw new ApiError('not-found', 'Request not found');
  if (snap.get('status') !== 'pending') throw new ApiError('failed-precondition', 'Already answered');
  if (!accept) {
    await ref.update({ status: 'declined', respondedAt: FieldValue.serverTimestamp() });
    return { status: 'declined' };
  }
  const requester = await db.doc(`users/${snap.get('requesterUid')}`).get();
  await ref.update({
    status: 'accepted', respondedAt: FieldValue.serverTimestamp(),
    requesterContact: { displayName: requester.get('displayName') ?? null, phoneNumber: requester.get('phoneNumber') ?? null },
  });
  await db.collection('notifications').add({
    recipientUid: snap.get('requesterUid'), type: 'donor_accepted',
    title: 'A donor responded', body: 'A matched donor agreed to contact you. Please confirm suitability with the hospital.',
    createdAt: FieldValue.serverTimestamp(), readAt: null,
    expireAt: Timestamp.fromMillis(Date.now() + 30 * 86400_000),
  });
  return { status: 'accepted' };
}
