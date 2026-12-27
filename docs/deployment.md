# Single-VM deployment

The application can run as seven Spring Boot containers plus PostgreSQL, Redis, Redpanda, Prometheus, Grafana, and Caddy. This is a practical low-cost deployment shape for a small demo. It is **not** a promise that a full production stack fits a provider's free tier: the broker, database storage, memory, and persistent disks may incur charges. An always-free VM (where available) is the closest no-monthly-compute-cost option, but availability and provider limits vary.

## 1. Prepare a Linux VM

Use a Linux VM with Docker Engine and the Docker Compose plugin. For a stable demo, target at least 4 vCPU and 8 GB RAM; more memory is preferable because Redpanda and seven JVMs run together. Configure the VM firewall/security list to allow inbound TCP 80 and 443 only. Do not expose PostgreSQL, Redis, Redpanda, Prometheus, Grafana, or the individual Spring services to the public internet.

Point a DNS A record such as api.example.com to the VM's public IP before starting Caddy. Caddy obtains and renews TLS certificates automatically.

## 2. Clone and configure

\`\`\`bash
git clone --branch feat/premium-storefront https://github.com/prabirprasad/B_F_S.git
cd B_F_S
cp .env.example .env
\`\`\`

Generate strong, unique secrets on the VM and put them in .env:

\`\`\`bash
openssl rand -hex 32
openssl rand -hex 32
\`\`\`

Use the first value for TOKEN_SECRET and the second for INTERNAL_TOKEN. Set BLINKUT_DOMAIN=api.example.com, a strong POSTGRES_PASSWORD, and keep EVAL_ENABLED=false. The evaluator hook is destructive and must remain disabled on a public deployment.

## 3. Start the complete stack

\`\`\`bash
docker compose -f docker-compose.yml -f docker-compose.apps.yml up -d --build
\`\`\`

Check container health and logs:

\`\`\`bash
docker compose -f docker-compose.yml -f docker-compose.apps.yml ps
docker compose -f docker-compose.yml -f docker-compose.apps.yml logs -f gateway
\`\`\`

The public API base is now https://api.example.com. Caddy is the only public application entry point. The gateway's host port is bound to loopback by default; internal services communicate over the private Compose network.

Prometheus and Grafana are bound to localhost by default. Use an SSH tunnel to inspect them from a phone or browser rather than opening their ports publicly.

## 4. Connect the Vercel storefront

In the Vercel project settings, add:

- VITE_API_BASE_URL=https://api.example.com

Redeploy the storefront. Catalogue browsing is public. Reservation and checkout still require a valid shopper Bearer token. The backend currently has no public customer registration/login provider; do not mistake the evaluation token issuer for customer authentication.

## 5. Run the evaluator safely

Only in a private evaluation environment, set EVAL_ENABLED=true for both inventory and gateway in .env, then recreate those services:

\`\`\`bash
docker compose -f docker-compose.yml -f docker-compose.apps.yml up -d --build inventory-service gateway
\`\`\`

Run the k6 script from a machine that can reach the API and inventory metrics:

\`\`\`bash
BASE_URL=https://api.example.com \\
INVENTORY_URL=http://127.0.0.1:8080 \\
k6 run loadtest/k6/flash-sale.js
\`\`\`

If k6 runs on a different machine, expose the inventory metrics only through a private tunnel and set INVENTORY_URL to that tunnel. Do not publish the inventory port to the internet. After evaluation, set EVAL_ENABLED=false and recreate inventory and gateway.

## 6. Operational notes

- Back up the PostgreSQL volume before upgrades or evaluator resets.
- Use persistent VM storage for Docker volumes; do not treat an ephemeral free container filesystem as a database.
- Watch Grafana for checkout p95, 5xx rate, webhook failures, outbox lag, catalog consumer lag, and blinkut_oversell.
- The demo payment mock is not a real payment provider.
- This single-VM layout is for demonstration/evaluation, not high availability. Production requires managed or replicated data services, multiple application replicas, secrets management, backups, and tested recovery procedures.
