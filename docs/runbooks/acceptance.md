# Acceptance runbook — chameidor

Bootstrap-only runbook for the `self-served-acceptance` runner. It boots `mysql` and the combined
`app` image (the Ktor API plus the nginx-served SPA) in start order; the runner owns the browser
process, so there is deliberately no browser section here. The manifest this runbook serves is
[`docs/acceptance/dependency-smoke.json`](../acceptance/dependency-smoke.json).

## mysql

| | |
|---|---|
| start | `docker compose up -d mysql` |
| ready | `docker compose exec -T mysql mysqladmin ping -h 127.0.0.1` |
| port  | `8102` |
| stop  | `docker compose down` |
| build | — |
| env   | — |
| cwd   | `.` |

## app

| | |
|---|---|
| start | `docker compose up -d app` |
| ready | `curl -fsS http://localhost:8100/health/internal && docker compose exec -T mysql mysql --default-character-set=utf8mb4 -uroot chameidor < docs/acceptance/fixtures/external-systems-seed.sql` |
| port  | `8100` (API; SPA on `8101` for Browser intents) |
| stop  | `docker compose down` |
| build | `docker compose build app` |
| env   | — |
| cwd   | `.` |

## Setup prose

- **Clean database**: `docker compose down -v` before the first boot drops the named
  `chameidor-mysql-data` volume, so the run starts from an empty MySQL. The seed below is
  idempotent and the app self-migrates an empty database on boot (`deploy/entrypoint.sh` runs
  `bin/migrate` before serving), so a leftover volume does not break the run — it only carries
  earlier tasks into the dashboard counts.
- **Boot token**: the repo-root `docker-compose.yml` `app` service already carries
  `CHAMEIDOR_TOKEN=dev-chameidor-fixture-token`, the dev fixture chameidor needs at boot for its
  own outbound callback identity. No gitignored compose override is required.
- **Registration token seed**: the `app` ready probe applies
  [`docs/acceptance/fixtures/external-systems-seed.sql`](../acceptance/fixtures/external-systems-seed.sql)
  once the API answers `/health/internal`. The seed registers the dev-only `acceptance` external
  system with the fixture token `dev-acceptance-fixture-token` (storing only its SHA-256, never the
  token), so the manifest's `POST /tasks/one-time` authenticates without any outside service. It is
  idempotent (`REPLACE`), so re-applying it while the probe polls is safe.
- **Port allocation**: the `port` cells and the manifest's `start_url` pin chameidor's assigned
  project-block literals (mysql `8102`, API `8100`, SPA `8101`) instead of runtime-allocated
  placeholder tokens. This divergence is ratified in
  [`AGENTS.md`](../../AGENTS.md) → User-facing surface declaration, not the generic placeholder
  rule: the ticket fixes those ports, the committed `dependency-smoke.json` is port-stable, and the
  compose file publishes exactly that block ([`.salgadinhos/ports.json`](../../.salgadinhos/ports.json)).
  Moving the run to other ports means overriding `MYSQL_PORT` / `KTOR_PORT` / `WEB_HOST_PORT` in the
  compose env and updating the manifest's `start_url` to match.
- **Port contention**: ports `8102` / `8100` / `8101` must be free. A running local stack
  (`npm run db`, an IDE-launched backend, `npm run up`, or another checkout's compose) holds them;
  stop it before booting.
- **DB readiness**: the `mysql` section's ready probe plus the compose
  `depends_on: mysql: condition: service_healthy` covers the app; the app self-migrates an empty
  MySQL via Flyway before serving.
- **SPA ↔ API wiring**: nginx serves the built SPA on `8101` and reverse-proxies `/api` to the Ktor
  app ([`deploy/nginx.conf.template`](../../deploy/nginx.conf.template)), so the Browser intents read
  the real API through the same origin a user does.
