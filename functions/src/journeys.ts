import type { Firestore } from 'firebase-admin/firestore';
import { FieldValue, Timestamp } from 'firebase-admin/firestore';
import type { Messenger } from './messenger.js';
import { sendWithRetry } from './messenger.js';
import { template, type TemplateKey } from './templates.js';

export const GRACE_MINUTES = 15;

async function notify(db: Firestore, messenger: Messenger, uid: string, key: TemplateKey, journeyId: string) {
  const [tokens, sec] = await Promise.all([
    db.collection(`users/${uid}/fcmTokens`).limit(10).get(),
    db.doc(`users/${uid}/private/security`).get(),
  ]);
  const text = template(key, sec.get('preferredAlertLanguage'));
  let sent = false;
  for (const t of tokens.docs) {
    const outcome = await sendWithRetry(messenger, t.get('token'), {
      data: { type: 'journey', journeyId, template: key, title: text.title, body: text.body },
      ttlSeconds: 3600, collapseKey: `journey_${journeyId}`,
    });
    if (outcome.kind === 'accepted') sent = true;
    if (outcome.kind === 'invalid_token') await t.ref.delete();
  }
  return sent;
}

/**
 * Runs on a schedule. A missed check-in is labelled "overdue": never
 * "missing", and never reported to emergency services. Contacts are told only
 * if the owner chose that escalation, and only after a grace period.
 */
export async function sweepJourneys(db: Firestore, messenger: Messenger, nowMs = Date.now()) {
  const now = Timestamp.fromMillis(nowMs);
  const result = { markedOverdue: 0, contactsNotified: 0 };

  const due = await db.collection('journeys')
    .where('status', '==', 'active').where('expectedArrivalAt', '<=', now).limit(200).get();
  for (const j of due.docs) {
    await j.ref.update({ status: 'overdue', overdueAt: FieldValue.serverTimestamp() });
    await notify(db, messenger, j.get('ownerUid'), 'journey_reminder_owner', j.id);
    result.markedOverdue++;
  }

  const graceCutoff = Timestamp.fromMillis(nowMs - GRACE_MINUTES * 60_000);
  const overdue = await db.collection('journeys')
    .where('status', '==', 'overdue').where('expectedArrivalAt', '<=', graceCutoff).limit(200).get();
  for (const j of overdue.docs) {
    if (j.get('escalationMode') !== 'notify_contacts_after_grace' || j.get('contactsNotifiedAt')) continue;
    const owner = j.get('ownerUid') as string;
    for (const contactUid of (j.get('sharingContactIds') as string[] | undefined) ?? []) {
      const trust = await db.doc(`users/${owner}/trustedContacts/${contactUid}`).get();
      if (trust.get('status') !== 'accepted') continue;
      if (await notify(db, messenger, contactUid, 'journey_reminder_contacts', j.id)) result.contactsNotified++;
    }
    await j.ref.update({ contactsNotifiedAt: FieldValue.serverTimestamp() });
  }
  return result;
}

/** Deletes closed SOS incidents (and their subcollections) after retention. */
export async function purgeExpiredIncidents(db: Firestore, nowMs = Date.now()) {
  const expired = await db.collection('sosIncidents')
    .where('expireAt', '<=', Timestamp.fromMillis(nowMs)).limit(100).get();
  let purged = 0;
  for (const doc of expired.docs) {
    if (doc.get('legalHold') === true || doc.get('status') === 'active') continue;
    await db.recursiveDelete(doc.ref);
    purged++;
  }
  return purged;
}
