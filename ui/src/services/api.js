/* ═══════════════════════════════════════════════════════════════
   ApexCore API Service Layer
   ═══════════════════════════════════════════════════════════════ */

const API_BASE = import.meta.env.VITE_API_URL || '/api';

let currentAuthToken = localStorage.getItem('apex_auth_token') || null;

export function setAuthToken(token) {
  currentAuthToken = token;
  if (token) {
    localStorage.setItem('apex_auth_token', token);
  } else {
    localStorage.removeItem('apex_auth_token');
  }
}

export function getAuthToken() {
  return currentAuthToken;
}

/**
 * Base fetch wrapper with error handling
 */
async function request(path, options = {}) {
  const url = `${API_BASE}${path}`;
  const headers = {
    'Content-Type': 'application/json',
    ...options.headers,
  };

  if (currentAuthToken && !headers['Authorization']) {
    headers['Authorization'] = `Bearer ${currentAuthToken}`;
  }

  try {
    const response = await fetch(url, {
      ...options,
      headers,
    });
    if (!response.ok) {
      let errorMessage = `HTTP ${response.status}`;
      try {
        const errorJson = await response.json();
        errorMessage = errorJson.message || errorJson.error || JSON.stringify(errorJson);
      } catch {
        const errorBody = await response.text();
        if (errorBody) errorMessage = errorBody;
      }
      throw new Error(errorMessage);
    }
    return await response.json();
  } catch (err) {
    if (err.name === 'TypeError' && err.message.includes('fetch')) {
      throw new Error('Backend unreachable. Check that the Apex service is running.');
    }
    throw err;
  }
}

// ── Authentication ────────────────────────────────────────────

export async function login(usernameOrEmail, password) {
  const res = await request('/auth/login', {
    method: 'POST',
    body: JSON.stringify({ usernameOrEmail, password }),
  });
  if (res.token) {
    setAuthToken(res.token);
  }
  return res;
}

export async function register(userData) {
  const res = await request('/auth/register', {
    method: 'POST',
    body: JSON.stringify(userData),
  });
  if (res.token) {
    setAuthToken(res.token);
  }
  return res;
}

export async function getMe() {
  return request('/auth/me');
}

export async function getDemoAccounts() {
  return request('/auth/demo-accounts');
}

export async function logout() {
  try {
    await request('/auth/logout', { method: 'POST' });
  } finally {
    setAuthToken(null);
  }
}

// ── Engine & Trading ──────────────────────────────────────────

export async function getHealth() {
  return request('/health');
}

export async function getActiveSymbols() {
  return request('/symbols');
}

export async function getOrderBook(symbol, levels = 20) {
  return request(`/book/${symbol}?levels=${levels}`);
}

export async function getRecentTrades(limit = 50) {
  return request(`/trades/recent?limit=${limit}`);
}

export async function submitOrder(orderData) {
  return request('/orders', {
    method: 'POST',
    body: JSON.stringify(orderData),
  });
}

export async function getPositions(traderId) {
  const query = traderId ? `?traderId=${encodeURIComponent(traderId)}` : '';
  return request(`/positions${query}`);
}

export async function getPosition(symbol, traderId) {
  const query = traderId ? `?traderId=${encodeURIComponent(traderId)}` : '';
  return request(`/positions/${encodeURIComponent(symbol)}${query}`);
}

// ── Ledger ────────────────────────────────────────────────────

export async function getLedgerByTrade(tradeId) {
  return request(`/ledger/trade/${tradeId}`);
}

export async function getLedgerByOrder(orderId) {
  return request(`/ledger/order/${orderId}`);
}

// ── Risk & Guardrails ─────────────────────────────────────────

export async function getRiskStatus() {
  return request('/risk/status');
}

export async function toggleKillSwitch({ scope = 'GLOBAL', symbol, action = 'ACTIVATE', reason }) {
  const params = new URLSearchParams({ scope, action, reason: reason || 'Admin override' });
  if (symbol) params.append('symbol', symbol);
  return request(`/risk/kill-switch?${params.toString()}`, { method: 'POST' });
}

export async function resumeCircuitBreaker(symbol) {
  return request(`/risk/circuit-breaker/resume/${symbol}`, { method: 'POST' });
}

export async function updateRiskParameters(params) {
  return request('/risk/parameters', {
    method: 'PUT',
    body: JSON.stringify(params),
  });
}

// ── AI Forecast ───────────────────────────────────────────────

export async function getForecastHealth() {
  return request('/forecast/health');
}

export async function getPrediction(forecastRequest) {
  return request('/forecast/predict', {
    method: 'POST',
    body: JSON.stringify(forecastRequest),
  });
}

export async function autoTrade(forecastRequest, quantity = 10) {
  return request(`/forecast/auto-trade?quantity=${quantity}`, {
    method: 'POST',
    body: JSON.stringify(forecastRequest),
  });
}
