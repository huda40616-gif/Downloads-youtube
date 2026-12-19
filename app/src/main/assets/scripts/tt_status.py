#!/usr/bin/env python3
"""Laporkan progress job TermuxTube ke aplikasi Android.

Aplikasi mendengarkan broadcast ``<app-package>.TT_PROGRESS`` dengan extra
``payload_b64`` (JSON yang di-base64).  Modul ini satu-satunya tempat yang
tahu format payload itu, supaya skrip bash dan skrip Python tidak
masing-masing mengarang format sendiri.

Dua hal yang disengaja:

* ``am`` tidak selalu ada.  Di Termux, ``am`` datang dari paket ``termux-am``
  dan belum tentu terpasang.  Kalau tidak ditemukan, modul ini diam saja dan
  job tetap jalan -- progress yang hilang jauh lebih baik daripada film yang
  gagal diterjemahkan gara-gara pelaporan.
* ``status.json`` di folder job tetap ditulis bila jalurnya diberikan, ada
  atau tidak ada ``am``.  Itu yang membuat status bisa dibaca lagi setelah
  aplikasi ditutup, dan yang dipakai trap bash untuk tidak menimpa sebab
  kegagalan yang sudah spesifik.

Kontrak payload (jangan diubah tanpa mengubah aplikasi)::

    {"job_id": str, "state": "running"|"done"|"failed", "stage": str,
     "label": str, "current": int|null, "total": int|null,
     "percent": float|null, "message": str, "ts": int,
     "outputs": [str], "result_title": str}

``outputs`` dan ``result_title`` hanya terisi pada kabar selesai.  Daftarnya
persis yang juga masuk ``done.json``, jadi aplikasi tidak perlu menebak nama
berkas dari judul; tombol "Buka di TerClipper" memakai path persis ini.

Sejak v2.4.0 pintu yang sama juga mengirim kabar kedua yang kecil ke
TerIntegrasi (``FAMILY_EVENT`` payload v1 lewat ``ter_ai.FamilyReporter``),
karena broadcast yang diarahkan ke paket TermuxTube memang tidak pernah
diantarkan Android ke aplikasi lain.  Kabar lama tidak berubah nama atau
artinya sedikit pun.  Kegagalan yang tidak meninggalkan berkas karena itu
tetap tercatat saat itu juga, pekerjaan pilihan menyebut ``parent_job_id``,
dan persen hanya ikut bila nyata -- menunggu AI mengirim ``null``.
"""

from __future__ import annotations

import argparse
import importlib.util
import base64
import math
import re
import json
import os
import shutil
import subprocess
import sys
import time
from datetime import datetime, timezone

TT_SCRIPTS_VERSION = "2.4.0"

VALID_STATES = ("running", "done", "failed")
TERMUX_AM = "/data/data/com.termux/files/usr/bin/am"


def find_am() -> str | None:
    """Cari ``am`` di PATH dulu, lalu di lokasi baku Termux."""
    found = shutil.which("am")
    if found:
        return found
    if os.path.isfile(TERMUX_AM) and os.access(TERMUX_AM, os.X_OK):
        return TERMUX_AM
    return None


_ter_ai = None
_ter_ai_error = ""


def load_ter_ai(required: bool = False):
    """Modul bersama keluarga Ter: ~/.ter-family/ dulu, lalu sebelah skrip.

    Salinan di sebelah skrip ini adalah jaring pengaman untuk tablet yang
    deploy-nya belum lengkap, bukan sumber kebenaran kedua: deploy memang
    menyebarkan berkas yang sama persis ke ~/.ter-family/, dan modul tablet
    yang lebih baru di sana tidak pernah ditimpa aplikasi yang lebih tua.
    Modul keluarga yang rusak tidak menjatuhkan kabar TermuxTube sendiri
    selama salinan di sebelahnya sehat.

    Kabar tidak pernah menjatuhkan pekerjaan, jadi pemanggil biasa menerima
    ``None`` bila modulnya tidak ada.  Yang memang butuh AI memakai
    ``required=True`` dan mendapat sebab yang bisa dibaca ulil.
    """
    global _ter_ai, _ter_ai_error
    if _ter_ai is not None:
        return _ter_ai
    calon = [os.path.expanduser(os.path.join("~", ".ter-family", "ter_ai.py")),
             os.path.join(os.path.dirname(os.path.abspath(__file__)), "ter_ai.py")]
    sebab = []
    for path in calon:
        if not os.path.isfile(path):
            continue
        try:
            spec = importlib.util.spec_from_file_location("ter_ai", path)
            modul = importlib.util.module_from_spec(spec)
            sys.modules["ter_ai"] = modul
            spec.loader.exec_module(modul)
            _ter_ai = modul
            return modul
        except Exception as exc:            # modul rusak: coba calon berikutnya
            sebab.append(f"{path}: {type(exc).__name__}: {exc}")
            sys.modules.pop("ter_ai", None)
    _ter_ai_error = (
        "Modul bersama keluarga Ter (ter_ai.py) tidak bisa dimuat, jadi "
        "penyedia AI dan kabar ke TerIntegrasi belum bisa jalan. Tekan "
        "\"Sebarkan Skrip\" di TermuxTube, lalu jalankan lagi."
        + (" Sebabnya: " + "; ".join(sebab) if sebab else
           " Berkasnya tidak ada di ~/.ter-family/ maupun di sebelah tt_status.py."))
    if required:
        raise ImportError(_ter_ai_error)
    return None


def build_payload(
    job_id: str,
    state: str,
    stage: str,
    label: str = "",
    current: int | None = None,
    total: int | None = None,
    percent: float | None = None,
    message: str = "",
    ts: int | None = None,
    outputs: list[str] | None = None,
    result_title: str = "",
    parent_job_id: str = "",
    job_kind: str = "",
) -> dict:
    if state not in VALID_STATES:
        raise ValueError(f"state tidak dikenal: {state!r} (pilih {VALID_STATES})")
    if percent is not None and not math.isfinite(float(percent)):
        percent = None  # NaN bukan persen; lebih baik mengaku tidak tahu
    payload = {
        "job_id": str(job_id or ""),
        "state": state,
        "stage": str(stage or ""),
        "label": str(label or ""),
        # int/float eksplisit: JSON 3.0 dan 3 beda artinya bagi parser Kotlin.
        "current": None if current is None else int(current),
        "total": None if total is None else int(total),
        "percent": None if percent is None else round(float(percent), 1),
        "message": str(message or ""),
        "ts": int(time.time()) if ts is None else int(ts),
        "outputs": [str(x) for x in (outputs or []) if str(x).strip()],
        "result_title": str(result_title or ""),
    }
    # Aditif (v2.3.0): pekerjaan pilihan seperti pindah SD dan minta ulang
    # path hasil punya job_id sendiri, dan parent_job_id menunjuk film yang
    # dilayaninya.  Aplikasi lama mengabaikan dua kolom ini; kabar job utama
    # tidak membawanya sama sekali, jadi bentuknya tidak berubah.
    if str(parent_job_id or "").strip():
        payload["parent_job_id"] = str(parent_job_id).strip()
    if str(job_kind or "").strip():
        payload["job_kind"] = str(job_kind).strip()
    return payload


def write_json_atomic(path: str, data: dict) -> None:
    folder = os.path.dirname(os.path.abspath(path))
    os.makedirs(folder, exist_ok=True)
    tmp = f"{path}.tmp{os.getpid()}"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2, allow_nan=False)
        f.write("\n")
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, path)


_write_json_atomic = write_json_atomic


def send_broadcast(app_package: str | None, action_suffix: str, payload: dict,
                   am_path: str | None = None) -> bool:
    """Kirim satu broadcast ``<paket>.<action_suffix>`` ber-``payload_b64``.

    Progress (``TT_PROGRESS``) dan metadata (``TT_METADATA``) lewat pintu yang
    sama ini, jadi cara mencari ``am`` dan cara menelan kegagalannya tidak
    bisa berbeda di antara keduanya.  Mengembalikan True hanya kalau ``am``
    benar-benar dijalankan; tidak pernah melempar, karena kabar yang hilang
    tidak boleh menjatuhkan pekerjaan yang dikabarkannya.
    """
    package = (app_package or "").strip()
    if not package:
        return False
    am = am_path if am_path is not None else find_am()
    if not am:
        return False
    encoded = base64.b64encode(
        json.dumps(payload, ensure_ascii=False, allow_nan=False).encode("utf-8")
    ).decode("ascii")
    try:
        subprocess.run(
            # -p menyebut paket tujuan: tanpa itu broadcast implisit tidak
            # membangunkan penerima manifest di Android 8 ke atas, jadi
            # kabar selesai hilang begitu proses aplikasi dimatikan.
            [am, "broadcast", "-a", f"{package}.{action_suffix}",
             "-p", package, "--es", "payload_b64", encoded],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            timeout=10,
            check=False,
        )
    except (OSError, subprocess.SubprocessError):
        return False
    return True


def _send_family(payload: dict, title: str = "", am_path: str | None = None,
                 reporter=None, force: bool = False):
    """Kabar kedua ke TerIntegrasi, dari payload yang sama persis.

    Satu-satunya terjemahan kata di sini: ``job_kind`` kosong berarti
    pekerjaan utama, dan nama tahap yang dibaca manusia adalah ``label``
    TermuxTube, bukan kode tahapnya.  Persen diteruskan apa adanya -- yang
    tidak terukur sudah ``None`` di payload, dan modul bersama
    mengubahnya jadi ``null``, bukan 0.  Seluruh fungsi ini dibungkus
    supaya kabar keluarga tidak punya satu pun jalan untuk menjatuhkan
    unduhan atau terjemahan yang dikabarkannya.
    """
    try:
        ter_ai = load_ter_ai()
        if ter_ai is None or not payload.get("job_id"):
            return None
        outputs = payload.get("outputs") or []
        if reporter is None:
            reporter = ter_ai.FamilyReporter(
                "termuxtube", payload["job_id"],
                job_kind=payload.get("job_kind") or "main",
                parent_job_id=payload.get("parent_job_id", ""),
                am_path=am_path if am_path is not None else None)
        return reporter.emit(
            payload["state"], payload.get("label") or payload.get("stage") or "TermuxTube",
            payload.get("message", ""), percent=payload.get("percent"),
            title=title or payload.get("result_title", ""),
            result_path=(os.path.dirname(os.path.abspath(outputs[0]))
                         if outputs else ""),
            outputs=outputs or None,
            job_kind=payload.get("job_kind") or "main",
            force=force or payload["state"] != "running")
    except Exception:
        return None     # kabar hilang; pemindaian berkas menutup celahnya


def send_progress(
    job_id: str,
    state: str,
    stage: str,
    label: str = "",
    current: int | None = None,
    total: int | None = None,
    percent: float | None = None,
    message: str = "",
    app_package: str | None = None,
    status_file: str | None = None,
    ts: int | None = None,
    am_path: str | None = None,
    outputs: list[str] | None = None,
    result_title: str = "",
    parent_job_id: str = "",
    job_kind: str = "",
    title: str = "",
    _family_reporter=None,
    _family_force: bool = False,
) -> dict:
    """Kirim satu payload progress; kembalikan payload-nya.

    Tidak pernah melempar gara-gara broadcast gagal.  Kegagalan menulis
    ``status.json`` juga ditelan: pelaporan tidak boleh menjatuhkan job.
    Kabar keluarga ke TerIntegrasi keluar dari pintu yang sama ini, jadi
    tidak ada tahap yang bisa terkabar ke TermuxTube tetapi lupa dikabarkan
    ke TerIntegrasi.  ``title`` hanya untuk kabar keluarga; payload lama
    tidak berubah bentuknya.
    """
    payload = build_payload(
        job_id, state, stage, label, current, total, percent, message, ts,
        outputs=outputs, result_title=result_title,
        parent_job_id=parent_job_id, job_kind=job_kind,
    )
    if status_file:
        try:
            _write_json_atomic(status_file, payload)
        except OSError:
            pass

    send_broadcast(app_package, "TT_PROGRESS", payload, am_path=am_path)
    _send_family(payload, title=title, am_path=am_path,
                 reporter=_family_reporter, force=_family_force)
    return payload

class ProgressReporter:
    """Pelapor progress untuk satu job, dengan throttle opsional.

    Unduhan dan encode menghasilkan baris progress jauh lebih cepat daripada
    yang berguna bagi UI, dan tiap broadcast adalah proses ``am`` baru.
    ``min_interval`` menahan laporan biasa; ``force=True`` untuk awal/akhir
    tahap dan kegagalan, yang tidak boleh ikut tertahan.
    """

    def __init__(
        self,
        job_id: str = "",
        app_package: str | None = None,
        status_file: str | None = None,
        min_interval: float = 0.0,
        parent_job_id: str = "",
        job_kind: str = "",
        title: str = "",
        am_path: str | None = None,
    ) -> None:
        self.job_id = job_id
        self.app_package = app_package
        self.status_file = status_file
        self.min_interval = min_interval
        self.parent_job_id = parent_job_id
        self.job_kind = job_kind
        self.title = title
        self.am_path = am_path
        self._last_sent = 0.0
        # Satu pengirim keluarga untuk umur pelapor ini, jadi kabar
        # kemajuan salinan yang datang tiap detik ditahan modul bersama
        # menjadi lima detik.  Kabar berakhir dan yang dipaksa tidak
        # pernah ditahan.
        ter_ai = load_ter_ai()
        self.family = (ter_ai.FamilyReporter(
            "termuxtube", job_id, job_kind=job_kind or "main",
            parent_job_id=parent_job_id, title=title, am_path=am_path)
            if ter_ai is not None and job_id else None)

    def report(
        self,
        stage: str,
        label: str = "",
        state: str = "running",
        current: int | None = None,
        total: int | None = None,
        percent: float | None = None,
        message: str = "",
        force: bool = False,
    ) -> dict | None:
        now = time.monotonic()
        if (
            not force
            and self.min_interval > 0
            and now - self._last_sent < self.min_interval
        ):
            return None
        self._last_sent = now
        return send_progress(
            self.job_id,
            state,
            stage,
            label,
            current,
            total,
            percent,
            message,
            app_package=self.app_package,
            status_file=self.status_file,
            parent_job_id=self.parent_job_id, job_kind=self.job_kind,
            title=self.title, am_path=self.am_path,
            _family_reporter=self.family, _family_force=force,
        )


def write_done(
    done_file: str,
    job_id: str = "",
    video_id: str = "",
    mode: str = "",
    outputs: list[str] | None = None,
    message: str = "",
    result_title: str = "",
) -> dict:
    """Tulis ``done.json`` -- penanda bahwa folder job boleh dibersihkan.

    Kontrak dengan aplikasi: pembersih folder sementara hanya menghapus job
    yang punya file ini.  Job yang gagal atau masih jalan tidak punya
    penanda ini, jadi hasil unduhan dan checkpoint-nya selamat.
    """
    data = {
        "job_id": job_id,
        "video_id": video_id,
        "mode": mode,
        "outputs": list(outputs or []),
        "message": message,
        "scripts_version": TT_SCRIPTS_VERSION,
        "ts": int(time.time()),
        "result_title": result_title,
        # Folder hasil persis, diperbarui pemindahan SD.  Inilah yang membuat
        # --resend-result dan metadata sesudah pindah tidak menebak lokasi.
        "result_folder": (os.path.dirname(os.path.abspath(outputs[0]))
                          if outputs else ""),
    }
    _write_json_atomic(done_file, data)
    return data


def read_status(status_file: str) -> dict | None:
    try:
        with open(status_file, encoding="utf-8") as f:
            data = json.load(f)
    except (OSError, ValueError):
        return None
    return data if isinstance(data, dict) else None


# ---------------------------------------------------------------------------
# Lokasi hasil: kartu SD atau Downloads
#
# Di Termux kartu SD biasanya muncul sebagai ~/storage/external-1 sesudah
# termux-setup-storage, tetapi itu tidak pernah dianggap pasti.  Fungsi di
# bawah memeriksa keberadaannya, benar-benar mencoba menulis berkas kecil,
# dan membaca ruang bebas serta jenis filesystem-nya dari /proc/mounts.
# Kalau SD tidak bisa dipakai, hasilnya Downloads dengan pesan yang menyebut
# persis sebabnya -- tidak ada pemindahan diam-diam.
# ---------------------------------------------------------------------------

SD_STEPS = ("Pasang kartu SD-nya, jalankan termux-setup-storage di Termux, "
            "lalu beri izin penyimpanan saat Android bertanya.")
FAT32_LIMIT = 4 * 1024 * 1024 * 1024


def filesystem_type(path: str, mounts_text: str | None = None) -> str:
    """Jenis filesystem dari /proc/mounts; '' kalau tidak ketahuan."""
    try:
        text = mounts_text if mounts_text is not None else open(
            "/proc/mounts", encoding="utf-8", errors="ignore").read()
    except OSError:
        return ""
    real = os.path.realpath(path)
    best, best_len = "", -1
    for line in text.splitlines():
        parts = line.split()
        if len(parts) < 3:
            continue
        mount = parts[1].replace("\\040", " ")
        if (real == mount or real.startswith(mount.rstrip("/") + "/")) \
                and len(mount) > best_len:
            best, best_len = parts[2], len(mount)
    return best


def _writable(folder: str) -> bool:
    probe = os.path.join(folder, f".termuxtube-probe-{os.getpid()}")
    try:
        os.makedirs(folder, exist_ok=True)
        with open(probe, "wb") as f:
            f.write(b"ok")
            f.flush()
            os.fsync(f.fileno())
        os.remove(probe)
        return True
    except OSError:
        try:
            os.remove(probe)
        except OSError:
            pass
        return False


def _free_mb(path: str) -> int:
    try:
        st = os.statvfs(path)
        return int(st.f_bavail * st.f_frsize / 1048576)
    except OSError:
        return -1


def downloads_dir(home: str) -> str:
    if os.path.isdir(os.path.join(home, "storage")):
        return os.path.join(home, "storage", "downloads")
    return os.path.join(home, "downloads")


def choose_storage(home: str, preference: str = "sd",
                   mounts_text: str | None = None) -> dict:
    """Pilih folder hasil; kembalikan path, jenis, filesystem, dan pesannya."""
    downloads = downloads_dir(home)
    if preference != "sd":
        os.makedirs(downloads, exist_ok=True)
        return {"kind": "downloads", "out_dir": downloads,
                "fstype": filesystem_type(downloads, mounts_text),
                "free_mb": _free_mb(downloads), "fallback": False,
                "message": f"Hasil disimpan di Downloads: {downloads}"}

    candidates = [os.path.join(home, "storage", name)
                  for name in ("external-1", "external-2", "external")]
    seen, unwritable = [], []
    for cand in candidates:
        if not os.path.isdir(cand):
            continue
        real = os.path.realpath(cand)
        if real in seen:
            continue
        seen.append(real)
        folder = os.path.join(cand, "TermuxTube")
        if _writable(folder):
            free = _free_mb(folder)
            note = f", ruang bebas {free} MB" if free >= 0 else ""
            return {"kind": "sd", "out_dir": folder,
                    "fstype": filesystem_type(folder, mounts_text),
                    "free_mb": free, "fallback": False,
                    "message": f"Hasil disimpan di kartu SD: {folder}{note}."}
        unwritable.append(cand)

    if unwritable:
        reason = (f"Kartu SD terdeteksi di {unwritable[0]}, tetapi Termux tidak "
                  f"bisa menulis ke sana. {SD_STEPS}")
    elif not os.path.isdir(os.path.join(home, "storage")):
        reason = ("Penyimpanan bersama Termux belum disiapkan, jadi kartu SD "
                  f"belum terlihat. {SD_STEPS}")
    else:
        reason = ("Kartu SD tidak terdeteksi (~/storage/external-1 tidak ada). "
                  f"{SD_STEPS}")
    os.makedirs(downloads, exist_ok=True)
    return {"kind": "downloads", "out_dir": downloads,
            "fstype": filesystem_type(downloads, mounts_text),
            "free_mb": _free_mb(downloads), "fallback": True,
            "message": (f"{reason} Untuk job ini hasil disimpan di Downloads: "
                        f"{downloads}")}


def copy_with_progress(src: str, dst: str, on_percent=None,
                       fstype: str = "") -> None:
    """Salin berkas dengan persen nyata dari byte yang sudah tertulis.

    Berkas sementara di folder tujuan lalu di-rename, jadi salinan setengah
    jadi tidak pernah tampak sebagai hasil.  FAT32 ditolak di muka untuk
    berkas 4 GB ke atas, karena batas itu tidak bisa ditawar.
    """
    size = os.path.getsize(src)
    if fstype.lower() in ("vfat", "msdos", "fat", "fat32") and size >= FAT32_LIMIT:
        raise OSError(
            f"Kartu SD ini FAT32 dan berkasnya {size // 1048576} MB, padahal "
            "FAT32 menolak satu berkas 4 GB ke atas. Pilih 720p, format SD "
            "ke exFAT, atau simpan job ini ke Downloads.")
    os.makedirs(os.path.dirname(os.path.abspath(dst)), exist_ok=True)
    tmp = f"{dst}.tt-part-{os.getpid()}"
    done, last = 0, -1
    try:
        with open(src, "rb") as fin, open(tmp, "wb") as fout:
            while True:
                chunk = fin.read(1024 * 1024)
                if not chunk:
                    break
                fout.write(chunk)
                done += len(chunk)
                percent = 100 if size == 0 else int(done * 100 / size)
                if on_percent and percent != last:
                    last = percent
                    on_percent(percent, done, size)
            fout.flush()
            os.fsync(fout.fileno())
        if os.path.getsize(tmp) != size:
            raise OSError(f"Salinan {os.path.basename(dst)} tidak utuh "
                          f"({os.path.getsize(tmp)} dari {size} byte).")
        os.replace(tmp, dst)
        if os.path.getsize(dst) != size:
            raise OSError(f"Hasil {dst} ukurannya tidak cocok sesudah disalin.")
    except BaseException:
        try:
            os.remove(tmp)
        except OSError:
            pass
        raise
    if on_percent and last < 100:
        on_percent(100, size, size)

# ---------------------------------------------------------------------------
# Catatan hasil sesudah pindah, dan minta ulang path hasil
#
# Folder hasil bernama "<judul> [<id video>]" dan folder job bernama id itu,
# jadi pemindahan bisa menemukan done.json jobnya tanpa tebakan judul.
# Sesudah salinan terbukti utuh, done.json dan path di dalam metadata ikut
# menunjuk kartu SD: kalau tidak, metadata yang dibuat sesudah pindah akan
# menghidupkan lagi folder Downloads dan satu video terbelah di dua tempat.

_VIDEO_ID_IN_FOLDER = re.compile(r"\[([A-Za-z0-9_-]{6,20})\]$")


def job_dir_for_result(home: str, result_folder: str) -> str | None:
    found = _VIDEO_ID_IN_FOLDER.search(os.path.basename(os.path.abspath(result_folder)))
    if not found:
        return None
    folder = os.path.join(home, ".yt_automation_tmp", found.group(1))
    return folder if os.path.isdir(folder) else None


def _read_json_dict(path: str) -> dict | None:
    try:
        with open(path, encoding="utf-8-sig") as f:
            data = json.load(f)
    except (OSError, ValueError):
        return None
    return data if isinstance(data, dict) else None


def _remap_path(path: str, src: str, dest: str) -> str:
    path = str(path or "")
    if path == src:
        return dest
    if path.startswith(src + os.sep):
        return dest + path[len(src):]
    return path


def _output_rank(rel: str) -> tuple:
    """Urutan cadangan bila done.json tidak ada; video tetap di depan."""
    low = rel.lower()
    if low.endswith(".mkv"): rank = 0
    elif low.endswith(".hardsub.mp4"): rank = 2
    elif low.rsplit(".", 1)[-1] in ("mp4", "webm", "mov", "m4v", "ts"): rank = 1
    elif low.endswith(".id.srt"): rank = 3
    elif low.endswith(".id.ass"): rank = 4
    elif low.endswith(".metadata.json"): rank = 6
    elif low.endswith(".metadata.txt"): rank = 7
    else: rank = 5
    return (rank, rel)


def _ordered_outputs(dest: str, files: list[str], old_outputs: list[str],
                     src: str) -> list[str]:
    """Pertahankan urutan done.json jobnya, lalu sisanya berurutan tetap.

    Aplikasi mengambil video pertama, jadi urutan adalah data: folder yang
    punya MKV softsub sekaligus MP4 hardsub tidak boleh berganti video yang
    diserahkan ke TerClipper hanya karena dipindah ke kartu SD.
    """
    remaining = list(files)
    ordered = []
    for old in old_outputs:
        rel = os.path.relpath(_remap_path(str(old), src, dest), dest)
        if rel in remaining:
            ordered.append(rel); remaining.remove(rel)
    ordered += sorted(remaining, key=_output_rank)
    return [os.path.join(dest, x) for x in ordered]


def _rewrite_metadata_paths(path: str, src: str, dest: str) -> None:
    data = _read_json_dict(path)
    if data is None:
        return
    for key in ("metadata_json_path", "metadata_txt_path"):
        if isinstance(data.get(key), str):
            data[key] = _remap_path(data[key], src, dest)
    data["folder_name"] = os.path.basename(dest)
    try:
        write_json_atomic(path, data)
    except (OSError, ValueError):
        pass  # catatan lama yang gagal dirapikan tidak membatalkan pindahan utuh


def _update_job_records(home: str, src: str, dest: str,
                        outputs: list[str]) -> None:
    job = job_dir_for_result(home, src)
    if not job:
        return
    done_path = os.path.join(job, "done.json")
    done = _read_json_dict(done_path)
    if done is not None:
        done["outputs"] = outputs
        done["result_folder"] = dest
        done["moved_ts"] = int(time.time())
        try:
            write_json_atomic(done_path, done)
        except (OSError, ValueError):
            pass
    status_path = os.path.join(job, "status.json")
    status = _read_json_dict(status_path)
    if status is not None and status.get("outputs"):
        status["outputs"] = [_remap_path(str(x), src, dest)
                             for x in status["outputs"]]
        try:
            write_json_atomic(status_path, status)
        except (OSError, ValueError):
            pass
    _rewrite_metadata_paths(os.path.join(job, "metadata.json"), src, dest)


def recorded_result_folder(job_dir: str) -> str:
    """Folder hasil yang tercatat di done.json, hanya bila masih ada."""
    done = _read_json_dict(os.path.join(job_dir, "done.json")) or {}
    folder = str(done.get("result_folder") or "")
    if not folder and done.get("outputs"):
        folder = os.path.dirname(str(done["outputs"][0]))
    return folder if folder and os.path.isdir(folder) else ""


def resend_result(job_dir: str) -> dict:
    """Path hasil persis dari done.json, untuk kabar selesai yang hilang.

    Pasangan --resend-metadata untuk path: tidak ada unduhan, tidak ada API,
    dan berkas yang sudah tidak ada disebut apa adanya alih-alih dikabarkan
    seolah-olah siap.
    """
    done = _read_json_dict(os.path.join(job_dir, "done.json"))
    if done is None or not done.get("outputs"):
        raise OSError(
            "Job ini belum punya done.json, jadi path hasilnya memang belum "
            "tercatat. Jalankan videonya sampai selesai, atau cari hasilnya "
            "lewat tombol Cari Hasil di TerClipper.")
    outputs = [str(x) for x in done["outputs"]]
    present = [x for x in outputs if os.path.isfile(x)]
    missing = [os.path.basename(x) for x in outputs if not os.path.isfile(x)]
    if not present:
        raise OSError(
            "Berkas hasil yang tercatat sudah tidak ada di tempatnya "
            f"({os.path.dirname(outputs[0])}). Mungkin foldernya dipindah atau "
            "dihapus dari pengelola berkas; jalankan jobnya lagi atau cari "
            "hasilnya di TerClipper.")
    title = str(done.get("result_title") or "")
    if not title:
        try:
            title = open(os.path.join(job_dir, "title.txt"),
                         encoding="utf-8").read().strip()
        except OSError:
            title = ""
    message = f"Path hasil ditemukan lagi: {os.path.dirname(present[0])}"
    if missing:
        message += (". Sebagian berkas tercatat sudah tidak ada dan tidak "
                    f"diserahkan: {', '.join(missing)}")
    return {"outputs": present, "result_title": title, "message": message,
            "missing": missing}


def move_folder_to_sd(home: str, src: str, on_percent=None,
                      mounts_text: str | None = None) -> dict:
    """Pindahkan satu folder hasil ke SD; hanya dipanggil atas tekanan pengguna.

    Aslinya dihapus hanya sesudah tiap berkas terbukti ukurannya cocok di SD.
    Kegagalan di tengah meninggalkan asli utuh dan membuang salinan sebagian.
    """
    src = os.path.abspath(src)
    if not os.path.isdir(src):
        raise OSError(f"Folder hasil tidak ditemukan: {src}")
    files = []
    for root, _dirs, names in os.walk(src):
        for name in sorted(names):
            files.append(os.path.relpath(os.path.join(root, name), src))
    if not files:
        raise OSError(f"Folder {src} kosong, jadi tidak ada yang dipindahkan.")
    choice = choose_storage(home, "sd", mounts_text)
    if choice["kind"] != "sd":
        raise OSError(choice["message"].split(" Untuk job ini")[0] +
                      " Tidak ada yang dipindahkan.")
    total = sum(os.path.getsize(os.path.join(src, x)) for x in files)
    if choice["free_mb"] >= 0 and choice["free_mb"] * 1048576 < total + 50 * 1048576:
        raise OSError(f"Ruang kartu SD tidak cukup: bebas {choice['free_mb']} MB, "
                      f"folder ini {total // 1048576} MB. Tidak ada yang dipindahkan.")
    dest = os.path.join(choice["out_dir"], os.path.basename(src))
    if os.path.abspath(dest) == src:
        raise OSError("Folder ini sudah ada di kartu SD.")
    if os.path.isdir(dest) and os.listdir(dest):
        raise OSError(f"Di kartu SD sudah ada folder {dest}. Periksa isinya dulu; "
                      "aku tidak menimpa folder yang sudah ada.")
    job = job_dir_for_result(home, src)
    old_done = _read_json_dict(os.path.join(job, "done.json")) if job else None
    old_outputs = [str(x) for x in (old_done or {}).get("outputs") or []]
    done_before = 0
    try:
        for rel in files:
            size = os.path.getsize(os.path.join(src, rel))
            base = done_before
            def report(_p, done, _s, base=base, rel=rel):
                if on_percent:
                    on_percent(100 if total == 0 else int((base + done) * 100 / total),
                               base + done, total, rel)
            copy_with_progress(os.path.join(src, rel), os.path.join(dest, rel),
                               report, fstype=choice["fstype"])
            done_before += size
        for rel in files:
            if os.path.getsize(os.path.join(src, rel)) != os.path.getsize(os.path.join(dest, rel)):
                raise OSError(f"Salinan {rel} ukurannya tidak cocok.")
    except BaseException:
        shutil.rmtree(dest, ignore_errors=True)
        raise
    outputs = _ordered_outputs(dest, files, old_outputs, src)
    for rel in files:
        if rel.lower().endswith(".metadata.json"):
            _rewrite_metadata_paths(os.path.join(dest, rel), src, dest)
    _update_job_records(home, src, dest, outputs)
    shutil.rmtree(src)
    return {"dest": dest, "outputs": outputs,
            "message": f"Folder hasil dipindah ke kartu SD: {dest}"}

# ---------------------------------------------------------------------------
# Sakelar AI bersama, untuk layar Pengaturan
#
# Penyedia dan model diselesaikan ter_ai.py dari
# ~/.ter-family/ai-providers.json, bukan ditafsir ulang di sini dan bukan
# disimpan kedua kali di aplikasi.  Yang keluar dari fungsi-fungsi ini aman
# ditampilkan: ada atau tidaknya key, tidak lebih.

def ai_config_payload(root: str | None = None) -> dict:
    ter_ai = load_ter_ai(required=True)
    resolved = ter_ai.resolve_provider(root=root)
    return {"version": 1, "ai": resolved.as_dict(),
            "key_present": {nama: ter_ai.key_present(nama)
                            for nama in ter_ai.PROVIDERS},
            "ts": int(time.time())}


def set_gemini_model(model: str, root: str | None = None) -> dict:
    """Tulis ``models.gemini`` ke konfigurasi bersama, kolom lain utuh.

    Inilah satu-satunya perubahan sakelar yang boleh dilakukan TermuxTube,
    dan ia menulis berkas yang sama dengan TerIntegrasi, bukan pilihan
    lokal kedua.  Penyedia utama tidak disentuh: memilih model Gemini
    tidak diam-diam memindahkan pekerjaan dari OpenRouter.  Berkas ini
    tidak pernah memuat key.
    """
    ter_ai = load_ter_ai(required=True)
    nama = str(model or "").strip().removeprefix("models/")
    if (not nama or len(nama) > 200
            or any(c.isspace() for c in nama)):
        raise ValueError("Nama model itu tidak masuk akal, jadi konfigurasi "
                         "bersama tidak diubah. Pilih dari daftar Cek model "
                         "aktif, atau salin namanya persis.")
    path = ter_ai.config_path(root)
    raw = ter_ai.load_config(root=root)
    models = raw.get("models") if isinstance(raw.get("models"), dict) else {}
    models = dict(models)
    models["gemini"] = nama
    raw["models"] = models
    raw.setdefault("schema_version", 1)
    raw["updated_at"] = datetime.now(timezone.utc).isoformat()
    raw["updated_by"] = "TermuxTube"
    write_json_atomic(path, raw)
    return ai_config_payload(root=root)


def done_job_id(job_dir: str) -> str:
    """ID film yang tercatat di done.json, untuk parent pekerjaan pilihan."""
    done = _read_json_dict(os.path.join(job_dir, "done.json")) or {}
    return str(done.get("job_id") or "").strip()


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description="Kirim progress job ke aplikasi.")
    p.add_argument("--app-package", default="")
    p.add_argument("--job-id", default="")
    p.add_argument("--state", default="running", choices=VALID_STATES)
    p.add_argument("--stage", default="")
    p.add_argument("--label", default="")
    p.add_argument("--current", type=int, default=None)
    p.add_argument("--total", type=int, default=None)
    p.add_argument("--percent", type=float, default=None)
    p.add_argument("--message", default="")
    p.add_argument("--status-file", default=None)
    p.add_argument("--done-file", default=None,
                   help="Sekalian tulis done.json di jalur ini")
    p.add_argument("--video-id", default="")
    p.add_argument("--mode", default="")
    p.add_argument("--output", action="append", default=[],
                   help="File hasil; boleh diulang")
    p.add_argument("--result-title", default="",
                   help="Judul video untuk tombol Buka di TerClipper")
    p.add_argument("--print-version", action="store_true")
    p.add_argument("--print-failed-message", metavar="STATUS_JSON", default=None,
                   help="Cetak message bila status.json itu berstatus failed")
    p.add_argument("--choose-storage", choices=("sd", "downloads"), default=None)
    p.add_argument("--copy-file", nargs=2, metavar=("SRC", "DST"), default=None)
    p.add_argument("--fstype", default="")
    p.add_argument("--move-to-sd", default=None)
    p.add_argument("--parent-job-id", default="")
    p.add_argument("--job-kind", default="")
    p.add_argument("--resend-result", metavar="JOB_DIR", default=None)
    p.add_argument("--print-result-folder", metavar="JOB_DIR", default=None)
    p.add_argument("--title", default="",
                   help="Judul untuk kabar keluarga; payload lama tidak berubah")
    p.add_argument("--ai-config", action="store_true",
                   help="Kirim penyedia+model dari modul bersama ke aplikasi")
    p.add_argument("--ai-summary", action="store_true",
                   help="Cetak penyedia, model, dan ada tidaknya key (tanpa key)")
    p.add_argument("--set-gemini-model", metavar="NAMA", default=None,
                   help="Tulis models.gemini ke konfigurasi bersama")
    p.add_argument("--print-done-job-id", metavar="JOB_DIR", default=None)
    args = p.parse_args(argv)

    if args.print_done_job_id:
        found = done_job_id(args.print_done_job_id)
        if found:
            print(found); return 0
        return 1
    if args.ai_config or args.ai_summary or args.set_gemini_model is not None:
        try:
            payload = (set_gemini_model(args.set_gemini_model)
                       if args.set_gemini_model is not None
                       else ai_config_payload())
        except (ImportError, ValueError, OSError) as exc:
            print(str(exc), file=sys.stderr); return 1
        if args.ai_summary:
            ai = payload["ai"]
            print("\t".join([ai["provider"], ai["provider_name"], ai["model"],
                              "1" if payload["key_present"].get(ai["provider"]) else "0",
                              ai["source"]]))
            return 0
        sent = send_broadcast(args.app_package, "TT_AI_CONFIG", payload)
        print(json.dumps(payload, ensure_ascii=False))
        return 0 if (sent or not args.app_package) else 1
    if args.print_result_folder:
        folder = recorded_result_folder(args.print_result_folder)
        if folder:
            print(folder); return 0
        return 1
    if args.resend_result:
        try:
            result = resend_result(args.resend_result)
        except OSError as exc:
            send_progress(args.job_id, "failed", "result",
                          "Path hasil belum ditemukan", message=str(exc),
                          app_package=args.app_package,
                          parent_job_id=args.parent_job_id, job_kind="result", title=args.title)
            print(str(exc), file=sys.stderr); return 1
        send_progress(args.job_id, "done", "result", "Path hasil ditemukan",
                      percent=100, message=result["message"],
                      app_package=args.app_package, outputs=result["outputs"],
                      result_title=result["result_title"],
                      parent_job_id=args.parent_job_id, job_kind="result", title=args.title)
        print(result["message"]); return 0
    if args.choose_storage:
        choice = choose_storage(os.path.expanduser("~"), args.choose_storage)
        print("\t".join([choice["kind"], choice["out_dir"], choice["fstype"] or "-",
                          str(choice["free_mb"]), "1" if choice["fallback"] else "0",
                          choice["message"]]))
        return 0
    if args.move_to_sd:
        reporter = ProgressReporter(args.job_id, args.app_package, args.status_file,
                                    min_interval=1.0,
                                    parent_job_id=args.parent_job_id,
                                    job_kind="move", title=args.result_title or args.title)
        reporter.report("move", "Memindahkan ke kartu SD",
                        message="Memeriksa kartu SD dan menyalin folder hasil.", force=True)
        try:
            result = move_folder_to_sd(
                os.path.expanduser("~"), args.move_to_sd,
                lambda p, d, t, rel: reporter.report(
                    "move", "Memindahkan ke kartu SD", percent=float(p),
                    message=f"{rel} — {d // 1048576} dari {t // 1048576} MB",
                    force=(p >= 100)))
        except OSError as exc:
            send_progress(args.job_id, "failed", "move", "Pindah ke kartu SD gagal",
                          message=(str(exc) + " Filmnya tetap selesai dan folder "
                                   "hasilnya tidak berubah."),
                          app_package=args.app_package,
                          status_file=args.status_file,
                          parent_job_id=args.parent_job_id, job_kind="move",
                          title=args.result_title or args.title)
            print(str(exc), file=sys.stderr)
            return 1
        send_progress(args.job_id, "done", "move", "Sudah di kartu SD", percent=100,
                      message=result["message"], app_package=args.app_package,
                      status_file=args.status_file, outputs=result["outputs"],
                      result_title=args.result_title,
                      parent_job_id=args.parent_job_id, job_kind="move",
                          title=args.result_title or args.title)
        print(result["message"])
        return 0
    if args.copy_file:
        reporter = ProgressReporter(args.job_id, args.app_package,
                                    args.status_file, min_interval=1.0, title=args.title)
        name = os.path.basename(args.copy_file[1])
        def report(percent, done, size):
            reporter.report(args.stage or "save", args.label or "Menyimpan hasil",
                            percent=float(percent),
                            message=f"{name} — {done // 1048576} dari {size // 1048576} MB",
                            force=(percent >= 100))
        try:
            copy_with_progress(args.copy_file[0], args.copy_file[1], report,
                               fstype=args.fstype if args.fstype != "-" else "")
        except OSError as exc:
            print(str(exc), file=sys.stderr)
            return 1
        return 0

    if args.print_version:
        print(TT_SCRIPTS_VERSION)
        return 0
    if args.print_failed_message:
        status = read_status(args.print_failed_message)
        if status and status.get("state") == "failed" and status.get("message"):
            print(status["message"])
            return 0
        return 1

    if args.done_file:
        try:
            write_done(args.done_file, args.job_id, args.video_id, args.mode,
                       args.output, args.message, result_title=args.result_title)
        except OSError as exc:
            print(f"[tt_status] Gagal menulis done.json: {exc}", file=sys.stderr)
    send_progress(
        args.job_id, args.state, args.stage, args.label, args.current,
        args.total, args.percent, args.message,
        app_package=args.app_package, status_file=args.status_file,
        outputs=args.output, result_title=args.result_title,
        parent_job_id=args.parent_job_id, job_kind=args.job_kind,
        title=args.title,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
