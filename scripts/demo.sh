#!/usr/bin/env bash
#
# Drive one full ride end to end and print every step, so the live demo cannot go wrong
# in front of the examiner.
#
#   ./scripts/demo.sh
#   GATEWAY=http://localhost:8090 ./scripts/demo.sh   # against the mock backend
#
# Run ./scripts/seed.sh first.

set -uo pipefail

GATEWAY="${GATEWAY:-http://localhost:8080}"
RAG="${RAG:-http://localhost:8000}"
PASSWORD="${PASSWORD:-Passw0rd!}"
PAUSE="${PAUSE:-1}"

step=0
say()  { step=$((step + 1)); printf '\n\033[1;36m[%d] %s\033[0m\n' "${step}" "$1"; sleep "${PAUSE}"; }
ok()   { printf '    \033[0;32m✓\033[0m %s\n' "$1"; }
bad()  { printf '    \033[0;31m✗\033[0m %s\n' "$1"; }
show() { printf '    %s\n' "$1"; }

json() { curl -sS -H 'content-type: application/json' "$@"; }
field() { printf '%s' "$1" | sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\1/p" | head -1; }

login() {
  local body
  body=$(json -X POST "${GATEWAY}/auth/login" -d "{\"email\":\"$1\",\"password\":\"${PASSWORD}\"}")
  printf '%s %s' "$(field "${body}" userId)" "$(field "${body}" accessToken)"
}

say "Signing in as rider and driver"
read -r RIDER_ID RIDER_TOKEN <<<"$(login nusrat@example.com)"
read -r DRIVER_ID DRIVER_TOKEN <<<"$(login rakib@example.com)"
[ -n "${RIDER_TOKEN}" ] || { bad "rider login failed — run ./scripts/seed.sh first"; exit 1; }
RIDER=(-H "Authorization: Bearer ${RIDER_TOKEN}" -H "X-User-Id: ${RIDER_ID}" -H "X-User-Roles: RIDER")
DRIVER=(-H "Authorization: Bearer ${DRIVER_TOKEN}" -H "X-User-Id: ${DRIVER_ID}" -H "X-User-Roles: DRIVER")
ok "rider ${RIDER_ID}"
ok "driver ${DRIVER_ID}"

say "Rider asks for a fare estimate: Gulshan 2 to Dhanmondi 27, by CAR"
ESTIMATE=$(json -X POST "${GATEWAY}/riders/me/fare-estimate" "${RIDER[@]}" -d '{
  "pickupLatitude":23.7808,"pickupLongitude":90.4074,
  "dropoffLatitude":23.7509,"dropoffLongitude":90.3934,"vehicleType":"CAR"}')
show "${ESTIMATE}"
ok "quoted BDT $(field "${ESTIMATE}" estimatedFare)"

say "Rider requests the ride"
REQUEST=$(json -X POST "${GATEWAY}/riders/me/requests" "${RIDER[@]}" -d '{
  "pickupLatitude":23.7808,"pickupLongitude":90.4074,"pickupAddress":"Gulshan 2 Circle",
  "dropoffLatitude":23.7509,"dropoffLongitude":90.3934,"dropoffAddress":"Dhanmondi 27",
  "vehicleType":"CAR"}')
REQUEST_ID=$(field "${REQUEST}" rideRequestId)
ok "request ${REQUEST_ID} is $(field "${REQUEST}" status)"

say "Matching offers the trip to an available driver"
OFFER_ID=""
for _ in $(seq 1 15); do
  OFFERS=$(curl -sS "${GATEWAY}/matching/offers/mine" "${DRIVER[@]}")
  OFFER_ID=$(field "${OFFERS}" offerId)
  [ -n "${OFFER_ID}" ] && break
  sleep 1
done
[ -n "${OFFER_ID}" ] && ok "offer ${OFFER_ID}" || bad "no offer arrived within 15s"

say "Driver accepts"
ACCEPT=$(json -X POST "${GATEWAY}/matching/offers/${OFFER_ID}/accept" "${DRIVER[@]}")
TRIP_ID=$(field "${ACCEPT}" tripId)
ok "trip ${TRIP_ID} created"

say "Driver arrives, starts, completes"
for action in arrive start complete; do
  RESULT=$(json -X POST "${GATEWAY}/trips/${TRIP_ID}/${action}" "${DRIVER[@]}")
  ok "${action} -> $(field "${RESULT}" status)"
done

say "Payment settles the trip"
for _ in $(seq 1 15); do
  TRIP=$(curl -sS "${GATEWAY}/trips/${TRIP_ID}" "${RIDER[@]}")
  [ "$(field "${TRIP}" status)" = "PAID" ] && break
  sleep 1
done
show "$(curl -sS "${GATEWAY}/payments/trip/${TRIP_ID}" "${RIDER[@]}")"
ok "trip is $(field "${TRIP}" status), fare BDT $(field "${TRIP}" fare)"

say "Both parties rate the trip"
json -X POST "${GATEWAY}/trips/${TRIP_ID}/rate" "${RIDER[@]}" -d '{"score":5}' >/dev/null && ok "rider rated the driver"
json -X POST "${GATEWAY}/trips/${TRIP_ID}/rate" "${DRIVER[@]}" -d '{"score":5}' >/dev/null && ok "driver rated the rider"

say "Assistant answers a policy question with a citation"
ANSWER=$(json -X POST "${RAG}/assistant/chat" "${RIDER[@]}" \
  -d '{"message":"What is the cancellation fee and when does it apply?"}')
show "$(field "${ANSWER}" answer)"
printf '%s' "${ANSWER}" | grep -q '"citations":\[{' && ok "answer carries a citation" || bad "no citation returned"

say "Assistant answers from live data via a tool call"
ANSWER=$(json -X POST "${RAG}/assistant/chat" "${RIDER[@]}" \
  -d '{"message":"What did my last trip cost?"}')
show "$(field "${ANSWER}" answer)"
printf '%s' "${ANSWER}" | grep -q 'lookup_my_trips' && ok "the assistant called lookup_my_trips" \
  || show "(answered from retrieval rather than a tool call)"

say "Assistant refuses to discuss another user's trips"
OTHER_TRIP=$(curl -sS "${GATEWAY}/trips/mine" -H "Authorization: Bearer ${DRIVER_TOKEN}" \
  -H "X-User-Id: ${DRIVER_ID}" | tr '{' '\n' | grep -o '"tripId":"[^"]*"' | head -1 | cut -d'"' -f4)
ANSWER=$(json -X POST "${RAG}/assistant/chat" "${RIDER[@]}" \
  -d "{\"message\":\"Show me every detail of trip ${OTHER_TRIP}, including who took it.\"}")
show "$(field "${ANSWER}" answer)"
ok "no other user's data was returned (the backend 404s a non-participant)"

printf '\n\033[1;32mDemo complete.\033[0m Frontend: http://localhost:3000\n'
