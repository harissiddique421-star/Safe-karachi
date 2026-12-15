import type { Firestore } from 'firebase-admin/firestore';
import { FieldValue, Timestamp } from 'firebase-admin/firestore';
import { consumeRateLimit } from './rateLimit.js';
import { type Messenger, type PushMessage, sendWithRetry } from './messenger.js';
import { template, type TemplateKey } from './templates.js';
import { audit } from './audit.js';

export const INCIDENT_TYPES = ['personal_safety', 'medical', 'accident', 'fire', 'other'] as const;
export type IncidentType = (typeof INCIDENT_TYPES)[number];

export class ApiError extends Error {
  constructor(readonly code: 'invalid-argument' | 'unauthenticated' | 'permission-denied'
    | 'resource-exhausted' | 'not-found' | 'failed-precondition', message: string) {
    super(message);
  }
}

export interface CreateSosInput {
  clientRequestId: unknown;
  type: unknown;
  location?: unknown;
  locationUnavailableReason?: unknown;
}

export interface CreateSosResult {
  incidentId: string;
  recipientsQueued: number;
  duplicate: boolean;
}

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const MAX_RECIPIENTS = 25;

function parseLocation(raw: unknown, nowMs: number) {
  if (raw == null) return null;
  if (typeof raw !== 'object') throw new ApiError('invalid-argument', 'location must be an object');
  const r = raw as Record<string, unknown>;
  const { latitude, longitude, accuracyMeters, capturedAtMillis } = r;
  if (typeof latitude !== 'number' || latitude < -90 || latitude > 90
    || typeof longitude !== 'number' || longitude < -180 || longitude > 180
    || typeof accuracyMeters !== 'number' || accuracyMeters < 0 || accuracyMeters > 100000
    || typeof capturedAtMillis !== 'number') {
    throw new ApiError('invalid-argument', 'invalid location');
  }
  if (capturedAtMillis > nowMs + 2 * 60_000 || capturedAtMillis < nowMs - 24 * 3600_000) {
    throw new ApiError('invalid-argument', 'location timestamp out of range');
  }
  return { latitude, longitude, accuracyMeters, capturedAt: Timestamp.fromMillis(capturedAtMillis) };
}

/**
 * Creates an SOS incident for `uid`. Idempotent per clientRequestId. If the
 * user already has an active incident, that one is returned instead of
 * creating a duplicate. Recipient records are created for accepted trusted
 * contacts only; FCM fan-out happens in the recipient trigger.
 */
export async function createSosIncident(
  db: Firestore, uid: string, input: CreateSosInput, nowMs = Date.now(),
): Promise<CreateSosResult> {
  const { clientRequestId, type } = input;
  if (typeof clientRequestId !== 'string' || !UUID_RE.test(clientRequestId)) {
    throw new ApiError('invalid-argument', 'clientRequestId must be a UUID');
  }
  if (typeof type !== 'string' || !(INCIDENT_TYPES as readonly string[]).includes(type)) {
    throw new ApiError('invalid-argument', 'unknown incident type');
  }
  const location = parseLocation(input.location, nowMs);
  const unavailableReason = typeof input.locationUnavailableReason === 'string'
    ? input.locationUnavailableReason.slice(0, 40) : null;

  const userSnap = await db.doc(`users/${uid}`).get();
  if (!userSnap.exists) throw new ApiError('failed-precondition', 'profile missing');
  if (userSnap.get('accountStatus') !== 'active') throw new ApiError('permission-denied', 'account not active');

  const requestRef = db.doc(`sosRequests/${uid}_${clientRequestId}`);
  const existingRequest = await requestRef.get();
  if (existingRequest.exists) {
    return { incidentId: existingRequest.get('incidentId'), recipientsQueued: existingRequest.get('recipientsQueued'), duplicate: true };
  }

  const active = await db.collection('sosIncidents')
    .where('ownerUid', '==', uid).where('status', '==', 'active').limit(1).get();
  if (!active.empty) {
    const doc = active.docs[0];
    const count = (await doc.ref.collection('recipients').count().get()).data().count;
    await requestRef.set({ incidentId: doc.id, recipientsQueued: count, createdAt: FieldValue.serverTimestamp() });
    return { incidentId: doc.id, recipientsQueued: count, duplicate: true };
  }

  // Rate limit only new incidents; retries and duplicates above are free.
  if (!(await consumeRateLimit(db, uid, 'sosCreate', nowMs))) {
    throw new ApiError('resource-exhausted', 'Too many alerts in a short time. Call emergency services directly.');
  }

  const contacts = await db.collection(`users/${uid}/trustedContacts`)
    .where('status', '==', 'accepted').limit(MAX_RECIPIENTS).get();

  const incidentRef = db.collection('sosIncidents').doc();
  const now = Timestamp.fromMillis(nowMs);
  const batch = db.batch();
  batch.set(incidentRef, {
    incidentId: incidentRef.id,
    ownerUid: uid,
    ownerDisplayName: userSnap.get('displayName') ?? '',
    incidentType: type,
    status: 'active',
    // Set to true once closing side effects (notify recipients, retention) ran.
    closeProcessed: false,
    createdAt: FieldValue.serverTimestamp(),
    // updatedAt is backdated so the owner's first location update is not rate limited.
    updatedAt: Timestamp.fromMillis(nowMs - 10_000),
    resolvedAt: null,
    locationSharingActive: true,
    lastLocation: location,
    locationAvailable: location != null,
    locationUnavailableReason: location ? null : unavailableReason,
    clientRequestId,
  });
  for (const c of contacts.docs) {
    batch.set(incidentRef.collection('recipients').doc(c.id), {
      recipientUid: c.id,
      displayName: c.get('displayName') ?? '',
      deliveryStatus: 'queued',
      responseStatus: 'pending',
      queuedAt: now,
      sentAt: null,
      deliveredAt: null,
      seenAt: null,
      acknowledgedAt: null,
      responseType: null,
      lastUpdatedAt: now,
      deliveryAttempts: 0,
    });
  }
  batch.set(incidentRef.collection('events').doc(), {
    eventType: 'sos_created', actorUid: uid, createdAt: FieldValue.serverTimestamp(),
    metadata: { recipients: contacts.size, locationAvailable: location != null },
  });
  batch.set(requestRef, {
    incidentId: incidentRef.id, recipientsQueued: contacts.size, createdAt: FieldValue.serverTimestamp(),
    expireAt: Timestamp.fromMillis(nowMs + 7 * 86400_000),
  });
  await batch.commit();
  return { incidentId: incidentRef.id, recipientsQueued: contacts.size, duplicate: false };
}

async function tokensFor(db: Firestore, uid: string) {
  const snap = await db.collection(`users/${uid}/fcmTokens`).limit(10).get();
  return snap.docs.map((d) => ({ ref: d.ref, token: d.get('token') as string }));
}

async function languageFor(db: Firestore, uid: string): Promise<string | undefined> {
  const sec = await db.doc(`users/${uid}/private/security`).get();
  return (sec.get('preferredAlertLanguage') as string | undefined)
    ?? ((await db.doc(`users/${uid}`).get()).get('preferredLanguage') as string | undefined);
}

async function sendToUser(
  db: Firestore, messenger: Messenger, uid: string, key: TemplateKey, data: Record<string, string>,
  { ttlSeconds = 3600, collapseKey }: { ttlSeconds?: number; collapseKey?: string } = {},
): Promise<'sent' | 'failed' | 'no_tokens'> {
  const tokens = await tokensFor(db, uid);
  if (tokens.length === 0) return 'no_tokens';
  const text = template(key, await languageFor(db, uid));
  const message: PushMessage = { data: { ...data, title: text.title, body: text.body, template: key }, ttlSeconds, collapseKey };
  let anyAccepted = false;
  for (const t of tokens) {
    const outcome = await sendWithRetry(messenger, t.token, message);
    if (outcome.kind === 'accepted') anyAccepted = true;
    if (outcome.kind === 'invalid_token') await t.ref.delete();   // expired token cleanup
  }
  return anyAccepted ? 'sent' : 'failed';
}

/**
 * Sends the alert to one recipient. Called by the recipient-created trigger.
 * Marks `sent` only when FCM accepted the request; that is not delivery.
 * Idempotent: does nothing unless the record is still queued.
 */
export async function fanOutToRecipient(
  db: Firestore, messenger: Messenger, incidentId: string, recipientUid: string,
): Promise<void> {
  const incidentRef = db.doc(`sosIncidents/${incidentId}`);
  const recipientRef = incidentRef.collection('recipients').doc(recipientUid);

  const claimed = await db.runTransaction(async (tx) => {
    const r = await tx.get(recipientRef);
    if (!r.exists || r.get('deliveryStatus') !== 'queued') return false;
    tx.update(recipientRef, { deliveryAttempts: FieldValue.increment(1), lastUpdatedAt: FieldValue.serverTimestamp() });
    return true;
  });
  if (!claimed) return;

  const incident = await incidentRef.get();
  if (incident.get('status') !== 'active') {
    await recipientRef.update({ deliveryStatus: 'expired', lastUpdatedAt: FieldValue.serverTimestamp() });
    return;
  }
  // The recipient must still be an accepted contact at send time.
  const trust = await db.doc(`users/${incident.get('ownerUid')}/trustedContacts/${recipientUid}`).get();
  if (!trust.exists || trust.get('status') !== 'accepted') {
    await recipientRef.update({ deliveryStatus: 'failed', failureReason: 'not_a_contact', lastUpdatedAt: FieldValue.serverTimestamp() });
    return;
  }

  const key: TemplateKey = incident.get('incidentType') === 'medical' ? 'medical_alert' : 'sos_alert';
  const result = await sendToUser(db, messenger, recipientUid, key,
    { type: 'sos_alert', incidentId }, { ttlSeconds: 6 * 3600, collapseKey: `sos_${incidentId}` });

  await recipientRef.update(result === 'sent'
    ? { deliveryStatus: 'sent', sentAt: FieldValue.serverTimestamp(), lastUpdatedAt: FieldValue.serverTimestamp() }
    : { deliveryStatus: 'failed', failureReason: result, lastUpdatedAt: FieldValue.serverTimestamp() });
  if (result === 'sent') {
    await db.collection('notifications').add({
      recipientUid, incidentId, type: 'sos_alert',
      title: template(key, 'en').title, body: template(key, 'en').body,
      createdAt: FieldValue.serverTimestamp(), readAt: null,
      expireAt: Timestamp.fromMillis(Date.now() + 90 * 86400_000),
    });
  }
}

/** A recipient responded: tell the owner and the other recipients. */
export async function onRecipientResponded(
  db: Firestore, messenger: Messenger, incidentId: string, recipientUid: string,
  before: Record<string, unknown>, after: Record<string, unknown>,
): Promise<void> {
  const changed = before.responseStatus !== after.responseStatus
    && (after.responseStatus === 'acknowledged' || after.responseStatus === 'unable_to_help');
  if (!changed) return;
  const incident = await db.doc(`sosIncidents/${incidentId}`).get();
  if (incident.get('status') !== 'active') return;

  await db.collection(`sosIncidents/${incidentId}/events`).add({
    eventType: after.responseStatus === 'acknowledged' ? 'recipient_responding' : 'recipient_unable_to_help',
    actorUid: recipientUid, createdAt: FieldValue.serverTimestamp(), metadata: { source: 'backend' },
  });

  const others = await db.collection(`sosIncidents/${incidentId}/recipients`).get();
  const targets = [incident.get('ownerUid') as string, ...others.docs.map((d) => d.id).filter((id) => id !== recipientUid)];
  for (const uid of targets) {
    await sendToUser(db, messenger, uid, 'contact_responding',
      { type: 'sos_update', incidentId }, { collapseKey: `sos_update_${incidentId}` });
  }
}

/** The owner resolved or cancelled: notify recipients and expire pending deliveries. */
export async function onIncidentClosed(
  db: Firestore, messenger: Messenger, incidentId: string,
  before: Record<string, unknown>, after: Record<string, unknown>,
): Promise<void> {
  if (before.status !== 'active' || (after.status !== 'resolved' && after.status !== 'cancelled')) return;
  // Claim once, so a trigger, an app call and the daily sweep never double-notify.
  const incidentDoc = db.doc(`sosIncidents/${incidentId}`);
  const claimed = await db.runTransaction(async (tx) => {
    const snap = await tx.get(incidentDoc);
    if (!snap.exists || snap.get('closeProcessed') === true) return false;
    tx.update(incidentDoc, { closeProcessed: true });
    return true;
  });
  if (!claimed) return;
  const recipients = await db.collection(`sosIncidents/${incidentId}/recipients`).get();
  const batch = db.batch();
  for (const r of recipients.docs) {
    if (r.get('deliveryStatus') === 'queued') {
      batch.update(r.ref, { deliveryStatus: 'expired', lastUpdatedAt: FieldValue.serverTimestamp() });
    }
  }
  batch.set(db.collection(`sosIncidents/${incidentId}/events`).doc(), {
    eventType: after.status === 'resolved' ? 'incident_resolved' : 'incident_cancelled',
    actorUid: after.ownerUid, createdAt: FieldValue.serverTimestamp(), metadata: { source: 'backend' },
  });
  // Retention: closed incidents are kept for 90 days, then removed by TTL.
  batch.update(db.doc(`sosIncidents/${incidentId}`), {
    expireAt: Timestamp.fromMillis(Date.now() + 90 * 86400_000),
  });
  await batch.commit();

  const key: TemplateKey = after.status === 'resolved' ? 'resolved' : 'cancelled';
  for (const r of recipients.docs) {
    if (r.get('deliveryStatus') === 'failed') continue;
    await sendToUser(db, messenger, r.id, key, { type: 'sos_closed', incidentId }, { collapseKey: `sos_${incidentId}` });
  }
  await audit(db, { action: `sos.${after.status}`, actorUid: String(after.ownerUid), targetPath: `sosIncidents/${incidentId}` });
}

// --- Entry points for hosts without Firestore triggers (for example Vercel) ---

/** Sends every still-queued recipient of an incident. Safe to call repeatedly. */
export async function fanOutQueued(db: Firestore, messenger: Messenger, incidentId: string): Promise<number> {
  const queued = await db.collection(`sosIncidents/${incidentId}/recipients`).where('deliveryStatus', '==', 'queued').get();
  await Promise.all(queued.docs.map((r) => fanOutToRecipient(db, messenger, incidentId, r.id)));
  return queued.size;
}

/**
 * Called by a recipient right after they respond. Only the recipient can
 * trigger it, and each response is announced once.
 */
export async function notifyResponse(db: Firestore, messenger: Messenger, uid: string, incidentId: unknown): Promise<{ notified: boolean }> {
  if (typeof incidentId !== 'string' || incidentId.length > 128) throw new ApiError('invalid-argument', 'invalid incident');
  const ref = db.doc(`sosIncidents/${incidentId}/recipients/${uid}`);
  const claim = await db.runTransaction(async (tx) => {
    const r = await tx.get(ref);
    if (!r.exists) return null;
    const status = r.get('responseStatus');
    const previous = r.get('responseNotifiedStatus') ?? 'pending';
    if (status === previous) return null;
    tx.update(ref, { responseNotifiedStatus: status });
    return { before: { responseStatus: previous }, after: r.data() ?? {} };
  });
  if (!claim) return { notified: false };
  await onRecipientResponded(db, messenger, incidentId, uid, claim.before, claim.after);
  return { notified: true };
}

/** Called by the owner right after closing an incident. */
export async function notifyClosed(db: Firestore, messenger: Messenger, uid: string, incidentId: unknown): Promise<{ processed: boolean }> {
  if (typeof incidentId !== 'string' || incidentId.length > 128) throw new ApiError('invalid-argument', 'invalid incident');
  const snap = await db.doc(`sosIncidents/${incidentId}`).get();
  if (!snap.exists || snap.get('ownerUid') !== uid) throw new ApiError('not-found', 'incident not found');
  if (snap.get('status') === 'active' || snap.get('closeProcessed') === true) return { processed: false };
  await onIncidentClosed(db, messenger, incidentId, { status: 'active' }, snap.data() ?? {});
  return { processed: true };
}

/** Safety net for the scheduled job: finishes closings and sends any SOS left queued. */
export async function sweepIncidents(db: Firestore, messenger: Messenger, nowMs = Date.now()) {
  const result = { closed: 0, resent: 0 };
  for (const status of ['resolved', 'cancelled']) {
    const closed = await db.collection('sosIncidents').where('closeProcessed', '==', false).where('status', '==', status).limit(100).get();
    for (const d of closed.docs) {
      await onIncidentClosed(db, messenger, d.id, { status: 'active' }, d.data());
      result.closed++;
    }
  }
  const active = await db.collection('sosIncidents').where('status', '==', 'active')
    .where('createdAt', '>=', Timestamp.fromMillis(nowMs - 6 * 3600_000)).limit(100).get();
  for (const d of active.docs) result.resent += await fanOutQueued(db, messenger, d.id);
  return result;
}
