const API_BASE = (import.meta.env.VITE_API_BASE_URL || '').replace(/\/$/, '');
const TOKEN_KEY = 'chronos.authToken';
const API_KEY_STORAGE = 'chronos.apiKey';

export function getAuthHeaders() {
  const headers = {};
  try {
    const token = localStorage.getItem(TOKEN_KEY);
    const apiKey = localStorage.getItem(API_KEY_STORAGE);
    if (token) headers['Authorization'] = `Bearer ${token}`;
    else if (apiKey) headers['X-API-Key'] = apiKey;
  } catch {}
  return headers;
}

export function setAuthToken(token) {
  try {
    if (token) localStorage.setItem(TOKEN_KEY, token);
    else localStorage.removeItem(TOKEN_KEY);
  } catch {}
}

export function setStoredApiKey(key) {
  try {
    if (key) localStorage.setItem(API_KEY_STORAGE, key);
    else localStorage.removeItem(API_KEY_STORAGE);
  } catch {}
}

export function getStoredCredentials() {
  try {
    return {
      token: localStorage.getItem(TOKEN_KEY) || '',
      apiKey: localStorage.getItem(API_KEY_STORAGE) || '',
    };
  } catch {
    return { token: '', apiKey: '' };
  }
}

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
      ...getAuthHeaders(),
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
  getPrometheusMetrics: async () => {
    const url = `${API_BASE}/actuator/prometheus`;
    const res = await fetch(url, { headers: getAuthHeaders() });
    if (!res.ok) throw new ApiRequestError(res.status, { message: `HTTP ${res.status}` });
    return res.text();
  },
  demoLogin: async (role = 'OPERATOR') => {
    const data = await apiFetch('/api/v1/auth/demo-token', {
      method: 'POST',
      body: JSON.stringify({ role }),
    });
    if (data?.token) setAuthToken(data.token);
    return data;
  },
  getMe: () => apiFetch('/api/v1/auth/me'),
  createApiKey: (role = 'OPERATOR', ttlDays = 30) =>
    apiFetch('/api/v1/auth/keys', { method: 'POST', body: JSON.stringify({ role, ttlDays }) }),

  getOverview: () => apiFetch('/api/v1/overview'),
  listDefinitions: () => apiFetch('/api/v1/definitions'),
  getDefinition: (id) => apiFetch(`/api/v1/definitions/${id}`),
  registerDefinition: (definition) =>
    apiFetch('/api/v1/definitions', { method: 'POST', body: JSON.stringify(definition) }),

  listRuns: ({ status = '', cursor = '', limit = 20 } = {}) => {
    const q = new URLSearchParams({ limit: String(limit) });
    if (status) q.set('status', status);
    if (cursor) q.set('cursor', cursor);
    return apiFetch(`/api/v1/runs?${q.toString()}`);
  },
  startRun: ({ definitionName, definitionVersion, input, idempotencyKey }) =>
    apiFetch('/api/v1/runs', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey || `ui-${Date.now()}` },
      body: JSON.stringify({ definitionName, definitionVersion, input: input || {} }),
    }),
  getRun: (id) => apiFetch(`/api/v1/runs/${id}`),
  getRunEvents: (id, afterSeq = 0) => apiFetch(`/api/v1/runs/${id}/events?afterSeq=${afterSeq}`),
  getRunAttempts: (id) => apiFetch(`/api/v1/runs/${id}/attempts`),
  sendSignal: (id, { signalName, dedupeKey, payload }) =>
    apiFetch(`/api/v1/runs/${id}/signals`, {
      method: 'POST',
      body: JSON.stringify({ signalName, dedupeKey, payload: payload || {} }),
    }),
  cancelRun: (id) => apiFetch(`/api/v1/runs/${id}/cancel`, { method: 'POST' }),
  interveneRun: (id, nodeId) =>
    apiFetch(`/api/v1/runs/${id}/intervene`, { method: 'POST', body: JSON.stringify({ nodeId }) }),

  listWorkers: () => apiFetch('/api/v1/workers'),
  seedOrder: () => apiFetch('/api/v1/demo/seed-order', { method: 'POST' }),
  getDemoWorkerStatus: () => apiFetch('/api/v1/demo/worker/status'),
  startDemoWorker: () => apiFetch('/api/v1/demo/worker/start', { method: 'POST' }),
  stopDemoWorker: () => apiFetch('/api/v1/demo/worker/stop', { method: 'POST' }),
  armCrashOnNextPayment: () => apiFetch('/api/v1/demo/worker/crash-next-payment', { method: 'POST' }),
};
