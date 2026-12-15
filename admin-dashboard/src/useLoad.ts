import { useCallback, useEffect, useState } from 'react';

export type Load<T> =
  | { state: 'loading' }
  | { state: 'error'; message: string }
  | { state: 'success'; data: T };

export function errorMessage(e: unknown): string {
  const code = (e as { code?: string })?.code ?? '';
  if (code.includes('permission-denied')) return 'You do not have permission for this.';
  if (code.includes('not-found')) return 'The admin backend is not deployed, or the item no longer exists.';
  if (code.includes('unauthenticated')) return 'Please sign in again.';
  if (code.includes('invalid-argument') || code.includes('failed-precondition')) return (e as Error).message;
  return 'Something went wrong. Try again.';
}

export function useLoad<T>(fn: () => Promise<T>): [Load<T>, () => void] {
  const [value, setValue] = useState<Load<T>>({ state: 'loading' });
  const [tick, setTick] = useState(0);
  const reload = useCallback(() => setTick((t) => t + 1), []);
  useEffect(() => {
    let live = true;
    setValue({ state: 'loading' });
    fn().then((data) => live && setValue({ state: 'success', data }))
      .catch((e) => live && setValue({ state: 'error', message: errorMessage(e) }));
    return () => { live = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [tick]);
  return [value, reload];
}
