#!/usr/bin/env bash
set -Eeuo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$repository_root"

if [[ -e .env ]]; then
  echo ".env already exists; leaving it unchanged."
  exit 0
fi

if command -v openssl >/dev/null 2>&1; then
  demo_db_password="$(openssl rand -hex 24)"
elif command -v python3 >/dev/null 2>&1; then
  demo_db_password="$(python3 -c 'import secrets; print(secrets.token_hex(24))')"
else
  echo "Unable to generate a local secret: install openssl or Python 3." >&2
  exit 1
fi

temporary_env="$(mktemp "${TMPDIR:-/tmp}/system-graph-viewer-env.XXXXXX")"
trap 'rm -f "$temporary_env"' EXIT

sed "s/^DEMO_DB_PASSWORD=.*/DEMO_DB_PASSWORD=${demo_db_password}/" \
  .env.example > "$temporary_env"
chmod 600 "$temporary_env"
mv "$temporary_env" .env
trap - EXIT

echo "Created .env with a generated local demo database password."
