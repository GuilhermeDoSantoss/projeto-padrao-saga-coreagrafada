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
| [`finalizar-video.sh`](finalizar-video.sh) | Aplica a sua narração e gera a versão de arquivo e a versão web (até 9,5 MB). |
| [`narration.json`](narration.json) | Fonte única da narração e dos tempos das cenas. |
| [`scenes/`](scenes/) | As cenas: uma página HTML de 1920 × 1080 em que cada quadro é uma função do tempo (`video.js`). |
| [`data/`](data/), [`img/`](img/) | Os dados e as capturas reais usados nas cenas (ver abaixo). |

## O que é real e o que é ilustrativo

- **Real:** os comandos e a saída do terminal; o pedido, a reserva, o pagamento, os saldos e os tempos; as linhas da Outbox e da Inbox; os eventos lidos de volta dos tópicos do Kafka; a execução de falha prolongada com DLT e replay; as capturas do Jaeger, do Loki, do Grafana e do Prometheus; e a contagem de testes. Tudo veio da stack local em 15/12/2026, no commit `bada129`.
- **Ilustrativo:** a "Loja Demo" (o projeto não tem frontend) e as animações que mostram o caminho dos eventos. Um selo no topo de cada trecho diz qual é qual.

## Gravar e aplicar a narração

1. Abra `out/saga-commerce-demo-5min-legendado.mp4` sem som e grave a narração de [`saga-commerce-narracao.md`](saga-commerce-narracao.md) de uma vez, acompanhando as legendas (cerca de 120 palavras por minuto). Use WAV, M4A, MP3 ou FLAC.
2. Rode [`finalizar-video.sh`](finalizar-video.sh). Ele normaliza a voz para -16 LUFS, recusa uma narração mais longa que o vídeo e valida as duas saídas. O terceiro argumento, opcional, desloca a voz em segundos.

```bash
docs/presentation/video/finalizar-video.sh docs/presentation/video/out/saga-commerce-demo-5min.mp4 minha-narracao.wav
```

| Saída | Para quê |
|---|---|
| `saga-commerce-final.mp4` | Versão de arquivo: a imagem original, sem recodificar, mais a voz em AAC. |
| `saga-commerce-web.mp4` | 1920 × 1080 em até 9,5 MB: cabe no limite de 10 MB dos anexos de vídeo do GitHub no plano gratuito. É o arquivo do README e do LinkedIn. |

3. Se a sua leitura ficar mais rápida ou mais lenta que o planejado, ajuste os tempos em [`narration.json`](narration.json) e gere as legendas de novo:

```bash
python3 docs/presentation/video/build_text.py
```

## Publicar no README (depois de aprovar o vídeo narrado)

O MP4 não entra no histórico do repositório. Ele é enviado como **anexo de vídeo do GitHub**:

1. Arraste `saga-commerce-web.mp4` para a caixa de comentário de um PR ou de uma issue. O GitHub devolve uma URL `https://github.com/user-attachments/assets/…`, que funciona mesmo sem enviar o comentário.
2. Essa URL, sozinha num parágrafo do README, vira um player embutido. O primeiro quadro do vídeo é a capa com o título.
3. Uma única mudança no `README.md` adiciona a seção "Demonstração técnica", com o player, a legenda e um link alternativo. Ela passa por um PR comum contra `main`, porque `main` é protegida.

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
