#!/bin/sh
#
# Declare the Pathayam topology through the RabbitMQ Management HTTP API.
#
# Why this script and not Spring AMQP beans: declaring from the consumer means the
# topology only exists once that consumer has started at least once, so a producer that
# boots first publishes into a void and a queue nobody has started yet silently drops
# every message. Declaring it up front makes the topology a deployment artifact that
# exists before any service connects. The trade-off is that this file and the services'
# bean definitions must agree — the services declare passively (they assume the topology
# exists) and this script is the single writer.
#
# Everything is durable and auto-delete=false so the topology survives a broker restart.
#
# POSIX sh, not bash: this also runs as the entrypoint of the curl container in
# docker-compose, and that image ships busybox ash — bash arrays and here-strings are a
# syntax error there.
#
#   ./setup-exchanges-queues.sh [host] [port] [user] [pass]

set -eu

HOST="${1:-localhost}"
PORT="${2:-15672}"
USER="${3:-pathayam}"
PASS="${4:-pathayam}"
VHOST="%2F" # url-encoded "/"
API="http://${HOST}:${PORT}/api"

call() {
  curl -fsS -u "${USER}:${PASS}" -H 'content-type: application/json' "$@"
}

wait_for_broker() {
  i=0
  while [ "${i}" -lt 60 ]; do
    if call "${API}/overview" >/dev/null 2>&1; then return 0; fi
    i=$((i + 1))
    sleep 2
  done
  echo "RabbitMQ management API never came up at ${API}" >&2
  exit 1
}

declare_exchange() {
  call -X PUT "${API}/exchanges/${VHOST}/$1" \
    -d '{"type":"topic","durable":true,"auto_delete":false}'
  echo "exchange $1"
}

# Each queue gets a dead-letter exchange, so a message the consumer keeps rejecting ends
# up somewhere inspectable instead of looping forever or vanishing.
declare_queue() {
  call -X PUT "${API}/queues/${VHOST}/$1" -d "{
    \"durable\": true,
    \"auto_delete\": false,
    \"arguments\": {
      \"x-dead-letter-exchange\": \"pathayam.events.dlx\",
      \"x-dead-letter-routing-key\": \"$1\"
    }
  }"
  echo "queue $1"
}

declare_dead_letter_queue() {
  call -X PUT "${API}/queues/${VHOST}/$1" -d '{"durable":true,"auto_delete":false}'
  echo "queue $1"
}

bind() { # bind <exchange> <queue> <routing key>
  call -X POST "${API}/bindings/${VHOST}/e/$1/q/$2" -d "{\"routing_key\":\"$3\"}"
  echo "  $1 --$3--> $2"
}

wait_for_broker

declare_exchange "pathayam.events"
declare_exchange "pathayam.events.dlx"

# consumer queue | routing keys it wants, space separated
while IFS='|' read -r queue keys; do
  [ -n "${queue}" ] || continue
  declare_queue "${queue}"
  declare_dead_letter_queue "${queue}.dlq"
  bind "pathayam.events.dlx" "${queue}.dlq" "${queue}"
  for key in ${keys}; do
    bind "pathayam.events" "${queue}" "${key}"
  done
done <<'TOPOLOGY'
matching.ride-requested|ride.requested
matching.ride-cancelled|ride.cancelled
trip.offer-accepted|matching.offer.accepted
payment.trip-completed|trip.completed
notification.events|ride.* trip.* payment.* driver.*
driver.projection|driver.registered driver.verified driver.status.changed
rider.trip-events|trip.*
rag.trip-indexing|trip.completed trip.paid
TOPOLOGY

echo
echo "Topology ready. Management console: http://${HOST}:${PORT} (${USER}/${PASS})"
