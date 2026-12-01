-- Acceptance seed — registers the dev-only external system the dependency-smoke manifest uses to
-- drive POST /tasks/one-time without any outside service. Applied by the acceptance runbook's `app`
-- ready probe (docs/runbooks/acceptance.md) once the API answers /health/internal.
--
-- The token is the canonical dev fixture shape (`dev-<app>-<suffix>`), so it lives only in local
-- databases and test suites — never a shared environment. Only its SHA-256 is stored, exactly as a
-- real caller's token would be (backend/docs/external-systems.md). Idempotent (REPLACE on the
-- primary key) because the ready probe may poll more than once.

REPLACE INTO external_systems (`name`, token_hash, active)
VALUES ('acceptance', SHA2('dev-acceptance-fixture-token', 256), TRUE);
