/**
 * Vercel entry point (free Hobby plan). Firebase stays on the free Spark plan
 * for Auth, Firestore, FCM and App Check; this server replaces Cloud Functions.
 *
 * Environment variables (set in the Vercel dashboard, never in the app):
 *   FIREBASE_SERVICE_ACCOUNT  JSON key of a Firebase service account (secret)
 *   CRON_SECRET               random string; Vercel sends it to cron routes
 *   APP_CHECK_REQUIRED        "true" in production once App Check is set up
 *   ALLOWED_ORIGINS           comma-separated admin dashboard origins
 */
import { cert, getApps, initializeApp } from 'firebase-admin/app';
import { getAppCheck } from 'firebase-admin/app-check';
import { getAuth } from 'firebase-admin/auth';
import { getFirestore } from 'firebase-admin/firestore';
import { EmulatorOutboxMessenger, FcmMessenger, isEmulator } from './messenger.js';
import { type Deps, type HttpRequest, handleCallable, handleCron } from './http.js';

interface VercelRequest extends HttpRequest { query: Record<string, string | string[]> }
interface VercelResponse {
  status(code: number): VercelResponse;
  setHeader(name: string, value: string): void;
  json(body: unknown): void;
  end(): void;
}

let deps: Deps | undefined;

function init(): Deps {
  if (deps) return deps;
  if (getApps().length === 0) {
    const key = process.env.FIREBASE_SERVICE_ACCOUNT;
    if (key) initializeApp({ credential: cert(JSON.parse(key)) });
    else if (isEmulator()) initializeApp({ projectId: process.env.GCLOUD_PROJECT ?? 'demo-safe-karachi' });
    else throw new Error('FIREBASE_SERVICE_ACCOUNT is not set');
  }
  const db = getFirestore();
  deps = {
    db,
    auth: getAuth(),
    messenger: isEmulator() ? new EmulatorOutboxMessenger(db) : new FcmMessenger(),
    verifyAppCheck: async (token) => {
      try { await getAppCheck().verifyToken(token); return true; } catch { return false; }
    },
    appCheckRequired: process.env.APP_CHECK_REQUIRED === 'true',
    cronSecret: process.env.CRON_SECRET ?? '',
    // Never log tokens, coordinates or personal data.
    log: (message, details) => console.error(JSON.stringify({ message, ...details })),
  };
  return deps;
}

function param(req: VercelRequest, key: string): string {
  const v = req.query[key];
  return (Array.isArray(v) ? v[0] : v) ?? '';
}

function cors(req: VercelRequest, res: VercelResponse) {
  const origin = typeof req.headers.origin === 'string' ? req.headers.origin : '';
  const allowed = (process.env.ALLOWED_ORIGINS ?? '').split(',').map((s) => s.trim()).filter(Boolean);
  if (origin && allowed.includes(origin)) {
    res.setHeader('Access-Control-Allow-Origin', origin);
    res.setHeader('Vary', 'Origin');
    res.setHeader('Access-Control-Allow-Methods', 'POST, OPTIONS');
    res.setHeader('Access-Control-Allow-Headers', 'Authorization, Content-Type, X-Firebase-AppCheck, X-Firebase-GMPID, X-Firebase-Client');
    res.setHeader('Access-Control-Max-Age', '3600');
  }
}

export async function callable(req: VercelRequest, res: VercelResponse) {
  cors(req, res);
  if (req.method === 'OPTIONS') { res.status(204).end(); return; }
  try {
    const out = await handleCallable(init(), param(req, 'name'), req);
    res.status(out.status).json(out.body);
  } catch (e) {
    console.error(JSON.stringify({ message: 'server not configured', error: (e as Error).message }));
    res.status(500).json({ error: { status: 'INTERNAL', message: 'Server is not configured.' } });
  }
}

export async function cron(req: VercelRequest, res: VercelResponse) {
  const out = await handleCron(init(), param(req, 'job'), req);
  res.status(out.status).json(out.body);
}
