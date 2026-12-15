import { describe, expect, test } from 'vitest';
import { parseClaims, visibleSections } from './permissions';

describe('admin permissions', () => {
  test('non-admin tokens get nothing', () => {
    expect(visibleSections(parseClaims({}))).toEqual([]);
    expect(visibleSections(parseClaims({ admin: 'true', permissions: ['manage_admins'] }))).toEqual([]);
    expect(visibleSections(parseClaims({ admin: true }))).toEqual([]);
  });

  test('sections follow permissions', () => {
    const ids = visibleSections(parseClaims({ admin: true, permissions: ['review_requests'] })).map((s) => s.id);
    expect(ids).toEqual(['overview', 'bloodRequests', 'donors']);
  });

  test('unknown permissions are ignored', () => {
    expect(parseClaims({ admin: true, permissions: ['superuser', 'manage_directory'] }).permissions).toEqual(['manage_directory']);
  });
});
