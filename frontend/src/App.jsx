import React, { useEffect, useState } from 'react';

const NAV_ITEMS = [
  'Overview',
  'Definitions',
  'Runs',
  'Workers',
  'Chaos Lab',
  'Settings',
];

export default function App() {
  const [activeTab, setActiveTab] = useState('Overview');
  const [health, setHealth] = useState({ status: 'CHECKING', details: null });

  useEffect(() => {
    let cancelled = false;
    fetch('/actuator/health')
      .then((res) => res.json())
      .then((data) => {
        if (!cancelled) {
          setHealth({ status: data.status || 'UNKNOWN', details: data.components || null });
        }
      })
      .catch(() => {
        if (!cancelled) {
          setHealth({ status: 'OFFLINE', details: null });
        }
      });
    return () => {
      cancelled = true;
    };
  }, []);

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

      <main className="content">
        <section className="card">
          <h2>{activeTab}</h2>
          <p>
            Phase 0 bootstrap shell is running. Full workflow inspector, DAG visualizer,
            SSE live timeline, and Chaos Lab will be wired in Phase 5.
          </p>
        </section>
      </main>
    </div>
  );
}
