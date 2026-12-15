import { initializeApp } from 'firebase/app';
import { initializeAppCheck, ReCaptchaEnterpriseProvider } from 'firebase/app-check';
import { connectAuthEmulator, getAuth } from 'firebase/auth';
import { connectFunctionsEmulator, getFunctions, httpsCallable, httpsCallableFromURL } from 'firebase/functions';

const env = import.meta.env;
export const useEmulators = env.VITE_USE_EMULATORS === 'true';

export const configured = Boolean(env.VITE_FIREBASE_API_KEY && env.VITE_FIREBASE_PROJECT_ID) || useEmulators;

const app = initializeApp({
  apiKey: env.VITE_FIREBASE_API_KEY || 'emulator',
  authDomain: env.VITE_FIREBASE_AUTH_DOMAIN,
  projectId: env.VITE_FIREBASE_PROJECT_ID || 'demo-safe-karachi',
  appId: env.VITE_FIREBASE_APP_ID,
});

if (!useEmulators && env.VITE_APPCHECK_SITE_KEY) {
  initializeAppCheck(app, { provider: new ReCaptchaEnterpriseProvider(env.VITE_APPCHECK_SITE_KEY), isTokenAutoRefreshEnabled: true });
}

export const auth = getAuth(app);
// Must match FUNCTIONS_REGION in the backend and the Android app.
const functions = getFunctions(app, 'asia-south1');

if (useEmulators) {
  connectAuthEmulator(auth, 'http://127.0.0.1:9099', { disableWarnings: true });
  connectFunctionsEmulator(functions, '127.0.0.1', 5001);
}

/** Every admin read and write goes through these audited backend callables. */
export async function call<T>(name: 'admin' | 'adminIncidents' | 'adminUsers' | 'adminStats' | 'adminQueues', data?: unknown): Promise<T> {
  // VITE_SERVER_URL points at the free Vercel server; empty means Cloud Functions.
  const server = (env.VITE_SERVER_URL ?? '').replace(/\/$/, '');
  const fn = server && !useEmulators ? httpsCallableFromURL(functions, `${server}/api/${name}`) : httpsCallable(functions, name);
  const result = await fn(data);
  return result.data as T;
}
