import React, { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate, useSearchParams } from 'react-router-dom';
import {
  useReactTable,
  getCoreRowModel,
  getFilteredRowModel,
  flexRender,
  createColumnHelper,
} from '@tanstack/react-table';
import { Copy, Play, RefreshCw, Search, ChevronRight } from 'lucide-react';
import { toast } from 'sonner';
import { chronosApi } from '../lib/api.js';
import { shortId } from '../lib/utils.js';
import { Card, CardContent, CardHeader, CardTitle } from '../components/ui/Card.jsx';
import { Button } from '../components/ui/Button.jsx';
import { Badge } from '../components/ui/Badge.jsx';
import { EmptyState, ErrorState, Skeleton } from '../components/ui/StateFeedback.jsx';

const STATUSES = ['', 'RUNNING', 'SUCCEEDED', 'COMPENSATING', 'COMPENSATED', 'COMPENSATION_FAILED', 'FAILED', 'CANCELLED'];
const columnHelper = createColumnHelper();

export function ExecutionsPage() {
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const statusFilter = searchParams.get('status') || '';
  const cursor = searchParams.get('cursor') || '';
  const [globalFilter, setGlobalFilter] = useState('');

  // Quick start form
  const [defName, setDefName] = useState('order');
  const [defVersion, setDefVersion] = useState(1);
  const [failShipping, setFailShipping] = useState(false);
  const [starting, setStarting] = useState(false);

  const runsQ = useQuery({
    queryKey: ['runs', statusFilter, cursor],
    queryFn: () => chronosApi.listRuns({ status: statusFilter, cursor, limit: 20 }),
    refetchInterval: 8_000,
  });

  const handleStart = async (e) => {
    e.preventDefault();
    setStarting(true);
    try {
      const res = await chronosApi.startRun({
        definitionName: defName,
        definitionVersion: Number(defVersion),
        input: { orderId: `ord-${Date.now()}`, failShipping },
        idempotencyKey: `ui-exec-${Date.now()}`,
      });
      toast.success(`Started execution ${shortId(res.runId)}`);
      navigate(`/executions/${res.runId}`);
    } catch (err) {
      toast.error(err.message);
    } finally {
      setStarting(false);
    }
  };

  const columns = useMemo(
    () => [
      columnHelper.accessor('id', {
        header: 'Run ID',
        cell: (info) => {
          const id = info.getValue();
          return (
            <span className="inline-flex items-center gap-1.5 font-mono text-[var(--accent)]">
              {shortId(id)}
              <button
                type="button"
                aria-label="Copy run ID"
                onClick={(e) => {
                  e.stopPropagation();
                  navigator.clipboard?.writeText(id);
                  toast.success(`Copied ${shortId(id)}`);
                }}
                className="text-[var(--text-muted)] hover:text-[var(--text-primary)] cursor-pointer"
              >
                <Copy className="h-3 w-3" />
              </button>
            </span>
          );
        },
      }),
      columnHelper.accessor('startKey', {
        header: 'Idempotency Key',
        cell: (info) => <span className="font-mono text-[var(--text-secondary)]">{info.getValue()}</span>,
      }),
      columnHelper.accessor('status', {
        header: 'Status',
        cell: (info) => <Badge status={info.getValue()}>{info.getValue()}</Badge>,
      }),
      columnHelper.accessor('createdAt', {
        header: 'Created',
        cell: (info) => <span className="tabular-nums text-[var(--text-muted)]">{new Date(info.getValue()).toLocaleString()}</span>,
      }),
      columnHelper.display({
        id: 'actions',
        header: '',
        cell: () => <ChevronRight className="h-4 w-4 text-[var(--text-muted)]" />,
      }),
    ],
    []
  );

  const items = runsQ.data?.items || [];
  const table = useReactTable({
    data: items,
    columns,
    state: { globalFilter },
    onGlobalFilterChange: setGlobalFilter,
    getCoreRowModel: getCoreRowModel(),
    getFilteredRowModel: getFilteredRowModel(),
  });

  const updateFilter = (nextStatus, nextCursor = '') => {
    const next = new URLSearchParams();
    if (nextStatus) next.set('status', nextStatus);
    if (nextCursor) next.set('cursor', nextCursor);
    setSearchParams(next);
  };

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)]">Executions</h1>
          <p className="text-xs text-[var(--text-muted)]">
            Filterable workflow run history with URL-persisted state and cursor pagination.
          </p>
        </div>
        <Button size="sm" variant="outline" onClick={() => runsQ.refetch()}>
          <RefreshCw className="h-3.5 w-3.5" /> Refresh
        </Button>
      </div>

      {/* Quick Start Bar */}
      <Card>
        <CardHeader><CardTitle>Start New Execution</CardTitle></CardHeader>
        <CardContent>
          <form onSubmit={handleStart} className="flex flex-wrap items-center gap-3">
            <input
              aria-label="Definition name"
              value={defName}
              onChange={(e) => setDefName(e.target.value)}
              placeholder="Definition name"
              className="h-9 rounded-lg border border-[var(--border)] bg-[var(--bg-app)] px-3 text-xs"
            />
            <input
              aria-label="Version"
              type="number"
              min="1"
              value={defVersion}
              onChange={(e) => setDefVersion(e.target.value)}
              className="h-9 w-20 rounded-lg border border-[var(--border)] bg-[var(--bg-app)] px-3 text-xs"
            />
            <label className="flex items-center gap-1.5 text-xs text-[var(--text-secondary)]">
              <input type="checkbox" checked={failShipping} onChange={(e) => setFailShipping(e.target.checked)} />
              Inject shipping failure (Saga test)
            </label>
            <Button type="submit" size="sm" variant="primary" disabled={starting}>
              <Play className="h-3.5 w-3.5" /> {starting ? 'Starting...' : 'Start Run'}
            </Button>
          </form>
        </CardContent>
      </Card>

      {/* Filters */}
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--border)] bg-[var(--bg-surface)] p-3">
        <div className="relative">
          <Search className="pointer-events-none absolute left-2.5 top-2.5 h-3.5 w-3.5 text-[var(--text-muted)]" />
          <input
            value={globalFilter}
            onChange={(e) => setGlobalFilter(e.target.value)}
            placeholder="Filter visible runs..."
            aria-label="Search executions"
            className="h-8 w-64 rounded-lg border border-[var(--border)] bg-[var(--bg-app)] pl-8 pr-3 text-xs"
          />
        </div>

        <select
          aria-label="Filter by status"
          value={statusFilter}
          onChange={(e) => updateFilter(e.target.value, '')}
          className="h-8 rounded-lg border border-[var(--border)] bg-[var(--bg-app)] px-2.5 text-xs"
        >
          {STATUSES.map((s) => (
            <option key={s || 'ALL'} value={s}>{s || 'All Statuses'}</option>
          ))}
        </select>
      </div>

      {runsQ.isError && <ErrorState title="Failed to load executions" error={runsQ.error} onRetry={runsQ.refetch} />}

      {runsQ.isLoading ? (
        <Card><CardContent className="space-y-2 pt-5"><Skeleton className="h-8 w-full" /><Skeleton className="h-8 w-full" /></CardContent></Card>
      ) : items.length === 0 ? (
        <EmptyState
          title="No executions found"
          description="Start a workflow run above or adjust your status filter."
        />
      ) : (
        <Card>
          <CardContent className="overflow-x-auto pt-4">
            <table className="w-full border-collapse text-left text-xs">
              <thead>
                {table.getHeaderGroups().map((hg) => (
                  <tr key={hg.id} className="border-b border-[var(--border)] text-[var(--text-muted)]">
                    {hg.headers.map((h) => (
                      <th key={h.id} className="py-2 pr-3 font-medium">
                        {flexRender(h.column.columnDef.header, h.getContext())}
                      </th>
                    ))}
                  </tr>
                ))}
              </thead>
              <tbody>
                {table.getRowModel().rows.map((row) => (
                  <tr
                    key={row.id}
                    onClick={() => navigate(`/executions/${row.original.id}`)}
                    className="cursor-pointer border-b border-[var(--border)] last:border-0 hover:bg-[var(--bg-subtle)]"
                  >
                    {row.getVisibleCells().map((cell) => (
                      <td key={cell.id} className="py-2.5 pr-3">
                        {flexRender(cell.column.columnDef.cell, cell.getContext())}
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>

            <div className="mt-4 flex items-center justify-between">
              {cursor ? (
                <Button size="sm" variant="outline" onClick={() => updateFilter(statusFilter, '')}>
                  First Page
                </Button>
              ) : <span />}
              {runsQ.data?.nextCursor && (
                <Button size="sm" variant="outline" onClick={() => updateFilter(statusFilter, runsQ.data.nextCursor)}>
                  Next Page
                </Button>
              )}
            </div>
          </CardContent>
        </Card>
      )}
    </div>
  );
}
