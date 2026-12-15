import React, { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link, useNavigate } from 'react-router-dom';
import {
  ResponsiveContainer,
  BarChart,
  Bar,
  XAxis,
  YAxis,
  Tooltip as RechartsTooltip,
  CartesianGrid,
} from 'recharts';
import {
  RefreshCw,
  CheckCircle2,
  Clock,
  AlertTriangle,
  RotateCcw,
  Cpu,
  Copy,
  ArrowRight,
  Circle,
} from 'lucide-react';
import { toast } from 'sonner';
import { chronosApi } from '../lib/api.js';
import { shortId } from '../lib/utils.js';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card.jsx';
import { Button } from '../components/ui/Button.jsx';
import { Badge } from '../components/ui/Badge.jsx';
import { ErrorState, Skeleton } from '../components/ui/StateFeedback.jsx';

export function OverviewPage() {
  const navigate = useNavigate();

  const overviewQ = useQuery({
    queryKey: ['overview'],
    queryFn: chronosApi.getOverview,
    refetchInterval: 10_000,
  });
  const healthQ = useQuery({
    queryKey: ['health'],
    queryFn: chronosApi.getHealth,
    refetchInterval: 15_000,
  });
  const defsQ = useQuery({
    queryKey: ['definitions'],
    queryFn: chronosApi.listDefinitions,
  });
  const runsQ = useQuery({
    queryKey: ['runs', 'recent'],
    queryFn: () => chronosApi.listRuns({ limit: 25 }),
    refetchInterval: 10_000,
  });
  const workersQ = useQuery({
    queryKey: ['workers'],
    queryFn: chronosApi.listWorkers,
    refetchInterval: 10_000,
  });

  const overview = overviewQ.data;
  const runs = runsQ.data?.items || [];
  const workers = workersQ.data || [];
  const definitions = defsQ.data || [];

  const statusChartData = useMemo(() => {
    if (!overview) return [];
    return [
      { status: 'Active', count: overview.activeRuns },
      { status: 'Succeeded', count: overview.succeededRuns },
      { status: 'Compensated', count: overview.compensatedRuns },
      { status: 'Failed', count: overview.failedRuns },
    ];
  }, [overview]);

  const recentFailures = useMemo(
    () => runs.filter((r) => r.status === 'FAILED' || r.status === 'COMPENSATION_FAILED' || r.status === 'COMPENSATED').slice(0, 5),
    [runs]
  );

  const activeWorkers = useMemo(() => {
    const cutoff = Date.now() - 60_000;
    return workers.filter((w) => new Date(w.lastSeenAt).getTime() >= cutoff).length;
  }, [workers]);

  const checklist = [
    {
      done: healthQ.data?.components?.db?.status === 'UP',
      label: 'Connect PostgreSQL authoritative store',
      to: '/observability',
    },
    {
      done: definitions.length > 0,
      label: 'Register a versioned DAG workflow',
      to: '/workflows',
    },
    {
      done: (overview?.totalRuns || 0) > 0,
      label: 'Execute your first workflow run',
      to: '/executions',
    },
    {
      done: (overview?.compensatedRuns || 0) > 0,
      label: 'Test Saga failure compensation',
      to: '/chaos',
    },
  ];
  const completedSteps = checklist.filter((c) => c.done).length;

  const copyId = (e, id) => {
    e.stopPropagation();
    navigator.clipboard?.writeText(id);
    toast.success(`Copied run ID ${shortId(id)}`);
  };

  const refreshAll = () => {
    overviewQ.refetch();
    runsQ.refetch();
    workersQ.refetch();
    healthQ.refetch();
  };

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)]">Overview</h1>
          <p className="text-xs text-[var(--text-muted)]">
            Real-time workflow executions, worker health, and PostgreSQL platform status.
          </p>
        </div>
        <div className="flex items-center gap-2">
          <Button size="sm" variant="outline" onClick={refreshAll}>
            <RefreshCw className="h-3.5 w-3.5" />
            Refresh
          </Button>
          <Button size="sm" variant="primary" onClick={() => navigate('/builder')}>
            + Create workflow
          </Button>
        </div>
      </div>

      {overviewQ.isError && (
        <ErrorState title="Failed to load overview metrics" error={overviewQ.error} onRetry={refreshAll} />
      )}

      {/* KPI Cards */}
      {overviewQ.isLoading ? (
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
              <CardTitle>Compensated / Failed</CardTitle>
              <RotateCcw className="h-4 w-4 text-orange-500" />
            </CardHeader>
            <CardContent>
              <div className="text-2xl font-semibold tabular-nums">
                {overview.compensatedRuns} <span className="text-sm font-normal text-[var(--text-muted)]">/ {overview.failedRuns}</span>
              </div>
              <p className="mt-1 text-xs text-[var(--text-muted)]">Saga rollbacks / terminal failures</p>
            </CardContent>
          </Card>

          <Card>
            <CardHeader>
              <CardTitle>Worker Health</CardTitle>
              <Cpu className="h-4 w-4 text-indigo-500" />
            </CardHeader>
            <CardContent>
              <div className="text-2xl font-semibold tabular-nums">
                {activeWorkers} <span className="text-sm font-normal text-[var(--text-muted)]">/ {workers.length}</span>
              </div>
              <p className="mt-1 text-xs text-[var(--text-muted)]">Active within last 60s</p>
            </CardContent>
          </Card>
        </div>
      ) : null}

      {/* Chart + Getting Started */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
        <Card className="lg:col-span-2">
          <CardHeader>
            <div>
              <CardTitle>Execution Distribution</CardTitle>
              <CardDescription>Authoritative run counts by lifecycle status</CardDescription>
            </div>
          </CardHeader>
          <CardContent className="h-60">
            {statusChartData.length === 0 ? (
              <div className="flex h-full items-center justify-center text-xs text-[var(--text-muted)]">
                No execution metrics available yet.
              </div>
            ) : (
              <ResponsiveContainer width="100%" height="100%">
                <BarChart data={statusChartData} margin={{ top: 10, right: 16, left: -12, bottom: 0 }}>
                  <CartesianGrid strokeDasharray="3 3" stroke="var(--border)" />
                  <XAxis dataKey="status" tick={{ fontSize: 12, fill: 'var(--text-muted)' }} />
                  <YAxis allowDecimals={false} tick={{ fontSize: 12, fill: 'var(--text-muted)' }} />
                  <RechartsTooltip
                    contentStyle={{
                      backgroundColor: 'var(--bg-surface)',
                      border: '1px solid var(--border)',
                      borderRadius: '8px',
                      fontSize: '12px',
                    }}
                  />
                  <Bar dataKey="count" fill="var(--accent)" radius={[6, 6, 0, 0]} />
                </BarChart>
              </ResponsiveContainer>
            )}
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <div>
              <CardTitle>Getting Started</CardTitle>
              <CardDescription>
                {completedSteps} of {checklist.length} completed
              </CardDescription>
            </div>
          </CardHeader>
          <CardContent className="space-y-2.5">
            <div className="h-1.5 w-full overflow-hidden rounded-full bg-[var(--bg-subtle)]">
              <div
                className="h-full bg-emerald-500 transition-all"
                style={{ width: `${(completedSteps / checklist.length) * 100}%` }}
              />
            </div>
            <ul className="m-0 list-none space-y-2 p-0 pt-1">
              {checklist.map((item) => (
                <li key={item.label}>
                  <Link
                    to={item.to}
                    className="flex items-center justify-between rounded-lg border border-[var(--border)] px-3 py-2 text-xs no-underline transition-colors hover:bg-[var(--bg-subtle)]"
                  >
                    <span className="flex items-center gap-2 text-[var(--text-primary)]">
                      {item.done ? (
                        <CheckCircle2 className="h-4 w-4 shrink-0 text-emerald-500" />
                      ) : (
                        <Circle className="h-4 w-4 shrink-0 text-[var(--text-muted)]" />
                      )}
                      {item.label}
                    </span>
                    <ArrowRight className="h-3.5 w-3.5 text-[var(--text-muted)]" />
                  </Link>
                </li>
              ))}
            </ul>
          </CardContent>
        </Card>
      </div>

      {/* Recent Executions + Platform Health & Failures */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
        <Card className="lg:col-span-2">
          <CardHeader>
            <div>
              <CardTitle>Recent Executions</CardTitle>
              <CardDescription>Latest workflow runs across registered definitions</CardDescription>
            </div>
            <Link to="/executions" className="text-xs font-medium text-[var(--accent)] no-underline hover:underline">
              View all →
            </Link>
          </CardHeader>
          <CardContent>
            {runs.length === 0 ? (
              <p className="py-6 text-center text-xs text-[var(--text-muted)]">
                No runs recorded yet. Start one from Workflow Library or Chaos Lab.
              </p>
            ) : (
              <div className="overflow-x-auto">
                <table className="w-full border-collapse text-left text-xs">
                  <thead>
                    <tr className="border-b border-[var(--border)] text-[var(--text-muted)]">
                      <th className="py-2 pr-3 font-medium">Run ID</th>
                      <th className="py-2 pr-3 font-medium">Idempotency Key</th>
                      <th className="py-2 pr-3 font-medium">Status</th>
                      <th className="py-2 font-medium">Created</th>
                    </tr>
                  </thead>
                  <tbody>
                    {runs.slice(0, 6).map((r) => (
                      <tr
                        key={r.id}
                        onClick={() => navigate(`/executions/${r.id}`)}
                        className="cursor-pointer border-b border-[var(--border)] last:border-0 hover:bg-[var(--bg-subtle)]"
                      >
                        <td className="py-2.5 pr-3 font-mono text-[var(--accent)]">
                          <span className="inline-flex items-center gap-1.5">
                            {shortId(r.id)}
                            <button
                              type="button"
                              aria-label="Copy run ID"
                              onClick={(e) => copyId(e, r.id)}
                              className="text-[var(--text-muted)] hover:text-[var(--text-primary)] cursor-pointer"
                            >
                              <Copy className="h-3 w-3" />
                            </button>
                          </span>
                        </td>
                        <td className="py-2.5 pr-3 truncate max-w-[180px] text-[var(--text-secondary)]">{r.startKey}</td>
                        <td className="py-2.5 pr-3"><Badge status={r.status}>{r.status}</Badge></td>
                        <td className="py-2.5 tabular-nums text-[var(--text-muted)]">
                          {new Date(r.createdAt).toLocaleTimeString()}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </CardContent>
        </Card>

        <div className="space-y-4">
          <Card>
            <CardHeader>
              <CardTitle>Platform Status</CardTitle>
              <Badge status={healthQ.data?.status || 'OFFLINE'}>
                {healthQ.data?.status === 'UP' ? 'Operational' : 'Check Health'}
              </Badge>
            </CardHeader>
            <CardContent className="space-y-2 text-xs">
              <div className="flex items-center justify-between">
                <span className="text-[var(--text-secondary)]">Engine API</span>
                <Badge status={healthQ.data?.status || 'OFFLINE'}>{healthQ.data?.status || 'OFFLINE'}</Badge>
              </div>
              <div className="flex items-center justify-between">
                <span className="text-[var(--text-secondary)]">PostgreSQL 16</span>
                <Badge status={healthQ.data?.components?.db?.status || 'OFFLINE'}>
                  {healthQ.data?.components?.db?.status || 'UNKNOWN'}
                </Badge>
              </div>
              <div className="flex items-center justify-between">
                <span className="text-[var(--text-secondary)]">Registered Workers</span>
                <span className="font-mono text-[var(--text-primary)]">{workers.length}</span>
              </div>
            </CardContent>
          </Card>

          <Card>
            <CardHeader>
              <CardTitle>Recent Failures &amp; Sagas</CardTitle>
              <AlertTriangle className="h-4 w-4 text-amber-500" />
            </CardHeader>
            <CardContent>
              {recentFailures.length === 0 ? (
                <p className="text-xs text-[var(--text-muted)]">No recent failures or compensations.</p>
              ) : (
                <ul className="m-0 list-none space-y-2 p-0">
                  {recentFailures.map((r) => (
                    <li key={r.id}>
                      <button
                        type="button"
                        onClick={() => navigate(`/executions/${r.id}`)}
                        className="flex w-full items-center justify-between rounded-lg border border-[var(--border)] px-2.5 py-2 text-left text-xs hover:bg-[var(--bg-subtle)] cursor-pointer"
                      >
                        <span className="font-mono text-[var(--text-primary)]">{shortId(r.id)}</span>
                        <Badge status={r.status}>{r.status}</Badge>
                      </button>
                    </li>
                  ))}
                </ul>
              )}
            </CardContent>
          </Card>
        </div>
      </div>
    </div>
  );
}
