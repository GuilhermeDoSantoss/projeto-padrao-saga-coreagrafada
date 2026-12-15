// Load generator of the Saga Commerce benchmark (scripts/benchmark/run-benchmark.py runs it in grafana/k6).
// Constant arrival rate: RATE orders per second for DURATION, spread over the PRODUCTS (comma separated), each with a
// unique Idempotency-Key. Only the HTTP part is measured here; the saga itself is measured from the services' metrics.
import http from 'k6/http';
import { check } from 'k6';
import exec from 'k6/execution';

const products = __ENV.PRODUCTS.split(',');
const customerPrefix = __ENV.CUSTOMER_PREFIX || 'bench-customer';
const paymentType = __ENV.PAYMENT_TYPE || 'PIX';
const quantity = parseInt(__ENV.QUANTITY || '1', 10);
const run = __ENV.RUN_ID;

export const options = {
    discardResponseBodies: true,
    scenarios: {
        orders: {
            executor: 'constant-arrival-rate',
            rate: parseInt(__ENV.RATE, 10),
            timeUnit: '1s',
            duration: __ENV.DURATION,
            preAllocatedVUs: parseInt(__ENV.VUS || '50', 10),
            maxVUs: parseInt(__ENV.MAX_VUS || '200', 10),
        },
    },
    summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

export default function () {
    const i = exec.scenario.iterationInTest;
    const product = products[i % products.length];
    const body = JSON.stringify({
        customerId: `${customerPrefix}-${i % 1000}`,
        productId: product,
        quantity: quantity,
        paymentType: paymentType,
    });
    const response = http.post(`${__ENV.ORDERS_URL}/api/v1/orders`, body, {
        headers: { 'Content-Type': 'application/json', 'Idempotency-Key': `${run}-${i}` },
        tags: { name: 'POST /api/v1/orders' },
    });
    check(response, { 'order accepted (201)': (r) => r.status === 201 });
}
