import { useEffect, useRef, useState } from "react";
import { errorMessage } from "./api.ts";
import type { Request, User } from "./types.ts";

type Section = "provider" | "reports" | "billing";

interface SimulationOrder {
  orderId: string;
  applicantName: string;
  packageName: string;
  submittedAt: string | null;
  completedAt: string | null;
}

interface SampleReport {
  orderId: string;
  completedAt: string;
  result: string;
  description: string;
}

interface Props {
  request: Request;
  user: User;
  section: Section;
}

const endpoint = "/api/sandbox/provider/orders";
const sections = {
  provider: {
    title: "Provider simulation",
    description: "Run a local submission and completion for a queued order. Each order stays in the local screening queue.",
    empty: "Queue a screening request to start a simulation.",
  },
  reports: {
    title: "Sample reports",
    description: "Completed simulations have a sample report with a fixed test result.",
    empty: "Complete a provider simulation to see its sample report.",
  },
  billing: {
    title: "Billing preview",
    description: "Each local simulated submission appears once. All entries are free.",
    empty: "Simulate a submission to see its billing entry.",
  },
};

function formatTime(value: string) {
  return new Date(value).toLocaleString();
}

export function Simulation({ request, user, section }: Props) {
  if (user.role !== "CLIENT_ADMIN") {
    return <p role="alert">This area requires a local client administrator.</p>;
  }
  return <SimulationPage key={[user.organizationId, user.id, section].join("/")} request={request} section={section} />;
}

function SimulationPage({ request, section }: Pick<Props, "request" | "section">) {
  const [orders, setOrders] = useState<SimulationOrder[]>([]);
  const [report, setReport] = useState<SampleReport | null>(null);
  const [revision, setRevision] = useState(0);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [listAvailable, setListAvailable] = useState(false);
  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError("");
    setListAvailable(false);
    setReport(null);
    request<SimulationOrder[]>(endpoint, { signal: controller.signal })
      .then((items) => {
        if (!controller.signal.aborted) {
          setOrders(items);
          setListAvailable(true);
        }
      })
      .catch((failure: unknown) => {
        if (!controller.signal.aborted) setError(errorMessage(failure));
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, [request, revision]);

  async function perform(orderId: string, action: "submit" | "complete" | "report") {
    setError("");
    setBusy(true);
    try {
      const url = endpoint + "/" + orderId + "/" + action;
      if (action === "report") {
        setReport(await request<SampleReport>(url));
      } else {
        const updated = await request<SimulationOrder>(url, { method: "POST" });
        setOrders((previous) => previous.map((item) => item.orderId === orderId ? updated : item));
      }
    } catch (failure) {
      setError(errorMessage(failure));
    } finally {
      setBusy(false);
    }
  }

  const content = sections[section];
  const visible = orders.filter((item) => section === "reports" ? item.completedAt : section === "billing" ? item.submittedAt : true);

  return (
    <>
      <div className="page-heading">
        <div><h1>{content.title}</h1><p className="muted">{content.description}</p></div>
        <button className="button secondary" disabled={busy || loading} onClick={() => setRevision((n) => n + 1)}>Refresh</button>
      </div>
      {error && <p className="notice notice-error" role="alert">{error}</p>}
      {loading && <p role="status">Loading orders.</p>}
      {!loading && listAvailable && (
        <section className="panel order-panel">
          <div className="panel-toolbar"><h2>{section === "billing" ? "Simulated billing entries" : section === "reports" ? "Completed simulations" : "Local orders"}</h2></div>
          {visible.length === 0 ? (
            <div className="empty-state">
              <p>{content.empty}</p>
              {section === "provider" ? <a className="button secondary" href="#new-request">New screening request</a>
                : <a className="button secondary" href="#provider">Open provider simulation</a>}
            </div>
          ) : (
            <div className="table-scroll">
              <table>
                <thead><tr>
                  <th scope="col">Applicant</th><th scope="col">Package</th>
                  <th scope="col">{section === "provider" ? "Simulation status" : section === "reports" ? "Completed" : "Submitted"}</th>
                  <th scope="col">{section === "billing" ? "Amount" : "Action"}</th>
                </tr></thead>
                <tbody>{visible.map((item) => (
                  <tr key={item.orderId}>
                    <td>{item.applicantName}<br /><small className="muted">Order {item.orderId}</small></td>
                    <td>{item.packageName}</td>
                    {section === "billing" && item.submittedAt && <>
                      <td>{formatTime(item.submittedAt)}</td><td>No charge</td>
                    </>}
                    {section === "reports" && item.completedAt && <>
                      <td>{formatTime(item.completedAt)}</td>
                      <td><button className="text-button" disabled={busy} onClick={() => void perform(item.orderId, "report")}>Open sample report</button></td>
                    </>}
                    {section === "provider" && <>
                      <td>{item.completedAt ? "Simulation complete" : item.submittedAt ? "Simulated processing" : "Ready to simulate"}</td>
                      <td>{item.completedAt ? <a className="text-button" href="#reports">Sample reports</a> :
                        <button className="button secondary" disabled={busy} onClick={() => void perform(item.orderId, item.submittedAt ? "complete" : "submit")}>
                          {item.submittedAt ? "Complete simulation" : "Simulate submission"}
                        </button>}
                      </td>
                    </>}
                  </tr>
                ))}</tbody>
              </table>
            </div>
          )}
        </section>
      )}
      {report && <ReportDialog report={report} onClose={() => setReport(null)} />}
    </>
  );
}


function ReportDialog({ report, onClose }: { report: SampleReport; onClose: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    dialog.current?.showModal();
  }, []);

  return (
    <dialog ref={dialog} className="detail-dialog" aria-labelledby="sample-report-title" onCancel={onClose} onClose={onClose}>
      <h2 id="sample-report-title">Sample report</h2>
      <dl className="review-list">
        <div><dt>Order reference</dt><dd>{report.orderId}</dd></div>
        <div><dt>Completed</dt><dd>{formatTime(report.completedAt)}</dd></div>
        <div><dt>Sample result</dt><dd>{report.result}</dd></div>
      </dl>
      <p className="muted">{report.description}</p>
      <button className="button secondary full" onClick={onClose}>Close report</button>
    </dialog>
  );
}
