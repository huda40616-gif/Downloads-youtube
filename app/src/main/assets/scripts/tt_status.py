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
"""

from __future__ import annotations

import argparse
import base64
import json
import os
import shutil
import subprocess
import sys
import time

TT_SCRIPTS_VERSION = "2.2.0"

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
) -> dict:
    if state not in VALID_STATES:
        raise ValueError(f"state tidak dikenal: {state!r} (pilih {VALID_STATES})")
    return {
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


def write_json_atomic(path: str, data: dict) -> None:
    folder = os.path.dirname(os.path.abspath(path))
    os.makedirs(folder, exist_ok=True)
    tmp = f"{path}.tmp{os.getpid()}"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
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
        json.dumps(payload, ensure_ascii=False).encode("utf-8")
    ).decode("ascii")
    try:
        subprocess.run(
            [am, "broadcast", "-a", f"{package}.{action_suffix}",
             "--es", "payload_b64", encoded],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            timeout=10,
            check=False,
        )
    except (OSError, subprocess.SubprocessError):
        return False
    return True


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
) -> dict:
    """Kirim satu payload progress; kembalikan payload-nya.

    Tidak pernah melempar gara-gara broadcast gagal.  Kegagalan menulis
    ``status.json`` juga ditelan: pelaporan tidak boleh menjatuhkan job.
    """
    payload = build_payload(
        job_id, state, stage, label, current, total, percent, message, ts,
        outputs=outputs, result_title=result_title,
    )
    if status_file:
        try:
            _write_json_atomic(status_file, payload)
        except OSError:
            pass

    send_broadcast(app_package, "TT_PROGRESS", payload, am_path=am_path)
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
    ) -> None:
        self.job_id = job_id
        self.app_package = app_package
        self.status_file = status_file
        self.min_interval = min_interval
        self._last_sent = 0.0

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
        )


def write_done(
    done_file: str,
    job_id: str = "",
    video_id: str = "",
    mode: str = "",
    outputs: list[str] | None = None,
    message: str = "",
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
    args = p.parse_args(argv)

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
                       args.output, args.message)
        except OSError as exc:
            print(f"[tt_status] Gagal menulis done.json: {exc}", file=sys.stderr)
    send_progress(
        args.job_id, args.state, args.stage, args.label, args.current,
        args.total, args.percent, args.message,
        app_package=args.app_package, status_file=args.status_file,
        outputs=args.output, result_title=args.result_title,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
