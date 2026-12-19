#!/usr/bin/env python3
"""Timing dan QC subtitle: ubah transkrip YouTube jadi cue yang layak tonton.

Prinsip yang memegang seluruh file ini: **awal cue adalah awal ucapan**.
Subtitle yang muncul sebelum orangnya bicara (spoiler) atau sesudahnya
(tertinggal) terasa salah walaupun terjemahannya bagus.  Jadi QC di sini
tidak pernah menggeser ``start``; yang boleh berubah hanya ``end``, dan itu
pun hanya dipanjangkan untuk waktu baca sampai sebelum cue berikutnya, atau
dipendekkan supaya tidak tumpang tindih.

Tiga sumber, tiga perlakuan, karena menyamaratakan ketiganya justru merusak:

* Auto-caption ``json3`` membawa waktu per kata.  Itu bahan terbaik yang
  YouTube berikan, jadi cue-nya dipotong ulang dari nol berdasarkan jeda
  ucapan, tanda baca, dan batas keterbacaan.  Cue bawaan YouTube tidak
  dipertahankan sama sekali.
* Subtitle manual sudah ditiming manusia.  Timingnya dipertahankan persis;
  yang dirapikan hanya duplikat persis dan tumpang tindih.
* SRT otomatis bergulir adalah cadangan terburuk: baris yang sama muncul
  lagi di cue berikutnya.  Pengulangannya dibuang lebih dulu, sisa
  potongannya diperlakukan seperti aliran kata, lalu dipotong ulang dengan
  mesin yang sama seperti json3.

Batas keterbacaan mengikuti praktik subtitle dewasa yang umum: durasi
minimum sekitar 5/6 detik, maksimum 7 detik, jeda antar-cue minimal 80 ms
(supaya mata sadar cue berganti), maksimal 2 baris, dan target 20 karakter
per detik.  CPS adalah *target*, bukan hukum: orang yang bicara sangat cepat
memang tidak bisa ditampilkan pada 20 CPS tanpa memotong kata, jadi
pemotongan cue mengutamakan jeda dan kalimat, lalu QC terjemahan yang
meminta teksnya dipadatkan.

Yang tidak bisa diperbaiki file ini: auto-caption yang salah dengar.  Timing
yang rapi tidak membuat transkrip Arab yang keliru jadi benar.
"""

from __future__ import annotations

TT_SCRIPTS_VERSION = "2.1.0"

import argparse
import json
import math
import re
import sys
from dataclasses import dataclass

MIN_DURATION_MS = 833      # ~0,83 detik
MAX_DURATION_MS = 7000
MIN_GAP_MS = 80
MAX_CPS = 20.0
MAX_LINES = 2

# Karakter pengendali arah teks dari transkrip Arab; membingungkan parser dan
# ikut tercetak sebagai kotak di sebagian pemutar.
BIDI_CONTROL_RE = re.compile("[\u200e\u200f\u202a-\u202e\u2066-\u2069\ufeff]")
SRT_TIME_RE = re.compile(
    r"(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})\s*-->\s*"
    r"(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})"
)
HTML_TAG_RE = re.compile(r"<[^>]+>")

_SENTENCE_END = ".!?؟…"
_CLAUSE_END = ",،;:—–"
_CLOSERS = "\"'”’)»]}"
# Kata yang jelek ditinggal di ujung baris: pembaca terpaksa melompat untuk
# menyelesaikan frasanya.
_NO_LINE_END = {
    "di", "ke", "dari", "yang", "untuk", "dengan", "pada", "dan", "atau",
    "tapi", "tetapi", "karena", "agar", "supaya", "adalah", "ialah", "si",
    "sang", "para", "sebuah", "oleh", "dalam", "atas", "antara", "hingga",
    "sampai", "seperti", "bahwa", "jika", "kalau", "ketika", "saat", "akan",
    "telah", "sudah", "tidak", "bukan", "jangan", "harus", "bisa", "dapat",
}


@dataclass
class Cue:
    start_ms: int
    end_ms: int
    text: str

    @property
    def duration_ms(self) -> int:
        return self.end_ms - self.start_ms

    @property
    def plain(self) -> str:
        """Teks satu baris, tanpa tag, untuk dikirim ke AI atau dibandingkan."""
        return " ".join(HTML_TAG_RE.sub("", self.text).split())


@dataclass
class Word:
    start_ms: int
    end_ms: int
    text: str


# --------------------------------------------------------------------------- #
# Dasar SRT
# --------------------------------------------------------------------------- #

def strip_bidi(text: str) -> str:
    return BIDI_CONTROL_RE.sub("", text or "")


def parse_srt(content: str) -> list[Cue]:
    """Parse SRT yang rapi maupun yang spasinya berantakan."""
    text = strip_bidi(content).replace("\r\n", "\n").replace("\r", "\n")
    cues: list[Cue] = []
    matches = list(SRT_TIME_RE.finditer(text))
    for i, m in enumerate(matches):
        g = m.groups()
        start = _to_ms(g[0], g[1], g[2], g[3])
        end = _to_ms(g[4], g[5], g[6], g[7])
        body_start = text.find("\n", m.end())
        if body_start == -1:
            continue
        body_end = matches[i + 1].start() if i + 1 < len(matches) else len(text)
        body = text[body_start + 1:body_end]
        lines = [ln.strip() for ln in body.split("\n")]
        # Buang baris kosong dan nomor urut cue berikutnya yang ikut terbawa.
        while lines and not lines[0]:
            lines.pop(0)
        while lines and (not lines[-1] or lines[-1].isdigit()):
            lines.pop()
        joined = "\n".join(ln for ln in lines if ln).strip()
        if joined and end > start:
            cues.append(Cue(start, end, joined))
    return cues


def _to_ms(h: str, m: str, s: str, ms: str) -> int:
    return ((int(h) * 60 + int(m)) * 60 + int(s)) * 1000 + int(ms.ljust(3, "0"))


def format_timestamp(ms: int) -> str:
    ms = max(0, int(ms))
    h, rest = divmod(ms, 3_600_000)
    m, rest = divmod(rest, 60_000)
    s, milli = divmod(rest, 1000)
    return f"{h:02d}:{m:02d}:{s:02d},{milli:03d}"


def format_srt(cues: list[Cue]) -> str:
    blocks = [
        f"{i}\n{format_timestamp(c.start_ms)} --> {format_timestamp(c.end_ms)}\n"
        f"{c.text.strip()}"
        for i, c in enumerate(cues, 1)
        if c.text.strip()
    ]
    return "\n\n".join(blocks) + ("\n" if blocks else "")


def read_srt(path: str) -> list[Cue]:
    with open(path, encoding="utf-8", errors="replace") as f:
        return parse_srt(f.read())


def write_srt(path: str, cues: list[Cue]) -> None:
    with open(path, "w", encoding="utf-8") as f:
        f.write(format_srt(cues))


def is_valid_srt(path: str) -> bool:
    try:
        cues = read_srt(path)
    except OSError:
        return False
    return bool(cues) and all(c.end_ms > c.start_ms and c.plain for c in cues)


# --------------------------------------------------------------------------- #
# Keterbacaan
# --------------------------------------------------------------------------- #

def line_chars_for(width: int | None = None, height: int | None = None) -> int:
    """Panjang baris yang muat, menurut bentuk videonya.

    42 karakter adalah patokan 16:9.  Video potret jauh lebih sempit, dan
    memaksakan 42 karakter di sana berarti font-nya yang harus mengecil
    sampai tidak terbaca; lebih baik barisnya yang pendek.
    """
    if not width or not height:
        return 42
    aspect = width / height
    if aspect >= 1.6:
        return 42
    if aspect >= 1.2:
        return 38        # 4:3
    if aspect >= 0.9:
        return 34        # bujur sangkar
    if aspect >= 0.65:
        return 30
    return 27            # 9:16 dan lebih sempit


def visible_len(text: str) -> int:
    return len(" ".join(HTML_TAG_RE.sub("", text).split()))


def cps(cue: Cue) -> float:
    if cue.duration_ms <= 0:
        return float("inf")
    return visible_len(cue.text) * 1000.0 / cue.duration_ms


def _last_significant(text: str) -> str:
    stripped = text.strip().rstrip(_CLOSERS)
    return stripped[-1] if stripped else ""


def wrap_text(text: str, max_line_chars: int = 42, max_lines: int = MAX_LINES) -> str:
    """Pecah jadi maksimal 2 baris seimbang, di batas frasa yang alami.

    Bukan sekadar mengisi baris pertama sampai penuh: pemutar menampilkan
    keduanya sekaligus, jadi yang dicari adalah keseimbangan panjang,
    bonus untuk memotong sesudah tanda baca, dan hukuman untuk meninggalkan
    kata depan di ujung baris.  Teks yang memang tidak muat tetap
    dikembalikan 2 baris (barisnya kepanjangan) supaya QC bisa melihat dan
    memadatkannya, bukan diam-diam jadi 3 baris.
    """
    flat = " ".join(strip_bidi(text).split())
    if not flat or len(flat) <= max_line_chars or max_lines < 2:
        return flat
    words = flat.split(" ")
    if len(words) == 1:
        return flat

    best: tuple[float, int] | None = None
    for i in range(1, len(words)):
        left, right = " ".join(words[:i]), " ".join(words[i:])
        cost = abs(len(left) - len(right)) * 0.35
        cost += max(0, len(left) - max_line_chars) * 12
        cost += max(0, len(right) - max_line_chars) * 12
        last = _last_significant(left)
        if last and last in _SENTENCE_END:
            cost -= 9
        elif last and last in _CLAUSE_END:
            cost -= 7
        if words[i - 1].strip(_CLOSERS + ".,").lower() in _NO_LINE_END:
            cost += 9
        if i == 1 or i == len(words) - 1:
            cost += 5          # kata yatim di satu baris
        if best is None or cost < best[0]:
            best = (cost, i)
    assert best is not None
    i = best[1]
    return " ".join(words[:i]) + "\n" + " ".join(words[i:])


@dataclass
class QCIssue:
    index: int          # 0-based di daftar cue
    kind: str           # cps | lines | line_length | duration_short | duration_long | gap
    detail: str
    cps: float = 0.0


def check_cues(cues: list[Cue], max_line_chars: int = 42,
               max_cps: float = MAX_CPS) -> list[QCIssue]:
    issues: list[QCIssue] = []
    for i, cue in enumerate(cues):
        lines = cue.text.split("\n")
        value = cps(cue)
        if value > max_cps:
            issues.append(QCIssue(i, "cps", f"{value:.1f} CPS > {max_cps:g}", value))
        if len(lines) > MAX_LINES:
            issues.append(QCIssue(i, "lines", f"{len(lines)} baris", value))
        longest = max((len(ln) for ln in lines), default=0)
        if longest > max_line_chars:
            issues.append(QCIssue(
                i, "line_length", f"baris {longest} > {max_line_chars} karakter", value))
        if cue.duration_ms < MIN_DURATION_MS:
            issues.append(QCIssue(i, "duration_short", f"{cue.duration_ms} ms", value))
        if cue.duration_ms > MAX_DURATION_MS:
            issues.append(QCIssue(i, "duration_long", f"{cue.duration_ms} ms", value))
        if i + 1 < len(cues) and cues[i + 1].start_ms - cue.end_ms < MIN_GAP_MS:
            issues.append(QCIssue(
                i, "gap", f"jeda {cues[i + 1].start_ms - cue.end_ms} ms", value))
    return issues


def apply_qc(cues: list[Cue], max_line_chars: int = 42,
             max_cps: float = MAX_CPS, extend_for_reading: bool = True) -> list[Cue]:
    """Rapikan baris dan beri waktu baca, tanpa menggeser satu pun ``start``.

    ``end`` dipanjangkan sejauh yang dibutuhkan untuk dibaca, tapi berhenti
    80 ms sebelum cue berikutnya dan tidak melewati 7 detik.  Kalau ruangnya
    memang tidak ada, cue itu tetap cepat -- itu urusan pemadatan teks, bukan
    alasan menabrak cue sebelahnya.
    """
    out: list[Cue] = []
    for i, cue in enumerate(cues):
        text = wrap_text(cue.plain, max_line_chars)
        limit = cue.start_ms + MAX_DURATION_MS
        if i + 1 < len(cues):
            limit = min(limit, cues[i + 1].start_ms - MIN_GAP_MS)
        desired = cue.end_ms
        if extend_for_reading:
            reading = math.ceil(visible_len(text) * 1000.0 / max_cps) if max_cps else 0
            desired = max(desired, cue.start_ms + MIN_DURATION_MS,
                          cue.start_ms + reading)
        end = min(desired, limit)
        if end <= cue.start_ms:
            # Cue berikutnya mulai hampir bersamaan; tidak ada timing yang
            # benar di sini, jadi pertahankan yang paling tidak merusak.
            end = cue.start_ms + 1
        out.append(Cue(cue.start_ms, end, text))
    return out


# --------------------------------------------------------------------------- #
# Pemotongan cue dari aliran kata
# --------------------------------------------------------------------------- #

def _join_words(words: list[Word]) -> str:
    text = " ".join(w.text for w in words)
    return re.sub(r"\s+([،,.!?؟:;…])", r"\1", text).strip()


def _display_end(words: list[Word], i: int, j: int, text: str,
                 max_cps: float) -> int:
    start = words[i].start_ms
    limit = start + MAX_DURATION_MS
    if j < len(words):
        limit = min(limit, words[j].start_ms - MIN_GAP_MS)
    reading = math.ceil(len(text) * 1000.0 / max_cps) if max_cps else 0
    desired = max(words[j - 1].end_ms, start + MIN_DURATION_MS, start + reading)
    end = min(desired, limit)
    return end if end > start else start + 1


def segment_words(words: list[Word], max_line_chars: int = 42,
                  max_cps: float = MAX_CPS) -> list[Cue]:
    """Potong aliran kata jadi cue dengan pemrograman dinamis.

    Pemotongan serakah ("ambil sebanyak mungkin, lalu potong") meninggalkan
    sisa satu kata di akhir kalimat.  Di sini semua titik potong yang masuk
    akal dinilai sekaligus: jeda ucapan dan akhir kalimat adalah tempat
    memotong yang murah, cue yang terlalu pendek/cepat/panjang mahal, dan
    jeda panjang di *dalam* cue mahal karena subtitle akan menggantung
    selama tidak ada yang bicara.

    Batas kerasnya hanya yang memang keras: 7 detik, 2 baris, dan jangan
    menyeberangi jeda di atas 1,5 detik.  Sisanya timbangan, karena ucapan
    sungguhan sering tidak memberi pilihan yang memenuhi semuanya.
    """
    words = [w for w in sorted(words, key=lambda w: (w.start_ms, w.end_ms))
             if w.text.strip()]
    n = len(words)
    if n == 0:
        return []
    max_chars = max_line_chars * MAX_LINES
    best_cost = [math.inf] * (n + 1)
    best_cost[n] = 0.0
    choice = [n] * n

    for i in range(n - 1, -1, -1):
        start = words[i].start_ms
        for j in range(i + 1, min(n, i + 48) + 1):
            if j > i + 1:
                if words[j - 1].start_ms - start > MAX_DURATION_MS:
                    break
                if words[j - 1].start_ms - words[j - 2].end_ms > 1500:
                    break       # jeda panjang: cue harus berhenti sebelum ini
            text = _join_words(words[i:j])
            if len(text) > max_chars and j > i + 1:
                break
            end = _display_end(words, i, j, text, max_cps)
            duration = end - start
            cost = 2.0
            if duration < MIN_DURATION_MS:
                cost += 12 + (MIN_DURATION_MS - duration) / 50.0
            elif duration < 1200:
                cost += (1200 - duration) / 400.0
            if duration > 6000:
                cost += (duration - 6000) / 500.0
            value = len(text) * 1000.0 / max(duration, 1)
            if value > max_cps:
                cost += (value - max_cps) ** 2 * 0.4 + 2
            elif value > max_cps - 3:
                cost += (value - (max_cps - 3)) * 0.3
            if len(text) < 10:
                cost += 1.5
            for k in range(i + 1, j):
                pause = words[k].start_ms - words[k - 1].end_ms
                if pause > 350:
                    cost += (pause - 350) / 300.0
            wrapped = wrap_text(text, max_line_chars)
            cost += sum(max(0, len(ln) - max_line_chars) * 2
                        for ln in wrapped.split("\n"))
            if j < n:
                last = _last_significant(text)
                if last and last in _SENTENCE_END:
                    cost -= 3.0
                elif last and last in _CLAUSE_END:
                    cost -= 1.2
                else:
                    cost += 0.8
                pause_after = words[j].start_ms - words[j - 1].end_ms
                if pause_after >= 800:
                    cost -= 3.0
                elif pause_after >= 400:
                    cost -= 1.5
                elif pause_after >= 180:
                    cost -= 0.5
                else:
                    cost += 0.5
            total = cost + best_cost[j]
            if total < best_cost[i]:
                best_cost[i] = total
                choice[i] = j

    cues: list[Cue] = []
    i = 0
    while i < n:
        j = max(choice[i], i + 1)
        text = _join_words(words[i:j])
        cues.append(Cue(words[i].start_ms,          # persis awal kata pertama
                        _display_end(words, i, j, text, max_cps),
                        wrap_text(text, max_line_chars)))
        i = j
    return cues


# --------------------------------------------------------------------------- #
# Sumber 1: json3 (waktu per kata)
# --------------------------------------------------------------------------- #

def words_from_json3(data: dict | str) -> list[Word]:
    """Ambil kata + waktunya dari json3 YouTube.

    Kehati-hatian yang perlu: ``dDurationMs`` sebuah event adalah lama cue
    itu *ditampilkan*, sering sampai event berikutnya mulai, bukan lama
    orangnya bicara.  Memakainya apa adanya membuat semua jeda hilang.
    Karena itu durasi satu kata dibatasi 1,2 detik; kata yang benar-benar
    ditarik panjang (nyanyian) akan terlihat lebih pendek dari aslinya, dan
    itu pengorbanan yang lebih kecil daripada kehilangan setiap jeda.
    """
    if isinstance(data, str):
        data = json.loads(data)
    words: list[Word] = []
    seen: set[tuple[int, str]] = set()
    for event in data.get("events") or []:
        segs = [s for s in (event.get("segs") or [])
                if strip_bidi(str(s.get("utf8", ""))).strip()]
        if not segs:
            continue
        event_start = int(event.get("tStartMs") or 0)
        event_end = event_start + int(event.get("dDurationMs") or 0)
        starts = [event_start + int(s.get("tOffsetMs") or 0) for s in segs]
        for k, seg in enumerate(segs):
            start = starts[k]
            raw_end = starts[k + 1] if k + 1 < len(segs) else event_end
            if raw_end <= start:
                raw_end = start + 300
            tokens = strip_bidi(str(seg.get("utf8", ""))).split()
            if not tokens:
                continue
            step = (raw_end - start) / len(tokens)
            for t, token in enumerate(tokens):
                token_start = int(round(start + step * t))
                token_end = int(round(start + step * (t + 1)))
                token_end = min(token_end, token_start + 1200)
                if token_end <= token_start:
                    token_end = token_start + 200
                key = (token_start, token)
                if key in seen:      # event tumpang tindih yang mengulang kata
                    continue
                seen.add(key)
                words.append(Word(token_start, token_end, token))
    words.sort(key=lambda w: (w.start_ms, w.end_ms))
    return words


def cues_from_json3(data: dict | str, max_line_chars: int = 42,
                    max_cps: float = MAX_CPS) -> list[Cue]:
    return segment_words(words_from_json3(data), max_line_chars, max_cps)


# --------------------------------------------------------------------------- #
# Sumber 2: subtitle manual
# --------------------------------------------------------------------------- #

def clean_manual(cues: list[Cue]) -> list[Cue]:
    """Pertahankan timing manusia; rapikan hanya yang jelas rusak.

    Dialog yang diulang di waktu berbeda ("Tidak!" dua kali) tetap dua cue,
    karena itu keputusan penerjemahnya.  Yang dibuang hanya duplikat persis
    dan cue berteks sama yang tumpang tindih.  Tumpang tindih diselesaikan
    dengan memendekkan cue sebelumnya, tidak pernah dengan menggeser awal
    cue berikutnya.
    """
    ordered = sorted(cues, key=lambda c: (c.start_ms, c.end_ms))
    kept: list[Cue] = []
    for cue in ordered:
        if not cue.plain:
            continue
        if kept:
            prev = kept[-1]
            same_text = prev.plain == cue.plain
            if same_text and cue.start_ms < prev.end_ms:
                prev.end_ms = max(prev.end_ms, cue.end_ms)
                continue
            if same_text and cue.start_ms == prev.start_ms:
                continue
        kept.append(Cue(cue.start_ms, cue.end_ms, cue.text.strip()))
    for i in range(len(kept) - 1):
        nxt = kept[i + 1]
        if kept[i].end_ms > nxt.start_ms - MIN_GAP_MS:
            trimmed = nxt.start_ms - MIN_GAP_MS
            if trimmed > kept[i].start_ms:
                kept[i].end_ms = trimmed
    return kept


# --------------------------------------------------------------------------- #
# Sumber 3: SRT otomatis bergulir
# --------------------------------------------------------------------------- #

def _new_words(previous: list[str], current: list[str]) -> list[str]:
    """Kata di ``current`` yang belum ada di ujung ``previous``."""
    for k in range(min(len(previous), len(current)), 0, -1):
        if previous[-k:] == current[:k]:
            return current[k:]
    # Cue yang seluruh isinya sudah pernah tampil (bukan hanya di awalnya).
    if current and len(current) <= len(previous):
        for i in range(len(previous) - len(current) + 1):
            if previous[i:i + len(current)] == current:
                return []
    return current


def chunks_from_rolling(cues: list[Cue]) -> list[Cue]:
    """Buang pengulangan bergulir; sisakan potongan yang benar-benar baru.

    Awal potongan adalah saat kata itu pertama kali tampil di layar, yang
    untuk auto-caption cukup dekat dengan saat diucapkan.
    """
    chunks: list[Cue] = []
    previous: list[str] = []
    for cue in sorted(cues, key=lambda c: (c.start_ms, c.end_ms)):
        current = cue.plain.split()
        if not current:
            continue
        fresh = _new_words(previous, current)
        previous = current
        if fresh:
            chunks.append(Cue(cue.start_ms, cue.end_ms, " ".join(fresh)))
    return chunks


def words_from_chunks(chunks: list[Cue]) -> list[Word]:
    """Sebar kata dalam potongan secara merata sampai potongan berikutnya.

    Perkiraan, dan memang hanya bisa perkiraan: SRT bergulir tidak punya
    waktu per kata.  Jeda yang sungguhan tetap terlihat karena potongan
    berikutnya mulai jauh sesudah potongan ini berakhir.
    """
    words: list[Word] = []
    for i, chunk in enumerate(chunks):
        tokens = chunk.plain.split()
        if not tokens:
            continue
        span_end = chunk.end_ms
        if i + 1 < len(chunks) and chunks[i + 1].start_ms > chunk.start_ms:
            span_end = min(span_end, chunks[i + 1].start_ms)
        if span_end <= chunk.start_ms:
            span_end = chunk.start_ms + 300 * len(tokens)
        step = (span_end - chunk.start_ms) / len(tokens)
        for t, token in enumerate(tokens):
            start = int(round(chunk.start_ms + step * t))
            end = int(round(chunk.start_ms + step * (t + 1)))
            words.append(Word(start, max(min(end, start + 1200), start + 120), token))
    return words


def clean_rolling(cues: list[Cue], max_line_chars: int = 42,
                  max_cps: float = MAX_CPS) -> list[Cue]:
    """SRT otomatis bergulir -> cue bersih.

    Pengulangan dibuang, lalu potongan pendeknya tidak ditinggal sebagai
    cue satu detik yang berkedip: semuanya dipotong ulang bersama, jadi
    potongan yang terlalu pendek tergabung dengan tetangganya selama tidak
    ada jeda panjang di antara mereka.
    """
    return segment_words(words_from_chunks(chunks_from_rolling(cues)),
                         max_line_chars, max_cps)


# --------------------------------------------------------------------------- #
# CLI
# --------------------------------------------------------------------------- #

def clean_file(path: str, kind: str, max_line_chars: int = 42) -> list[Cue]:
    with open(path, encoding="utf-8", errors="replace") as f:
        content = f.read()
    if kind == "auto":
        kind = "json3" if content.lstrip().startswith("{") else "auto-srt"
    if kind == "json3":
        return cues_from_json3(content, max_line_chars)
    cues = parse_srt(content)
    if kind == "manual":
        return clean_manual(cues)
    if kind == "auto-srt":
        return clean_rolling(cues, max_line_chars)
    raise ValueError(f"Jenis subtitle tidak dikenal: {kind}")


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(
        description="Bersihkan transkrip YouTube jadi SRT dengan timing ucapan.")
    p.add_argument("--input", "-i", required=True)
    p.add_argument("--output", "-o")
    p.add_argument("--kind", default="auto",
                   choices=["auto", "json3", "manual", "auto-srt"],
                   help="json3/auto-srt dipotong ulang; manual dipertahankan")
    p.add_argument("--max-line-chars", type=int, default=None)
    p.add_argument("--width", type=int, default=None)
    p.add_argument("--height", type=int, default=None)
    p.add_argument("--check", action="store_true",
                   help="Hanya periksa SRT ini valid dan tidak kosong")
    args = p.parse_args(argv)

    if args.check:
        return 0 if is_valid_srt(args.input) else 1
    if not args.output:
        p.error("--output wajib kecuali dengan --check")

    line_chars = args.max_line_chars or line_chars_for(args.width, args.height)
    try:
        cues = clean_file(args.input, args.kind, line_chars)
    except (OSError, ValueError) as exc:
        print(f"[tt_subtitles] Gagal membaca {args.input}: {exc}", file=sys.stderr)
        return 1
    if not cues:
        print("[tt_subtitles] Tidak ada dialog yang bisa dipakai di file itu.",
              file=sys.stderr)
        return 1
    write_srt(args.output, cues)
    issues = check_cues(cues, line_chars)
    fast = sum(1 for i in issues if i.kind == "cps")
    print(f"[tt_subtitles] {len(cues)} cue bersih ({args.kind}, "
          f"{line_chars} karakter/baris); {fast} cue di atas {MAX_CPS:g} CPS "
          f"karena ucapannya memang cepat.", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
