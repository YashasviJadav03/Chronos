import React, { useState } from 'react';
import { AlertCircle, WifiOff, Inbox, RefreshCw, KeyRound } from 'lucide-react';
import { useQueryClient } from '@tanstack/react-query';
import { cn } from '../../lib/utils.js';
import { chronosApi } from '../../lib/api.js';
import { Button } from './Button.jsx';

export function Skeleton({ className }) {
  return (
    <div
      aria-hidden="true"
      className={cn('animate-pulse rounded-md bg-[var(--bg-subtle)]', className)}
    />
  );
}

export function EmptyState({ icon: Icon = Inbox, title, description, action }) {
  return (
    <div className="flex flex-col items-center justify-center rounded-xl border border-dashed border-[var(--border-strong)] bg-[var(--bg-surface)] px-6 py-12 text-center">
      <div className="mb-3 flex h-11 w-11 items-center justify-center rounded-full bg-[var(--bg-subtle)] text-[var(--text-muted)]">
        <Icon className="h-5 w-5" />
      </div>
      <h3 className="text-sm font-semibold text-[var(--text-primary)]">{title}</h3>
      {description && (
        <p className="mt-1 max-w-md text-xs text-[var(--text-muted)]">{description}</p>
      )}
      {action && <div className="mt-4">{action}</div>}
    </div>
  );
}

export function ErrorState({ title = 'Unable to load data', error, onRetry }) {
  const queryClient = useQueryClient();
  const [signingIn, setSigningIn] = useState(false);
  const isUnauth = error?.status === 401;

  const handleDemoSignIn = async () => {
    setSigningIn(true);
    try {
      await chronosApi.demoLogin('OPERATOR');
      await queryClient.invalidateQueries();
      onRetry?.();
    } finally {
      setSigningIn(false);
    }
  };

  return (
    <div
      role="alert"
      className="flex flex-col items-start gap-3 rounded-xl border border-red-200 bg-red-50/70 p-4 text-red-900 dark:border-red-900/60 dark:bg-red-950/30 dark:text-red-200"
    >
      <div className="flex items-center gap-2">
        <AlertCircle className="h-4 w-4 shrink-0 text-red-600 dark:text-red-400" />
        <span className="text-sm font-semibold">{title}</span>
      </div>
      <p className="text-xs opacity-90">
        {error?.message || 'An unexpected error occurred.'}
        {isUnauth && ' Sign in with a Demo Operator JWT or configure an API key in Settings.'}
      </p>
      <div className="flex flex-wrap gap-2">
        {isUnauth && (
          <Button size="sm" variant="primary" disabled={signingIn} onClick={handleDemoSignIn}>
            <KeyRound className="h-3.5 w-3.5" />
            {signingIn ? 'Signing in...' : 'Sign in as Demo Operator'}
          </Button>
        )}
        {onRetry && (
          <Button size="sm" variant="outline" onClick={onRetry}>
            <RefreshCw className="h-3.5 w-3.5" />
            Retry
          </Button>
        )}
      </div>
    </div>
  );
}

export function DisconnectedState({ onRetry }) {
  return (
    <div
      role="status"
      className="flex items-center justify-between gap-4 rounded-xl border border-amber-200 bg-amber-50 px-4 py-3 text-amber-900 dark:border-amber-900/60 dark:bg-amber-950/30 dark:text-amber-200"
    >
      <div className="flex items-center gap-2.5">
        <WifiOff className="h-4 w-4 shrink-0" />
        <div className="text-xs">
          <span className="font-semibold">Backend unreachable.</span>{' '}
          Ensure <code className="font-mono">engine-api</code> is running on port 8080.
        </div>
      </div>
      {onRetry && (
        <Button size="sm" variant="outline" onClick={onRetry}>
          Reconnect
        </Button>
      )}
    </div>
  );
}
