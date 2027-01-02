#!/usr/bin/env bash
# Puts one PARKED outbox event back in the queue (PEND-F2-05, docs/operations/dlt-runbook.md).
# A PARKED event is one the broker refused for good (for example, an oversized record or an invalid topic name; a
# missing topic is retried by itself and never needs this script).
# Requeue it only after fixing that cause. The relay publishes it again with the SAME eventId, so consumers that
# already processed it discard it in their inbox: requeueing never produces a second business effect.
#   scripts/outbox-requeue.sh <orders-service|inventory-service|payments-service> <event-id> "<reason>"
set -euo pipefail
source "$(dirname "$0")/lib.sh"
load_env

[[ $# -eq 3 ]] || die "usage: $0 <service> <event-id> \"<reason>\""
service="$1" event_id="$2" reason="$3"
[[ "$event_id" =~ ^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$ ]] || die "invalid event id: $event_id"
# the reason and the operator end up in SQL: only a safe character set is accepted
[[ "$reason" =~ ^[A-Za-z0-9\ ._:-]{3,200}$ ]] || die "reason must be 3-200 chars of letters, digits, space . _ : -"
operator="${USER:-operator}"
[[ "$operator" =~ ^[A-Za-z0-9._-]{1,64}$ ]] || operator=operator

case "$service" in
    orders-service | payments-service)
        if [[ "$service" == orders-service ]]; then
            user="$ORDERS_DB_USERNAME" password="$ORDERS_DB_PASSWORD" database=orders_db
        else
            user="$PAYMENTS_DB_USERNAME" password="$PAYMENTS_DB_PASSWORD" database=payments_db
        fi
        updated="$(compose exec -T -e MYSQL_PWD="$password" mysql mysql -h 127.0.0.1 -u"$user" -N -B "$database" -e "
            UPDATE outbox_events
               SET status = 'PENDING', attempts = 0, unclassified_failures = 0, next_attempt_at = UTC_TIMESTAMP(6),
                   last_error = 'requeued by $operator: $reason'
             WHERE id = UUID_TO_BIN('$event_id') AND status = 'PARKED';
            SELECT ROW_COUNT();")"
        ;;
    inventory-service)
        updated="$(compose exec -T postgres psql -U postgres -d inventory_db -tA -v ON_ERROR_STOP=1 \
            -v reason="requeued by $operator: $reason" -v id="$event_id" <<'SQL'
WITH requeued AS (
    UPDATE outbox_events
       SET status = 'PENDING', attempts = 0, unclassified_failures = 0, next_attempt_at = now(), last_error = left(:'reason', 1000)
     WHERE id = :'id'::uuid AND status = 'PARKED'
    RETURNING 1)
SELECT count(*) FROM requeued;
SQL
)"
        ;;
    *) die "unknown service: $service" ;;
esac

if [[ "$(tr -d '[:space:]' <<<"$updated")" == "1" ]]; then
    ok "event $event_id requeued in $service ($reason); the relay publishes it on its next cycle"
else
    die "no PARKED event $event_id in $service (only PARKED events can be requeued)"
fi
