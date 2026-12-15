import React, { useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Search, ArrowRight, Workflow, PlayCircle, Compass, Sun, Moon } from 'lucide-react';
import { chronosApi } from '../../lib/api.js';
import { shortId, cn } from '../../lib/utils.js';
import { useUiStore } from '../../store/uiStore.js';
import { NAV_GROUPS } from './Sidebar.jsx';

export function CommandPalette() {
  const navigate = useNavigate();
  const { commandPaletteOpen, setCommandPaletteOpen, theme, toggleTheme } = useUiStore();
  const [query, setQuery] = useState('');
  const [activeIndex, setActiveIndex] = useState(0);
  const inputRef = useRef(null);

  const { data: definitions = [] } = useQuery({
    queryKey: ['definitions'],
    queryFn: chronosApi.listDefinitions,
    enabled: commandPaletteOpen,
    staleTime: 10_000,
  });

  const { data: runsPage } = useQuery({
    queryKey: ['runs', 'palette'],
    queryFn: () => chronosApi.listRuns({ limit: 10 }),
    enabled: commandPaletteOpen,
    staleTime: 5_000,
  });

  // Global Ctrl+K / Cmd+K shortcut
  useEffect(() => {
    const onKeyDown = (e) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        setCommandPaletteOpen(!commandPaletteOpen);
      } else if (e.key === 'Escape' && commandPaletteOpen) {
        e.preventDefault();
        setCommandPaletteOpen(false);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [commandPaletteOpen, setCommandPaletteOpen]);

  useEffect(() => {
    if (commandPaletteOpen) {
      setQuery('');
      setActiveIndex(0);
      setTimeout(() => inputRef.current?.focus(), 10);
    }
  }, [commandPaletteOpen]);

  const items = useMemo(() => {
    const q = query.trim().toLowerCase();
    const list = [];

    // Navigation pages
    NAV_GROUPS.forEach((group) => {
      group.items.forEach((item) => {
        list.push({
          id: `nav:${item.to}`,
          group: 'Pages',
          title: item.label,
          subtitle: item.to,
          icon: Compass,
          action: () => navigate(item.to),
        });
      });
    });

    // Quick actions
    list.push({
      id: 'action:theme',
      group: 'Actions',
      title: theme === 'dark' ? 'Switch to Light Theme' : 'Switch to Dark Theme',
      subtitle: 'Toggle application appearance',
      icon: theme === 'dark' ? Sun : Moon,
      action: () => toggleTheme(),
    });

    // Live workflow definitions
    (definitions || []).forEach((d) => {
      list.push({
        id: `def:${d.id}`,
        group: 'Workflows',
        title: `${d.name} v${d.version}`,
        subtitle: `${d.definition?.nodes?.length || 0} steps · ${shortId(d.id)}`,
        icon: Workflow,
        action: () => navigate('/workflows'),
      });
    });

    // Live recent runs
    (runsPage?.items || []).forEach((r) => {
      list.push({
        id: `run:${r.id}`,
        group: 'Executions',
        title: `Run ${shortId(r.id)} (${r.status})`,
        subtitle: r.startKey,
        icon: PlayCircle,
        action: () => navigate(`/executions/${r.id}`),
      });
    });

    if (!q) return list.slice(0, 14);
    return list
      .filter(
        (it) =>
          it.title.toLowerCase().includes(q) ||
          it.subtitle.toLowerCase().includes(q) ||
          it.group.toLowerCase().includes(q)
      )
      .slice(0, 14);
  }, [query, definitions, runsPage, navigate, theme, toggleTheme]);

  useEffect(() => {
    setActiveIndex(0);
  }, [query]);

  if (!commandPaletteOpen) return null;

  const handleKeyDown = (e) => {
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      setActiveIndex((i) => (items.length ? (i + 1) % items.length : 0));
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      setActiveIndex((i) => (items.length ? (i - 1 + items.length) % items.length : 0));
    } else if (e.key === 'Enter' && items[activeIndex]) {
      e.preventDefault();
      items[activeIndex].action();
      setCommandPaletteOpen(false);
    }
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-start justify-center bg-black/50 px-4 pt-[12vh] backdrop-blur-[1px]"
      role="dialog"
      aria-modal="true"
      aria-label="Command palette"
      onClick={() => setCommandPaletteOpen(false)}
    >
      <div
        className="w-full max-w-xl overflow-hidden rounded-xl border border-[var(--border)] bg-[var(--bg-surface)] shadow-2xl"
        onClick={(e) => e.stopPropagation()}
        onKeyDown={handleKeyDown}
      >
        <div className="flex items-center gap-2.5 border-b border-[var(--border)] px-3.5 py-3">
          <Search className="h-4 w-4 text-[var(--text-muted)]" />
          <input
            ref={inputRef}
            type="text"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Jump to workflow, execution ID, or page..."
            aria-label="Search command palette"
            className="w-full border-0 bg-transparent text-sm text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none"
          />
          <kbd className="rounded border border-[var(--border)] px-1.5 py-0.5 font-mono text-[10px] text-[var(--text-muted)]">
            ESC
          </kbd>
        </div>

        <div className="max-h-80 overflow-y-auto p-2">
          {items.length === 0 ? (
            <div className="px-3 py-8 text-center text-xs text-[var(--text-muted)]">
              No matching pages, workflows, or executions.
            </div>
          ) : (
            <ul className="m-0 list-none space-y-0.5 p-0" role="listbox">
              {items.map((item, idx) => {
                const Icon = item.icon;
                const active = idx === activeIndex;
                return (
                  <li key={item.id} role="option" aria-selected={active}>
                    <button
                      type="button"
                      onMouseEnter={() => setActiveIndex(idx)}
                      onClick={() => {
                        item.action();
                        setCommandPaletteOpen(false);
                      }}
                      className={cn(
                        'flex w-full items-center justify-between gap-3 rounded-lg px-3 py-2 text-left text-sm cursor-pointer transition-colors',
                        active
                          ? 'bg-[var(--accent-soft)] text-[var(--accent)]'
                          : 'text-[var(--text-primary)] hover:bg-[var(--bg-subtle)]'
                      )}
                    >
                      <span className="flex items-center gap-2.5 truncate">
                        <Icon className="h-4 w-4 shrink-0 opacity-80" />
                        <span className="truncate font-medium">{item.title}</span>
                        <span className="truncate text-xs text-[var(--text-muted)]">{item.subtitle}</span>
                      </span>
                      <span className="flex items-center gap-1.5 text-[11px] text-[var(--text-muted)]">
                        <span>{item.group}</span>
                        <ArrowRight className="h-3 w-3" />
                      </span>
                    </button>
                  </li>
                );
              })}
            </ul>
          )}
        </div>
      </div>
    </div>
  );
}
