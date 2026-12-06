# Jenkins (local CI)

Jenkins in Docker Compose with its own Docker-in-Docker daemon, based on the
[official Docker instructions](https://www.jenkins.io/doc/book/installing/docker/) and started from
Valentin Despa's `install-jenkins-docker` template. It runs the
same checks as the pull-request part of `.github/workflows/ci-cd.yml`, from the root
[`Jenkinsfile`](../Jenkinsfile):

1. Backend tests (JDK 17, `mvn clean verify`, plus the check that local config is not packaged)
2. Frontend build (`npm ci`, `npm audit`, `npm run build`)
3. Deploy-script tests (`shellcheck` and `deploy/test/run-tests.sh` against the mock Portainer)
4. Backend and frontend Docker image builds, without pushing them

Jenkins never publishes images or deploys. Production stays on GitHub Actions.

Merged from [eid-12/install-jenkins-docker](https://github.com/eid-12/install-jenkins-docker) with its history.
It is meant for a local machine, not production: the Docker-in-Docker container is privileged.

## Start

```bash
cd jenkins
cp .env.example .env        # set JENKINS_ADMIN_PASSWORD
docker compose up -d --build
```

Open <http://localhost:8090> and sign in as `admin` with the password from `.env`. There is no
setup wizard. Plugins, the admin user and the **cloudbase** pipeline job are all preconfigured in
[`plugins.txt`](plugins.txt) and [`casc/jenkins.yaml`](casc/jenkins.yaml). The job polls `master`
every 5 minutes. Use **Build Now** to run it right away.

| Setting | Default | |
|---|---|---|
| `JENKINS_PORT` | `8090` | UI port, bound to 127.0.0.1 (8080 belongs to the API) |
| `JENKINS_ADMIN_ID` / `JENKINS_ADMIN_PASSWORD` | `admin` / required | applied again on every start |
| `CLOUDBASE_REPO_URL` / `CLOUDBASE_BRANCH` | this repo / `master` | what the job builds |

## Stop, restart, remove

```bash
docker compose down                       # stop; jobs and history are kept in volumes
docker compose up -d                      # start again
docker compose down --volumes --rmi all   # remove everything, including build history
```

## Layout

```text
jenkins/
├── Dockerfile                    jenkins/jenkins:lts-jdk21 + git + docker CLI + plugins
├── docker-compose.yml            Jenkins + docker:dind on a private network (TLS)
├── plugins.txt                   installed at image build time
├── casc/jenkins.yaml             Configuration as Code: security, URL, the cloudbase job
├── agents/deploy-tests.Dockerfile  bash, curl, jq, node, shellcheck for the deploy tests
└── .env.example
```
