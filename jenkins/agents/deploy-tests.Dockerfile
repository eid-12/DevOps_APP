# Tools for deploy/test/run-tests.sh and shellcheck: bash, curl, jq, node.
FROM node:22-bookworm-slim
RUN apt-get update \
 && apt-get install -y --no-install-recommends bash ca-certificates curl jq shellcheck \
 && rm -rf /var/lib/apt/lists/*
