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
    shutil.rmtree(src)
    return {"dest": dest, "outputs": [os.path.join(dest, x) for x in files],
            "message": f"Folder hasil dipindah ke kartu SD: {dest}"}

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
    args = p.parse_args(argv)

    if args.choose_storage:
        choice = choose_storage(os.path.expanduser("~"), args.choose_storage)
        print("\t".join([choice["kind"], choice["out_dir"], choice["fstype"] or "-",
                          str(choice["free_mb"]), "1" if choice["fallback"] else "0",
                          choice["message"]]))
        return 0
    if args.move_to_sd:
        reporter = ProgressReporter(args.job_id, args.app_package, args.status_file,
                                    min_interval=1.0)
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
                          message=str(exc), app_package=args.app_package,
                          status_file=args.status_file)
            print(str(exc), file=sys.stderr)
            return 1
        send_progress(args.job_id, "done", "done", "Selesai", percent=100,
                      message=result["message"], app_package=args.app_package,
                      status_file=args.status_file, outputs=result["outputs"],
                      result_title=args.result_title)
        print(result["message"])
        return 0
    if args.copy_file:
        reporter = ProgressReporter(args.job_id, args.app_package,
                                    args.status_file, min_interval=1.0)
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
