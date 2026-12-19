"""Kontrak v2.3.0: penjaga nilai duplikat dan perbaikan integrasi.

Tes penjaga di sini membaca sisi lain sungguhan — Kotlin, Gradle, manifest,
dan skrip — lalu membandingkannya.  Tes yang menulis ulang daftarnya sendiri
tidak menjaga apa pun, dan itulah cara kontrak keluarga Ter bisa putus tanpa
suara.
"""
import json
import os
import re
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from _support import REPO, SCRIPTS  # noqa: E402
import make_metadata  # noqa: E402
import srt_to_ass  # noqa: E402
import translate_ai  # noqa: E402
import tt_status  # noqa: E402


def read(*parts):
    with open(os.path.join(REPO, *parts), encoding="utf-8") as f:
        return f.read()


def kotlin(name):
    for root, _d, files in os.walk(os.path.join(REPO, "app/src/main/java")):
        if name in files:
            with open(os.path.join(root, name), encoding="utf-8") as f:
                return f.read()
    raise AssertionError(name)


class DuplicatedValuesTest(unittest.TestCase):
    def test_broadcast_names_and_payload_match_everywhere(self):
        gradle = read("app/build.gradle.kts")
        package = re.search(r'applicationId = "([^"]+)"', gradle).group(1)
        manifest = read("app/src/main/AndroidManifest.xml")
        progress, metadata = kotlin("JobProgress.kt"), kotlin("VideoMetadata.kt")
        status_py = read("app/src/main/assets/scripts/tt_status.py")
        meta_py = read("app/src/main/assets/scripts/make_metadata.py")
        for kt, py in ((progress, status_py), (metadata, meta_py)):
            suffix = re.search(r'ACTION_SUFFIX = "\.([A-Z_]+)"', kt).group(1)
            self.assertIn(f'"{suffix}"', py)
            self.assertIn(f'android:name="{package}.{suffix}"', manifest)
        extra = re.search(r'EXTRA_PAYLOAD_B64 = "([^"]+)"', progress).group(1)
        self.assertIn(f'"{extra}"', status_py)
        # Tanpa -p, penerima manifest tidak dibangunkan Android.
        self.assertIn('"-p", package', status_py)
        opener = read("app/src/main/assets/scripts/termux-url-opener")
        self.assertIn(f'APP_PACKAGE="{package}"', opener)

    def test_app_script_and_marker_versions_move_together(self):
        version = re.search(r'versionName = "([^"]+)"', read("app/build.gradle.kts")).group(1)
        self.assertEqual(re.search(r'SCRIPTS_VERSION = "([^"]+)"',
                                   kotlin("TermuxScripts.kt")).group(1), version)
        names = sorted(os.listdir(SCRIPTS))
        scripts = [n for n in names if not n.startswith("__")]
        descriptors = re.findall(r'fileName = "([^"]+)"', kotlin("TermuxScripts.kt"))
        self.assertEqual(sorted(descriptors), scripts)
        for name in scripts:
            text = read("app/src/main/assets/scripts", name)
            if name == "ter_ai.py":
                # Modul keluarga punya versi sendiri, bukan versi TermuxTube.
                self.assertRegex(text, r'TER_AI_VERSION = "\d+\.\d+\.\d+"')
                self.assertNotIn("TT_SCRIPTS_VERSION", text)
                continue
            found = re.search(r'TT_SCRIPTS_VERSION\s*=\s*"([^"]+)"', text)
            self.assertIsNotNone(found, name)
            self.assertEqual(found.group(1), version, name)

    def test_default_models_live_only_in_the_shared_module(self):
        shared = read("app/src/main/assets/scripts/ter_ai.py")
        block = re.search(r"DEFAULT_MODELS = .*?DEFAULT_FALLBACK_MODELS = \{[^}]+\}",
                          shared, re.S).group(0)
        defaults = set(re.findall(r'"(?:gemini|openrouter)": "([^"]+)"', block))
        self.assertTrue(defaults)
        others = []
        for root, _d, files in os.walk(os.path.join(REPO, "app/src/main")):
            for name in files:
                if name == "ter_ai.py" or "__pycache__" in root:
                    continue
                path = os.path.join(root, name)
                try:
                    others.append((path, open(path, encoding="utf-8").read()))
                except (UnicodeDecodeError, OSError):
                    pass
        for path, text in others:
            for model in defaults:
                self.assertNotIn(model, text, f"{model} bocor ke {path}")
            for banned in ("AiProvider", "ModelConfig", "DEFAULT_MODEL",
                           "api.openai.com", "api.groq.com",
                           "OPENAI_API_KEY", "GROQ_API_KEY"):
                self.assertNotIn(banned, text, f"{banned} masih di {path}")
        # Argumen penyedia/model tidak lagi dikirim aplikasi.
        runner = kotlin("TermuxRunner.kt")
        for arg in ('"--provider"', '"--model"', '"--fallback-model"'):
            self.assertNotIn(arg, runner)

    def test_presets_and_choices_match_the_scripts(self):
        models = kotlin("AutomationModels.kt")
        opener = read("app/src/main/assets/scripts/termux-url-opener")
        # Gaya subtitle: id, BorderStyle, dan warnanya harus sama dengan ASS.
        styles = re.findall(r'id = "(cinematic|outline|box)",.*?assSpec = "([^"]+)"',
                            models, re.S)
        self.assertEqual(sorted(x[0] for x in styles), sorted(srt_to_ass.STYLE_PRESETS))
        for name, spec in styles:
            preset = srt_to_ass.STYLE_PRESETS[name]
            self.assertIn(f"BorderStyle: {preset['border_style']}", spec)
            colours = re.findall(r"&H[0-9A-F]{8}", spec)
            self.assertTrue(colours, name)
            for c in colours:
                self.assertIn(c, (preset["outline_colour"], preset["back_colour"]), name)
        # Kualitas, bentuk hasil, mode.
        heights = re.search(r"VideoQualityOptions = listOf\(([^)]+)\)", models).group(1)
        for h in re.findall(r"\d+", heights):
            self.assertRegex(opener, rf'case "\$MAX_HEIGHT" in [^;]*\b{h}\b')
        for value in ("softsub", "hardsub"):
            self.assertIn(f'id = "{value}"', models)
            self.assertIn(value, re.search(r'case "\$OUTPUT_KIND" in ([^;]+)', opener).group(1))
        # Penyedia tidak lagi dipilih di aplikasi maupun opener.
        self.assertNotIn('case "$PROVIDER"', opener)
        self.assertNotIn("PROVIDER=", opener)
        codes = re.findall(r"code = (\d),", models)
        self.assertEqual(codes, [str(i) for i in range(1, len(codes) + 1)])
        self.assertIn("|".join(codes), opener)
        # Preset batch di layar harus muat di batas skripnya.
        settings = kotlin("SettingsScreen.kt")
        presets = [int(x) for x in re.search(r"listOf\(([\d, ]+)\)\.forEach \{ preset",
                                             settings).group(1).split(",")]
        limit = int(re.search(r"min\((\d+), batch_size\)",
                              read("app/src/main/assets/scripts/translate_ai.py")).group(1))
        self.assertTrue(all(10 <= p <= limit for p in presets))

    def test_checkpoint_survives_the_version_bump(self):
        # Sidik jari checkpoint hanya isi transkripnya, bukan versi skrip:
        # menaikkan versi tidak membuang terjemahan yang sudah selesai.
        source = read("app/src/main/assets/scripts/translate_ai.py")
        body = re.search(r"def source_fingerprint.*?\n\n", source, re.S).group(0)
        self.assertNotIn("TT_SCRIPTS_VERSION", body)


class OptionalJobTest(unittest.TestCase):
    def test_optional_payload_carries_parent_and_kind(self):
        p = tt_status.build_payload("move-1", "failed", "move",
                                    parent_job_id="film-1", job_kind="move")
        self.assertEqual((p["job_id"], p["parent_job_id"], p["job_kind"]),
                         ("move-1", "film-1", "move"))
        plain = tt_status.build_payload("film-1", "running", "download")
        self.assertNotIn("parent_job_id", plain)  # bentuk job utama tidak berubah
        self.assertIsNone(tt_status.build_payload("j", "running", "x",
                                                  percent=float("nan"))["percent"])

    def make(self, folder, sd=True):
        home = os.path.join(folder, "home")
        src = os.path.join(home, "storage", "downloads", "Film [abc12345]")
        os.makedirs(src)
        if sd:
            os.makedirs(os.path.join(home, "storage", "external-1"))
        for n in ("Film [abc12345].hardsub.mp4", "Film [abc12345].mkv",
                  "Film [abc12345].id.srt"):
            with open(os.path.join(src, n), "wb") as f:
                f.write(b"x" * 5000)
        meta = {"schema_version": 1, "version": 1, "status": "ok",
                "metadata_json_path": os.path.join(src, "Film [abc12345].metadata.json"),
                "metadata_txt_path": os.path.join(src, "Film [abc12345].metadata.txt")}
        with open(meta["metadata_json_path"], "w") as f:
            json.dump(meta, f)
        with open(meta["metadata_txt_path"], "w") as f:
            f.write("judul")
        job = os.path.join(home, ".yt_automation_tmp", "abc12345")
        os.makedirs(job)
        order = [os.path.join(src, n) for n in
                 ("Film [abc12345].hardsub.mp4", "Film [abc12345].id.srt",
                  "Film [abc12345].metadata.json")]
        tt_status.write_done(os.path.join(job, "done.json"), "film-1", "abc12345",
                             "6", order, result_title="Film")
        with open(os.path.join(job, "metadata.json"), "w") as f:
            json.dump(meta, f)
        return home, src, job

    def test_move_keeps_order_and_rewrites_records(self):
        with tempfile.TemporaryDirectory() as folder:
            home, src, job = self.make(folder)
            r = tt_status.move_folder_to_sd(home, src, mounts_text="")
            # Video pertama tetap hardsub job itu, walau MKV juga ada.
            self.assertTrue(r["outputs"][0].endswith(".hardsub.mp4"), r["outputs"])
            self.assertTrue(any(x.endswith(".mkv") for x in r["outputs"]))
            done = json.load(open(os.path.join(job, "done.json")))
            self.assertEqual(done["result_folder"], r["dest"])
            self.assertTrue(all(x.startswith(r["dest"]) for x in done["outputs"]))
            self.assertEqual(tt_status.recorded_result_folder(job), r["dest"])
            for path in (os.path.join(job, "metadata.json"),
                         os.path.join(r["dest"], "Film [abc12345].metadata.json")):
                meta = json.load(open(path))
                self.assertTrue(meta["metadata_json_path"].startswith(r["dest"]))
                self.assertEqual(meta["folder_name"], "Film [abc12345]")
            self.assertFalse(os.path.exists(src))

    def test_resend_result_and_honest_failures(self):
        with tempfile.TemporaryDirectory() as folder:
            home, src, job = self.make(folder)
            r = tt_status.resend_result(job)
            self.assertEqual(r["result_title"], "Film")
            self.assertTrue(r["outputs"][0].endswith(".hardsub.mp4"))
            os.remove(r["outputs"][1])
            again = tt_status.resend_result(job)
            self.assertIn("sudah tidak ada", again["message"])
            with self.assertRaises(OSError):
                tt_status.resend_result(os.path.join(folder, "kosong"))


class MetadataContractTest(unittest.TestCase):
    def test_shared_contract_fields(self):
        identity = make_metadata.result_identity(
            ["/dl/Film [a]/Film [a].hardsub.mp4", "/dl/Film [a]/Film [a].id.srt"],
            "/dl/Film [a]/Film [a].metadata.json")
        p = make_metadata.build_payload(status="ok", identity=identity,
                                        facts={"duration_sec": float("nan"),
                                               "width": True, "height": 720})
        self.assertEqual((p["schema_version"], p["version"], p["producer"]),
                         (1, 1, "TermuxTube"))
        self.assertEqual(p["video_file"], "Film [a].hardsub.mp4")
        self.assertEqual(p["subtitle_file"], "Film [a].id.srt")
        self.assertEqual(p["folder_name"], "Film [a]")
        self.assertIsNone(p["duration_sec"]); self.assertIsNone(p["width"])
        json.dumps(p, allow_nan=False)  # tidak ada NaN yang lolos ke berkas
        # Subtitle saja: video_file tidak dikarang.
        only = make_metadata.build_payload(
            identity=make_metadata.result_identity(["/dl/F/F.id.srt"], "/dl/F/F.metadata.json"))
        self.assertNotIn("video_file", only)

    def test_bom_metadata_is_read(self):
        with tempfile.TemporaryDirectory() as folder:
            path = os.path.join(folder, "m.json")
            with open(path, "wb") as f:
                f.write(b"\xef\xbb\xbf" + json.dumps({"status": "ok"}).encode())
            self.assertEqual(make_metadata._read_json(path)["status"], "ok")


if __name__ == "__main__":
    unittest.main()
