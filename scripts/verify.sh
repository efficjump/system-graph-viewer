#!/usr/bin/env bash
set -Eeuo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
repository_name="$(basename "$repository_root")"
cd "$repository_root"

run_backend_checks() {
  echo "==> Backend tests"
  if [[ -x backend/gradlew ]]; then
    (cd backend && ./gradlew test)
  elif [[ -f backend/gradlew ]]; then
    (cd backend && bash ./gradlew test)
  elif [[ -x backend/mvnw ]]; then
    (cd backend && ./mvnw test)
  elif [[ -f backend/mvnw ]]; then
    (cd backend && bash ./mvnw test)
  elif command -v gradle >/dev/null 2>&1 && [[ -f backend/build.gradle || -f backend/build.gradle.kts ]]; then
    (cd backend && gradle test)
  elif command -v mvn >/dev/null 2>&1 && [[ -f backend/pom.xml ]]; then
    (cd backend && mvn test)
  elif command -v docker >/dev/null 2>&1 && [[ -f backend/Dockerfile ]]; then
    docker build --target build --tag "${repository_name}-backend-verify" -f backend/Dockerfile .
  else
    echo "No supported backend build runner was found." >&2
    return 1
  fi
}

run_frontend_checks() {
  echo "==> Frontend install and checks"
  if ! command -v node >/dev/null 2>&1 \
    && command -v docker >/dev/null 2>&1 \
    && [[ -f frontend/Dockerfile ]]; then
    docker build --target build --tag "${repository_name}-frontend-verify" frontend
  elif [[ -f frontend/pnpm-lock.yaml ]]; then
    if command -v corepack >/dev/null 2>&1; then
      package_manager="$(cd frontend && node -p 'require("./package.json").packageManager')"
      (cd frontend && corepack "$package_manager" install --frozen-lockfile \
        && corepack "$package_manager" run --if-present lint \
        && corepack "$package_manager" run --if-present test \
        && corepack "$package_manager" run build)
    else
      (cd frontend && pnpm install --frozen-lockfile && pnpm run --if-present lint && pnpm run --if-present test && pnpm run build)
    fi
  elif [[ -f frontend/yarn.lock ]]; then
    command -v corepack >/dev/null 2>&1 && corepack enable
    (cd frontend && yarn install --immutable && yarn run lint --if-present && yarn run test --if-present && yarn run build)
  elif [[ -f frontend/package-lock.json ]]; then
    (cd frontend && npm ci && npm run lint --if-present && npm run test --if-present && npm run build)
  elif [[ -f frontend/package.json ]]; then
    (cd frontend && npm install && npm run lint --if-present && npm run test --if-present && npm run build)
  else
    echo "No supported frontend package configuration was found." >&2
    return 1
  fi
}

validate_compose() {
  echo "==> Docker Compose configuration"
  if ! command -v docker >/dev/null 2>&1; then
    echo "Docker is required to validate docker-compose.yml." >&2
    return 1
  fi
  docker compose --env-file .env.example config --quiet
}

run_backend_checks
run_frontend_checks
validate_compose

echo "All repository checks passed."
