# API map

Spring Boot on `:8080` (embedded **Tomcat**). Technologies behind this surface: [stack.md](stack.md). Production hostname `https://api.cloudbase.website`. The SPA calls `/api` (proxied locally, same-site via NPM on live).

JSON. JWT in `Authorization: Bearer`. Validation errors come back as messages the UI already understands.

## Public (no session)

| Method | Path | Notes |
|--------|------|--------|
| POST | `/api/auth/login` | |
| POST | `/api/auth/register` | First code takes a slot; **5 / hour** site-wide |
| POST | `/api/auth/forgot-password` | 503 if mail off; generic 200 if on; 30 min link; same 5/hour cap |
| POST | `/api/auth/reset-password` | Password-reset JWT |
| POST | `/api/auth/verify-email` | 6-digit code, 15 min TTL |
| POST | `/api/auth/resend-verification` | 60 s cooldown; **5 / hour** site-wide |
| GET | `/api/public/platform-status` | Landing metrics |
| GET | `/api/public/app-config` | GitHub client id, `emailEnabled` |
| POST | `/api/webhooks/github` | HMAC required |
| GET | `/actuator/health` | |

## Session

| Method | Path |
|--------|------|
| GET | `/api/auth/me` |
| PATCH | `/api/auth/profile` and password |
| POST | `/api/auth/sign-out-everywhere` (ends every session of the account, this one included) |
| POST | `/api/auth/two-factor/setup`, `/enable` {code}, `/disable` {password, code}; public `/api/auth/login/two-factor` {twoFactorToken, code}; admin `/api/admin/users/{id}/two-factor/reset` |
| GitHub | connect / repos / disconnect |
| GET | `/api/auth/usage`, plan |
| Notifications | `/api/notifications`, unread-count, mark read |
| CRUD | `/api/projects`, `/api/projects/{id}/services/...` |
| Deploy | deploy, stop, rollback, logs, metrics, exec |
| Network | subdomain, vanity, custom domain, checks |
| Env | service env + project shared variables |
| Backups | `/api/projects/services/{id}/backups` GET, POST (202); `/{backupId}/restore` POST (202); `/{backupId}/file` GET; `/{backupId}` DELETE |
| Previews | `/api/projects/services/{id}/previews` POST {branch}; on the preview: `/api/projects/services/{id}/publish` POST (202, answers the deployment of the original service) |

Exact service sub-routes live in `ProjectController`. If a method 404s, the SPA is calling a path I removed — fix the Angular service, not NPM.

## Admin

All under `/api/admin/**`, `ROLE_ADMIN`:

- `GET /users`
- `PATCH /users/{id}/deployment-access`
- `PATCH /users/{id}/account-status`
- `PATCH /users/{id}/role`
- `POST /users/{id}/verify-email`
- `GET /infrastructure`
- `GET /audit-logs`
- Hosting settings GET/PUT
- Email: `GET /email/status`, `POST /email/domain`, `POST /email/preview`
- `POST /users/{id}/password-reset` (30 min link; skips user cooldown)

## WebSocket

`/ws` — STOMP over SockJS. Deploy events and live logs for a service the JWT can access. The bundled SPA does not use it (it polls the REST endpoints); it is there for other clients.

How it is wired (Tomcat + simple broker + interceptor): [stack.md](stack.md).

## Postman

I do not keep a collection in this repo. Use the table above or the OpenAPI in my head.

## Retrying creates

`POST /api/projects` and `POST /api/projects/{id}/services` accept an `Idempotency-Key` header (8-64 letters, digits or dashes). Repeating a request with the same key returns the original resource, also concurrently or after a restart, so a lost response (502, timeout) is safe to retry. Keys last 7 days; a key reused for different input gets 409.
