import { useCallback, useEffect, useState } from "react";
import type { FormEvent } from "react";
import { errorMessage } from "./api.ts";
import { Loading, Notice } from "./App.tsx";
import type { Request, User } from "./types.ts";

interface Member {
  id: string;
  displayName: string;
  email: string;
  role: User["role"];
  enabled: boolean;
  managed: boolean;
}

interface DemoPackage {
  id: string;
  name: string;
  purpose: "EMPLOYMENT" | "TENANT";
  assigned: boolean;
}

export function CompanyAdmin({ request, user, section }: {
  request: Request;
  user: User;
  section: "users" | "packages";
}) {
  if (user.role !== "CLIENT_ADMIN") return <Notice>Administrator access is required.</Notice>;
  return section === "users"
    ? <CompanyUsers key={user.id} request={request} />
    : <PackageAssignments key={user.id} request={request} />;
}

function useAdminList<T>(request: Request, path: string) {
  const [rows, setRows] = useState<T[]>([]);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");
  const [message, setMessage] = useState("");
  const [revision, setRevision] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError("");
    request<T[]>(path, { signal: controller.signal })
      .then((items) => { if (!controller.signal.aborted) setRows(items); })
      .catch((failure) => { if (!controller.signal.aborted) setError(errorMessage(failure)); })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [path, request, revision]);

  const refresh = useCallback(() => setRevision(value => value + 1), []);

  async function save(action: () => Promise<void>, confirmation: string) {
    if (saving || loading) return;
    setSaving(true);
    setError("");
    setMessage("");
    try {
      await action();
      setMessage(confirmation);
      refresh();
    } catch (failure) {
      setError(errorMessage(failure));
    } finally {
      setSaving(false);
    }
  }
  return { rows, loading, busy: saving || loading, error, message, refresh, save };
}

function CompanyUsers({ request }: { request: Request }) {
  const list = useAdminList<Member>(request, "/api/company-admin/users");
  const [name, setName] = useState("");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");

  function submit(event: FormEvent) {
    event.preventDefault();
    void list.save(async () => {
      await request<Member>("/api/company-admin/users", {
        method: "POST", body: { displayName: name.trim(), email: email.trim(), password },
      });
      setName("");
      setEmail("");
      setPassword("");
    }, "Demo member created. They can sign in here with the email and password you provided.");
  }

  return <>
    <div className="page-heading"><div><h1>Company users</h1>
      <p className="muted">Manage demo members who can prepare screening requests for your company.</p>
    </div></div>
    {list.error && <Notice>{list.error}</Notice>}
    {list.message && <Notice kind="success">{list.message}</Notice>}
    <section className="panel order-panel">
      <div className="panel-toolbar"><h2>Users</h2>
        <button className="button quiet" disabled={list.busy} onClick={list.refresh}>Refresh users</button>
      </div>
      {list.loading ? <Loading>Loading company users.</Loading> : <div className="table-scroll">
        <table><thead><tr><th>Name</th><th>Email</th><th>Role</th><th>Access</th><th>Action</th></tr></thead>
          <tbody>{list.rows.map(member => <tr key={member.id}>
            <td>{member.displayName}</td><td>{member.email}</td>
            <td>{member.role === "CLIENT_ADMIN" ? "Client administrator" : "Member"}</td>
            <td>{member.enabled ? "Enabled" : "Disabled"}</td>
            <td>{member.managed && <button className="button secondary" disabled={list.busy}
              onClick={() => void list.save(
                () => request<void>("/api/company-admin/users/" + member.id + "/status", {
                  method: "POST", body: { enabled: !member.enabled },
                }), member.displayName + (member.enabled ? " has been disabled." : " has been enabled."))}>
              {member.enabled ? "Disable" : "Enable"}
            </button>}</td>
          </tr>)}</tbody>
        </table></div>}
    </section>
    <section className="panel wizard-panel">
      <h2>Create a demo member</h2>
      <form className="form-stack" onSubmit={submit}>
        <div className="form-columns">
          <label>Display name<input required maxLength={120} value={name} disabled={list.busy}
            onChange={event => setName(event.target.value)} /></label>
          <label>Demo email address<input required type="email" autoComplete="off" maxLength={254}
            placeholder="member@example.invalid" value={email} disabled={list.busy}
            onChange={event => setEmail(event.target.value)} /></label>
        </div>
        <label>Demo password<input type="password" required autoComplete="new-password" maxLength={72}
          value={password} disabled={list.busy} onChange={event => setPassword(event.target.value)} /></label>
        <p className="field-hint">Use a fictional address ending in @example.invalid and a demo password of 12–72 UTF-8 bytes. Give these credentials to the person testing the member role.</p>
        <div className="wizard-actions"><button type="submit" className="button primary"
          disabled={list.busy || !name.trim()}>Create demo member</button></div>
      </form>
    </section>
  </>;
}

function PackageAssignments({ request }: { request: Request }) {
  const list = useAdminList<DemoPackage>(request, "/api/company-admin/packages");
  return <>
    <div className="page-heading"><div><h1>Package assignments</h1>
      <p className="muted">Choose which demo packages staff can select for a new request.</p>
    </div></div>
    {list.error && <Notice>{list.error}</Notice>}
    {list.message && <Notice kind="success">{list.message}</Notice>}
    <section className="panel order-panel">
      <div className="panel-toolbar"><h2>Demo packages</h2>
        <button className="button quiet" disabled={list.busy} onClick={list.refresh}>Refresh packages</button>
      </div>
      {list.loading ? <Loading>Loading package assignments.</Loading> : list.rows.length ? <div className="table-scroll">
        <table><thead><tr><th>Package</th><th>Purpose</th><th>Availability</th><th>Action</th></tr></thead>
          <tbody>{list.rows.map(item => <tr key={item.id}>
            <td>{item.name}</td><td>{item.purpose === "EMPLOYMENT" ? "Employment" : "Tenant"}</td>
            <td>{item.assigned ? "Assigned" : "Unassigned"}</td>
            <td><button className="button secondary" disabled={list.busy} onClick={() => void list.save(
              () => request<void>("/api/company-admin/packages/" + item.id + "/assignment", {
                method: "POST", body: { assigned: !item.assigned },
              }), item.name + (item.assigned ? " unassigned." : " assigned."))}>
              {item.assigned ? "Unassign" : "Assign"}
            </button></td>
          </tr>)}</tbody>
        </table></div> : !list.error && <div className="empty-state"><p>No demo packages are available.</p></div>}
    </section>
  </>;
}
