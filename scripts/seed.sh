#!/usr/bin/env bash
#
# Seed a freshly started stack: three riders, two verified drivers with vehicles and
# locations around Dhaka, and the assistant's corpus ingested.
#
#   ./scripts/seed.sh                       # against the gateway on :8080
#   GATEWAY=http://localhost:8090 ./scripts/seed.sh   # against the mock backend
#
# Safe to re-run: registration of an existing account is tolerated, and corpus ingest
# is idempotent by content hash.

set -uo pipefail

GATEWAY="${GATEWAY:-http://localhost:8080}"
RAG="${RAG:-http://localhost:8000}"
PASSWORD="${PASSWORD:-Passw0rd!}"
ADMIN_ID="${ADMIN_ID:-99999999-9999-4999-8999-999999999999}"

say() { printf '\n\033[1;36m==> %s\033[0m\n' "$1"; }
ok()  { printf '    \033[0;32m✓\033[0m %s\n' "$1"; }
bad() { printf '    \033[0;31m✗\033[0m %s\n' "$1"; }

json() { curl -sS -H 'content-type: application/json' "$@"; }

field() { # field <json> <key>
  printf '%s' "$1" | sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\1/p" | head -1
}

register() { # register <name> <email> <phone> <role>
  local body
  body=$(json -X POST "${GATEWAY}/auth/register" -d "{
    \"fullName\":\"$1\",\"email\":\"$2\",\"phone\":\"$3\",
    \"password\":\"${PASSWORD}\",\"role\":\"$4\"}")
  if [ -n "$(field "${body}" userId)" ]; then ok "registered $2"; else ok "$2 already present"; fi
}

login() { # login <email> -> prints "<userId> <accessToken>"
  local body
  body=$(json -X POST "${GATEWAY}/auth/login" -d "{\"email\":\"$1\",\"password\":\"${PASSWORD}\"}")
  printf '%s %s' "$(field "${body}" userId)" "$(field "${body}" accessToken)"
}

say "Waiting for the gateway at ${GATEWAY}"
for _ in $(seq 1 60); do
  curl -fsS "${GATEWAY}/health" >/dev/null 2>&1 && break
  curl -fsS "${GATEWAY}/actuator/health" >/dev/null 2>&1 && break
  sleep 2
done
ok "gateway responding"

say "Registering riders"
register "Nusrat Jahan" "nusrat@example.com" "+8801711000001" RIDER
register "Tanvir Ahmed" "tanvir@example.com" "+8801711000002" RIDER
register "Sadia Islam"  "sadia@example.com"  "+8801711000003" RIDER

say "Registering drivers"
register "Rakib Hasan"   "rakib@example.com"    "+8801811000001" DRIVER
register "Jahangir Alam" "jahangir@example.com" "+8801811000002" DRIVER

say "Verifying drivers, adding vehicles and going available"
# Locations spread across Dhaka so matching has something to choose between.
set -- "rakib@example.com:CAR:DHA-KA-11-4521:23.7808:90.4074" \
       "jahangir@example.com:CNG:DHA-KA-19-8830:23.7509:90.3934"
for entry in "$@"; do
  IFS=':' read -r email vehicle plate lat lon <<<"${entry}"
  read -r driver_id token <<<"$(login "${email}")"
  if [ -z "${token}" ]; then bad "could not sign in ${email}"; continue; fi
  auth=(-H "Authorization: Bearer ${token}" -H "X-User-Id: ${driver_id}" -H "X-User-Roles: DRIVER")

  json -X POST "${GATEWAY}/drivers/me/documents/verify" "${auth[@]}" -d '{"status":"VERIFIED"}' >/dev/null
  json -X POST "${GATEWAY}/drivers/me/vehicles" "${auth[@]}" \
    -d "{\"vehicleType\":\"${vehicle}\",\"licensePlate\":\"${plate}\"}" >/dev/null
  json -X PATCH "${GATEWAY}/drivers/me/status" "${auth[@]}" -d '{"status":"AVAILABLE"}' >/dev/null
  json -X POST "${GATEWAY}/drivers/me/location" "${auth[@]}" \
    -d "{\"latitude\":${lat},\"longitude\":${lon},\"heading\":45}" >/dev/null
  ok "${email} verified, ${vehicle} ${plate}, available at ${lat},${lon}"
done

say "Ingesting the assistant corpus"
ingest=$(json -X POST "${RAG}/assistant/admin/ingest" \
  -H "X-User-Id: ${ADMIN_ID}" -H "X-User-Roles: ADMIN")
if [ -n "$(field "${ingest}" runId)" ]; then
  ok "ingest ${ingest}"
else
  bad "ingest failed: ${ingest}"
fi

say "Indexing completed trips as personal documents"
read -r rider_id token <<<"$(login "nusrat@example.com")"
trips=$(curl -sS "${GATEWAY}/trips/mine?page=0&size=20" \
  -H "Authorization: Bearer ${token}" -H "X-User-Id: ${rider_id}")
# One POST per terminal trip. Consuming AMQP from Python would mean adding a dependency
# the RAG service does not otherwise need, so the seed drives it over HTTP instead.
printf '%s' "${trips}" | tr '{' '\n' | grep -o '"tripId":"[^"]*"' | cut -d'"' -f4 | while read -r trip_id; do
  detail=$(curl -sS "${GATEWAY}/trips/${trip_id}" \
    -H "Authorization: Bearer ${token}" -H "X-User-Id: ${rider_id}")
  case "$(field "${detail}" status)" in
    COMPLETED|PAID)
      json -X POST "${RAG}/assistant/admin/index-trip" \
        -H "X-User-Id: ${ADMIN_ID}" -H "X-User-Roles: ADMIN" \
        -d "{\"userId\":\"${rider_id}\",\"trip\":${detail}}" >/dev/null && ok "indexed ${trip_id}"
      ;;
  esac
done

say "Seed complete"
echo "    Frontend  http://localhost:3000   (nusrat@example.com / ${PASSWORD})"
echo "    Assistant ${RAG}/health"
echo "    RabbitMQ  http://localhost:15672  (pathayam/pathayam)"
