import React, { useCallback, useMemo, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { useQueryClient } from '@tanstack/react-query';
import {
  ReactFlow,
  Background,
  Controls,
  MiniMap,
  addEdge,
  useNodesState,
  useEdgesState,
} from '@xyflow/react';
import '@xyflow/react/dist/style.css';
import Editor from '@monaco-editor/react';
import { Save, Play, CheckCircle2, AlertCircle, Plus, Undo2, Code2, Network } from 'lucide-react';
import { toast } from 'sonner';
import { chronosApi } from '../lib/api.js';
import { useUiStore } from '../store/uiStore.js';
import { Card, CardContent, CardHeader, CardTitle } from '../components/ui/Card.jsx';
import { Button } from '../components/ui/Button.jsx';
import { Badge } from '../components/ui/Badge.jsx';

const ALLOWED_TYPES = [
  'inventory.reserve',
  'inventory.release',
  'payment.charge',
  'payment.refund',
  'shipping.create',
  'email.send',
  'signal.wait',
  'timer.wait',
];

const DEFAULT_DEF = {
  name: 'order',
  version: 1,
  nodes: [
    { id: 'reserve', type: 'inventory.reserve', dependsOn: [], compensate: 'inventory.release' },
    { id: 'charge', type: 'payment.charge', dependsOn: ['reserve'], compensate: 'payment.refund' },
    { id: 'approval', type: 'signal.wait', dependsOn: ['charge'], signal: 'approve' },
    { id: 'ship', type: 'shipping.create', dependsOn: ['approval'] },
    { id: 'notify', type: 'email.send', dependsOn: ['ship'] },
  ],
};

function toFlow(def) {
  const nodes = (def.nodes || []).map((n, idx) => ({
    id: n.id,
    position: { x: 40 + (idx % 3) * 230, y: 40 + Math.floor(idx / 3) * 120 },
    data: { label: `${n.id}\n(${n.type})`, raw: n },
    style: {
      border: '1.5px solid var(--accent)',
      borderRadius: 10,
      background: 'var(--bg-surface)',
      color: 'var(--text-primary)',
      fontSize: 12,
      padding: 8,
      width: 175,
    },
  }));
  const edges = (def.nodes || []).flatMap((n) =>
    (n.dependsOn || []).map((dep) => ({
      id: `${dep}->${n.id}`,
      source: dep,
      target: n.id,
      animated: true,
    }))
  );
  return { nodes, edges };
}

function validateDefClient(def) {
  const errors = [];
  if (!def?.name?.trim()) errors.push('Definition name is required.');
  if (!def?.version || def.version < 1) errors.push('Version must be >= 1.');
  if (!Array.isArray(def?.nodes) || def.nodes.length === 0) errors.push('At least one node is required.');
  const ids = new Set();
  for (const n of def?.nodes || []) {
    if (!n.id?.trim()) errors.push('Node ID cannot be blank.');
    if (ids.has(n.id)) errors.push(`Duplicate node ID: ${n.id}`);
    ids.add(n.id);
    if (!ALLOWED_TYPES.includes(n.type)) errors.push(`Unsupported type on ${n.id}: ${n.type}`);
    if (n.type === 'signal.wait' && !n.signal?.trim()) errors.push(`signal.wait node ${n.id} requires a signal name.`);
    if (n.type === 'timer.wait' && (!n.timerSeconds || n.timerSeconds < 1)) errors.push(`timer.wait node ${n.id} requires timerSeconds >= 1.`);
  }
  for (const n of def?.nodes || []) {
    for (const dep of n.dependsOn || []) {
      if (!ids.has(dep)) errors.push(`Node ${n.id} references unknown dependency: ${dep}`);
      if (dep === n.id) errors.push(`Node ${n.id} cannot depend on itself.`);
    }
  }
  return errors;
}

export function VisualBuilderPage() {
  const location = useLocation();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const theme = useUiStore((s) => s.theme);

  const initialDef = useMemo(() => {
    const passed = location.state?.definition;
    if (passed) {
      return { ...passed, version: (passed.version || 1) + 1 };
    }
    return DEFAULT_DEF;
  }, [location.state]);

  const [def, setDef] = useState(initialDef);
  const [history, setHistory] = useState([]);
  const [jsonText, setJsonText] = useState(() => JSON.stringify(initialDef, null, 2));
  const [viewTab, setViewTab] = useState('split');
  const [selectedNodeId, setSelectedNodeId] = useState(initialDef.nodes[0]?.id || null);
  const [saving, setSaving] = useState(false);

  const initialFlow = useMemo(() => toFlow(initialDef), [initialDef]);
  const [rfNodes, setRfNodes, onNodesChange] = useNodesState(initialFlow.nodes);
  const [rfEdges, setRfEdges, onEdgesChange] = useEdgesState(initialFlow.edges);

  const syncFromDef = useCallback((nextDef, pushHistory = true) => {
    if (pushHistory) setHistory((h) => [...h.slice(-15), def]);
    setDef(nextDef);
    setJsonText(JSON.stringify(nextDef, null, 2));
    const flow = toFlow(nextDef);
    setRfNodes(flow.nodes);
    setRfEdges(flow.edges);
  }, [def, setRfNodes, setRfEdges]);

  const handleUndo = () => {
    if (history.length === 0) return;
    const prev = history[history.length - 1];
    setHistory((h) => h.slice(0, -1));
    syncFromDef(prev, false);
  };

  const onConnect = useCallback(
    (params) => {
      setRfEdges((eds) => addEdge(params, eds));
      const nextNodes = def.nodes.map((n) =>
        n.id === params.target && !n.dependsOn.includes(params.source)
          ? { ...n, dependsOn: [...n.dependsOn, params.source] }
          : n
      );
      syncFromDef({ ...def, nodes: nextNodes });
    },
    [def, setRfEdges, syncFromDef]
  );

  const addPaletteNode = (type) => {
    const id = `${type.split('.')[0]}-${def.nodes.length + 1}`;
    const newNode = {
      id,
      type,
      dependsOn: [],
      ...(type === 'signal.wait' ? { signal: 'approve' } : {}),
      ...(type === 'timer.wait' ? { timerSeconds: 5 } : {}),
    };
    syncFromDef({ ...def, nodes: [...def.nodes, newNode] });
    setSelectedNodeId(id);
  };

  const updateSelectedNode = (patch) => {
    const nextNodes = def.nodes.map((n) => (n.id === selectedNodeId ? { ...n, ...patch } : n));
    syncFromDef({ ...def, nodes: nextNodes });
  };

  const handleJsonChange = (val) => {
    setJsonText(val || '');
    try {
      const parsed = JSON.parse(val || '{}');
      setDef(parsed);
      const flow = toFlow(parsed);
      setRfNodes(flow.nodes);
      setRfEdges(flow.edges);
    } catch {
      // keep raw text while user is typing
    }
  };

  const validationErrors = useMemo(() => validateDefClient(def), [def]);

  const handleSave = async (andRun = false) => {
    if (validationErrors.length > 0) {
      toast.error(validationErrors[0]);
      return;
    }
    setSaving(true);
    try {
      const saved = await chronosApi.registerDefinition(def);
      await queryClient.invalidateQueries({ queryKey: ['definitions'] });
      toast.success(`Registered ${saved.name} v${saved.version}`);
      if (andRun) {
        const run = await chronosApi.startRun({
          definitionName: saved.name,
          definitionVersion: saved.version,
          input: { orderId: `ord-${Date.now()}` },
          idempotencyKey: `builder-${saved.name}-v${saved.version}-${Date.now()}`,
        });
        navigate(`/executions/${run.runId}`);
      } else {
        navigate('/workflows');
      }
    } catch (err) {
      toast.error(err.message + (err.details?.length ? `: ${err.details.join('; ')}` : ''));
    } finally {
      setSaving(false);
    }
  };

  const selectedNode = def.nodes?.find((n) => n.id === selectedNodeId);

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)]">Visual Workflow Builder</h1>
          <p className="text-xs text-[var(--text-muted)]">
            Design DAG dependencies visually, synchronize with Monaco JSON, validate, and register immutable versions.
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <Button size="sm" variant="outline" disabled={history.length === 0} onClick={handleUndo}>
            <Undo2 className="h-3.5 w-3.5" /> Undo
          </Button>
          <Button size="sm" variant={viewTab === 'split' ? 'secondary' : 'outline'} onClick={() => setViewTab('split')}>
            <Network className="h-3.5 w-3.5" /> Split
          </Button>
          <Button size="sm" variant={viewTab === 'json' ? 'secondary' : 'outline'} onClick={() => setViewTab('json')}>
            <Code2 className="h-3.5 w-3.5" /> JSON
          </Button>
          <Button size="sm" variant="outline" disabled={saving} onClick={() => handleSave(false)}>
            <Save className="h-3.5 w-3.5" /> Register
          </Button>
          <Button size="sm" variant="primary" disabled={saving} onClick={() => handleSave(true)}>
            <Play className="h-3.5 w-3.5" /> Register &amp; Run
          </Button>
        </div>
      </div>

      {/* Metadata + Validation */}
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--border)] bg-[var(--bg-surface)] p-3">
        <div className="flex flex-wrap items-center gap-3">
          <label className="flex items-center gap-1.5 text-xs">
            <span className="text-[var(--text-muted)]">Name</span>
            <input
              value={def.name || ''}
              onChange={(e) => syncFromDef({ ...def, name: e.target.value })}
              className="h-8 rounded-md border border-[var(--border)] bg-[var(--bg-app)] px-2 text-xs"
            />
          </label>
          <label className="flex items-center gap-1.5 text-xs">
            <span className="text-[var(--text-muted)]">Version</span>
            <input
              type="number"
              min="1"
              value={def.version || 1}
              onChange={(e) => syncFromDef({ ...def, version: Number(e.target.value) })}
              className="h-8 w-16 rounded-md border border-[var(--border)] bg-[var(--bg-app)] px-2 text-xs"
            />
          </label>
        </div>

        {validationErrors.length === 0 ? (
          <Badge tone="success"><CheckCircle2 className="h-3.5 w-3.5" /> DAG Valid</Badge>
        ) : (
          <Badge tone="danger"><AlertCircle className="h-3.5 w-3.5" /> {validationErrors[0]}</Badge>
        )}
      </div>

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-12">
        {/* Palette */}
        <Card className="lg:col-span-2">
          <CardHeader><CardTitle>Add Step</CardTitle></CardHeader>
          <CardContent className="space-y-1.5">
            {ALLOWED_TYPES.map((type) => (
              <button
                key={type}
                type="button"
                onClick={() => addPaletteNode(type)}
                className="flex w-full items-center justify-between rounded-lg border border-[var(--border)] bg-[var(--bg-app)] px-2.5 py-1.5 text-left font-mono text-[11px] text-[var(--text-secondary)] hover:border-[var(--accent)] hover:text-[var(--text-primary)] cursor-pointer"
              >
                <span className="truncate">{type}</span>
                <Plus className="h-3 w-3 shrink-0" />
              </button>
            ))}
          </CardContent>
        </Card>

        {/* Canvas & Monaco */}
        <div className="space-y-4 lg:col-span-7">
          {viewTab !== 'json' && (
            <div className="h-[380px] overflow-hidden rounded-xl border border-[var(--border)] bg-[var(--bg-surface)]">
              <ReactFlow
                nodes={rfNodes}
                edges={rfEdges}
                onNodesChange={onNodesChange}
                onEdgesChange={onEdgesChange}
                onConnect={onConnect}
                onNodeClick={(_, node) => setSelectedNodeId(node.id)}
                fitView
              >
                <Background />
                <Controls />
                <MiniMap />
              </ReactFlow>
            </div>
          )}

          <Card>
            <CardHeader><CardTitle>Synchronized JSON (Monaco Editor)</CardTitle></CardHeader>
            <CardContent>
              <div className="h-64 overflow-hidden rounded-lg border border-[var(--border)]">
                <Editor
                  height="100%"
                  language="json"
                  theme={theme === 'dark' ? 'vs-dark' : 'light'}
                  value={jsonText}
                  onChange={handleJsonChange}
                  options={{ minimap: { enabled: false }, fontSize: 12, scrollBeyondLastLine: false }}
                />
              </div>
            </CardContent>
          </Card>
        </div>

        {/* Step Config */}
        <Card className="lg:col-span-3">
          <CardHeader><CardTitle>Step Inspector</CardTitle></CardHeader>
          <CardContent>
            {!selectedNode ? (
              <p className="text-xs text-[var(--text-muted)]">Click a node on the canvas to configure it.</p>
            ) : (
              <div className="space-y-3 text-xs">
                <div>
                  <label className="block text-[var(--text-muted)]">Node ID</label>
                  <div className="mt-1 font-mono font-semibold">{selectedNode.id}</div>
                </div>
                <div>
                  <label className="block text-[var(--text-muted)]">Handler Type</label>
                  <select
                    value={selectedNode.type}
                    onChange={(e) => updateSelectedNode({ type: e.target.value })}
                    className="mt-1 h-8 w-full rounded-md border border-[var(--border)] bg-[var(--bg-app)] px-2"
                  >
                    {ALLOWED_TYPES.map((t) => <option key={t} value={t}>{t}</option>)}
                  </select>
                </div>
                <div>
                  <label className="block text-[var(--text-muted)]">Compensation Handler</label>
                  <select
                    value={selectedNode.compensate || ''}
                    onChange={(e) => updateSelectedNode({ compensate: e.target.value || undefined })}
                    className="mt-1 h-8 w-full rounded-md border border-[var(--border)] bg-[var(--bg-app)] px-2"
                  >
                    <option value="">None</option>
                    {ALLOWED_TYPES.map((t) => <option key={t} value={t}>{t}</option>)}
                  </select>
                </div>
                {selectedNode.type === 'signal.wait' && (
                  <div>
                    <label className="block text-[var(--text-muted)]">Signal Name</label>
                    <input
                      value={selectedNode.signal || ''}
                      onChange={(e) => updateSelectedNode({ signal: e.target.value })}
                      className="mt-1 h-8 w-full rounded-md border border-[var(--border)] bg-[var(--bg-app)] px-2"
                    />
                  </div>
                )}
                {selectedNode.type === 'timer.wait' && (
                  <div>
                    <label className="block text-[var(--text-muted)]">Timer Seconds</label>
                    <input
                      type="number"
                      min="1"
                      value={selectedNode.timerSeconds || 5}
                      onChange={(e) => updateSelectedNode({ timerSeconds: Number(e.target.value) })}
                      className="mt-1 h-8 w-full rounded-md border border-[var(--border)] bg-[var(--bg-app)] px-2"
                    />
                  </div>
                )}
                <div>
                  <label className="block text-[var(--text-muted)]">Depends On</label>
                  <div className="mt-1 font-mono text-[11px] text-[var(--text-secondary)]">
                    {(selectedNode.dependsOn || []).join(', ') || 'Root node (no prerequisites)'}
                  </div>
                </div>
              </div>
            )}
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
