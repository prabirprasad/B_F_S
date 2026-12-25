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
      await loadProducts();
    }
  } catch (err) {
    showApiError(err);
  }
}

function renderProducts(catalog) {
  const products = catalog.products || [];
  catalogMeta.textContent = `${products.length} products for ${catalog.store_id}. Available counts come from the catalog cache.`;
  productsEl.innerHTML = '';
  products.forEach((product) => {
    const card = document.createElement('article');
    card.className = 'card';
    card.innerHTML = `
      <h3>${escapeHtml(product.name || product.product_id)}</h3>
      <p class="muted">${escapeHtml(product.product_id)}</p>
      <p class="price">${formatPrice(product.price)}</p>
      <p>Available ${product.available} · ${escapeHtml(product.stock_status || 'UNKNOWN')}</p>
      <button type="button">Reserve</button>
    `;
    card.querySelector('button').addEventListener('click', () => reserve(product.product_id));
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

async function checkout(reservationId) {
  const token = tokenInput.value.trim();
  const idempotencyKey = crypto.randomUUID();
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
  let remaining = err.retryAfter || 1;
  waitingEl.classList.remove('hidden');
  const render = () => {
    waitingEl.textContent = `Waiting room.${position} Retrying in ${remaining}s.`;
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
