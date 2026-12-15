const API_BASE = (import.meta.env.VITE_API_BASE_URL || '').replace(/\/$/, '');

export class ApiRequestError extends Error {
  constructor(status, payload) {
    super(payload?.message || `Request failed with HTTP ${status}`);
    this.status = status;
    this.code = payload?.code || 'HTTP_ERROR';
    this.details = payload?.details || [];
    this.requestId = payload?.requestId || null;
  }
}

export async function apiFetch(path, options = {}) {
  const url = path.startsWith('http') ? path : `${API_BASE}${path}`;
  const res = await fetch(url, {
    ...options,
    headers: {
      ...(options.body ? { 'Content-Type': 'application/json' } : {}),
      ...(options.headers || {}),
    },
  });

  const text = await res.text();
  let data = null;
  if (text) {
    try {
      data = JSON.parse(text);
    } catch {
      data = { message: text };
    }
  }

  if (!res.ok) {
    throw new ApiRequestError(res.status, data);
  }
  return data;
}

export const chronosApi = {
  getHealth: () => apiFetch('/actuator/health'),
  getOverview: () => apiFetch('/api/v1/overview'),
  listDefinitions: () => apiFetch('/api/v1/definitions'),
  listRuns: ({ status = '', cursor = '', limit = 20 } = {}) => {
    const q = new URLSearchParams({ limit: String(limit) });
    if (status) q.set('status', status);
    if (cursor) q.set('cursor', cursor);
    return apiFetch(`/api/v1/runs?${q.toString()}`);
  },
  listWorkers: () => apiFetch('/api/v1/workers'),
};
