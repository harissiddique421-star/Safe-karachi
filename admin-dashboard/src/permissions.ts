export type Permission = 'manage_directory' | 'moderate_users' | 'review_requests' | 'review_incidents' | 'manage_admins';
export const ALL_PERMISSIONS: Permission[] = ['manage_directory', 'moderate_users', 'review_requests', 'review_incidents', 'manage_admins'];

export interface AdminClaims { admin: boolean; permissions: Permission[] }

/** Reads admin claims from an ID token's claims. Anything malformed means no access. */
export function parseClaims(claims: Record<string, unknown> | undefined): AdminClaims {
  if (!claims || claims.admin !== true || !Array.isArray(claims.permissions)) return { admin: false, permissions: [] };
  return {
    admin: true,
    permissions: claims.permissions.filter((p): p is Permission => ALL_PERMISSIONS.includes(p as Permission)),
  };
}

export interface Section { id: string; label: string; needs: Permission | 'admin' }

export const SECTIONS: Section[] = [
  { id: 'overview', label: 'Overview', needs: 'admin' },
  { id: 'incidents', label: 'SOS moderation', needs: 'review_incidents' },
  { id: 'users', label: 'Users', needs: 'moderate_users' },
  { id: 'reports', label: 'Abuse reports', needs: 'moderate_users' },
  { id: 'bloodRequests', label: 'Blood requests', needs: 'review_requests' },
  { id: 'donors', label: 'Donor verification', needs: 'review_requests' },
  { id: 'directory', label: 'Directory and facilities', needs: 'manage_directory' },
  { id: 'audit', label: 'Audit logs', needs: 'manage_admins' },
  { id: 'roles', label: 'Admin roles', needs: 'manage_admins' },
];

/** The UI hides sections the admin cannot use; the backend enforces the same rule. */
export function visibleSections(claims: AdminClaims): Section[] {
  if (!claims.admin) return [];
  return SECTIONS.filter((s) => s.needs === 'admin' || claims.permissions.includes(s.needs));
}
