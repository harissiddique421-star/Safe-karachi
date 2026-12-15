import { useEffect, useState } from 'react';
import { onIdTokenChanged, signInWithEmailAndPassword, signOut, type User } from 'firebase/auth';
import { auth, configured } from './firebase';
import { parseClaims, visibleSections, type AdminClaims } from './permissions';
import { AuditLogs, BloodRequests, Directory, Donors, Incidents, Overview, Reports, Roles, Users } from './Sections';
import { errorMessage } from './useLoad';

export function App() {
  const [user, setUser] = useState<User | null | undefined>(undefined);
  const [claims, setClaims] = useState<AdminClaims>({ admin: false, permissions: [] });
  const [section, setSection] = useState('overview');

  useEffect(() => onIdTokenChanged(auth, async (u) => {
    setUser(u);
    setClaims(u ? parseClaims((await u.getIdTokenResult()).claims) : { admin: false, permissions: [] });
  }), []);

  if (!configured) return <main><div className="notice error">Firebase is not configured. Copy .env.example to .env.local and fill in the web app values.</div></main>;
  if (user === undefined) return <main><p>Loading…</p></main>;
  if (user === null) return <SignIn />;
  const sections = visibleSections(claims);
  if (sections.length === 0) {
    return <main><div className="notice error">This account does not have admin access.</div><button className="act" onClick={() => signOut(auth)}>Sign out</button></main>;
  }
  const current = sections.find((s) => s.id === section) ?? sections[0];

  return (
    <div className="layout">
      <nav>
        <h3>SAFE KARACHI Admin</h3>
        {sections.map((s) => <button key={s.id} className={s.id === current.id ? 'active' : ''} onClick={() => setSection(s.id)}>{s.label}</button>)}
        <hr />
        <small>{user.email}</small>
        <button onClick={() => signOut(auth)}>Sign out</button>
      </nav>
      <main>
        <h2>{current.label}</h2>
        {current.id === 'overview' && <Overview />}
        {current.id === 'incidents' && <Incidents />}
        {current.id === 'users' && <Users />}
        {current.id === 'reports' && <Reports />}
        {current.id === 'bloodRequests' && <BloodRequests />}
        {current.id === 'donors' && <Donors />}
        {current.id === 'directory' && <Directory />}
        {current.id === 'audit' && <AuditLogs />}
        {current.id === 'roles' && <Roles myUid={user.uid} />}
      </main>
    </div>
  );
}

function SignIn() {
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  return (
    <main>
      <h2>SAFE KARACHI Admin sign-in</h2>
      {error && <div className="notice error">{error}</div>}
      <form onSubmit={async (e) => {
        e.preventDefault(); setBusy(true); setError(null);
        try { await signInWithEmailAndPassword(auth, email, password); }
        catch (err) { setError((err as { code?: string }).code?.includes('auth/') ? 'Email or password is incorrect.' : errorMessage(err)); }
        finally { setBusy(false); }
      }}>
        <label>Email</label><input type="email" value={email} onChange={(e) => setEmail(e.target.value)} autoComplete="username" />
        <label>Password</label><input type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" />
        <div><button className="act" disabled={busy}>Sign in</button></div>
      </form>
    </main>
  );
}
