import type { Firestore } from 'firebase-admin/firestore';
import { FieldValue, Timestamp } from 'firebase-admin/firestore';
import type { Auth } from 'firebase-admin/auth';
import { ApiError } from './sos.js';
import { auditInBatch, audit } from './audit.js';

export type Permission = 'manage_directory' | 'moderate_users' | 'review_requests' | 'review_incidents' | 'manage_admins';
export const PERMISSIONS: Permission[] = ['manage_directory', 'moderate_users', 'review_requests', 'review_incidents', 'manage_admins'];

export interface AdminCaller { uid: string; claims: Record<string, unknown> }

export function requirePermission(caller: AdminCaller, permission: Permission) {
  const perms = caller.claims.permissions;
  if (caller.claims.admin !== true || !Array.isArray(perms) || !perms.includes(permission)) {
    throw new ApiError('permission-denied', `Requires ${permission}`);
  }
}

const str = (v: unknown, max: number, name: string) => {
  if (typeof v !== 'string' || v.trim().length === 0 || v.length > max) throw new ApiError('invalid-argument', `invalid ${name}`);
  return v.trim();
};
const optStr = (v: unknown, max: number) => (typeof v === 'string' && v.trim() ? v.trim().slice(0, max) : null);
const oneOf = <T extends string>(v: unknown, values: readonly T[], name: string): T => {
  if (typeof v !== 'string' || !values.includes(v as T)) throw new ApiError('invalid-argument', `invalid ${name}`);
  return v as T;
};
const VERIFICATION = ['pending', 'verified', 'rejected'] as const;

/**
 * Every admin change goes through here so it is permission-checked and
 * audit-logged in the same atomic batch.
 */
export async function adminAction(db: Firestore, auth: Auth, caller: AdminCaller, input: Record<string, unknown>) {
  const action = input.action;
  const batch = db.batch();
  const now = FieldValue.serverTimestamp();

  switch (action) {
    case 'upsertEmergencyService': {
      requirePermission(caller, 'manage_directory');
      const verificationStatus = oneOf(input.verificationStatus, VERIFICATION, 'verificationStatus');
      const source = optStr(input.source, 300);
      if (verificationStatus === 'verified' && !source) throw new ApiError('invalid-argument', 'A source is required to verify');
      const ref = typeof input.id === 'string' ? db.doc(`emergencyServices/${input.id}`) : db.collection('emergencyServices').doc();
      batch.set(ref, {
        name: str(input.name, 200, 'name'), phone: str(input.phone, 30, 'phone'),
        category: oneOf(input.category, ['police', 'ambulance', 'fire', 'rescue', 'women_helpline', 'child_helpline', 'other'] as const, 'category'),
        city: 'Karachi', verificationStatus, sourceNote: source,
        lastVerifiedAt: verificationStatus === 'verified' ? now : null,
        verifiedBy: verificationStatus === 'verified' ? caller.uid : null,
        sortOrder: typeof input.sortOrder === 'number' ? input.sortOrder : 100, updatedAt: now,
      }, { merge: true });
      auditInBatch(db, batch, { action, actorUid: caller.uid, targetPath: ref.path, details: { verificationStatus } });
      break;
    }
    case 'upsertFacility': {
      requirePermission(caller, 'manage_directory');
      const verificationStatus = oneOf(input.verificationStatus, VERIFICATION, 'verificationStatus');
      const source = optStr(input.source, 300);
      if (verificationStatus === 'verified' && !source) throw new ApiError('invalid-argument', 'A source is required to verify');
      const lat = typeof input.latitude === 'number' ? input.latitude : null;
      const lng = typeof input.longitude === 'number' ? input.longitude : null;
      const ref = typeof input.id === 'string' ? db.doc(`medicalFacilities/${input.id}`) : db.collection('medicalFacilities').doc();
      batch.set(ref, {
        name: str(input.name, 200, 'name'), address: str(input.address, 300, 'address'),
        area: optStr(input.area, 80), phone: optStr(input.phone, 30),
        facilityType: oneOf(input.facilityType, ['hospital', 'clinic', 'blood_bank', 'pharmacy', 'trauma_centre'] as const, 'facilityType'),
        latitude: lat, longitude: lng, verificationStatus, sourceNote: source,
        lastVerifiedAt: verificationStatus === 'verified' ? now : null,
        verifiedBy: verificationStatus === 'verified' ? caller.uid : null, updatedAt: now,
      }, { merge: true });
      auditInBatch(db, batch, { action, actorUid: caller.uid, targetPath: ref.path, details: { verificationStatus } });
      break;
    }
    case 'setDonorVerification': {
      requirePermission(caller, 'review_requests');
      const status = oneOf(input.status, ['pending', 'verified', 'rejected', 'suspended'] as const, 'status');
      const ref = db.doc(`bloodDonors/${str(input.donorUid, 128, 'donorUid')}`);
      batch.update(ref, { verificationStatus: status, updatedAt: now });
      auditInBatch(db, batch, { action, actorUid: caller.uid, targetPath: ref.path, details: { status } });
      break;
    }
    case 'moderateBloodRequest': {
      requirePermission(caller, 'review_requests');
      const status = oneOf(input.status, ['approved', 'rejected', 'fulfilled', 'expired'] as const, 'status');
      const ref = db.doc(`bloodRequests/${str(input.requestId, 128, 'requestId')}`);
      batch.update(ref, { status, moderatedBy: caller.uid, moderationNote: optStr(input.note, 500), updatedAt: now });
      auditInBatch(db, batch, { action, actorUid: caller.uid, targetPath: ref.path, details: { status } });
      break;
    }
    case 'setUserStatus': {
      requirePermission(caller, 'moderate_users');
      const uid = str(input.uid, 128, 'uid');
      if (uid === caller.uid) throw new ApiError('failed-precondition', 'You cannot change your own status');
      const status = oneOf(input.status, ['active', 'suspended'] as const, 'status');
      batch.update(db.doc(`users/${uid}`), { accountStatus: status, updatedAt: now });
      auditInBatch(db, batch, { action, actorUid: caller.uid, targetPath: `users/${uid}`, details: { status, reason: optStr(input.reason, 200) } });
      await batch.commit();
      await auth.updateUser(uid, { disabled: status === 'suspended' });
      if (status === 'suspended') await auth.revokeRefreshTokens(uid);
      return { ok: true };
    }
    case 'reviewAbuseReport': {
      requirePermission(caller, 'moderate_users');
      const status = oneOf(input.status, ['reviewed', 'actioned', 'dismissed'] as const, 'status');
      const ref = db.doc(`abuseReports/${str(input.reportId, 128, 'reportId')}`);
      batch.update(ref, { status, reviewedBy: caller.uid, reviewedAt: now });
      auditInBatch(db, batch, { action, actorUid: caller.uid, targetPath: ref.path, details: { status } });
      break;
    }
    case 'setLegalHold': {
      requirePermission(caller, 'review_incidents');
      const ref = db.doc(`sosIncidents/${str(input.incidentId, 128, 'incidentId')}`);
      const hold = input.hold === true;
      batch.update(ref, { legalHold: hold });
      auditInBatch(db, batch, { action, actorUid: caller.uid, targetPath: ref.path, details: { hold, reason: optStr(input.reason, 200) } });
      break;
    }
    case 'setAdminRole': {
      requirePermission(caller, 'manage_admins');
      const uid = str(input.uid, 128, 'uid');
      if (uid === caller.uid) throw new ApiError('failed-precondition', 'You cannot change your own role');
      const perms = Array.isArray(input.permissions) ? input.permissions.filter((p): p is Permission => PERMISSIONS.includes(p as Permission)) : [];
      const active = perms.length > 0;
      await auth.setCustomUserClaims(uid, active ? { admin: true, permissions: perms } : {});
      await auth.revokeRefreshTokens(uid);   // force a fresh token with the new claims
      batch.set(db.doc(`adminRoles/${uid}`), { role: active ? 'admin' : 'none', permissions: perms, active, updatedAt: now, updatedBy: caller.uid });
      auditInBatch(db, batch, { action, actorUid: caller.uid, targetPath: `adminRoles/${uid}`, details: { permissions: perms.join(',') } });
      break;
    }
    default:
      throw new ApiError('invalid-argument', 'unknown action');
  }
  await batch.commit();
  return { ok: true };
}

/**
 * Incident review without location. Admins see type, status and timing for
 * moderation; coordinates are never returned. Each read is audit-logged.
 */
export async function adminListIncidents(db: Firestore, caller: AdminCaller, limit = 50) {
  requirePermission(caller, 'review_incidents');
  const snap = await db.collection('sosIncidents').orderBy('createdAt', 'desc').limit(Math.min(limit, 100)).get();
  await audit(db, { action: 'admin.listIncidents', actorUid: caller.uid, details: { count: snap.size } });
  return snap.docs.map((d) => ({
    incidentId: d.id,
    ownerUid: d.get('ownerUid'),
    incidentType: d.get('incidentType'),
    status: d.get('status'),
    createdAt: (d.get('createdAt') as Timestamp | null)?.toMillis() ?? null,
    resolvedAt: (d.get('resolvedAt') as Timestamp | null)?.toMillis() ?? null,
    locationAvailable: d.get('locationAvailable') === true,
    legalHold: d.get('legalHold') === true,
  }));
}

/** Minimal user list for moderation: no email or phone unless requested for one user. */
export async function adminListUsers(db: Firestore, caller: AdminCaller, limit = 50) {
  requirePermission(caller, 'moderate_users');
  const snap = await db.collection('users').orderBy('createdAt', 'desc').limit(Math.min(limit, 100)).get();
  await audit(db, { action: 'admin.listUsers', actorUid: caller.uid, details: { count: snap.size } });
  return snap.docs.map((d) => ({
    uid: d.id, displayName: d.get('displayName'), accountStatus: d.get('accountStatus'),
    createdAt: (d.get('createdAt') as Timestamp | null)?.toMillis() ?? null,
  }));
}

export async function adminOverview(db: Firestore, caller: AdminCaller) {
  if (caller.claims.admin !== true) throw new ApiError('permission-denied', 'admin only');
  const since = Timestamp.fromMillis(Date.now() - 7 * 86400_000);
  const [users, active, week, pendingRequests, pendingDonors, openReports] = await Promise.all([
    db.collection('users').count().get(),
    db.collection('sosIncidents').where('status', '==', 'active').count().get(),
    db.collection('sosIncidents').where('createdAt', '>=', since).count().get(),
    db.collection('bloodRequests').where('status', '==', 'pending_verification').count().get(),
    db.collection('bloodDonors').where('verificationStatus', '==', 'pending').count().get(),
    db.collection('abuseReports').where('status', '==', 'open').count().get(),
  ]);
  return {
    users: users.data().count, activeIncidents: active.data().count, incidentsLast7Days: week.data().count,
    pendingBloodRequests: pendingRequests.data().count, pendingDonors: pendingDonors.data().count,
    openAbuseReports: openReports.data().count,
  };
}

const QUEUES = {
  bloodRequests: 'review_requests',
  donors: 'review_requests',
  abuseReports: 'moderate_users',
  directory: 'manage_directory',
  auditLogs: 'manage_admins',
  adminRoles: 'manage_admins',
} as const satisfies Record<string, Permission>;
export type QueueName = keyof typeof QUEUES;

const ms = (v: unknown) => (v instanceof Timestamp ? v.toMillis() : null);

/**
 * Read-only moderation queues for the admin dashboard. Each queue needs its
 * own permission, returns only the fields moderation needs (never names with
 * phone numbers, never locations) and every read is audit-logged.
 */
export async function adminQueue(db: Firestore, caller: AdminCaller, queue: unknown, limit = 50) {
  if (typeof queue !== 'string' || !(queue in QUEUES)) throw new ApiError('invalid-argument', 'unknown queue');
  const name = queue as QueueName;
  requirePermission(caller, QUEUES[name]);
  const n = Math.max(1, Math.min(Number(limit) || 50, 100));
  let items: Record<string, unknown>[];
  switch (name) {
    case 'bloodRequests': {
      const snap = await db.collection('bloodRequests').where('status', '==', 'pending_verification').limit(n).get();
      items = snap.docs.map((d) => ({
        id: d.id, bloodGroup: d.get('bloodGroup'), area: d.get('area'), urgency: d.get('urgency'),
        facilityName: d.get('facilityName') ?? null, status: d.get('status'), createdAt: ms(d.get('createdAt')),
      }));
      break;
    }
    case 'donors': {
      const snap = await db.collection('bloodDonors').where('verificationStatus', '==', 'pending').limit(n).get();
      items = snap.docs.map((d) => ({
        donorUid: d.id, bloodGroup: d.get('bloodGroup'), area: d.get('area'),
        verificationStatus: d.get('verificationStatus'), updatedAt: ms(d.get('updatedAt')),
      }));
      break;
    }
    case 'abuseReports': {
      const snap = await db.collection('abuseReports').where('status', '==', 'open').limit(n).get();
      items = snap.docs.map((d) => ({
        id: d.id, targetType: d.get('targetType'), targetId: d.get('targetId'), reason: d.get('reason'),
        details: d.get('details') ?? null, createdAt: ms(d.get('createdAt')),
      }));
      break;
    }
    case 'directory': {
      const [services, facilities] = await Promise.all([
        db.collection('emergencyServices').limit(n).get(),
        db.collection('medicalFacilities').limit(n).get(),
      ]);
      items = [
        ...services.docs.map((d) => ({
          kind: 'service', id: d.id, name: d.get('name'), phone: d.get('phone'), category: d.get('category'),
          verificationStatus: d.get('verificationStatus'), source: d.get('sourceNote') ?? null, lastVerifiedAt: ms(d.get('lastVerifiedAt')),
        })),
        ...facilities.docs.map((d) => ({
          kind: 'facility', id: d.id, name: d.get('name'), phone: d.get('phone') ?? null, facilityType: d.get('facilityType'),
          area: d.get('area') ?? null, address: d.get('address'),
          verificationStatus: d.get('verificationStatus'), source: d.get('sourceNote') ?? null, lastVerifiedAt: ms(d.get('lastVerifiedAt')),
        })),
      ];
      break;
    }
    case 'auditLogs': {
      const snap = await db.collection('auditLogs').orderBy('createdAt', 'desc').limit(n).get();
      items = snap.docs.map((d) => ({
        id: d.id, action: d.get('action'), actorUid: d.get('actorUid'), targetPath: d.get('targetPath') ?? null,
        createdAt: ms(d.get('createdAt')),
      }));
      break;
    }
    case 'adminRoles': {
      const snap = await db.collection('adminRoles').where('active', '==', true).limit(n).get();
      items = snap.docs.map((d) => ({ uid: d.id, permissions: d.get('permissions') ?? [], updatedAt: ms(d.get('updatedAt')) }));
      break;
    }
  }
  await audit(db, { action: `admin.queue.${name}`, actorUid: caller.uid, details: { count: items.length } });
  return { items };
}
