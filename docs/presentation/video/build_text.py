#!/usr/bin/env python3
"""Generates the narration script and the subtitles from narration.json, so that both follow the scene timeline.

    python3 docs/presentation/video/build_text.py

Writes saga-commerce-narracao.md and saga-commerce-legendas.srt next to this file. The subtitle cues are spread over
each scene in proportion to the length of the text, with a short pause between paragraphs: they follow the planned
narration, and must be shifted if the recorded voice runs faster or slower (see README.md).
"""
import json
import re
import textwrap
from pathlib import Path

HERE = Path(__file__).resolve().parent
MAX_LINE = 42
PARAGRAPH_PAUSE = 0.5  # seconds of silence between paragraphs, also counted in the cue timing
MARGIN = 0.4  # seconds kept free at the start and at the end of each scene


def clock(seconds: float) -> str:
    return f"{int(seconds // 60):02d}:{int(seconds % 60):02d}"


def srt_time(seconds: float) -> str:
    ms = round(seconds * 1000)
    return f"{ms // 3600000:02d}:{ms // 60000 % 60:02d}:{ms // 1000 % 60:02d},{ms % 1000:03d}"


def fits(cue: str) -> bool:
    """True when the cue fits in at most two subtitle lines of MAX_LINE characters."""
    words = cue.split()
    return len(cue) <= MAX_LINE or any(
        len(" ".join(words[:i])) <= MAX_LINE and len(" ".join(words[i:])) <= MAX_LINE for i in range(1, len(words))
    )


def split_cues(paragraph: str) -> list[str]:
    """Sentences, and sentences longer than two subtitle lines cut at the punctuation nearest to the middle."""
    cues = []
    for sentence in re.split(r"(?<=[.?!])\s+", paragraph.strip()):
        pending = [sentence]
        while pending:
            piece = pending.pop(0)
            if fits(piece):
                cues.append(piece)
                continue
            middle = len(piece) / 2
            # prefer punctuation near the middle; fall back to the space nearest to it
            cuts = [m.end() for m in re.finditer(r"[,:;]\s", piece) if 25 <= m.end() <= len(piece) - 25]
            cuts = cuts or [m.end() for m in re.finditer(r"\s", piece)]
            cut = min(cuts, key=lambda c: abs(c - middle))
            pending[0:0] = [piece[:cut].strip(), piece[cut:].strip()]
    return cues


def wrap(cue: str) -> str:
    """One line when it fits; otherwise the two-line split with the most even line lengths."""
    if len(cue) <= MAX_LINE:
        return cue
    words = cue.split()
    splits = [(" ".join(words[:i]), " ".join(words[i:])) for i in range(1, len(words))]
    best = min(splits, key=lambda s: max(len(s[0]), len(s[1])))
    return "\n".join(best)


def main() -> None:
    data = json.loads((HERE / "narration.json").read_text(encoding="utf-8"))
    srt, md = [], []
    words_total = 0
    md.append(f"# {data['title']}\n")
    md.append(
        "> Texto para a sua narração, em primeira pessoa. Cada bloco corresponde a uma cena do vídeo e cabe na janela "
        "de tempo indicada num ritmo calmo (cerca de 130 palavras por minuto). `/` marca uma pausa curta para "
        "respirar; a linha em branco entre parágrafos, uma pausa maior. Gerado de `narration.json` por "
        "`build_text.py`: altere o JSON e gere de novo para manter as legendas sincronizadas.\n"
    )
    index = 1
    for scene in data["scenes"]:
        start, end = scene["start"], scene["end"]
        paragraphs = scene["paragraphs"]
        words = sum(len(p.split()) for p in paragraphs)
        words_total += words
        wpm = words / ((end - start) / 60)
        md.append(f"## Cena {scene['id']} — {scene['title']} ({clock(start)}–{clock(end)})\n")
        md.append(f"*{words} palavras · {wpm:.0f} palavras por minuto nesta janela*\n")
        for paragraph in paragraphs:
            md.append(re.sub(r"([.?!:])\s+(?=\S)", r"\1 / ", paragraph) + "\n")

        cue_groups = [split_cues(p) for p in paragraphs]
        chars = sum(len(c) for group in cue_groups for c in group)
        speaking = (end - start) - 2 * MARGIN - PARAGRAPH_PAUSE * (len(paragraphs) - 1)
        t = start + MARGIN
        for g, group in enumerate(cue_groups):
            for cue in group:
                length = speaking * len(cue) / chars
                srt.append(f"{index}\n{srt_time(t)} --> {srt_time(t + length - 0.05)}\n{wrap(cue)}\n")
                index += 1
                t += length
            if g < len(cue_groups) - 1:
                t += PARAGRAPH_PAUSE
    md.append(f"---\n\n**Total:** {words_total} palavras para {clock(data['duration'])} de vídeo.\n")
    (HERE / "saga-commerce-narracao.md").write_text("\n".join(md), encoding="utf-8")
    (HERE / "saga-commerce-legendas.srt").write_text("\n".join(srt), encoding="utf-8")
    print(f"{words_total} words, {index - 1} subtitle cues")


if __name__ == "__main__":
    main()
