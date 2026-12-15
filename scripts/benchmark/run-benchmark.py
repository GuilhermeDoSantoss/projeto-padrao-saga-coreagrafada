#!/usr/bin/env python3
"""Reproducible benchmark of the Saga Commerce stack (final review, performance baseline).

Runs one scenario against the three services already started (scripts/start-services.sh) on the local Compose
stack: k6 generates the HTTP load (constant arrival rate), and this script measures the saga from the services'
own Prometheus endpoints, scraped before and after the run, so every histogram is the exact delta of the run window
(no overlap with other scenarios, no dependency on the Prometheus scrape interval). Gauges (outbox backlog, consumer
lag, Hikari connections, CPU, heap) are sampled every second during the run and until the sagas drain. Container CPU
and memory come from `docker stats`, the JVMs' RSS from /proc.

Usage: scripts/benchmark/run-benchmark.py SCENARIO [--out DIR]
Scenarios are defined in SCENARIOS below; `--list` prints them. Results: DIR/SCENARIO.json (default
docs/testing/evidence/benchmark/).

Only the standard library is used. Nothing here is a production capacity claim: it is a baseline of one machine.
"""
import argparse
import json
import os
import re
import subprocess
import sys
import threading
import time
import urllib.request
import uuid
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
API = {
    "orders-service": os.environ.get("ORDERS_URL", "http://localhost:8081"),
    "inventory-service": os.environ.get("INVENTORY_URL", "http://localhost:8082"),
    "payments-service": os.environ.get("PAYMENTS_URL", "http://localhost:8083"),
}
METRICS = {
    "orders-service": os.environ.get("ORDERS_METRICS_URL", "http://localhost:9081/actuator/prometheus"),
    "inventory-service": os.environ.get("INVENTORY_METRICS_URL", "http://localhost:9082/actuator/prometheus"),
    "payments-service": os.environ.get("PAYMENTS_METRICS_URL", "http://localhost:9083/actuator/prometheus"),
}
K6_IMAGE = "grafana/k6:2.4.0"
CONTAINERS = ["saga-commerce-mysql-1", "saga-commerce-postgres-1", "saga-commerce-kafka-1"]

# name: (rate/s, duration, products, stock per product, customer prefix, payment type, quantity, notes)
SCENARIOS = {
    "light": dict(rate=5, duration="60s", products=20, stock=10_000, customer="demo-customer-bench",
                  payment="PIX", quantity=1, note="carga leve, produtos distintos, pagamento autorizado"),
    "moderate": dict(rate=20, duration="60s", products=20, stock=10_000, customer="demo-customer-bench",
                     payment="PIX", quantity=1, note="carga moderada, produtos distintos, pagamento autorizado"),
    "hot-product": dict(rate=20, duration="60s", products=1, stock=100_000, customer="demo-customer-bench",
                        payment="PIX", quantity=1, note="concorrência pelo mesmo produto (lock pessimista)"),
    "many-products": dict(rate=20, duration="60s", products=200, stock=1_000, customer="demo-customer-bench",
                          payment="PIX", quantity=1, note="muitos produtos diferentes"),
    "denied": dict(rate=10, duration="60s", products=20, stock=10_000, customer="sim-decline-bench",
                   payment="PIX", quantity=1, note="pagamento recusado: compensação (liberação do estoque)"),
    "insufficient-stock": dict(rate=10, duration="60s", products=20, stock=0, customer="demo-customer-bench",
                               payment="PIX", quantity=1, note="estoque insuficiente: rejeição e cancelamento"),
    "kafka-outage": dict(rate=10, duration="90s", products=20, stock=10_000, customer="demo-customer-bench",
                         payment="PIX", quantity=1, pause_kafka=(20, 30),
                         note="Kafka congelado por 30 s no meio da carga: backlog do outbox e retomada"),
    "warmup": dict(rate=5, duration="30s", products=5, stock=10_000, customer="demo-customer-bench",
                   payment="PIX", quantity=1, note="aquecimento da JIT e dos pools (descartado)"),
}

LINE = re.compile(r'^([a-zA-Z_:][a-zA-Z0-9_:]*)(?:\{(.*)\})?\s+(\S+)')
LABEL = re.compile(r'([a-zA-Z_][a-zA-Z0-9_]*)="((?:[^"\\]|\\.)*)"')


def http_json(method, url, body=None, headers=None):
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(url, data=data, method=method, headers={"Content-Type": "application/json",
                                                                             **(headers or {})})
    with urllib.request.urlopen(request, timeout=10) as response:
        return response.status, json.loads(response.read() or b"null")


def scrape(service):
    with urllib.request.urlopen(METRICS[service], timeout=10) as response:
        text = response.read().decode()
    series = {}
    for line in text.splitlines():
        if line.startswith("#"):
            continue
        match = LINE.match(line)
        if match:
            name, labels, value = match.groups()
            key = (name, tuple(sorted(LABEL.findall(labels or ""))))
            try:
                series[key] = float(value)
            except ValueError:
                pass
    return series


def select(series, name, **labels):
    return {key: value for key, value in series.items()
            if key[0] == name and all(dict(key[1]).get(k) == v for k, v in labels.items())}


def total(series, name, **labels):
    return sum(select(series, name, **labels).values())


def quantile(before, after, base, q, **labels):
    """histogram_quantile over the delta of the run window (linear interpolation inside the bucket, like PromQL)."""
    buckets = {}
    for key, value in select(after, base + "_bucket", **labels).items():
        le = dict(key[1])["le"]
        buckets[le] = buckets.get(le, 0.0) + value - before.get(key, 0.0)
    if not buckets:
        return None
    ordered = sorted(buckets.items(), key=lambda item: float("inf") if item[0] == "+Inf" else float(item[0]))
    count = ordered[-1][1]
    if count <= 0:
        return None
    rank = q * count
    previous_bound, previous_count = 0.0, 0.0
    for le, cumulative in ordered:
        bound = float("inf") if le == "+Inf" else float(le)
        if cumulative >= rank:
            if bound == float("inf"):
                return previous_bound
            if cumulative == previous_count:
                return bound
            return previous_bound + (bound - previous_bound) * (rank - previous_count) / (cumulative - previous_count)
        previous_bound, previous_count = bound, cumulative
    return previous_bound


def delta_count(before, after, base, **labels):
    keys = select(after, base + "_count", **labels)
    return sum(value - before.get(key, 0.0) for key, value in keys.items())


def delta_mean(before, after, base, **labels):
    count = delta_count(before, after, base, **labels)
    if count <= 0:
        return None
    sums = select(after, base + "_sum", **labels)
    return sum(value - before.get(key, 0.0) for key, value in sums.items()) / count


class Sampler(threading.Thread):
    """Samples gauges every second: outbox backlog, consumer lag, Hikari connections, CPU, heap, JVM threads."""

    def __init__(self):
        super().__init__(daemon=True)
        self.samples = []
        self.stop = threading.Event()

    def run(self):
        while not self.stop.is_set():
            point = {"t": time.time()}
            for service in METRICS:
                try:
                    s = scrape(service)
                except OSError:
                    continue
                short = service.split("-")[0]
                point[f"{short}.outbox_pending"] = total(s, "saga_outbox_events", status="PENDING") + total(
                    s, "saga_outbox_events", status="IN_FLIGHT")
                point[f"{short}.outbox_oldest_age_s"] = total(s, "saga_outbox_oldest_pending_age_seconds")
                point[f"{short}.consumer_lag"] = total(s, "saga_consumer_lag")
                point[f"{short}.hikari_active"] = total(s, "hikaricp_connections_active")
                point[f"{short}.hikari_pending"] = total(s, "hikaricp_connections_pending")
                point[f"{short}.cpu"] = total(s, "process_cpu_usage")
                point[f"{short}.heap_mb"] = total(s, "jvm_memory_used_bytes", area="heap") / 1_048_576
            self.samples.append(point)
            self.stop.wait(1.0)

    def summary(self):
        keys = sorted({k for p in self.samples for k in p if k != "t"})
        out = {}
        for key in keys:
            values = [p[key] for p in self.samples if key in p]
            if values:
                out[key] = {"max": round(max(values), 3), "avg": round(sum(values) / len(values), 3)}
        return out


def docker_stats():
    result = subprocess.run(["docker", "stats", "--no-stream", "--format", "{{.Name}};{{.CPUPerc}};{{.MemUsage}}"]
                            + CONTAINERS, capture_output=True, text=True, check=False)
    stats = {}
    for line in result.stdout.splitlines():
        name, cpu, memory = line.split(";")
        stats[name] = {"cpu": cpu, "memory": memory.split(" / ")[0]}
    return stats


def jvm_rss():
    out = {}
    for service in API:
        result = subprocess.run(["pgrep", "-f", f"{service}-.*\\.jar"], capture_output=True, text=True, check=False)
        pids = result.stdout.split()
        if pids:
            with open(f"/proc/{pids[0]}/status") as status:
                for line in status:
                    if line.startswith("VmRSS:"):
                        out[service] = f"{int(line.split()[1]) // 1024} MiB"
    return out


def create_products(count, stock):
    products = []
    for i in range(count):
        status, body = http_json("POST", f"{API['inventory-service']}/api/v1/products",
                                 {"name": f"bench {i} {uuid.uuid4().hex[:6]}", "unitPriceCents": 1_000,
                                  "initialQuantity": stock}, {"Idempotency-Key": str(uuid.uuid4())})
        if status != 201:
            raise SystemExit(f"product creation failed: {status} {body}")
        products.append(body["productId"])
    return products


def run_k6(scenario, products, run_id):
    summary = ROOT / "target" / f"k6-{run_id}.json"
    summary.parent.mkdir(parents=True, exist_ok=True)
    # the k6 image runs as uid 12345, which cannot write the summary into a directory owned by the caller
    command = ["docker", "run", "--rm", "--network", "host", "--user", f"{os.getuid()}:{os.getgid()}",
               "-v", f"{ROOT}/scripts/benchmark:/scripts:ro",
               "-v", f"{summary.parent}:/out",
               "-e", f"ORDERS_URL={API['orders-service']}", "-e", f"PRODUCTS={','.join(products)}",
               "-e", f"RATE={scenario['rate']}", "-e", f"DURATION={scenario['duration']}",
               "-e", f"CUSTOMER_PREFIX={scenario['customer']}", "-e", f"PAYMENT_TYPE={scenario['payment']}",
               "-e", f"QUANTITY={scenario['quantity']}", "-e", f"RUN_ID={run_id}",
               K6_IMAGE, "run", "--quiet", "--summary-export", f"/out/{summary.name}", "/scripts/saga-load.js"]
    process = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    return process, summary


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("scenario", nargs="?")
    parser.add_argument("--out", default=str(ROOT / "docs/testing/evidence/benchmark"))
    parser.add_argument("--list", action="store_true")
    parser.add_argument("--label", default="", help="variant label stored with the result (e.g. sampling-1.0)")
    args = parser.parse_args()
    if args.list or not args.scenario:
        for name, s in SCENARIOS.items():
            print(f"{name:20} {s['rate']}/s for {s['duration']}: {s['note']}")
        return
    scenario = SCENARIOS[args.scenario]
    run_id = f"{args.scenario}-{uuid.uuid4().hex[:8]}"
    products = create_products(scenario["products"], scenario["stock"])
    before = {service: scrape(service) for service in METRICS}
    sampler = Sampler()
    sampler.start()
    started = time.time()
    process, summary_path = run_k6(scenario, products, run_id)
    if "pause_kafka" in scenario:
        delay, length = scenario["pause_kafka"]
        time.sleep(delay)
        subprocess.run(["docker", "pause", "saga-commerce-kafka-1"], check=True)
        paused_at = time.time()
        time.sleep(length)
        subprocess.run(["docker", "unpause", "saga-commerce-kafka-1"], check=True)
        resumed_at = time.time()
    output, _ = process.communicate()
    load_ended = time.time()
    if not summary_path.exists():
        sampler.stop.set()
        raise SystemExit(f"k6 wrote no summary ({summary_path}); its output:\n{output}")
    k6 = json.loads(summary_path.read_text())
    accepted = int(k6["metrics"]["checks"].get("passes", 0))
    # wait until every accepted order reached a terminal state (saga_duration counts terminal transitions)
    deadline = time.time() + 300
    finished = 0
    while time.time() < deadline:
        finished = delta_count(before["orders-service"], scrape("orders-service"), "saga_duration_seconds")
        if finished >= accepted:
            break
        time.sleep(1)
    drained = time.time()
    time.sleep(2)
    sampler.stop.set()
    sampler.join()
    after = {service: scrape(service) for service in METRICS}
    o_b, o_a = before["orders-service"], after["orders-service"]
    i_b, i_a = before["inventory-service"], after["inventory-service"]
    p_b, p_a = before["payments-service"], after["payments-service"]

    def q3(b, a, base, **labels):
        return {f"p{int(q * 100)}": (round(v * 1000, 1) if (v := quantile(b, a, base, q, **labels)) is not None
                                     else None) for q in (0.5, 0.95, 0.99)} | {
            "count": int(delta_count(b, a, base, **labels))}

    http_trend = k6["metrics"]["http_req_duration"]
    result = {
        "scenario": args.scenario,
        "label": args.label,
        "note": scenario["note"],
        "config": {k: v for k, v in scenario.items() if k != "note"},
        "run_id": run_id,
        "started_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(started)),
        "load_seconds": round(load_ended - started, 1),
        "drain_seconds_after_load": round(drained - load_ended, 1),
        "orders_requested": int(k6["metrics"]["iterations"]["count"]),
        "orders_accepted_201": accepted,
        "orders_rejected_http": int(k6["metrics"]["checks"].get("fails", 0)),
        "dropped_iterations": int(k6["metrics"].get("dropped_iterations", {}).get("count", 0)),
        "throughput_accepted_per_s": round(accepted / (load_ended - started), 2),
        "sagas_finished": int(finished),
        "http_client_ms": {k: round(http_trend[k], 1) for k in ("med", "p(95)", "p(99)", "max")},
        "http_server_ms": q3(o_b, o_a, "http_server_requests_seconds", uri="/api/v1/orders", method="POST"),
        "saga_duration_ms": {outcome: q3(o_b, o_a, "saga_duration_seconds", outcome=outcome)
                             for outcome in sorted({dict(k[1]).get("outcome") for k in
                                                    select(o_a, "saga_duration_seconds_count")})
                             if delta_count(o_b, o_a, "saga_duration_seconds", outcome=outcome) > 0},
        "steps_ms": {
            "order.create": q3(o_b, o_a, "saga_step_seconds", step="order.create"),
            "stock.reserve": q3(i_b, i_a, "saga_step_seconds", step="stock.reserve"),
            "stock.confirm": q3(i_b, i_a, "saga_step_seconds", step="stock.confirm"),
            "stock.release": q3(i_b, i_a, "saga_step_seconds", step="stock.release"),
            "payment.request": q3(p_b, p_a, "saga_step_seconds", step="payment.request"),
            "payment.provider.authorize": q3(p_b, p_a, "payment_provider_seconds", operation="authorize"),
        },
        "outbox_publish_delay_ms": {
            short: q3(b, a, "saga_outbox_publish_delay_seconds")
            for short, b, a in (("orders", o_b, o_a), ("inventory", i_b, i_a), ("payments", p_b, p_a))},
        "gauges": sampler.summary(),
        "containers": docker_stats(),
        "jvm_rss": jvm_rss(),
        "k6_stdout_tail": output.strip().splitlines()[-3:] if output else [],
    }
    if "pause_kafka" in scenario:
        result["kafka_paused_seconds"] = round(resumed_at - paused_at, 1)
        result["recovery_seconds_after_unpause"] = round(drained - resumed_at, 1)
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    name = args.scenario + (f"--{args.label}" if args.label else "")
    (out / f"{name}.json").write_text(json.dumps(result, indent=2, ensure_ascii=False) + "\n")
    print(json.dumps({k: result[k] for k in ("scenario", "orders_accepted_201", "throughput_accepted_per_s",
                                             "sagas_finished", "http_client_ms", "saga_duration_ms",
                                             "drain_seconds_after_load")}, ensure_ascii=False))
    if finished < accepted:
        print(f"WARNING: only {int(finished)} of {accepted} sagas finished within the drain timeout", file=sys.stderr)
        sys.exit(2)


if __name__ == "__main__":
    main()
