#!/usr/bin/env bash
# Roll the cloudbase-platform Portainer stack to images pinned to one commit, verify, roll back on failure.
#
# Reuses the documented manual process (update the existing stack) but changes only the two CloudBase
# image lines, plus removing the API's old tenant-data bind mount if it is still there. Stack env vars, other
# volumes, networks and every other line are sent back unchanged.
# PullImage is off: images are pinned by digest, so a new one is pulled because it is missing locally,
# and Portainer does not force-recreate (restart) the unchanged Postgres container.
#
# Required env:
#   PORTAINER_URL, PORTAINER_API_KEY, PORTAINER_ENDPOINT_ID, PORTAINER_STACK_ID
#   DEPLOY_SHA            full commit SHA being deployed
#   BACKEND_IMAGE         e.g. minipcer/cloudbase-backend:<sha>@sha256:<digest>
#   FRONTEND_IMAGE        e.g. minipcer/cloudbase-frontend:<sha>@sha256:<digest>
#   HEALTH_API_URL        e.g. https://api.cloudbase.website
#   HEALTH_WEB_URL        e.g. https://www.cloudbase.website
#   GITHUB_TOKEN, GITHUB_REPOSITORY   (used to refuse rolling back to an older commit)
# Optional env:
#   DEPLOY_TIMEOUT_SECONDS (default 300)
#   DEPLOY_PREFLIGHT_SECONDS (default 600): how long the first, read-only stack reads retry while the gateway cannot reach Portainer
#   DEPLOY_RECONCILE_SECONDS (default 900): how long to wait for an unreachable Portainer before reporting unknown state
#   CF_ACCESS_CLIENT_ID / CF_ACCESS_CLIENT_SECRET (if Portainer is put behind Cloudflare Access)
#   ROLLBACK_BACKEND_IMAGE  digest-pinned build of ROLLBACK_COMPAT_SHA (deploy/session-revocation.env); used as the
#                           rollback backend when the deployed one ignores session revocation
#
# Never prints stack env values or credentials: Portainer stack responses contain the env, so they are
# only ever parsed with jq, never echoed.
set -euo pipefail

: "${PORTAINER_URL:?}" "${PORTAINER_API_KEY:?}" "${PORTAINER_ENDPOINT_ID:?}" "${PORTAINER_STACK_ID:?}"
: "${DEPLOY_SHA:?}" "${BACKEND_IMAGE:?}" "${FRONTEND_IMAGE:?}" "${HEALTH_API_URL:?}" "${HEALTH_WEB_URL:?}"
TIMEOUT="${DEPLOY_TIMEOUT_SECONDS:-300}"
# A rollout (and a rollback) must stay healthy for 30s, so a shorter timeout could never succeed.
(( TIMEOUT > 30 )) || { echo "::error::DEPLOY_TIMEOUT_SECONDS must be greater than 30"; exit 1; }
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
chmod 700 "$WORK"

log() { echo "[deploy] $*"; }
fail() { echo "::error::$*"; exit 1; }

portainer() {
  local extra=()
  if [[ -n "${CF_ACCESS_CLIENT_ID:-}" ]]; then
    extra+=(-H "CF-Access-Client-Id: ${CF_ACCESS_CLIENT_ID}" -H "CF-Access-Client-Secret: ${CF_ACCESS_CLIENT_SECRET:?}")
  fi
  curl -sS --fail --max-time 180 -H "X-API-Key: ${PORTAINER_API_KEY}" "${extra[@]}" "$@"
}

# --- read the live stack (kept in a private temp dir, never printed) ---------------------------------
# The Cloudflare tunnel in front of Portainer drops out now and then (HTTP 530 / error 1033). Nothing has
# changed yet, so these reads are retried for up to PREFLIGHT seconds while the gateway cannot reach
# Portainer. Any answer from Portainer itself (401, 403, 404, ...) is final and fails at once.
PREFLIGHT="${DEPLOY_PREFLIGHT_SECONDS:-600}"
PREFLIGHT_DEADLINE=$((SECONDS + PREFLIGHT))
preflight_get() {  # url outfile
  local code
  while :; do
    code="$(portainer -o "$2" -w '%{http_code}' "$1")" || true
    case "$code" in
      2??) return 0 ;;
      000|502|503|504|52?|530) ;;
      *) log "portainer answered HTTP ${code}; not retrying"; return 1 ;;
    esac
    (( SECONDS < PREFLIGHT_DEADLINE )) || { log "portainer unreachable (last HTTP ${code}) for ${PREFLIGHT}s"; return 1; }
    log "portainer unreachable (HTTP ${code}); retrying in 15s, nothing has been changed"
    sleep 15
  done
}
preflight_get "${PORTAINER_URL}/api/stacks/${PORTAINER_STACK_ID}" "$WORK/stack.json" \
  || fail "STATE UNKNOWN: initial stack read failed; no production change was attempted"
if ! preflight_get "${PORTAINER_URL}/api/stacks/${PORTAINER_STACK_ID}/file" "$WORK/stack-file.json" \
   || ! jq -ej '.StackFileContent' "$WORK/stack-file.json" > "$WORK/previous.yml"; then
  fail "STATE UNKNOWN: initial stack file read failed; no production change was attempted"
fi
STACK_NAME="$(jq -r '.Name' "$WORK/stack.json")"
[[ "$(jq -r '.EndpointId' "$WORK/stack.json")" == "$PORTAINER_ENDPOINT_ID" ]] || fail "stack endpoint mismatch"
log "stack ${PORTAINER_STACK_ID} (${STACK_NAME}), $(jq '.Env | length' "$WORK/stack.json") env vars preserved"

current_image() { grep -oE "image:[[:space:]]*[^[:space:]]*cloudbase-$1[^[:space:]]*" "$WORK/previous.yml" | head -1 | sed -E 's/image:[[:space:]]*//'; }
PREV_BACKEND="$(current_image backend)"
PREV_FRONTEND="$(current_image frontend)"
[[ -n "$PREV_BACKEND" && -n "$PREV_FRONTEND" ]] || fail "could not find the cloudbase-backend/frontend image lines in the live stack"
log "previous backend:  ${PREV_BACKEND}"
log "previous frontend: ${PREV_FRONTEND}"

# --- never let an older run replace a newer release ---------------------------------------------------
DEPLOYED_SHA="$(sed -nE 's/.*:([0-9a-f]{40})(@.*)?$/\1/p' <<<"$PREV_BACKEND")"
if [[ -n "$DEPLOYED_SHA" && -n "${GITHUB_TOKEN:-}" ]]; then
  if [[ "$DEPLOYED_SHA" == "$DEPLOY_SHA" ]]; then
    log "commit ${DEPLOY_SHA} is already deployed; verifying only"
  else
    STATUS="$(curl -sS --fail --max-time 60 -H "Authorization: Bearer ${GITHUB_TOKEN}" -H "Accept: application/vnd.github+json" \
      "${GITHUB_API_URL:-https://api.github.com}/repos/${GITHUB_REPOSITORY}/compare/${DEPLOYED_SHA}...${DEPLOY_SHA}" | jq -r '.status')"
    case "$STATUS" in
      ahead) log "commit is newer than deployed ${DEPLOYED_SHA:0:7}" ;;
      behind|identical) log "::notice::deployed ${DEPLOYED_SHA:0:7} is newer than or equal to ${DEPLOY_SHA:0:7}; skipping"; echo "skipped=true" >> "${GITHUB_OUTPUT:-/dev/null}"; exit 0 ;;
      # master was rewritten once (deploy/rewritten-history.txt lists the replaced commits). A release may follow one
      # of exactly those; every other divergence is still refused.
      diverged)
        if grep -qx "$DEPLOYED_SHA" "${REWRITTEN_HISTORY_FILE:-$(dirname "$0")/rewritten-history.txt}" 2>/dev/null; then
          log "deployed ${DEPLOYED_SHA:0:7} is from the rewritten history (deploy/rewritten-history.txt); ${DEPLOY_SHA:0:7} replaces it"
        else
          fail "deployed ${DEPLOYED_SHA:0:7} and ${DEPLOY_SHA:0:7} are 'diverged'; refusing to deploy automatically"
        fi ;;
      *) fail "deployed ${DEPLOYED_SHA:0:7} and ${DEPLOY_SHA:0:7} are '${STATUS}'; refusing to deploy automatically" ;;
    esac
  fi
fi

# --- build the new stack file: only the two image lines change ----------------------------------------
pin() { sed -E "s#^([[:space:]]*image:[[:space:]]*)[^[:space:]]*cloudbase-$1[^[:space:]]*#\1$2#"; }
# The one other edit: drop the tenant-data bind mount the API used to get. The API never touches that folder
# (Portainer does), and the mount handed every tenant's files to anyone who compromised the API. A "volumes:"
# header is dropped only when that mount was its sole entry. Applied to the rollout only: a rollback restores
# the previous file exactly.
TENANT_MOUNT='^[[:space:]]*-[[:space:]]*["'"'"']?/var/lib/cloudbase/users:'
strip_tenant_mount() {
  awk -v mount="$TENANT_MOUNT" '
    pending != "" {
      if ($0 ~ mount) { dropped = 1; next }
      if ($0 ~ /^[[:space:]]*-/) { print pending; pending = ""; print; next }
      if (!dropped) print pending
      pending = ""
    }
    /^[[:space:]]*volumes:[[:space:]]*$/ { pending = $0; dropped = 0; next }
    $0 ~ mount { next }
    { print }
    END { if (pending != "" && !dropped) print pending }'
}
pin backend "$BACKEND_IMAGE" < "$WORK/previous.yml" | pin frontend "$FRONTEND_IMAGE" | strip_tenant_mount > "$WORK/next.yml"
CHANGED="$(diff "$WORK/previous.yml" "$WORK/next.yml" | grep -c '^>' || true)"
[[ "$CHANGED" -le 2 ]] || fail "unexpected stack file changes (${CHANGED} lines)"
# Removed lines may only be the two old image lines, the tenant mount and its now-empty "volumes:" header.
UNEXPECTED_REMOVALS="$(diff "$WORK/previous.yml" "$WORK/next.yml" | grep '^<' | sed 's/^< //' \
  | grep -vE "^[[:space:]]*image:[[:space:]]*[^[:space:]]*cloudbase-(backend|frontend)" \
  | grep -vE "$TENANT_MOUNT" | grep -vcE '^[[:space:]]*volumes:[[:space:]]*$' || true)"
[[ "$UNEXPECTED_REMOVALS" -eq 0 ]] || fail "unexpected stack file removals (${UNEXPECTED_REMOVALS} lines)"
if grep -qE "$TENANT_MOUNT" "$WORK/previous.yml"; then
  log "removing the tenant-data mount from the API container"
fi

# --- rollback target: never a backend that would revive revoked sessions ------------------------------------
# Rolling back to a backend without session revocation would accept revoked tokens again, and one without atomic
# password reset/change would reopen those races. The target must have both: built from ROLLBACK_SAFE_SINCE or
# later, or the dedicated ROLLBACK_COMPAT_SHA build. Anything else, or an unanswered check, refuses the deploy
# before production changes.
REVOCATION_FILE="$(dirname "$0")/session-revocation.env"
SINCE=""; COMPAT_SHA=""
if [[ -f "$REVOCATION_FILE" ]]; then
  SINCE="$(sed -nE 's/^ROLLBACK_SAFE_SINCE=([0-9a-f]{40})$/\1/p' "$REVOCATION_FILE")"
  COMPAT_SHA="$(sed -nE 's/^ROLLBACK_COMPAT_SHA=([0-9a-f]{40})$/\1/p' "$REVOCATION_FILE")"
fi
image_sha() { sed -nE 's/.*:([0-9a-f]{40})(@.*)?$/\1/p' <<<"$1"; }
safe_rollback_backend() {  # $1 = commit of a backend build
  [[ -n "$1" && -n "$SINCE" ]] || return 1
  [[ "$1" == "$SINCE" || ( -n "$COMPAT_SHA" && "$1" == "$COMPAT_SHA" ) ]] && return 0
  [[ -n "${GITHUB_TOKEN:-}" ]] || return 1
  local status
  status="$(curl -sS --fail --max-time 60 -H "Authorization: Bearer ${GITHUB_TOKEN}" -H "Accept: application/vnd.github+json" \
    "${GITHUB_API_URL:-https://api.github.com}/repos/${GITHUB_REPOSITORY}/compare/${SINCE}...$1" | jq -r '.status')" || return 1
  [[ "$status" == ahead || "$status" == identical ]]
}
ROLLBACK_BACKEND="$PREV_BACKEND"
if [[ -n "$SINCE" ]] && safe_rollback_backend "$DEPLOY_SHA" && ! safe_rollback_backend "$(image_sha "$PREV_BACKEND")"; then
  if [[ -n "${ROLLBACK_BACKEND_IMAGE:-}" && "$ROLLBACK_BACKEND_IMAGE" == *@sha256:* \
        && -n "$COMPAT_SHA" && "$(image_sha "$ROLLBACK_BACKEND_IMAGE")" == "$COMPAT_SHA" ]]; then
    ROLLBACK_BACKEND="$ROLLBACK_BACKEND_IMAGE"
    log "rollback target: ${ROLLBACK_BACKEND##*/} (previous ${PREV_BACKEND##*/} ignores session revocation)"
  else
    fail "REFUSED before any change: previous backend ${PREV_BACKEND##*/} is not a safe rollback target and no pinned \
rollback build was supplied; rolling back could reactivate revoked sessions. See docs/operations.md (Session revocation and rollback)."
  fi
fi
pin backend "$ROLLBACK_BACKEND" < "$WORK/previous.yml" > "$WORK/rollback.yml"

update_stack() {  # $1 = compose file to apply
  jq -n --rawfile f "$1" --slurpfile s "$WORK/stack.json" \
    '{StackFileContent: $f, Env: $s[0].Env, Prune: false, PullImage: false}' > "$WORK/body.json"
  local code
  code="$(portainer -o /dev/null -w '%{http_code}' -X PUT -H 'Content-Type: application/json' \
    --data-binary @"$WORK/body.json" "${PORTAINER_URL}/api/stacks/${PORTAINER_STACK_ID}?endpointId=${PORTAINER_ENDPOINT_ID}")" || code="curl-failed"
  rm -f "$WORK/body.json"
  [[ "$code" == "200" ]] || { echo "::warning::stack update returned ${code}"; return 1; }
}

container() {  # $1 = service name -> "<image>|<state>|<restartCount>|<health>"
  portainer "${PORTAINER_URL}/api/endpoints/${PORTAINER_ENDPOINT_ID}/docker/containers/cloudbase-$1/json" 2>/dev/null \
    | jq -r '[.Config.Image, .State.Status, (.RestartCount|tostring), (.State.Health.Status // "none"), (.Config.Labels["org.opencontainers.image.revision"] // "")] | join("|")' \
    || echo "missing|||"
}

field() { cut -d'|' -f"$2" <<<"$1"; }  # 1=image 2=state 3=restarts 4=health 5=revision

wait_healthy() {  # $1 = expected backend image, $2 = expected frontend image, $3 = expect revision (or "")
  local deadline=$((SECONDS + TIMEOUT)) be fe pg ok_since="" restarts="" now_restarts
  while (( SECONDS < deadline )); do
    be="$(container backend)"; fe="$(container frontend)"; pg="$(container postgres)"
    if [[ "$(field "$be" 1)" == "$1" && "$(field "$fe" 1)" == "$2" \
          && "$(field "$be" 2)" == running && "$(field "$fe" 2)" == running \
          && "$(field "$be" 4)" =~ ^(none|healthy)$ && "$(field "$fe" 4)" =~ ^(none|healthy)$ \
          && "$(field "$pg" 2)" == running && "$(field "$pg" 4)" == healthy ]] \
       && [[ "$(curl -s -o /dev/null -w '%{http_code}' --max-time 15 "${HEALTH_API_URL}/api/public/app-config")" == 200 ]] \
       && [[ "$(curl -s -o /dev/null -w '%{http_code}' --max-time 15 "${HEALTH_API_URL}/api/auth/me")" == 401 ]] \
       && [[ "$(curl -s -o /dev/null -w '%{http_code}' --max-time 15 "${HEALTH_WEB_URL}/")" == 200 ]]; then
      if [[ -n "$3" ]]; then
        if [[ "$(field "$be" 5)" != "$3" || "$(field "$fe" 5)" != "$3" ]]; then
          ok_since=""; log "backend/frontend revision labels do not both match ${3}"; sleep 10; continue
        fi
      fi
      # Require 30s of stable running with no restarts: a crash loop can look "running" between samples.
      now_restarts="$(field "$be" 3)/$(field "$fe" 3)"
      if [[ -z "$ok_since" || "$now_restarts" != "$restarts" ]]; then
        ok_since=$SECONDS; restarts="$now_restarts"
      elif (( SECONDS - ok_since >= 30 )); then
        log "healthy: backend and frontend running, postgres $(field "$pg" 4), restarts ${restarts}"
        return 0
      fi
    else
      ok_since=""
      [[ "$(field "$be" 1)" == missing ]] && ! reachable && { log "waiting: portainer unreachable"; sleep 10; continue; }
      log "waiting: backend $(field "$be" 2) frontend $(field "$fe" 2) postgres $(field "$pg" 2)/$(field "$pg" 4)"
    fi
    sleep 10
  done
  return 1
}

reachable() { portainer -o /dev/null --max-time 20 "${PORTAINER_URL}/api/stacks/${PORTAINER_STACK_ID}" 2>/dev/null; }

wait_reachable() {  # until Portainer answers again, at most RECONCILE_SECONDS
  # Share one recovery budget across repeated observations; flapping must not extend it forever.
  RECONCILE_DEADLINE="${RECONCILE_DEADLINE:-$((SECONDS + RECONCILE))}"
  until reachable; do
    (( SECONDS < RECONCILE_DEADLINE )) || return 1
    log "portainer unreachable; waiting to reconcile before any rollback"
    sleep 10
  done
}

unknown_state() {
  fail "STATE UNKNOWN: Portainer unreachable for ${RECONCILE}s after the rollout of ${DEPLOY_SHA:0:7}; no blind rollback was attempted. \
Check the running cloudbase-backend/frontend images before acting. New: ${BACKEND_IMAGE##*/} Previous: ${PREV_BACKEND##*/} / ${PREV_FRONTEND##*/}"
}

RECONCILE="${DEPLOY_RECONCILE_SECONDS:-900}"

log "rolling out ${DEPLOY_SHA:0:7}"
if update_stack "$WORK/next.yml" && wait_healthy "$BACKEND_IMAGE" "$FRONTEND_IMAGE" "$DEPLOY_SHA"; then
  log "deployed ${DEPLOY_SHA}"
  echo "skipped=false" >> "${GITHUB_OUTPUT:-/dev/null}"
  exit 0
fi

# An unreachable control plane is not an unhealthy release: find out what is actually running first.
echo "::error::rollout of ${DEPLOY_SHA:0:7} not confirmed healthy within ${TIMEOUT}s; reconciling live state"
reconcile_state() {
wait_reachable || unknown_state
BE="$(container backend)"; FE="$(container frontend)"
# A successful stack request does not prove that subsequent Docker inspections succeeded.
# Never turn missing/malformed observations into a decision to mutate production.
if [[ "$(field "$BE" 1)" == missing || "$(field "$FE" 1)" == missing \
      || -z "$(field "$BE" 2)" || -z "$(field "$FE" 2)" ]]; then
  fail "STATE UNKNOWN: container inspection failed after reconnection; no rollback was attempted"
fi
portainer "${PORTAINER_URL}/api/stacks/${PORTAINER_STACK_ID}" > "$WORK/reconciled-stack.json" \
  || fail "STATE UNKNOWN: stack inspection failed; no rollback was attempted"
portainer "${PORTAINER_URL}/api/stacks/${PORTAINER_STACK_ID}/file" | jq -ej '.StackFileContent' > "$WORK/reconciled.yml" \
  || fail "STATE UNKNOWN: stack file inspection failed; no rollback was attempted"
jq -e --slurpfile s "$WORK/stack.json" '.EndpointId == $s[0].EndpointId and .Env == $s[0].Env' "$WORK/reconciled-stack.json" >/dev/null \
  || fail "STATE UNKNOWN: stack settings changed during rollout; no rollback was attempted"
if ! cmp -s "$WORK/reconciled.yml" "$WORK/next.yml" && ! cmp -s "$WORK/reconciled.yml" "$WORK/previous.yml"; then
  fail "STATE UNKNOWN: stack configuration changed during rollout; no rollback was attempted"
fi
log "live: backend $(field "$BE" 1 | sed 's#.*/##') ($(field "$BE" 2)), frontend $(field "$FE" 1 | sed 's#.*/##') ($(field "$FE" 2))"
}
reconcile_state

if [[ "$(field "$BE" 1)" == "$BACKEND_IMAGE" && "$(field "$FE" 1)" == "$FRONTEND_IMAGE" ]] \
   && wait_healthy "$BACKEND_IMAGE" "$FRONTEND_IMAGE" "$DEPLOY_SHA"; then
  log "::notice::new images are running and healthy after the control plane recovered"
  log "deployed ${DEPLOY_SHA}"
  echo "skipped=false" >> "${GITHUB_OUTPUT:-/dev/null}"
  exit 0
fi

# Health verification can itself lose connectivity; refresh observations before a mutation.
reconcile_state
if [[ "$(field "$BE" 1)" == "$PREV_BACKEND" && "$(field "$FE" 1)" == "$PREV_FRONTEND" ]]; then
  # The rollout never reached the containers. Put the stack file back so it matches what runs.
  if update_stack "$WORK/previous.yml" && wait_healthy "$PREV_BACKEND" "$PREV_FRONTEND" ""; then
    fail "rollout did not apply; production is still on the previous images (${PREV_BACKEND##*/}) and healthy; stack file restored"
  fi
fi

reconcile_state
echo "::error::rolling back to ${ROLLBACK_BACKEND##*/} / ${PREV_FRONTEND##*/}"
if update_stack "$WORK/rollback.yml" && wait_healthy "$ROLLBACK_BACKEND" "$PREV_FRONTEND" ""; then
  [[ "$ROLLBACK_BACKEND" == "$PREV_BACKEND" ]] && fail "rolled back to previous images (${PREV_BACKEND##*/})"
  fail "rolled back to ${ROLLBACK_BACKEND##*/} / ${PREV_FRONTEND##*/} (session-revocation rollback build)"
fi
reachable || unknown_state
fail "ROLLBACK FAILED with Portainer reachable: restore manually with ${ROLLBACK_BACKEND} / ${PREV_FRONTEND}"
