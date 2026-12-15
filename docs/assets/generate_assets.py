#!/usr/bin/env python3
"""Generates the README's SVG assets (banner, architecture, capability roadmap).

The pictures are code, like the Grafana dashboards: edit this file and run it (python3 generate_assets.py), never
edit the SVGs by hand. Every box, arrow and status comes from the implemented system; the editable Mermaid sources
of the same diagrams are in docs/architecture/diagrams.md.

Colours: each service keeps the colour Jaeger gives it in the real captures (Orders blue, Inventory orange,
Payments violet), so diagrams and evidence read the same way.
"""
from pathlib import Path
from xml.sax.saxutils import escape

OUT = Path(__file__).resolve().parent
FONT = "Inter, 'Segoe UI', Helvetica, Arial, sans-serif"
MONO = "'JetBrains Mono', 'SFMono-Regular', Menlo, Consolas, monospace"
BG, PANEL, PANEL2, BORDER = "#0B1220", "#111A2E", "#0F1729", "#26344F"
TEXT, MUTED = "#E6EDF7", "#94A3B8"
ORDERS, INVENTORY, PAYMENTS = "#3B82F6", "#F59E0B", "#A855F7"
KAFKA, OBS, DB, DLT, OPS = "#14B8A6", "#22C55E", "#64748B", "#EF4444", "#CBD5E1"
DONE, IMPROVING, PLANNED = "#22C55E", "#F59E0B", "#94A3B8"


def text(x, y, s, size=14, fill=TEXT, weight=400, anchor="start", family=FONT, extra=""):
    return (f'<text x="{x}" y="{y}" font-family="{family}" font-size="{size}" font-weight="{weight}" '
            f'fill="{fill}" text-anchor="{anchor}" {extra}>{escape(s)}</text>')


def rect(x, y, w, h, fill=PANEL, stroke=BORDER, rx=12, sw=1.5, extra=""):
    return f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{rx}" fill="{fill}" stroke="{stroke}" stroke-width="{sw}" {extra}/>'


def line(x1, y1, x2, y2, color, sw=2, dash="", marker="", extra=""):
    d = f' stroke-dasharray="{dash}"' if dash else ""
    m = f' marker-end="url(#{marker})"' if marker else ""
    return f'<line x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}" stroke="{color}" stroke-width="{sw}"{d}{m} {extra}/>'


def path(d, color, sw=2, dash="", marker=""):
    da = f' stroke-dasharray="{dash}"' if dash else ""
    m = f' marker-end="url(#{marker})"' if marker else ""
    return f'<path d="{d}" fill="none" stroke="{color}" stroke-width="{sw}"{da}{m}/>'


def markers(colors):
    out = []
    for name, color in colors.items():
        out.append(f'<marker id="{name}" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" '
                   f'orient="auto-start-reverse"><path d="M0,0 L10,5 L0,10 z" fill="{color}"/></marker>')
    return "<defs>" + "".join(out) + "</defs>"


def svg(w, h, body, title, desc):
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}" role="img" '
            f'aria-labelledby="t d">\n<title id="t">{escape(title)}</title>\n<desc id="d">{escape(desc)}</desc>\n'
            f'{rect(0, 0, w, h, fill=BG, stroke=BG, rx=18)}\n' + "\n".join(body) + "\n</svg>\n")


def chip(x, y, label, color, w=None, size=12, family=FONT):
    w = w or (len(label) * size * 0.62 + 18)
    return [rect(x, y, w, 24, fill=color + "22", stroke=color, rx=12, sw=1),
            text(x + w / 2, y + 16.5, label, size, TEXT, 500, "middle", family)], w


# ------------------------------------------------------------------------------------------------------- banner
def banner():
    w, h = 1280, 300
    b = []
    b.append(text(56, 104, "Saga Commerce", 50, TEXT, 700))
    b.append(text(58, 140, "Distributed Order Processing", 22, MUTED, 500))
    b.append(text(58, 186, "Event-Driven Microservices • Choreography Saga • Java 21 • Spring Boot • Apache Kafka",
                  15, "#CBD5E1", 400))
    b.append(text(58, 236, "Transactional Outbox · Transactional Inbox · Idempotência · Compensações · "
                  "OpenTelemetry", 14, MUTED, 400))
    # conceptual mini-architecture: three services publishing to and consuming from one event log
    bx, by = 860, 60
    for i, (name, color) in enumerate((("Orders", ORDERS), ("Inventory", INVENTORY), ("Payments", PAYMENTS))):
        x = bx + i * 128
        b.append(rect(x, by, 112, 54, fill=color + "26", stroke=color, rx=10, sw=2))
        b.append(text(x + 56, by + 33, name, 15, TEXT, 600, "middle"))
        b.append(line(x + 40, by + 56, x + 40, by + 118, color, 2, marker="mb"))
        b.append(line(x + 74, by + 120, x + 74, by + 58, color, 2, dash="5 4", marker="mb"))
        b.append(rect(x + 18, by + 170, 76, 30, fill=PANEL, stroke=DB, rx=8, sw=1.2))
        b.append(text(x + 56, by + 190, ("MySQL", "PostgreSQL", "MySQL")[i], 11.5, MUTED, 500, "middle"))
        b.append(line(x + 56, by + 150, x + 56, by + 168, DB, 2))
    b.append(rect(bx - 10, by + 120, 384, 30, fill=KAFKA + "22", stroke=KAFKA, rx=8, sw=2))
    b.append(text(bx + 182, by + 140, "Apache Kafka · 7 tópicos · chave orderId", 13, TEXT, 600, "middle"))
    b.append(text(bx + 182, by + 222, "um banco por serviço · nenhum orquestrador central", 12, MUTED, 400, "middle"))
    body = [markers({"mb": MUTED})] + b
    return svg(w, h, body, "Saga Commerce — Distributed Order Processing",
               "Banner: três microsserviços (Orders, Inventory e Payments), cada um com o próprio banco, publicando "
               "e consumindo eventos no Apache Kafka, sem orquestrador central.")


# ------------------------------------------------------------------------------------------------- architecture
def architecture():
    w, h = 1440, 930
    b = []
    b.append(text(40, 50, "Arquitetura do Saga Commerce", 26, TEXT, 700))
    b.append(text(40, 78, "Saga coreografada: os serviços só conversam por eventos no Kafka. Cada um tem o próprio "
                  "banco e publica pelo Transactional Outbox.", 14, MUTED))

    services = [("orders-service", "Orders", ORDERS, 250, ":8081", ":9081", "MySQL · orders_db"),
                ("inventory-service", "Inventory", INVENTORY, 560, ":8082", ":9082", "PostgreSQL · inventory_db"),
                ("payments-service", "Payments", PAYMENTS, 870, ":8083", ":9083", "MySQL · payments_db")]
    sw, sy, sh = 270, 230, 196
    ky, kh = 520, 112

    # client
    b.append(rect(40, 268, 160, 84, fill=PANEL, stroke=OPS, rx=12))
    b.append(text(120, 302, "Cliente HTTP", 15, TEXT, 600, "middle"))
    b.append(text(120, 324, "REST + Idempotency-Key", 11.5, MUTED, 400, "middle"))
    b.append(text(120, 341, "127.0.0.1 (loopback)", 11, MUTED, 400, "middle"))
    b.append(path("M200,310 L248,310", OPS, 2, marker="m_ops"))
    b.append(text(204, 302, "pedidos", 10.5, MUTED))
    b.append(path("M120,268 L120,214 L695,214 L695,228", OPS, 2, marker="m_ops"))
    b.append(text(128, 208, "produtos e estoque", 10.5, MUTED))

    for i, (mod, short, color, x, api, mgmt, dbname) in enumerate(services):
        cx = x + sw / 2
        # database (above), straight vertical access
        b.append(rect(x + 35, 118, sw - 70, 50, fill=PANEL2, stroke=DB, rx=24, sw=1.5))
        b.append(text(cx, 148, dbname, 13, TEXT, 600, "middle"))
        b.append(line(cx, 168, cx, sy, DB, 4))
        # service box
        b.append(rect(x, sy, sw, sh, fill=color + "14", stroke=color, rx=14, sw=2))
        b.append(text(x + 18, sy + 32, short, 19, TEXT, 700))
        b.append(text(x + 18, sy + 52, mod + " · Java 21 / Spring Boot", 11.5, MUTED))
        parts, _ = chip(x + 18, sy + 66, f"API {api}", color, 104)
        b += parts
        parts, _ = chip(x + 130, sy + 66, f"Actuator {mgmt}", OBS, 122)
        b += parts
        b.append(text(x + 18, sy + 114, "domain · application · infrastructure", 11.5, "#CBD5E1"))
        parts, _ = chip(x + 18, sy + 128, "Outbox + relay", KAFKA, 112)
        b += parts
        parts, _ = chip(x + 138, sy + 128, "Inbox", KAFKA, 70)
        b += parts
        if short == "Payments":
            parts, _ = chip(x + 18, sy + 160, "Worker + provedor simulado", color, 190)
            b += parts
        elif short == "Orders":
            b.append(text(x + 18, sy + 178, "Idempotency-Key HTTP · 4 consumidores", 11.5, MUTED))
        else:
            b.append(text(x + 18, sy + 178, "lock pessimista · 3 consumidores", 11.5, MUTED))
        # produce (solid, down) and consume (dashed, up)
        b.append(line(x + 76, sy + sh, x + 76, ky - 2, color, 2.5, marker=f"m{i}"))
        b.append(line(x + 172, ky, x + 172, sy + sh + 2, color, 2.5, dash="7 5", marker=f"m{i}"))

    # Kafka band
    b.append(rect(250, ky, 890, kh, fill=KAFKA + "14", stroke=KAFKA, rx=14, sw=2))
    b.append(text(270, ky + 28, "Apache Kafka 4.3 (KRaft)", 16, TEXT, 700))
    b.append(text(472, ky + 28, "7 tópicos · 3 partições · chave orderId · at-least-once", 12, MUTED))
    topics = [("orders.created", ORDERS), ("orders.confirmed", ORDERS), ("inventory.reserved", INVENTORY),
              ("inventory.insufficient-stock", INVENTORY), ("inventory.released", INVENTORY),
              ("payments.authorized", PAYMENTS), ("payments.denied", PAYMENTS)]
    tx, ty = 270, ky + 44
    for name, color in topics:
        wchip = len(name) * 7.1 + 18
        if tx + wchip > 1120:
            tx, ty = 270, ty + 30
        parts, _ = chip(tx, ty, name, color, wchip, 11.5, MONO)
        b += parts
        tx += wchip + 8
    # DLTs
    b.append(rect(250, 668, 560, 62, fill=DLT + "14", stroke=DLT, rx=12, sw=1.8))
    b.append(text(270, 694, "8 DLTs  <tópico>.<serviço>.dlt", 14, TEXT, 600, extra='xml:space="preserve"'))
    b.append(text(270, 716, "4 do Orders · 3 do Inventory · 1 do Payments · retenção 14 dias", 11.5, MUTED))
    b.append(line(530, ky + kh, 530, 666, DLT, 2, marker="m_dlt"))
    b.append(text(538, 656, "retry 8× (~91 s de espera) → DLT", 10.5, MUTED))
    # ops-cli
    b.append(rect(850, 668, 290, 62, fill=PANEL, stroke=OPS, rx=12, sw=1.5))
    b.append(text(870, 694, "ops-cli", 14, TEXT, 700))
    b.append(text(870, 716, "replay manual e auditado (ADR-017)", 11.5, MUTED))
    b.append(path("M850,699 L812,699", OPS, 2, marker="m_ops"))
    b.append(path("M995,668 L995,634", OPS, 2, dash="3 4", marker="m_ops"))
    b.append(text(1003, 656, "republica no tópico de origem", 10.5, MUTED))

    # observability column: Collector on top, its two backends side by side, then Prometheus and Grafana
    ox = 1190
    b.append(rect(ox - 14, 100, 250, 470, fill=PANEL2, stroke=BORDER, rx=14))
    b.append(text(ox, 128, "Observabilidade (perfil opcional)", 13, MUTED, 600))

    def obs_box(x, y, w, name, sub, sub2=""):
        b.append(rect(x, y, w, 64, fill=OBS + "14", stroke=OBS, rx=10, sw=1.6))
        b.append(text(x + 12, y + 25, name, 14, TEXT, 600))
        b.append(text(x + 12, y + 43, sub, 11, MUTED))
        if sub2:
            b.append(text(x + 12, y + 57, sub2, 11, MUTED))

    obs_box(ox, 146, 222, "OTel Collector", "recebe OTLP/HTTP :4318")
    obs_box(ox, 270, 100, "Jaeger", "traces")
    obs_box(ox + 122, 270, 100, "Loki", "logs")
    obs_box(ox, 430, 100, "Prometheus", "métricas", "37 regras")
    obs_box(ox + 122, 430, 100, "Grafana", "4 dashboards")
    b.append(line(ox + 50, 210, ox + 50, 268, OBS, 2, marker="m_obs"))
    b.append(line(ox + 172, 210, ox + 172, 268, OBS, 2, marker="m_obs"))
    b.append(text(ox + 58, 244, "traces", 10.5, MUTED))
    b.append(text(ox + 180, 244, "logs", 10.5, MUTED))
    # Grafana reads the three back ends
    b.append(line(ox + 122, 462, ox + 103, 462, OBS, 2, marker="m_obs"))
    b.append(line(ox + 172, 430, ox + 172, 336, OBS, 2, marker="m_obs"))
    b.append(line(ox + 132, 430, ox + 86, 337, OBS, 2, marker="m_obs"))
    b.append(text(ox, 516, "Grafana consulta Prometheus,", 10.5, MUTED))
    b.append(text(ox, 530, "Loki e Jaeger. O Prometheus faz", 10.5, MUTED))
    b.append(text(ox, 544, "scrape das portas de gerenciamento.", 10.5, MUTED))
    # telemetry export: dotted bus above the services, drops on each service's right side
    b.append(path(f"M{1140-20},230 L{1140-20},196 L{ox-4},196 L{ox-4},178 L{ox-2},178", OBS, 1.8, dash="2 4",
                  marker="m_obs"))
    for x in (250, 560):
        b.append(path(f"M{x+sw-20},230 L{x+sw-20},196 L{1120},196", OBS, 1.8, dash="2 4"))
    b.append(text(860, 190, "OTLP: traces e logs", 10.5, MUTED))
    # metrics scrape: Prometheus pulls the management ports
    b.append(path(f"M{ox},462 L1160,462 L1160,470 L{250+sw-60},470 L{250+sw-60},{sy+sh+2}", "#F97316", 1.8,
                  dash="2 4", marker="m_prom"))
    for x in (560, 870):
        b.append(path(f"M{x+sw-60},470 L{x+sw-60},{sy+sh+2}", "#F97316", 1.8, dash="2 4", marker="m_prom"))

    # legend
    ly = 790
    b.append(rect(40, ly - 26, 1360, 112, fill=PANEL2, stroke=BORDER, rx=12))
    b.append(text(60, ly, "Legenda", 13, MUTED, 600))
    items = [(lambda x, y: line(x, y, x + 46, y, OPS, 2, marker="m_ops"), "HTTP (cliente → API)"),
             (lambda x, y: line(x, y, x + 46, y, ORDERS, 2.5, marker="m0"), "produção de evento (relay do outbox)"),
             (lambda x, y: line(x, y, x + 46, y, ORDERS, 2.5, dash="7 5", marker="m0"),
              "consumo de evento (Inbox)"),
             (lambda x, y: line(x, y, x + 46, y, DB, 4), "acesso ao banco do próprio serviço"),
             (lambda x, y: line(x, y, x + 46, y, OBS, 1.8, dash="2 4", marker="m_obs"),
              "exportação de traces e logs (OTLP)"),
             (lambda x, y: line(x, y, x + 46, y, "#F97316", 1.8, dash="2 4", marker="m_prom"),
              "coleta de métricas (scrape)"),
             (lambda x, y: line(x, y, x + 46, y, DLT, 2, marker="m_dlt"), "registro estacionado na DLT")]
    for k, (draw, label) in enumerate(items):
        col, row = k % 4, k // 4
        x, y = 60 + col * 340, ly + 30 + row * 30
        b.append(draw(x, y - 4))
        b.append(text(x + 58, y, label, 12, "#CBD5E1"))
    b.append(text(40, 916, "Docker Compose local: todas as portas em 127.0.0.1; orders_db e payments_db na mesma "
                  "instância MySQL, com usuários isolados. Nenhum orquestrador, nenhuma chamada HTTP entre "
                  "serviços, nenhum banco compartilhado.", 11.5, MUTED))
    body = [markers({"m0": ORDERS, "m1": INVENTORY, "m2": PAYMENTS, "m_ops": OPS, "m_obs": OBS,
                     "m_prom": "#F97316", "m_dlt": DLT})] + b
    return svg(w, h, body, "Arquitetura do Saga Commerce",
               "Cliente HTTP chama a API do Orders (pedidos) e do Inventory (produtos). Orders, Inventory e Payments "
               "têm cada um o próprio banco (MySQL orders_db, PostgreSQL inventory_db, MySQL payments_db), publicam "
               "eventos no Kafka pelo outbox e consomem pela Inbox. Falhas definitivas vão para 8 DLTs, "
               "reprocessadas manualmente pelo ops-cli. Os serviços exportam traces e logs por OTLP ao OpenTelemetry "
               "Collector, que envia ao Jaeger e ao Loki; o Prometheus coleta métricas nas portas de gerenciamento; "
               "o Grafana consulta os três.")


# ------------------------------------------------------------------------------------------------------ roadmap
ROADMAP = [
    ("Arquitetura", ORDERS, "done", [
        ("done", "DDD e hexagonal, verificados por ArchUnit"),
        ("done", "17 ADRs com alternativas e trade-offs"),
        ("done", "Contratos JSON Schema dos 7 eventos"),
        ("done", "CI com 4 checks obrigatórios em main"),
        ("planned", "Licença do repositório (decisão pendente)"),
    ]),
    ("Processamento de pedidos", INVENTORY, "done", [
        ("done", "Orders, Inventory e Payments independentes"),
        ("done", "Saga coreografada com 3 desfechos"),
        ("done", "Provedor de pagamento simulado"),
        ("planned", "Desativação de produto pela API"),
    ]),
    ("Consistência distribuída", KAFKA, "done", [
        ("done", "Transactional Outbox com lease e fencing"),
        ("done", "Inbox transacional e Idempotency-Key"),
        ("done", "Compensação: estoque devolvido uma vez"),
        ("improving", "Checagem uniforme de fato repetido"),
    ]),
    ("Resiliência", DLT, "done", [
        ("done", "Retry com backoff e 8 DLTs"),
        ("done", "Replay manual, auditado e idempotente"),
        ("done", "Reconciliação local que só diagnostica"),
        ("done", "UNKNOWN nunca vira recusa por tempo"),
        ("planned", "TTL de reserva com anulação"),
    ]),
    ("Observabilidade", OBS, "done", [
        ("done", "Um trace por pedido nos 3 serviços"),
        ("done", "Jaeger, Loki, Prometheus e Grafana"),
        ("improving", "SLOs candidatos: calibrar com tráfego real"),
        ("planned", "Jaeger persistente e tail sampling"),
        ("planned", "Métrica de atraso de consumo"),
    ]),
    ("Qualidade de engenharia", PAYMENTS, "done", [
        ("done", "Testes unitários, integração e E2E"),
        ("done", "SpotBugs, Spotless, JaCoCo, gitleaks, OSV"),
        ("done", "Segurança revisada, performance medida"),
        ("improving", "CVEs de imagens de terceiros (risco aceito)"),
    ]),
    ("Apresentação", "#F472B6", "improving", [
        ("done", "README, diagramas e capturas reais"),
        ("done", "Roteiros de vídeo e demonstrações"),
        ("planned", "Gravação do vídeo"),
    ]),
]
STATUS = {"done": ("Implementado e validado", DONE), "improving": ("Em aperfeiçoamento", IMPROVING),
          "planned": ("Planejado", PLANNED)}


def status_icon(x, y, state):
    color = STATUS[state][1]
    if state == "done":
        return f'<circle cx="{x}" cy="{y}" r="6" fill="{color}"/>'
    if state == "improving":
        return (f'<circle cx="{x}" cy="{y}" r="5.5" fill="none" stroke="{color}" stroke-width="2"/>'
                f'<path d="M{x},{y-5.5} A5.5,5.5 0 0 1 {x},{y+5.5} z" fill="{color}"/>')
    return f'<circle cx="{x}" cy="{y}" r="5.5" fill="none" stroke="{color}" stroke-width="2"/>'


def roadmap():
    w, cols, cw, gap = 1460, 4, 332, 14
    b = []
    b.append(text(40, 54, "Roadmap de capacidades", 28, TEXT, 700))
    b.append(text(40, 82, "Desenvolvimento incremental orientado a microtarefas: cada entrega com critério de aceite, "
                  "testes, revisão e evidência.", 14, MUTED))
    lx = 40
    for state in ("done", "improving", "planned"):
        b.append(status_icon(lx + 6, 112, state))
        b.append(text(lx + 20, 117, STATUS[state][0], 13, "#CBD5E1"))
        lx += 220
    card_h = 236
    for k, (title, color, state, items) in enumerate(ROADMAP):
        row, col = k // cols, k % cols
        if row == 1:
            col_x = 40 + col * (cw + gap) + (cw + gap) / 2
        else:
            col_x = 40 + col * (cw + gap)
        y = 140 + row * (card_h + gap)
        b.append(rect(col_x, y, cw, card_h, fill=PANEL, stroke=BORDER, rx=14))
        b.append(f'<rect x="{col_x}" y="{y}" width="6" height="{card_h}" rx="3" fill="{color}"/>')
        b.append(text(col_x + 22, y + 34, title, 17, TEXT, 700))
        label, scolor = STATUS[state]
        pw = len(label) * 6.9 + 22
        b.append(rect(col_x + 22, y + 46, pw, 22, fill=scolor + "22", stroke=scolor, rx=11, sw=1))
        b.append(text(col_x + 22 + pw / 2, y + 61, label, 11.5, TEXT, 600, "middle"))
        for j, (istate, item) in enumerate(items):
            # width check (12.5 px Inter ~ 6.4 px per character, measured in Chromium): fail instead of overflowing
            if len(item) * 6.4 > cw - 54:
                raise SystemExit(f"roadmap item too long for its card: {item!r}")
            iy = y + 94 + j * 28
            b.append(status_icon(col_x + 30, iy - 4, istate))
            b.append(text(col_x + 44, iy, item, 12.5, "#CBD5E1" if istate == "done" else MUTED))
    h = 140 + 2 * (card_h + gap) + 44
    b.append(text(40, h - 22, "Sem percentuais: cada estado corresponde a evidência registrada no checklist do "
                  "projeto (docs/PROJECT_CHECKLIST.md). O vídeo ainda não foi gravado.", 12, MUTED))
    return svg(w, h, b, "Roadmap de capacidades do Saga Commerce",
               "Sete capacidades com estado: arquitetura, processamento de pedidos, consistência distribuída, "
               "resiliência, observabilidade e qualidade de engenharia implementadas e validadas, com itens em "
               "aperfeiçoamento ou planejados; apresentação em aperfeiçoamento, com a gravação do vídeo planejada.")


if __name__ == "__main__":
    for name, build in (("banner.svg", banner), ("architecture.svg", architecture), ("roadmap.svg", roadmap)):
        (OUT / name).write_text(build(), encoding="utf-8")
        print("wrote", name)
