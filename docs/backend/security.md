# Security

I assume the Mini PC is on a home or office network. The control plane is still locked down as if it were on the internet — because `www` and `api` are.

## What the browser is allowed to see

JWT in `localStorage`, public GitHub client id, their own projects. Not Portainer API keys, not NPM password, not `GITHUB_CLIENT_SECRET`, not webhook secret, not Docker Hub token.

Admin Hosting shows “configured” hints, not the raw secret, unless I type a new one to rotate it.

## Auth

- BCrypt passwords
- JWT session, **2 hours** (`JWT_EXPIRATION_MS`)
- Password-reset JWT, **30 minutes**, `purpose=password_reset` (rejected as a session)
- **Sign out everywhere** (Account → Security, `POST /api/auth/sign-out-everywhere`) bumps the account's session version: every session token, including the caller's, any open WebSocket and any unused reset link stop working at once. A password change or reset does the same for the other sessions
- **Two-step sign-in** (Account → Security; admins see it under Admin → Account): authenticator-app codes (TOTP, RFC 6238, own implementation checked against the RFC test vectors). After a correct password the API returns only a 5-minute `two_factor` token (never a session: the filter and WebSocket refuse purpose tokens); `POST /api/auth/login/two-factor` with the code issues the session. Codes are accepted once (last step stored, ±1 step drift), wrong codes count toward the sign-in lockout, the secret is encrypted at rest under its own label, 10 one-time recovery codes are stored as SHA-256 hashes and shown once. Turning it on needs the password and a code (a stolen session alone cannot enrol its own phone) and ends other sessions; turning it off needs the password and a code; another admin can reset it for a lost phone (audited, ends that user's sessions). The QR code is drawn in the browser (`qrcode-generator` 2.0.4, pinned, no dependencies)
- **Security alerts by email**: the owner is emailed (after commit, never blocking the change) when the password is changed or reset, two-step sign-in is turned on, off or reset by an admin, a recovery code is used, or Sign out everywhere is used; the mail says when and from which IP, and links to a password reset. Every admin is also emailed when someone gains or loses admin rights and when Admin → Hosting changes
- GitHub OAuth: the SPA checks `state` against the browser that started the flow, then posts the code to `/api/auth/github/exchange` with the user's session. There is no unauthenticated callback on the API
- Vanity subdomains: platform/infra names and anything containing the platform name (e.g. `cloudbase-login`) are reserved, because tenant apps share `cloudbase.website`
- Request bodies are size-limited (names 100–120 chars, env values 32 KB, ≤ 200 env/shared variables, terminal command 4 KB)
- An admin cannot change their own role or account status
- Terminal: **30 commands / minute** per user (each one costs several Docker calls on the shared host)
- Deploys, rollbacks and restarts: **12 per 10 minutes** per user (each pulls images and recreates containers on the shared host; webhook deploys from git pushes are not counted)
- Login does one BCrypt check even for an unknown email, so response time does not reveal which accounts exist
- 400 responses never echo JDK/library messages that name internal classes
- Request bodies are capped before anything reads them: 8 MB for the API, 5 MB for `/api/webhooks/**` (a declared larger body gets 413; a chunked one stops being read at the limit)
- Rate limiters forget expired entries once a map passes 10,000 keys, so random emails or IPs cannot grow memory without bound. Unknown-address lookups (forgot password, resend) are capped at 30/hour per IP, wrong verification codes at 30 per 15 min per IP across all addresses
- Sign-up does not reveal whether an address is registered (when email is on): a taken address gets the same answer and response shape as a new one, and the real owner receives an "account already exists" email. With email off it still answers 409, since nobody could otherwise be told
- Images that run with elevated trust are pinned by digest, not tag: Watchtower (holds the Docker socket), the edge router and isolation canary/probes (nginx), and the volume-wipe helper (alpine, mounts tenant data). Update a digest deliberately; never go back to a tag
- GitHub access tokens are encrypted at rest (AES-256-GCM, key derived from `JWT_SECRET` with a purpose label); plaintext rows are encrypted on startup. Rotating `JWT_SECRET` makes them read as disconnected, and users reconnect GitHub
- Admin → Hosting: changing the Portainer or NPM URL is refused unless that host's credential (Portainer API key / NPM password, and the Cloudflare Access secret when one is set) is typed again in the same save, so a hijacked admin session cannot point the API at its own server and receive those secrets
- Credentials saved in Admin → Hosting (Portainer API key, NPM password, GitHub client and webhook secrets, Docker Hub token, Cloudflare Access secret) are stored the same way, each sealed to its own setting name. Older plain rows still work and are encrypted 30 minutes after startup, never at startup, so an automatic release rollback never meets a value its older image cannot read. After rotating `JWT_SECRET` (or rolling back to an image from before 2026-12-06) re-enter them in Admin → Hosting; until then the environment values are used
- Public status endpoint returns only container counts: no versions, hardware or component names
- Spring Boot 3.5.x (supported line); builds on Windows behind TLS inspection need `MAVEN_OPTS=-Djavax.net.ssl.trustStoreType=Windows-ROOT`

- Frontend: `npm audit --omit=dev` is clean (what browsers load). Build tooling: the only open advisories are `tar`/`glob`/`minimatch` inside `@angular/cli`'s package fetcher (`pacote`), used by `ng add`/`ng update` only, never by `ng build`; the `tar` fix needs tar 8, which the CLI does not support yet
- GitHub webhooks: besides the HMAC, a `workflow_run` delivery is accepted once (run id + attempt + action, all inside the signed body; the delivery-id header is not signed) and only while the run's `updated_at` is under 30 minutes old, so a copied delivery cannot be replayed later to roll a service back. A manual "Redeliver" older than that is ignored: use Deploy in the service page instead
- Custom domains are refused, with the reason shown, unless they are a plain public hostname (letters, digits, hyphens, real top-level domain, no port or wildcard); a pasted URL is reduced to its hostname and international names become punycode. Nothing is stripped silently
- Libraries are checked against OSV (`api.osv.dev`). The Spring Boot BOM is overridden in `pom.xml` where it lags on security fixes (Tomcat, Jackson, Netty, PostgreSQL driver, Log4j API). Two Spring advisories remain on 6.2.x and do not apply: SSE fragment rendering, WebFlux server routes and `XsltView` are not used (fixed only in Spring 7 / Boot 4)
- nginx 1.30.6 (current stable) for the website and the edge, pinned by digest. The edge reconcile replaces an edge built from an older pinned image and rewrites routes in the same pass
- Cloudflare Access service token (Admin → Hosting, or `CF_ACCESS_CLIENT_ID`/`CF_ACCESS_CLIENT_SECRET`) is sent on every Portainer and NPM call, so both admin hosts can sit behind Access

## Known limits (not code-fixable)

- **The admin hosts are public.** `manage.cloudbase.website` (Portainer) and `npm.cloudbase.website` (Nginx Proxy Manager) answer anyone on the internet, over HTTP too, and Portainer's `/api/status` discloses its version. Close them with Cloudflare Access, in this order so nothing breaks:
  1. Zero Trust → Access → Service Auth: create a service token
  2. Put its id/secret in Admin → Hosting (API) and in GitHub secrets `CF_ACCESS_CLIENT_ID` / `CF_ACCESS_CLIENT_SECRET` (deploys)
  3. Access → Applications: one app for `manage.cloudbase.website` and `npm.cloudbase.website`, policies "your email" (Allow) and the service token (Service Auth)
  4. SSL/TLS → Edge Certificates: Always Use HTTPS on; redirect the bare `cloudbase.website` to `www`

- Tenant apps are served on `*.cloudbase.website`, the same site as the dashboard. Look-alike names are reserved, but the complete fix is a separate registrable domain for apps (on the Public Suffix List)
- Hosting secrets (Portainer API key, NPM password, Resend key) are stored unencrypted in Postgres; protect database backups accordingly. Encrypting them needs a dedicated key in the production environment, because losing them on a secret rotation would stop the platform
- Email send: **60 s** cooldown; **5 / hour** per inbox, per IP, and for the whole API (verification + reset). Slot taken before Resend. **5** wrong codes → **15 min** lock. See [email.md](email.md).
- Missing, invalid or expired JWT, or a suspended/deleted user → **401** JSON (`{timestamp,status,error,message}`). The SPA logs out on 401 only, so this must never be 403.
- `/api/admin/**` needs `ROLE_ADMIN`; a signed-in non-admin gets **403** JSON
- `/api/webhooks/**` is permit-all at Spring Security **but** the handler rejects bad HMAC
- `/ws` needs a session JWT; topics are limited to the user's own projects (`/topic/services/{projectId}`) and services (`/topic/deployments|logs/{serviceId}`), admins see all; every delivered event is re-checked. `/topic/users/{userId}` (an empty "inbox changed" ping) is its owner's only, admins included, so suspension, sign-out-everywhere or a password change cut an open socket. At most 20 live connections per account
- `/api/public/**` cached + rate-limited
- CORS and the `/ws` handshake accept only `CLOUDBASE_CORS_ALLOWED_ORIGINS` (exact origins; wildcards refused at startup). Live: `https://www.cloudbase.website,https://cloudbase.website`
- One password rule (8+ with upper, lower, digit, special) on register, reset and change. Emails are matched case-insensitively; new ones are stored lowercase
- Password-reset links are single use: the token is bound to the password hash it was issued for

## Runtime isolation

- Compose CPU, memory and process limits for every service, databases included (applied on the next deploy)
- Start command is argv (no `sh -c`)
- Volume paths cannot target `/etc`, `/proc`, and similar
- Tenant containers are not given the Docker socket
- Tenant apps and databases run with `no-new-privileges`, a 512-process cap and without the `NET_RAW`, `MKNOD` and `AUDIT_WRITE` capabilities: no packet or raw sockets (no ARP/DNS spoofing of the edge or of sibling services on the project network), no device nodes. Ping still works through Docker's unprivileged ICMP sockets. Lab-checked with nginx, Postgres 16, MySQL 8, Redis 7 and Mongo 7
- Each stack's Watchtower sidecar, the only container in a tenant stack with the Docker socket, runs with every capability dropped and `no-new-privileges`
- Images are pulled by the host's Docker daemon, so the registry part of an image is checked: Docker Hub, a DNS name under a real top-level domain, or a public IPv4 address. Loopback, private, link-local and CGNAT addresses, single-label names (`portainer:9000/x`), resolver shorthands (`127.1`, `0x7f.1`) and `.local`/`.internal`-style names are refused, and a DNS name must resolve only to public addresses, checked on save and again before every deploy
- A service's container port must be 1–65535
- Postgres for CloudBase is not published on the host in production

## Secrets in git

Never commit `.env`, `application-local.properties`, or `frontend/src/environments/environment.ts`. Compose refuses to start without `DB_PASS`, `JWT_SECRET`, `GITHUB_WEBHOOK_SECRET`. Prod profile also refuses a weak JWT.

Native Maven packaging excludes `application-local.*` from JARs, while local development can still load it from the classes directory. Docker also excludes the real local properties file from its build context. CI checks the packaged JAR for local configuration entries.

## Delete

Type the exact name. Tear down Portainer first. If that fails, keep the DB row. See [database.md](database.md#delete-order).
