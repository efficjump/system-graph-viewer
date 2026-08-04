#!/usr/bin/env bash
set -Eeuo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$repository_root/frontend"

export VITE_API_BASE_URL="${VITE_API_BASE_URL:-/api}"
export VITE_ASSISTANT_STATUS_TIMEOUT_MS="${VITE_ASSISTANT_STATUS_TIMEOUT_MS:-35000}"

if [[ -f pnpm-lock.yaml ]]; then
  if command -v corepack >/dev/null 2>&1; then
    package_manager="$(node -p 'require("./package.json").packageManager')"
    exec corepack "$package_manager" dev
  fi
  exec pnpm dev
elif [[ -f yarn.lock ]]; then
  command -v corepack >/dev/null 2>&1 && corepack enable
  exec yarn dev
elif [[ -f package-lock.json || -f package.json ]]; then
  exec npm run dev
else
  echo "No supported frontend package configuration was found." >&2
  exit 1
fi
