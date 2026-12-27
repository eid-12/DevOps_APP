# Operations (CloudBase itself)

Updating **CloudBase** is a different pipeline from updating a tenant app.

Pushing to `master` builds, tests and deploys CloudBase automatically through GitHub Actions ([`.github/workflows/ci-cd.yml`](../.github/workflows/ci-cd.yml)). It reuses the existing Dockerfiles and the existing Portainer stack **cloudbase-platform** (stack id 44, endpoint 3).

## CI/CD

| Trigger | Jobs | Production access |
|---------|------|-------------------|
| Pull request to `master` | backend `mvn clean verify` (JDK 17), frontend `npm ci && npm run build`, deploy-script tests (shellcheck + mock-Portainer scenarios), both Docker images built (not pushed) | none: no secrets, read-only token |
| Push to `master` | the same checks, then **publish** and **deploy** | only the `production` environment, which only `master` can use |

Because the namespace equals the `DOCKERHUB_USERNAME` secret, Actions masks it in logs (`***/cloudbase-backend`) and refuses to pass it between jobs, so only the digests travel from publish to deploy and the image references are rebuilt there.

**Publish** builds both images from the pushed commit and pushes them as `minipcer/cloudbase-{backend,frontend}:<full commit sha>`, labelled `org.opencontainers.image.revision=<sha>`. The digests are in the run summary and the `release-<sha>` artifact.

**Deploy** runs [`deploy/portainer-deploy.sh`](../deploy/portainer-deploy.sh):

1. Reads the live stack file and env from Portainer. Env values are never printed. While Cloudflare cannot reach Portainer (530/1033, 502–504 or no connection) these read-only requests are retried every 15 s for up to `DEPLOY_PREFLIGHT_SECONDS` (10 min); any answer from Portainer itself, such as 401 for a wrong key, fails at once. Only after that does it report **STATE UNKNOWN: initial stack read failed; no production change was attempted**.
2. Refuses to go backwards: if the deployed commit is newer than this one, the run is skipped; if their histories diverged, it stops for a human.
3. Replaces only the two CloudBase `image:` lines with `<repo>:<sha>@sha256:<digest>`. Env vars, volumes, networks and Postgres are sent back unchanged (prune off, pull off: the digest-pinned images are pulled because they are new, and unchanged containers such as Postgres are not recreated).
4. Waits up to 5 minutes for both containers to run the pinned images and have matching revision labels, rejects backend/frontend Docker health states other than healthy or absent, requires `cloudbase-postgres` running and healthy, `GET /api/public/app-config` = 200, `GET /api/auth/me` = 401, www = 200, then 30 s with no container restarts (catches crash loops).
5. On failure, first reconciles what is actually running. If Portainer is unreachable (Cloudflare 530/1033), it waits up to `DEPLOY_RECONCILE_SECONDS` (15 min) for it to come back instead of rolling back blind. Then:
   - new images running and healthy → the deploy succeeds;
   - previous images still running → the rollout never applied; the previous stack file is put back so it matches, and the run fails saying production is unchanged;
   - anything else → re-applies the previous stack file, waits for it to be healthy, and fails the run.

   If Portainer never comes back, the run fails with **STATE UNKNOWN** and sends no rollback. Check the running `cloudbase-backend`/`cloudbase-frontend` images before doing anything, then re-run the failed job once the tunnel is stable.
   A stack response alone is insufficient: failed container inspections also produce **STATE UNKNOWN**.
   Before recovery mutations the script refreshes container and stack observations, checks the endpoint and environment,
   and refuses to overwrite a stack file that differs from both its original and proposed versions. Repeated
   observations share one recovery waiting budget. A revision-label mismatch restarts the 30-second stability window.
   The deploy job allows 45 minutes for rollout, outage reconciliation, verification and rollback.
6. On success, moves `:latest` to the deployed digests (so manual tooling that still uses `:latest` stays correct).

Only one deploy runs at a time (`concurrency: production-deploy`); a newer queued run supersedes an older pending one.

Postgres data lives in the named volume `cloudbase-platform_cloudbase_postgres_data`; deploys never remove volumes. Expect a few seconds of API downtime while the backend container is replaced.

The deploy logic is covered by `deploy/test/run-tests.sh` (healthy rollout, failed HTTP or Docker health checks → rollback, crash loop → rollback, mixed revisions, frontend label mismatch, outage before rollout or with the rollout not applied / applied / never recovering, failed inspections, concurrent stack edits, older commit skipped, diverged history refused, wrong key fails safely, no secret values in output). CI runs it before anything is published.

### Required GitHub settings

Secrets can be **repository** secrets (Settings → Secrets and variables → Actions) or **`production` environment** secrets (Settings → Environments → `production`); an environment secret overrides a repository secret of the same name. The `production` environment's deployment branches are **`master` only**, and only the publish/deploy jobs use it. Pull-request jobs reference no secrets. Values are never committed.

| Kind | Name | Value |
|------|------|-------|
| Secret | `DOCKERHUB_USERNAME` | Docker Hub account that owns the images (`minipcer`); falls back to the variable or `minipcer` |
| Secret | `DOCKERHUB_TOKEN` | Docker Hub access token for that account with **Read & Write** scope (not the account password) |
| Secret | `PORTAINER_API_KEY` | Portainer API key that can update stack 44 on endpoint 3 |
| Secret (optional) | `CF_ACCESS_CLIENT_ID`, `CF_ACCESS_CLIENT_SECRET` | only if `manage.cloudbase.website` is put behind Cloudflare Access |
| Variable (optional) | `DOCKERHUB_NAMESPACE`, `PORTAINER_URL`, `PORTAINER_ENDPOINT_ID`, `PORTAINER_STACK_ID` | defaults: `minipcer`, `https://manage.cloudbase.website`, `3`, `44` |

### Verifying a release

- The run's **Deploy to production** job ends with `deployed <sha>`.
- Live: `curl -s -o /dev/null -w '%{http_code}' https://api.cloudbase.website/api/auth/me` returns `401`.
- Portainer → container `cloudbase-backend` → image is `minipcer/cloudbase-backend:<sha>@sha256:…`.

### Rolling back by hand

Automatic rollback covers a failed rollout. To return to an earlier good release later:

1. Find its digests in that run's summary or `release-<sha>` artifact.
2. Portainer → Stacks → cloudbase-platform → Editor: set both `image:` lines to those `<repo>:<sha>@sha256:<digest>` values, keep everything else, **Update the stack** with "Re-pull image" on.
3. A later push to `master` will deploy again; to stop that, revert the bad commit on `master` instead.

#### Session revocation and rollback

Since migration `V19`, session tokens and reset links carry the user's `session_version` (`sv`); a password change
or reset increments it and earlier tokens are refused. Reset and change are also atomic (row lock, exactly one winner).
A safe rollback backend needs both. Older backends ignore `sv` and **accept revoked tokens again until they expire**;
`7311725` has `sv` but not atomic reset/change, so it is not safe either. The floor is `ROLLBACK_SAFE_SINCE`
(`85e0b37`) in `deploy/session-revocation.env`.

**Automatic rollback (pipeline).** Before changing production the deploy script picks the rollback backend:

| Deployed (previous) backend | Result |
|---|---|
| `ROLLBACK_SAFE_SINCE` or a descendant | deploy; roll back to the previous backend if needed |
| older, CI supplied the verified rollback build | deploy; roll back to `cloudbase-backend:<ROLLBACK_COMPAT_SHA>@<digest>` with the previous frontend |
| older, no valid rollback build, or the check cannot be answered | `REFUSED before any change`; production is untouched |

The rollback build is branch `rollback/1b885e9-sv`: `1b885e9` plus only session-version checks and row-locked
password change/reset (same `V19` file and `sv` claim). The publish job builds it from `ROLLBACK_COMPAT_SHA`, verifies
the pushed digest's revision label, and passes it as `ROLLBACK_BACKEND_IMAGE`. Covered by `deploy/test/run-tests.sh`
scenarios 16-20, `tests/local/rollback_check.py --expect-safe` and `tests/local/race_verify.py`.

**Manual rollback** to a release older than `ROLLBACK_SAFE_SINCE`:

1. Use the rollback build instead of the old backend: Portainer → Stacks → cloudbase-platform → Editor, set the
   backend `image:` to `<namespace>/cloudbase-backend:<ROLLBACK_COMPAT_SHA>@<digest>` (digest from the publish job
   summary of any release that built it) and the frontend to the release you are returning to. Keep everything else.
2. Verify: `GET /api/auth/me` with a token issued before a password change returns `401`; signing in works.
3. Rolling forward again needs nothing extra; tokens are interchangeable between the two lines.

Only if the rollback build is unavailable and the old backend must run anyway: rotate `JWT_SECRET` in the same stack
update (every session ends, revoked ones included). That is a production secret rotation and needs the owner's
approval first. The plain old image without either step must not be used.

Keep `ROLLBACK_COMPAT_SHA` and its image until a verified replacement exists: a production release at or after
`ROLLBACK_SAFE_SINCE` that passed the deploy health checks, with `tests/local/rollback_check.py --expect-safe` and
`race_verify.py` passing against that exact build. Running such a commit is not sufficient on its own.

The first deploy of the `sv` release signs every user out once (earlier tokens have no `sv`); approved by the owner.

## Manual deploy (fallback when Actions is unavailable)

1. Verify from clean outputs: `mvn clean verify` in `backend/`, `npm ci && npm run build` in `frontend/` (see the README “Test” section). The Dockerfiles build from source, so the images never reuse a local `target/` or `node_modules`. Do not bake `application-local.properties` into the JAR.
2. Build and push both images tagged with the full commit SHA (`docker build --label org.opencontainers.image.revision=<sha> -t minipcer/cloudbase-backend:<sha> backend`, same for `frontend`; nginx must listen on 3000).
3. On Portainer, update stack **cloudbase-platform** with the two image lines pinned to `<sha>@<digest>` and pull enabled.
4. Take a database backup first: `pg_dump -U cloudbase -d cloudbase -Fc` inside `cloudbase-postgres`.

Frontend pages: the home page (`index.html`, `ar/index.html`) is finished HTML written by the build; every other address starts from `index.csr.html`. An address outside the list in `frontend/nginx.conf` answers 404, so a new top-level route must be added there too.

Frontend cache: `index.html` is `Cache-Control: no-store` so a stale SPA chunk is less likely after a roll.

## Custom domain ownership

Saving a custom domain only records a claim (`custom_domain_pending` plus a random token). It is not routed and does
not block anyone: another tenant may claim the same name, and whoever proves DNS control first gets it. The owner
publishes TXT `_cloudbase-challenge.<domain>` = `cloudbase-verify=<token>` and selects Verify
(`POST /api/projects/services/{id}/custom-domain/verify`); only then does the domain become `custom_domain`, get an
NPM host and an edge route. An active domain stays unique (V10 index); a claim expires after 72 hours. Until the
new domain is verified, the previous one keeps working. DNS lookups use the system resolver unless
`CLOUDBASE_DOMAINS_DNS_SERVER` is set (e.g. `dns://1.1.1.1`).

Rollout (V23): existing active domains are marked verified (`custom_domain_verified_at`) and keep routing; they were
accepted without proof before this release. To re-check one, clear it and claim it again. Production had no tenant
services when inspected, so nothing is affected there. The API container needs outbound DNS (UDP/TCP 53) for TXT
lookups; a lookup failure counts as "not proven" and leaves the claim pending. Activation commits the domain, then
routes it synchronously (NPM host and edge table); if routing fails the previous domain and the claim are restored and
the API answers 502. A claim that loses to another service's active domain is discarded.

Rollback: a V23 trigger refuses any new active `custom_domain` unless `custom_domain_verified_at` is set in the same
write. A release from before V23 (for example 37cfe4a) starts on a V23 database and keeps serving verified domains,
but its attempts to activate a domain are refused (fail closed); clearing domains still works. No database restore is
needed to roll back; roll forward again to re-enable domain changes.

## Repository authority

A GitHub service can be created for, or switched to, a repository only if the owner's connected GitHub account has
push access to it (GitHub `permissions.push`: owners, admins, maintainers and write collaborators). Otherwise the
request is refused with 403 before anything is stored or written to GitHub. CI provisioning re-checks it and records
`ciRepoAccessVerified`; `workflow_run` webhooks deploy only services with that flag.

Older installations: GitHub services created before this check carry no flag and receive no webhook deploys. To
recover one, its owner (GitHub still connected) opens the service and runs **Sync CI** (or
`POST /api/projects/services/{id}/github/sync-ci`). That re-checks push access, sets the flag, rewrites the CI files
and keeps the existing webhook (hooks are matched by URL, so syncing again never adds a second one). If the owner
no longer has push access the flag stays false and nothing is written. To list affected services (read-only):
`select id, source_details->>'repositoryUrl' from services where source_type='GITHUB' and
coalesce(source_details->>'ciRepoAccessVerified','') <> 'true';`. Covered by `tests/local/ci_recovery.py`.

## Tenant network isolation

Tenant containers never join the platform network `cloudbase` (it holds `cloudbase-postgres`, `cloudbase-backend`,
Portainer and other workloads). Every app and database of a project joins only that project's network `project-<id>`
(host bridge `cbp-<id>`). Before each deploy the API creates that network if missing (within 30 s, or the deploy fails
before any stack call). A deploy is refused if the network holds anything other than the edge and `cb-*` tenant
containers, so never attach platform or unrelated containers to it.

Nginx Proxy Manager never joins a project network (its admin UI listens on :81 on every network it joins). The API
runs an edge, `cloudbase-edge` (plain nginx, :80 only), on the network `cloudbase-edge` shared only with
`nginx-proxy`, and joins the edge to every project network that holds an app. NPM forwards every tenant hostname to
`cloudbase-edge:80`; the edge routes by Host to the app container from a route table the API rewrites on each change,
and serves only requests from the edge network. Every 2 minutes (`CLOUDBASE_EDGE_RECONCILE_MS`) the API recreates
the edge, reconnects NPM and the edge and rewrites the routes if any of them were removed or recreated. Deleting a
project detaches the edge and removes the network. The admin "Docker network" setting no longer decides where tenant
containers attach.

Docker also accepts connections from any bridge to published ports on a container's IP, so the host needs
`deploy/egress-guard` (see its README) to stop tenant bridges from reaching NPM :81, Portainer and other published
services. That is a host change applied separately.

The application fails closed without it. Before every tenant deploy, and every 30 s for each project with deployed
services (`CLOUDBASE_ISOLATION_CHECK_MS`), a short-lived probe on the project network must fail to reach
`cloudbase-guard-canary` (publishes :80 on 127.0.0.1) and must reach `cloudbase-edge` (control). Unproven isolation
refuses the deploy before any stack call. Proven exposure stops every container of that project and marks its
services quarantined (owner notified, UI "Paused for safety"); proven protection starts them again. A failed probe
leaves running services alone and starts nothing. Tenant containers use `restart: "no"`, so after a crash or a
Docker/host restart they stay stopped until the API has proven isolation and starts them (within one interval).

## Local vs live

| | Local | Live |
|--|-------|------|
| Compose | `docker-compose.yml` (builds from source) | `deploy/docker-compose.prod.yml` (prebuilt images, pinned by CI/CD) |
| UI | `http://localhost:4200` | `https://www.cloudbase.website` |
| API | `http://localhost:8080` | `https://api.cloudbase.website` |
| GitHub callback | `http://localhost:4200/auth/github/callback` | `https://www.cloudbase.website/auth/github/callback` |

I never commit `.env`, `backend/src/main/resources/application-local.properties`, or `frontend/src/environments/environment.ts`.

## If something looks “offline”

Admin → Infrastructure talks to the API, which talks to Portainer. If the browser still shows Portainer as down with empty metrics, it is usually an old JS bundle. Hard refresh. The live API route is `GET /api/admin/infrastructure`.

## Whole site down with HTTP 530 (Cloudflare tunnel)

`530` (Cloudflare error 1033) on `www.`, `api.`, `manage.` and `npm.` at once means Cloudflare cannot reach the tunnel connector (`cloudflared`) on the Mini PC. The application is not involved: nothing in CloudBase or the release scripts touches `cloudflared` (the Docker janitor and image cleanup only remove `cb-svc-*` containers and unused `minipcer/*` / tenant images, never forced).

Observed on 2026-12-06: drops of about 5–15 minutes at 08:55, ~09:25, ~10:03 and ~10:44 UTC, recovering on their own; the 08:55 and 10:44 drops happened with no release touching the host. While a drop lasts, releases wait up to 10 minutes and then stop with "no production change was attempted", and image cleanup waits 5 minutes and then skips with a warning.

Checks and fixes on the Mini PC, most likely first:

1. **Tunnel transport.** `cloudflared` uses QUIC over UDP 7844 by default; many home routers and ISPs drop or throttle long-lived UDP, which looks exactly like these drops. Switch to HTTP/2 over TCP 443: add `protocol: http2` to the tunnel's `config.yml`, or set `TUNNEL_TRANSPORT_PROTOCOL=http2` on the `cloudflared` container/service, then restart it. In the logs, QUIC trouble shows as `failed to dial to edge with quic`, `timeout: no recent network activity` or repeated `Unregistered tunnel connection`.
2. **Logs around a drop:** `docker logs <cloudflared container> --since 3h 2>&1 | grep -Ei "error|fail|unregister|retry"` (or `journalctl -u cloudflared --since "3 hours ago"`).
3. **A second connector.** Run another `cloudflared` with the same tunnel token (another container, or on a second machine on the LAN); Cloudflare uses whichever connector is up, so one restart or network blip no longer takes the site down.
4. **Keep it running:** restart policy `unless-stopped`/`always` (or `Restart=always` in systemd), a current `cloudflared` version, and no power saving or sleep on the Mini PC's network adapter.
5. **Host pressure:** if drops line up with releases or heavy builds, check memory/CPU (`docker stats`, `free -m`): an exhausted host can stall the connector.
