const API_BASE = (import.meta.env.VITE_API_BASE_URL || 'https://blinkut-gateway-36g1.onrender.com').replace(/\/$/, '');

export class ApiError extends Error {
  constructor(message, { status, code, correlationId, retryAfter, position }) {
    super(message);
    this.status = status;
    this.code = code;
    this.correlationId = correlationId;
    this.retryAfter = retryAfter;
    this.position = position;
  }
}

export async function api(path, { method = 'GET', token, body, headers = {} } = {}) {
  const requestHeaders = { ...headers };
  if (token) requestHeaders.Authorization = `Bearer ${token}`;
  if (body !== undefined) requestHeaders['Content-Type'] = 'application/json';
  const response = await fetch(`${API_BASE}${path}`, {
    method,
    headers: requestHeaders,
    body: body === undefined ? undefined : JSON.stringify(body)
  });
  const correlationId = response.headers.get('X-Correlation-Id');
  const retryAfter = Number(response.headers.get('Retry-After') || '0');
  const text = await response.text();
  const payload = text ? safeJson(text) : null;
  if (!response.ok) {
    throw new ApiError(payload?.message || `Request failed with ${response.status}`, {
      status: response.status,
      code: payload?.code,
      correlationId: payload?.correlationId || correlationId,
      retryAfter: retryAfter > 0 ? retryAfter : 1,
      position: payload?.position
    });
  }
  return { payload, correlationId, status: response.status };
}

function safeJson(text) {
  try { return JSON.parse(text); }
  catch { return { message: text }; }
}
