#!/usr/bin/env python3
"""Ubah SRT Indonesia jadi ASS yang ukurannya mengikuti videonya.

Versi lama selalu menulis PlayRes 1920x1080 dengan font 50 dan margin 192.
Untuk film Arab lama yang 480p atau 4:3 itu masih kira-kira benar karena
libass menskalakannya, tapi untuk video potret hasilnya salah bentuk:
barisnya dirancang untuk layar lebar, jadi font-nya mengecil sampai tidak
terbaca.  Di sini ukuran tampil video dibaca lebih dulu, lalu font, margin,
dan panjang baris dihitung dari sana.

"Ukuran tampil" bukan sekadar lebar dan tinggi stream.  Video yang direkam
tegak sering tersimpan mendatar dengan penanda rotasi, dan video lama bisa
punya piksel yang tidak bujur sangkar.  Keduanya diperhitungkan, karena
itulah bentuk yang benar-benar dilihat penonton.

Tiga gaya lamanya dipertahankan apa adanya, termasuk detail libass yang
sudah benar di sana dan sering salah di tempat lain: warna kotak dibaca dari
``OutlineColour`` saat ``BorderStyle=3``, dan tidak ada blur yang mengaburkan
tepi huruf.  Yang sekarang ikut menyesuaikan hanya ketebalannya, supaya
outline di 480p tidak setebal di 1080p.

Font bawaannya Montserrat, yang memang disebarkan aplikasi ke ``~/fonts/``.
"""

from __future__ import annotations

TT_SCRIPTS_VERSION = "2.2.0"

import argparse
import json
import os
import re
import subprocess
import sys
from dataclasses import dataclass

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from tt_subtitles import Cue, line_chars_for, read_srt, strip_bidi, wrap_text  # noqa: E402

DEFAULT_FONT = "Montserrat"

STYLE_PRESETS = {
    "cinematic": {
        # Tanpa outline, bayangan hitam halus.  {\be0} menjaga tepi huruf
        # tetap tajam; blur akan membuat subtitle terlihat kotor.
        "border_style": 1, "outline_ratio": 0.0, "shadow_ratio": 0.06,
        "outline_colour": "&H00000000", "back_colour": "&H40000000",
        "override_prefix": r"{\be0}",
    },
    "outline": {
        "border_style": 1, "outline_ratio": 0.04, "shadow_ratio": 0.0,
        "outline_colour": "&H00000000", "back_colour": "&H00000000",
        "override_prefix": "",
    },
    "box": {
        # BorderStyle=3: libass membaca warna kotak dari OutlineColour.
        # &H73... itu hitam yang cukup pekat untuk dibaca di adegan terang
        # tanpa menutup gambarnya, dan outline di sini adalah bantalan kotak.
        "border_style": 3, "outline_ratio": 0.20, "shadow_ratio": 0.0,
        "outline_colour": "&H73000000", "back_colour": "&H73000000",
        "override_prefix": "",
    },
}


@dataclass
class Layout:
    width: int
    height: int
    font_size: int
    margin_l: int
    margin_r: int
    margin_v: int
    line_chars: int

    @property
    def orientation(self) -> str:
        if self.width > self.height:
            return "landscape"
        return "portrait" if self.height > self.width else "square"


def layout_for(width: int, height: int, font_size: int | None = None) -> Layout:
    """Hitung font dan margin untuk satu bentuk video.

    Font dibatasi dari dua arah.  Tinggi menentukan ukuran yang nyaman
    (sekitar 4,8% tinggi, yang di 1080p menghasilkan 52 seperti versi lama),
    sedangkan lebar menentukan ukuran terbesar yang masih memuat satu baris
    penuh.  Di layar lebar batas tinggilah yang menang; di potret batas lebar
    yang menang, dan karena baris potret juga lebih pendek, hurufnya jadi
    relatif lebih besar terhadap lebar layar.  Itulah yang diinginkan: HP
    yang dipegang tegak butuh huruf yang lebih besar, bukan baris yang sama
    panjangnya dalam huruf kecil.
    """
    width, height = max(1, int(width)), max(1, int(height))
    line_chars = line_chars_for(width, height)
    aspect = width / height
    # Margin samping 10% itu zona aman televisi.  Di potret, 10% dari layar
    # yang sudah sempit hanya membuang ruang baca.
    margin = round(width * (0.10 if aspect >= 1.2 else 0.05))
    margin_v = round(height * (0.10 if aspect >= 1.2 else 0.08))
    if font_size is None:
        by_height = height * 0.048
        # Lebar rata-rata satu karakter Montserrat kira-kira setengah ukuran
        # font-nya untuk teks Indonesia huruf besar-kecil.
        by_width = (width - 2 * margin) / (line_chars * 0.50)
        font_size = round(min(by_height, by_width))
    return Layout(width, height, max(12, int(font_size)), margin, margin,
                  margin_v, line_chars)


# --------------------------------------------------------------------------- #
# Membaca ukuran video
# --------------------------------------------------------------------------- #

def _ratio(value) -> float:
    try:
        num, den = str(value).replace(":", "/").split("/")
        return float(num) / float(den) if float(den) else 1.0
    except (ValueError, ZeroDivisionError):
        return 1.0


def display_size(width: int, height: int, rotation: int = 0,
                 sample_aspect: float = 1.0) -> tuple[int, int]:
    shown_width = round(width * sample_aspect) if sample_aspect > 0 else width
    if abs(int(rotation)) % 180 == 90:
        return height, shown_width
    return shown_width, height


def rotation_from_stream(stream: dict) -> int:
    """Rotasi dari side_data (cara baru) atau tag ``rotate`` (cara lama)."""
    for side in stream.get("side_data_list") or []:
        if "rotation" in side:
            try:
                return int(round(float(side["rotation"])))
            except (TypeError, ValueError):
                pass
    tags = stream.get("tags") or {}
    try:
        return int(round(float(tags.get("rotate", 0))))
    except (TypeError, ValueError):
        return 0


def size_from_ffprobe(data: dict) -> tuple[int, int]:
    streams = [s for s in (data.get("streams") or [])
               if s.get("codec_type") == "video" and s.get("width")]
    if not streams:
        raise ValueError("ffprobe tidak menemukan stream video.")
    # Stream terbesar: sampul tertanam juga berjenis video, dan biasanya kecil.
    stream = max(streams, key=lambda s: int(s["width"]) * int(s.get("height") or 0))
    return display_size(int(stream["width"]), int(stream["height"]),
                        rotation_from_stream(stream),
                        _ratio(stream.get("sample_aspect_ratio") or "1:1"))


def probe_video(path: str) -> tuple[int, int]:
    result = subprocess.run(
        ["ffprobe", "-v", "error", "-show_streams", "-of", "json", path],
        capture_output=True, text=True, timeout=60, check=False)
    if result.returncode != 0:
        raise ValueError(f"ffprobe gagal membaca {path}: {result.stderr.strip()[:200]}")
    return size_from_ffprobe(json.loads(result.stdout))


# --------------------------------------------------------------------------- #
# ASS
# --------------------------------------------------------------------------- #

def ass_time(ms: int) -> str:
    ms = max(0, int(ms))
    centiseconds = (ms % 1000) // 10
    seconds = ms // 1000
    return f"{seconds // 3600}:{(seconds // 60) % 60:02d}:{seconds % 60:02d}.{centiseconds:02d}"


def escape_ass_text(text: str) -> str:
    text = re.sub(r"<[^>]+>", "", strip_bidi(text)).strip()
    # Kurung kurawal di dialog akan dibaca libass sebagai perintah gaya.
    text = text.replace("{", "｛").replace("}", "｝")
    return text.replace("\n", r"\N")


def normalize_font(name: str | None) -> str:
    name = (name or "").strip()
    if not name or name.lower() == "montserrat medium":
        return DEFAULT_FONT
    return name


def build_ass(cues: list[Cue], layout: Layout, style_name: str = "cinematic",
              font_name: str = DEFAULT_FONT) -> str:
    preset = STYLE_PRESETS.get(style_name, STYLE_PRESETS["cinematic"])
    outline = round(layout.font_size * preset["outline_ratio"])
    shadow = round(layout.font_size * preset["shadow_ratio"])
    if preset["outline_ratio"] and outline < 1:
        outline = 1
    if preset["shadow_ratio"] and shadow < 1:
        shadow = 1
    header = (
        "[Script Info]\n"
        "Title: TermuxTube Styled Subtitle\n"
        "ScriptType: v4.00+\n"
        "WrapStyle: 0\n"
        f"PlayResX: {layout.width}\n"
        f"PlayResY: {layout.height}\n"
        "ScaledBorderAndShadow: yes\n\n"
        "[V4+ Styles]\n"
        "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, "
        "OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, "
        "ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, "
        "Alignment, MarginL, MarginR, MarginV, Encoding\n"
        # &H00F5F5F5 = putih gading #F5F5F5, lebih lembut daripada putih murni.
        f"Style: Default,{normalize_font(font_name)},{layout.font_size},"
        f"&H00F5F5F5,&H00F5F5F5,{preset['outline_colour']},"
        f"{preset['back_colour']},0,0,0,0,100,100,0,0,"
        f"{preset['border_style']},{outline},{shadow},2,"
        f"{layout.margin_l},{layout.margin_r},{layout.margin_v},1\n\n"
        "[Events]\n"
        "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, "
        "Effect, Text\n"
    )
    lines = []
    for cue in cues:
        # Dibungkus ulang di sini, bukan dipercaya dari SRT: ukuran video yang
        # sebenarnya baru diketahui sekarang, sedangkan terjemahan mungkin
        # hanya tahu perkiraan dari info-json.
        text = escape_ass_text(wrap_text(cue.plain, layout.line_chars))
        if text:
            lines.append(
                f"Dialogue: 0,{ass_time(cue.start_ms)},{ass_time(cue.end_ms)},"
                f"Default,,0,0,0,,{preset['override_prefix']}{text}")
    return header + "\n".join(lines) + "\n"


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description="Konversi SRT ke ASS sesuai videonya.")
    p.add_argument("--input", "-i", required=True)
    p.add_argument("--output", "-o", required=True)
    p.add_argument("--style", default="cinematic", choices=sorted(STYLE_PRESETS))
    p.add_argument("--font", default=DEFAULT_FONT)
    p.add_argument("--size", type=int, default=None,
                   help="Paksa ukuran font; tanpa ini dihitung dari video")
    p.add_argument("--video", default=None, help="Video untuk di-probe ffprobe")
    p.add_argument("--width", type=int, default=None)
    p.add_argument("--height", type=int, default=None)
    p.add_argument("--rotation", type=int, default=0)
    args = p.parse_args(argv)

    cues = read_srt(args.input)
    if not cues:
        print("[srt_to_ass] Tidak ada dialog valid pada SRT.", file=sys.stderr)
        return 1
    if args.width and args.height:
        width, height = display_size(args.width, args.height, args.rotation)
    elif args.video:
        try:
            width, height = probe_video(args.video)
        except (OSError, ValueError, subprocess.SubprocessError) as exc:
            print(f"[srt_to_ass] {exc} Memakai 1920x1080.", file=sys.stderr)
            width, height = 1920, 1080
    else:
        width, height = 1920, 1080

    layout = layout_for(width, height, args.size)
    with open(args.output, "w", encoding="utf-8") as f:
        f.write(build_ass(cues, layout, args.style, args.font))
    print(f"[srt_to_ass] {len(cues)} dialog | {layout.orientation} "
          f"{width}x{height} | style={args.style} | "
          f"font {normalize_font(args.font)} {layout.font_size}px | "
          f"margin {layout.margin_l}/{layout.margin_v} | "
          f"{layout.line_chars} karakter/baris -> {args.output}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
