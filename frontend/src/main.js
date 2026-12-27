import { api, ApiError } from './api.js';

const DEMO_MODE = import.meta.env.VITE_DEMO_MODE === 'true';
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
const demoSignupButton = document.querySelector('#demoSignup');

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
demoSignupButton?.addEventListener('click', createDemoAccount);
searchInput.addEventListener('input', renderProducts);
storeInput.addEventListener('change', loadProducts);

if (DEMO_MODE) {
  document.querySelector('#previewNotice').classList.remove('hidden');
  document.querySelector('#accountButton').disabled = true;
  document.querySelector('#accountButton').textContent = 'Preview mode';
  document.querySelector('#accountButton').title = 'Authentication is unavailable in the static preview';
  document.querySelector('.flash-strip strong').textContent = 'Explore the Blinkut storefront';
  document.querySelector('.flash-strip div:nth-child(2) span').textContent = 'Sample catalogue · Checkout is disabled in preview mode.';
  document.querySelector('.stock-note').textContent = 'Sample catalogue';
}

async function loadProducts() {
  clearError();
  const storeId = storeInput.value.trim();
  if (!storeId) return showError('Enter a store ID to browse its catalogue.');

  if (DEMO_MODE) {
    products = [
      { product_id: 'sku-avocado-01', name: 'Fresh Avocado', price: 12900, available: 24 },
      { product_id: 'sku-milk-01', name: 'Farm Fresh Milk', price: 6800, available: 32 },
      { product_id: 'sku-apple-01', name: 'Royal Gala Apples', price: 14900, available: 18 },
      { product_id: 'sku-bread-01', name: 'Whole Wheat Bread', price: 5500, available: 15 },
      { product_id: 'sku-coffee-01', name: 'Classic Filter Coffee', price: 18900, available: 12 },
      { product_id: 'sku-cookie-01', name: 'Choco Chip Cookies', price: 9900, available: 21 },
      { product_id: 'sku-cheese-01', name: 'Creamy Cheese Slices', price: 11500, available: 9 },
      { product_id: 'sku-orange-01', name: 'Nagpur Oranges', price: 7900, available: 27 }
    ];
    catalogMeta.textContent = `Sample products for ${storeId}. Prices and stock are illustrative, not live inventory.`;
    renderProducts();
    return;
  }

  productsEl.innerHTML = '<div class="empty-state"><span>⏳</span><strong>Finding the good stuff</strong><p>Refreshing the latest catalogue.</p></div>';
  try {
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
    visual.innerHTML = `<span class="visual-tag">${soldOut ? 'SOLD OUT' : DEMO_MODE ? 'SAMPLE PICK' : 'FRESH PICK'}</span><span>${emojis[index % emojis.length]}</span>`;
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
    stock.textContent = soldOut ? 'Out of stock' : DEMO_MODE ? 'Sample stock' : `${available} available`;
    bottom.append(price, stock);
    const button = document.createElement('button');
    button.className = 'reserve-btn';
    button.type = 'button';
    button.disabled = soldOut || DEMO_MODE;
    button.textContent = DEMO_MODE ? 'Preview only' : soldOut ? 'Currently unavailable' : 'Reserve this item';
    if (!DEMO_MODE) button.addEventListener('click', () => startReservation(product.product_id));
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

async function createDemoAccount() {
  const productId = pendingProductId || products[0]?.product_id;
  if (!productId) {
    authError.textContent = 'The catalogue is still loading. Refresh products and try again.';
    authError.classList.remove('hidden');
    return;
  }
  demoSignupButton.disabled = true;
  demoSignupButton.textContent = 'Creating…';
  authError.classList.add('hidden');
  try {
    const { payload } = await api('/api/eval/setup', {
      method: 'POST',
      body: { store_id: storeInput.value.trim(), product_id: productId, stock: 24, users: 1 }
    });
    const token = payload?.users?.[0]?.token;
    if (!token) throw new Error('The demo account service did not return a shopper token.');
    shopperToken = token;
    sessionStorage.setItem('blinkut_shopper_token', token);
    document.querySelector('#accountButton').textContent = 'Demo account';
    dialog.close();
    const nextProductId = pendingProductId || productId;
    pendingProductId = null;
    reserve(nextProductId);
  } catch (err) {
    authError.textContent = err.message || 'Could not create a demo account. Please retry.';
    authError.classList.remove('hidden');
  } finally {
    demoSignupButton.disabled = false;
    demoSignupButton.textContent = 'Create demo account';
  }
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
