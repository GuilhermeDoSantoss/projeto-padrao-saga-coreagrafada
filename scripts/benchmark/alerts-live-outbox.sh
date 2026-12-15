#!/usr/bin/env bash
set -u
PROM=http://localhost:9090
log() { echo "$(date -u +%H:%M:%S) $*"; }
alerts() { curl -s "$PROM/api/v1/alerts" | jq -r '[.data.alerts[] | select(.labels.severity != "info") | "\(.labels.alertname)[\(.labels.service // .labels.job // "-")]=\(.state)"] | sort | join(" ")'; }
age() { curl -s -G "$PROM/api/v1/query" --data-urlencode 'query=max by (service) (saga_outbox_oldest_pending_age_seconds)' | jq -r '[.data.result[] | "\(.metric.service)=\(.value[1])"] | join(" ")'; }
product=$(curl -s -X POST http://localhost:8082/api/v1/products -H 'Content-Type: application/json' -H "Idempotency-Key: $(cat /proc/sys/kernel/random/uuid)" -d '{"name":"alert live","unitPriceCents":1000,"initialQuantity":1000}' | jq -r .productId)
log "product $product; before: $(alerts)"
docker pause saga-commerce-kafka-1 >/dev/null; log "kafka paused"
end=$(( $(date +%s) + 270 )); i=0
while [ "$(date +%s)" -lt "$end" ]; do
  i=$((i+1)); curl -s -o /dev/null -w '' -X POST http://localhost:8081/api/v1/orders -H 'Content-Type: application/json' -H "Idempotency-Key: alert-live-$i-$RANDOM" -d "{\"customerId\":\"demo-customer-alert\",\"productId\":\"$product\",\"quantity\":1,\"paymentType\":\"PIX\"}"
  if [ $((i % 3)) -eq 0 ]; then log "age: $(age) | alerts: $(alerts)"; fi
  sleep 5
done
docker unpause saga-commerce-kafka-1 >/dev/null; log "kafka unpaused ($i orders posted during the pause)"
for _ in $(seq 1 16); do sleep 15; log "age: $(age) | alerts: $(alerts)"; done
