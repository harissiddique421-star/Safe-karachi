/**
 * Host-neutral HTTP layer that speaks the Firebase callable protocol, so the
 * Android and web Firebase SDKs can call it with getHttpsCallableFromUrl /
 * httpsCallableFromURL. Used by the free Vercel deployment (../api). The
 * Firebase Cloud Functions entry point (index.ts) stays available for Blaze.
 *
 * Request:  POST {"data": ...}, Authorization: Bearer <Firebase ID token>,
 *           X-Firebase-AppCheck: <App Check token>
 * Response: {"result": ...} or {"error": {"status": "PERMISSION_DENIED", "message": "..."}}
 */
import type { Auth } from 'firebase-admin/auth';
import type { Firestore } from 'firebase-admin/firestore';
import type { Messenger } from './messenger.js';
import { ApiError, type CreateSosInput, createSosIncident, fanOutQueued, notifyClosed, notifyResponse, sweepIncidents } from './sos.js';
import { purgeExpiredIncidents, sweepJourneys } from './journeys.js';
import { deleteUserData, exportUserData } from './account.js';
import { requestDonorContact, respondDonorContact, searchDonors } from './donors.js';
import { adminAction, adminListIncidents, adminListUsers, adminOverview, adminQueue } from './admin.js';

export interface Deps {
  db: Firestore;
  auth: Auth;
  messenger: Messenger;
  /** Returns true if the App Check token is valid. */
  verifyAppCheck: (token: string) => Promise<boolean>;
  appCheckRequired: boolean;
  /** Shared secret for scheduled jobs. Empty disables the cron endpoints. */
  cronSecret: string;
  log: (message: string, details?: Record<string, unknown>) => void;
}

export interface HttpRequest { method: string; headers: Record<string, string | string[] | undefined>; body: unknown }
export interface HttpResponse { status: number; body: unknown }

interface Caller { uid: string; claims: Record<string, unknown>; authTime: number }
type Handler = (d: Deps, c: Caller, data: Record<string, unknown>) => Promise<unknown>;

const STATUS: Record<string, [string, number]> = {
  'invalid-argument': ['INVALID_ARGUMENT', 400],
  'failed-precondition': ['FAILED_PRECONDITION', 400],
  unauthenticated: ['UNAUTHENTICATED', 401],
  'permission-denied': ['PERMISSION_DENIED', 403],
  'not-found': ['NOT_FOUND', 404],
  'resource-exhausted': ['RESOURCE_EXHAUSTED', 429],
  internal: ['INTERNAL', 500],
};

function fail(code: string, message: string): HttpResponse {
  const [status, http] = STATUS[code] ?? STATUS.internal;
  return { status: http, body: { error: { status, message } } };
}

const caller = (c: Caller) => ({ uid: c.uid, claims: c.claims });

export const HANDLERS: Record<string, Handler> = {
  createSos: async (d, c, data) => {
    const result = await createSosIncident(d.db, c.uid, data as unknown as CreateSosInput);
    // No Firestore trigger here: send now, before the response, so the host
    // cannot freeze the work. Failures stay "queued" and are retried by the
    // app's retry (same clientRequestId) and the scheduled sweep.
    try { await fanOutQueued(d.db, d.messenger, result.incidentId); }
    catch (e) { d.log('fan-out failed', { incidentId: result.incidentId, error: (e as Error).message }); }
    return result;
  },
  notifySosResponse: (d, c, data) => notifyResponse(d.db, d.messenger, c.uid, data.incidentId),
  notifySosClosed: (d, c, data) => notifyClosed(d.db, d.messenger, c.uid, data.incidentId),
  deleteMyAccount: async (d, c) => {
    // Require a recent sign-in so a stolen session cannot delete the account.
    if (Date.now() / 1000 - c.authTime > 5 * 60) {
      throw new ApiError('failed-precondition', 'Please sign in again before deleting your account.');
    }
    await deleteUserData(d.db, c.uid);
    await d.auth.deleteUser(c.uid);
    return { deleted: true };
  },
  exportMyData: (d, c) => exportUserData(d.db, c.uid),
  findDonors: (d, c, data) => searchDonors(d.db, c.uid, data.bloodGroup, data.area),
  requestDonor: (d, c, data) => requestDonorContact(d.db, d.messenger, c.uid, data.matchToken, data.bloodRequestId),
  answerDonorRequest: (d, c, data) => respondDonorContact(d.db, c.uid, data.requestId, data.accept),
  admin: (d, c, data) => adminAction(d.db, d.auth, caller(c), data),
  adminIncidents: (d, c, data) => adminListIncidents(d.db, caller(c), Number(data.limit ?? 50)),
  adminUsers: (d, c, data) => adminListUsers(d.db, caller(c), Number(data.limit ?? 50)),
  adminStats: (d, c) => adminOverview(d.db, caller(c)),
  adminQueues: (d, c, data) => adminQueue(d.db, caller(c), data.queue, Number(data.limit ?? 50)),
};

function header(req: HttpRequest, name: string): string {
  const v = req.headers[name.toLowerCase()];
  return (Array.isArray(v) ? v[0] : v) ?? '';
}

export async function handleCallable(deps: Deps, name: string, req: HttpRequest): Promise<HttpResponse> {
  if (req.method !== 'POST') return fail('invalid-argument', 'POST only');
  const handler = Object.hasOwn(HANDLERS, name) ? HANDLERS[name] : undefined;
  if (!handler) return fail('not-found', 'unknown function');

  const appCheck = header(req, 'x-firebase-appcheck');
  if (deps.appCheckRequired && !(appCheck && await deps.verifyAppCheck(appCheck))) {
    return fail('unauthenticated', 'App Check token missing or invalid');
  }

  const bearer = header(req, 'authorization').match(/^Bearer (.+)$/)?.[1];
  if (!bearer) return fail('unauthenticated', 'Sign in required');
  let c: Caller;
  try {
    // checkRevoked: suspended users and changed admin roles take effect at once.
    const token = await deps.auth.verifyIdToken(bearer, true);
    c = { uid: token.uid, claims: token as unknown as Record<string, unknown>, authTime: token.auth_time };
  } catch {
    return fail('unauthenticated', 'Sign in required');
  }

  const body = (req.body && typeof req.body === 'object' ? req.body : {}) as { data?: unknown };
  const data = (body.data && typeof body.data === 'object' ? body.data : {}) as Record<string, unknown>;
  try {
    const result = await handler(deps, c, data);
    return { status: 200, body: { result: result ?? null } };
  } catch (err) {
    if (err instanceof ApiError) return fail(err.code, err.message);
    deps.log('unhandled error', { name, error: (err as Error).message });
    return fail('internal', 'Something went wrong. If this is an emergency, call emergency services directly.');
  }
}

/** Scheduled jobs, protected by a shared secret. */
export async function handleCron(deps: Deps, job: string, req: HttpRequest): Promise<HttpResponse> {
  if (!deps.cronSecret || header(req, 'authorization') !== `Bearer ${deps.cronSecret}`) {
    return { status: 401, body: { error: 'unauthorized' } };
  }
  if (job === 'frequent') {
    const journeys = await sweepJourneys(deps.db, deps.messenger);
    const incidents = await sweepIncidents(deps.db, deps.messenger);
    return { status: 200, body: { journeys, incidents } };
  }
  if (job === 'daily') {
    const journeys = await sweepJourneys(deps.db, deps.messenger);
    const incidents = await sweepIncidents(deps.db, deps.messenger);
    const purged = await purgeExpiredIncidents(deps.db);
    return { status: 200, body: { journeys, incidents, purged } };
  }
  return { status: 404, body: { error: 'unknown job' } };
}
