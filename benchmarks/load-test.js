import http from 'k6/http';
import { check } from 'k6';

export const options = {
  stages: [
    { duration: '15s', target: 10 },
    { duration: '30s', target: 50 },
    { duration: '15s', target: 0 },
  ],
};

const BASE = __ENV.CHRONOS_URL || 'http://localhost:8080';

export default function () {
  const key = `k6-${__VU}-${__ITER}-${Date.now()}`;
  const res = http.post(
    `${BASE}/api/v1/runs`,
    JSON.stringify({ definitionName: 'order', definitionVersion: 1, input: { orderId: key } }),
    { headers: { 'Content-Type': 'application/json', 'Idempotency-Key': key } }
  );
  check(res, { 'accepted 202': (r) => r.status === 202 });
}
