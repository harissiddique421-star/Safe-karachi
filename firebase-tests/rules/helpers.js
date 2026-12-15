import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { initializeTestEnvironment } from '@firebase/rules-unit-testing';
import firebase from 'firebase/compat/app';
import 'firebase/compat/firestore';

export const { Timestamp, FieldValue } = firebase.firestore;
export const serverTime = () => FieldValue.serverTimestamp();

const here = path.dirname(fileURLToPath(import.meta.url));
const rulesPath = path.resolve(here, '../../firestore.rules');

export const PROJECT_ID = 'demo-safe-karachi';

// Development test identities. These are not real people.
export const OWNER = 'owner-uid';
export const CONTACT = 'contact-uid';
export const CONTACT_2 = 'contact2-uid';
export const STRANGER = 'stranger-uid';
export const ADMIN = 'admin-uid';

export async function createEnv() {
  const [host, port] = (process.env.FIRESTORE_EMULATOR_HOST ?? '127.0.0.1:8080').split(':');
  return initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: { rules: readFileSync(rulesPath, 'utf8'), host, port: Number(port) },
  });
}

export function db(env, uid, claims = {}) {
  return uid ? env.authenticatedContext(uid, claims).firestore() : env.unauthenticatedContext().firestore();
}

export function adminDb(env) {
  return env.authenticatedContext(ADMIN, { admin: true }).firestore();
}

export async function seed(env, fn) {
  await env.withSecurityRulesDisabled(async (ctx) => fn(ctx.firestore()));
}

export function minutesAgo(n) {
  return Timestamp.fromMillis(Date.now() - n * 60_000);
}

export function minutesFromNow(n) {
  return Timestamp.fromMillis(Date.now() + n * 60_000);
}

export function location(overrides = {}) {
  return {
    latitude: 24.8607,
    longitude: 67.0011,
    accuracyMeters: 12.5,
    capturedAt: Timestamp.now(),
    ...overrides,
  };
}

// Seeds an owner, an accepted contact, an active incident and a recipient
// record for that contact, as the backend would.
export async function seedActiveIncident(env, incidentId = 'inc-1', { acceptedContact = true } = {}) {
  await seed(env, async (f) => {
    await f.doc(`users/${OWNER}`).set({
      uid: OWNER, displayName: 'Owner', email: null, phoneNumber: null, photoUrl: null,
      preferredLanguage: 'en', accountStatus: 'active',
      createdAt: minutesAgo(100), updatedAt: minutesAgo(100),
    });
    await f.doc(`users/${OWNER}/trustedContacts/${CONTACT}`).set({
      contactUserId: CONTACT, displayName: 'Contact', relationship: 'family',
      status: acceptedContact ? 'accepted' : 'pending',
      inviteCode: 'ABCDEFGHJKLM', invitationCreatedAt: minutesAgo(90), acceptedAt: minutesAgo(80),
    });
    await f.doc(`users/${OWNER}/trustedContacts/${CONTACT_2}`).set({
      contactUserId: CONTACT_2, displayName: 'Contact 2', relationship: 'friend', status: 'accepted',
      inviteCode: 'ABCDEFGHJKLN', invitationCreatedAt: minutesAgo(90), acceptedAt: minutesAgo(80),
    });
    await f.doc(`sosIncidents/${incidentId}`).set({
      incidentId, ownerUid: OWNER, ownerDisplayName: 'Owner', incidentType: 'personal_safety',
      status: 'active', createdAt: minutesAgo(5), updatedAt: minutesAgo(1), resolvedAt: null,
      locationSharingActive: true, lastLocation: location({ capturedAt: minutesAgo(1) }),
      locationAvailable: true,
    });
    for (const uid of [CONTACT, CONTACT_2]) {
      await f.doc(`sosIncidents/${incidentId}/recipients/${uid}`).set({
        recipientUid: uid, deliveryStatus: 'sent', responseStatus: 'pending',
        queuedAt: minutesAgo(5), sentAt: minutesAgo(5), deliveredAt: null, seenAt: null,
        acknowledgedAt: null, responseType: null, lastUpdatedAt: minutesAgo(5),
      });
    }
  });
}
