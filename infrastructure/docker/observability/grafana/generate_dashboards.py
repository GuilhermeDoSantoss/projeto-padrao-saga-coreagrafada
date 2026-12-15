#!/usr/bin/env python3
"""Generates the four Grafana dashboards of the Saga Commerce (ADR-010) as provisioned JSON.

Dashboards are code: edit this file and run it (python3 generate_dashboards.py), never edit the JSON in the UI
(provisioned dashboards are read-only). Every query uses metrics the services really export; names are documented
in docs/operations/observability.md.
"""
import json
import pathlib

PROM = {"type": "prometheus", "uid": "prometheus"}
LOKI = {"type": "loki", "uid": "loki"}
SERVICES = 'service=~"$service"'


class Board:
    def __init__(self, uid, title, description):
        self.uid, self.title, self.description = uid, title, description
        self.panels, self.y, self.next_id = [], 0, 1

    def row(self, title):
        self.panels.append({"type": "row", "title": title, "id": self._id(), "collapsed": False,
                            "gridPos": {"h": 1, "w": 24, "x": 0, "y": self.y}})
        self.y += 1
        self.x = 0

    def _id(self):
        self.next_id += 1
        return self.next_id - 1

    def _place(self, w, h):
        if getattr(self, "x", 0) + w > 24:
            self.x = 0
            self.y += self.row_h
        pos = {"h": h, "w": w, "x": getattr(self, "x", 0), "y": self.y}
        self.x = pos["x"] + w
        self.row_h = h
        if self.x >= 24:
            self.x = 0
            self.y += h
        return pos

    def stat(self, title, expr, w=4, h=4, unit="short", description="", thresholds=None, decimals=0):
        steps = thresholds or [{"color": "green", "value": None}]
        self.panels.append({
            "type": "stat", "title": title, "id": self._id(), "datasource": PROM, "description": description,
            "gridPos": self._place(w, h),
            "targets": [{"refId": "A", "expr": expr, "datasource": PROM, "instant": True}],
            "fieldConfig": {"defaults": {"unit": unit, "decimals": decimals,
                                         "thresholds": {"mode": "absolute", "steps": steps}}, "overrides": []},
            "options": {"reduceOptions": {"calcs": ["lastNotNull"], "fields": "", "values": False},
                        "colorMode": "value", "graphMode": "none", "textMode": "auto"},
        })

    def series(self, title, targets, w=12, h=8, unit="short", description="", stack=False):
        self.panels.append({
            "type": "timeseries", "title": title, "id": self._id(), "datasource": PROM, "description": description,
            "gridPos": self._place(w, h),
            "targets": [{"refId": chr(65 + i), "expr": e, "legendFormat": l, "datasource": PROM}
                        for i, (e, l) in enumerate(targets)],
            "fieldConfig": {"defaults": {"unit": unit, "custom": {
                "drawStyle": "line", "lineWidth": 2, "fillOpacity": 10, "showPoints": "auto",
                "stacking": {"mode": "normal" if stack else "none", "group": "A"}}}, "overrides": []},
            "options": {"legend": {"displayMode": "table", "placement": "bottom", "calcs": ["lastNotNull", "max"]},
                        "tooltip": {"mode": "multi", "sort": "desc"}},
        })

    def logs(self, title, expr, w=24, h=10, description=""):
        self.panels.append({
            "type": "logs", "title": title, "id": self._id(), "datasource": LOKI, "description": description,
            "gridPos": self._place(w, h),
            "targets": [{"refId": "A", "expr": expr, "datasource": LOKI, "queryType": "range"}],
            "options": {"showTime": True, "wrapLogMessage": True, "enableLogDetails": True,
                        "sortOrder": "Descending", "dedupStrategy": "none"},
        })

    def json(self):
        return {
            "uid": self.uid, "title": self.title, "description": self.description, "tags": ["saga-commerce"],
            "timezone": "browser", "schemaVersion": 41, "version": 1, "editable": False, "refresh": "10s",
            "time": {"from": "now-30m", "to": "now"},
            "templating": {"list": [{
                "name": "service", "label": "Service", "type": "query", "datasource": PROM,
                "query": {"query": 'label_values(up{job="saga-services"}, service)', "refId": "service"},
                "definition": 'label_values(up{job="saga-services"}, service)',
                "multi": True, "includeAll": True, "allValue": ".*", "refresh": 2,
                "current": {"selected": True, "text": ["All"], "value": ["$__all"]}}]},
            "annotations": {"list": []},
            "links": [{"title": "Saga Commerce", "type": "dashboards", "tags": ["saga-commerce"], "asDropdown": True}],
            "panels": self.panels,
        }


def quantiles(metric, by, label):
    return [(f"histogram_quantile(0.5, sum by ({by}, le) (rate({metric}[$__rate_interval])))", f"p50 {label}"),
            (f"histogram_quantile(0.95, sum by ({by}, le) (rate({metric}[$__rate_interval])))", f"p95 {label}")]


RED = [{"color": "green", "value": None}, {"color": "red", "value": 1}]
AMBER = [{"color": "green", "value": None}, {"color": "orange", "value": 1}]


def saga_overview():
    b = Board("saga-overview", "Saga Commerce — Saga Overview",
              "Business view of the choreographed saga: orders placed, how sagas end, how long they take, "
              "compensations and anomalies. Counts are increases over the selected time range.")
    b.row("Outcomes in the selected range")
    b.stat("Orders placed", 'sum(increase(saga_step_seconds_count{step="order.create",outcome="CREATED"}[$__range]))',
           description="POST /api/v1/orders that created a new order (idempotent replays excluded).")
    b.stat("Confirmed", 'sum(increase(saga_duration_seconds_count{outcome="CONFIRMED"}[$__range]))',
           description="Sagas that reached CONFIRMED (payment authorized).")
    b.stat("Cancelled: no stock",
           'sum(increase(saga_duration_seconds_count{outcome=~"CANCELLED_INSUFFICIENT_STOCK|CANCELLED_PRODUCT_UNAVAILABLE"}[$__range]))',
           description="Reservation rejected: the order is cancelled without any compensation.")
    b.stat("Cancelled: payment denied",
           'sum(increase(saga_duration_seconds_count{outcome="CANCELLED_PAYMENT_DENIED"}[$__range]))',
           description="Payment denied, stock released (compensation) and order cancelled.")
    b.stat("Compensations (stock released)",
           'sum(increase(saga_step_seconds_count{step="stock.release",outcome="RELEASED"}[$__range]))',
           description="Reservations released by Inventory after payments.denied.")
    b.stat("Anomalies", 'sum(increase(saga_anomalies_total[$__range])) or vector(0)', thresholds=AMBER,
           description="Events that contradicted the current state and were ignored (state unchanged).")
    b.row("Saga duration (from persisted order to terminal state)")
    b.series("Saga duration p50 / p95 by outcome", quantiles("saga_duration_seconds_bucket", "outcome", "{{outcome}}"),
             unit="s", description="histogram_quantile over the saga.duration histogram; durable timestamps.")
    b.series("Sagas ending per minute",
             [('sum by (outcome) (rate(saga_duration_seconds_count[$__rate_interval])) * 60', "{{outcome}}")],
             unit="short", stack=True)
    b.row("Local steps")
    b.series("Step p95 latency", [(
        f'histogram_quantile(0.95, sum by (step, le) (rate(saga_step_seconds_bucket{{{SERVICES}}}[$__rate_interval])))',
        "{{step}}")], unit="s")
    b.series("Steps per minute by outcome", [(
        f'sum by (step, outcome) (rate(saga_step_seconds_count{{{SERVICES}}}[$__rate_interval])) * 60',
        "{{step}} {{outcome}}")])
    b.row("Waiting and stuck")
    b.stat("Stalled PENDING", 'sum(saga_orders_stalled{status="PENDING"})', thresholds=AMBER, w=6)
    b.stat("Stalled CANCELLATION_PENDING", 'sum(saga_orders_stalled{status="CANCELLATION_PENDING"})',
           thresholds=AMBER, w=6, description="Payment denied but the stock release was not confirmed yet.")
    b.stat("Payments UNKNOWN", "sum(saga_payments_unknown)", thresholds=AMBER, w=6,
           description="Not a refusal: reconciled with the provider, never decided by time (ADR-009).")
    b.stat("Records in DLTs", "sum(saga_dlt_records)", thresholds=RED, w=6,
           description="Manual, audited replay required (ADR-017).")
    b.logs("Saga errors and anomalies (Loki)",
           '{service_name=~"orders-service|inventory-service|payments-service"} | severity_text=~"ERROR|WARN"',
           description="Click a line, then 'Open trace in Jaeger'.")
    return b


def messaging():
    b = Board("kafka-messaging", "Saga Commerce — Kafka & Messaging",
              "Outbox, Kafka producers and consumers, inbox duplicates, consumer lag, dead-letter topics and replays.")
    b.row("Transactional outbox")
    b.series("Outbox rows by status (current)", [(f"sum by (service, status) (saga_outbox_events{{{SERVICES}}})",
                                                   "{{service}} {{status}}")],
             description="Current rows, not a historical volume: PENDING/IN_FLIGHT wait for Kafka, PARKED needs a person.")
    b.series("Oldest unpublished event age", [(f"max by (service) (saga_outbox_oldest_pending_age_seconds{{{SERVICES}}})",
                                               "{{service}}")], unit="s")
    b.series("Publications per minute by outcome", [(
        f"sum by (service, outcome) (rate(saga_outbox_publications_total{{{SERVICES}}}[$__rate_interval])) * 60",
        "{{service}} {{outcome}}")])
    b.series("Fact to broker ack (p50 / p95)",
             quantiles(f"saga_outbox_publish_delay_seconds_bucket{{{SERVICES}}}", "service", "{{service}}"), unit="s",
             description="Row created_at to Kafka acknowledgement: commit + relay poll + send.")
    b.row("Kafka")
    b.series("Consumer lag by subscription (broker committed offsets)", [(
        f"max by (consumer_group) (saga_consumer_lag{{{SERVICES}}})", "{{consumer_group}}")],
        description="End offset minus committed offset per group; keeps growing while a consumer is down.")
    b.series("Listener processing p95", [(
        f"histogram_quantile(0.95, sum by (spring_kafka_listener_id, le) (rate(spring_kafka_listener_seconds_bucket{{{SERVICES}}}[$__rate_interval])))",
        "{{spring_kafka_listener_id}}")], unit="s")
    b.series("Records consumed per minute (by result)", [(
        f"sum by (spring_kafka_listener_id, error) (rate(spring_kafka_listener_seconds_count{{{SERVICES}}}[$__rate_interval])) * 60",
        "{{spring_kafka_listener_id}} error={{error}}")])
    b.series("Records produced per minute (by result)", [(
        f"sum by (service, error) (rate(spring_kafka_template_seconds_count{{{SERVICES}}}[$__rate_interval])) * 60",
        "{{service}} error={{error}}")])
    b.series("Inbox duplicates per minute", [(
        f"sum by (consumer) (rate(inbox_duplicates_total{{{SERVICES}}}[$__rate_interval])) * 60", "{{consumer}}")],
        description="At-least-once redeliveries absorbed by the inbox (no second effect).")
    b.series("Rebalances", [(f"sum by (service, event) (increase(saga_kafka_rebalances_total{{{SERVICES}}}[$__rate_interval]))",
                             "{{service}} {{event}}")])
    b.row("Dead-letter topics and replay (ADR-017)")
    b.series("Records retained per DLT (current)", [(f"max by (topic) (saga_dlt_records{{{SERVICES}}})", "{{topic}}")])
    b.series("Dead-lettered in range by category", [(
        f"sum by (topic, category) (increase(saga_dlt_published_total{{{SERVICES}}}[$__range]))",
        "{{topic}} {{category}}")])
    b.series("Replayed records received", [(
        f"sum by (topic) (increase(saga_replays_received_total{{{SERVICES}}}[$__rate_interval]))", "{{topic}}")])
    b.logs("Dead-letter and replay logs (Loki)",
           '{service_name=~"orders-service|inventory-service|payments-service"} |~ "dead-lettered|replay"')
    return b


def payments_reliability():
    b = Board("payments-reliability", "Saga Commerce — Payments & Reliability",
              "Payment attempts, the simulated provider, UNKNOWN handling and the local reconciliation of the services.")
    b.row("Payments")
    b.stat("UNKNOWN", "sum(saga_payments_unknown)", thresholds=AMBER)
    b.stat("Manual review", "sum(saga_payments_manual_review)", thresholds=RED)
    b.stat("Overdue", "sum(saga_payments_overdue)", thresholds=AMBER)
    b.stat("Expired leases", "sum(saga_payments_expired_leases)", thresholds=AMBER)
    b.stat("Provider mismatches", "sum(saga_payments_provider_mismatches)", thresholds=RED)
    b.stat("Authorized in range", 'sum(increase(saga_payments_attempts_total{outcome="AUTHORIZED"}[$__range]))')
    b.series("Attempts per minute by outcome",
             [("sum by (outcome) (rate(saga_payments_attempts_total[$__rate_interval])) * 60", "{{outcome}}")],
             stack=True)
    b.series("Provider latency p50 / p95 by operation",
             quantiles("payment_provider_seconds_bucket", "operation", "{{operation}}"), unit="s")
    b.series("Provider answers per minute", [(
        "sum by (operation, outcome) (rate(payment_provider_seconds_count[$__rate_interval])) * 60",
        "{{operation}} {{outcome}}")], description="UNCERTAIN = timeout/unavailable: becomes UNKNOWN, never a denial.")
    b.series("Payment request step p95", [(
        'histogram_quantile(0.95, sum by (le) (rate(saga_step_seconds_bucket{step="payment.request"}[$__rate_interval])))',
        "payment.request")], unit="s")
    b.row("Reconciliation and invariants")
    b.series("Reconciliation runs per hour", [(
        f"sum by (task, outcome) (rate(saga_reconciliation_seconds_count{{{SERVICES}}}[$__rate_interval])) * 3600",
        "{{task}} {{outcome}}")])
    b.series("Reconciliation duration p95", [(
        "histogram_quantile(0.95, sum by (task, le) (rate(saga_reconciliation_seconds_bucket[$__rate_interval])))",
        "{{task}}")], unit="s")
    b.stat("Aged reservations", "sum(saga_inventory_reservations_aged)", thresholds=AMBER, w=6,
           description="RESERVED beyond the configured age; never released by age (D14).")
    b.stat("Stock invariant violations", "sum(saga_inventory_invariant_violations)", thresholds=RED, w=6)
    b.stat("Stalled orders", "sum(saga_orders_stalled)", thresholds=AMBER, w=6)
    b.stat("Anomalies (range)", "sum(increase(saga_anomalies_total[$__range])) or vector(0)", thresholds=AMBER, w=6)
    b.logs("Payments: UNKNOWN, manual review and reconciliation (Loki)",
           '{service_name="payments-service"} |~ "UNKNOWN|manual review|mismatch|Reconciliation|attempt"')
    return b


def infrastructure():
    b = Board("infrastructure-services", "Saga Commerce — Infrastructure & Services",
              "Availability, HTTP, JVM, database pools and the telemetry pipeline itself.")
    b.row("Availability")
    b.series("Services up", [('up{job="saga-services", ' + SERVICES + '}', "{{service}}")])
    b.series("Telemetry pipeline up", [('up{job=~"otel-collector|loki|jaeger|prometheus"}', "{{job}}")],
             description="A down Collector/Loki/Jaeger only loses telemetry; business processing continues.")
    b.row("HTTP API")
    b.series("Requests per second by status", [(
        f"sum by (service, status) (rate(http_server_requests_seconds_count{{{SERVICES}}}[$__rate_interval]))",
        "{{service}} {{status}}")])
    b.series("Latency p50 / p95", quantiles(f"http_server_requests_seconds_bucket{{{SERVICES}}}", "service",
                                            "{{service}}"), unit="s")
    b.row("JVM and database")
    b.series("Heap used", [(f'sum by (service) (jvm_memory_used_bytes{{area="heap", {SERVICES}}})', "{{service}}")],
             unit="bytes")
    b.series("Process CPU", [(f"max by (service) (process_cpu_usage{{{SERVICES}}})", "{{service}}")],
             unit="percentunit")
    b.series("GC pause time per second", [(
        f"sum by (service) (rate(jvm_gc_pause_seconds_sum{{{SERVICES}}}[$__rate_interval]))", "{{service}}")], unit="s")
    b.series("Live threads", [(f"max by (service) (jvm_threads_live_threads{{{SERVICES}}})", "{{service}}")])
    b.series("DB pool: active / pending connections", [
        (f"max by (service) (hikaricp_connections_active{{{SERVICES}}})", "active {{service}}"),
        (f"max by (service) (hikaricp_connections_pending{{{SERVICES}}})", "pending {{service}}")])
    b.series("Kafka client records-lag-max (consumer view)", [(
        f"max by (service, topic) (kafka_consumer_fetch_manager_records_lag_max{{{SERVICES}}})",
        "{{service}} {{topic}}")], description="Client-side view; it disappears when the consumer stops. "
                                                 "Use saga_consumer_lag (Kafka & Messaging) for the broker view.")
    b.row("Telemetry pipeline")
    b.series("Collector: spans and log records received / exported per second", [
        # Collector 0.167 exposes these counters without the _total suffix
        ("sum(rate(otelcol_receiver_accepted_spans[$__rate_interval]))", "spans accepted"),
        ("sum(rate(otelcol_receiver_refused_spans[$__rate_interval]))", "spans refused"),
        ("sum(rate(otelcol_receiver_accepted_log_records[$__rate_interval]))", "logs accepted"),
        ("sum(rate(otelcol_exporter_sent_spans[$__rate_interval]))", "spans exported"),
        ("sum(rate(otelcol_exporter_sent_log_records[$__rate_interval]))", "logs exported")])
    return b


def main():
    out = pathlib.Path(__file__).resolve().parent / "dashboards"
    out.mkdir(exist_ok=True)
    for board in (saga_overview(), messaging(), payments_reliability(), infrastructure()):
        (out / f"{board.uid}.json").write_text(json.dumps(board.json(), indent=2) + "\n", encoding="utf-8")
        print(f"wrote {board.uid}.json ({len(board.panels)} panels)")


if __name__ == "__main__":
    main()
