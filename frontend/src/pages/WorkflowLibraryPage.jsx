import React, { useMemo, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { Play, Search, LayoutGrid, List, GitBranch, Sparkles, Edit3 } from 'lucide-react';
import { toast } from 'sonner';
import { chronosApi } from '../lib/api.js';
import { shortId } from '../lib/utils.js';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card.jsx';
import { Button } from '../components/ui/Button.jsx';
import { Badge } from '../components/ui/Badge.jsx';
import { EmptyState, ErrorState, Skeleton } from '../components/ui/StateFeedback.jsx';

export function WorkflowLibraryPage() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [search, setSearch] = useState('');
  const [viewMode, setViewMode] = useState('cards');
  const [runningDef, setRunningDef] = useState(null);
  const [failShipping, setFailShipping] = useState(false);

  const defsQ = useQuery({
    queryKey: ['definitions'],
    queryFn: chronosApi.listDefinitions,
  });

  const definitions = useMemo(() => {
    const q = search.trim().toLowerCase();
    const list = defsQ.data || [];
    if (!q) return list;
    return list.filter((d) => d.name.toLowerCase().includes(q) || d.id.toLowerCase().includes(q));
  }, [defsQ.data, search]);

  const handleSeedOrder = async () => {
    try {
      await chronosApi.seedOrder();
      await queryClient.invalidateQueries({ queryKey: ['definitions'] });
      toast.success('Seeded Order Processing Saga (order v1)');
    } catch (err) {
      toast.error(err.message);
    }
  };

  const handleRunDefinition = async (def) => {
    setRunningDef(def.id);
    try {
      const res = await chronosApi.startRun({
        definitionName: def.name,
        definitionVersion: def.version,
        input: { orderId: `ord-${Date.now()}`, failShipping },
        idempotencyKey: `ui-${def.name}-${Date.now()}`,
      });
      toast.success(`Started run ${shortId(res.runId)}`);
      navigate(`/executions/${res.runId}`);
    } catch (err) {
      toast.error(err.message);
    } finally {
      setRunningDef(null);
    }
  };

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)]">Workflows</h1>
          <p className="text-xs text-[var(--text-muted)]">
            Immutable versioned DAG definitions with Saga compensation and retry policies.
          </p>
        </div>
        <div className="flex items-center gap-2">
          <Button size="sm" variant="outline" onClick={handleSeedOrder}>
            <Sparkles className="h-3.5 w-3.5" />
            Seed Order Template
          </Button>
          <Button size="sm" variant="primary" onClick={() => navigate('/builder')}>
            + Create workflow
          </Button>
        </div>
      </div>

      {/* Filter Toolbar */}
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--border)] bg-[var(--bg-surface)] p-3">
        <div className="flex flex-wrap items-center gap-3">
          <div className="relative">
            <Search className="pointer-events-none absolute left-2.5 top-2.5 h-3.5 w-3.5 text-[var(--text-muted)]" />
            <input
              type="text"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Search workflows..."
              aria-label="Search workflows"
              className="h-8 w-64 rounded-lg border border-[var(--border)] bg-[var(--bg-app)] pl-8 pr-3 text-xs text-[var(--text-primary)]"
            />
          </div>
          <label className="flex items-center gap-1.5 text-xs text-[var(--text-secondary)]">
            <input
              type="checkbox"
              checked={failShipping}
              onChange={(e) => setFailShipping(e.target.checked)}
            />
            Inject shipping failure on Run
          </label>
        </div>

        <div className="flex items-center gap-1">
          <Button
            size="icon"
            variant={viewMode === 'cards' ? 'secondary' : 'ghost'}
            onClick={() => setViewMode('cards')}
            aria-label="Card view"
          >
            <LayoutGrid className="h-4 w-4" />
          </Button>
          <Button
            size="icon"
            variant={viewMode === 'table' ? 'secondary' : 'ghost'}
            onClick={() => setViewMode('table')}
            aria-label="Table view"
          >
            <List className="h-4 w-4" />
          </Button>
        </div>
      </div>

      {defsQ.isError && <ErrorState title="Failed to load workflows" error={defsQ.error} onRetry={defsQ.refetch} />}

      {defsQ.isLoading ? (
        <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
          {[1, 2].map((i) => (
            <Card key={i}>
              <CardHeader><Skeleton className="h-5 w-40" /></CardHeader>
              <CardContent><Skeleton className="h-16 w-full" /></CardContent>
            </Card>
          ))}
        </div>
      ) : definitions.length === 0 ? (
        <EmptyState
          icon={GitBranch}
          title="No workflow definitions found"
          description="Seed the signature Order Processing Saga template or design a custom DAG in the Visual Builder."
          action={
            <div className="flex gap-2">
              <Button size="sm" variant="outline" onClick={handleSeedOrder}>Seed Order Template</Button>
              <Button size="sm" variant="primary" onClick={() => navigate('/builder')}>Open Visual Builder</Button>
            </div>
          }
        />
      ) : viewMode === 'cards' ? (
        <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
          {definitions.map((d) => {
            const nodes = d.definition?.nodes || [];
            const compCount = nodes.filter((n) => n.compensate).length;
            return (
              <Card key={d.id} className="flex flex-col justify-between">
                <CardHeader>
                  <div>
                    <div className="flex items-center gap-2">
                      <CardTitle className="text-base">{d.name}</CardTitle>
                      <Badge tone="info">v{d.version}</Badge>
                    </div>
                    <CardDescription className="font-mono">{d.id}</CardDescription>
                  </div>
                  <Badge tone="success">Immutable</Badge>
                </CardHeader>
                <CardContent className="space-y-4">
                  <div className="flex flex-wrap gap-1.5">
                    {nodes.map((n) => (
                      <span
                        key={n.id}
                        className="rounded-md border border-[var(--border)] bg-[var(--bg-app)] px-2 py-0.5 font-mono text-[11px] text-[var(--text-secondary)]"
                      >
                        {n.id}
                      </span>
                    ))}
                  </div>
                  <div className="flex items-center justify-between border-t border-[var(--border)] pt-3 text-xs text-[var(--text-muted)]">
                    <span>{nodes.length} steps · {compCount} compensable</span>
                    <div className="flex items-center gap-2">
                      <Button
                        size="sm"
                        variant="outline"
                        onClick={() => navigate('/builder', { state: { definition: d.definition } })}
                      >
                        <Edit3 className="h-3.5 w-3.5" />
                        New Version
                      </Button>
                      <Button
                        size="sm"
                        variant="primary"
                        disabled={runningDef === d.id}
                        onClick={() => handleRunDefinition(d)}
                      >
                        <Play className="h-3.5 w-3.5" />
                        {runningDef === d.id ? 'Starting...' : 'Run'}
                      </Button>
                    </div>
                  </div>
                </CardContent>
              </Card>
            );
          })}
        </div>
      ) : (
        <Card>
          <CardContent className="pt-4">
            <table className="w-full border-collapse text-left text-xs">
              <thead>
                <tr className="border-b border-[var(--border)] text-[var(--text-muted)]">
                  <th className="py-2 pr-3 font-medium">Name</th>
                  <th className="py-2 pr-3 font-medium">Version</th>
                  <th className="py-2 pr-3 font-medium">Steps</th>
                  <th className="py-2 pr-3 font-medium">Created</th>
                  <th className="py-2 font-medium text-right">Actions</th>
                </tr>
              </thead>
              <tbody>
                {definitions.map((d) => (
                  <tr key={d.id} className="border-b border-[var(--border)] last:border-0">
                    <td className="py-2.5 pr-3 font-medium">{d.name}</td>
                    <td className="py-2.5 pr-3"><Badge tone="info">v{d.version}</Badge></td>
                    <td className="py-2.5 pr-3">{d.definition?.nodes?.length || 0}</td>
                    <td className="py-2.5 pr-3 text-[var(--text-muted)]">{new Date(d.createdAt).toLocaleString()}</td>
                    <td className="py-2.5 text-right">
                      <Button size="sm" variant="primary" onClick={() => handleRunDefinition(d)}>
                        <Play className="h-3.5 w-3.5" /> Run
                      </Button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </CardContent>
        </Card>
      )}
    </div>
  );
}
