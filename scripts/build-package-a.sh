#!/usr/bin/env bash
# Build and test Package A (identity/notification/gateway). The identity and
# notification integration tests use Testcontainers, which need a running Docker
# daemon.
#
# Usage:
#   bash scripts/build-package-a.sh [maven-goal]
#   default goal: clean verify

set -euo pipefail

GOAL="${1:-clean verify}"

# Docker guard: Testcontainers requires a reachable daemon. Start OrbStack if present.
if ! docker info >/dev/null 2>&1; then
  if command -v orbctl >/dev/null 2>&1; then
    echo ">> starting Docker via OrbStack..."
    orbctl start
    for i in $(seq 1 20); do
      docker info >/dev/null 2>&1 && break
      sleep 2
    done
  fi
fi
docker info >/dev/null 2>&1 || { echo "ERROR: no Docker daemon reachable for Testcontainers"; exit 1; }

export JAVA_HOME="${JAVA_HOME:-$(brew --prefix openjdk@21)/libexec/openjdk.jdk/Contents/Home}"
export PATH="$JAVA_HOME/bin:$PATH"
export DOCKER_HOST="${DOCKER_HOST:-unix:///var/run/docker.sock}"

echo ">> Java: $("$JAVA_HOME/bin/java" -version 2>&1 | head -1)"
echo ">> Running: mvn $GOAL on service-registry, identity, notification, api-gateway"
mvn -pl services/service-registry,services/identity-service,services/notification-service,services/api-gateway -am $GOAL