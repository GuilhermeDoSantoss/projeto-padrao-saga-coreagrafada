# Vídeo técnico — Saga Commerce em 5 minutos

Projeto do vídeo de apresentação: as cenas, os dados reais que elas mostram, a narração, as legendas e os scripts que geram o MP4. É um artefato de apresentação, separado do código dos serviços: nada aqui muda o comportamento do sistema.

| Arquivo | Para que serve |
|---|---|
| `out/saga-commerce-demo-5min.mp4` | O vídeo: 1920 × 1080, 30 FPS, H.264, 5min05s, **sem narração** (faixa de áudio silenciosa, pronta para ser trocada pela sua voz). Gerado, **não versionado**. |
| `out/saga-commerce-demo-5min-legendado.mp4` | Prévia com a narração planejada como legenda embutida, para conferir o ritmo e servir de *teleprompter* na gravação. Gerado, **não versionado**. |
| [`saga-commerce-narracao.md`](saga-commerce-narracao.md) | Texto da narração, cena a cena, com tempos, contagem de palavras e marcas de pausa. |
| [`saga-commerce-legendas.srt`](saga-commerce-legendas.srt) | Legendas sincronizadas com as cenas (67 blocos, no máximo 2 linhas de 42 caracteres). |
| [`saga-commerce-storyboard.md`](saga-commerce-storyboard.md) | Cena por cena: o que aparece, o que é real e o que é ilustrativo, e a origem de cada dado. |
| [`saga-commerce-thumbnail.png`](saga-commerce-thumbnail.png) | Miniatura 1920 × 1080. |
| [`saga-commerce-linkedin.md`](saga-commerce-linkedin.md) | Texto para a publicação no LinkedIn. |
| [`narration.json`](narration.json) | Fonte única da narração e dos tempos das cenas. |
| [`scenes/`](scenes/) | As cenas: uma página HTML de 1920 × 1080 em que cada quadro é uma função do tempo (`video.js`). |
| [`data/`](data/), [`img/`](img/) | Os dados e as capturas reais usados nas cenas (ver abaixo). |

## O que é real e o que é ilustrativo

- **Real:** os comandos e a saída do terminal; o pedido, a reserva, o pagamento, os saldos e os tempos; as linhas da Outbox e da Inbox; os eventos lidos de volta dos tópicos do Kafka; a execução de falha prolongada com DLT e replay; as capturas do Jaeger, do Loki, do Grafana e do Prometheus; e a contagem de testes. Tudo veio da stack local em 15/12/2026, no commit `bada129`.
- **Ilustrativo:** a "Loja Demo" (o projeto não tem frontend) e as animações que mostram o caminho dos eventos. Um selo no topo de cada trecho diz qual é qual.

## Gravar e aplicar a narração

1. Abra `out/saga-commerce-demo-5min-legendado.mp4` sem som e leia [`saga-commerce-narracao.md`](saga-commerce-narracao.md) acompanhando as legendas. Cada bloco cabe na janela da cena em ritmo calmo (cerca de 120 palavras por minuto).
2. Grave em WAV ou M4A, de preferência num único arquivo de 5min05s (Audacity, GarageBand ou o gravador do sistema).
3. Troque a faixa silenciosa pela sua voz, sem recodificar o vídeo:

```bash
ffmpeg -i out/saga-commerce-demo-5min.mp4 -i minha-narracao.wav -map 0:v -map 1:a -c:v copy -c:a aac -b:a 192k -shortest -movflags +faststart saga-commerce-final.mp4
```

4. Se a sua leitura ficar mais rápida ou mais lenta, ajuste os tempos em [`narration.json`](narration.json), gere de novo as legendas e, se quiser, a prévia:

```bash
python3 docs/presentation/video/build_text.py
```

5. No LinkedIn, envie `saga-commerce-final.mp4` e anexe [`saga-commerce-legendas.srt`](saga-commerce-legendas.srt) como legenda.

## Gerar de novo

Tudo é reproduzível a partir do repositório. Pré-requisitos: Docker, Java 21, Node.js com Playwright e Chromium, ffmpeg com libx264 e libass, `jq` e Python 3 com Pillow.

**1. Stack local e dados reais**

```bash
scripts/infra-up.sh core observability
```

```bash
SPRING_PROFILES_ACTIVE=demo,observability scripts/start-services.sh
```

```bash
docs/presentation/video/capture-evidence.sh
```

**2. Capturas reais** (o Kafka UI é o perfil `tools`):

```bash
node docs/presentation/video/capture-screens.mjs
```

As telas saem em `capture/` (3200 × 1800). As usadas nas cenas foram convertidas para WebP de 2560 × 1440 em `img/`. A execução de falha prolongada é `scripts/demo-long-outage.sh`, com a saída salva em `data/long-outage.txt`. Nessa transcrição, a chave Kafka da linha da DLT (que é o próprio `orderId`, completo na linha `order … PENDING`) foi substituída por uma nota, porque o gitleaks lê `key=<valor>` como credencial; é a única alteração na saída. A saída dos comandos de inicialização foi salva em `data/infra-up.txt`, `data/start-services.txt` e `data/health.txt`.

**3. Narração, legendas e vídeo**

```bash
python3 docs/presentation/video/build_text.py
```

```bash
node docs/presentation/video/render.mjs
```

```bash
node docs/presentation/video/render.mjs --thumb
```

Para conferir instantes isolados sem renderizar tudo, use `node docs/presentation/video/render.mjs --stills 95,180`, ou abra `scenes/index.html?t=95` no navegador (`?play` reproduz em tempo real).

A renderização completa leva cerca de 7 minutos numa máquina de 4 vCPUs, com 3 navegadores em paralelo (`RENDER_WORKERS`).

## Limitações

- O vídeo não tem narração: ela depende da sua voz. As legendas seguem o ritmo planejado e podem precisar de ajuste depois da gravação.
- As capturas e os números são de uma única execução local, numa máquina compartilhada com bancos, Kafka e observabilidade. Não são medidas de capacidade.
- Não há trilha musical.
