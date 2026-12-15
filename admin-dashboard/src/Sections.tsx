import { useState, type ReactNode } from 'react';
import { call } from './firebase';
import { ALL_PERMISSIONS, type Permission } from './permissions';
import { errorMessage, useLoad, type Load } from './useLoad';

const when = (ms: number | null | undefined) => (ms ? new Date(ms).toLocaleString('en-PK', { timeZone: 'Asia/Karachi' }) : '—');

type Item = Record<string, unknown>;

/** Renders loading, error, empty and success states for every list. */
function States<T>({ load, empty, reload, children }: { load: Load<T[]>; empty: string; reload: () => void; children: (data: T[]) => ReactNode }) {
  if (load.state === 'loading') return <p>Loading…</p>;
  if (load.state === 'error') return <div className="notice error">{load.message} <button className="act" onClick={reload}>Try again</button></div>;
  if (load.data.length === 0) return <p className="muted">{empty}</p>;
  return <>{children(load.data)}</>;
}

/** Runs one audited admin action after a confirmation, then reloads the list. */
function useAction(reload: () => void) {
  const [status, setStatus] = useState<{ ok: boolean; text: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const run = async (confirmText: string, input: Record<string, unknown>) => {
    if (!window.confirm(`${confirmText}\n\nThis action is recorded in the audit log.`)) return;
    setBusy(true); setStatus(null);
    try { await call('admin', input); setStatus({ ok: true, text: 'Done.' }); reload(); }
    catch (e) { setStatus({ ok: false, text: errorMessage(e) }); }
    finally { setBusy(false); }
  };
  const banner = status && <div className={`notice ${status.ok ? '' : 'error'}`}>{status.text}</div>;
  return { run, busy, banner };
}

const queue = (name: string) => () => call<{ items: Item[] }>('adminQueues', { queue: name }).then((r) => r.items);

export function Overview() {
  const [load, reload] = useLoad(() => call<Record<string, number>>('adminStats'));
  if (load.state === 'loading') return <p>Loading…</p>;
  if (load.state === 'error') return <div className="notice error">{load.message} <button className="act" onClick={reload}>Try again</button></div>;
  const labels: Record<string, string> = {
    users: 'Users', activeIncidents: 'Active SOS', incidentsLast7Days: 'SOS in last 7 days',
    pendingBloodRequests: 'Blood requests to review', pendingDonors: 'Donors to verify', openAbuseReports: 'Open abuse reports',
  };
  return (
    <div className="grid">
      {Object.entries(labels).map(([k, label]) => (
        <div className="card" key={k}><div className="stat">{load.data[k] ?? 0}</div>{label}</div>
      ))}
    </div>
  );
}

export function Incidents() {
  const [load, reload] = useLoad(() => call<Item[]>('adminIncidents', { limit: 50 }));
  const { run, busy, banner } = useAction(reload);
  return (
    <>
      <div className="notice">Locations are never shown here. This view is for moderation and legal holds only. SAFE KARACHI does not dispatch help.</div>
      {banner}
      <States load={load} empty="No SOS incidents." reload={reload}>
        {(rows) => (
          <table><thead><tr><th>Created</th><th>Type</th><th>Status</th><th>Location sent</th><th>Legal hold</th><th /></tr></thead>
            <tbody>{rows.map((r) => (
              <tr key={String(r.incidentId)}>
                <td>{when(r.createdAt as number)}</td><td>{String(r.incidentType)}</td><td>{String(r.status)}</td>
                <td>{r.locationAvailable ? 'Yes' : 'No'}</td><td>{r.legalHold ? 'Yes' : 'No'}</td>
                <td><button className="act" disabled={busy} onClick={() => {
                  const reason = window.prompt('Reason for changing the legal hold (required):');
                  if (reason) run(`${r.legalHold ? 'Release' : 'Place'} legal hold?`, { action: 'setLegalHold', incidentId: r.incidentId, hold: !r.legalHold, reason });
                }}>{r.legalHold ? 'Release hold' : 'Legal hold'}</button></td>
              </tr>))}</tbody></table>
        )}
      </States>
    </>
  );
}

export function Users() {
  const [load, reload] = useLoad(() => call<Item[]>('adminUsers', { limit: 50 }));
  const { run, busy, banner } = useAction(reload);
  return (
    <>
      <div className="notice">Suspension is a manual decision. Nothing is suspended automatically.</div>
      {banner}
      <States load={load} empty="No users." reload={reload}>
        {(rows) => (
          <table><thead><tr><th>Name</th><th>Status</th><th>Joined</th><th /></tr></thead>
            <tbody>{rows.map((u) => (
              <tr key={String(u.uid)}>
                <td>{String(u.displayName ?? '')}</td><td>{String(u.accountStatus)}</td><td>{when(u.createdAt as number)}</td>
                <td><button className="act" disabled={busy} onClick={() => {
                  const next = u.accountStatus === 'suspended' ? 'active' : 'suspended';
                  const reason = window.prompt(`Reason to set this account to ${next} (required):`);
                  if (reason) run(`Set account to ${next}?`, { action: 'setUserStatus', uid: u.uid, status: next, reason });
                }}>{u.accountStatus === 'suspended' ? 'Reactivate' : 'Suspend'}</button></td>
              </tr>))}</tbody></table>
        )}
      </States>
    </>
  );
}

export function Reports() {
  const [load, reload] = useLoad(queue('abuseReports'));
  const { run, busy, banner } = useAction(reload);
  return (
    <>{banner}
      <States load={load} empty="No open reports." reload={reload}>
        {(rows) => (
          <table><thead><tr><th>Reported</th><th>Target</th><th>Reason</th><th>Details</th><th /></tr></thead>
            <tbody>{rows.map((r) => (
              <tr key={String(r.id)}>
                <td>{when(r.createdAt as number)}</td><td>{String(r.targetType)} / {String(r.targetId)}</td><td>{String(r.reason)}</td><td>{String(r.details ?? '')}</td>
                <td>{(['reviewed', 'actioned', 'dismissed'] as const).map((s) => (
                  <button key={s} className="act" disabled={busy} onClick={() => run(`Mark report as ${s}?`, { action: 'reviewAbuseReport', reportId: r.id, status: s })}>{s}</button>
                ))}</td>
              </tr>))}</tbody></table>
        )}
      </States>
    </>
  );
}

export function BloodRequests() {
  const [load, reload] = useLoad(queue('bloodRequests'));
  const { run, busy, banner } = useAction(reload);
  return (
    <>
      <div className="notice">Approve only requests that look genuine. Approved requests become visible to all signed-in users (group, area, urgency and facility only).</div>
      {banner}
      <States load={load} empty="No requests waiting for review." reload={reload}>
        {(rows) => (
          <table><thead><tr><th>Submitted</th><th>Group</th><th>Area</th><th>Urgency</th><th>Facility</th><th /></tr></thead>
            <tbody>{rows.map((r) => (
              <tr key={String(r.id)}>
                <td>{when(r.createdAt as number)}</td><td>{String(r.bloodGroup)}</td><td>{String(r.area)}</td><td>{String(r.urgency)}</td><td>{String(r.facilityName ?? '—')}</td>
                <td>
                  <button className="act" disabled={busy} onClick={() => run('Approve this request?', { action: 'moderateBloodRequest', requestId: r.id, status: 'approved' })}>Approve</button>
                  <button className="act" disabled={busy} onClick={() => {
                    const note = window.prompt('Reason for rejecting (shared with the requester):') ?? '';
                    run('Reject this request?', { action: 'moderateBloodRequest', requestId: r.id, status: 'rejected', note });
                  }}>Reject</button>
                </td>
              </tr>))}</tbody></table>
        )}
      </States>
    </>
  );
}

export function Donors() {
  const [load, reload] = useLoad(queue('donors'));
  const { run, busy, banner } = useAction(reload);
  return (
    <>
      <div className="notice">Verify a donor only after checking them through your offline process. Verification does not mean medical suitability.</div>
      {banner}
      <States load={load} empty="No donors waiting for verification." reload={reload}>
        {(rows) => (
          <table><thead><tr><th>Updated</th><th>Group</th><th>Area</th><th /></tr></thead>
            <tbody>{rows.map((d) => (
              <tr key={String(d.donorUid)}>
                <td>{when(d.updatedAt as number)}</td><td>{String(d.bloodGroup)}</td><td>{String(d.area)}</td>
                <td>{(['verified', 'rejected', 'suspended'] as const).map((s) => (
                  <button key={s} className="act" disabled={busy} onClick={() => run(`Set donor to ${s}?`, { action: 'setDonorVerification', donorUid: d.donorUid, status: s })}>{s}</button>
                ))}</td>
              </tr>))}</tbody></table>
        )}
      </States>
    </>
  );
}

export function Directory() {
  const [load, reload] = useLoad(queue('directory'));
  const { run, busy, banner } = useAction(reload);
  const [form, setForm] = useState({ kind: 'service', name: '', phone: '', category: 'rescue', facilityType: 'hospital', address: '', area: '', verificationStatus: 'pending', source: '' });
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value });
  const submit = () => {
    const base = { name: form.name, phone: form.phone || undefined, verificationStatus: form.verificationStatus, source: form.source || undefined };
    const input = form.kind === 'service'
      ? { action: 'upsertEmergencyService', ...base, category: form.category }
      : { action: 'upsertFacility', ...base, facilityType: form.facilityType, address: form.address, area: form.area || undefined };
    run(`Save "${form.name}" as ${form.verificationStatus}?`, input);
  };
  return (
    <>
      <div className="notice">Mark an entry verified only after confirming it with an authoritative source (for example, calling the number or an official government page). Write down how you checked it in the source field.</div>
      {banner}
      <div className="card">
        <strong>Add entry</strong>
        <label>Kind</label><select value={form.kind} onChange={set('kind')}><option value="service">Emergency number</option><option value="facility">Medical facility</option></select>
        <label>Name</label><input value={form.name} onChange={set('name')} />
        <label>Phone</label><input value={form.phone} onChange={set('phone')} />
        {form.kind === 'service'
          ? (<><label>Category</label><select value={form.category} onChange={set('category')}>{['police', 'ambulance', 'fire', 'rescue', 'women_helpline', 'child_helpline', 'other'].map((c) => <option key={c}>{c}</option>)}</select></>)
          : (<><label>Type</label><select value={form.facilityType} onChange={set('facilityType')}>{['hospital', 'clinic', 'blood_bank', 'pharmacy', 'trauma_centre'].map((c) => <option key={c}>{c}</option>)}</select>
            <label>Address</label><input value={form.address} onChange={set('address')} /><label>Area</label><input value={form.area} onChange={set('area')} /></>)}
        <label>Verification</label><select value={form.verificationStatus} onChange={set('verificationStatus')}><option>pending</option><option>verified</option><option>rejected</option></select>
        <label>Source (required to verify)</label><input value={form.source} onChange={set('source')} size={60} />
        <div><button className="act" disabled={busy || !form.name} onClick={submit}>Save</button></div>
      </div>
      <States load={load} empty="The directory is empty." reload={reload}>
        {(rows) => (
          <table><thead><tr><th>Kind</th><th>Name</th><th>Phone</th><th>Status</th><th>Source</th><th>Last verified</th></tr></thead>
            <tbody>{rows.map((r) => (
              <tr key={`${r.kind}-${r.id}`}>
                <td>{String(r.kind)}</td><td>{String(r.name)}</td><td>{String(r.phone ?? '—')}</td>
                <td><span className={`chip ${r.verificationStatus === 'verified' ? 'ok' : 'warn'}`}>{String(r.verificationStatus)}</span></td>
                <td>{String(r.source ?? '—')}</td><td>{when(r.lastVerifiedAt as number)}</td>
              </tr>))}</tbody></table>
        )}
      </States>
    </>
  );
}

export function AuditLogs() {
  const [load, reload] = useLoad(queue('auditLogs'));
  return (
    <States load={load} empty="No audit entries." reload={reload}>
      {(rows) => (
        <table><thead><tr><th>Time</th><th>Action</th><th>By</th><th>Target</th></tr></thead>
          <tbody>{rows.map((r) => (
            <tr key={String(r.id)}><td>{when(r.createdAt as number)}</td><td>{String(r.action)}</td><td>{String(r.actorUid)}</td><td>{String(r.targetPath ?? '—')}</td></tr>
          ))}</tbody></table>
      )}
    </States>
  );
}

export function Roles({ myUid }: { myUid: string }) {
  const [load, reload] = useLoad(queue('adminRoles'));
  const { run, busy, banner } = useAction(reload);
  const [uid, setUid] = useState('');
  const [perms, setPerms] = useState<Permission[]>([]);
  const toggle = (p: Permission) => setPerms(perms.includes(p) ? perms.filter((x) => x !== p) : [...perms, p]);
  return (
    <>
      <div className="notice">Give each admin only the permissions they need. You cannot change your own role. Removing all permissions removes admin access.</div>
      {banner}
      <div className="card">
        <label>User ID</label><input value={uid} onChange={(e) => setUid(e.target.value.trim())} size={40} />
        <div>{ALL_PERMISSIONS.map((p) => (
          <label key={p} style={{ display: 'inline-block', marginRight: 12 }}><input type="checkbox" checked={perms.includes(p)} onChange={() => toggle(p)} /> {p}</label>
        ))}</div>
        <button className="act" disabled={busy || !uid || uid === myUid} onClick={() => run(`Set permissions for ${uid} to: ${perms.join(', ') || 'none (remove admin)'}?`, { action: 'setAdminRole', uid, permissions: perms })}>Save role</button>
      </div>
      <States load={load} empty="No active admins." reload={reload}>
        {(rows) => (
          <table><thead><tr><th>User ID</th><th>Permissions</th><th>Updated</th></tr></thead>
            <tbody>{rows.map((r) => (
              <tr key={String(r.uid)}><td>{String(r.uid)}</td><td>{(r.permissions as string[]).join(', ')}</td><td>{when(r.updatedAt as number)}</td></tr>
            ))}</tbody></table>
        )}
      </States>
    </>
  );
}
