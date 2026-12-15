// Bootstrap the FIRST admin. Run once, on your own computer, signed in with
// `gcloud auth application-default login` as a project owner. Never ship this
// script or any service account key inside the Android app or the dashboard.
// After the first admin exists, manage roles from the dashboard (audited).
//
// Usage: node grant-admin.mjs <projectId> <userEmail> [permission,...]
import { initializeApp, applicationDefault } from 'firebase-admin/app';
import { getAuth } from 'firebase-admin/auth';
import { getFirestore, FieldValue } from 'firebase-admin/firestore';

const ALL = ['manage_directory', 'moderate_users', 'review_requests', 'review_incidents', 'manage_admins'];
const [projectId, email, permsArg] = process.argv.slice(2);
if (!projectId || !email) {
  console.error('Usage: node grant-admin.mjs <projectId> <userEmail> [permission,...]');
  process.exit(1);
}
const permissions = permsArg ? permsArg.split(',').filter((p) => ALL.includes(p)) : ALL;

initializeApp({ credential: applicationDefault(), projectId });
const user = await getAuth().getUserByEmail(email);
await getAuth().setCustomUserClaims(user.uid, { admin: true, permissions });
await getAuth().revokeRefreshTokens(user.uid);
const db = getFirestore();
await db.doc(`adminRoles/${user.uid}`).set({ role: 'admin', permissions, active: true, updatedAt: FieldValue.serverTimestamp(), updatedBy: 'bootstrap-script' });
await db.collection('auditLogs').add({
  action: 'bootstrapAdmin', actorUid: 'bootstrap-script', targetPath: `adminRoles/${user.uid}`,
  details: { permissions: permissions.join(',') }, createdAt: FieldValue.serverTimestamp(),
  expireAt: new Date(Date.now() + 365 * 86400_000),
});
console.log(`Granted ${permissions.join(', ')} to ${user.uid}. They must sign in again.`);
