import React from 'react';
import { Navigate, Route, Routes } from 'react-router-dom';
import { AppShell } from './components/layout/AppShell.jsx';
import { OverviewPage } from './pages/OverviewPage.jsx';
import { WorkflowLibraryPage } from './pages/WorkflowLibraryPage.jsx';
import { VisualBuilderPage } from './pages/VisualBuilderPage.jsx';
import { ExecutionsPage } from './pages/ExecutionsPage.jsx';
import { ExecutionInspectorPage } from './pages/ExecutionInspectorPage.jsx';
import {
  WorkersPage,
  ChaosLabPage,
  ObservabilityPage,
  SettingsPage,
  DocsPage,
} from './pages/OperationsAndSystemPages.jsx';

export default function App() {
  return (
    <AppShell>
      <Routes>
        <Route path="/" element={<OverviewPage />} />
        <Route path="/workflows" element={<WorkflowLibraryPage />} />
        <Route path="/builder" element={<VisualBuilderPage />} />
        <Route path="/executions" element={<ExecutionsPage />} />
        <Route path="/executions/:runId" element={<ExecutionInspectorPage />} />
        <Route path="/workers" element={<WorkersPage />} />
        <Route path="/chaos" element={<ChaosLabPage />} />
        <Route path="/observability" element={<ObservabilityPage />} />
        <Route path="/settings" element={<SettingsPage />} />
        <Route path="/docs" element={<DocsPage />} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes>
    </AppShell>
  );
}
