import { initializeApp, getApps } from 'firebase-admin/app';
import { getFirestore, Timestamp } from 'firebase-admin/firestore';
import { EmulatorOutboxMessenger } from '../src/messenger.js';

export const PROJECT_ID = 'demo-safe-karachi';
if (getApps().length === 0) initializeApp({ projectId: PROJECT_ID });
export const db = getFirestore();
export const messenger = new EmulatorOutboxMessenger(db);

// Development test identities. These are not real people.
export const OWNER = 'owner-uid';
export const CONTACT = 'contact-uid';
export const CONTACT_2 = 'contact2-uid';
export const PENDING_CONTACT = 'pending-uid';

export async function clearDb() {
  const host = process.env.FIRESTORE_EMULATOR_HOST;
  if (!host) throw new Error('Run under the Firestore emulator');
  await fetch(`http://${host}/emulator/v1/projects/${PROJECT_ID}/databases/(default)/documents`, { method: 'DELETE' });
}

export const uuid = () => crypto.randomUUID();
export const ago = (min: number) => Timestamp.fromMillis(Date.now() - min * 60_000);

export async function seedUsers({ withTokens = true } = {}) {
  const users = [OWNER, CONTACT, CONTACT_2, PENDING_CONTACT];
  for (const uid of users) {
    await db.doc(`users/${uid}`).set({ uid, displayName: uid, preferredLanguage: 'en', accountStatus: 'active', createdAt: ago(100), updatedAt: ago(100) });
    if (withTokens) await db.doc(`users/${uid}/fcmTokens/t1`).set({ token: `token-${uid}`, platform: 'android', createdAt: ago(1), updatedAt: ago(1) });
  }
  for (const [uid, status] of [[CONTACT, 'accepted'], [CONTACT_2, 'accepted'], [PENDING_CONTACT, 'pending']] as const) {
    await db.doc(`users/${OWNER}/trustedContacts/${uid}`).set({ contactUserId: uid, displayName: `Name ${uid}`, relationship: 'family', status, acceptedAt: ago(50) });
  }
}

export async function outboxCount() {
  return (await db.collection('_emulatorOutbox').count().get()).data().count;
}
