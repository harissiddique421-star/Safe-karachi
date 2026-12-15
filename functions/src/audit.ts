import type { Firestore, WriteBatch } from 'firebase-admin/firestore';
import { FieldValue, Timestamp } from 'firebase-admin/firestore';

export interface AuditEntry {
  action: string;
  actorUid: string;
  targetPath?: string;
  /** Short, non-sensitive details only. Never coordinates, tokens or medical data. */
  details?: Record<string, string | number | boolean | null>;
}

const AUDIT_RETENTION_DAYS = 365;

function entry(e: AuditEntry) {
  return {
    action: e.action,
    actorUid: e.actorUid,
    targetPath: e.targetPath ?? null,
    details: e.details ?? {},
    createdAt: FieldValue.serverTimestamp(),
    expireAt: Timestamp.fromMillis(Date.now() + AUDIT_RETENTION_DAYS * 86400_000),
  };
}

export async function audit(db: Firestore, e: AuditEntry): Promise<void> {
  await db.collection('auditLogs').add(entry(e));
}

export function auditInBatch(db: Firestore, batch: WriteBatch, e: AuditEntry): void {
  batch.set(db.collection('auditLogs').doc(), entry(e));
}
