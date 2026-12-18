package com.example.termux

data class TermuxBackendScript(
  val fileName: String,
  val remotePath: String,
  val language: String,
  val summary: String,
  val content: String,
)

object TermuxScripts {

  val TERMUX_URL_OPENER: String =
    """#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

# ==============================================================================
# TermuxTube Backend Orchestrator: ~/bin/termux-url-opener
# Dioptimalkan untuk Film/Video Arab -> Terjemahan Indonesia Natural -> ASS
# Kompatibel: Share > Termux, TermuxTube (RUN_COMMAND), & Eksekusi Manual
# ==============================================================================

URL=""
MODE=""
PROVIDER="gemini"
MODEL="gemini-2.5-flash"
SUB_LANGS="ar,ar-orig,ar-EG,ar-SA,en"
SUB_STYLE="cinematic"
BATCH_SIZE=80
FONT_NAME="Montserrat Medium"
KEEP_TMP=0

OUT_DIR="${'$'}HOME/storage/downloads"
TMP_DIR="${'$'}HOME/.yt_automation_tmp"
BIN_DIR="${'$'}HOME/bin"
FONTS_DIR="${'$'}HOME/fonts"
JOB_DIR=""
INTERACTIVE_MODE=0

# Muat API key dari ~/.bashrc agar terbaca di sesi non-interaktif (RUN_COMMAND/Share)
if [ -f "${'$'}HOME/.bashrc" ]; then
  # shellcheck disable=SC1090
  source "${'$'}HOME/.bashrc" >/dev/null 2>&1 || true
fi

# Parse argumen CLI dari TermuxTube atau pemanggilan manual
if [ "${'$'}#" -ge 1 ] && [[ "${'$'}1" != --* ]]; then
  URL="${'$'}1"
  shift
fi

while [ "${'$'}#" -gt 0 ]; do
  case "${'$'}1" in
    --url)        URL="${'$'}{2:-}"; shift 2 ;;
    --mode)       MODE="${'$'}{2:-}"; shift 2 ;;
    --provider)   PROVIDER="${'$'}{2:-gemini}"; shift 2 ;;
    --model)      MODEL="${'$'}{2:-gemini-2.5-flash}"; shift 2 ;;
    --lang)       SUB_LANGS="${'$'}{2:-ar,ar-orig,ar-EG,ar-SA,en}"; shift 2 ;;
    --style)      SUB_STYLE="${'$'}{2:-cinematic}"; shift 2 ;;
    --batch-size) BATCH_SIZE="${'$'}{2:-80}"; shift 2 ;;
    --font)       FONT_NAME="${'$'}{2:-Montserrat Medium}"; shift 2 ;;
    --keep-tmp)   KEEP_TMP=1; shift ;;
    *)            shift ;;
  esac
done

# Pastikan log notifikasi selalu ke stderr agar tidak mengotori command substitution $(...)
notify() {
  local title="${'$'}1"
  local body="${'$'}2"
  echo "[TermuxTube] ${'$'}title — ${'$'}body" >&2
  if command -v termux-notification >/dev/null 2>&1; then
    termux-notification --id "termuxtube-job" --title "${'$'}title" --content "${'$'}body" --ongoing || true
  fi
}

notify_done() {
  local title="${'$'}1"
  local body="${'$'}2"
  echo "[TermuxTube] ${'$'}title — ${'$'}body" >&2
  if command -v termux-notification >/dev/null 2>&1; then
    termux-notification --id "termuxtube-job" --title "${'$'}title" --content "${'$'}body" || true
  fi
}

cleanup() {
  local exit_code=${'$'}?
  if [ -n "${'$'}JOB_DIR" ] && [ -d "${'$'}JOB_DIR" ] && [ "${'$'}KEEP_TMP" -eq 0 ] && [ "${'$'}exit_code" -eq 0 ]; then
    rm -rf "${'$'}JOB_DIR"
    echo "[TermuxTube] Cache sementara dibersihkan: ${'$'}JOB_DIR" >&2
  fi
  if command -v termux-wake-unlock >/dev/null 2>&1; then
    termux-wake-unlock || true
  fi
}
trap cleanup EXIT INT TERM

if [ -z "${'$'}URL" ]; then
  INTERACTIVE_MODE=1
  read -r -p "Masukkan URL YouTube: " URL
fi

if [ -z "${'$'}MODE" ]; then
  INTERACTIVE_MODE=1
  echo "========================================================"
  echo "  TermuxTube Automation (Arabic Film & AI Subtitle)"
  echo "========================================================"
  echo "1) Video MP4 (Kualitas Terbaik)"
  echo "2) Audio MP3"
  echo "3) Video MP4 + Transkrip Asli (.srt)"
  echo "4) Transkrip + Terjemahan AI (Gemini - gemini-2.5-flash)"
  echo "5) Transkrip + Terjemahan AI (OpenAI / Groq)"
  echo "6) Full Otomatis: Video MP4 + Transkrip + AI + Hardsub ASS"
  echo "--------------------------------------------------------"
  read -r -p "Pilih mode [1-6]: " MODE
fi

# Pastikan direktori penyimpanan, tmp, dan font siap
if [ ! -d "${'$'}OUT_DIR" ]; then
  termux-setup-storage >/dev/null 2>&1 || true
  mkdir -p "${'$'}OUT_DIR"
fi
mkdir -p "${'$'}TMP_DIR" "${'$'}FONTS_DIR"

# Validasi utilitas wajib
for cmd in yt-dlp python3; do
  if ! command -v "${'$'}cmd" >/dev/null 2>&1; then
    echo "ERROR: Perintah '${'$'}cmd' tidak ditemukan. Jalankan Setup Dependensi terlebih dahulu." >&2
    notify_done "Dependensi Kurang" "${'$'}cmd belum terpasang di Termux."
    exit 1
  fi
done

if command -v termux-wake-lock >/dev/null 2>&1; then
  termux-wake-lock || true
fi

SAFE_TITLE="${'$'}(yt-dlp --get-title --no-playlist "${'$'}URL" 2>/dev/null | head -n1 | tr '/\\:*?"<>|' '_' | sed 's/[[:space:]]\+/ /g; s/^ //; s/ ${'$'}//' | cut -c1-80 || true)"
if [ -z "${'$'}SAFE_TITLE" ]; then
  SAFE_TITLE="youtube_${'$'}(date +%Y%m%d_%H%M%S)"
fi

JOB_DIR="${'$'}TMP_DIR/job_${'$'}(date +%s)_${'$'}${'$'}"
mkdir -p "${'$'}JOB_DIR"

detect_sub_lang() {
  local srt_path="${'$'}1"
  local base
  base="${'$'}(basename "${'$'}srt_path" .srt)"
  local lang="${'$'}{base#sub.}"
  if [ -z "${'$'}lang" ] || [ "${'$'}lang" = "${'$'}base" ]; then
    echo "ar"
  else
    echo "${'$'}lang"
  fi
}

download_video() {
  notify "Mengunduh Video MP4" "${'$'}SAFE_TITLE"
  yt-dlp -f "bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/bv*+ba/b" \
    --merge-output-format mp4 \
    --no-playlist \
    -o "${'$'}1" \
    "${'$'}URL" >&2
}

download_sub() {
  # Hilangkan spasi di SUB_LANGS jika ada input manual
  local langs="${'$'}{SUB_LANGS// /}"
  notify "Mengambil Transkrip (${'$'}langs)" "${'$'}SAFE_TITLE"

  rm -f "${'$'}JOB_DIR"/sub*.srt "${'$'}JOB_DIR"/sub*.vtt
  yt-dlp --skip-download \
    --write-subs --write-auto-subs \
    --sub-langs "${'$'}langs" \
    --sub-format "srt/vtt/best" \
    --convert-subs srt \
    --no-playlist \
    -o "${'$'}JOB_DIR/sub.%(ext)s" \
    "${'$'}URL" >&2

  # Pilih transkrip sesuai urutan prioritas pengguna (ar -> ar-orig -> ar-EG -> ar-SA -> en)
  local found=""
  local IFS=','
  for code in ${'$'}langs; do
    if [ -f "${'$'}JOB_DIR/sub.${'$'}code.srt" ]; then
      found="${'$'}JOB_DIR/sub.${'$'}code.srt"
      break
    fi
  done

  if [ -z "${'$'}found" ]; then
    found="${'$'}(find "${'$'}JOB_DIR" -maxdepth 1 -name "sub*.srt" | sort | head -n 1 || true)"
  fi

  if [ -z "${'$'}found" ]; then
    echo "ERROR: Tidak ditemukan transkrip SRT untuk bahasa '${'$'}langs'." >&2
    notify_done "Transkrip Gagal" "Subtitle (${'$'}langs) tidak tersedia untuk video ini."
    exit 1
  fi

  echo "[TermuxTube] Transkrip terpilih: ${'$'}(basename "${'$'}found")" >&2
  echo "${'$'}found"
}

translate_sub() {
  local in_srt="${'$'}1"
  local out_srt="${'$'}2"
  local prov="${'$'}3"
  local mdl="${'$'}4"

  notify "Menerjemahkan AI (${'$'}prov)" "Batch ${'$'}BATCH_SIZE • ${'$'}mdl"
  python3 "${'$'}BIN_DIR/translate_ai.py" \
    --input "${'$'}in_srt" \
    --output "${'$'}out_srt" \
    --provider "${'$'}prov" \
    --model "${'$'}mdl" \
    --batch-size "${'$'}BATCH_SIZE" >&2
}

choose_openai_or_groq() {
  if [ "${'$'}PROVIDER" = "gemini" ] || [ -z "${'$'}PROVIDER" ]; then
    if [ "${'$'}INTERACTIVE_MODE" -eq 1 ]; then
      echo "Pilih provider AI untuk Mode 5:" >&2
      echo "  1) OpenAI (gpt-4o-mini)" >&2
      echo "  2) Groq (llama-3.3-70b-versatile)" >&2
      read -r -p "Pilihan [1/2, default 1]: " PROV_CHOICE
      if [ "${'$'}{PROV_CHOICE:-1}" = "2" ]; then
        PROVIDER="groq"
        MODEL="llama-3.3-70b-versatile"
      else
        PROVIDER="openai"
        MODEL="gpt-4o-mini"
      fi
    else
      PROVIDER="openai"
      MODEL="gpt-4o-mini"
    fi
  fi
}

choose_subtitle_style() {
  if [ "${'$'}INTERACTIVE_MODE" -eq 1 ]; then
    echo "Pilih gaya subtitle hardsub ASS:" >&2
    echo "  1) cinematic (Tanpa outline, drop shadow halus tajam)" >&2
    echo "  2) outline   (Stroke hitam tipis, tanpa bayangan)" >&2
    echo "  3) box       (Kotak latar hitam transparan 55%)" >&2
    read -r -p "Pilihan [1-3, default 1]: " STYLE_CHOICE
    case "${'$'}{STYLE_CHOICE:-1}" in
      2) SUB_STYLE="outline" ;;
      3) SUB_STYLE="box" ;;
      *) SUB_STYLE="cinematic" ;;
    esac
  fi
}

escape_ffmpeg_path() {
  # Escape karakter khusus agar filter ass= FFmpeg tidak gagal
  printf '%s' "${'$'}1" | sed "s/\\\\/\\\\\\\\/g; s/:/\\\\:/g; s/'/\\\\'/g"
}

case "${'$'}MODE" in
  1)
    TARGET="${'$'}OUT_DIR/${'$'}SAFE_TITLE.mp4"
    download_video "${'$'}TARGET"
    notify_done "Selesai (MP4)" "Tersimpan: ${'$'}SAFE_TITLE.mp4"
    ;;

  2)
    notify "Mengunduh Audio MP3" "${'$'}SAFE_TITLE"
    yt-dlp -x --audio-format mp3 --audio-quality 0 \
      --no-playlist \
      -o "${'$'}OUT_DIR/${'$'}SAFE_TITLE.%(ext)s" \
      "${'$'}URL"
    notify_done "Selesai (MP3)" "Tersimpan: ${'$'}SAFE_TITLE.mp3"
    ;;

  3)
    TARGET_MP4="${'$'}OUT_DIR/${'$'}SAFE_TITLE.mp4"
    download_video "${'$'}TARGET_MP4"
    SRT_FILE="${'$'}(download_sub)"
    DETECTED_LANG="${'$'}(detect_sub_lang "${'$'}SRT_FILE")"
    cp "${'$'}SRT_FILE" "${'$'}OUT_DIR/${'$'}SAFE_TITLE.${'$'}DETECTED_LANG.srt"
    notify_done "Selesai (MP4 + SRT)" "${'$'}SAFE_TITLE.mp4 & .${'$'}DETECTED_LANG.srt"
    ;;

  4)
    SRT_FILE="${'$'}(download_sub)"
    DETECTED_LANG="${'$'}(detect_sub_lang "${'$'}SRT_FILE")"
    cp "${'$'}SRT_FILE" "${'$'}OUT_DIR/${'$'}SAFE_TITLE.${'$'}DETECTED_LANG.srt"
    OUT_ID_SRT="${'$'}OUT_DIR/${'$'}SAFE_TITLE.id.srt"
    translate_sub "${'$'}SRT_FILE" "${'$'}OUT_ID_SRT" "gemini" "${'$'}{MODEL:-gemini-2.5-flash}"
    notify_done "Selesai (Gemini SRT)" "${'$'}SAFE_TITLE.id.srt tersimpan."
    ;;

  5)
    choose_openai_or_groq
    SRT_FILE="${'$'}(download_sub)"
    DETECTED_LANG="${'$'}(detect_sub_lang "${'$'}SRT_FILE")"
    cp "${'$'}SRT_FILE" "${'$'}OUT_DIR/${'$'}SAFE_TITLE.${'$'}DETECTED_LANG.srt"
    OUT_ID_SRT="${'$'}OUT_DIR/${'$'}SAFE_TITLE.id.srt"
    translate_sub "${'$'}SRT_FILE" "${'$'}OUT_ID_SRT" "${'$'}PROVIDER" "${'$'}MODEL"
    notify_done "Selesai (${'$'}PROVIDER SRT)" "${'$'}SAFE_TITLE.id.srt tersimpan."
    ;;

  6)
    if ! command -v ffmpeg >/dev/null 2>&1; then
      echo "ERROR: ffmpeg belum terpasang. Jalankan: pkg install -y ffmpeg" >&2
      notify_done "FFmpeg Kurang" "Instal ffmpeg terlebih dahulu di Termux."
      exit 1
    fi

    choose_subtitle_style
    TMP_MP4="${'$'}JOB_DIR/source.mp4"
    download_video "${'$'}TMP_MP4"
    SRT_FILE="${'$'}(download_sub)"
    DETECTED_LANG="${'$'}(detect_sub_lang "${'$'}SRT_FILE")"
    ID_SRT="${'$'}JOB_DIR/translated.id.srt"
    translate_sub "${'$'}SRT_FILE" "${'$'}ID_SRT" "${'$'}PROVIDER" "${'$'}MODEL"

    ASS_FILE="${'$'}JOB_DIR/styled.ass"
    notify "Konversi ASS (${'$'}SUB_STYLE)" "Font: ${'$'}FONT_NAME"
    python3 "${'$'}BIN_DIR/srt_to_ass.py" \
      --input "${'$'}ID_SRT" \
      --output "${'$'}ASS_FILE" \
      --style "${'$'}SUB_STYLE" \
      --font "${'$'}FONT_NAME" \
      --size 50

    # Simpan juga file subtitle sumber, terjemahan SRT, dan ASS ke Download
    cp "${'$'}SRT_FILE" "${'$'}OUT_DIR/${'$'}SAFE_TITLE.${'$'}DETECTED_LANG.srt"
    cp "${'$'}ID_SRT" "${'$'}OUT_DIR/${'$'}SAFE_TITLE.id.srt"
    cp "${'$'}ASS_FILE" "${'$'}OUT_DIR/${'$'}SAFE_TITLE.id.ass"

    FINAL_MP4="${'$'}OUT_DIR/${'$'}SAFE_TITLE.hardsub.mp4"
    ASS_ESC="${'$'}(escape_ffmpeg_path "${'$'}ASS_FILE")"
    FONTS_ESC="${'$'}(escape_ffmpeg_path "${'$'}FONTS_DIR")"

    notify "Membakar Hardsub (FFmpeg)" "${'$'}SAFE_TITLE"
    ffmpeg -y -i "${'$'}TMP_MP4" \
      -vf "ass='${'$'}ASS_ESC':fontsdir='${'$'}FONTS_ESC'" \
      -c:v libx264 -preset medium -crf 20 \
      -c:a copy \
      -movflags +faststart \
      "${'$'}FINAL_MP4"

    # Pembersihan otomatis cache sementara opsi 6 agar penyimpanan HP tidak cepat penuh
    if [ "${'$'}INTERACTIVE_MODE" -eq 1 ] && [ "${'$'}KEEP_TMP" -eq 0 ]; then
      read -r -p "Bersihkan file sementara di ${'$'}JOB_DIR sekarang? [Y/n]: " CLEAN_ANS
      if [[ "${'$'}{CLEAN_ANS:-Y}" =~ ^[Nn]${'$'} ]]; then
        KEEP_TMP=1
      fi
    fi

    if [ "${'$'}KEEP_TMP" -eq 0 ]; then
      rm -rf "${'$'}JOB_DIR"
      echo "[TermuxTube] File sementara di ${'$'}JOB_DIR otomatis dihapus."
    fi

    notify_done "Selesai (Hardsub ASS)" "Tersimpan: ${'$'}SAFE_TITLE.hardsub.mp4"
    ;;

  *)
    echo "Mode tidak dikenal: ${'$'}MODE (gunakan 1-6)" >&2
    exit 1
    ;;
esac

echo ""
echo "Output disimpan di: ${'$'}OUT_DIR"
"""

  val TRANSLATE_AI_PY: String =
    """#!/usr/bin/env python3
import argparse
import os
import re
import sys
import time
from dataclasses import dataclass
from typing import List, Tuple

# Hapus karakter tak terlihat arah teks (bidi/LTR/RTL mark) dari transkrip Arab YouTube
BIDI_CONTROL_RE = re.compile(r"[\u200e\u200f\u202a-\u202e\u2066-\u2069\ufeff]")

SRT_BLOCK_RE = re.compile(
    r"^\s*(\d+)\s*\r?\n"
    r"(\d{2}:\d{2}:\d{2}[,\.]\d{3}\s*-->\s*\d{2}:\d{2}:\d{2}[,\.]\d{3}[^\r\n]*)\r?\n"
    r"(.*?)\s*$",
    re.DOTALL,
)

SRT_FIND_ALL_RE = re.compile(
    r"(?m)^(\d+)\s*\r?\n"
    r"(\d{2}:\d{2}:\d{2}[,\.]\d{3}\s*-->\s*\d{2}:\d{2}:\d{2}[,\.]\d{3}[^\r\n]*)\r?\n"
    r"([\s\S]*?)(?=\r?\n{2,}\d+\s*\r?\n\d{2}:\d{2}:\d{2}[,\.]\d{3}\s*-->|\Z)"
)


@dataclass
class SrtBlock:
    index: str
    timestamp: str
    text: str

    def format(self) -> str:
        return f"{self.index}\n{self.timestamp}\n{self.text.strip()}"


def sanitize_text(text: str) -> str:
    cleaned = BIDI_CONTROL_RE.sub("", text)
    lines = [ln.strip() for ln in cleaned.replace("\r\n", "\n").replace("\r", "\n").split("\n")]
    return "\n".join(ln for ln in lines if ln != "").strip()


def parse_srt(content: str) -> List[SrtBlock]:
    normalized = BIDI_CONTROL_RE.sub("", content.replace("\r\n", "\n").replace("\r", "\n"))
    raw_chunks = re.split(r"\n{2,}", normalized.strip())
    blocks: List[SrtBlock] = []
    for chunk in raw_chunks:
        chunk = chunk.strip()
        if not chunk:
            continue
        match = SRT_BLOCK_RE.match(chunk)
        if match:
            blocks.append(
                SrtBlock(
                    index=match.group(1).strip(),
                    timestamp=match.group(2).strip().replace(".", ","),
                    text=sanitize_text(match.group(3)),
                )
            )
    if blocks:
        return blocks

    # Fallback parser jika spasi antar-blok tidak standar
    for m in SRT_FIND_ALL_RE.finditer(normalized):
        blocks.append(
            SrtBlock(
                index=m.group(1).strip(),
                timestamp=m.group(2).strip().replace(".", ","),
                text=sanitize_text(m.group(3)),
            )
        )
    return blocks


def clean_ai_output(raw: str) -> str:
    text = BIDI_CONTROL_RE.sub("", raw.strip())
    # Buang pagar markdown (```srt ... ```) jika model tetap menyertakannya
    text = re.sub(r"```(?:srt|plaintext|text|markdown)?\s*\n?", "", text, flags=re.IGNORECASE)
    text = text.replace("```", "").strip()

    # Buang teks pembuka sebelum blok SRT pertama
    first_match = re.search(
        r"(?m)^\d+\s*\n\d{2}:\d{2}:\d{2}[,\.]\d{3}\s*-->", text
    )
    if first_match and first_match.start() > 0:
        text = text[first_match.start():]

    # Buang teks penutup non-SRT di akhir respons
    extracted = []
    for m in SRT_FIND_ALL_RE.finditer(text):
        idx = m.group(1).strip()
        ts = m.group(2).strip().replace(".", ",")
        body_lines = []
        for ln in m.group(3).splitlines():
            stripped = ln.strip()
            if not stripped:
                continue
            # Hentikan jika terdeteksi catatan penutup di akhir blok terakhir
            if re.match(r"^(Catatan|Note|Semoga|Terjemahan selesai|\[NEXT_CONTEXT)", stripped, re.I):
                break
            body_lines.append(stripped)
        body = "\n".join(body_lines).strip()
        extracted.append(f"{idx}\n{ts}\n{body}")

    return "\n\n".join(extracted).strip() if extracted else text.strip()


def build_prompt(
    batch: List[SrtBlock],
    prev_context: List[SrtBlock],
    next_context: List[SrtBlock],
) -> Tuple[str, str]:
    system_prompt = (
        "Kamu adalah penerjemah subtitle film dan video profesional khusus bahasa Arab "
        "ke Bahasa Indonesia.\n\n"
        "KEMAMPUAN SUMBER BAHASA ARAB:\n"
        "- Pahami secara akurat bahasa Arab baku (Fusha) maupun dialek sehari-hari (Ammiyah): "
        "Mesir (Masri), Syam/Levantine (Shami), Teluk (Khaleeji), Maghribi, dan campuran.\n"
        "- Terjemahkan idiom, ungkapan keagamaan, dan sapaan khas secara wajar sesuai konteks "
        "dan emosi adegan film (bukan literal/kaku). Contoh:\n"
        "  • 'Wallahi' -> 'Sumpah' / 'Demi Allah' (sesuai bobot adegan)\n"
        "  • 'Yalla' -> 'Ayo' / 'Buruan' / 'Yuk'\n"
        "  • 'Habibi / Ya Akhi / Ya Binti' -> sesuaikan tingkat keakraban ('Sayang', 'Bro', "
        "'Kawan', 'Nak', atau cukup panggil 'kamu' bila lebih natural)\n"
        "  • 'Inshallah / Mashallah / Khalas' -> 'Mudah-mudahan/Insyaallah', 'Luar biasa/Masyaallah', "
        "'Sudah/Cukup/Beres' sesuai situasi.\n\n"
        "STANDAR BAHASA INDONESIA & KETERBACAAN:\n"
        "- Gunakan Bahasa Indonesia sehari-hari yang natural, luwes, mengalir seperti dialog film asli.\n"
        "- Konsisten dalam pemilihan kata ganti (aku/kamu, saya/Anda, dia, mereka) sepanjang adegan.\n"
        "- Ringkas, padat, enak dibaca sekilas di layar (hindari kalimat bertele-tele).\n\n"
        "ATURAN OUTPUT WAJIB & KETAT:\n"
        "1. Nomor urut dan timestamp SRT TIDAK BOLEH diubah sedikit pun.\n"
        "2. Jumlah blok output HARUS SAMA PERSIS dengan jumlah blok pada [DATA SRT UTAMA].\n"
        "3. [PREV_CONTEXT] (maks. 3 blok sebelum) dan [NEXT_CONTEXT] (maks. 3 blok sesudah) "
        "HANYA untuk referensi kesinambungan makna dan DILARANG diterjemahkan atau dikeluarkan ulang.\n"
        "4. Jangan tulis teks pembuka, penjelasan, catatan, atau teks penutup.\n"
        "5. Jangan gunakan pagar markdown (seperti ```srt atau ```)."
    )

    prev_txt = "\n\n".join(b.format() for b in prev_context) if prev_context else "(tidak ada)"
    batch_txt = "\n\n".join(b.format() for b in batch)
    next_txt = "\n\n".join(b.format() for b in next_context) if next_context else "(tidak ada)"

    user_prompt = (
        f"[PREV_CONTEXT - REFERENSI MAKNA SAJA, JANGAN DITERJEMAHKAN]\n{prev_txt}\n\n"
        f"[DATA SRT UTAMA - TERJEMAHKAN TEPAT {len(batch)} BLOK BERIKUT]\n{batch_txt}\n\n"
        f"[NEXT_CONTEXT - REFERENSI MAKNA SAJA, JANGAN DITERJEMAHKAN]\n{next_txt}\n"
    )
    return system_prompt, user_prompt


def call_provider(
    provider: str,
    model: str,
    system_prompt: str,
    user_prompt: str,
) -> str:
    if provider == "gemini":
        api_key = os.environ.get("GEMINI_API_KEY", "").strip()
        if not api_key:
            raise RuntimeError("GEMINI_API_KEY belum disetel di environment / ~/.bashrc")
        from google import genai
        from google.genai import types

        client = genai.Client(api_key=api_key)
        response = client.models.generate_content(
            model=model,
            contents=user_prompt,
            config=types.GenerateContentConfig(
                system_instruction=system_prompt,
                temperature=0.3,
            ),
        )
        return response.text or ""

    if provider in ("openai", "groq"):
        from openai import OpenAI

        if provider == "groq":
            api_key = os.environ.get("GROQ_API_KEY", "").strip()
            if not api_key:
                raise RuntimeError("GROQ_API_KEY belum disetel di environment / ~/.bashrc")
            client = OpenAI(api_key=api_key, base_url="https://api.groq.com/openai/v1")
        else:
            api_key = os.environ.get("OPENAI_API_KEY", "").strip()
            if not api_key:
                raise RuntimeError("OPENAI_API_KEY belum disetel di environment / ~/.bashrc")
            client = OpenAI(api_key=api_key)

        completion = client.chat.completions.create(
            model=model,
            temperature=0.3,
            messages=[
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": user_prompt},
            ],
        )
        return completion.choices[0].message.content or ""

    raise ValueError(f"Provider tidak didukung: {provider}")


def translate_batch_with_retry(
    batch: List[SrtBlock],
    prev_context: List[SrtBlock],
    next_context: List[SrtBlock],
    provider: str,
    model: str,
    max_retries: int = 3,
) -> List[SrtBlock]:
    # Pastikan konteks sliding window maksimal 3 blok sebelum & 3 blok sesudah
    prev_ctx = prev_context[-3:]
    next_ctx = next_context[:3]
    system_prompt, user_prompt = build_prompt(batch, prev_ctx, next_ctx)
    last_err = None

    for attempt in range(1, max_retries + 1):
        try:
            raw = call_provider(provider, model, system_prompt, user_prompt)
            cleaned = clean_ai_output(raw)
            parsed = parse_srt(cleaned)

            if len(parsed) != len(batch):
                raise ValueError(
                    f"Jumlah blok tidak cocok (diharapkan {len(batch)}, diterima {len(parsed)})"
                )

            # Paksa nomor urut & timestamp asli agar 100% sinkron
            fixed: List[SrtBlock] = []
            for orig, trans in zip(batch, parsed):
                fixed.append(
                    SrtBlock(
                        index=orig.index,
                        timestamp=orig.timestamp,
                        text=trans.text.strip() or orig.text,
                    )
                )
            return fixed
        except Exception as exc:
            last_err = exc
            # Exponential backoff: 2s, 4s, 8s
            wait_sec = 2 ** attempt
            print(
                f"  [Retry {attempt}/{max_retries}] Gagal: {exc}. Menunggu {wait_sec}s...",
                file=sys.stderr,
            )
            time.sleep(wait_sec)

    # Fallback: pecah batch menjadi 2 sub-batch rekursif jika gagal validasi blok
    if len(batch) > 10:
        mid = len(batch) // 2
        print(
            f"  [Fallback] Memecah batch {len(batch)} -> {mid} + {len(batch) - mid}",
            file=sys.stderr,
        )
        left = translate_batch_with_retry(
            batch[:mid], prev_ctx, batch[mid:mid + 3], provider, model, max_retries=2
        )
        right = translate_batch_with_retry(
            batch[mid:], batch[max(0, mid - 3):mid], next_ctx, provider, model, max_retries=2
        )
        return left + right

    raise RuntimeError(f"Terjemahan batch gagal setelah retry: {last_err}")


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Terjemahkan subtitle SRT Arab/asing ke Bahasa Indonesia natural via AI."
    )
    parser.add_argument("--input", "-i", required=True, help="File .srt sumber")
    parser.add_argument("--output", "-o", required=True, help="File .srt hasil terjemahan")
    parser.add_argument("--provider", default="gemini", choices=["gemini", "openai", "groq"])
    parser.add_argument("--model", default="gemini-2.5-flash")
    parser.add_argument("--batch-size", type=int, default=80)
    args = parser.parse_args()

    with open(args.input, "r", encoding="utf-8", errors="replace") as f:
        source_blocks = parse_srt(f.read())

    if not source_blocks:
        print("ERROR: File SRT kosong atau format tidak dikenali.", file=sys.stderr)
        sys.exit(1)

    total = len(source_blocks)
    batch_size = max(10, min(200, args.batch_size))
    translated_all: List[SrtBlock] = []

    print(
        f"[translate_ai] Total {total} blok | Provider={args.provider} | "
        f"Model={args.model} | BATCH_SIZE={batch_size} | SlidingWindow=3/3 (Arabic-ID)"
    )

    for start in range(0, total, batch_size):
        end = min(start + batch_size, total)
        batch = source_blocks[start:end]
        prev_context = source_blocks[max(0, start - 3):start]
        next_context = source_blocks[end:min(total, end + 3)]

        print(
            f"-> Batch {start + 1}-{end}/{total} "
            f"(prev_ctx={len(prev_context)}, next_ctx={len(next_context)})"
        )
        translated_batch = translate_batch_with_retry(
            batch=batch,
            prev_context=prev_context,
            next_context=next_context,
            provider=args.provider,
            model=args.model,
        )
        translated_all.extend(translated_batch)

    if len(translated_all) != total:
        print(
            f"ERROR: Validasi akhir gagal ({len(translated_all)} != {total}).",
            file=sys.stderr,
        )
        sys.exit(1)

    with open(args.output, "w", encoding="utf-8") as f:
        f.write("\n\n".join(b.format() for b in translated_all) + "\n")

    print(f"[translate_ai] Selesai! {len(translated_all)} blok tersimpan ke {args.output}")


if __name__ == "__main__":
    main()
"""

  val SRT_TO_ASS_PY: String =
    """#!/usr/bin/env python3
import argparse
import re
import sys
from typing import List, Tuple

BIDI_CONTROL_RE = re.compile(r"[\u200e\u200f\u202a-\u202e\u2066-\u2069\ufeff]")

SRT_BLOCK_RE = re.compile(
    r"^\s*\d+\s*\r?\n"
    r"(\d{2}:\d{2}:\d{2}[,\.]\d{3})\s*-->\s*(\d{2}:\d{2}:\d{2}[,\.]\d{3})[^\r\n]*\r?\n"
    r"(.*?)\s*$",
    re.DOTALL,
)

# Standar visual profesional (PlayRes 1920x1080, ScaledBorderAndShadow: yes)
# PrimaryColour: putih gading #F5F5F5 -> &H00F5F5F5 (format ASS: &HAABBGGRR)
STYLE_PRESETS = {
    "cinematic": {
        # Tanpa outline, drop shadow hitam halus.
        # JANGAN gunakan {\blur2} agar tepi huruf utama tetap tajam; pakai {\be0}.
        "border_style": 1,
        "outline": 0,
        "shadow": 3,
        "outline_colour": "&H00000000",
        "back_colour": "&H40000000",
        "override_prefix": r"{\be0}",
    },
    "outline": {
        # Stroke/Outline hitam tipis, tanpa bayangan.
        "border_style": 1,
        "outline": 2,
        "shadow": 0,
        "outline_colour": "&H00000000",
        "back_colour": "&H00000000",
        "override_prefix": "",
    },
    "box": {
        # BorderStyle=3 pada libass membaca warna kotak dari OutlineColour (bukan hanya BackColour).
        # Transparan 55% hitam -> &H73000000 (alpha ASS terbalik: 0x73 ~= 45% transparan).
        "border_style": 3,
        "outline": 10,
        "shadow": 0,
        "outline_colour": "&H73000000",
        "back_colour": "&H73000000",
        "override_prefix": "",
    },
}


def srt_time_to_ass(t: str) -> str:
    t = t.strip().replace(",", ".")
    hms, ms = t.split(".")
    h, m, s = hms.split(":")
    centiseconds = int(ms[:2].ljust(2, "0"))
    return f"{int(h)}:{int(m):02d}:{int(s):02d}.{centiseconds:02d}"


def escape_ass_text(text: str) -> str:
    text = BIDI_CONTROL_RE.sub("", text)
    text = text.replace("\r\n", "\n").replace("\r", "\n").strip()
    # Hapus tag HTML SRT (mis. <i>, <font>) dan netralkan kurung kurawal liar
    text = re.sub(r"<[^>]+>", "", text)
    text = text.replace("{", "｛").replace("}", "｝")
    return text.replace("\n", r"\N")


def parse_srt(content: str) -> List[Tuple[str, str, str]]:
    normalized = BIDI_CONTROL_RE.sub("", content.replace("\r\n", "\n").replace("\r", "\n"))
    chunks = re.split(r"\n{2,}", normalized.strip())
    events: List[Tuple[str, str, str]] = []
    for chunk in chunks:
        match = SRT_BLOCK_RE.match(chunk.strip())
        if match:
            start = srt_time_to_ass(match.group(1))
            end = srt_time_to_ass(match.group(2))
            text = escape_ass_text(match.group(3))
            if text:
                events.append((start, end, text))
    return events


def build_ass(
    events: List[Tuple[str, str, str]],
    style_name: str,
    font_name: str,
    font_size: int = 50,
) -> str:
    preset = STYLE_PRESETS.get(style_name, STYLE_PRESETS["cinematic"])
    override_prefix = preset["override_prefix"]
    # Safe margin kiri & kanan minimal 10% (192 px pada 1920 px)
    # Alignment: 2 (Bottom Center), MarginV: 115 (10%-15% bottom safe zone)
    # Bold: 0, PrimaryColour: &H00F5F5F5 (#F5F5F5 putih gading)
    header = (
        "[Script Info]\n"
        "Title: TermuxTube Styled Subtitle\n"
        "ScriptType: v4.00+\n"
        "WrapStyle: 0\n"
        "PlayResX: 1920\n"
        "PlayResY: 1080\n"
        "ScaledBorderAndShadow: yes\n\n"
        "[V4+ Styles]\n"
        "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, "
        "OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, "
        "ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, "
        "Alignment, MarginL, MarginR, MarginV, Encoding\n"
        f"Style: Default,{font_name},{font_size},&H00F5F5F5,&H00F5F5F5,"
        f"{preset['outline_colour']},{preset['back_colour']},0,0,0,0,"
        f"100,100,0,0,{preset['border_style']},{preset['outline']},{preset['shadow']},"
        "2,192,192,115,1\n\n"
        "[Events]\n"
        "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
    )
    lines = [
        f"Dialogue: 0,{s},{e},Default,,0,0,0,,{override_prefix}{txt}"
        for s, e, txt in events
    ]
    return header + "\n".join(lines) + "\n"


def main() -> None:
    parser = argparse.ArgumentParser(description="Konversi SRT ke ASS profesional 1080p.")
    parser.add_argument("--input", "-i", required=True, help="Input file .srt")
    parser.add_argument("--output", "-o", required=True, help="Output file .ass")
    parser.add_argument("--style", default="cinematic", choices=["cinematic", "outline", "box"])
    parser.add_argument(
        "--font",
        default="Montserrat Medium",
        help="Nama font di ~/fonts/ (fallback: Netflix Sans / Proxima Nova)",
    )
    parser.add_argument("--size", type=int, default=50, help="Ukuran font (45-55 px)")
    args = parser.parse_args()

    safe_size = max(45, min(55, args.size))

    with open(args.input, "r", encoding="utf-8", errors="replace") as f:
        events = parse_srt(f.read())

    if not events:
        print("ERROR: Tidak ada blok dialog valid pada SRT.", file=sys.stderr)
        sys.exit(1)

    ass_content = build_ass(events, args.style, args.font, safe_size)
    with open(args.output, "w", encoding="utf-8") as f:
        f.write(ass_content)

    print(
        f"[srt_to_ass] Selesai! {len(events)} dialog | style={args.style} | "
        f"font='{args.font}' {safe_size}px -> {args.output}"
    )


if __name__ == "__main__":
    main()
"""

  val ALL_SCRIPTS: List<TermuxBackendScript> =
    listOf(
      TermuxBackendScript(
        fileName = "termux-url-opener",
        remotePath = "~/bin/termux-url-opener",
        language = "Bash",
        summary = "Prioritas ar,ar-orig,ar-EG,ar-SA,en, stderr log fix, auto-cleanup tmp Mode 6.",
        content = TERMUX_URL_OPENER,
      ),
      TermuxBackendScript(
        fileName = "translate_ai.py",
        remotePath = "~/bin/translate_ai.py",
        language = "Python",
        summary = "Khusus film Arab (Fusha/Ammiyah), sliding window 3/3, exponential backoff, strip bidi.",
        content = TRANSLATE_AI_PY,
      ),
      TermuxBackendScript(
        fileName = "srt_to_ass.py",
        remotePath = "~/bin/srt_to_ass.py",
        language = "Python",
        summary = "1080p ASS sharp cinematic ({\\be0}), outline 2px, & libass box &H73000000 OutlineColour.",
        content = SRT_TO_ASS_PY,
      ),
    )
}
