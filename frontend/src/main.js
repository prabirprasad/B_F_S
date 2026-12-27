import { api, ApiError } from './api.js';

const storeInput = document.querySelector('#storeId');
const productsEl = document.querySelector('#products');
const catalogMeta = document.querySelector('#catalogMeta');
const searchInput = document.querySelector('#searchInput');
const errorEl = document.querySelector('#error');
const waitingEl = document.querySelector('#waiting');
const orderEl = document.querySelector('#order');
const dialog = document.querySelector('#signInDialog');
const tokenInput = document.querySelector('#tokenInput');
const authError = document.querySelector('#authError');

let products = [];
let pollTimer = null;
let waitTimer = null;
let pendingProductId = null;
const checkoutKeys = new Map();
let shopperToken = sessionStorage.getItem('blinkut_shopper_token') || '';

document.querySelector('#refreshProducts').addEventListener('click', loadProducts);
document.querySelector('#accountButton').addEventListener('click', openSignIn);
document.querySelector('#cancelSignIn').addEventListener('click', () => dialog.close());
document.querySelector('#saveToken').addEventListener('click', saveToken);
searchInput.addEventListener('input', renderProducts);
storeInput.addEventListener('change', loadProducts);

async function loadProducts() {
  clearError();
  const storeId = storeInput.value.trim();
  if (!storeId) return showError('Enter a store ID to browse its catalogue.');
  productsEl.innerHTML = '<div class="empty-state"><span>⏳</span><strong>Finding the good stuff</strong><p>Refreshing the latest catalogue.</p></div>';
  try {
    // Catalogue is intentionally public: no shopper token is sent.
    const { payload } = await api(`/api/stores/${encodeURIComponent(storeId)}/products`);
    products = payload.products || [];
    catalogMeta.textContent = `${products.length} products available at ${payload.store_id || storeId}. Stock is a live read-model estimate.`;
    renderProducts();
  } catch (err) {
    products = [];
    productsEl.innerHTML = '<div class="empty-state"><span>🛍️</span><strong>We couldn’t load this store</strong><p>Check the store ID or try again in a moment.</p></div>';
    showApiError(err);
  }
}

function renderProducts() {
  const query = searchInput.value.trim().toLowerCase();
  const visible = products.filter(p => `${p.name || ''} ${p.product_id || ''}`.toLowerCase().includes(query));
  productsEl.innerHTML = '';
  if (!visible.length) {
    productsEl.innerHTML = '<div class="empty-state"><span>🔎</span><strong>No matching products</strong><p>Try another search.</p></div>';
    return;
  }
  visible.forEach((product, index) => {
    const card = document.createElement('article');
    card.className = 'product-card';
    const available = Number(product.available || 0);
    const soldOut = available <= 0;
    const emojis = ['🥑','🥛','🍎','🍞','☕','🍪','🧀','🍫','🍊','🥬'];
    const visual = document.createElement('div');
    visual.className = 'product-visual';
    visual.innerHTML = `<span class="visual-tag">${soldOut ? 'SOLD OUT' : 'FRESH PICK'}</span><span>${emojis[index % emojis.length]}</span>`;
    const name = document.createElement('h3');
    name.textContent = product.name || product.product_id;
    const id = document.createElement('div');
    id.className = 'product-id';
    id.textContent = product.product_id;
    const bottom = document.createElement('div');
    bottom.className = 'product-bottom';
    const price = document.createElement('span');
    price.className = 'price';
    price.textContent = formatPrice(product.price);
    const stock = document.createElement('span');
    stock.className = 'stock';
    stock.textContent = soldOut ? 'Out of stock' : `${available} available`;
    bottom.append(price, stock);
    const button = document.createElement('button');
    button.className = 'reserve-btn';
    button.type = 'button';
    button.disabled = soldOut;
    button.textContent = soldOut ? 'Currently unavailable' : 'Reserve this item';
    button.addEventListener('click', () => startReservation(product.product_id));
    card.append(visual, name, id, bottom, button);
    productsEl.appendChild(card);
  });
}

function startReservation(productId) {
  pendingProductId = productId;
  if (!shopperToken) {
    openSignIn();
    return;
  }
  reserve(productId);
}

function openSignIn() {
  tokenInput.value = '';
  authError.classList.add('hidden');
  dialog.showModal();
}

function saveToken() {
  const value = tokenInput.value.trim();
  if (!value) {
    authError.textContent = 'Enter your shopper access token to continue.';
    authError.classList.remove('hidden');
    return;
  }
  shopperToken = value;
  sessionStorage.setItem('blinkut_shopper_token', value);
  dialog.close();
  if (pendingProductId) {
    const productId = pendingProductId;
    pendingProductId = null;
    reserve(productId);
  } else {
    document.querySelector('#accountButton').textContent = 'Signed in';
  }
}

async function reserve(productId) {
  clearError();
  hide(waitingEl);
  const storeId = storeInput.value.trim();
  try {
    const { payload } = await api('/api/cart/reserve', {
      method: 'POST', token: shopperToken,
      body: { store_id: storeId, product_id: productId, qty: 1 }
    });
    await checkout(payload.reservation_id);
  } catch (err) {
    if (err instanceof ApiError && err.status === 401) {
      shopperToken = '';
      sessionStorage.removeItem('blinkut_shopper_token');
      pendingProductId = productId;
      openSignIn();
      authError.textContent = 'Your session is invalid or expired. Enter a valid shopper token.';
      authError.classList.remove('hidden');
      return;
    }
    if (err instanceof ApiError && err.status === 429) return showWaiting(err, () => reserve(productId));
    showApiError(err);
    if (err instanceof ApiError && err.status === 409) await loadProducts();
  }
}

async function checkout(reservationId) {
  const key = checkoutKeys.get(reservationId) || crypto.randomUUID();
  checkoutKeys.set(reservationId, key);
  try {
    const { payload } = await api('/api/checkout', {
      method: 'POST', token: shopperToken,
      headers: { 'Idempotency-Key': key },
      body: { reservation_id: reservationId }
    });
    orderEl.textContent = `Order ${payload.id} · ${payload.status}. We’re confirming your payment.`;
    orderEl.classList.remove('hidden');
    pollOrder(payload.id);
  } catch (err) {
    if (err instanceof ApiError && err.status === 429) return showWaiting(err, () => checkout(reservationId));
    showApiError(err);
  }
}

function pollOrder(orderId) {
  stopPolling();
  const tick = async () => {
    try {
      const { payload } = await api(`/api/orders/${encodeURIComponent(orderId)}`, { token: shopperToken });
      orderEl.textContent = `Order ${payload.id} · ${payload.status}.`;
      orderEl.classList.remove('hidden');
      if (payload.status === 'CONFIRMED' || payload.status === 'FAILED') {
        stopPolling();
        await loadProducts();
      }
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) {
        stopPolling();
        shopperToken = '';
        sessionStorage.removeItem('blinkut_shopper_token');
      }
      showApiError(err);
    }
  };
  tick();
  pollTimer = setInterval(tick, 2000);
}

function showWaiting(err, retry) {
  stopWaiting();
  let remaining = err.retryAfter || 1;
  const position = err.position ? ` You’re number ${err.position} in the queue.` : '';
  const render = () => { waitingEl.textContent = `High demand — we’re holding your place. Retrying in ${remaining}s.${position}`; };
  waitingEl.classList.remove('hidden');
  render();
  waitTimer = setInterval(() => {
    remaining -= 1;
    if (remaining <= 0) {
      stopWaiting();
      hide(waitingEl);
      retry();
    } else render();
  }, 1000);
}

function showApiError(err) {
  const correlation = err instanceof ApiError && err.correlationId ? ` Reference: ${err.correlationId}` : '';
  showError(`${err.message || 'Something went wrong.'}${correlation}`);
}
function showError(message) { errorEl.textContent = message; errorEl.classList.remove('hidden'); }
function clearError() { hide(errorEl); }
function hide(el) { el.classList.add('hidden'); }
function stopPolling() { if (pollTimer) { clearInterval(pollTimer); pollTimer = null; } }
function stopWaiting() { if (waitTimer) { clearInterval(waitTimer); waitTimer = null; } }
function formatPrice(price) { return new Intl.NumberFormat('en-IN',{style:'currency',currency:'INR',maximumFractionDigits:2}).format((Number(price)||0)/100); }

loadProducts();
