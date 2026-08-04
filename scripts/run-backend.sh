#!/usr/bin/env bash
set -Eeuo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$repository_root/backend"

export SYSTEM_GRAPH_ANALYSIS_ALLOWED_ROOTS="${SYSTEM_GRAPH_ANALYSIS_ALLOWED_ROOTS:-$repository_root}"

if [[ -x ./gradlew ]]; then
  exec ./gradlew bootRun
elif [[ -f ./gradlew ]]; then
  exec bash ./gradlew bootRun
elif [[ -x ./mvnw ]]; then
  exec ./mvnw spring-boot:run
elif [[ -f ./mvnw ]]; then
  exec bash ./mvnw spring-boot:run
elif command -v gradle >/dev/null 2>&1 && [[ -f build.gradle || -f build.gradle.kts ]]; then
  exec gradle bootRun
elif command -v mvn >/dev/null 2>&1 && [[ -f pom.xml ]]; then
  exec mvn spring-boot:run
else
  echo "No supported backend build runner was found." >&2
  exit 1
fi
