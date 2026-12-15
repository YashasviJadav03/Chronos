import React, { useEffect, useMemo, useRef, useState } from 'react';
import { useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { ReactFlow, Background, Controls } from '@xyflow/react';
import '@xyflow/react/dist/style.css';
import { Check, XCircle, RotateCcw, RefreshCw, Lightbulb, ArrowRight, Copy } from 'lucide-react';
import { toast } from 'sonner';
import { chronosApi, getAuthHeaders } from '../lib/api.js';
import { shortId } from '../lib/utils.js';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card.jsx';
import { Button } from '../components/ui/Button.jsx';
import { Badge } from '../components/ui/Badge.jsx';
import { ConfirmDialog } from '../components/ui/ConfirmDialog.jsx';
import { ErrorState, Skeleton } from '../components/ui/StateFeedback.jsx';

const STEP_BORDER = {
  SUCCEEDED: '#22c55e',
  COMPENSATED: '#14b8a6',
  COMPENSATING: '#f97316',
  FAILED: '#ef4444',
  COMPENSATION_FAILED: '#dc2626',
  WAITING_SIGNAL: '#eab308',
  WAITING_TIMER: '#06b6d4',
  LEASED: '#8b5cf6',
  READY: '#3b82f6',
  BLOCKED: '#64748b',
};

function explainRun(run, steps) {
  if (!run) return { summary: '', next: '' };
  const waiting = steps.find((s) => s.status === 'WAITING_SIGNAL');
  const compFailed = steps.find((s) => s.status === 'COMPENSATION_FAILED');
  const failed = steps.find((s) => s.status === 'FAILED');

  switch (run.status) {
    case 'RUNNING':
      if (waiting) {
        return {
          summary: `Execution is paused at "${waiting.nodeId}" waiting for manual approval signal.`,
          next: 'Click "Send Approval Signal" above to resume downstream steps.',
        };
      }
      return {
        summary: 'Execution is actively progressing through ready DAG steps.',
        next: 'Watch live step transitions via SSE or inspect worker attempts below.',
      };
    case 'SUCCEEDED':
      return {
        summary: 'All workflow steps completed successfully with durable receipts.',
        next: 'Inspect step outputs and task attempt history below.',
      };
    case 'COMPENSATING':
      return {
        summary: `A failure occurred${failed ? ` at "${failed.nodeId}"` : ''}. Chronos is rolling back confirmed effects in reverse topological order.`,
        next: 'Wait for compensation handlers (e.g., refund, release) to complete.',
      };
    case 'COMPENSATED':
      return {
        summary: `Execution failed${failed ? ` at "${failed.nodeId}" (${failed.errorCode || 'ERROR'})` : ''} and all compensable steps rolled back cleanly.`,
        next: 'Verify compensation attempts and idempotent effect keys below.',
      };
    case 'COMPENSATION_FAILED':
      return {
        summary: `Compensation failed${compFailed ? ` on "${compFailed.nodeId}"` : ''} and requires manual intervention. It was never falsely marked compensated.`,
        next: 'Resolve the downstream issue, then click "Retry Compensation" on the failed step.',
      };
    case 'CANCELLED':
      return {
        summary: 'Execution was cooperatively cancelled before any irreversible compensable steps completed.',
        next: 'Start a new run if you want to re-execute.',
      };
    default:
      return {
        summary: `Execution is in ${run.status} state.`,
        next: 'Inspect the event timeline below for details.',
      };
  }
}

export function ExecutionInspectorPage() {
  const { runId } = useParams();
  const queryClient = useQueryClient();
  const [selectedNodeId, setSelectedNodeId] = useState(null);
  const [confirmCancel, setConfirmCancel] = useState(false);
  const [liveEvents, setLiveEvents] = useState([]);
  const lastSeqRef = useRef(0);

  const detailQ = useQuery({
    queryKey: ['run', runId],
    queryFn: () => chronosApi.getRun(runId),
    enabled: Boolean(runId),
  });

  const defId = detailQ.data?.run?.definitionId;
  const defQ = useQuery({
    queryKey: ['definition', defId],
    queryFn: () => chronosApi.getDefinition(defId),
    enabled: Boolean(defId),
  });

  const eventsQ = useQuery({
    queryKey: ['run-events', runId],
    queryFn: () => chronosApi.getRunEvents(runId, 0),
    enabled: Boolean(runId),
  });

  const attemptsQ = useQuery({
    queryKey: ['run-attempts', runId],
    queryFn: () => chronosApi.getRunAttempts(runId),
    enabled: Boolean(runId),
  });

  useEffect(() => {
    if (eventsQ.data) {
      setLiveEvents(eventsQ.data);
      lastSeqRef.current = eventsQ.data.length ? eventsQ.data[eventsQ.data.length - 1].seq : 0;
    }
  }, [eventsQ.data]);

  // SSE subscription with sequence cursor
  useEffect(() => {
    if (!runId) return;
    // Note: native EventSource cannot send custom Authorization headers when auth is enabled;
    // polling fallback via React Query handles authenticated streams cleanly.
    const hasAuth = Boolean(getAuthHeaders().Authorization || getAuthHeaders()['X-API-Key']);
    if (hasAuth) {
      const id = setInterval(() => {
        detailQ.refetch();
        eventsQ.refetch();
        attemptsQ.refetch();
      }, 2000);
      return () => clearInterval(id);
    }

    let closed = false;
    const es = new EventSource(`/api/v1/runs/${runId}/stream?afterSeq=${lastSeqRef.current}`);
    es.addEventListener('workflow_event', (e) => {
      try {
        const ev = JSON.parse(e.data);
        lastSeqRef.current = Math.max(lastSeqRef.current, ev.seq);
        setLiveEvents((prev) => (prev.some((x) => x.seq === ev.seq) ? prev : [...prev, ev]));
        detailQ.refetch();
        attemptsQ.refetch();
      } catch {}
    });
    es.addEventListener('run_terminal', () => {
      detailQ.refetch();
      attemptsQ.refetch();
      es.close();
    });
    es.onerror = () => {
      if (!closed) es.close();
    };
    return () => {
      closed = true;
      es.close();
    };
  }, [runId]);

  const run = detailQ.data?.run;
  const steps = detailQ.data?.steps || [];
  const defNodes = defQ.data?.definition?.nodes || [];
  const attempts = attemptsQ.data || [];

  const { rfNodes, rfEdges } = useMemo(() => {
    const stepMap = new Map(steps.map((s) => [s.nodeId, s]));
    const nodes = (defNodes.length ? defNodes : steps.map((s) => ({ id: s.nodeId, type: s.nodeType, dependsOn: [] }))).map(
      (n, idx) => {
        const st = stepMap.get(n.id);
        const status = st?.status || 'PENDING';
        const color = STEP_BORDER[status] || '#64748b';
        return {
          id: n.id,
          position: { x: 30 + idx * 210, y: 60 },
          data: { label: `${n.id}\n${status}` },
          style: {
            border: `2px solid ${color}`,
            borderRadius: 10,
            background: 'var(--bg-surface)',
            color: 'var(--text-primary)',
            fontSize: 12,
            fontWeight: 600,
            padding: 10,
            width: 170,
          },
        };
      }
    );
    const edges = defNodes.flatMap((n) =>
      (n.dependsOn || []).map((dep) => ({
        id: `${dep}->${n.id}`,
        source: dep,
        target: n.id,
        animated: stepMap.get(n.id)?.status === 'LEASED',
      }))
    );
    return { rfNodes: nodes, rfEdges: edges };
  }, [defNodes, steps]);

  const selectedStep = steps.find((s) => s.nodeId === selectedNodeId) || steps[0];
  const explanation = explainRun(run, steps);
  const isTerminal = ['SUCCEEDED', 'COMPENSATED', 'COMPENSATION_FAILED', 'FAILED', 'CANCELLED'].includes(run?.status);
  const hasWaitingSignal = steps.some((s) => s.status === 'WAITING_SIGNAL');

  const handleSignal = async () => {
    try {
      await chronosApi.sendSignal(runId, {
        signalName: 'approve',
        dedupeKey: `ui-approve-${runId}-${Date.now()}`,
        payload: { approvedBy: 'ui-operator' },
      });
      toast.success('Approval signal sent');
      await queryClient.invalidateQueries({ queryKey: ['run', runId] });
      eventsQ.refetch();
    } catch (err) {
      toast.error(err.message);
    }
  };

  const handleCancel = async () => {
    setConfirmCancel(false);
    try {
      await chronosApi.cancelRun(runId);
      toast.success('Cancellation requested');
      detailQ.refetch();
      eventsQ.refetch();
    } catch (err) {
      toast.error(err.message);
    }
  };

  const handleRetryComp = async (nodeId) => {
    try {
      await chronosApi.interveneRun(runId, nodeId);
      toast.success(`Retrying compensation for ${nodeId}`);
      detailQ.refetch();
    } catch (err) {
      toast.error(err.message);
    }
  };

  if (detailQ.isLoading) {
    return <Card><CardContent className="space-y-3 pt-6"><Skeleton className="h-8 w-64" /><Skeleton className="h-48 w-full" /></CardContent></Card>;
  }
  if (detailQ.isError) {
    return <ErrorState title="Failed to load execution" error={detailQ.error} onRetry={detailQ.refetch} />;
  }

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <div className="flex items-center gap-2.5">
            <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)]">
              Execution <span className="font-mono">{shortId(runId)}</span>
            </h1>
            <Badge status={run?.status}>{run?.status}</Badge>
            <button
              type="button"
              onClick={() => { navigator.clipboard?.writeText(runId); toast.success('Copied full Run ID'); }}
              className="text-[var(--text-muted)] hover:text-[var(--text-primary)] cursor-pointer"
              aria-label="Copy full Run ID"
            >
              <Copy className="h-4 w-4" />
            </button>
          </div>
          <p className="mt-0.5 font-mono text-xs text-[var(--text-muted)]">{runId}</p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          {hasWaitingSignal && (
            <Button size="sm" variant="primary" onClick={handleSignal}>
              <Check className="h-3.5 w-3.5" /> Send Approval Signal
            </Button>
          )}
          {!isTerminal && (
            <Button size="sm" variant="danger" onClick={() => setConfirmCancel(true)}>
              <XCircle className="h-3.5 w-3.5" /> Cancel Run
            </Button>
          )}
          <Button size="sm" variant="outline" onClick={() => { detailQ.refetch(); eventsQ.refetch(); attemptsQ.refetch(); }}>
            <RefreshCw className="h-3.5 w-3.5" /> Refresh
          </Button>
        </div>
      </div>

      {/* Plain-English Explanation */}
      <Card>
        <CardContent className="grid grid-cols-1 gap-4 pt-5 md:grid-cols-2">
          <div className="flex items-start gap-2.5">
            <Lightbulb className="mt-0.5 h-4 w-4 shrink-0 text-amber-500" />
            <div>
              <div className="text-xs font-semibold text-[var(--text-primary)]">What happened</div>
              <p className="mt-0.5 text-xs text-[var(--text-secondary)]">{explanation.summary}</p>
            </div>
          </div>
          <div className="flex items-start gap-2.5">
            <ArrowRight className="mt-0.5 h-4 w-4 shrink-0 text-[var(--accent)]" />
            <div>
              <div className="text-xs font-semibold text-[var(--text-primary)]">Suggested next action</div>
              <p className="mt-0.5 text-xs text-[var(--text-secondary)]">{explanation.next}</p>
            </div>
          </div>
        </CardContent>
      </Card>

      {/* Live Execution DAG */}
      <div className="h-64 overflow-hidden rounded-xl border border-[var(--border)] bg-[var(--bg-surface)]">
        <ReactFlow
          nodes={rfNodes}
          edges={rfEdges}
          onNodeClick={(_, n) => setSelectedNodeId(n.id)}
          fitView
        >
          <Background />
          <Controls />
        </ReactFlow>
      </div>

      {/* Step Inspector + Events */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <Card>
          <CardHeader>
            <div>
              <CardTitle>Step Inspector {selectedStep ? `— ${selectedStep.nodeId}` : ''}</CardTitle>
              <CardDescription>Click any node on the DAG above to inspect its lease, fence, and output</CardDescription>
            </div>
            {selectedStep?.status === 'COMPENSATION_FAILED' && (
              <Button size="sm" variant="primary" onClick={() => handleRetryComp(selectedStep.nodeId)}>
                <RotateCcw className="h-3.5 w-3.5" /> Retry Compensation
              </Button>
            )}
          </CardHeader>
          <CardContent className="space-y-3 text-xs">
            {selectedStep ? (
              <>
                <div className="grid grid-cols-2 gap-2 rounded-lg border border-[var(--border)] bg-[var(--bg-app)] p-3">
                  <div><span className="text-[var(--text-muted)]">Status:</span> <Badge status={selectedStep.status}>{selectedStep.status}</Badge></div>
                  <div><span className="text-[var(--text-muted)]">Handler:</span> <code>{selectedStep.nodeType}</code></div>
                  <div><span className="text-[var(--text-muted)]">Attempts:</span> {selectedStep.attempt}/{selectedStep.maxAttempts}</div>
                  <div><span className="text-[var(--text-muted)]">Fencing Token:</span> <code>{selectedStep.fencingToken}</code></div>
                  <div className="col-span-2 truncate"><span className="text-[var(--text-muted)]">Effect Key:</span> <code>{selectedStep.effectKey}</code></div>
                </div>
                <div>
                  <span className="text-[var(--text-muted)]">Step Result / Error</span>
                  <pre className="mt-1 max-h-40 overflow-auto rounded-lg border border-[var(--border)] bg-[var(--bg-app)] p-2.5 text-[11px]">
                    {JSON.stringify(selectedStep.result || (selectedStep.errorCode ? { error: selectedStep.errorCode } : {}), null, 2)}
                  </pre>
                </div>
              </>
            ) : (
              <p className="text-[var(--text-muted)]">No steps found.</p>
            )}
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle>Event Timeline ({liveEvents.length})</CardTitle>
            <Badge tone="info">SSE Live</Badge>
          </CardHeader>
          <CardContent>
            <ul className="m-0 max-h-72 list-none space-y-1.5 overflow-y-auto p-0 text-xs">
              {liveEvents.map((ev) => (
                <li key={ev.seq} className="flex items-center justify-between gap-2 border-b border-[var(--border)] py-1.5 last:border-0">
                  <span>
                    <span className="font-mono text-[var(--text-muted)]">#{ev.seq}</span>{' '}
                    <span className="font-medium">{ev.type}</span>{' '}
                    {ev.nodeId && <code className="text-[var(--accent)]">[{ev.nodeId}]</code>}
                  </span>
                  <span className="tabular-nums text-[var(--text-muted)]">{new Date(ev.occurredAt).toLocaleTimeString()}</span>
                </li>
              ))}
            </ul>
          </CardContent>
        </Card>
      </div>

      {/* Task Attempts */}
      <Card>
        <CardHeader><CardTitle>Task Attempts ({attempts.length})</CardTitle></CardHeader>
        <CardContent className="overflow-x-auto">
          {attempts.length === 0 ? (
            <p className="text-xs text-[var(--text-muted)]">No worker attempts recorded yet.</p>
          ) : (
            <table className="w-full border-collapse text-left text-xs">
              <thead>
                <tr className="border-b border-[var(--border)] text-[var(--text-muted)]">
                  <th className="py-2 pr-3 font-medium">Step</th>
                  <th className="py-2 pr-3 font-medium">Attempt</th>
                  <th className="py-2 pr-3 font-medium">Fence</th>
                  <th className="py-2 pr-3 font-medium">Worker</th>
                  <th className="py-2 pr-3 font-medium">Kind</th>
                  <th className="py-2 font-medium">Outcome</th>
                </tr>
              </thead>
              <tbody>
                {attempts.map((a) => (
                  <tr key={a.id} className="border-b border-[var(--border)] last:border-0">
                    <td className="py-2 pr-3 font-medium">{a.nodeId}</td>
                    <td className="py-2 pr-3 font-mono">#{a.attemptNo}</td>
                    <td className="py-2 pr-3 font-mono">{a.fence}</td>
                    <td className="py-2 pr-3 font-mono">{a.workerId}</td>
                    <td className="py-2 pr-3"><Badge tone={a.compensation ? 'compensation' : 'neutral'}>{a.compensation ? 'COMPENSATION' : 'FORWARD'}</Badge></td>
                    <td className="py-2">{a.outcome || 'IN_PROGRESS'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </CardContent>
      </Card>

      <ConfirmDialog
        open={confirmCancel}
        destructive
        title="Cancel Workflow Execution?"
        description="Chronos will stop scheduling forward steps, reconcile any in-flight tasks, and compensate completed steps in reverse topological order."
        confirmLabel="Cancel Execution"
        onConfirm={handleCancel}
        onCancel={() => setConfirmCancel(false)}
      />
    </div>
  );
}
