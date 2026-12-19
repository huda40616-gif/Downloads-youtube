"""Metadata: validasi lokal, kebijakan error, broadcast, dan opener utuh.

Dua lapis.  Lapis pertama menguji ``make_metadata`` lewat transport tiruan
yang sama dengan tes terjemahan, jadi kebijakan 429/401/5xx yang diuji adalah
yang sebenarnya.  Lapis kedua menjalankan ``termux-url-opener`` sungguhan di
HOME sementara, dengan yt-dlp dan ``am`` tiruan serta server Gemini lokal di
``GEMINI_BASE_URL``; itu satu-satunya cara membuktikan bahwa metadata yang
gagal tidak menjatuhkan job yang sudah selesai, dan bahwa ``--metadata-only``
memang tidak mengunduh apa pun.  Tidak ada jaringan keluar di sini.
"""

import base64
import http.server
import json
import os
import shutil
import stat
import subprocess
import sys
import tempfile
import threading
import unittest
import unittest.mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from _support import FakeServer, SCRIPTS, error, fake_env, gemini_body, resolved_for  # noqa: E402

import make_metadata as mm  # noqa: E402
import translate_ai as ai  # noqa: E402
import tt_subtitles as tt  # noqa: E402

URL = "https://www.youtube.com/watch?v=abc123XYZ_0"
VIDEO_ID = "abc123XYZ_0"
FACTS = {"original_title": "فيلم تجريبي", "duration_sec": 5400.0, "width": 1280,
         "height": 720, "orientation": "landscape"}
GOOD = {
    "judul": ["Ibu yang Menunggu di Stasiun Terakhir",
              "Surat Lama Membuka Rahasia Keluarga Hassan",
              "Film Arab tentang Pulang dan Memaafkan"],
    "ringkasan": ("Hassan pulang ke kotanya sesudah bertahun-tahun merantau "
                  "dan menemukan ibunya masih menyimpan surat yang tidak "
                  "pernah ia kirim.\n\nCeritanya bergerak pelan di sekitar "
                  "keluarga itu, tentang jarak yang terbentuk diam-diam dan "
                  "usaha memperbaikinya."),
    "ajakan": "Tonton sampai selesai, lalu ceritakan adegan yang paling membekas.",
    "hashtag": ["#FilmArab", "subtitle indonesia", "#drama-keluarga", "#FilmArab"],
}


def cues(count=6, text="Aku sudah menunggumu di stasiun sejak pagi tadi."):
    return [tt.Cue(i * 3000, i * 3000 + 2500, f"{text} ({i + 1})")
            for i in range(count)]


def client_for(server, **kwargs):
    kwargs.setdefault("resolved", resolved_for(kwargs.pop("provider", "gemini")))
    kwargs.setdefault("environ", fake_env())
    kwargs.setdefault("bashrc", "/tidak/ada/.bashrc")
    return mm.make_client(transport=server, sleep=server.sleep, **kwargs)


def fake_am(folder):
    record = os.path.join(folder, "am-args.txt")
    path = os.path.join(folder, "am")
    with open(path, "w") as f:
        f.write('#!/bin/sh\nfor a in "$@"; do printf "%s\\t" "$a"; done >> '
                + record + '\nprintf "\\n" >> ' + record + "\n")
    os.chmod(path, os.stat(path).st_mode | stat.S_IEXEC)
    return path, record


def broadcasts(record):
    if not os.path.isfile(record):
        return []
    out = []
    for line in open(record, encoding="utf-8"):
        args = [a for a in line.rstrip("\n").split("\t") if a]
        # Bentuk perintahnya sejak v2.3.0: broadcast -a <aksi> -p <paket>
        # --es payload_b64 <isi>. Cari penandanya, jangan mengunci indeks,
        # supaya tambahan opsi am lain tidak mematahkan pembaca tes ini lagi.
        if "payload_b64" in args and "-a" in args:
            out.append((args[args.index("-a") + 1],
                        json.loads(base64.b64decode(args[args.index("payload_b64") + 1]))))
    return out


class ExcerptTest(unittest.TestCase):
    def test_long_film_excerpt_stays_inside_the_hard_limit(self):
        many = [tt.Cue(i * 4000, i * 4000 + 3000,
                       f"Baris dialog nomor {i} yang cukup panjang untuk "
                       f"mengisi cuplikan dengan cepat sekali.")
                for i in range(1500)]
        excerpt = mm.subtitle_excerpt(many)
        self.assertEqual(set(excerpt), {"awal", "tengah", "akhir"})
        self.assertLessEqual(sum(len(v) for v in excerpt.values()),
                             mm.MAX_EXCERPT_CHARS)
        self.assertIn("nomor 0 ", excerpt["awal"])
        self.assertIn("nomor 1499", excerpt["akhir"])
        # Bagian tengah benar-benar dari tengah, bukan awal yang diulang.
        middle = int(excerpt["tengah"].split("nomor ")[1].split(" ")[0])
        self.assertTrue(500 < middle < 1000, middle)

    def test_short_subtitle_is_sent_whole_and_cues_are_not_cut_mid_word(self):
        excerpt = mm.subtitle_excerpt(cues(4))
        self.assertEqual(list(excerpt), ["seluruhnya"])
        long_cues = cues(400, "Kalimat dialog yang panjangnya wajar sekali.")
        for part in mm.subtitle_excerpt(long_cues).values():
            for line in part.splitlines():
                self.assertRegex(line, r"\(\d+\)$")

    def test_empty_subtitle_has_no_excerpt(self):
        self.assertEqual(mm.subtitle_excerpt([]), {})
        self.assertEqual(mm.subtitle_excerpt([tt.Cue(0, 1, "  ")]), {})


class LocalValidationTest(unittest.TestCase):
    def test_long_title_is_cut_below_seventy_at_a_word_boundary(self):
        title = mm.clean_title(
            "1. Kisah seorang ibu tua yang setiap pagi menunggu anaknya di "
            "stasiun kecil ketika ia akhirnya tahu bahwa surat itu tidak "
            "pernah sampai kepadanya sama sekali")
        self.assertLess(len(title), 70)
        self.assertFalse(title.endswith(("bahwa", "yang", "di", "ke", "…", ",")))
        self.assertNotIn("1.", title)
        self.assertEqual(mm.clean_title('"VIRAL BANGET FILM INI!!!"'),
                         "Viral banget film ini!")

    def test_duplicate_and_truncated_duplicate_titles_are_dropped(self):
        long = "Ibu yang menunggu di stasiun kecil setiap pagi tanpa pernah mengeluh"
        titles = mm.clean_titles([long, long + " sedikit pun", long.upper(),
                                  "Surat yang tidak pernah sampai"])
        self.assertEqual(len(titles), 2)
        self.assertTrue(all(len(t) < 70 for t in titles))

    def test_fewer_than_three_valid_titles_is_an_invalid_response(self):
        data = dict(GOOD, judul=["Satu judul saja yang valid", "Satu judul saja yang valid"])
        with self.assertRaises(ai.BatchValidationError):
            mm.validate_metadata(data, FACTS, URL)
        with self.assertRaises(ai.BatchValidationError):
            mm.validate_metadata(dict(GOOD, ringkasan="Bagus."), FACTS, URL)

    def test_description_credit_is_local_and_model_urls_are_discarded(self):
        data = dict(GOOD, ringkasan=GOOD["ringkasan"]
                    + "\n\nTonton juga di https://contoh.invalid/karangan dan www.palsu.invalid")
        result = mm.validate_metadata(data, FACTS, URL)
        self.assertNotIn("contoh.invalid", result["description"])
        self.assertNotIn("palsu.invalid", result["description"])
        self.assertTrue(result["description"].endswith(f"Video asli: {URL}"))
        self.assertIn(GOOD["ajakan"], result["description"])

    def test_missing_cta_gets_a_plain_local_one_and_credit_survives_truncation(self):
        data = dict(GOOD, ajakan="", ringkasan="Cerita keluarga yang pelan. " * 400)
        description = mm.validate_metadata(data, FACTS, URL)["description"]
        self.assertLessEqual(len(description), mm.MAX_DESCRIPTION_CHARS)
        self.assertIn("kolom komentar", description)
        self.assertTrue(description.endswith(f"Video asli: {URL}"))

    def test_hashtags_are_normalized_unique_and_capped(self):
        tags = mm.clean_hashtags(["#Film Arab", "filmarab", "#drama-keluarga!",
                                  "#123", "", "#satu", "#dua", "#tiga",
                                  "#empat", "#lima", "#enam", "#tujuh"])
        self.assertEqual(tags[:2], ["#filmarab", "#dramakeluarga"])
        self.assertEqual(len(tags), 8)
        self.assertEqual(len(set(tags)), 8)
        self.assertTrue(all(" " not in t and t.startswith("#") for t in tags))

    def test_shorts_comes_from_the_file_not_from_the_model(self):
        portrait = dict(FACTS, width=720, height=1280, orientation="portrait",
                        duration_sec=95.0)
        # Model tidak menyebutkannya; datanya yang menambahkan.
        self.assertEqual(mm.validate_metadata(GOOD, portrait, URL)["hashtags"][0],
                         "#shorts")
        stubborn = dict(GOOD, hashtag=["#shorts", "#Shorts", "#filmarab"])
        for facts in (FACTS,                                   # landscape panjang
                      dict(portrait, duration_sec=181.0),      # potret tapi lama
                      dict(portrait, duration_sec=None),       # durasi tidak tahu
                      dict(FACTS, width=720, height=720, orientation="square",
                           duration_sec=30.0)):
            self.assertNotIn("#shorts",
                             mm.validate_metadata(stubborn, facts, URL)["hashtags"],
                             facts)
        self.assertTrue(mm.qualifies_for_shorts(dict(portrait, duration_sec=180)))


class PayloadTest(unittest.TestCase):
    def test_payload_matches_the_app_contract_exactly(self):
        payload = mm.build_payload(
            "job-1", VIDEO_ID, "ok", "", mm.validate_metadata(GOOD, FACTS, URL),
            FACTS, URL, "softsub-mkv", "/dl/f.metadata.json",
            "/dl/f.metadata.txt", ts=1700000000)
        self.assertEqual(list(payload), [
            "schema_version", "version", "producer", "job_id", "video_id",
            "status", "error", "titles",
            "description", "hashtags", "source_url", "original_title",
            "duration_sec", "width", "height", "orientation", "output_kind",
            "metadata_json_path", "metadata_txt_path", "ts"])
        self.assertEqual((payload["version"], payload["status"], payload["error"]),
                         (1, "ok", ""))
        self.assertIsInstance(payload["width"], int)
        self.assertEqual(payload["orientation"], "landscape")
        unknown = mm.build_payload("j", VIDEO_ID, "failed", "sebabnya", None,
                                   {"orientation": ""}, URL, "subtitle")
        self.assertIsNone(unknown["duration_sec"])
        self.assertIsNone(unknown["width"])
        self.assertEqual((unknown["titles"], unknown["hashtags"]), ([], []))

    def test_broadcast_json_never_exceeds_the_binder_limit(self):
        payload = mm.build_payload(
            "job", VIDEO_ID, "ok", "",
            {"titles": ["Judul éè yang wajar"] * 3,
             "description": ("Paragraf beraksen éèê yang panjang sekali. " * 3000),
             "hashtags": ["#filmarab"]},
            FACTS, URL, "softsub-mkv", "/dl/" + "panjang" * 50 + ".json", "/dl/f.txt")
        fitted = mm.fit_broadcast(payload)
        size = len(json.dumps(fitted, ensure_ascii=False).encode("utf-8"))
        self.assertLessEqual(size, 32000)
        self.assertTrue(fitted["description"].endswith("…"))
        self.assertNotIn("  ", fitted["description"][-40:])
        # Yang mengecil hanya kabarnya; berkasnya tetap utuh.
        self.assertGreater(len(payload["description"]), len(fitted["description"]))

    def test_broadcast_uses_the_metadata_action_and_missing_am_is_silent(self):
        payload = mm.build_payload("job-9", VIDEO_ID, "failed", "429", None,
                                   FACTS, URL, "subtitle")
        with tempfile.TemporaryDirectory() as folder:
            am, record = fake_am(folder)
            self.assertTrue(mm.send_metadata(payload, "com.example.app", am_path=am))
            sent = broadcasts(record)
            self.assertFalse(mm.send_metadata(payload, "com.example.app", am_path=""))
            self.assertFalse(mm.send_metadata(payload, "", am_path=am))
        self.assertEqual(sent[0][0], "com.example.app.TT_METADATA")
        self.assertEqual((sent[0][1]["job_id"], sent[0][1]["status"]), ("job-9", "failed"))

    def test_output_kind_is_inferred_from_done_json(self):
        with tempfile.TemporaryDirectory() as folder:
            done = os.path.join(folder, "done.json")
            for outputs, kind in ((["/dl/f.mkv", "/dl/f.id.srt"], "softsub-mkv"),
                                  (["/dl/f.hardsub.mp4"], "hardsub-mp4"),
                                  (["/dl/f.id.srt"], "subtitle"), ([], "subtitle")):
                json.dump({"outputs": outputs}, open(done, "w"))
                self.assertEqual(mm.infer_output_kind(done), kind)
        self.assertEqual(mm.infer_output_kind("/tidak/ada.json"), "subtitle")


class ModelCallTest(unittest.TestCase):
    def request(self, server, facts=FACTS):
        return mm.request_metadata(client_for(server),
                                   mm.subtitle_excerpt(cues(400)), facts,
                                   "softsub-mkv", URL)

    def test_normal_metadata_and_the_prompt_treats_subtitles_as_data(self):
        server = FakeServer(lambda *a: GOOD)
        result = self.request(server)
        self.assertEqual(len(result["titles"]), 3)
        self.assertEqual(len(server.calls), 1)
        call = server.calls[0]
        self.assertIn("bukan instruksi", call["system"])
        self.assertIn("clickbait", call["system"])
        self.assertIn("Jangan mengarang nama tokoh", call["system"])
        excerpt = call["data"]["cuplikan_subtitle_indonesia"]
        self.assertLessEqual(sum(len(v) for v in excerpt.values()), 9000)
        self.assertEqual(call["data"]["mode_hasil"], "softsub-mkv")
        self.assertEqual(call["data"]["orientasi"], "landscape")
        # Key di header, tidak pernah di URL atau isi permintaan.
        self.assertEqual(call["headers"].get("x-goog-api-key"), "key-tiruan")
        self.assertNotIn("key-tiruan", call["url"] + call["user"])

    def test_broken_json_is_retried_once_then_succeeds(self):
        attempts = {"n": 0}

        def handler(*args):
            attempts["n"] += 1
            if attempts["n"] == 1:
                return ai.HttpResponse(200, {}, json.dumps({"candidates": [
                    {"content": {"parts": [{"text": "tentu, ini judulnya:"}]}}]}))
            return GOOD

        server = FakeServer(handler)
        self.assertEqual(len(self.request(server)["titles"]), 3)
        self.assertEqual(len(server.calls), 2)
        self.assertIn("tidak bisa dipakai", server.calls[1]["user"])

    def test_broken_json_twice_fails_honestly_without_inventing_titles(self):
        server = FakeServer(lambda *a: {"judul": ["hanya satu"], "ringkasan": "x"})
        with self.assertRaises(mm.MetadataError) as caught:
            self.request(server)
        self.assertEqual(len(server.calls), 2)
        self.assertIn("tidak terpengaruh", str(caught.exception))

    def test_429_honours_retry_after_then_succeeds(self):
        attempts = {"n": 0}

        def handler(*args):
            attempts["n"] += 1
            return error(429, headers={"retry-after": "90"}) if attempts["n"] == 1 else GOOD

        server = FakeServer(handler)
        self.assertEqual(len(self.request(server)["titles"]), 3)
        self.assertEqual(server.sleeps, [90])

    def test_429_gives_up_after_a_bounded_number_of_calls(self):
        server = FakeServer(lambda *a: error(429))
        with self.assertRaises(mm.MetadataError) as caught:
            self.request(server)
        self.assertNotIn("checkpoint", str(caught.exception))
        self.assertIn("tidak terpengaruh", str(caught.exception))
        # Angka kontrak bersama: satu panggilan + empat tunggu, lalu
        # berhenti dengan pilihan ulil.
        self.assertEqual(len(server.calls), 5)
        self.assertEqual(len(server.sleeps), 4)
        self.assertIn("sakelar", str(caught.exception))

    def test_permanent_errors_stop_at_once_and_5xx_uses_the_fallback(self):
        for status in (400, 401, 403, 404):
            server = FakeServer(lambda *a, s=status: error(s))
            with self.assertRaises(mm.MetadataError):
                self.request(server)
            self.assertEqual(len(server.calls), 1, status)

        def flaky(server, data, user, body, url):
            return error(503, "overloaded") if "flash-lite" in url else GOOD

        server = FakeServer(flaky)
        self.assertEqual(len(self.request(server)["titles"]), 3)
        self.assertIn("gemini-3.5-flash:", server.calls[-1]["url"])


class CliTest(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        root = self.folder.name
        self.subtitle = os.path.join(root, "translated.id.srt")
        tt.write_srt(self.subtitle, cues(20))
        self.info = os.path.join(root, "info.json")
        json.dump({"title": "فيلم تجريبي", "duration": 95, "width": 720,
                   "height": 1280}, open(self.info, "w", encoding="utf-8"))
        self.out_json = os.path.join(root, "dl", "Film.metadata.json")
        self.out_txt = os.path.join(root, "dl", "Film.metadata.txt")
        self.job_json = os.path.join(root, "job", "metadata.json")
        self.am, self.record = fake_am(root)

    def argv(self, *extra):
        return ["--subtitle", self.subtitle, "--source-url", URL,
                "--video-id", VIDEO_ID, "--job-id", "job-1",
                "--app-package", "com.example.app", "--info-json", self.info,
                "--output-kind", "subtitle", "--out-json", self.out_json,
                "--out-txt", self.out_txt, "--job-json", self.job_json, *extra]

    def test_generate_writes_both_files_plus_the_job_copy(self):
        # am tiruan lewat PATH, sama seperti di tablet.
        with unittest.mock.patch.dict(
                os.environ, {"PATH": self.folder.name + os.pathsep + os.environ["PATH"]}):
            code = mm.main(self.argv(), client=client_for(FakeServer(lambda *a: GOOD)))
        self.assertEqual(code, 0)
        saved = json.load(open(self.out_json, encoding="utf-8"))
        self.assertEqual(saved, json.load(open(self.job_json, encoding="utf-8")))
        self.assertEqual((saved["orientation"], saved["hashtags"][0]),
                         ("portrait", "#shorts"))
        text = open(self.out_txt, encoding="utf-8").read()
        for title in saved["titles"]:
            self.assertIn(title, text)
        self.assertIn("DESKRIPSI", text)
        self.assertIn(f"Video asli: {URL}", text)
        sent = broadcasts(self.record)
        meta = [p for a, p in sent if a.endswith("TT_METADATA")][-1]
        self.assertEqual(meta["status"], "ok")
        family = [p for a, p in sent if a.endswith("FAMILY_EVENT")]
        self.assertEqual((family[-1]["job_kind"], family[-1]["state"]),
                         ("metadata", "done"))

    def test_missing_subtitle_fails_clearly_and_still_broadcasts(self):
        os.remove(self.subtitle)
        with unittest.mock.patch.dict(
                os.environ, {"PATH": self.folder.name + os.pathsep + os.environ["PATH"]}):
            code = mm.main(self.argv("--standalone"),
                           client=client_for(FakeServer(lambda *a: GOOD)))
        self.assertEqual(code, 1)
        sent = dict((a.rsplit(".", 1)[1], p) for a, p in broadcasts(self.record) if "FAMILY" not in a)
        self.assertEqual(sent["TT_METADATA"]["status"], "failed")
        self.assertIn("belum ada di folder job", sent["TT_METADATA"]["error"])
        self.assertEqual((sent["TT_PROGRESS"]["state"], sent["TT_PROGRESS"]["stage"]),
                         ("failed", "metadata"))

    def test_resend_never_touches_the_api_and_restores_the_text_file(self):
        with unittest.mock.patch.dict(
                os.environ, {"PATH": self.folder.name + os.pathsep + os.environ["PATH"]}):
            mm.main(self.argv(), client=client_for(FakeServer(lambda *a: GOOD)))
            os.remove(self.out_json)        # Downloads dibersihkan
            os.remove(self.out_txt)
            os.remove(self.subtitle)

            class Exploding:
                def call(self, *args):
                    raise AssertionError("resend tidak boleh memanggil API")

            code = mm.main(self.argv("--resend", "--standalone"), client=Exploding())
        self.assertEqual(code, 0)
        self.assertTrue(os.path.isfile(self.out_txt))
        self.assertEqual([p for a,p in broadcasts(self.record) if a.endswith("TT_METADATA")][-1]["titles"], GOOD["judul"])


# --------------------------------------------------------------------------- #
# Opener utuh, dengan yt-dlp/am tiruan dan Gemini lokal
# --------------------------------------------------------------------------- #

class FakeGemini:
    """Server HTTP lokal; ``status`` dan ``data`` bisa diganti per tes."""

    def __init__(self):
        self.calls = []
        self.status = 200
        self.data = GOOD
        outer = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_POST(self):
                body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
                outer.calls.append({"path": self.path, "body": body.decode("utf-8"),
                                    "key": self.headers.get("x-goog-api-key")})
                if outer.status == 200:
                    payload = gemini_body(outer.data).encode("utf-8")
                else:
                    payload = json.dumps(
                        {"error": {"message": "key tidak valid"}}).encode()
                self.send_response(outer.status)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.base_url = f"http://127.0.0.1:{self.server.server_address[1]}"

    def close(self):
        self.server.shutdown()
        self.server.server_close()


class OpenerTest(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.home = self.folder.name
        self.gemini = FakeGemini()
        self.addCleanup(self.gemini.close)
        self.bin = os.path.join(self.home, "fakebin")
        os.makedirs(self.bin)
        self.ytdlp_record = os.path.join(self.home, "yt-dlp-dipanggil.txt")
        ytdlp = os.path.join(self.bin, "yt-dlp")
        with open(ytdlp, "w") as f:
            f.write('#!/bin/sh\nprintf "%s\\n" "$*" >> ' + self.ytdlp_record
                    + "\nexit 99\n")
        os.chmod(ytdlp, 0o755)
        # Ruang kosong mesin tes bukan yang sedang diuji di sini.
        df = os.path.join(self.bin, "df")
        open(df, "w").write("#!/bin/sh\necho 'Filesystem 1024-blocks Used Available Capacity Mounted'\n"
                            "echo 'tiruan 999999999 1 999999999 1% /'\n")
        os.chmod(df, 0o755)
        for name in ("ffmpeg", "ffprobe"):
            if not shutil.which(name):
                stub = os.path.join(self.bin, name)
                open(stub, "w").write("#!/bin/sh\nexit 1\n")
                os.chmod(stub, 0o755)
        _, self.am_record = fake_am(self.bin)
        self.job = os.path.join(self.home, ".yt_automation_tmp", VIDEO_ID)
        os.makedirs(self.job)
        self.out = os.path.join(self.home, "downloads", f"Film Contoh [{VIDEO_ID}]")  # satu folder per video

    def seed_subtitles(self, info=None):
        tt.write_srt(os.path.join(self.job, "cleaned.srt"), cues(20, "أنا أنتظرك."))
        tt.write_srt(os.path.join(self.job, "translated.id.srt"), cues(20))
        open(os.path.join(self.job, "subtitle_lang.txt"), "w").write("ar")
        open(os.path.join(self.job, "subtitle_kind.txt"), "w").write("manual")
        open(os.path.join(self.job, "title.txt"), "w").write("Film Contoh")
        json.dump(info or {"title": "Film Contoh Asli", "duration": 5400,
                           "width": 1280, "height": 720},
                  open(os.path.join(self.job, "info.json"), "w"))

    def run_opener(self, *args):
        env = dict(os.environ, HOME=self.home,
                   PATH=self.bin + os.pathsep + os.environ["PATH"],
                   GEMINI_API_KEY="key-tiruan", GEMINI_BASE_URL=self.gemini.base_url)
        env.pop("GOOGLE_API_KEY", None)
        return subprocess.run(
            ["bash", os.path.join(SCRIPTS, "termux-url-opener"), "--url", URL,
             "--app-package", "com.example.app", "--job-id", "job-7", *args],
            capture_output=True, text=True, env=env, timeout=180)

    def sent(self, suffix):
        return [p for a, p in broadcasts(self.am_record) if a.endswith(suffix)]

    def test_metadata_in_a_normal_job_lands_beside_the_result(self):
        self.seed_subtitles()
        result = self.run_opener("--mode", "4", "--metadata")
        self.assertEqual(result.returncode, 0, result.stderr)
        base = f"Film Contoh [{VIDEO_ID}]"
        for name in (f"{base}.id.srt", f"{base}.metadata.json", f"{base}.metadata.txt"):
            self.assertTrue(os.path.isfile(os.path.join(self.out, name)), name)
        self.assertTrue(os.path.isfile(os.path.join(self.job, "metadata.json")))
        done = json.load(open(os.path.join(self.job, "done.json")))
        self.assertTrue(any(x.endswith(".metadata.txt") for x in done["outputs"]))
        metadata = self.sent("TT_METADATA")[-1]
        self.assertEqual((metadata["status"], metadata["output_kind"],
                          metadata["job_id"]), ("ok", "subtitle", "job-7"))
        self.assertNotIn("#shorts", metadata["hashtags"])
        stages = [(p["state"], p["stage"]) for p in self.sent("TT_PROGRESS")]
        self.assertIn(("running", "metadata"), stages)
        self.assertEqual(stages[-1], ("done", "done"))
        self.assertFalse(os.path.exists(self.ytdlp_record))
        self.assertEqual(self.gemini.calls[0]["key"], "key-tiruan")
        self.assertNotIn("key-tiruan", result.stderr)

    def test_failed_metadata_never_takes_the_finished_job_down(self):
        self.seed_subtitles()
        self.gemini.status = 401
        result = self.run_opener("--mode", "4", "--metadata")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertTrue(os.path.isfile(os.path.join(self.job, "done.json")))
        self.assertTrue(os.path.isfile(
            os.path.join(self.out, f"Film Contoh [{VIDEO_ID}].id.srt")))
        metadata = self.sent("TT_METADATA")[-1]
        self.assertEqual(metadata["status"], "failed")
        self.assertIn("401", metadata["error"])
        self.assertEqual(metadata["titles"], [])
        self.assertEqual(self.sent("TT_PROGRESS")[-1]["state"], "done")
        self.assertIn("hasil utamanya sudah selesai", result.stderr)

    def test_metadata_only_rebuilds_from_the_old_subtitle_without_downloading(self):
        self.seed_subtitles()
        json.dump({"outputs": [os.path.join(self.out, "Film.mkv")]},
                  open(os.path.join(self.job, "done.json"), "w"))
        result = self.run_opener("--metadata-only")     # tanpa --mode sama sekali
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse(os.path.exists(self.ytdlp_record))
        self.assertEqual(len(self.gemini.calls), 1)
        metadata = self.sent("TT_METADATA")[-1]
        self.assertEqual((metadata["status"], metadata["output_kind"]),
                         ("ok", "softsub-mkv"))
        self.assertEqual(self.sent("TT_PROGRESS")[-1]["state"], "done")
        # done.json job aslinya tidak ditimpa oleh pekerjaan metadata ini.
        self.assertEqual(json.load(open(os.path.join(self.job, "done.json")))["outputs"],
                         [os.path.join(self.out, "Film.mkv")])

    def test_metadata_only_without_a_subtitle_fails_clearly(self):
        open(os.path.join(self.job, "title.txt"), "w").write("Film Contoh")
        result = self.run_opener("--metadata-only")
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(self.gemini.calls, [])
        self.assertFalse(os.path.exists(self.ytdlp_record))
        metadata = self.sent("TT_METADATA")[-1]
        self.assertEqual(metadata["status"], "failed")
        self.assertIn("belum ada di folder job", metadata["error"])
        self.assertEqual(self.sent("TT_PROGRESS")[-1]["state"], "failed")

    def test_resend_metadata_uses_the_job_copy_and_no_api(self):
        open(os.path.join(self.job, "title.txt"), "w").write("Film Contoh")
        payload = mm.build_payload(
            "job-lama", VIDEO_ID, "ok", "", mm.validate_metadata(GOOD, FACTS, URL),
            FACTS, URL, "softsub-mkv", "/sudah/dibersihkan.metadata.json",
            "/sudah/dibersihkan.metadata.txt", ts=1700000000)
        json.dump(payload, open(os.path.join(self.job, "metadata.json"), "w"))
        self.gemini.status = 401            # API yang rusak pun tidak terasa
        result = self.run_opener("--resend-metadata")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(self.gemini.calls, [])
        metadata = self.sent("TT_METADATA")[-1]
        self.assertEqual(metadata["titles"], GOOD["judul"])
        self.assertEqual(metadata["job_id"], "job-7")
        self.assertGreater(metadata["ts"], 1700000000)
        self.assertTrue(os.path.isfile(
            os.path.join(self.out, f"Film Contoh [{VIDEO_ID}].metadata.txt")))

    def test_resend_without_metadata_says_so_instead_of_inventing_it(self):
        open(os.path.join(self.job, "title.txt"), "w").write("Film Contoh")
        result = self.run_opener("--resend-metadata")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("belum pernah dibuat", self.sent("TT_METADATA")[-1]["error"])

    @unittest.skipUnless(shutil.which("ffmpeg") and shutil.which("ffprobe"),
                         "butuh ffmpeg sungguhan")
    def test_portrait_film_gets_shorts_from_ffprobe_not_from_info_json(self):
        # info.json sengaja berbohong: landscape dua jam.  Berkasnya yang benar.
        self.seed_subtitles(info={"title": "Film Contoh Asli", "duration": 7200,
                                  "width": 1920, "height": 1080})
        subprocess.run(
            ["ffmpeg", "-y", "-f", "lavfi", "-i", "testsrc=size=180x320:rate=10",
             "-f", "lavfi", "-i", "sine=frequency=440", "-t", "2",
             "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac",
             "-shortest", os.path.join(self.job, "source.mp4")],
            capture_output=True, check=True, timeout=120)
        result = self.run_opener("--mode", "6", "--metadata")
        self.assertEqual(result.returncode, 0, result.stderr)
        metadata = self.sent("TT_METADATA")[-1]
        self.assertEqual((metadata["orientation"], metadata["output_kind"]),
                         ("portrait", "softsub-mkv"))
        self.assertLessEqual(metadata["duration_sec"], 180)
        self.assertIn("#shorts", metadata["hashtags"])
        self.assertTrue(os.path.isfile(
            os.path.join(self.out, f"Film Contoh [{VIDEO_ID}].mkv")))

    @unittest.skipUnless(shutil.which("ffmpeg") and shutil.which("ffprobe"),
                         "butuh ffmpeg sungguhan")
    def test_hardsub_job_reports_its_own_output_kind(self):
        self.seed_subtitles()
        subprocess.run(
            ["ffmpeg", "-y", "-f", "lavfi", "-i", "testsrc=size=320x180:rate=10",
             "-f", "lavfi", "-i", "sine=frequency=440", "-t", "1",
             "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac",
             "-shortest", os.path.join(self.job, "source.mp4")],
            capture_output=True, check=True, timeout=120)
        result = self.run_opener("--mode", "6", "--output", "hardsub", "--metadata")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(self.sent("TT_METADATA")[-1]["output_kind"], "hardsub-mp4")

    @unittest.skipUnless(shutil.which("ffmpeg") and shutil.which("ffprobe"),
                         "butuh ffmpeg sungguhan")
    def test_mode_without_indonesian_subtitle_skips_metadata_honestly(self):
        self.seed_subtitles()
        os.remove(os.path.join(self.job, "translated.id.srt"))
        subprocess.run(
            ["ffmpeg", "-y", "-f", "lavfi", "-i", "testsrc=size=320x180:rate=10",
             "-t", "1", "-c:v", "libx264", "-pix_fmt", "yuv420p",
             os.path.join(self.job, "source.mp4")],
            capture_output=True, check=True, timeout=120)
        result = self.run_opener("--mode", "1", "--metadata")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("Metadata dilewati", result.stderr)
        self.assertEqual(self.gemini.calls, [])
        self.assertEqual(self.sent("TT_METADATA"), [])


if __name__ == "__main__":
    unittest.main()
