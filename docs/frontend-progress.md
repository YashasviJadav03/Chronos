# Chronos Frontend Redesign Progress

Tracks incremental redesign phases, verification commands, visual inspection notes, and backend API gaps.

---

## Phase 1: Design System, Application Shell, Navigation, Responsive Layout & Theme Support
- **Status**: Complete (`35752d1`)
- **Summary**: Tailwind CSS v4, Light/Dark themes, `Inter` + `JetBrains Mono`, shared UI primitives, collapsible grouped `Sidebar`, `Topbar`, `Ctrl+K` `CommandPalette`, React Router, TanStack Query.

## Phases 2–7: Full Platform Implementation & Auth Integration
- **Branch**: `main`
- **Status**: Complete
- **Delivered Pages**:
  - **Overview (`/`)**: Live KPI cards, Recharts `Execution Distribution` bar chart, Worker Health, Platform Status, Recent Executions table with copyable Run IDs, Recent Failures panel, and Onboarding Checklist.
  - **Workflows (`/workflows`)**: Searchable card/table views, immutable version badges, `Seed Order Template`, `New Version` (opens Builder), and 1-click `Run`.
  - **Visual Workflow Builder (`/builder`)**: Interactive `@xyflow/react` canvas (`MiniMap`, `Controls`, `Background`, palette, undo, dependency edges) synchronized with `@monaco-editor/react` JSON editor, live validation, and `Register` / `Register & Run`.
  - **Executions (`/executions`)**: `@tanstack/react-table` with URL-persisted status filters, search, cursor pagination, and quick-start form.
  - **Execution Inspector (`/executions/:runId`)**: Live `@xyflow/react` DAG colored by step state, SSE real-time stream (with authenticated polling fallback), plain-English *"What happened"* & *"Suggested next action"*, Step Inspector, Event Timeline, Task Attempts table, and state-gated Signal / Cancel (`ConfirmDialog`) / Retry Compensation actions.
  - **Workers (`/workers`)**: Live worker identity, online/stale status, supported types, and heartbeat timestamps.
  - **Chaos Lab (`/chaos`)**: Seed & Start/Stop demo worker, Arm Crash on Next Payment (`ConfirmDialog`), Happy Order & Shipping-Failure Saga launchers.
  - **Observability (`/observability`)**: Live `/api/v1/overview` + parsed `/actuator/prometheus` metrics (`hikaricp_connections_active`, `jvm_memory_used_bytes`).
  - **Settings & Documentation (`/settings`, `/docs`)**: `AuthController` (`/api/v1/auth/demo-token`, `/keys`, `/me`), 1-click **"Sign in as Demo Operator"** on `401` errors, Bearer JWT / `X-API-Key` storage, theme toggle, architecture & API docs.
- **Verification**:
  - `.\mvnw.cmd -pl engine-api -am test-compile` -> `BUILD SUCCESS`
  - `npm run build` -> `dist/` built cleanly (`1m`)
  - `.\node_modules\.bin\playwright.cmd test --reporter=list` -> `1 passed (11.2s)` across all 10 routes + full Shipping-Failure Saga `COMPENSATED` flow + dark mode + `Ctrl+K`.
