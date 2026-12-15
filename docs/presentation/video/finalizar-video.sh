#!/usr/bin/env bash
# Saga Commerce — aplica a narração ao vídeo e gera as duas versões finais.
#
#   ./finalizar-video.sh saga-commerce-demo-5min.mp4 minha-narracao.wav [atraso_em_segundos]
#
# Entrada: o vídeo mestre sem narração (5min05s) e a sua gravação (WAV, M4A, MP3 ou FLAC), feita de uma vez, do
# início ao fim, acompanhando a prévia legendada. O atraso opcional desloca a voz (ex.: 0.4 se você começou cedo).
# Saída, na pasta atual:
#   saga-commerce-final.mp4   vídeo original (sem recodificar) + voz normalizada; a versão de arquivo
#   saga-commerce-web.mp4     mesma coisa recodificada para caber em 9,5 MB (limite de 10 MB dos anexos de vídeo do
#                             GitHub no plano gratuito), 1920x1080; é o arquivo para anexar ao README
# A voz passa por: deslocamento, filtro de graves (80 Hz) e normalização de volume (-16 LUFS, pico -1,5 dBTP,
# o padrão para vídeo em redes sociais). Se a narração passar do fim do vídeo, o script para e avisa.
# Requer ffmpeg/ffprobe com libx264.
set -euo pipefail

[[ $# -ge 2 ]] || { sed -n '2,15p' "$0"; exit 2; }
master="$1"; voice="$2"; delay="${3:-0}"
command -v ffmpeg >/dev/null || { echo "ffmpeg não encontrado" >&2; exit 1; }
dur() { ffprobe -v error -show_entries format=duration -of csv=p=0 "$1"; }

vdur="$(dur "$master")"; adur="$(dur "$voice")"
echo "vídeo:    ${vdur} s"
echo "narração: ${adur} s (atraso ${delay} s)"
if awk -v a="$adur" -v d="$delay" -v v="$vdur" 'BEGIN{exit !(a+d > v+0.5)}'; then
    echo "A narração termina depois do vídeo e seria cortada. Grave um pouco mais rápido ou ajuste os tempos." >&2
    [[ "${FORCE:-0}" == 1 ]] || exit 1
fi
if awk -v a="$adur" -v d="$delay" -v v="$vdur" 'BEGIN{exit !(a+d < v-20)}'; then
    echo "Aviso: a narração termina mais de 20 s antes do vídeo. Confira se as cenas e a voz continuam sincronizadas."
fi

ms="$(awk -v d="$delay" 'BEGIN{printf "%d", d*1000}')"
voice_filter="aresample=48000,aformat=channel_layouts=mono,adelay=${ms},highpass=f=80,loudnorm=I=-16:TP=-1.5:LRA=11,apad,atrim=0:${vdur}"

echo "1/3 vídeo final (imagem original + voz)"
ffmpeg -v error -y -i "$master" -i "$voice" -filter_complex "[1:a]${voice_filter}[a]" \
    -map 0:v -map "[a]" -c:v copy -c:a aac -b:a 128k -ar 48000 -movflags +faststart saga-commerce-final.mp4

echo "2/3 versão web até 9,5 MB (duas passagens)"
budget_bytes=9500000
audio_kbps=64
video_kbps="$(awk -v b="$budget_bytes" -v d="$vdur" -v a="$audio_kbps" 'BEGIN{printf "%d", b*8/1000/d - a - 8}')"
echo "    vídeo a ${video_kbps} kbps, áudio a ${audio_kbps} kbps"
log="$(mktemp -d)/x264"
ffmpeg -v error -y -i saga-commerce-final.mp4 -c:v libx264 -preset slow -tune animation -b:v "${video_kbps}k" \
    -pass 1 -passlogfile "$log" -an -f null /dev/null
ffmpeg -v error -y -i saga-commerce-final.mp4 -c:v libx264 -preset slow -tune animation -b:v "${video_kbps}k" \
    -maxrate 700k -bufsize 1400k -pass 2 -passlogfile "$log" -pix_fmt yuv420p -profile:v high \
    -c:a aac -b:a "${audio_kbps}k" -ac 1 -movflags +faststart saga-commerce-web.mp4

echo "3/3 validação"
for f in saga-commerce-final.mp4 saga-commerce-web.mp4; do
    ffmpeg -v error -i "$f" -f null - || { echo "falha ao decodificar $f" >&2; exit 1; }
    size="$(stat -c %s "$f" 2>/dev/null || stat -f %z "$f")"
    info="$(ffprobe -v error -select_streams v:0 -show_entries stream=width,height,r_frame_rate -of csv=p=0 "$f")"
    printf '    %-26s %6.2f MB  %s s  %s  áudio: %s\n' "$f" "$(awk -v s="$size" 'BEGIN{print s/1000000}')" \
        "$(dur "$f")" "$info" "$(ffprobe -v error -select_streams a:0 -show_entries stream=codec_name,channels -of csv=p=0 "$f")"
done
web_size="$(stat -c %s saga-commerce-web.mp4 2>/dev/null || stat -f %z saga-commerce-web.mp4)"
if [[ "$web_size" -le 10000000 ]]; then
    echo "OK: saga-commerce-web.mp4 cabe no limite de 10 MB do GitHub."
else
    echo "saga-commerce-web.mp4 passou de 10 MB" >&2
    exit 1
fi
