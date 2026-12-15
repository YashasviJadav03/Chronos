import React, { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { Cpu, FlaskConical, Play, Skull, Square, Activity, KeyRound, BookOpen, RefreshCw } from 'lucide-react';
import { toast } from 'sonner';
import { chronosApi, getStoredCredentials, setAuthToken, setStoredApiKey } from '../lib/api.js';
import { useUiStore } from '../store/uiStore.js';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card.jsx';
import { Button } from '../components/ui/Button.jsx';
import { Badge } from '../components/ui/Badge.jsx';
import { EmptyState, ErrorState } from '../components/ui/StateFeedback.jsx';
import { ConfirmDialog } from '../components/ui/ConfirmDialog.jsx';

export function WorkersPage() {
  const workersQ = useQuery({
    queryKey: ['workers'],
    queryFn: chronosApi.listWorkers,
    refetchInterval: 5_000,
  });

  const workers = workersQ.data || [];

  return (
    <div className="space-y-5">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)]">Workers</h1>
          <p className="text-xs text-[var(--text-muted)]">Registered activity workers, supported types, and heartbeat timestamps.</p>
        </div>
        <Button size="sm" variant="outline" onClick={() => workersQ.refetch()}>
          <RefreshCw className="h-3.5 w-3.5" /> Refresh
        </Button>
      </div>

      {workersQ.isError && <ErrorState title="Failed to load workers" error={workersQ.error} onRetry={workersQ.refetch} />}

      {workers.length === 0 ? (
        <EmptyState
          icon={Cpu}
          title="No active workers registered"
          description="Start the local demo worker in Chaos Lab or connect a Java/gRPC worker."
        />
      ) : (
        <Card>
          <CardContent className="overflow-x-auto pt-4">
            <table className="w-full border-collapse text-left text-xs">
              <thead>
                <tr className="border-b border-[var(--border)] text-[var(--text-muted)]">
                  <th className="py-2 pr-3 font-medium">Worker ID</th>
                  <th className="py-2 pr-3 font-medium">Status</th>
                  <th className="py-2 pr-3 font-medium">Supported Activity Types</th>
                  <th className="py-2 font-medium">Last Heartbeat</th>
                </tr>
              </thead>
              <tbody>
                {workers.map((w) => {
                  const online = Date.now() - new Date(w.lastSeenAt).getTime() < 60_000;
                  return (
                    <tr key={w.id} className="border-b border-[var(--border)] last:border-0">
                      <td className="py-2.5 pr-3 font-mono font-medium">{w.id}</td>
                      <td className="py-2.5 pr-3">
                        <Badge tone={online ? 'success' : 'neutral'}>{online ? 'Online' : 'Stale'}</Badge>
                      </td>
                      <td className="py-2.5 pr-3">
                        <div className="flex flex-wrap gap-1">
                          {(w.supportedTypes || []).map((t) => (
                            <code key={t} className="rounded bg-[var(--bg-subtle)] px-1.5 py-0.5 text-[11px]">{t}</code>
                          ))}
                        </div>
                      </td>
                      <td className="py-2.5 tabular-nums text-[var(--text-muted)]">{new Date(w.lastSeenAt).toLocaleString()}</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </CardContent>
        </Card>
      )}
    </div>
  );
}

export function ChaosLabPage() {
  const navigate = useNavigate();
  const [confirmCrash, setConfirmCrash] = useState(false);

  const statusQ = useQuery({
    queryKey: ['demo-worker-status'],
    queryFn: chronosApi.getDemoWorkerStatus,
    refetchInterval: 4_000,
    retry: false,
  });

  const runAction = async (fn, msg) => {
    try {
      await fn();
      toast.success(msg);
      statusQ.refetch();
    } catch (err) {
      toast.error(err.message);
    }
  };

  const launchDemo = async (failShipping) => {
    try {
      await chronosApi.seedOrder();
      await chronosApi.startDemoWorker();
      const run = await chronosApi.startRun({
        definitionName: 'order',
        definitionVersion: 1,
        input: { orderId: `chaos-${Date.now()}`, failShipping },
        idempotencyKey: `chaos-${failShipping ? 'fail' : 'ok'}-${Date.now()}`,
      });
      toast.success(`Launched ${failShipping ? 'Saga failure' : 'happy-path'} run`);
      navigate(`/executions/${run.runId}`);
    } catch (err) {
      toast.error(err.message);
    }
  };

  return (
    <div className="space-y-5">
      <div>
        <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)]">Chaos Lab</h1>
        <p className="text-xs text-[var(--text-muted)]">
          Controlled local sandbox for testing worker crashes, fenced lease recovery, and Saga compensation.
        </p>
      </div>

      {statusQ.isError && (
        <ErrorState
          title="Chaos endpoints unavailable"
          error={statusQ.error}
          onRetry={statusQ.refetch}
        />
      )}

      <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
        <Card>
          <CardHeader>
            <div>
              <CardTitle>Demo Worker Controls</CardTitle>
              <CardDescription>Embedded local worker for the signature order workflow</CardDescription>
            </div>
            <FlaskConical className="h-4 w-4 text-[var(--accent)]" />
          </CardHeader>
          <CardContent className="space-y-4">
            <div className="flex flex-wrap gap-2 text-xs">
              <Badge tone={statusQ.data?.running ? 'success' : 'neutral'}>
                Worker: {statusQ.data?.running ? 'RUNNING' : 'STOPPED'}
              </Badge>
              <Badge tone={statusQ.data?.crashOnNextPayment ? 'warning' : 'neutral'}>
                Payment Crash Armed: {String(Boolean(statusQ.data?.crashOnNextPayment))}
              </Badge>
            </div>

            <div className="flex flex-wrap gap-2">
              <Button size="sm" variant="primary" onClick={() => runAction(async () => { await chronosApi.seedOrder(); await chronosApi.startDemoWorker(); }, 'Seeded order v1 & started demo worker')}>
                <Play className="h-3.5 w-3.5" /> Seed &amp; Start Worker
              </Button>
              <Button size="sm" variant="outline" onClick={() => setConfirmCrash(true)}>
                <Skull className="h-3.5 w-3.5" /> Arm Crash on Next Payment
              </Button>
              <Button size="sm" variant="danger" onClick={() => runAction(chronosApi.stopDemoWorker, 'Demo worker stopped')}>
                <Square className="h-3.5 w-3.5" /> Stop Worker
              </Button>
            </div>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <div>
              <CardTitle>Signature Scenario Launchers</CardTitle>
              <CardDescription>Run end-to-end tests and inspect live DAG + compensation</CardDescription>
            </div>
          </CardHeader>
          <CardContent className="space-y-3">
            <p className="text-xs text-[var(--text-secondary)]">
              <strong>Expected behavior:</strong> Crashes after payment commit recover via lease expiry without duplicate
              charges (`demo_effect` key). Shipping failures trigger reverse-order compensation (`payment.refund` → `inventory.release`).
            </p>
            <div className="flex flex-wrap gap-2">
              <Button size="sm" variant="outline" onClick={() => launchDemo(false)}>
                Launch Happy Order Run
              </Button>
              <Button size="sm" variant="primary" onClick={() => launchDemo(true)}>
                Launch Shipping-Failure Saga Run
              </Button>
            </div>
          </CardContent>
        </Card>
      </div>

      <ConfirmDialog
        open={confirmCrash}
        destructive
        title="Arm Crash After Payment Commit?"
        description="The demo worker will intentionally terminate immediately after committing payment.charge and before acknowledging completion, verifying fenced lease recovery."
        confirmLabel="Arm Crash"
        onConfirm={() => {
          setConfirmCrash(false);
          runAction(chronosApi.armCrashOnNextPayment, 'Armed crash on next payment.charge');
        }}
        onCancel={() => setConfirmCrash(false)}
      />
    </div>
  );
}

export function ObservabilityPage() {
  const overviewQ = useQuery({ queryKey: ['overview'], queryFn: chronosApi.getOverview });
  const promQ = useQuery({
    queryKey: ['prometheus'],
    queryFn: chronosApi.getPrometheusMetrics,
    retry: false,
  });

  const parsedMetrics = useMemo(() => {
    const text = promQ.data || '';
    const pick = (name) => {
      const line = text.split('\n').find((l) => l.startsWith(name + ' ') || l.startsWith(name + '{'));
      if (!line) return 'Unavailable';
      const parts = line.trim().split(/\s+/);
      return parts[parts.length - 1];
    };
    return {
      hikariActive: pick('hikaricp_connections_active'),
      hikariMax: pick('hikaricp_connections_max'),
      jvmUsedMb: (() => {
        const v = Number(pick('jvm_memory_used_bytes'));
        return Number.isFinite(v) ? `${Math.round(v / 1024 / 1024)} MB` : 'Unavailable';
      })(),
    };
  }, [promQ.data]);

  return (
    <div className="space-y-5">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)]">Observability</h1>
          <p className="text-xs text-[var(--text-muted)]">Live backend metrics from /api/v1/overview and /actuator/prometheus.</p>
        </div>
        <Button size="sm" variant="outline" onClick={() => { overviewQ.refetch(); promQ.refetch(); }}>
          <RefreshCw className="h-3.5 w-3.5" /> Refresh
        </Button>
      </div>

      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <Card>
          <CardHeader><CardTitle>p95 Run Duration</CardTitle><Activity className="h-4 w-4 text-[var(--accent)]" /></CardHeader>
          <CardContent><div className="text-2xl font-semibold tabular-nums">{overviewQ.data ? `${overviewQ.data.p95DurationMs} ms` : 'Unavailable'}</div></CardContent>
        </Card>
        <Card>
          <CardHeader><CardTitle>Total Runs</CardTitle></CardHeader>
          <CardContent><div className="text-2xl font-semibold tabular-nums">{overviewQ.data ? overviewQ.data.totalRuns : 'Unavailable'}</div></CardContent>
        </Card>
        <Card>
          <CardHeader><CardTitle>HikariCP Active / Max</CardTitle></CardHeader>
          <CardContent><div className="text-2xl font-semibold tabular-nums">{parsedMetrics.hikariActive} / {parsedMetrics.hikariMax}</div></CardContent>
        </Card>
        <Card>
          <CardHeader><CardTitle>JVM Memory Sample</CardTitle></CardHeader>
          <CardContent><div className="text-2xl font-semibold tabular-nums">{parsedMetrics.jvmUsedMb}</div></CardContent>
        </Card>
      </div>
    </div>
  );
}

export function SettingsPage() {
  const { theme, toggleTheme } = useUiStore();
  const creds = getStoredCredentials();
  const [tokenInput, setTokenInput] = useState(creds.token);
  const [apiKeyInput, setApiKeyInput] = useState(creds.apiKey);

  const meQ = useQuery({ queryKey: ['auth-me'], queryFn: chronosApi.getMe, retry: false });

  const handleDemoLogin = async () => {
    try {
      const res = await chronosApi.demoLogin('OPERATOR');
      setTokenInput(res.token);
      toast.success('Signed in as Demo Operator');
      meQ.refetch();
    } catch (err) {
      toast.error(err.message);
    }
  };

  const handleSaveCreds = () => {
    setAuthToken(tokenInput.trim());
    setStoredApiKey(apiKeyInput.trim());
    toast.success('Credentials saved in browser storage');
    meQ.refetch();
  };

  return (
    <div className="space-y-5">
      <div>
        <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)]">Settings</h1>
        <p className="text-xs text-[var(--text-muted)]">Authentication credentials, tenant context, and appearance preferences.</p>
      </div>

      <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
        <Card>
          <CardHeader>
            <div>
              <CardTitle>Authentication &amp; Tenant</CardTitle>
              <CardDescription>JWT Bearer token or X-API-Key for authenticated deployments</CardDescription>
            </div>
            <KeyRound className="h-4 w-4 text-[var(--accent)]" />
          </CardHeader>
          <CardContent className="space-y-3 text-xs">
            <div className="rounded-lg border border-[var(--border)] bg-[var(--bg-app)] p-3">
              <div>Actor: <code>{meQ.data?.actor || 'unauthenticated'}</code></div>
              <div>Role: <Badge tone="info">{meQ.data?.role || 'NONE'}</Badge></div>
              <div>Tenant: <code className="font-mono">{meQ.data?.tenantId || '-'}</code></div>
            </div>

            <Button size="sm" variant="primary" onClick={handleDemoLogin}>
              Sign in as Demo Operator (JWT)
            </Button>

            <div>
              <label className="block text-[var(--text-muted)]">Bearer JWT</label>
              <input
                value={tokenInput}
                onChange={(e) => setTokenInput(e.target.value)}
                placeholder="eyJ..."
                className="mt-1 h-8 w-full rounded-md border border-[var(--border)] bg-[var(--bg-app)] px-2 font-mono"
              />
            </div>
            <div>
              <label className="block text-[var(--text-muted)]">API Key (X-API-Key)</label>
              <input
                value={apiKeyInput}
                onChange={(e) => setApiKeyInput(e.target.value)}
                placeholder="chk_..."
                className="mt-1 h-8 w-full rounded-md border border-[var(--border)] bg-[var(--bg-app)] px-2 font-mono"
              />
            </div>
            <Button size="sm" variant="outline" onClick={handleSaveCreds}>Save Credentials</Button>
          </CardContent>
        </Card>

        <Card>
          <CardHeader><CardTitle>Appearance</CardTitle></CardHeader>
          <CardContent className="space-y-3 text-xs">
            <p className="text-[var(--text-secondary)]">Current theme: <strong>{theme}</strong></p>
            <Button size="sm" variant="outline" onClick={toggleTheme}>
              Switch to {theme === 'dark' ? 'Light' : 'Dark'} Theme
            </Button>
          </CardContent>
        </Card>
      </div>
    </div>
  );
}

export function DocsPage() {
  return (
    <div className="space-y-5">
      <div>
        <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)]">Documentation</h1>
        <p className="text-xs text-[var(--text-muted)]">Chronos architecture, guarantees, glossary, and API contracts.</p>
      </div>

      <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
        <Card>
          <CardHeader><CardTitle>Core Architecture</CardTitle><BookOpen className="h-4 w-4 text-[var(--accent)]" /></CardHeader>
          <CardContent className="space-y-2 text-xs text-[var(--text-secondary)]">
            <p><strong>PostgreSQL Sole Authority:</strong> Workflow definitions, runs, step leases, timers, signals, and append-only events live in PostgreSQL.</p>
            <p><strong>Fenced Leases:</strong> Every claim increments a monotonic fencing token; stale workers receive <code>409 Conflict</code>.</p>
            <p><strong>Reverse-Topological Saga:</strong> Permanent failures reconcile in-flight steps, then compensate confirmed steps in reverse order.</p>
          </CardContent>
        </Card>

        <Card>
          <CardHeader><CardTitle>REST &amp; gRPC Contracts</CardTitle></CardHeader>
          <CardContent className="space-y-1.5 font-mono text-[11px] text-[var(--text-secondary)]">
            <div>POST /api/v1/definitions</div>
            <div>POST /api/v1/runs (Idempotency-Key)</div>
            <div>GET /api/v1/runs?status=&amp;cursor=&amp;limit=</div>
            <div>GET /api/v1/runs/&#123;id&#125; &amp; /events &amp; /stream</div>
            <div>POST /api/v1/runs/&#123;id&#125;/signals | /cancel | /intervene</div>
            <div>gRPC WorkerTransportService (proto/worker.proto)</div>
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
