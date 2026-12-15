import React from 'react';
import { Navigate, Route, Routes } from 'react-router-dom';
import { AppShell } from './components/layout/AppShell.jsx';
import { OverviewShellPage, ModulePlaceholderPage } from './pages/PhaseShellPages.jsx';

export default function App() {
  return (
    <AppShell>
      <Routes>
        <Route path="/" element={<OverviewShellPage />} />
        <Route
          path="/workflows"
          element={
            <ModulePlaceholderPage
              title="Workflow Library"
              description="Searchable workflow cards, table view, templates, versions, and execution triggers."
              phaseLabel="Phase 2"
            />
          }
        />
        <Route
          path="/builder"
          element={
            <ModulePlaceholderPage
              title="Visual Workflow Builder"
              description="Interactive React Flow DAG canvas synchronized with Monaco JSON editor and validation."
              phaseLabel="Phase 3"
            />
          }
        />
        <Route
          path="/executions"
          element={
            <ModulePlaceholderPage
              title="Executions"
              description="Searchable, filterable, paginated workflow execution table."
              phaseLabel="Phase 4"
            />
          }
        />
        <Route
          path="/executions/:runId"
          element={
            <ModulePlaceholderPage
              title="Execution Inspector"
              description="Live SSE execution DAG, step inspector, attempt timeline, and Saga compensation."
              phaseLabel="Phase 5"
            />
          }
        />
        <Route
          path="/workers"
          element={
            <ModulePlaceholderPage
              title="Workers"
              description="Live worker heartbeats, supported activity types, and active task leases."
              phaseLabel="Phase 6"
            />
          }
        />
        <Route
          path="/chaos"
          element={
            <ModulePlaceholderPage
              title="Chaos Lab"
              description="Controlled local failure injection for crash recovery and Saga compensation."
              phaseLabel="Phase 6"
            />
          }
        />
        <Route
          path="/observability"
          element={
            <ModulePlaceholderPage
              title="Observability"
              description="Throughput, latency, failure rates, and Prometheus/Grafana links."
              phaseLabel="Phase 7"
            />
          }
        />
        <Route
          path="/settings"
          element={
            <ModulePlaceholderPage
              title="Settings"
              description="Tenant, authentication, and workspace preferences."
              phaseLabel="Phase 7"
            />
          }
        />
        <Route
          path="/docs"
          element={
            <ModulePlaceholderPage
              title="Documentation"
              description="Chronos architecture, quick-start guide, glossary, and API reference."
              phaseLabel="Phase 7"
            />
          }
        />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes>
    </AppShell>
  );
}
