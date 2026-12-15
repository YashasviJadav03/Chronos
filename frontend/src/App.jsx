import React, { useCallback, useEffect, useRef, useState } from 'react';
import DagGraph from './components/DagGraph.jsx';

const NAV_ITEMS = [
  'Overview',
  'Definitions',
  'Runs',
  'Run Detail',
  'Workers',
  'Chaos Lab',
  'Settings',
];

const DEFAULT_ORDER_JSON = JSON.stringify(
  {
    name: 'order',
    version: 1,
    nodes: [
      { id: 'reserve', type: 'inventory.reserve', dependsOn: [], compensate: 'inventory.release' },
      { id: 'charge', type: 'payment.charge', dependsOn: ['reserve'], compensate: 'payment.refund' },
      { id: 'approval', type: 'signal.wait', dependsOn: ['charge'], signal: 'approve' },
      { id: 'ship', type: 'shipping.create', dependsOn: ['approval'] },
      { id: 'notify', type: 'email.send', dependsOn: ['ship'] },
    ],
  },
  null,
  2
);

function getRunIdFromUrl() {
  const params = new URLSearchParams(window.location.search);
  return params.get('runId') || '';
}

function setRunIdInUrl(runId) {
  const url = new URL(window.location.href);
  if (runId) {
    url.searchParams.set('runId', runId);
  } else {
    url.searchParams.delete('runId');
  }
  window.history.replaceState({}, '', url);
}

export default function App() {
  const initialRunId = getRunIdFromUrl();
  const [activeTab, setActiveTab] = useState(initialRunId ? 'Run Detail' : 'Overview');
  const [health, setHealth] = useState({ status: 'CHECKING', details: null });
  const [banner, setBanner] = useState(null);

  // Overview
  const [overview, setOverview] = useState(null);

  // Definitions
  const [definitions, setDefinitions] = useState([]);
  const [defJson, setDefJson] = useState(DEFAULT_ORDER_JSON);
  const [defError, setDefError] = useState(null);

  // Runs list & Create Run
  const [runs, setRuns] = useState([]);
  const [nextCursor, setNextCursor] = useState(null);
  const [statusFilter, setStatusFilter] = useState('');
  const [startDefName, setStartDefName] = useState('order');
  const [startDefVer, setStartDefVer] = useState(1);
  const [startKey, setStartKey] = useState(() => `ui-run-${Date.now()}`);
  const [failShipping, setFailShipping] = useState(false);

  // Run Detail + SSE
  const [selectedRunId, setSelectedRunId] = useState(initialRunId);
  const [runDetail, setRunDetail] = useState(null);
  const [runDefNodes, setRunDefNodes] = useState([]);
  const [events, setEvents] = useState([]);
  const [attempts, setAttempts] = useState([]);
  const [signalName, setSignalName] = useState('approve');
  const [loadingDetail, setLoadingDetail] = useState(false);
  const lastSeqRef = useRef(0);

  // Workers & Chaos Lab
  const [workers, setWorkers] = useState([]);
  const [demoWorkerStatus, setDemoWorkerStatus] = useState({ running: false, crashOnNextPayment: false });

  const refreshHealth = useCallback(() => {
    fetch('/actuator/health')
      .then((r) => r.json())
      .then((d) => setHealth({ status: d.status || 'UNKNOWN', details: d.components || null }))
      .catch(() => setHealth({ status: 'OFFLINE', details: null }));
  }, []);

  const loadOverview = useCallback(async () => {
    const res = await fetch('/api/v1/overview');
    if (res.ok) setOverview(await res.json());
  }, []);

  const loadDefinitions = useCallback(async () => {
    const res = await fetch('/api/v1/definitions');
    if (res.ok) setDefinitions(await res.json());
  }, []);

  const loadRuns = useCallback(async (cursor = '') => {
    const q = new URLSearchParams({ limit: '20' });
    if (statusFilter) q.set('status', statusFilter);
    if (cursor) q.set('cursor', cursor);
    const res = await fetch(`/api/v1/runs?${q.toString()}`);
    if (res.ok) {
      const data = await res.json();
      setRuns(data.items || []);
      setNextCursor(data.nextCursor || null);
    }
  }, [statusFilter]);

  const loadWorkers = useCallback(async () => {
    const res = await fetch('/api/v1/workers');
    if (res.ok) setWorkers(await res.json());
  }, []);

  const loadDemoWorkerStatus = useCallback(async () => {
    const res = await fetch('/api/v1/demo/worker/status');
    if (res.ok) setDemoWorkerStatus(await res.json());
  }, []);

  const loadRunDetail = useCallback(async (runId) => {
    if (!runId) return;
    setLoadingDetail(true);
    try {
      const [detailRes, eventsRes, attemptsRes] = await Promise.all([
        fetch(`/api/v1/runs/${runId}`),
        fetch(`/api/v1/runs/${runId}/events?afterSeq=0`),
        fetch(`/api/v1/runs/${runId}/attempts`),
      ]);
      if (detailRes.ok) {
        const d = await detailRes.json();
        setRunDetail(d);
        const defRes = await fetch(`/api/v1/definitions/${d.run.definitionId}`);
        if (defRes.ok) {
          const defData = await defRes.json();
          setRunDefNodes(defData.definition?.nodes || []);
        }
      }
      if (eventsRes.ok) {
        const evs = await eventsRes.json();
        setEvents(evs);
        lastSeqRef.current = evs.length ? evs[evs.length - 1].seq : 0;
      }
      if (attemptsRes.ok) {
        setAttempts(await attemptsRes.json());
      }
    } finally {
      setLoadingDetail(false);
    }
  }, []);

  useEffect(() => {
    refreshHealth();
    loadOverview();
    loadDefinitions();
    loadRuns();
    loadWorkers();
    loadDemoWorkerStatus();
  }, [refreshHealth, loadOverview, loadDefinitions, loadRuns, loadWorkers, loadDemoWorkerStatus]);

  useEffect(() => {
    if (selectedRunId) {
      setRunIdInUrl(selectedRunId);
      loadRunDetail(selectedRunId);
    }
  }, [selectedRunId, loadRunDetail]);

  // SSE subscription with sequence-based reconnect
  useEffect(() => {
    if (!selectedRunId || activeTab !== 'Run Detail') return;
    let es = null;
    let closed = false;

    const connect = () => {
      if (closed) return;
      es = new EventSource(`/api/v1/runs/${selectedRunId}/stream?afterSeq=${lastSeqRef.current}`);
      es.addEventListener('workflow_event', (e) => {
        try {
          const ev = JSON.parse(e.data);
          lastSeqRef.current = Math.max(lastSeqRef.current, ev.seq);
          setEvents((prev) => (prev.some((x) => x.seq === ev.seq) ? prev : [...prev, ev]));
          loadRunDetail(selectedRunId);
        } catch {
          // ignore parse errors
        }
      });
      es.addEventListener('run_terminal', () => {
        loadRunDetail(selectedRunId);
        es.close();
      });
      es.onerror = async () => {
        es.close();
        if (closed) return;
        // Fetch missed events before resuming SSE
        const res = await fetch(`/api/v1/runs/${selectedRunId}/events?afterSeq=${lastSeqRef.current}`);
        if (res.ok) {
          const missed = await res.json();
          if (missed.length) {
            lastSeqRef.current = missed[missed.length - 1].seq;
            setEvents((prev) => {
              const seen = new Set(prev.map((x) => x.seq));
              return [...prev, ...missed.filter((m) => !seen.has(m.seq))];
            });
          }
        }
        setTimeout(connect, 1500);
      };
    };

    connect();
    return () => {
      closed = true;
      if (es) es.close();
    };
  }, [selectedRunId, activeTab, loadRunDetail]);

  const handleRegisterDefinition = async () => {
    setDefError(null);
    try {
      const parsed = JSON.parse(defJson);
      const res = await fetch('/api/v1/definitions', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(parsed),
      });
      const data = await res.json();
      if (!res.ok) {
        setDefError(`${data.message || 'Validation failed'} ${(data.details || []).join('; ')}`);
        return;
      }
      setBanner({ type: 'ok', text: `Registered ${data.name} v${data.version}` });
      await loadDefinitions();
    } catch (err) {
      setDefError(err.message);
    }
  };

  const handleStartRun = async (e) => {
    e?.preventDefault();
    const res = await fetch('/api/v1/runs', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'Idempotency-Key': startKey || `ui-${Date.now()}`,
      },
      body: JSON.stringify({
        definitionName: startDefName,
        definitionVersion: Number(startDefVer),
        input: { orderId: `ord-${Date.now()}`, failShipping },
      }),
    });
    const data = await res.json();
    if (!res.ok) {
      setBanner({ type: 'err', text: data.message || 'Failed to start run' });
      return;
    }
    setStartKey(`ui-run-${Date.now()}`);
    setSelectedRunId(data.runId);
    setActiveTab('Run Detail');
    setBanner({ type: 'ok', text: `Started run ${data.runId}` });
    loadRuns();
    loadOverview();
  };

  const handleSendSignal = async () => {
    if (!selectedRunId) return;
    const res = await fetch(`/api/v1/runs/${selectedRunId}/signals`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        signalName,
        dedupeKey: `ui-${selectedRunId}-${signalName}-${Date.now()}`,
        payload: { approvedBy: 'ui-operator' },
      }),
    });
    if (res.ok) {
      setBanner({ type: 'ok', text: `Signal "${signalName}" sent` });
      await loadRunDetail(selectedRunId);
    }
  };

  const handleCancelRun = async () => {
    if (!selectedRunId) return;
    const res = await fetch(`/api/v1/runs/${selectedRunId}/cancel`, { method: 'POST' });
    if (res.ok) {
      setBanner({ type: 'ok', text: 'Cancellation requested' });
      await loadRunDetail(selectedRunId);
    }
  };

  const handleSeedAndStartWorker = async () => {
    await fetch('/api/v1/demo/seed-order', { method: 'POST' });
    await fetch('/api/v1/demo/worker/start', { method: 'POST' });
    await Promise.all([loadDefinitions(), loadDemoWorkerStatus(), loadWorkers()]);
    setBanner({ type: 'ok', text: 'Order v1 seeded & local demo worker started' });
  };

  let previewNodes = [];
  try {
    previewNodes = JSON.parse(defJson).nodes || [];
  } catch {
    previewNodes = [];
  }

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand">
          <span className="brand-mark">C</span>
          <div>
            <h1>Chronos</h1>
            <p className="subtitle">Distributed Durable Execution &amp; Saga Engine</p>
          </div>
        </div>
        <div className={`health-pill health-${health.status.toLowerCase()}`}>
          API: {health.status}
          {health.details?.db?.status ? ` (DB: ${health.details.db.status})` : ''}
        </div>
      </header>

      <nav className="nav-bar" aria-label="Primary navigation">
        {NAV_ITEMS.map((item) => (
          <button
            key={item}
            type="button"
            className={`nav-btn ${activeTab === item ? 'active' : ''}`}
            onClick={() => setActiveTab(item)}
          >
            {item}
          </button>
        ))}
      </nav>

      {banner && (
        <div className={`banner banner-${banner.type}`} role="status">
          <span>{banner.text}</span>
          <button type="button" className="link-btn" onClick={() => setBanner(null)}>
            Dismiss
          </button>
        </div>
      )}

      <main className="content">
        {activeTab === 'Overview' && (
          <section className="card">
            <div className="card-header">
              <h2>Cluster Overview</h2>
              <button type="button" className="btn" onClick={loadOverview}>
                Refresh
              </button>
            </div>
            {!overview ? (
              <p className="muted">Loading overview metrics...</p>
            ) : (
              <div className="kpi-grid">
                <div className="kpi"><span>Total Runs</span><strong>{overview.totalRuns}</strong></div>
                <div className="kpi"><span>Active Runs</span><strong>{overview.activeRuns}</strong></div>
                <div className="kpi"><span>Succeeded</span><strong>{overview.succeededRuns}</strong></div>
                <div className="kpi"><span>Compensated</span><strong>{overview.compensatedRuns}</strong></div>
                <div className="kpi"><span>Failed</span><strong>{overview.failedRuns}</strong></div>
                <div className="kpi"><span>p95 Duration</span><strong>{overview.p95DurationMs} ms</strong></div>
              </div>
            )}
          </section>
        )}

        {activeTab === 'Definitions' && (
          <section className="card">
            <div className="card-header">
              <h2>Workflow Definitions</h2>
              <button type="button" className="btn" onClick={handleRegisterDefinition}>
                Register Definition
              </button>
            </div>
            {defError && <div className="banner banner-err">{defError}</div>}
            <div className="split-grid">
              <div>
                <label htmlFor="def-editor" className="field-label">JSON Definition</label>
                <textarea
                  id="def-editor"
                  className="code-editor"
                  rows={16}
                  value={defJson}
                  onChange={(e) => setDefJson(e.target.value)}
                />
              </div>
              <div>
                <span className="field-label">DAG Preview</span>
                <DagGraph nodes={previewNodes} />
              </div>
            </div>
            <h3>Registered Definitions</h3>
            {definitions.length === 0 ? (
              <p className="muted">No definitions registered yet.</p>
            ) : (
              <ul className="list">
                {definitions.map((d) => (
                  <li key={d.id}>
                    <strong>{d.name}</strong> v{d.version} <span className="muted">({d.id})</span>
                  </li>
                ))}
              </ul>
            )}
          </section>
        )}

        {activeTab === 'Runs' && (
          <section className="card">
            <h2>Start &amp; Inspect Runs</h2>
            <form className="inline-form" onSubmit={handleStartRun}>
              <input
                aria-label="Definition name"
                value={startDefName}
                onChange={(e) => setStartDefName(e.target.value)}
                placeholder="Definition name"
              />
              <input
                aria-label="Definition version"
                type="number"
                min="1"
                value={startDefVer}
                onChange={(e) => setStartDefVer(e.target.value)}
                style={{ width: 80 }}
              />
              <input
                aria-label="Idempotency key"
                value={startKey}
                onChange={(e) => setStartKey(e.target.value)}
                placeholder="Idempotency-Key"
              />
              <label className="checkbox-label">
                <input
                  type="checkbox"
                  checked={failShipping}
                  onChange={(e) => setFailShipping(e.target.checked)}
                />
                Inject Shipping Failure
              </label>
              <button type="submit" className="btn btn-primary">
                Start Run
              </button>
            </form>

            <div className="card-header" style={{ marginTop: 20 }}>
              <h3>Workflow Runs</h3>
              <div className="inline-actions">
                <select
                  aria-label="Filter by status"
                  value={statusFilter}
                  onChange={(e) => setStatusFilter(e.target.value)}
                >
                  <option value="">All Statuses</option>
                  <option value="RUNNING">RUNNING</option>
                  <option value="SUCCEEDED">SUCCEEDED</option>
                  <option value="COMPENSATING">COMPENSATING</option>
                  <option value="COMPENSATED">COMPENSATED</option>
                  <option value="COMPENSATION_FAILED">COMPENSATION_FAILED</option>
                  <option value="FAILED">FAILED</option>
                  <option value="CANCELLED">CANCELLED</option>
                </select>
                <button type="button" className="btn" onClick={() => loadRuns()}>
                  Refresh
                </button>
              </div>
            </div>

            {runs.length === 0 ? (
              <p className="muted">No runs found.</p>
            ) : (
              <table className="table">
                <thead>
                  <tr>
                    <th>Run ID</th>
                    <th>Status</th>
                    <th>Start Key</th>
                    <th>Created</th>
                  </tr>
                </thead>
                <tbody>
                  {runs.map((r) => (
                    <tr
                      key={r.id}
                      className="clickable-row"
                      onClick={() => {
                        setSelectedRunId(r.id);
                        setActiveTab('Run Detail');
                      }}
                    >
                      <td><code>{r.id}</code></td>
                      <td><span className={`badge badge-${r.status}`}>{r.status}</span></td>
                      <td>{r.startKey}</td>
                      <td>{new Date(r.createdAt).toLocaleString()}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
            {nextCursor && (
              <button type="button" className="btn" onClick={() => loadRuns(nextCursor)}>
                Next Page
              </button>
            )}
          </section>
        )}

        {activeTab === 'Run Detail' && (
          <section className="card">
            <div className="card-header">
              <div>
                <h2>Run Detail</h2>
                {selectedRunId && <code className="muted">{selectedRunId}</code>}
              </div>
              {runDetail && (
                <div className="inline-actions">
                  <span className={`badge badge-${runDetail.run.status}`}>{runDetail.run.status}</span>
                  <button type="button" className="btn" onClick={() => loadRunDetail(selectedRunId)}>
                    Refresh
                  </button>
                </div>
              )}
            </div>

            {!selectedRunId ? (
              <p className="muted">Select a run from the Runs tab or start a new run.</p>
            ) : loadingDetail && !runDetail ? (
              <p className="muted">Loading run details...</p>
            ) : runDetail ? (
              <>
                <div className="inline-actions" style={{ marginBottom: 16 }}>
                  <input
                    aria-label="Signal name"
                    value={signalName}
                    onChange={(e) => setSignalName(e.target.value)}
                    placeholder="Signal name"
                  />
                  <button type="button" className="btn btn-primary" onClick={handleSendSignal}>
                    Send Signal / Approve
                  </button>
                  <button type="button" className="btn btn-danger" onClick={handleCancelRun}>
                    Cancel Run
                  </button>
                </div>

                <h3>Execution Graph</h3>
                <DagGraph nodes={runDefNodes} steps={runDetail.steps} />

                <h3>Steps</h3>
                <table className="table">
                  <thead>
                    <tr>
                      <th>Node</th>
                      <th>Type</th>
                      <th>Status</th>
                      <th>Attempt</th>
                      <th>Fence</th>
                      <th>Error</th>
                    </tr>
                  </thead>
                  <tbody>
                    {runDetail.steps.map((s) => (
                      <tr key={s.id}>
                        <td><strong>{s.nodeId}</strong></td>
                        <td><code>{s.nodeType}</code></td>
                        <td><span className={`badge badge-${s.status}`}>{s.status}</span></td>
                        <td>{s.attempt}/{s.maxAttempts}</td>
                        <td>{s.fencingToken}</td>
                        <td>
                          {s.errorCode || '-'}
                          {s.status === 'COMPENSATION_FAILED' && (
                            <button
                              type="button"
                              className="btn"
                              style={{ marginLeft: 8 }}
                              onClick={async () => {
                                await fetch(`/api/v1/runs/${selectedRunId}/intervene`, {
                                  method: 'POST',
                                  headers: { 'Content-Type': 'application/json' },
                                  body: JSON.stringify({ nodeId: s.nodeId }),
                                });
                                await loadRunDetail(selectedRunId);
                              }}
                            >
                              Retry Compensation
                            </button>
                          )}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>

                <h3>Task Attempts</h3>
                {attempts.length === 0 ? (
                  <p className="muted">No worker attempts recorded yet.</p>
                ) : (
                  <table className="table">
                    <thead>
                      <tr>
                        <th>Node</th>
                        <th>Attempt</th>
                        <th>Fence</th>
                        <th>Worker</th>
                        <th>Kind</th>
                        <th>Outcome</th>
                      </tr>
                    </thead>
                    <tbody>
                      {attempts.map((a) => (
                        <tr key={a.id}>
                          <td>{a.nodeId}</td>
                          <td>#{a.attemptNo}</td>
                          <td>{a.fence}</td>
                          <td><code>{a.workerId}</code></td>
                          <td>{a.compensation ? 'COMPENSATION' : 'FORWARD'}</td>
                          <td>{a.outcome || 'IN_PROGRESS'}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                )}

                <h3>Input / Output Inspector</h3>
                <div className="split-grid" style={{ marginBottom: 16 }}>
                  <div>
                    <span className="field-label">Run Input</span>
                    <pre className="code-editor">{JSON.stringify(runDetail.run.input || {}, null, 2)}</pre>
                  </div>
                  <div>
                    <span className="field-label">Step Results</span>
                    <pre className="code-editor">
                      {JSON.stringify(
                        Object.fromEntries(
                          runDetail.steps.map((s) => [s.nodeId, s.result || (s.errorCode ? { error: s.errorCode } : null)])
                        ),
                        null,
                        2
                      )}
                    </pre>
                  </div>
                </div>

                <h3>Event Log (SSE Live)</h3>
                <ul className="event-list">
                  {events.map((ev) => (
                    <li key={ev.seq}>
                      <span className="seq">#{ev.seq}</span>{' '}
                      <strong>{ev.type}</strong>{' '}
                      {ev.nodeId ? <code>[{ev.nodeId}]</code> : null}{' '}
                      <span className="muted">{new Date(ev.occurredAt).toLocaleTimeString()}</span>
                    </li>
                  ))}
                </ul>
              </>
            ) : null}
          </section>
        )}

        {activeTab === 'Workers' && (
          <section className="card">
            <div className="card-header">
              <h2>Registered Workers</h2>
              <button type="button" className="btn" onClick={loadWorkers}>
                Refresh
              </button>
            </div>
            {workers.length === 0 ? (
              <p className="muted">No workers have polled yet.</p>
            ) : (
              <table className="table">
                <thead>
                  <tr>
                    <th>Worker ID</th>
                    <th>Supported Types</th>
                    <th>Last Seen</th>
                  </tr>
                </thead>
                <tbody>
                  {workers.map((w) => (
                    <tr key={w.id}>
                      <td><code>{w.id}</code></td>
                      <td>{w.supportedTypes.join(', ')}</td>
                      <td>{new Date(w.lastSeenAt).toLocaleString()}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </section>
        )}

        {activeTab === 'Chaos Lab' && (
          <section className="card">
            <h2>Local Demo &amp; Chaos Lab</h2>
            <p className="muted">
              Local-only controlled demo harness. Seed the signature order workflow, run an embedded
              worker, and inject a payment-commit crash or shipping failure.
            </p>
            <div className="inline-actions">
              <button type="button" className="btn btn-primary" onClick={handleSeedAndStartWorker}>
                Seed Order v1 &amp; Start Demo Worker
              </button>
              <button
                type="button"
                className="btn"
                onClick={async () => {
                  await fetch('/api/v1/demo/worker/crash-next-payment', { method: 'POST' });
                  await loadDemoWorkerStatus();
                }}
              >
                Arm Crash on Next Payment
              </button>
              <button
                type="button"
                className="btn btn-danger"
                onClick={async () => {
                  await fetch('/api/v1/demo/worker/stop', { method: 'POST' });
                  await loadDemoWorkerStatus();
                }}
              >
                Stop Demo Worker
              </button>
            </div>
            <p style={{ marginTop: 14 }}>
              Worker Running: <strong>{String(demoWorkerStatus.running)}</strong> | Crash Armed:{' '}
              <strong>{String(demoWorkerStatus.crashOnNextPayment)}</strong>
            </p>
          </section>
        )}

        {activeTab === 'Settings' && (
          <section className="card">
            <h2>Tenant &amp; Security Settings</h2>
            <p className="muted">
              Active tenant: <code>00000000-0000-0000-0000-000000000001</code> (default local dev tenant).
              JWT / hashed API key authentication, role checks, and Redis rate limiting are added in Phase 6.
            </p>
          </section>
        )}
      </main>
    </div>
  );
}
