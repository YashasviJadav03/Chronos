import React from 'react';
import { useNavigate } from 'react-router-dom';
import {
  Menu,
  PanelLeftClose,
  PanelLeftOpen,
  Search,
  Sun,
  Moon,
  Plus,
  BookOpen,
} from 'lucide-react';
import { Button } from '../ui/Button.jsx';
import { Badge } from '../ui/Badge.jsx';
import { useUiStore } from '../../store/uiStore.js';

export function Topbar() {
  const navigate = useNavigate();
  const {
    theme,
    toggleTheme,
    sidebarCollapsed,
    toggleSidebar,
    setMobileNavOpen,
    setCommandPaletteOpen,
  } = useUiStore();

  return (
    <header className="sticky top-0 z-30 flex h-14 shrink-0 items-center justify-between gap-3 border-b border-[var(--border)] bg-[var(--bg-surface)] px-4">
      <div className="flex items-center gap-2">
        <Button
          variant="ghost"
          size="icon"
          className="md:hidden"
          onClick={() => setMobileNavOpen(true)}
          aria-label="Open navigation menu"
        >
          <Menu className="h-4 w-4" />
        </Button>

        <Button
          variant="ghost"
          size="icon"
          className="hidden md:inline-flex"
          onClick={toggleSidebar}
          aria-label={sidebarCollapsed ? 'Expand sidebar' : 'Collapse sidebar'}
          title={sidebarCollapsed ? 'Expand sidebar' : 'Collapse sidebar'}
        >
          {sidebarCollapsed ? (
            <PanelLeftOpen className="h-4 w-4" />
          ) : (
            <PanelLeftClose className="h-4 w-4" />
          )}
        </Button>

        {/* Global Search / Command Palette Trigger */}
        <button
          type="button"
          onClick={() => setCommandPaletteOpen(true)}
          aria-label="Open global search and command palette"
          className="flex h-9 w-56 items-center justify-between gap-2 rounded-lg border border-[var(--border)] bg-[var(--bg-app)] px-3 text-xs text-[var(--text-muted)] transition-colors hover:border-[var(--border-strong)] hover:text-[var(--text-secondary)] sm:w-80 cursor-pointer"
        >
          <span className="flex items-center gap-2 truncate">
            <Search className="h-3.5 w-3.5 shrink-0" />
            <span className="truncate">Search workflows, runs, or commands...</span>
          </span>
          <kbd className="hidden shrink-0 whitespace-nowrap rounded border border-[var(--border)] bg-[var(--bg-surface)] px-1.5 py-0.5 font-mono text-[10px] text-[var(--text-muted)] sm:inline-block">
            Ctrl K
          </kbd>
        </button>
      </div>

      <div className="flex items-center gap-2">
        <Badge tone="neutral" className="hidden sm:inline-flex">
          <span className="h-1.5 w-1.5 rounded-full bg-emerald-500" />
          local-dev
        </Badge>

        <Button
          variant="ghost"
          size="icon"
          onClick={() => navigate('/docs')}
          aria-label="Open documentation"
          title="Documentation"
        >
          <BookOpen className="h-4 w-4" />
        </Button>

        <Button
          variant="ghost"
          size="icon"
          onClick={toggleTheme}
          aria-label={theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme'}
          title={theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme'}
        >
          {theme === 'dark' ? <Sun className="h-4 w-4" /> : <Moon className="h-4 w-4" />}
        </Button>

        <Button
          variant="primary"
          size="sm"
          onClick={() => navigate('/builder')}
        >
          <Plus className="h-3.5 w-3.5" />
          <span className="hidden sm:inline">Create workflow</span>
        </Button>
      </div>
    </header>
  );
}
