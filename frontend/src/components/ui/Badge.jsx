import React from 'react';
import { cn } from '../../lib/utils.js';

const TONES = {
  neutral: 'bg-slate-100 text-slate-700 border-slate-200 dark:bg-slate-800 dark:text-slate-300 dark:border-slate-700',
  info: 'bg-blue-50 text-blue-700 border-blue-200 dark:bg-blue-950/60 dark:text-blue-300 dark:border-blue-800',
  success: 'bg-emerald-50 text-emerald-700 border-emerald-200 dark:bg-emerald-950/60 dark:text-emerald-300 dark:border-emerald-800',
  warning: 'bg-amber-50 text-amber-800 border-amber-200 dark:bg-amber-950/60 dark:text-amber-300 dark:border-amber-800',
  danger: 'bg-red-50 text-red-700 border-red-200 dark:bg-red-950/60 dark:text-red-300 dark:border-red-800',
  compensation: 'bg-orange-50 text-orange-800 border-orange-200 dark:bg-orange-950/60 dark:text-orange-300 dark:border-orange-800',
};

const STATUS_TONE_MAP = {
  SUCCEEDED: 'success',
  UP: 'success',
  COMPENSATED: 'info',
  RUNNING: 'info',
  READY: 'info',
  LEASED: 'info',
  WAITING_SIGNAL: 'warning',
  WAITING_TIMER: 'warning',
  RETRY_WAIT: 'warning',
  PENDING: 'neutral',
  BLOCKED: 'neutral',
  COMPENSATING: 'compensation',
  CANCEL_REQUESTED: 'warning',
  CANCELLED: 'neutral',
  FAILED: 'danger',
  COMPENSATION_FAILED: 'danger',
  DOWN: 'danger',
  OFFLINE: 'danger',
};

export function Badge({ className, tone, status, children, ...props }) {
  const resolvedTone = tone || (status ? STATUS_TONE_MAP[status] : null) || 'neutral';
  return (
    <span
      className={cn(
        'inline-flex items-center gap-1.5 rounded-full border px-2.5 py-0.5 text-xs font-medium whitespace-nowrap',
        TONES[resolvedTone] || TONES.neutral,
        className
      )}
      {...props}
    >
      {children}
    </span>
  );
}
