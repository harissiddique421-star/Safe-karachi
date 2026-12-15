import { getMessaging } from 'firebase-admin/messaging';
import type { Firestore } from 'firebase-admin/firestore';
import { FieldValue } from 'firebase-admin/firestore';

export interface PushMessage {
  /** Data-only payload. The Android app builds the notification itself so it
   *  can apply lock-screen redaction and channels. */
  data: Record<string, string>;
  collapseKey?: string;
  ttlSeconds: number;
}

export type SendOutcome =
  | { kind: 'accepted'; messageId: string }       // provider accepted; NOT proof of delivery
  | { kind: 'invalid_token' }                     // remove the token
  | { kind: 'transient_error'; code: string }     // retry with backoff
  | { kind: 'permanent_error'; code: string };

export interface Messenger {
  send(token: string, message: PushMessage): Promise<SendOutcome>;
}

const INVALID_TOKEN_CODES = new Set([
  'messaging/registration-token-not-registered',
  'messaging/invalid-registration-token',
]);
const TRANSIENT_CODES = new Set([
  'messaging/internal-error', 'messaging/server-unavailable', 'messaging/unavailable',
  'messaging/quota-exceeded', 'messaging/message-rate-exceeded',
]);

export class FcmMessenger implements Messenger {
  async send(token: string, message: PushMessage): Promise<SendOutcome> {
    try {
      const messageId = await getMessaging().send({
        token,
        data: message.data,
        android: {
          priority: 'high',
          ttl: message.ttlSeconds * 1000,
          collapseKey: message.collapseKey,
        },
      });
      return { kind: 'accepted', messageId };
    } catch (err) {
      const code = (err as { code?: string }).code ?? 'unknown';
      if (INVALID_TOKEN_CODES.has(code)) return { kind: 'invalid_token' };
      if (TRANSIENT_CODES.has(code)) return { kind: 'transient_error', code };
      return { kind: 'permanent_error', code };
    }
  }
}

/** Emulator-only messenger. Writes messages to a local outbox collection. */
export class EmulatorOutboxMessenger implements Messenger {
  constructor(private readonly db: Firestore) {}
  async send(token: string, message: PushMessage): Promise<SendOutcome> {
    if (token.startsWith('invalid-')) return { kind: 'invalid_token' };
    const ref = await this.db.collection('_emulatorOutbox').add({
      token, data: message.data, createdAt: FieldValue.serverTimestamp(),
    });
    return { kind: 'accepted', messageId: ref.id };
  }
}

export function isEmulator(): boolean {
  return process.env.FUNCTIONS_EMULATOR === 'true' || !!process.env.FIRESTORE_EMULATOR_HOST;
}

export async function sendWithRetry(
  messenger: Messenger,
  token: string,
  message: PushMessage,
  { attempts = 3, baseDelayMs = 500, sleep = (ms: number) => new Promise((r) => setTimeout(r, ms)) } = {},
): Promise<SendOutcome> {
  let outcome: SendOutcome = { kind: 'permanent_error', code: 'not_attempted' };
  for (let i = 0; i < attempts; i++) {
    outcome = await messenger.send(token, message);
    if (outcome.kind !== 'transient_error') return outcome;
    if (i < attempts - 1) await sleep(baseDelayMs * 2 ** i);
  }
  return outcome;
}
