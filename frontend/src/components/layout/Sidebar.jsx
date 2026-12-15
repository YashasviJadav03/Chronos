import React from 'react';
import { NavLink } from 'react-router-dom';
import {
  LayoutDashboard,
  Workflow,
  GitBranchPlus,
  PlayCircle,
  Cpu,
  FlaskConical,
  Activity,
  Settings,
  BookOpen,
  Rocket,
  X,
} from 'lucide-react';
import { cn } from '../../lib/utils.js';
import { useUiStore } from '../../store/uiStore.js';

export const NAV_GROUPS = [
  {
    label: 'Platform',
    items: [
      { to: '/', label: 'Overview', icon: LayoutDashboard, end: true },
      { to: '/workflows', label: 'Workflows', icon: Workflow },
      { to: '/builder', label: 'Visual Builder', icon: GitBranchPlus },
      { to: '/executions', label: 'Executions', icon: PlayCircle },
    ],
  },
  {
    label: 'Operations',
    items: [
      { to: '/workers', label: 'Workers', icon: Cpu },
      { to: '/chaos', label: 'Chaos Lab', icon: FlaskConical },
      { to: '/observability', label: 'Observability', icon: Activity },
    ],
  },
  {
    label: 'System',
    items: [
      { to: '/settings', label: 'Settings', icon: Settings },
      { to: '/docs', label: 'Documentation', icon: BookOpen },
    ],
  },
];

function SidebarContent({ collapsed, health, onNavigate }) {
  const apiUp = health?.status === 'UP';
  const dbUp = health?.components?.db?.status === 'UP';

  return (
    <div className="flex h-full flex-col justify-between bg-[var(--bg-sidebar)] text-[var(--text-primary)]">
      <div>
        {/* Brand */}
        <div className={cn('flex h-14 items-center border-b border-[var(--border)] px-3.5', collapsed ? 'justify-center' : 'justify-between')}>
          <NavLink to="/" onClick={onNavigate} className="flex items-center gap-2.5 no-underline">
            <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-[var(--accent)] text-sm font-bold text-white shadow-xs">
              C
            </div>
            {!collapsed && (
              <div className="leading-tight">
                <div className="text-sm font-semibold tracking-tight text-[var(--text-primary)]">Chronos</div>
                <div className="text-[11px] text-[var(--text-muted)]">Durable Saga Engine</div>
              </div>
            )}
          </NavLink>
          {onNavigate && (
            <button
              type="button"
              onClick={onNavigate}
              aria-label="Close navigation menu"
              className="rounded-md p-1 text-[var(--text-muted)] hover:bg-[var(--bg-subtle)] md:hidden"
            >
              <X className="h-4 w-4" />
            </button>
          )}
        </div>

        {/* Navigation Groups */}
        <nav aria-label="Primary navigation" className="space-y-5 px-2.5 py-4">
          {NAV_GROUPS.map((group) => (
            <div key={group.label}>
              {!collapsed && (
                <div className="mb-1.5 px-2.5 text-[11px] font-semibold uppercase tracking-wider text-[var(--text-muted)]">
                  {group.label}
                </div>
              )}
              <ul className="m-0 list-none space-y-0.5 p-0">
                {group.items.map((item) => {
                  const Icon = item.icon;
                  return (
                    <li key={item.to}>
                      <NavLink
                        to={item.to}
                        end={item.end}
                        onClick={onNavigate}
                        title={collapsed ? item.label : undefined}
                        className={({ isActive }) =>
                          cn(
                            'flex items-center gap-2.5 rounded-lg px-2.5 py-2 text-sm font-medium no-underline transition-colors',
                            collapsed && 'justify-center px-2',
                            isActive
                              ? 'bg-[var(--accent-soft)] text-[var(--accent)]'
                              : 'text-[var(--text-secondary)] hover:bg-[var(--bg-subtle)] hover:text-[var(--text-primary)]'
                          )
                        }
                      >
                        <Icon className="h-4 w-4 shrink-0" />
                        {!collapsed && <span className="truncate">{item.label}</span>}
                      </NavLink>
                    </li>
                  );
                })}
              </ul>
            </div>
          ))}
        </nav>
      </div>

      {/* Footer */}
      <div className="space-y-2.5 border-t border-[var(--border)] p-3">
        {!collapsed && (
          <NavLink
            to="/builder"
            onClick={onNavigate}
            className="block rounded-lg border border-[var(--border)] bg-[var(--bg-surface)] p-3 no-underline transition-colors hover:border-[var(--border-strong)]"
          >
            <div className="flex items-center gap-2 text-xs font-semibold text-[var(--text-primary)]">
              <Rocket className="h-3.5 w-3.5 text-[var(--accent)]" />
              Quick start
            </div>
            <p className="mt-1 text-[11px] leading-relaxed text-[var(--text-muted)]">
              Design and run your first durable DAG workflow.
            </p>
          </NavLink>
        )}

        <div
          className={cn(
            'flex items-center gap-3 rounded-lg border border-[var(--border)] bg-[var(--bg-surface)] px-2.5 py-2 text-[11px]',
            collapsed && 'flex-col gap-1.5 px-1.5'
          )}
          title={`API: ${health?.status || 'CHECKING'} | DB: ${health?.components?.db?.status || 'UNKNOWN'}`}
        >
          <span className="inline-flex items-center gap-1.5 text-[var(--text-secondary)]">
            <span className={cn('h-2 w-2 rounded-full', apiUp ? 'bg-emerald-500' : 'bg-red-500')} />
            {!collapsed && <span>API: {health?.status || '...'}</span>}
          </span>
          <span className="inline-flex items-center gap-1.5 text-[var(--text-secondary)]">
            <span className={cn('h-2 w-2 rounded-full', dbUp ? 'bg-emerald-500' : 'bg-amber-500')} />
            {!collapsed && <span>DB: {health?.components?.db?.status || '...'}</span>}
          </span>
        </div>
      </div>
    </div>
  );
}

export function Sidebar({ health }) {
  const { sidebarCollapsed, mobileNavOpen, setMobileNavOpen } = useUiStore();

  return (
    <>
      {/* Desktop Sidebar */}
      <aside
        className={cn(
          'hidden shrink-0 border-r border-[var(--border)] transition-[width] duration-200 md:block',
          sidebarCollapsed ? 'w-[68px]' : 'w-60'
        )}
      >
        <SidebarContent collapsed={sidebarCollapsed} health={health} />
      </aside>

      {/* Mobile Drawer */}
      {mobileNavOpen && (
        <div className="fixed inset-0 z-40 flex md:hidden">
          <div
            className="fixed inset-0 bg-black/50"
            onClick={() => setMobileNavOpen(false)}
            aria-hidden="true"
          />
          <aside className="relative z-50 w-64 border-r border-[var(--border)] bg-[var(--bg-sidebar)] shadow-xl">
            <SidebarContent
              collapsed={false}
              health={health}
              onNavigate={() => setMobileNavOpen(false)}
            />
          </aside>
        </div>
      )}
    </>
  );
}
