import { initializeApp } from 'firebase-admin/app';
import { getAuth } from 'firebase-admin/auth';
import { getFirestore } from 'firebase-admin/firestore';
import { HttpsError, onCall, type CallableRequest } from 'firebase-functions/v2/https';
import { onDocumentCreated, onDocumentUpdated } from 'firebase-functions/v2/firestore';
import { onSchedule } from 'firebase-functions/v2/scheduler';
import { setGlobalOptions, logger } from 'firebase-functions/v2';
import { EmulatorOutboxMessenger, FcmMessenger, isEmulator, type Messenger } from './messenger.js';
import { ApiError, type CreateSosInput, createSosIncident, fanOutToRecipient, onIncidentClosed, onRecipientResponded } from './sos.js';
import { purgeExpiredIncidents, sweepJourneys } from './journeys.js';
import { deleteUserData, exportUserData } from './account.js';
import { requestDonorContact, respondDonorContact, searchDonors } from './donors.js';
import { adminAction, adminListIncidents, adminListUsers, adminOverview, adminQueue } from './admin.js';

initializeApp();
const db = getFirestore();
const auth = getAuth();

// Mumbai is the closest Cloud Functions region to Karachi. Keep Firestore in
// the same or a nearby location.
setGlobalOptions({ region: 'asia-south1', maxInstances: 10 });

const messenger: Messenger = isEmulator() ? new EmulatorOutboxMessenger(db) : new FcmMessenger();
const callableOptions = { enforceAppCheck: !isEmulator(), cors: false };

function requireAuth(req: CallableRequest): string {
  if (!req.auth) throw new HttpsError('unauthenticated', 'Sign in required');
  return req.auth.uid;
}

/** Converts domain errors to callable errors without leaking internals. */
async function handle<T>(fn: () => Promise<T>): Promise<T> {
  try {
    return await fn();
  } catch (err) {
    if (err instanceof ApiError) throw new HttpsError(err.code, err.message);
    if (err instanceof HttpsError) throw err;
    logger.error('Unhandled error', { message: (err as Error).message });
    throw new HttpsError('internal', 'Something went wrong. If this is an emergency, call emergency services directly.');
  }
}

// --- SOS -------------------------------------------------------------------

export const createSos = onCall(callableOptions, (req) =>
  handle(() => createSosIncident(db, requireAuth(req), (req.data ?? {}) as CreateSosInput)));

export const onSosRecipientCreated = onDocumentCreated(
  { document: 'sosIncidents/{incidentId}/recipients/{recipientUid}', retry: true },
  (event) => fanOutToRecipient(db, messenger, event.params.incidentId, event.params.recipientUid));

export const onSosRecipientUpdated = onDocumentUpdated(
  'sosIncidents/{incidentId}/recipients/{recipientUid}',
  (event) => onRecipientResponded(db, messenger, event.params.incidentId, event.params.recipientUid,
    event.data?.before.data() ?? {}, event.data?.after.data() ?? {}));

export const onSosIncidentUpdated = onDocumentUpdated('sosIncidents/{incidentId}',
  (event) => onIncidentClosed(db, messenger, event.params.incidentId,
    event.data?.before.data() ?? {}, event.data?.after.data() ?? {}));

// --- Journeys and retention ------------------------------------------------

export const journeySweep = onSchedule({ schedule: 'every 5 minutes', timeZone: 'Asia/Karachi' }, async () => {
  const result = await sweepJourneys(db, messenger);
  logger.info('journey sweep', result);
});

export const retentionSweep = onSchedule({ schedule: 'every day 03:00', timeZone: 'Asia/Karachi' }, async () => {
  logger.info('purged incidents', { count: await purgeExpiredIncidents(db) });
});

// --- Account ---------------------------------------------------------------

export const deleteMyAccount = onCall(callableOptions, (req) => handle(async () => {
  const uid = requireAuth(req);
  // Require a recent sign-in so a stolen session cannot delete the account.
  const authTime = req.auth?.token.auth_time ?? 0;
  if (Date.now() / 1000 - authTime > 5 * 60) {
    throw new ApiError('failed-precondition', 'Please sign in again before deleting your account.');
  }
  await deleteUserData(db, uid);
  await auth.deleteUser(uid);
  return { deleted: true };
}));

export const exportMyData = onCall(callableOptions, (req) =>
  handle(() => exportUserData(db, requireAuth(req))));

// --- Blood donors ----------------------------------------------------------

export const findDonors = onCall(callableOptions, (req) =>
  handle(() => searchDonors(db, requireAuth(req), req.data?.bloodGroup, req.data?.area)));

export const requestDonor = onCall(callableOptions, (req) =>
  handle(() => requestDonorContact(db, messenger, requireAuth(req), req.data?.matchToken, req.data?.bloodRequestId)));

export const answerDonorRequest = onCall(callableOptions, (req) =>
  handle(() => respondDonorContact(db, requireAuth(req), req.data?.requestId, req.data?.accept)));

// --- Admin -----------------------------------------------------------------

function adminCaller(req: CallableRequest) {
  const uid = requireAuth(req);
  return { uid, claims: (req.auth?.token ?? {}) as Record<string, unknown> };
}

export const admin = onCall(callableOptions, (req) =>
  handle(() => adminAction(db, auth, adminCaller(req), (req.data ?? {}) as Record<string, unknown>)));

export const adminIncidents = onCall(callableOptions, (req) =>
  handle(() => adminListIncidents(db, adminCaller(req), Number(req.data?.limit ?? 50))));

export const adminUsers = onCall(callableOptions, (req) =>
  handle(() => adminListUsers(db, adminCaller(req), Number(req.data?.limit ?? 50))));

export const adminStats = onCall(callableOptions, (req) =>
  handle(() => adminOverview(db, adminCaller(req))));

export const adminQueues = onCall(callableOptions, (req) =>
  handle(() => adminQueue(db, adminCaller(req), req.data?.queue, Number(req.data?.limit ?? 50))));
