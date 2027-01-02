#!/usr/bin/env bash
# Observability smoke test (ADR-010) against the running stack:
#   scripts/infra-up.sh core observability
#   SPRING_PROFILES_ACTIVE=demo,observability scripts/start-services.sh
#   scripts/observability-smoke.sh
#
# It runs the three saga flows (confirmed, insufficient stock, payment denied with compensation) and then checks,
# with real data only:
#   - the telemetry components answer (Collector, Jaeger, Loki, Prometheus, Grafana);
#   - Jaeger: each order's trace holds spans of the services it crossed, with the expected steps;
#   - Loki: log records of the three services carry the same trace id (Collector -> Loki over OTLP);
#   - Prometheus: the three services are scraped, saga metrics have samples, p95 is computable, every rule of
#     alerts.yml is loaded and evaluates without error;
#   - Grafana: the three data sources are healthy, a trace opens and can be searched, and the four dashboards are
#     provisioned.
# Requires curl and jq. Exit code is non-zero if any check fails.
set -uo pipefail
source "$(dirname "$0")/lib.sh"
load_env

GRAFANA="http://127.0.0.1:${GRAFANA_HOST_PORT:-3000}"
JAEGER="http://127.0.0.1:${JAEGER_UI_HOST_PORT:-16686}"
LOKI="http://127.0.0.1:${LOKI_HOST_PORT:-3100}"
PROMETHEUS="http://127.0.0.1:${PROMETHEUS_HOST_PORT:-9090}"
COLLECTOR_HEALTH="http://127.0.0.1:${OTEL_HEALTH_HOST_PORT:-13133}"
ORDERS="http://localhost:$(service_port orders-service)"
INVENTORY="http://localhost:$(service_port inventory-service)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

failures=0
check() {
    local description="$1"
    shift
    if "$@" >/dev/null 2>&1; then
        ok "$description"
    else
        fail "$description"
        failures=$((failures + 1))
    fi
}

# Retries a check for up to $1 seconds (telemetry is exported in batches and scraped every 15 s).
eventually() {
    local seconds="$1"
    shift
    local deadline=$((SECONDS + seconds))
    until "$@"; do
        ((SECONDS >= deadline)) && return 1
        sleep 2
    done
}

grafana() { curl -fsS -u "admin:${GRAFANA_ADMIN_PASSWORD}" "$GRAFANA$1"; }

# ---- the telemetry stack is up --------------------------------------------------------------------------------
check "OpenTelemetry Collector healthy" curl -fsS "$COLLECTOR_HEALTH/"
check "Jaeger query UI answers" curl -fsS "$JAEGER/"
check "Loki ready" eventually 60 curl -fsS "$LOKI/ready"
check "Prometheus ready" curl -fsS "$PROMETHEUS/-/ready"
check "Grafana healthy" curl -fsS "$GRAFANA/api/health"

# ---- three sagas -----------------------------------------------------------------------------------------------
create_product() { # price quantity
    curl -fsS -X POST "$INVENTORY/api/v1/products" -H 'Content-Type: application/json' \
        -d "{\"name\":\"Observability smoke $RANDOM\",\"unitPriceCents\":$1,\"initialQuantity\":$2}" | jq -r .productId
}
place_order() { # customer product quantity type
    curl -fsS -X POST "$ORDERS/api/v1/orders" -H 'Content-Type: application/json' \
        -H "Idempotency-Key: obs-smoke-$(date +%s)-$RANDOM$RANDOM" \
        -d "{\"customerId\":\"$1\",\"productId\":\"$2\",\"quantity\":$3,\"paymentType\":\"$4\"}" | jq -r .orderId
}
order_status() { curl -fsS "$ORDERS/api/v1/orders/$1" | jq -r .status; }
order_is() { [[ "$(order_status "$1")" == "$2" ]]; }

info "placing three orders (confirmed, insufficient stock, payment denied)"
plenty="$(create_product 12490 10)"
scarce="$(create_product 5000 1)"
expensive="$(create_product 60000 5)" # CREDIT_CARD above R$ 1.000,00 is declined by the simulator
confirmed="$(place_order demo-customer-701 "$plenty" 1 PIX)"
rejected="$(place_order demo-customer-702 "$scarce" 2 PIX)"
denied="$(place_order demo-customer-703 "$expensive" 2 CREDIT_CARD)"
check "flow A: order $confirmed CONFIRMED" eventually 60 order_is "$confirmed" CONFIRMED
check "flow B: order $rejected CANCELLED (insufficient stock)" eventually 60 order_is "$rejected" CANCELLED
check "flow C: order $denied CANCELLED (payment denied, stock released)" eventually 60 order_is "$denied" CANCELLED

# ---- Jaeger: one trace per saga, across the services -----------------------------------------------------------
# The trace id is read where the saga keeps it, the traceparent stored with orders.created in orders_db, and the
# trace is fetched from Jaeger's API v3 (OTLP JSON; Jaeger v2 no longer serves the v1 /api/traces endpoint).
trace_id_of() { # order -> trace id
    compose exec -T -e MYSQL_PWD="$ORDERS_DB_PASSWORD" mysql \
        mysql -h 127.0.0.1 -u"$ORDERS_DB_USERNAME" -N -B orders_db -e \
        "SELECT traceparent FROM outbox_events WHERE message_key = '$1' AND event_type = 'orders.created'" |
        cut -d- -f2
}
trace_of() { # order -> writes the trace's spans as {service,name,spanId,parent} to $OUT/<order>.json
    local id
    id="$(trace_id_of "$1")"
    [[ ${#id} -eq 32 ]] || return 1
    curl -fsS "$JAEGER/api/v3/traces/$id" | jq '[.result.resourceSpans[]
        | (.resource.attributes[] | select(.key == "service.name") | .value.stringValue) as $service
        | .scopeSpans[].spans[]
        | {service: $service, name, spanId, parent: (.parentSpanId // "")}]' >"$OUT/$1.json" && echo "$id" >"$OUT/$1.id"
}
trace_has() { # order operation...
    local order="$1"
    shift
    trace_of "$order" || return 1
    for operation in "$@"; do
        jq -e --arg op "$operation" 'any(.[]; .name == $op)' "$OUT/$order.json" >/dev/null || return 1
    done
}
trace_services() { jq -r '[.[].service] | unique | join(",")' "$OUT/$1.json"; }
# Every parent is in the trace and there is exactly one root (the POST): no hop lost the context. Each service exports
# its spans in its own batches, so a parent may reach Jaeger after its child: the trace is read again until it is whole
# (a context that was really lost never connects).
trace_connected() {
    trace_of "$1" || return 1
    jq -e '([.[].spanId]) as $ids | ([.[] | select(.parent == "")] | length == 1)
        and all(.[]; .parent == "" or (.parent as $p | $ids | index($p)))' "$OUT/$1.json" >/dev/null
}

check "Jaeger: flow A trace has the steps of the three services" \
    eventually 60 trace_has "$confirmed" order.create "outbox publish" stock.reserve payment.request \
    "payment attempt" "payment provider authorize" order.confirm stock.confirm
check "Jaeger: flow A trace spans orders, inventory and payments" \
    test "$(trace_services "$confirmed")" == "inventory-service,orders-service,payments-service"
check "Jaeger: flow A trace is one connected tree" eventually 30 trace_connected "$confirmed"
check "Jaeger: flow B trace has the rejection" \
    eventually 60 trace_has "$rejected" order.create stock.reserve order.cancel-on-rejection
check "Jaeger: flow C trace has the compensation" \
    eventually 60 trace_has "$denied" "payment attempt" stock.release order.begin-cancellation \
    order.complete-cancellation
check "Jaeger: flow C trace is one connected tree" eventually 30 trace_connected "$denied"
trace_a="$(cat "$OUT/$confirmed.id" 2>/dev/null)"
info "flow A trace id: ${trace_a:-<none>} (open $JAEGER/trace/${trace_a:-})"

# ---- Loki: logs of the three services carry that trace id ------------------------------------------------------
loki_lines() { # service traceId -> number of log lines
    curl -fsS -G "$LOKI/loki/api/v1/query_range" \
        --data-urlencode "query={service_name=\"$1\"} | trace_id=\"$2\"" \
        --data-urlencode "since=30m" --data-urlencode "limit=100" |
        jq '[.data.result[].values[]] | length'
}
loki_has() { [[ "$(loki_lines "$1" "$2")" -gt 0 ]]; }
for service in "${SERVICES[@]}"; do
    check "Loki: $service logs carry the flow A trace id" eventually 60 loki_has "$service" "$trace_a"
done
loki_order_attribute() {
    curl -fsS -G "$LOKI/loki/api/v1/query_range" \
        --data-urlencode "query={service_name=\"inventory-service\"} | orderId=\"$confirmed\"" \
        --data-urlencode "since=30m" | jq -e '[.data.result[].values[]] | length > 0'
}
check "Loki: consumer logs are searchable by orderId (MDC attribute)" eventually 30 loki_order_attribute

# ---- Prometheus: real samples, p95 computable, rules loaded ----------------------------------------------------
promql() { curl -fsS -G "$PROMETHEUS/api/v1/query" --data-urlencode "query=$1"; }
prom_positive() { promql "$1" | jq -e '[.data.result[].value[1] | tonumber] | add > 0' >/dev/null; }
prom_number() { promql "$1" | jq -e '.data.result | length > 0 and (.[0].value[1] != "NaN")' >/dev/null; }
# a function, so that eventually re-runs the query (a $(...) argument would be evaluated only once)
services_up() { [[ "$(promql 'sum(up{job="saga-services"})' | jq -r '.data.result[0].value[1]')" == "3" ]]; }
check "Prometheus: the three services are scraped (up == 1)" eventually 60 services_up
check "Prometheus: sagas confirmed recorded" eventually 60 prom_positive 'sum(saga_duration_seconds_count{outcome="CONFIRMED"})'
check "Prometheus: compensation recorded (stock.release RELEASED)" \
    eventually 60 prom_positive 'sum(saga_step_seconds_count{step="stock.release",outcome="RELEASED"})'
# Cumulative buckets (since the services started): right after a restart every sample of the window may be taken
# after the sagas ended, and a rate() over them is zero (NaN quantile). The dashboards use rate() over time windows.
check "Prometheus: p95 of the saga duration is computable" \
    eventually 60 prom_number 'histogram_quantile(0.95, sum by (le) (saga_duration_seconds_bucket))'
check "Prometheus: provider calls timed" eventually 60 prom_positive 'sum(payment_provider_seconds_count)'
check "Prometheus: consumer lag gauges present" eventually 60 prom_number 'max(saga_consumer_lag)'
check "Prometheus: outbox gauges present" eventually 60 prom_number 'sum(saga_outbox_events)'
# Every alert and recording rule declared in alerts.yml is loaded, and none fails to evaluate (health "err" means a
# broken query against the live metrics; promtool only checks the syntax and the unit tests in alerts-test.yml).
declared_rules="$(grep -cE '^[[:space:]]+- (alert|record):' "$REPO_ROOT/infrastructure/docker/observability/prometheus/alerts.yml")"
rules_loaded() {
    [[ "$(curl -fsS "$PROMETHEUS/api/v1/rules" | jq '[.data.groups[].rules[]] | length')" == "$declared_rules" ]]
}
rules_healthy() {
    [[ "$(curl -fsS "$PROMETHEUS/api/v1/rules" | jq '[.data.groups[].rules[] | select(.health == "err")] | length')" == "0" ]]
}
check "Prometheus: the $declared_rules alert and recording rules of alerts.yml are loaded" rules_loaded
check "Prometheus: no rule fails to evaluate" eventually 60 rules_healthy

# ---- Grafana: data sources and dashboards -----------------------------------------------------------------------
for uid in prometheus loki jaeger; do
    check "Grafana: data source $uid healthy" eventually 30 grafana "/api/datasources/uid/$uid/health"
done
# The health of the data source is not enough: the Jaeger plugin of Grafana 13.4 searches traces only through the v1
# query API, which Jaeger removed in 2.21, and its health can be green while every search fails (PEND-F6-06).
grafana_jaeger() { # query fields -> succeeds when Grafana returns rows
    curl -fsS -u "admin:${GRAFANA_ADMIN_PASSWORD}" -H 'Content-Type: application/json' -X POST "$GRAFANA/api/ds/query" \
        -d "{\"from\":\"now-1h\",\"to\":\"now\",
             \"queries\":[{\"refId\":\"A\",\"datasource\":{\"type\":\"jaeger\",\"uid\":\"jaeger\"},$1}]}" |
        jq -e '.results.A.frames[0].data.values[0] | length > 0' >/dev/null
}
check "Grafana: the flow A trace opens through the Jaeger data source" grafana_jaeger "\"query\":\"$trace_a\""
check "Grafana: traces can be searched through the Jaeger data source" \
    eventually 20 grafana_jaeger '"queryType":"search","service":"orders-service","limit":20'
check "Grafana: four Saga Commerce dashboards provisioned" \
    test "$(grafana '/api/search?tag=saga-commerce' | jq 'length')" == "4"

# Grafana itself must answer a panel query (a Grafana that keeps restarting, e.g. OOM-killed, shows empty panels even
# though Prometheus has the data), and no telemetry container may have restarted.
grafana_panel_query() {
    curl -fsS -u "admin:${GRAFANA_ADMIN_PASSWORD}" -H 'Content-Type: application/json' -X POST "$GRAFANA/api/ds/query" \
        -d '{"from":"now-1h","to":"now","queries":[{"refId":"A","datasource":{"type":"prometheus","uid":"prometheus"},
             "expr":"sum(increase(saga_duration_seconds_count[1h]))","instant":true}]}' |
        jq -e '.results.A.frames | length > 0' >/dev/null
}
check "Grafana: a dashboard query returns Prometheus data through Grafana" grafana_panel_query
no_restarts() {
    local service restarts
    for service in otel-collector jaeger loki prometheus grafana; do
        restarts="$(docker inspect --format '{{.RestartCount}}' "$(compose ps -q "$service")")"
        [[ "$restarts" == "0" ]] || return 1
    done
}
check "telemetry containers never restarted (no OOM kill)" no_restarts

# Every Prometheus query of the four dashboards must be valid PromQL; panels that have no sample yet are listed (some
# only fill after a failure scenario, e.g. DLT replays), never hidden.
dashboard_queries() {
    jq -r '.panels[] | select(.datasource.uid == "prometheus") | .title as $t | .targets[] | [$t, .expr] | @tsv' \
        "$REPO_ROOT"/infrastructure/docker/observability/grafana/dashboards/*.json
}
panels_with_data=0
panels_empty=()
panels_invalid=0
while IFS=$'\t' read -r title expr; do
    query="${expr//\$service/.*}"
    query="${query//\$__rate_interval/1m}"
    query="${query//\$__range/30m}"
    answer="$(promql "$query")" || answer='{"status":"error"}'
    if [[ "$(jq -r .status <<<"$answer")" != "success" ]]; then
        fail "dashboard query is not valid PromQL ($title): $expr"
        panels_invalid=$((panels_invalid + 1))
    elif [[ "$(jq '.data.result | length' <<<"$answer")" -gt 0 ]]; then
        panels_with_data=$((panels_with_data + 1))
    else
        panels_empty+=("$title")
    fi
done < <(dashboard_queries)
check "Grafana dashboards: every Prometheus query is valid PromQL" test "$panels_invalid" -eq 0
info "dashboard queries with data: $panels_with_data; without data yet: ${#panels_empty[@]}"
for title in ${panels_empty[@]+"${panels_empty[@]}"}; do
    info "  no data yet: $title"
done

if [[ $failures -gt 0 ]]; then
    die "$failures observability check(s) failed"
fi
ok "all observability checks passed (orders: A=$confirmed B=$rejected C=$denied, trace A=$trace_a)"
