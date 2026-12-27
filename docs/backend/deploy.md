# Deploy (tenant apps)

This is how a **user app** goes live. It is not how I update CloudBase itself.

A user needs `deploymentEnabled`. I turn that on from Admin → users.

## Three sources

| Source | What happens |
|--------|----------------|
| GitHub repo | I bootstrap CI on their repo, GitHub builds the image, webhook tells me to roll the stack |
| Docker image | I point the stack at an existing image (Docker Hub) |
| Database | I run a managed DB container (Postgres / MySQL / …) with generated credentials |

## GitHub path (the long one)

1. User connects GitHub on Account, then adds a service from a repo.
2. Backend writes (if needed) a Dockerfile and `.github/workflows/cloudbase-deploy.yml`, and registers a webhook. It writes no secrets.
3. GitHub Actions builds and publishes to the repository's own GitHub Container Registry (`ghcr.io/<owner>/<repo>`) with its scoped `GITHUB_TOKEN`.
4. GitHub POSTs the webhook to `api.cloudbase.website`. I check `GITHUB_WEBHOOK_SECRET`.
5. Backend writes a compose file in memory: app service, resource limits, network `cloudbase`, env vars, optional volume, optional Watchtower sidecar for that stack.
6. The backend pulls the private image with the owner's GitHub token, then Portainer creates or updates the stack without an anonymous re-pull. Details: [github.md](github.md#webhook).
7. Backend creates or updates the NPM proxy host so `https://<host>` hits the container.
8. UI deploy stages: Queued → Building → Deploying → Verify → Success or Failed.

Later `git push` on that repo repeats 3–8. The Mini PC does not compile their Node/Java app; GitHub does.

## Docker image path

No GitHub workflow. I take the image reference they typed, generate compose, Portainer pull, NPM host. Same quotas and network.

A registry that does not answer, or breaks off a download, is tried three times before the deploy fails (`RegistryTrouble`); "no such image" fails at once.

## Database path

Separate container, credentials generated, connection string shown in the UI. Type and port stay locked after create.

The deploy ends when the engine takes connections, not when its container runs (`DatabaseReadiness`): the first start creates the data files, about half a minute for MySQL. After 3 minutes without an answer the deploy still succeeds and its log says so, because recovering much data takes longer.

## Updating without a pause (`StandIn`)

An app that answers now is never stopped before its new version answers:

1. The new version starts beside the old one as `<container>-next`, with the same limits and network.
2. The edge asks it for its front page from inside the project network, up to 3 minutes. Any status below 500 counts.
3. It answers: the edge sends visitors to it, the service's own container is replaced, visitors go back to that one, and the temporary container is removed.
4. It does not answer: it is removed, the deploy fails, and the old version was never touched. The service stays `RUNNING`.

Replaced the plain way, with a short pause: databases, services with a volume (two versions must not write the same files), first deploys, and apps that do not answer HTTP. Watchtower's own updates of Docker-image services also pause briefly. The app runs twice for a moment, so it briefly uses twice its memory. `tests/local/live_update.py` proves this on a real engine under constant requests.

Variables reach the container exactly as typed: Portainer hands them to Compose in an env file, so `StackClient` quotes every value Compose would otherwise change (`$NAME`, ` #`, quotes, line breaks). A Docker image that answers nobody on its port still counts as deployed, since it may be a worker; the deploy log then names the port.

Names are unique inside a project (`ServiceNames`): a service's name is its address there.

## Branch previews (`PreviewService`)

A preview is a second GitHub service in the same project with `preview_of` set: another branch, its own address, a copy of the variables (so also the same database), no volume. It deploys when the workflow run of that branch succeeds, never from `latest`; only the default branch moves that tag. Publishing deploys the preview's image tag to the original service. At most 3 per service, counted in the plan, removed 7 days after their last deploy.

## After it is live

Logs in the service page mix the deploy trail with Portainer container logs. Metrics come from Portainer stats through the API; the UI polls them. Rollback is “run this previous image again”, not git revert on their laptop. A Docker service goes back to the image recorded with that deployment, and its settings then name that image too, so the next deploy stays on it.

If email is on and they opted in, I can mail deploy success/failure. If Resend is off, the UI still shows the result.

## Networking and domains

Public HTTPS is Nginx Proxy Manager; NPM finds containers by name on the Docker network `cloudbase`. Platform hostnames are reserved ([../architecture.md](../architecture.md#reserved-hostnames)).

A tenant service can be reached at:

1. **A random platform host** such as `cloudbase8472.cloudbase.website`, always present after a successful deploy.
2. **A vanity name**: one slug per account (`myapp.cloudbase.website`). The service's Network tab checks availability; it can be moved between the user's own services but never taken from someone else.
3. **A custom domain**: the user CNAMEs (or ALIASes) `app.example.com` to `cloudbase.website`; after the check, NPM gets a proxy host for that name with the certificate `NPM_CERTIFICATE_ID`.

After Portainer has the container, the API creates the NPM proxy host: hostname → container name on `cloudbase`, plain HTTP to the container's internal port (80, 3000, 8080, …). No host ports are opened on the Mini PC, so many services can each listen on 80 inside their own container.

Locally, `ng serve` on `:4200` proxies `/api` and `/ws` to `:8080`; there is no NPM, and the GitHub OAuth callback must be the localhost one.
