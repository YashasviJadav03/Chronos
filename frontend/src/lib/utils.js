import { clsx } from 'clsx';
import { twMerge } from 'tailwind-merge';

export function cn(...inputs) {
  return twMerge(clsx(inputs));
}

export function shortId(id) {
  if (!id) return '';
  return String(id).slice(0, 8);
}
