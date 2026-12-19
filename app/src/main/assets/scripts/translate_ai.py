#!/usr/bin/env python3
"""Terjemahkan subtitle film Arab ke Bahasa Indonesia, murni ``urllib``.

Tidak ada SDK di sini, dan itu keputusan, bukan kelalaian.  ``google-genai``
dan ``openai`` berat untuk Termux, dan versi tablet yang sudah terbukti jalan
memang sudah meninggalkannya.  Gemini, OpenAI, dan Groq semuanya dipanggil
lewat HTTP langsung, jadi satu-satunya prasyarat adalah Python itu sendiri.

Empat keputusan yang membentuk file ini:

* **Timestamp tidak pernah meninggalkan tablet.**  Yang dikirim hanya id dan
  teks; yang diminta kembali hanya id dan terjemahan.  Model tidak bisa
  menggeser timing yang tidak pernah ia lihat, dan tokennya tidak habis
  untuk menyalin angka.
* **Id harus cocok persis, bukan cuma jumlahnya.**  Batch yang id-nya
  tertukar, berulang, atau kurang ditolak.  Cue kosong adalah kegagalan
  batch, bukan kesempatan mengisinya dengan teks Arab aslinya supaya
  kelihatan selesai.
* **Error diklasifikasikan sebelum diulang.**  Model yang pensiun (404)
  tidak akan hidup lagi karena batch-nya dipecah menjadi dua, dan itulah
  bug termahal di versi lama: satu kegagalan pasti berubah jadi puluhan
  panggilan yang semuanya pasti gagal.  Hanya id/jumlah yang tidak cocok
  yang boleh memecah batch.
* **Setiap batch langsung disimpan.**  Gagal di batch ke-20 dari 25 berarti
  melanjutkan dari batch ke-20, termasuk glosarium namanya, bukan mengulang
  19 batch yang kuotanya sudah dibayar.

Transport HTTP-nya bisa disuntikkan (``Translator(transport=...)``) supaya
tes bisa memakai server tiruan.  Tes tidak pernah menyentuh jaringan.
"""

from __future__ import annotations

TT_SCRIPTS_VERSION = "2.1.0"

import argparse
import hashlib
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass, field
from email.utils import parsedate_to_datetime
from datetime import datetime, timezone
from typing import Callable

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from tt_status import ProgressReporter  # noqa: E402
from tt_subtitles import (  # noqa: E402
    Cue, apply_qc, check_cues, cps, line_chars_for, read_srt, visible_len,
    write_srt,
)

DEFAULT_MODEL = "gemini-3.5-flash-lite"
DEFAULT_FALLBACK_MODEL = "gemini-3.5-flash"
API_KEY_ENV = {
    "gemini": ("GEMINI_API_KEY", "GOOGLE_API_KEY"),
    "openai": ("OPENAI_API_KEY",),
    "groq": ("GROQ_API_KEY",),
}
CHAT_URLS = {
    "openai": "https://api.openai.com/v1",
    "groq": "https://api.groq.com/openai/v1",
}
GEMINI_URL = "https://generativelanguage.googleapis.com"


def log(message: str) -> None:
    print(f"[translate_ai] {message}", file=sys.stderr, flush=True)


# --------------------------------------------------------------------------- #
# Error: jenisnya menentukan apa yang boleh dilakukan sesudahnya
# --------------------------------------------------------------------------- #

class TranslationError(RuntimeError):
    """Kegagalan yang pesannya layak dibaca pengguna."""


class PermanentError(TranslationError):
    """400/401/403/404.  Mengulang atau memecah batch tidak akan menolong."""

    def __init__(self, message: str, status: int | None = None):
        super().__init__(message)
        self.status = status


class RateLimitError(TranslationError):
    def __init__(self, message: str, retry_after: float | None = None):
        super().__init__(message)
        self.status = 429
        self.retry_after = retry_after


class TransientError(TranslationError):
    """5xx atau jaringan putus.  Layak diulang terbatas, lalu model cadangan."""

    def __init__(self, message: str, status: int | None = None):
        super().__init__(message)
        self.status = status


class BatchValidationError(TranslationError):
    """Keluaran model tidak bisa dipakai (JSON rusak, cue kosong)."""


class MismatchError(BatchValidationError):
    """Id atau jumlah cue tidak cocok.  Hanya ini yang boleh memecah batch."""


@dataclass
class HttpResponse:
    status: int
    headers: dict = field(default_factory=dict)
    body: str = ""


Transport = Callable[[str, str, dict, dict, float], HttpResponse]


def urllib_transport(method: str, url: str, headers: dict, payload: dict,
                     timeout: float) -> HttpResponse:
    request = urllib.request.Request(
        url,
        data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
        headers={"Content-Type": "application/json", **headers},
        method=method,
    )
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return HttpResponse(
                response.status,
                {k.lower(): v for k, v in response.headers.items()},
                response.read().decode("utf-8", "replace"),
            )
    except urllib.error.HTTPError as exc:
        return HttpResponse(
            exc.code,
            {k.lower(): v for k, v in (exc.headers or {}).items()},
            exc.read().decode("utf-8", "replace") if exc.fp else "",
        )
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        raise TransientError(f"Jaringan bermasalah: {exc}") from exc


def parse_retry_after(value: str | None) -> float | None:
    if not value:
        return None
    value = value.strip()
    if value.isdigit():
        return float(value)
    try:
        when = parsedate_to_datetime(value)
    except (TypeError, ValueError):
        return None
    if when is None:
        return None
    if when.tzinfo is None:
        when = when.replace(tzinfo=timezone.utc)
    return max(0.0, (when - datetime.now(timezone.utc)).total_seconds())


def _error_detail(body: str) -> str:
    try:
        data = json.loads(body)
        message = (data.get("error") or {}).get("message") or data.get("message")
        if message:
            return str(message)[:300]
    except (ValueError, AttributeError):
        pass
    return " ".join((body or "").split())[:300]


def raise_for_status(response: HttpResponse, provider: str, model: str) -> None:
    status = response.status
    if 200 <= status < 300:
        return
    detail = _error_detail(response.body)
    suffix = f" Server bilang: {detail}" if detail else ""
    if status == 404:
        raise PermanentError(
            f"Model '{model}' tidak ditemukan di {provider} (404). Kemungkinan "
            f"besar model itu sudah pensiun. Buka Pengaturan, tekan \"Cek model\" "
            f"untuk melihat model yang masih aktif, lalu pilih salah satunya. "
            f"Terjemahan yang sudah selesai tersimpan di checkpoint, jadi job ini "
            f"bisa dilanjutkan, bukan diulang.{suffix}", status)
    if status in (401, 403):
        raise PermanentError(
            f"API key {provider} ditolak ({status}). Periksa key di Pengaturan: "
            f"mungkin salah salin, sudah dicabut, atau belum diaktifkan untuk "
            f"layanan ini.{suffix}", status)
    if status == 400:
        raise PermanentError(
            f"Permintaan ke {provider} ditolak (400) untuk model '{model}'. "
            f"Ini bukan gangguan sementara, jadi mengulangnya tidak akan "
            f"menolong.{suffix}", status)
    if status == 429:
        raise RateLimitError(
            f"{provider} membatasi laju permintaan (429).{suffix}",
            parse_retry_after(response.headers.get("retry-after")))
    if status >= 500:
        raise TransientError(f"{provider} sedang bermasalah ({status}).{suffix}", status)
    raise PermanentError(f"{provider} menolak permintaan ({status}).{suffix}", status)


# --------------------------------------------------------------------------- #
# Prompt
# --------------------------------------------------------------------------- #

SYSTEM_PROMPT = """\
Kamu penerjemah subtitle film profesional khusus bahasa Arab ke Bahasa \
Indonesia. Hasilmu ditampilkan di layar selama beberapa detik, bukan dibaca \
sebagai artikel.

SUMBER BAHASA ARAB
- Pahami Fusha maupun Ammiyah: Mesir (Masri), Syam/Levantine (Shami), Teluk \
(Khaleeji), Maghribi, dan campurannya. Dialog film lama sering Fusha, dialog \
sehari-hari sering Ammiyah; jangan memaksa keduanya jadi satu rasa bahasa.
- Transkrip ini mungkin berasal dari auto-caption, jadi bisa salah dengar, \
tanpa tanda baca, atau terpotong di tengah kalimat. Terjemahkan makna yang \
paling masuk akal dalam konteks adegan. Jangan mengarang dialog baru untuk \
menambal yang tidak jelas.
- Idiom dan ungkapan keagamaan diterjemahkan menurut bobot adegannya, bukan \
kata per kata: "Wallahi" bisa "Sumpah" atau "Demi Allah"; "Yalla" jadi \
"Ayo"/"Buruan"; "Khalas" jadi "Sudah"/"Cukup"/"Beres"; "Insyaallah" dan \
"Masyaallah" boleh dipertahankan bila memang itu yang terasa natural bagi \
penonton Indonesia.

BAHASA INDONESIA DAN KESINAMBUNGAN
- Bahasa Indonesia sehari-hari yang luwes, seperti dialog film asli. Hindari \
bahasa buku dan kalimat bertele-tele.
- Kata ganti harus konsisten sepanjang film, bukan hanya di batch ini. \
Pakai "konteks_sebelum" dan terjemahan terakhir di sana untuk meneruskan \
pilihan aku/kamu atau saya/Anda yang sudah terlanjur dipakai dua tokoh itu. \
Hubungan mereka hanya berubah kalau adegannya memang berubah.
- Sapaan kehormatan dan panggilan keluarga disesuaikan dengan hubungan \
tokohnya: "Ya akhi", "Ya ukhti", "Habibi", "Ya binti", "Ustadz", "Syekh", \
"Hajjah", "Ammu", "Khalah". Pertahankan bila penonton Indonesia akan \
mengenali dan merasakannya; ganti dengan "Kak", "Nak", "Sayang", "Paman", \
"Bibi" bila itu lebih natural. Apa pun pilihanmu, pakai terus untuk orang \
yang sama.
- Nama orang, tempat, dan istilah mengikuti glosarium yang diberikan. Kalau \
muncul nama atau istilah baru yang akan berulang, tambahkan ke "glosarium" \
di keluaranmu dengan ejaan Indonesia yang kamu pakai.

ISI DAN BENTUK
- Jangan menambah makna, jangan mengurangi makna. Jangan menjelaskan, \
jangan menyensor, jangan melembutkan adegan yang memang keras, dan jangan \
menambahkan kata yang tidak diucapkan.
- Padatkan supaya enak dibaca sekilas. Buang pengulangan lisan dan kata \
pengisi yang tidak membawa makna, tapi pertahankan keraguan, interupsi, dan \
pengulangan yang memang bagian dari emosi adegan.
- Satu cue tetap satu cue. Jangan menggabungkan, memecah, atau memindahkan \
isi antar-cue walaupun kalimatnya terpotong di batas cue.
- Lagu dan puisi diterjemahkan maknanya dengan baris yang tetap terasa \
seperti lirik, tanpa memaksakan rima yang mengorbankan arti.
- Suara non-dialog ditulis singkat dalam kurung siku, misalnya [musik], \
[tangisan], [tepuk tangan], [suara azan]. Jangan mengarangnya kalau \
transkripnya tidak menyebutkannya.
- Angka, nama, dan rujukan ayat atau hadis dipertahankan. Jangan \
menerjemahkan teks yang memang tidak ada di cue itu.

KELUARAN
- Hanya JSON, tanpa pagar markdown dan tanpa kata pengantar.
- Bentuknya: {"terjemahan": [{"id": 12, "teks": "..."}], "glosarium": {"...": "..."}}
- "terjemahan" harus berisi persis id yang ada di "terjemahkan", dalam \
urutan yang sama, masing-masing tepat satu kali, dan tidak ada teks kosong.
- Konteks sebelum dan sesudah hanya referensi. Jangan menerjemahkannya ulang.
"""

CONDENSE_PROMPT = """\
Kamu penyunting subtitle film Indonesia. Cue-cue berikut sudah diterjemahkan \
dengan benar, tapi teksnya terlalu panjang untuk waktu tampilnya, jadi \
penonton tidak sempat membacanya.

Padatkan tiap cue sampai muat di "maks_karakter" tanpa mengubah makna, \
tanpa membuang informasi yang penting bagi cerita, dan tanpa mengubah nama \
atau kata ganti. Teks Arab aslinya disertakan supaya kamu tahu mana yang \
boleh dibuang. Lebih baik kalimat pendek yang utuh daripada kalimat panjang \
yang dipotong di tengah.

Keluarkan hanya JSON: {"terjemahan": [{"id": 12, "teks": "..."}]} dengan \
persis id yang diberikan, dalam urutan yang sama, tanpa teks kosong.
"""


# --------------------------------------------------------------------------- #
# Keluaran model
# --------------------------------------------------------------------------- #

def parse_model_json(text: str) -> dict:
    cleaned = (text or "").strip()
    if cleaned.startswith("```"):
        cleaned = cleaned.split("\n", 1)[-1] if "\n" in cleaned else ""
        cleaned = cleaned.rsplit("```", 1)[0].strip()
    start, end = cleaned.find("{"), cleaned.rfind("}")
    if start == -1 or end <= start:
        raise BatchValidationError("Model tidak mengembalikan JSON.")
    try:
        data = json.loads(cleaned[start:end + 1])
    except ValueError as exc:
        raise BatchValidationError(f"JSON dari model rusak: {exc}") from exc
    if not isinstance(data, dict):
        raise BatchValidationError("JSON dari model bukan objek.")
    return data


def validate_translations(expected_ids: list[int], data: dict) -> dict[int, str]:
    """Tolak apa pun yang id-nya tidak cocok persis.

    Urutan ikut diperiksa, bukan hanya himpunannya.  Id yang tertukar biasanya
    berarti model kehilangan jejak cue mana yang mana, dan menyusunnya ulang
    diam-diam akan menempelkan dialog ke orang yang salah dengan rapi.
    """
    items = data.get("terjemahan")
    if items is None:
        items = data.get("translations")
    if not isinstance(items, list):
        raise MismatchError("Keluaran model tidak punya daftar 'terjemahan'.")
    ids: list[int] = []
    texts: dict[int, str] = {}
    for item in items:
        if not isinstance(item, dict):
            raise MismatchError("Ada item terjemahan yang bukan objek.")
        raw_id = item.get("id")
        if isinstance(raw_id, bool) or not isinstance(raw_id, int):
            try:
                raw_id = int(str(raw_id).strip())
            except (TypeError, ValueError):
                raise MismatchError(f"Id cue tidak terbaca: {item.get('id')!r}")
        ids.append(raw_id)
        value = item.get("teks", item.get("text", ""))
        texts[raw_id] = " ".join(str(value or "").split())
    if ids != expected_ids:
        raise MismatchError(
            f"Id cue tidak cocok (diminta {expected_ids[:3]}...{expected_ids[-1:]}, "
            f"jumlah {len(expected_ids)}; diterima {ids[:3]}...{ids[-1:]}, "
            f"jumlah {len(ids)}).")
    empty = [i for i in expected_ids if not texts[i]]
    if empty:
        raise BatchValidationError(
            f"Model mengosongkan cue {empty[:5]}. Cue kosong tidak diisi teks "
            f"Arab aslinya, karena itu akan terlihat seperti selesai.")
    return texts


def _clean_glossary(value) -> dict[str, str]:
    if not isinstance(value, dict):
        return {}
    out = {}
    for key, item in value.items():
        key, item = str(key).strip(), str(item).strip()
        if key and item and len(key) <= 80 and len(item) <= 80:
            out[key] = item
    return out


# --------------------------------------------------------------------------- #
# Checkpoint
# --------------------------------------------------------------------------- #

def source_fingerprint(cues: list[Cue]) -> str:
    payload = json.dumps(
        [[c.start_ms, c.end_ms, c.plain] for c in cues], ensure_ascii=False)
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()


def load_checkpoint(path: str | None, fingerprint: str) -> tuple[dict[int, str], dict]:
    if not path or not os.path.isfile(path):
        return {}, {}
    try:
        with open(path, encoding="utf-8") as f:
            data = json.load(f)
    except (OSError, ValueError):
        log("Checkpoint tidak terbaca; mulai dari awal.")
        return {}, {}
    if data.get("source_fingerprint") != fingerprint:
        # Transkripnya sudah berganti (misalnya manual menggantikan otomatis).
        # Memakai checkpoint lama akan menempelkan terjemahan ke cue yang salah.
        log("Checkpoint milik transkrip yang berbeda; diabaikan.")
        return {}, {}
    translations = {}
    for key, value in (data.get("translations") or {}).items():
        try:
            if str(value).strip():
                translations[int(key)] = str(value)
        except (TypeError, ValueError):
            continue
    return translations, _clean_glossary(data.get("glossary"))


def save_checkpoint(path: str | None, fingerprint: str, translations: dict[int, str],
                    glossary: dict, provider: str = "", model: str = "") -> None:
    if not path:
        return
    folder = os.path.dirname(os.path.abspath(path))
    os.makedirs(folder, exist_ok=True)
    tmp = f"{path}.tmp{os.getpid()}"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump({
            "version": 1,
            "source_fingerprint": fingerprint,
            "provider": provider,
            "model": model,
            "translations": {str(k): translations[k] for k in sorted(translations)},
            "glossary": glossary,
            "ts": int(time.time()),
        }, f, ensure_ascii=False, indent=2)
        f.flush(); os.fsync(f.fileno())
    os.replace(tmp, path)


# --------------------------------------------------------------------------- #
# Penerjemah
# --------------------------------------------------------------------------- #

class Translator:
    def __init__(
        self,
        provider: str = "gemini",
        model: str = DEFAULT_MODEL,
        fallback_model: str | None = DEFAULT_FALLBACK_MODEL,
        api_key: str | None = None,
        transport: Transport | None = None,
        sleep: Callable[[float], None] = time.sleep,
        timeout: float = 180.0,
        batch_size: int = 60,
        context_size: int = 5,
        max_line_chars: int = 42,
        max_cps: float = 20.0,
        condense: bool = True,
        max_rate_retries: int = 4,
        max_server_retries: int = 2,
        reporter: ProgressReporter | None = None,
    ) -> None:
        self.provider = (provider or "gemini").lower()
        if self.provider not in API_KEY_ENV:
            raise PermanentError(f"Provider tidak didukung: {provider}")
        self.model = model or DEFAULT_MODEL
        self.fallback_model = fallback_model or None
        if self.fallback_model == self.model:
            self.fallback_model = None
        self.api_key = api_key if api_key is not None else self._key_from_env()
        if not self.api_key:
            names = " atau ".join(API_KEY_ENV[self.provider])
            raise PermanentError(
                f"{names} belum disetel. Isi API key {self.provider} di "
                f"Pengaturan aplikasi, lalu jalankan lagi.")
        self.transport = transport or urllib_transport
        self.sleep = sleep
        self.timeout = timeout
        self.batch_size = max(1, min(200, batch_size))
        self.context_size = max(0, context_size)
        self.max_line_chars = max_line_chars
        self.max_cps = max_cps
        self.condense = condense
        self.max_rate_retries = max_rate_retries
        self.max_server_retries = max_server_retries
        self.reporter = reporter
        self.active_model = self.model
        self.calls = 0

    def _key_from_env(self) -> str:
        for name in API_KEY_ENV[self.provider]:
            value = os.environ.get(name, "").strip()
            if value:
                return value
        return ""

    # -- satu panggilan HTTP ------------------------------------------------ #

    def _request(self, model: str, system: str, user: str) -> str:
        self.calls += 1
        if self.provider == "gemini":
            # *_BASE_URL hanya untuk tes lokal dan proksi; aplikasi tidak menyetelnya.
            base = os.environ.get("GEMINI_BASE_URL", GEMINI_URL).rstrip("/")
            url = (f"{base}/v1beta/models/"
                   f"{urllib.parse.quote(model, safe='')}:generateContent")
            # Key di header, bukan di URL: URL gampang ikut tercatat di log.
            headers = {"x-goog-api-key": self.api_key}
            payload = {
                "systemInstruction": {"parts": [{"text": system}]},
                "contents": [{"role": "user", "parts": [{"text": user}]}],
                "generationConfig": {
                    "temperature": 0.3,
                    "responseMimeType": "application/json",
                    "maxOutputTokens": 16384,
                },
            }
        else:
            base = os.environ.get(f"{self.provider.upper()}_BASE_URL",
                                  CHAT_URLS[self.provider]).rstrip("/")
            url = f"{base}/chat/completions"
            headers = {"Authorization": f"Bearer {self.api_key}"}
            payload = {
                "model": model,
                "temperature": 0.3,
                "messages": [
                    {"role": "system", "content": system},
                    {"role": "user", "content": user},
                ],
            }
            if self.provider == "openai":
                payload["response_format"] = {"type": "json_object"}
        response = self.transport("POST", url, headers, payload, self.timeout)
        raise_for_status(response, self.provider, model)
        return self._extract_text(response.body)

    def _extract_text(self, body: str) -> str:
        try:
            data = json.loads(body)
        except ValueError as exc:
            raise TransientError("Respons server bukan JSON yang utuh.") from exc
        if self.provider == "gemini":
            candidates = data.get("candidates") or []
            if not candidates:
                reason = (data.get("promptFeedback") or {}).get("blockReason")
                raise BatchValidationError(
                    f"Gemini tidak memberi hasil{f' ({reason})' if reason else ''}.")
            if str(candidates[0].get("finishReason","")).upper() in ("MAX_TOKENS","LENGTH"):
                raise MismatchError("Keluaran model terpotong batas token; batch dipecah otomatis.")
            parts = ((candidates[0].get("content") or {}).get("parts") or [])
            return "".join(str(p.get("text", "")) for p in parts)
        choices = data.get("choices") or []
        if not choices:
            raise BatchValidationError(f"{self.provider} tidak memberi hasil.")
        if str(choices[0].get("finish_reason","")).lower() == "length":
            raise MismatchError("Keluaran model terpotong batas token; batch dipecah otomatis.")
        return str((choices[0].get("message") or {}).get("content") or "")

    def call(self, system: str, user: str) -> str:
        """Panggil model dengan kebijakan ulang menurut jenis errornya."""
        models = [self.model] + ([self.fallback_model] if self.fallback_model else [])
        last: Exception | None = None
        for index, model in enumerate(models):
            rate_retries = server_retries = 0
            while True:
                try:
                    text = self._request(model, system, user)
                    self.active_model = model
                    return text
                except PermanentError:
                    raise       # 400/401/403/404: berhenti sekarang juga
                except RateLimitError as exc:
                    rate_retries += 1
                    if rate_retries > self.max_rate_retries:
                        raise TranslationError(
                            f"{self.provider} masih membatasi laju (429) setelah "
                            f"{self.max_rate_retries} kali menunggu. Terjemahan "
                            f"yang sudah selesai ada di checkpoint; jalankan job "
                            f"ini lagi nanti dan ia akan melanjutkan dari sana."
                        ) from exc
                    # Retry-After dihormati sebagai batas bawah.  Mengulang
                    # lebih cepat dari yang diminta server hanya memperpanjang
                    # hukumannya.
                    backoff = min(240.0, 15.0 * 2 ** (rate_retries - 1))
                    wait = max(exc.retry_after or 0.0, backoff)
                    log(f"429 dari {self.provider}; menunggu {wait:g} detik "
                        f"(percobaan {rate_retries}/{self.max_rate_retries}).")
                    self.sleep(wait)
                except TransientError as exc:
                    last = exc
                    server_retries += 1
                    if server_retries > self.max_server_retries:
                        break   # ke model cadangan, kalau ada
                    wait = 3.0 * 2 ** (server_retries - 1)
                    log(f"{exc} Mengulang dalam {wait:g} detik "
                        f"({server_retries}/{self.max_server_retries}).")
                    self.sleep(wait)
            if index + 1 < len(models):
                log(f"Model '{model}' tetap gagal; pindah ke model cadangan "
                    f"'{models[index + 1]}'.")
        raise TranslationError(
            f"{self.provider} tidak bisa dipakai sekarang: {last} Terjemahan "
            f"yang sudah selesai ada di checkpoint.")

    # -- terjemahan --------------------------------------------------------- #

    def translate(self, cues: list[Cue], checkpoint_path: str | None = None) -> list[Cue]:
        if not cues:
            raise TranslationError("Tidak ada cue untuk diterjemahkan.")
        fingerprint = source_fingerprint(cues)
        translations, glossary = load_checkpoint(checkpoint_path, fingerprint)
        translations = {k: v for k, v in translations.items() if 1 <= k <= len(cues)}
        if translations:
            log(f"Checkpoint ditemukan: {len(translations)} dari {len(cues)} cue "
                f"sudah diterjemahkan dan tidak akan dipanggil ulang.")

        def persist() -> None:
            save_checkpoint(checkpoint_path, fingerprint, translations, glossary,
                            self.provider, self.active_model)

        batches = [(s, min(s + self.batch_size, len(cues)))
                   for s in range(0, len(cues), self.batch_size)]
        for number, (start, end) in enumerate(batches, 1):
            missing = _missing_ranges(start, end, translations)
            self._report(number, len(batches),
                         percent=(number - 1) * 100.0 / len(batches),
                         message=("Sudah ada di checkpoint" if not missing
                                  else f"Batch {number} dari {len(batches)}"))
            for range_start, range_end in missing:
                self._translate_range(cues, range_start, range_end, translations,
                                      glossary, persist)
            persist()
            self._report(number, len(batches),
                         percent=number * 100.0 / len(batches),
                         message=f"Batch {number} dari {len(batches)} selesai")

        result = apply_qc(
            [Cue(c.start_ms, c.end_ms, translations[i + 1])
             for i, c in enumerate(cues)],
            self.max_line_chars, self.max_cps)
        if self.condense:
            result = self._condense_fast(cues, result, translations, persist)
        persist()
        return result

    def _report(self, current: int, total: int, percent: float, message: str) -> None:
        if self.reporter:
            self.reporter.report("translate", "Menerjemahkan subtitle",
                                 current=current, total=total, percent=percent,
                                 message=message, force=True)

    def _translate_range(self, cues, start, end, translations, glossary, persist) -> None:
        expected = [i + 1 for i in range(start, end)]
        user = self._user_payload(cues, start, end, translations, glossary)
        attempts = 0
        while True:
            attempts += 1
            try:
                data = parse_model_json(self.call(SYSTEM_PROMPT, user))
                texts = validate_translations(expected, data)
                break
            except MismatchError as exc:
                if end - start > 1:
                    mid = (start + end) // 2
                    log(f"{exc} Batch {start + 1}-{end} dipecah jadi "
                        f"{start + 1}-{mid} dan {mid + 1}-{end}.")
                    self._translate_range(cues, start, mid, translations,
                                          glossary, persist)
                    self._translate_range(cues, mid, end, translations,
                                          glossary, persist)
                    return
                if attempts >= 3:
                    raise TranslationError(
                        f"Cue {expected[0]} tidak pernah dikembalikan dengan id "
                        f"yang benar. {exc}") from exc
                log(f"{exc} Mengulang cue tunggal itu.")
            except BatchValidationError as exc:
                # JSON rusak atau cue kosong: ulangi batch yang sama.  Memecahnya
                # tidak memperbaiki apa-apa dan hanya menambah panggilan.
                if attempts >= 3:
                    raise TranslationError(
                        f"Batch {start + 1}-{end} gagal tiga kali: {exc} "
                        f"Terjemahan sebelumnya aman di checkpoint.") from exc
                log(f"{exc} Mengulang batch yang sama ({attempts}/3).")
        translations.update(texts)
        for key, value in _clean_glossary(
                data.get("glosarium", data.get("glossary"))).items():
            glossary.setdefault(key, value)     # ejaan pertama yang menang
        persist()

    def _user_payload(self, cues, start, end, translations, glossary) -> str:
        before = []
        for i in range(max(0, start - self.context_size), start):
            item = {"id": i + 1, "arab": cues[i].plain}
            if i + 1 in translations:
                item["indonesia"] = translations[i + 1]
            before.append(item)
        payload = {
            "konteks_sebelum": before,
            "konteks_sesudah": [
                {"id": i + 1, "arab": cues[i].plain}
                for i in range(end, min(len(cues), end + self.context_size))],
            "glosarium": glossary,
            "batas": {"karakter_per_baris": self.max_line_chars, "maks_baris": 2},
            "terjemahkan": [
                {"id": i + 1, "teks": cues[i].plain} for i in range(start, end)],
        }
        return ("Terjemahkan hanya cue di \"terjemahkan\".\n"
                + json.dumps(payload, ensure_ascii=False, indent=1))

    def _condense_fast(self, source, cues, translations, persist) -> list[Cue]:
        """Minta cue yang terlalu cepat dipadatkan, sekali saja.

        Sekali, bukan sampai lolos: dialog yang memang rapat tidak akan
        pernah muat di 20 CPS, dan mengulanginya hanya membakar kuota.  Kalau
        pemadatan gagal karena apa pun, terjemahan yang sudah ada tetap
        dipakai -- subtitle yang sedikit cepat jauh lebih baik daripada job
        yang gagal di langkah terakhir.
        """
        fast = sorted({i.index for i in check_cues(cues, self.max_line_chars,
                                                  self.max_cps)
                       if i.kind in ("cps", "line_length")})
        if not fast:
            return cues
        log(f"{len(fast)} cue terlalu cepat dibaca; meminta pemadatan sekali.")
        if self.reporter:
            self.reporter.report("condense", "Memadatkan cue yang terlalu cepat",
                                 current=0, total=len(fast),
                                 message=f"{len(fast)} cue", force=True)
        changed = 0
        for offset in range(0, len(fast), 40):
            chunk = fast[offset:offset + 40]
            items = []
            for i in chunk:
                budget = int(self.max_cps * cues[i].duration_ms / 1000.0)
                items.append({
                    "id": i + 1,
                    "teks": cues[i].plain,
                    "arab": source[i].plain,
                    "maks_karakter": max(12, min(budget, self.max_line_chars * 2)),
                    "durasi_detik": round(cues[i].duration_ms / 1000.0, 2),
                })
            user = ("PADATKAN_ULANG cue-cue berikut.\n" + json.dumps(
                {"padatkan": items}, ensure_ascii=False, indent=1))
            try:
                texts = validate_translations(
                    [i + 1 for i in chunk],
                    parse_model_json(self.call(CONDENSE_PROMPT, user)))
            except TranslationError as exc:
                log(f"Pemadatan dilewati untuk {len(chunk)} cue: {exc}")
                continue
            for i in chunk:
                new = texts[i + 1]
                if visible_len(new) < visible_len(cues[i].text):
                    translations[i + 1] = new
                    cues[i] = Cue(cues[i].start_ms, cues[i].end_ms, new)
                    changed += 1
        if changed:
            persist()
            cues = apply_qc(cues, self.max_line_chars, self.max_cps)
        still = sum(1 for c in cues if cps(c) > self.max_cps)
        log(f"Pemadatan mengubah {changed} cue; {still} cue masih di atas "
            f"{self.max_cps:g} CPS karena dialognya memang rapat.")
        return cues


def _missing_ranges(start: int, end: int, done: dict[int, str]) -> list[tuple[int, int]]:
    ranges, run = [], None
    for i in range(start, end + 1):
        missing = i < end and (i + 1) not in done
        if missing and run is None:
            run = i
        elif not missing and run is not None:
            ranges.append((run, i))
            run = None
    return ranges


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(
        description="Terjemahkan SRT film Arab ke Bahasa Indonesia.")
    p.add_argument("--input", "-i", required=True)
    p.add_argument("--output", "-o", required=True)
    p.add_argument("--provider", default="gemini", choices=sorted(API_KEY_ENV))
    p.add_argument("--model", default=DEFAULT_MODEL)
    p.add_argument("--fallback-model", default=None,
                   help="Dipakai hanya sesudah 5xx berulang")
    p.add_argument("--batch-size", type=int, default=60)
    p.add_argument("--context-size", type=int, default=5)
    p.add_argument("--checkpoint", default=None)
    p.add_argument("--qc-file", default=None)
    p.add_argument("--max-line-chars", type=int, default=None)
    p.add_argument("--width", type=int, default=None)
    p.add_argument("--height", type=int, default=None)
    p.add_argument("--max-cps", type=float, default=20.0)
    p.add_argument("--no-condense", action="store_true",
                   help="Lewati permintaan pemadatan cue yang terlalu cepat")
    p.add_argument("--app-package", default="")
    p.add_argument("--job-id", default="")
    p.add_argument("--status-file", default=None)
    p.add_argument("--job-dir", default=None)
    args = p.parse_args(argv)

    status_file = args.status_file or (
        os.path.join(args.job_dir, "status.json") if args.job_dir else None)
    reporter = ProgressReporter(args.job_id, args.app_package or None, status_file)
    checkpoint = args.checkpoint or (
        os.path.join(args.job_dir, "translation_checkpoint.json")
        if args.job_dir else None)
    fallback = args.fallback_model
    if fallback is None and args.provider == "gemini" and args.model == DEFAULT_MODEL:
        fallback = DEFAULT_FALLBACK_MODEL

    lock_handle = None
    try:
        import fcntl
        os.makedirs(os.path.dirname(os.path.abspath(args.output)), exist_ok=True)
        lock_handle = open(args.output + ".lock", "w")
        try:
            fcntl.flock(lock_handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError:
            print("[translate_ai] GAGAL: proses lain sedang mengerjakan output yang sama.", file=sys.stderr)
            return 1
    except ImportError:
        pass
    try:
        cues = read_srt(args.input)
        if not cues:
            raise TranslationError(f"{args.input} tidak berisi cue yang bisa dibaca.")
        translator = Translator(
            provider=args.provider, model=args.model, fallback_model=fallback,
            batch_size=args.batch_size, context_size=args.context_size,
            max_line_chars=args.max_line_chars or line_chars_for(args.width, args.height),
            max_cps=args.max_cps, condense=not args.no_condense, reporter=reporter)
        log(f"{len(cues)} cue | {args.provider}/{args.model} | "
            f"batch {translator.batch_size} | {translator.max_line_chars} karakter/baris")
        result = translator.translate(cues, checkpoint)
    except (TranslationError, OSError) as exc:
        print(f"[translate_ai] GAGAL: {exc}", file=sys.stderr)
        reporter.report("translate", "Terjemahan gagal", state="failed",
                        message=str(exc), force=True)
        return 1

    write_srt(args.output, result)
    issues = check_cues(result, translator.max_line_chars, args.max_cps)
    qc_path = args.qc_file or (os.path.join(args.job_dir, "qc.json") if args.job_dir else None)
    if qc_path:
        try:
            with open(qc_path, "w", encoding="utf-8") as f:
                json.dump({"cues": len(result), "max_line_chars": translator.max_line_chars,
                           "issues": [{"cue": getattr(i,"index",None), "kind": i.kind,
                                       "detail": str(getattr(i,"detail",i))} for i in issues]},
                          f, ensure_ascii=False, indent=2)
        except OSError:
            pass
    fast = sum(1 for i in issues if i.kind == "cps")
    log(f"Selesai: {len(result)} cue ke {args.output} "
        f"({translator.calls} panggilan API, model akhir {translator.active_model}, "
        f"{fast} cue masih cepat).")
    reporter.report("translate", "Terjemahan selesai", percent=100.0,
                    message=f"{len(result)} cue diterjemahkan", force=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
