import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter } from 'k6/metrics';

http.setResponseCallback(http.expectedStatuses(200, 201, 409, 429));

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8084';
const INVENTORY_URL = __ENV.INVENTORY_URL || 'http://localhost:8080';
const STORE_ID = __ENV.STORE_ID || 'store-eval';
const PRODUCT_ID = __ENV.PRODUCT_ID || 'sku-hot-eval';
const STOCK = Number(__ENV.STOCK || 10);
const USERS = Number(__ENV.USERS || 40);
const QTY = Number(__ENV.QTY || 1);
const CATALOG_VUS = Number(__ENV.CATALOG_VUS || 4);
const CATALOG_DURATION = __ENV.CATALOG_DURATION || '30s';
const PAYMENT_WAIT_SECONDS = Number(__ENV.PAYMENT_WAIT_SECONDS || 45);
const MAX_SHED_RETRIES = Number(__ENV.MAX_SHED_RETRIES || 20);

const confirmedOrders = new Counter('confirmed_orders');
const confirmedUnits = new Counter('confirmed_units');
const reserveCreated = new Counter('reserve_created');
const reserveSoldOut = new Counter('reserve_sold_out');
const reserveShed = new Counter('reserve_shed');
const checkoutCreated = new Counter('checkout_created');
const orderFailed = new Counter('order_failed');
const oversell = new Counter('oversell');

export const options = {
  scenarios: {
    buyers: {
      executor: 'per-vu-iterations',
      vus: USERS,
      iterations: 1,
      maxDuration: '3m',
      exec: 'buy',
    },
    catalog: {
      executor: 'constant-vus',
      vus: CATALOG_VUS,
      duration: CATALOG_DURATION,
      exec: 'browse',
      startTime: '1s',
    },
  },
  thresholds: {
    confirmed_units: [`count<=${STOCK}`],
    reserve_created: [`count<=${Math.floor(STOCK / QTY)}`],
    oversell: ['count==0'],
    http_req_failed: ['rate<0.05'],
    http_req_duration: ['p(95)<3000'],
  },
};

export function setup() {
  const response = http.post(
    `${BASE_URL}/api/eval/setup`,
    JSON.stringify({
      store_id: STORE_ID,
      product_id: PRODUCT_ID,
      stock: STOCK,
      users: USERS,
    }),
    { headers: { 'Content-Type': 'application/json' }, tags: { name: 'eval_setup' } }
  );
  const ok = check(response, {
    'eval setup returns 200': (res) => res.status === 200,
    'eval setup returns shopper tokens': (res) => {
      try {
        return Array.isArray(res.json('users')) && res.json('users').length === USERS;
      } catch (err) {
        return false;
      }
    },
  });
  if (!ok) {
    throw new Error(`eval setup failed: ${response.status} ${response.body}`);
  }
  const users = response.json('users');
  waitForCatalogStock(users[0].token);
  return {
    stock: STOCK,
    users,
  };
}

function waitForCatalogStock(token) {
  for (let attempt = 0; attempt < 40; attempt += 1) {
    const catalog = http.get(`${BASE_URL}/api/stores/${STORE_ID}/products`, {
      headers: { Authorization: `Bearer ${token}` },
      tags: { name: 'catalog_products' },
    });
    try {
      const products = catalog.json('products') || [];
      const product = products.find((item) => item.product_id === PRODUCT_ID);
      if (catalog.status === 200 && product && Number(product.available) === STOCK) {
        return;
      }
    } catch (err) {
      // catalog may still be catching up after eval seed
    }
    sleep(0.25);
  }
}

export function browse(data) {
  const token = data.users[0].token;
  const response = http.get(`${BASE_URL}/api/stores/${STORE_ID}/products`, {
    headers: { Authorization: `Bearer ${token}` },
    tags: { name: 'catalog_products' },
  });
  check(response, {
    'catalog stays readable': (res) => res.status === 200,
    'catalog available is never negative': (res) => {
      if (res.status !== 200) {
        return false;
      }
      const products = res.json('products') || [];
      return products.every((product) => product.available >= 0);
    },
  });
  sleep(0.2);
}

export function buy(data) {
  const user = data.users[(__VU - 1) % data.users.length];
  const reserved = reserveWithRetry(user.token);
  if (reserved.status === 409) {
    reserveSoldOut.add(1);
    return;
  }
  if (reserved.status === 429) {
    reserveShed.add(1);
    return;
  }
  if (reserved.status !== 201) {
    return;
  }
  reserveCreated.add(1);
  const reservationId = reserved.json('reservation_id');
  const checkout = checkoutWithRetry(user.token, reservationId);
  if (checkout.status !== 201) {
    return;
  }
  checkoutCreated.add(1);
  const orderId = checkout.json('id');
  const settled = waitForOrder(user.token, orderId);
  if (settled === 'CONFIRMED') {
    confirmedOrders.add(1);
    confirmedUnits.add(QTY);
  } else if (settled === 'FAILED') {
    orderFailed.add(1);
  }
}

export function teardown(data) {
  const token = data.users[0].token;
  const catalog = http.get(`${BASE_URL}/api/stores/${STORE_ID}/products`, {
    headers: { Authorization: `Bearer ${token}` },
    tags: { name: 'catalog_products' },
  });
  let available = -1;
  try {
    const products = catalog.json('products') || [];
    const product = products.find((item) => item.product_id === PRODUCT_ID) || {};
    available = Number(product.available);
  } catch (err) {
    available = -1;
  }
  check(catalog, {
    'final catalog available is not negative': () => catalog.status === 200 && available >= 0,
  });

  const metrics = http.get(`${INVENTORY_URL}/actuator/prometheus`, {
    tags: { name: 'inventory_prometheus' },
  });
  const gauge = readGauge(metrics.body, 'blinkut_oversell');
  const ledgerClean = metrics.status === 200 && gauge === 0;
  if (!ledgerClean) {
    oversell.add(1);
  }
  check(metrics, {
    'inventory oversell gauge is 0': () => ledgerClean,
  });
}

export function handleSummary(data) {
  const confirmed = metricCount(data, 'confirmed_units');
  const reserved = metricCount(data, 'reserve_created');
  const oversellCount = Math.max(confirmed - STOCK, 0) + metricCount(data, 'oversell');
  const rps = metricValue(data, 'http_reqs', 'rate');
  const p95 = metricValue(data, 'http_req_duration', 'p(95)');
  const errorRate = metricValue(data, 'http_req_failed', 'rate');
  const lines = [
    'Blinkut k6 load test',
    `stock=${STOCK} users=${USERS} qty=${QTY}`,
    `requests_per_second=${formatNumber(rps)}`,
    `p95_ms=${formatNumber(p95)}`,
    `error_rate=${formatNumber(errorRate)}`,
    `reserve_created=${reserved}`,
    `confirmed_units=${confirmed}`,
    `oversell_count=${oversellCount}`,
    oversellCount === 0 && confirmed <= STOCK
      ? 'oversell_assertion=PASS'
      : 'oversell_assertion=FAIL',
    '',
  ];
  return {
    stdout: lines.join('\n'),
  };
}

function reserveWithRetry(token) {
  for (let attempt = 0; attempt <= MAX_SHED_RETRIES; attempt += 1) {
    const response = http.post(
      `${BASE_URL}/api/cart/reserve`,
      JSON.stringify({ store_id: STORE_ID, product_id: PRODUCT_ID, qty: QTY }),
      {
        headers: {
          Authorization: `Bearer ${token}`,
          'Content-Type': 'application/json',
        },
        tags: { name: 'cart_reserve' },
      }
    );
    if (response.status !== 429) {
      check(response, {
        'reserve is created, sold out, or shed': (res) => [201, 409, 429].includes(res.status),
      });
      return response;
    }
    sleep(retryAfter(response));
  }
  return { status: 429, json: () => ({}) };
}

function checkoutWithRetry(token, reservationId) {
  const key = `k6-${reservationId}`;
  for (let attempt = 0; attempt <= MAX_SHED_RETRIES; attempt += 1) {
    const response = http.post(
      `${BASE_URL}/api/checkout`,
      JSON.stringify({ reservation_id: reservationId }),
      {
        headers: {
          Authorization: `Bearer ${token}`,
          'Content-Type': 'application/json',
          'Idempotency-Key': key,
        },
        tags: { name: 'checkout' },
      }
    );
    if (response.status !== 429) {
      check(response, {
        'checkout creates an order': (res) => res.status === 201,
      });
      return response;
    }
    sleep(retryAfter(response));
  }
  return { status: 429, json: () => ({}) };
}

function waitForOrder(token, orderId) {
  const deadline = Date.now() + PAYMENT_WAIT_SECONDS * 1000;
  let status = 'PENDING_PAYMENT';
  while (Date.now() < deadline) {
    const response = http.get(`${BASE_URL}/api/orders/${orderId}`, {
      headers: { Authorization: `Bearer ${token}` },
      tags: { name: 'order_status' },
    });
    if (response.status === 200) {
      status = response.json('status');
      if (status === 'CONFIRMED' || status === 'FAILED') {
        check(response, {
          'order settled after payment webhook': () => true,
        });
        return status;
      }
    }
    sleep(0.5);
  }
  check(null, {
    'order settled after payment webhook': () => false,
  });
  return status;
}

function retryAfter(response) {
  const header = response.headers['Retry-After'] || response.headers['retry-after'];
  const seconds = Number(header);
  return seconds === seconds && seconds > 0 ? seconds : 1;
}

function readGauge(body, name) {
  if (!body) {
    return null;
  }
  const lines = String(body).split('\n');
  for (const line of lines) {
    if (line.startsWith('#') || !line.startsWith(name)) {
      continue;
    }
    const parts = line.trim().split(/\s+/);
    const value = Number(parts[parts.length - 1]);
    if (value === value && value !== Infinity && value !== -Infinity) {
      return value;
    }
  }
  return null;
}

function metricCount(data, name) {
  const metric = data.metrics[name];
  if (!metric || !metric.values) {
    return 0;
  }
  return metric.values.count || 0;
}

function metricValue(data, name, key) {
  const metric = data.metrics[name];
  if (!metric || !metric.values || metric.values[key] === undefined) {
    return 0;
  }
  return metric.values[key];
}

function formatNumber(value) {
  return Number(value).toFixed(3);
}
