import { useCallback, useEffect, useState } from "react";
import type { FormEvent } from "react";
import { errorMessage } from "./api.ts";
import type { Applicant, Purpose, Request, User } from "./types.ts";

type Invitation = {
  id: string;
  email: string;
  status: "Pending" | "Completed" | "Expired" | "Revoked";
  expiresAt: string;
};
type SampleDocument = { id: string; purpose: Purpose; reference: string; createdAt: string };
type Selection = { applicantId: string; purpose: Purpose; request: Request };

function useDocuments({ applicantId, purpose, request }: Selection) {
  const selection = applicantId + "/" + purpose;
  const [revision, setRevision] = useState(0);
  const [result, setResult] = useState<{ selection: string; documents: SampleDocument[]; error?: string }>();
  useEffect(() => {
    if (!applicantId) return;
    const abort = new AbortController();
    const params = new URLSearchParams({ applicantId, purpose });
    void request<SampleDocument[]>("/api/intake/documents?" + params, { signal: abort.signal })
      .then(documents => {
        if (!abort.signal.aborted) setResult({ selection, documents });
      })
      .catch(failure => {
        if (!abort.signal.aborted) setResult({ selection, documents: [], error: errorMessage(failure) });
      });
    return () => abort.abort();
  }, [applicantId, purpose, request, selection, revision]);
  return {
    result: result?.selection === selection ? result : undefined,
    reload: () => setRevision(value => value + 1),
  };
}

export function EvidencePicker(props: Selection & { onSelect: (reference: string) => void }) {
  const { result, reload } = useDocuments(props);
  if (result?.error) {
    return <p role="alert">{result.error} <button type="button" className="text-button" onClick={reload}>Reload sample files</button></p>;
  }
  const file = result?.documents[0];
  if (!file) return null;
  return (
    <div className="reference-notice">
      <div>
        <p>A sample authorization file is on record for this applicant and purpose.</p>
        <button type="button" className="text-button" onClick={() => props.onSelect(file.reference)}>Use sample file reference</button>
      </div>
    </div>
  );
}

function SampleFiles({ applicants, request }: { applicants: Applicant[]; request: Request }) {
  const [applicantId, setApplicantId] = useState("");
  const [purpose, setPurpose] = useState<Purpose>("EMPLOYMENT");
  const [file, setFile] = useState<File | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [saved, setSaved] = useState("");
  const { result, reload } = useDocuments({ applicantId, purpose, request });
  function resetFeedback() {
    setSaved("");
    setError("");
  }
  async function upload(event: FormEvent) {
    event.preventDefault();
    if (!applicantId || !file || busy) return;
    resetFeedback();
    if (file.size > 6144 || file.size === 0) {
      setError("Choose the sample authorization PDF provided here.");
      return;
    }
    setBusy(true);
    try {
      const bytes = new Uint8Array(await file.arrayBuffer());
      const contents = btoa(String.fromCharCode(...bytes));
      const doc = await request<SampleDocument>("/api/intake/documents", {
        method: "POST", body: { applicantId, purpose, contents },
      });
      setSaved("Sample file saved. Reference " + doc.reference);
      reload();
    } catch (failure) {
      setError(errorMessage(failure));
    } finally {
      setBusy(false);
    }
  }
  return (
    <section className="panel wizard-panel">
      <h2>Sample authorization files</h2>
      <p className="muted">Download the fictional signed PDF, then upload it for an applicant and screening purpose. Only the supplied sample file is accepted.</p>
      <p><a className="table-link" href="/api/intake/sample" download>Download sample PDF</a></p>
      <form className="form-stack" onSubmit={upload}>
        <label>Applicant
          <select required value={applicantId} disabled={busy} onChange={event => { setApplicantId(event.target.value); resetFeedback(); }}>
            <option value="">Choose an applicant</option>
            {applicants.map(item => <option key={item.id} value={item.id}>{item.firstName} {item.lastName} ({item.email})</option>)}
          </select>
        </label>
        <label>Screening purpose
          <select value={purpose} disabled={busy} onChange={event => { setPurpose(event.target.value as Purpose); resetFeedback(); }}>
            <option value="EMPLOYMENT">Employment</option><option value="TENANT">Tenant</option>
          </select>
        </label>
        <label>Sample authorization PDF
          <input type="file" accept="application/pdf,.pdf" required disabled={busy}
            onChange={event => { setFile(event.target.files?.[0] ?? null); resetFeedback(); }} />
        </label>
        <button className="button primary" disabled={busy || !file || !applicantId}>{busy ? "Saving…" : "Save sample file"}</button>
      </form>
      {error && <p role="alert">{error}</p>}
      {saved && <p role="status">{saved}</p>}
      {result?.error && <p role="alert">{result.error} <button className="text-button" onClick={reload}>Reload sample files</button></p>}
      {result?.documents.map(doc => (
        <p key={doc.id}><a className="table-link" href={"/api/intake/documents/" + doc.id + "/file"} download>Download saved file</a>
          {" · "}{new Date(doc.createdAt).toLocaleString()}</p>
      ))}
    </section>
  );
}

export function Intake({ request, user }: { request: Request; user: User }) {
  const admin = user.role === "CLIENT_ADMIN";
  const [invitations, setInvitations] = useState<Invitation[]>([]);
  const [applicants, setApplicants] = useState<Applicant[]>([]);
  const [link, setLink] = useState<{ email: string; href: string }>();
  const [email, setEmail] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(true);
  const [revision, setRevision] = useState(0);
  const refresh = useCallback(() => setRevision(value => value + 1), []);
  useEffect(() => {
    if (!admin) return;
    const abort = new AbortController();
    setLoading(true);
    void Promise.all([
      request<Invitation[]>("/api/intake/invitations", { signal: abort.signal }),
      request<Applicant[]>("/api/applicants", { signal: abort.signal }),
    ]).then(([invites, people]) => {
      if (abort.signal.aborted) return;
      setInvitations(invites);
      setLink(current => current && invites.some(item => item.email === current.email && item.status !== "Pending") ? undefined : current);
      setApplicants(people);
      setError("");
    }).catch(failure => {
      if (!abort.signal.aborted) setError(errorMessage(failure));
    }).finally(() => {
      if (!abort.signal.aborted) setLoading(false);
    });
    return () => abort.abort();
  }, [admin, request, revision]);
  if (!admin) return <p role="alert">Applicant intake requires a sandbox administrator.</p>;

  async function issue(event: FormEvent) {
    event.preventDefault();
    if (busy) return;
    setBusy(true);
    setError("");
    setLink(undefined);
    try {
      const data = await request<{ token: string }>("/api/intake/invitations", { method: "POST", body: { email } });
      const href = new URL(window.location.href);
      href.hash = "intake/" + data.token;
      setLink({ email: email.trim().toLowerCase(), href: href.toString() });
      setEmail("");
      refresh();
    } catch (failure) {
      setError(errorMessage(failure));
    } finally {
      setBusy(false);
    }
  }
  async function revoke(invite: Invitation) {
    if (busy) return;
    setBusy(true);
    setError("");
    try {
      await request<void>("/api/intake/invitations/" + invite.id + "/revoke", { method: "POST" });
      if (link?.email === invite.email) setLink(undefined);
      refresh();
    } catch (failure) {
      setError(errorMessage(failure));
    } finally {
      setBusy(false);
    }
  }

  return (
    <>
      <div className="page-heading"><div><h1>Applicant intake</h1><p className="muted">Local sandbox invitations and fictional authorization files.</p></div>
        <button type="button" className="button secondary" disabled={loading || busy} onClick={refresh}>Refresh intake</button>
      </div>
      {error && <p className="notice notice-error" role="alert">{error}</p>}
      <section className="panel wizard-panel">
        <h2>Applicant invitations</h2>
        <p className="muted">Create a link for the local applicant form. It expires in 24 hours. Issuing a new link for the same email replaces its open link.</p>
        <form className="form-stack" onSubmit={issue}>
          <label>Fictional applicant email
            <input type="email" placeholder="applicant@example.invalid" maxLength={254} required
              value={email} disabled={busy} onChange={event => setEmail(event.target.value)} />
          </label>
          <button className="button primary" disabled={busy}>Create invitation</button>
        </form>
        {link &&
          <div className="notice notice-info" role="status"><div>
            <p>Local link for {link.email}. Open it in a new tab or copy it for testing on this computer. No email was sent.</p>
            <a className="table-link" href={link.href} target="_blank" rel="noreferrer">Open applicant form</a>
          </div></div>}
        {loading ? <p role="status">Loading intake…</p> : invitations.length > 0 ? (
          <div className="table-scroll"><table>
            <thead><tr><th>Email</th><th>Status</th><th>Expires</th><th>Action</th></tr></thead>
            <tbody>{invitations.map(invite => <tr key={invite.id}>
              <td>{invite.email}</td><td>{invite.status}</td><td>{new Date(invite.expiresAt).toLocaleString()}</td>
              <td>{invite.status === "Pending" && <button className="text-button" disabled={busy} onClick={() => void revoke(invite)}>Revoke</button>}</td>
            </tr>)}</tbody>
          </table></div>
        ) : <p>No applicant invitations yet.</p>}
      </section>
      <SampleFiles applicants={applicants} request={request} />
    </>
  );
}

export function PublicIntake({ token, request }: { token: string; request: Request }) {
  const [firstName, setFirst] = useState("");
  const [lastName, setLast] = useState("");
  const [saved, setSaved] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  async function complete(event: FormEvent) {
    event.preventDefault();
    if (busy || saved) return;
    setBusy(true);
    setError("");
    try {
      await request<void>("/api/intake/public/complete", {
        method: "POST", body: { token, firstName: firstName.trim(), lastName: lastName.trim() },
      });
      setSaved(true);
      window.history.replaceState(null, "", window.location.pathname + window.location.search);
    } catch (failure) {
      setError(errorMessage(failure));
    } finally {
      setBusy(false);
    }
  }
  return (
    <main className="main-content">
      <div className="page-heading"><div><h1>Applicant form</h1><p className="muted">Verifi local sandbox</p></div></div>
      <section className="panel wizard-panel">
        {saved ? <div role="status"><h2>Applicant details saved</h2><p>The organization can now select this fictional applicant in a screening request.</p></div> :
          <form className="form-stack" onSubmit={complete}>
            <p>Enter a fictional first and last name. This invitation supplies the applicant email.</p>
            <label>First name<input maxLength={100} required disabled={busy} value={firstName} onChange={event => setFirst(event.target.value)} /></label>
            <label>Last name<input maxLength={100} required disabled={busy} value={lastName} onChange={event => setLast(event.target.value)} /></label>
            {error && <p role="alert">{error}</p>}
            <button className="button primary" disabled={busy || !firstName.trim() || !lastName.trim()}>Submit applicant details</button>
          </form>}
      </section>
    </main>
  );
}
