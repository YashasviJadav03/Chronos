import React from 'react';
import { useQuery } from '@tanstack/react-query';
import { chronosApi } from '../../lib/api.js';
import { Sidebar } from './Sidebar.jsx';
import { Topbar } from './Topbar.jsx';
import { CommandPalette } from './CommandPalette.jsx';
import { DisconnectedState } from '../ui/StateFeedback.jsx';

export function AppShell({ children }) {
  const {
    data: health,
    isError: healthError,
    refetch: refetchHealth,
  } = useQuery({
    queryKey: ['health'],
    queryFn: chronosApi.getHealth,
    refetchInterval: 15_000,
    retry: 1,
  });

  return (
    <div className="flex min-h-screen bg-[var(--bg-app)] text-[var(--text-primary)]">
      <a href="#main-content" className="skip-link">
        Skip to content
      </a>

      <Sidebar health={health} />

      <div className="flex min-w-0 flex-1 flex-col">
        <Topbar />

        <main id="main-content" className="flex-1 p-4 sm:p-6">
          <div className="mx-auto max-w-[1400px] space-y-5">
            {healthError && <DisconnectedState onRetry={() => refetchHealth()} />}
            {children}
          </div>
        </main>
      </div>

      <CommandPalette />
    </div>
  );
}
