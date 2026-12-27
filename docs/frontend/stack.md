# Frontend stack

Angular SPA (`frontend/`). Screens and journeys: [product.md](product.md). Backend protocols: [../backend/stack.md](../backend/stack.md).

## Runtime

| Piece | Choice |
|-------|--------|
| Framework | Angular **21.2.25** (Node 22 builds) |
| Language | TypeScript **5.9.3** |
| Build | `@angular/build` 21.2.29 (esbuild/Vite `application` and `dev-server` builders); the webpack-based `@angular-devkit/build-angular` was dropped with its dev-server advisories |
| UI | PrimeNG 21.1.10 + PrimeUIX themes 3.1.0; Lara restyled with our own colours in `main.ts` (one light look) |
| Spinner | `ngx-spinner` 22.0.1 (npm registry) |
| Font | IBM Plex Sans, Condensed, Arabic and Mono via `@fontsource` (OFL-1.1, self-hosted; `styles/fonts.css`) |
| Streams | RxJS **7.8** |
| Local serve | `ng serve` on `:4200`, proxy `/api` and `/ws` → `:8080` (`proxy.conf.json`) |
| Production | nginx image, listen **3000** |

## Code layout (`frontend/src/app`)

| Folder | Holds |
|--------|-------|
| `core` | API clients, session, interceptors, models: one instance for the whole app |
| `shared` | Components and functions more than one feature uses |
| `features/<name>` | One screen each: a page that arranges small components, and a `data` folder with its state and rules |
| `layouts` | The frame around every page |

A page's state lives in a store it provides (`service.store.ts`), so tabs share one copy. Components are standalone,
`OnPush` and signal-based. Rules that can be wrong are plain functions with a `.spec.ts` beside them; `npm test` runs
them (Vitest) and so does CI.

There is no NgRx. App state is services + interceptors (`frontend/src/app/core/`).

## Talking to the API

| Piece | File | Job |
|-------|------|-----|
| Bearer token | `auth.interceptor.ts` | `Authorization` on `/api/**` |
| Errors | `api-error.interceptor.ts` + `friendly-error.ts` | Map JSON `message` for toasts |
| Loading | `loading.interceptor.ts` | Global spinner |
| Config | `app-config.service.ts` | `GET /api/public/app-config` at boot |
| Auth | `auth.service.ts` | Login, JWT in `localStorage`, `/auth/me` |
| Projects | `projects-api.service.ts` | CRUD, deploy, logs, domains |
| Admin | `admin.service.ts` | Users, hosting, audit |
| GitHub | `github-oauth.service.ts` | Browser OAuth; secret stays on the API |

The SPA always talks to the Spring Boot API (`apiBaseUrl`); there is no offline/mock mode.

## Look and styles

Charcoal on warm stone, straight edges, ruled lines instead of cards. Clay orange marks what can be acted on
(primary button, current tab) and nothing else; green, blue, ochre and red only report a state. Colours, fonts and
the radius are CSS variables in `_tokens.scss`: change them there, never in a component.

| File in `src/styles/` | Holds |
|------|-------|
| `_tokens.scss` | Colours, fonts, radius, and the dark `screen` mixin for logs and the terminal |
| `_base.scss` | Page defaults, focus ring, reduced motion |
| `_controls.scss` | Buttons, state labels, forms, tabs, dialogs, empty states |
| `_shell.scss` | Page heading, top bar, footer |
| `_home.scss` | Public homepage (English and Arabic) |
| `_projects.scss` | Projects list, service rows, first steps, sign-in |
| `_service.scss` | Service tabs, variables, account, admin, help |
| `_widgets.scss` | Pickers, tables, notifications, PrimeNG selects |
| `_utilities.scss` | Spacing and layout helpers |

The interface is English. Arabic exists for search: the `/ar/` page and its metadata from `core/public-home.json`.

The build writes `/` and `/ar/` out as finished HTML (`main.server.ts`), so their text shows before any script runs;
`scripts/localize-home.mjs` then checks both. Code that runs on these pages must not touch `window` or
`localStorage` while they are written: use `afterNextRender`. All other pages are drawn in the browser.

## Live updates

**Live updates.** `core/realtime.service.ts` is a small STOMP 1.2 client (no third-party package) on the raw WebSocket of `/ws` (`/ws/websocket`, same origin, session token in CONNECT). It connects only while a page watches a topic, sends an end-of-line heart-beat every 20 s (Cloudflare drops idle sockets at 100 s), reconnects with backoff and closes on sign-out. The dashboard and project page update service statuses live from `/topic/services/{projectId}`; the service page shows new deployments (including git-push/webhook ones) and their progress from `/topic/deployments/{serviceId}` and refreshes logs on `/topic/logs/{serviceId}`; `core/deploy-notifier.service.ts` shows a site-wide notice when a service goes live or fails. The notification bell refreshes on its own `/topic/users/{userId}` ping (sent after commit, no content) and polls every 2 min while connected, 30 s otherwise. Polling stays as the fallback (slowed to 10 s while the socket is up); container logs and metrics are still polled. Lab check: `tests/local/live_updates.mjs`.
