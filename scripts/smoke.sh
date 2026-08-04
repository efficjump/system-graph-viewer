#!/usr/bin/env bash
set -Eeuo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$repository_root"

if [[ ! -f .env ]]; then
  echo ".env is missing. Run 'make init' first." >&2
  exit 1
fi

env_value() {
  local key="$1"
  local fallback="$2"
  local override="${!key:-}"
  local value
  if [[ -n "$override" ]]; then
    printf '%s' "$override"
    return
  fi
  value="$(awk -F= -v key="$key" '$1 == key {sub(/^[^=]*=/, ""); print; exit}' .env)"
  printf '%s' "${value:-$fallback}"
}

frontend_port="$(env_value FRONTEND_PORT 3000)"
backend_port="$(env_value BACKEND_PORT 8080)"
frontend_url="http://127.0.0.1:${frontend_port}"
backend_health_url="http://127.0.0.1:${backend_port}/actuator/health"

wait_for_http() {
  local label="$1"
  local url="$2"
  local attempts=45

  for ((attempt = 1; attempt <= attempts; attempt += 1)); do
    if curl --fail --silent --show-error --output /dev/null "$url"; then
      echo "OK  $label ($url)"
      return 0
    fi
    sleep 1
  done

  echo "FAIL  $label did not become ready: $url" >&2
  return 1
}

docker compose ps
wait_for_http "backend" "$backend_health_url"
wait_for_http "frontend" "${frontend_url}/healthz"
wait_for_http "application" "$frontend_url"

echo "Local stack smoke test passed."
