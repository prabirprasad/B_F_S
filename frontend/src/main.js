import { api, ApiError } from './api.js';

const storeIdInput = document.querySelector('#storeId');
const tokenInput = document.querySelector('#token');
const productsEl = document.querySelector('#products');
const catalogMeta = document.querySelector('#catalogMeta');
const waitingEl = document.querySelector('#waiting');
const errorEl = document.querySelector('#error');
const orderEl = document.querySelector('#order');
const userPick = document.querySelector('#userPick');

let pollTimer = null;
let waitTimer = null;
const checkoutKeys = new Map();

document.querySelector('#loadProducts').addEventListener('click', () => loadProducts());
document.querySelector('#evalSetup').addEventListener('click', () => seedStore());

async function loadProducts() {
  clearError();
  const storeId = storeIdInput.value.trim();
  const token = tokenInput.value.trim();
  if (!storeId || !token) {
    showError('Store and token are required.');
    return;
  }
  try {
    const { payload } = await api(`/api/stores/${encodeURIComponent(storeId)}/products`, { token });
    renderProducts(payload);
  } catch (err) {
    showApiError(err);
  }
}

async function seedStore() {
  clearError();
  const storeId = storeIdInput.value.trim();
  const productId = document.querySelector('#evalProduct').value.trim();
  const stock = Number(document.querySelector('#evalStock').value);
  const users = Number(document.querySelector('#evalUsers').value);
  try {
    const { payload } = await api('/api/eval/setup', {
      method: 'POST',
      body: { store_id: storeId, product_id: productId, stock, users }
    });
    userPick.innerHTML = '';
    payload.users.forEach((user, index) => {
      const button = document.createElement('button');
      button.type = 'button';
      button.textContent = `Use shopper ${index + 1}`;
      button.addEventListener('click', () => {
        tokenInput.value = user.token;
        loadProducts();
      });
      userPick.appendChild(button);
    });
    if (payload.users[0]) {
      tokenInput.value = payload.users[0].token;
      await waitForCatalog(storeId, productId, stock);
    }
  } catch (err) {
    showApiError(err);
  }
}

async function waitForCatalog(storeId, productId, stock) {
  for (let attempt = 0; attempt < 20; attempt += 1) {
    await loadProducts();
    const text = catalogMeta.textContent || '';
    const cards = [...productsEl.querySelectorAll('.card')];
    const match = cards.find((card) => card.dataset.productId === productId);
    if (match && match.dataset.available === String(stock)) {
      return;
    }
    if (text.includes('0 products')) {
      await sleep(250);
      continue;
    }
    await sleep(250);
  }
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function renderProducts(catalog) {
  const products = catalog.products || [];
  catalogMeta.textContent = `${products.length} products for ${catalog.store_id}. Available counts come from the catalog cache.`;
  productsEl.innerHTML = '';
  products.forEach((product) => {
    const card = document.createElement('article');
    card.className = 'card';
    card.dataset.productId = product.product_id;
    card.dataset.available = String(product.available);
    card.innerHTML = `
      <h3>${escapeHtml(product.name || product.product_id)}</h3>
      <p class="muted">${escapeHtml(product.product_id)}</p>
      <p class="price">${formatPrice(product.price)}</p>
      <p>Available ${product.available} · ${escapeHtml(product.stock_status || 'UNKNOWN')}</p>
      <button type="button" data-action="reserve">Reserve</button>
      <button type="button" data-action="nearest">Nearest store</button>
    `;
    card.querySelector('[data-action="reserve"]').addEventListener('click', () => reserve(product.product_id));
    card.querySelector('[data-action="nearest"]').addEventListener('click', () => reserveNearest(product.product_id));
    productsEl.appendChild(card);
  });
}

async function reserve(productId) {
  clearError();
  hide(waitingEl);
  const storeId = storeIdInput.value.trim();
  const token = tokenInput.value.trim();
  try {
    const { payload } = await api('/api/cart/reserve', {
      method: 'POST',
      token,
      body: { store_id: storeId, product_id: productId, qty: 1 }
    });
    await checkout(payload.reservation_id);
  } catch (err) {
    if (err instanceof ApiError && err.status === 429) {
      showWaiting(err, () => reserve(productId));
      return;
    }
    showApiError(err);
    if (err instanceof ApiError && err.status === 409) {
      await loadProducts();
    }
  }
}

async function reserveNearest(productId) {
  clearError();
  hide(waitingEl);
  const token = tokenInput.value.trim();
  try {
    const { payload } = await api('/api/cart/reserve-nearest', {
      method: 'POST',
      token,
      body: { product_id: productId, qty: 1, lat: 12.9716, lng: 77.5946 }
    });
    storeIdInput.value = payload.store_id;
    await checkout(payload.reservation_id);
  } catch (err) {
    if (err instanceof ApiError && err.status === 429) {
      showWaiting(err, () => reserveNearest(productId));
      return;
    }
    showApiError(err);
  }
}

async function checkout(reservationId) {
  const token = tokenInput.value.trim();
  const idempotencyKey = checkoutKeys.get(reservationId) || crypto.randomUUID();
  checkoutKeys.set(reservationId, idempotencyKey);
  try {
    const { payload } = await api('/api/checkout', {
      method: 'POST',
      token,
      headers: { 'Idempotency-Key': idempotencyKey },
      body: { reservation_id: reservationId }
    });
    showOrder(payload, idempotencyKey);
    pollOrder(payload.id);
  } catch (err) {
    if (err instanceof ApiError && err.status === 429) {
      showWaiting(err, () => checkout(reservationId));
      return;
    }
    showApiError(err);
  }
}

function pollOrder(orderId) {
  stopPolling();
  const token = tokenInput.value.trim();
  const tick = async () => {
    try {
      const { payload } = await api(`/api/orders/${encodeURIComponent(orderId)}`, { token });
      showOrder(payload);
      if (payload.status === 'CONFIRMED' || payload.status === 'FAILED') {
        stopPolling();
        await loadProducts();
      }
    } catch (err) {
      if (err instanceof ApiError && err.status === 429) {
        showApiError(err);
        return;
      }
      stopPolling();
      showApiError(err);
    }
  };
  tick();
  pollTimer = setInterval(tick, 1000);
}

function showWaiting(err, retry) {
  stopWaiting();
  const position = err.position ? ` Position ${err.position}.` : '';
  const correlation = err.correlationId ? ` Correlation id: ${err.correlationId}` : '';
  const label = err.position ? 'Waiting room.' : 'Load shed.';
  let remaining = err.retryAfter || 1;
  waitingEl.classList.remove('hidden');
  const render = () => {
    waitingEl.textContent = `${label}${position} Retrying in ${remaining}s.${correlation}`;
  };
  render();
  waitTimer = setInterval(() => {
    remaining -= 1;
    if (remaining <= 0) {
      stopWaiting();
      hide(waitingEl);
      retry();
      return;
    }
    render();
  }, 1000);
}

function showOrder(order, idempotencyKey) {
  orderEl.classList.remove('hidden');
  const keyLine = idempotencyKey ? ` Idempotency-Key ${idempotencyKey}.` : '';
  orderEl.textContent = `Order ${order.id} is ${order.status}.${keyLine}`;
}

function showApiError(err) {
  if (err instanceof ApiError) {
    const correlation = err.correlationId ? ` Correlation id: ${err.correlationId}` : '';
    showError(`${err.message}${correlation}`);
    return;
  }
  showError(err.message || 'Request failed');
}

function showError(message) {
  errorEl.textContent = message;
  errorEl.classList.remove('hidden');
}

function clearError() {
  hide(errorEl);
}

function hide(el) {
  el.classList.add('hidden');
}

function stopPolling() {
  if (pollTimer) {
    clearInterval(pollTimer);
    pollTimer = null;
  }
}

function stopWaiting() {
  if (waitTimer) {
    clearInterval(waitTimer);
    waitTimer = null;
  }
}

function formatPrice(price) {
  return new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' }).format((price || 0) / 100);
}

function escapeHtml(value) {
  return String(value)
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;');
}
