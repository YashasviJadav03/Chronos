import React from 'react';

const STATUS_COLORS = {
  BLOCKED: '#475569',
  READY: '#3b82f6',
  LEASED: '#8b5cf6',
  RETRY_WAIT: '#f59e0b',
  WAITING_SIGNAL: '#eab308',
  WAITING_TIMER: '#06b6d4',
  SUCCEEDED: '#22c55e',
  FAILED: '#ef4444',
  COMPENSATING: '#f97316',
  COMPENSATED: '#14b8a6',
  COMPENSATION_FAILED: '#dc2626',
};

export default function DagGraph({ nodes = [], steps = [] }) {
  if (!nodes.length) {
    return <p className="muted">No nodes to display.</p>;
  }

  const stepMap = new Map(steps.map((s) => [s.nodeId, s]));

  // Compute topological depth for clean left-to-right layout
  const depthMap = new Map();
  const nodeMap = new Map(nodes.map((n) => [n.id, n]));
  const getDepth = (id, visiting = new Set()) => {
    if (depthMap.has(id)) return depthMap.get(id);
    if (visiting.has(id)) return 0;
    visiting.add(id);
    const node = nodeMap.get(id);
    const deps = node?.dependsOn || [];
    const d = deps.length === 0 ? 0 : 1 + Math.max(...deps.map((dep) => getDepth(dep, visiting)));
    depthMap.set(id, d);
    return d;
  };
  nodes.forEach((n) => getDepth(n.id));

  const levels = new Map();
  nodes.forEach((n) => {
    const d = depthMap.get(n.id) || 0;
    if (!levels.has(d)) levels.set(d, []);
    levels.get(d).push(n);
  });

  const colWidth = 190;
  const rowHeight = 92;
  const nodeW = 148;
  const nodeH = 56;
  const coords = new Map();
  let maxRows = 1;
  const maxDepth = Math.max(0, ...levels.keys());

  for (const [d, group] of levels.entries()) {
    maxRows = Math.max(maxRows, group.length);
    group.forEach((n, idx) => {
      coords.set(n.id, {
        x: 24 + d * colWidth,
        y: 24 + idx * rowHeight,
      });
    });
  }

  const svgWidth = Math.max(400, (maxDepth + 1) * colWidth + 30);
  const svgHeight = Math.max(140, maxRows * rowHeight + 30);

  return (
    <div className="dag-scroll" role="region" aria-label="Workflow DAG visualization">
      <svg width={svgWidth} height={svgHeight} className="dag-svg">
        <defs>
          <marker id="arrow" markerWidth="8" markerHeight="8" refX="7" refY="4" orient="auto">
            <path d="M0,0 L8,4 L0,8 Z" fill="#64748b" />
          </marker>
        </defs>

        {nodes.flatMap((n) =>
          (n.dependsOn || []).map((dep) => {
            const from = coords.get(dep);
            const to = coords.get(n.id);
            if (!from || !to) return null;
            return (
              <line
                key={`${dep}->${n.id}`}
                x1={from.x + nodeW}
                y1={from.y + nodeH / 2}
                x2={to.x}
                y2={to.y + nodeH / 2}
                stroke="#64748b"
                strokeWidth="2"
                markerEnd="url(#arrow)"
              />
            );
          })
        )}

        {nodes.map((n) => {
          const pos = coords.get(n.id);
          const step = stepMap.get(n.id);
          const status = step?.status || 'PREVIEW';
          const fill = STATUS_COLORS[status] || '#334155';
          return (
            <g key={n.id} transform={`translate(${pos.x}, ${pos.y})`}>
              <rect
                width={nodeW}
                height={nodeH}
                rx="10"
                fill="#0f172a"
                stroke={fill}
                strokeWidth="2.5"
              />
              <text x="12" y="22" fill="#f8fafc" fontSize="13" fontWeight="600">
                {n.id}
              </text>
              <text x="12" y="38" fill="#94a3b8" fontSize="11">
                {n.type}
              </text>
              <text x="12" y="51" fill={fill} fontSize="10" fontWeight="700">
                {status}
              </text>
            </g>
          );
        })}
      </svg>
    </div>
  );
}
