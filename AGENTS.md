# AGENTS.md — chameidor monorepo

Development guidelines for anyone (human, agent, or tool) working in this repository.

Two projects, one repo:

- **`backend/`** — the Kotlin/Ktor + Spring-DI + Exposed task scheduler/executor. All backend commands run from `backend/` (`cd backend && ./gradlew <task>`). Architecture, conventions and rules for evolving it are in [backend/AGENTS.md](backend/AGENTS.md) — read that before touching `backend/`.
- **`frontend/`** — the React/Vite SPA. Commands run from `frontend/` (`npm --prefix frontend run <script>`). Details in [frontend/AGENTS.md](frontend/AGENTS.md).

## Code map

- [`docs/code-map.md`](docs/code-map.md) — module → files → seam, plus the entry points.

## Documentation

- The family documentation standard: [`docs/salgadinhos/documentation-standard.md`](https://github.com/luiznaac/salgadinhos/blob/master/docs/salgadinhos/documentation-standard.md).
- The audit and refresh instrument: [`refresh-docs`](https://github.com/luiznaac/salgadinhos/blob/master/skills/refresh-docs/SKILL.md) — run its `audit` when a change hits the standard's change-kind matrix.

## Cross-cutting rule

`frontend/src/api/types.ts` is a hand-maintained mirror of the edge DTOs in `backend/http-api/src/main/kotlin/dev/agner/chameidor/httpapi/controller/` (`TaskResponse.kt` for the read endpoints, `TaskRegistrationResponse.kt` for the registration responses, `TaskCreation` / `HealthCheckResult` for the rest, `ErrorResponse.kt` for error bodies). They are serialized by `JsonMapper` — snake_case keys, null fields omitted, dates as ISO-8601 strings. Any change to a request/response DTO on one side must update the other **in the same commit** — that's the reason these two live in one repo. The same DTOs are published as wire-contract fixtures in [`contracts/`](contracts/README.md) for consuming apps; a DTO change updates the fixtures in the same commit, and chameidor's contract tests keep the fixtures matching the real payloads.

## Tooling

Root `package.json` holds script shims only (`npm run be:unit`, `npm run be:integration`, `npm run be:build`/`be:test` for both lanes (needs Docker), `npm run be:detekt`, `npm run fe:build`, `npm run check`, `npm run db`, `npm run db:migrate`, `npm run db:generate -- -Pname=V2__x`, `npm run up`). It has no dependencies and is not a real package. `be:unit` is the Docker-free `unitTest` lane the pre-commit hook also runs; `be:integration` is the Docker-backed one. `.pre-commit-config.yaml` lives at the root and scopes hooks by path (`^backend/` → `./gradlew detekt` and `./gradlew unitTest`, `^frontend/` → `npm run typecheck`). It also carries `no-commit-to-branch` — the git/PR conventions are enforced there, not merely stated (see `salgadinhos/global/AGENTS.md`).

## Config & secrets

Runtime settings are env vars wired into `application.yaml` (a few fixed values aside); the full list with per-variable notes is in [backend/AGENTS.md](backend/AGENTS.md) §Configuration. Locally the IntelliJ run config `backend/.run/BootKt.run.xml` and `docker compose up` supply them — the app does not read `.env` yet. The versioned [`.env.example`](.env.example) is the reference for the vars and their dev fixtures; `.env` is gitignored so real values stay out of git.

No real secret has a default in code: a missing `MYSQL_*` or `CHAMEIDOR_TOKEN` fails the boot. The fixture is `CHAMEIDOR_TOKEN=dev-chameidor-fixture-token`; the single secrets doc is `docs/salgadinhos/secrets.md` in the salgadinhos repo.

## Docker

One image (repo-root `Dockerfile`, multi-stage) ships backend + frontend together: `supervisord` runs the Ktor app (`API_PORT`/8080) and `nginx` (`deploy/nginx.conf.template` — serves the built SPA on `WEB_PORT`/8081 and reverse-proxies `/api` → the app). Only the **published** host ports come from the project block — `KTOR_PORT`/8100, `WEB_HOST_PORT`/8101, `MYSQL_PORT`/8102; the SPA's Vite dev server is `FRONTEND_DEV_PORT`/8103. The four-row table is in `README.md` and the committed record is `.salgadinhos/ports.json`. No DB in the image. `docker-compose.yml` at the root adds MySQL for full-stack / DB-only local runs. `backend/docker-compose.yml` is the MySQL-only compose for backend-only local runs. The schema comes from `backend/persistence/src/main/resources/db/migration/V*.sql`, applied by Flyway (`bin/migrate` in the image) from `deploy/entrypoint.sh` before the app starts — see [backend/AGENTS.md](backend/AGENTS.md) §7. `.github/workflows/docker-publish.yml` publishes `luiznaac/chameidor` only on a deliberate `v*` release tag — immutable semver, major.minor and short-SHA tags, with `latest` moving only on a release — and builds the same image with `push: false` on pull requests, so a merge to `master` never publishes. Releases are cut on an explicit maintainer instruction through the family's [`create-release`](https://github.com/luiznaac/salgadinhos/blob/master/skills/create-release/SKILL.md) flow, which drives `scripts/release.sh`; the curated history lives on the [Releases page](https://github.com/luiznaac/chameidor/releases).

## User-facing surface declaration

Surfaces: **HTTP + Browser**.

Run story: the combined Docker image serves the SPA and the API; the acceptance run boots it against a real MySQL and the dev fixture token. Boot and check commands: [`README.md`](README.md). App entry points: [`docs/code-map.md`](docs/code-map.md).

Manifest: [`docs/acceptance/dependency-smoke.json`](docs/acceptance/dependency-smoke.json).
Runbook: [`docs/runbooks/acceptance.md`](docs/runbooks/acceptance.md).

Ports: the acceptance runbook and its manifest pin chameidor's assigned project block as literals — mysql `8102`, API `8100`, SPA `8101` — rather than runtime-allocated placeholder tokens. This repo pins them because the dependency-smoke manifest is port-stable and the combined image publishes exactly this block ([`.salgadinhos/ports.json`](.salgadinhos/ports.json)); moving a run to other ports means overriding `MYSQL_PORT` / `KTOR_PORT` / `WEB_HOST_PORT` and the manifest's `start_url` to match.

## Related repositories

Same monorepo shape (backend + Vite SPA, combined image) as [shougong](https://github.com/luiznaac/shougong/blob/master/AGENTS.md). The backend shares its hexagonal architecture with [portfolio-2](https://github.com/luiznaac/portfolio-2/blob/master/AGENTS.md) and the [environments](https://github.com/luiznaac/environments/blob/master/AGENTS.md) kotlin scaffold.
