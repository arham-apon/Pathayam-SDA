#!/usr/bin/env bash
# Manual smoke test for Package A's Identity Service (§9.4 of abidur_rahman_asif.md).
# Requires the identity-service to be running standalone on localhost:8081
# (typically `PATHAYAM_SECURITY_MODE=dev mvn -pl services/identity-service -am spring-boot:run`).
#
# Exercises the three public endpoints:
#   1. POST /auth/register
#   2. POST /auth/login
#   3. GET  /auth/.well-known/jwks.json
#
# Usage:
#   bash scripts/smoke-a.sh [base-url]
#   default base-url: http://localhost:8081

set -euo pipefail

BASE_URL="${1:-http://localhost:8081}"
EMAIL="r1@test.com"
PASSWORD='Str0ng!Passw0rd'

# Guard: the service must be reachable before we curl anything.
if ! curl -fsS "$BASE_URL/actuator/health" >/dev/null 2>&1; then
  echo "ERROR: no service at $BASE_URL (is identity-service running?)." >&2
  exit 1
fi

echo ">> 1. register"
curl -s -XPOST "$BASE_URL/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\",\"fullName\":\"Rider One\",\"phone\":\"+8801700000001\",\"roles\":[\"RIDER\"]}"
echo

echo ">> 2. login"
curl -s -XPOST "$BASE_URL/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\"}"
echo

echo ">> 3. jwks.json"
curl -s "$BASE_URL/auth/.well-known/jwks.json" | head -c 400
echo
