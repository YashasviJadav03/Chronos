import React from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { RefreshCw, ArrowRight, CheckCircle2, Clock, AlertTriangle, RotateCcw } from 'lucide-react';
import { chronosApi } from '../lib/api.js';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card.jsx';
import { Button } from '../components/ui/Button.jsx';
import { Badge } from '../components/ui/Badge.jsx';
import { ErrorState, Skeleton } from '../components/ui/StateFeedback.jsx';

export function OverviewShellPage() {
  const { data: overview, isLoading, isError, error, refetch } = useQuery({
    queryKey: ['overview'],
    queryFn: chronosApi.getOverview,
    refetchInterval: 10_000,
  });

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)]">Overview</h1>
          <p className="text-xs text-[var(--text-muted)]">
            Live workflow execution counts and platform health from Chronos Engine API.
          </p>
        </div>
        <Button size="sm" variant="outline" onClick={() => refetch()}>
          <RefreshCw className="h-3.5 w-3.5" />
          Refresh
        </Button>
      </div>

      {isError && <ErrorState title="Failed to load overview metrics" error={error} onRetry={refetch} />}

      {isLoading ? (
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
          {[1, 2, 3, 4].map((i) => (
            <Card key={i}>
              <CardHeader><Skeleton className="h-4 w-24" /></CardHeader>
              <CardContent><Skeleton className="h-8 w-16" /></CardContent>
            </Card>
          ))}
        </div>
      ) : overview ? (
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
          <Card>
            <CardHeader>
              <CardTitle>Active Executions</CardTitle>
              <Clock className="h-4 w-4 text-blue-500" />
            </CardHeader>
            <CardContent>
              <div className="text-2xl font-semibold tabular-nums">{overview.activeRuns}</div>
              <p className="mt-1 text-xs text-[var(--text-muted)]">Total runs: {overview.totalRuns}</p>
            </CardContent>
          </Card>

          <Card>
            <CardHeader>
              <CardTitle>Succeeded</CardTitle>
              <CheckCircle2 className="h-4 w-4 text-emerald-500" />
            </CardHeader>
            <CardContent>
              <div className="text-2xl font-semibold tabular-nums">{overview.succeededRuns}</div>
              <p className="mt-1 text-xs text-[var(--text-muted)]">p95 duration: {overview.p95DurationMs} ms</p>
            </CardContent>
          </Card>

          <Card>
            <CardHeader>
              <CardTitle>Compensated</CardTitle>
              <RotateCcw className="h-4 w-4 text-orange-500" />
            </CardHeader>
            <CardContent>
              <div className="text-2xl font-semibold tabular-nums">{overview.compensatedRuns}</div>
              <p className="mt-1 text-xs text-[var(--text-muted)]">Saga rollbacks completed</p>
            </CardContent>
          </Card>

          <Card>
            <CardHeader>
              <CardTitle>Failed</CardTitle>
              <AlertTriangle className="h-4 w-4 text-red-500" />
            </CardHeader>
            <CardContent>
              <div className="text-2xl font-semibold tabular-nums">{overview.failedRuns}</div>
              <p className="mt-1 text-xs text-[var(--text-muted)]">Includes compensation failures</p>
            </CardContent>
          </Card>
        </div>
      ) : null}

      <Card>
        <CardHeader>
          <div>
            <CardTitle>Phase 1 Design System &amp; Application Shell Active</CardTitle>
            <CardDescription>
              Full Overview charts, onboarding checklist, and recent executions table will be delivered in Phase 2.
            </CardDescription>
          </div>
          <Badge tone="info">Phase 1</Badge>
        </CardHeader>
        <CardContent className="flex flex-wrap gap-2">
          <Link to="/workflows" className="no-underline">
            <Button size="sm" variant="outline">
              Workflow Library <ArrowRight className="h-3.5 w-3.5" />
            </Button>
          </Link>
          <Link to="/executions" className="no-underline">
            <Button size="sm" variant="outline">
              Executions <ArrowRight className="h-3.5 w-3.5" />
            </Button>
          </Link>
        </CardContent>
      </Card>
    </div>
  );
}

export function ModulePlaceholderPage({ title, description, phaseLabel }) {
  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between gap-3">
        <div>
          <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)]">{title}</h1>
          <p className="text-xs text-[var(--text-muted)]">{description}</p>
        </div>
        <Badge tone="neutral">{phaseLabel}</Badge>
      </div>
      <Card>
        <CardHeader>
          <CardTitle>{title}</CardTitle>
          <CardDescription>
            Shell route wired and verified. Full interactive capabilities for this module are scheduled for {phaseLabel}.
          </CardDescription>
        </CardHeader>
      </Card>
    </div>
  );
}
