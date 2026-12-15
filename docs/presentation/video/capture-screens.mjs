// Captures the observability screens shown in the video, from the running local stack, for the approved order
// recorded by capture-evidence.sh (data/run.json). Nothing is drawn or edited: these are screenshots of Jaeger,
// Grafana (dashboards and Explore over Loki), Prometheus and Kafka UI as they render the real data.
//   node docs/presentation/video/capture-screens.mjs [outputDir]
// Grafana is opened with the admin password of the local .env, passed as HTTP basic auth and never written out.
import { createRequire } from 'node:module';
import { readFileSync, mkdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

// playwright is resolved like require() does (NODE_PATH or a local node_modules)
const { chromium } = createRequire(import.meta.url)('playwright');
const here = dirname(fileURLToPath(import.meta.url));
const out = process.argv[2] ?? join(here, 'capture');
mkdirSync(out, { recursive: true });
const run = JSON.parse(readFileSync(join(here, 'data/run.json'), 'utf8'));
const env = Object.fromEntries(
  readFileSync(join(here, '../../../.env'), 'utf8')
    .split('\n')
    .filter((l) => /^[A-Z_]+=/.test(l))
    .map((l) => [l.slice(0, l.indexOf('=')), l.slice(l.indexOf('=') + 1)]),
);
const grafana = `http://127.0.0.1:${env.GRAFANA_HOST_PORT ?? 3000}`;
const jaeger = `http://127.0.0.1:${env.JAEGER_UI_HOST_PORT ?? 16686}`;
const prometheus = `http://127.0.0.1:${env.PROMETHEUS_HOST_PORT ?? 9090}`;
const kafkaUi = `http://127.0.0.1:${env.KAFKA_UI_HOST_PORT ?? 8090}`;

const browser = await chromium.launch();
const context = await browser.newContext({
  viewport: { width: 1600, height: 900 },
  deviceScaleFactor: 2,
  colorScheme: 'dark',
});
const page = await context.newPage();

async function shot(name, url, { wait = 6000, before, auth } = {}) {
  await page.setExtraHTTPHeaders(
    auth ? { Authorization: 'Basic ' + Buffer.from(`admin:${env.GRAFANA_ADMIN_PASSWORD}`).toString('base64') } : {},
  );
  await page.goto(url, { waitUntil: 'networkidle', timeout: 60000 }).catch(() => {});
  if (before) await before();
  await page.waitForTimeout(wait);
  await page.screenshot({ path: join(out, `${name}.png`) });
  console.log(`captured ${name}`);
}

// Jaeger: the operation column is widened (drag of its divider) so the span names are readable in the video.
const widenColumn = async () => {
  await page.waitForTimeout(2000);
  await page.mouse.move(399, 372);
  await page.mouse.down();
  await page.mouse.move(700, 372, { steps: 10 });
  await page.mouse.up();
  await page.evaluate(() => window.getSelection()?.removeAllRanges());
  await page.mouse.move(1500, 880);
};
const trace = run.traceA;
await shot('jaeger-trace-a', `${jaeger}/trace/${trace}`, { wait: 3000, before: widenColumn });
if (run.traceC) await shot('jaeger-trace-c', `${jaeger}/trace/${run.traceC}`, { wait: 3000, before: widenColumn });

const loki = {
  a: {
    datasource: 'loki',
    queries: [
      {
        refId: 'A',
        expr: `{service_name=~"orders-service|inventory-service|payments-service"} | trace_id="${trace}"`,
        queryType: 'range',
        datasource: { type: 'loki', uid: 'loki' },
      },
    ],
    range: { from: 'now-1h', to: 'now' },
  },
};
await shot('loki-trace-a', `${grafana}/explore?schemaVersion=1&orgId=1&panes=${encodeURIComponent(JSON.stringify(loki))}`, {
  auth: true,
  wait: 8000,
});

for (const uid of ['saga-overview', 'kafka-messaging', 'payments-reliability']) {
  await shot(`grafana-${uid}`, `${grafana}/d/${uid}?orgId=1&from=now-15m&to=now&kiosk`, { auth: true, wait: 9000 });
}

const p95 = 'histogram_quantile(0.95, sum by (le, outcome) (rate(saga_duration_seconds_bucket[2m])))';
await shot(
  'prometheus-saga-p95',
  `${prometheus}/query?g0.expr=${encodeURIComponent(p95)}&g0.tab=graph&g0.range_input=15m&g0.show_tree=0`,
  { wait: 5000 },
);

await shot('kafka-ui-topics', `${kafkaUi}/ui/clusters/saga-commerce-local/all-topics`, { wait: 5000 });

await browser.close();
