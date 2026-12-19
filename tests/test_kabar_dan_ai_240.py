"""Kabar langsung TerIntegrasi dan sakelar AI bersama (v2.4.0).

Yang dibuktikan di sini bukan niatnya, melainkan argumen ``am`` yang
benar-benar keluar, berkas konfigurasi yang benar-benar dibaca dan ditulis,
dan URL yang benar-benar dipakai transport tiruan.  Tes penjaga membaca sisi
lain sungguhan — Kotlin, manifest, shell deploy — karena daftar yang ditulis
ulang di tes tidak menjaga apa pun.
"""
import base64
import gzip
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from _support import (FakeServer, REPO, SCRIPTS, echo_handler, error,  # noqa: E402
                      fake_env, make_translator)

import make_metadata as mm  # noqa: E402
import translate_ai as ai  # noqa: E402
import tt_status  # noqa: E402
import tt_subtitles as tt  # noqa: E402

ter_ai = tt_status.load_ter_ai(required=True)
KEY = "key-sangat-rahasia-12345"
GOOD = {"judul": ["Satu judul yang wajar", "Judul kedua yang beda",
                  "Judul ketiga yang lain lagi"],
        "ringkasan": "Ringkasan pendek tentang keluarga itu.\n\nParagraf kedua.",
        "ajakan": "Tonton sampai selesai.",
        "hashtag": ["#FilmArab", "#drama"]}
FACTS = {"original_title": "فيلم", "duration_sec": 5400.0, "width": 1280,
         "height": 720, "orientation": "landscape"}


def fake_am(folder):
    record = os.path.join(folder, "am-args.txt")
    path = os.path.join(folder, "am")
    with open(path, "w") as f:
        f.write('#!/bin/sh\nfor a in "$@"; do printf "%s\\t" "$a"; done >> '
                + record + '\nprintf "\\n" >> ' + record + "\n")
    os.chmod(path, 0o755)
    return path, record


def broadcasts(record):
    out = []
    if os.path.isfile(record):
        for line in open(record, encoding="utf-8"):
            args = [a for a in line.rstrip("\n").split("\t") if a]
            out.append((args, args[args.index("-a") + 1],
                        json.loads(base64.b64decode(
                            args[args.index("payload_b64") + 1]))))
    return out


def cues(n=2):
    return [tt.Cue(i * 3000, i * 3000 + 2000, f"أنا أنتظرك {i}.") for i in range(n)]


def write_config(root, data):
    path = ter_ai.config_path(root)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f)
    return path


def read(*parts):
    with open(os.path.join(REPO, *parts), encoding="utf-8") as f:
        return f.read()


def kotlin(name):
    for root, _d, files in os.walk(os.path.join(REPO, "app/src/main/java")):
        if name in files:
            with open(os.path.join(root, name), encoding="utf-8") as f:
                return f.read()
    raise AssertionError(name)


class FamilyBroadcastTest(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.am, self.record = fake_am(self.folder.name)

    def family(self):
        return [(a, p) for a, action, p in broadcasts(self.record)
                if action.endswith("FAMILY_EVENT")]

    def test_second_broadcast_is_explicit_small_and_v1(self):
        tt_status.send_progress(
            "film-1", "done", "done", "Selesai", percent=100,
            message="Pesan " + "panjang " * 400, app_package="com.example.app",
            am_path=self.am, title="Judul " + "x" * 500,
            outputs=[f"/dl/Film/{'n' * 400}-{i}.mkv" for i in range(30)])
        sent = broadcasts(self.record)
        self.assertEqual([a for _x, a, _p in sent],
                         ["com.example.app.TT_PROGRESS",
                          "id.ulil.terintegrasi.FAMILY_EVENT"])
        args, event = self.family()[0]
        self.assertEqual(args[args.index("-p") + 1], "id.ulil.terintegrasi")
        self.assertEqual(args.count("--es"), 1)          # satu extra saja
        self.assertEqual(event["v"], 1)
        self.assertEqual((event["app"], event["job_id"], event["state"],
                          event["job_kind"]), ("termuxtube", "film-1", "done", "main"))
        for field in ("event_id", "stage", "percent", "message", "ts",
                      "title", "result_path", "outputs"):
            self.assertIn(field, event)
        self.assertLessEqual(
            len(json.dumps(event, ensure_ascii=False).encode()), 6000)
        # Kabar lama tidak berubah bentuk: judul keluarga tidak ikut.
        self.assertNotIn("title", sent[0][2])
        self.assertEqual(sent[0][2]["job_id"], "film-1")

    def test_unmeasured_percent_stays_null(self):
        tt_status.send_progress("film-1", "running", "translate", "Menunggu AI",
                                percent=None, app_package="com.example.app",
                                am_path=self.am)
        self.assertIsNone(self.family()[0][1]["percent"])
        self.assertEqual(self.family()[0][1]["stage"], "Menunggu AI")

    def test_failure_without_any_file_is_recorded_at_once(self):
        # Tidak ada status_file, tidak ada hasil, tidak ada folder job.
        tt_status.send_progress("manual-1-2", "failed", "download",
                                "Mengunduh video",
                                message="Video tidak bisa diakses.",
                                app_package="com.example.app", am_path=self.am)
        event = self.family()[0][1]
        self.assertEqual((event["state"], event["job_kind"]), ("failed", "main"))
        self.assertIn("tidak bisa diakses", event["message"])
        self.assertEqual(sorted(os.listdir(self.folder.name)), ["am", "am-args.txt"])

    def test_optional_kinds_carry_their_own_id_and_parent(self):
        for kind in ("metadata", "move", "result"):
            tt_status.send_progress(f"film-1-{kind}", "done", kind, "Berhasil",
                                    percent=100, app_package="com.example.app",
                                    am_path=self.am, parent_job_id="film-1",
                                    job_kind=kind)
        events = [p for _a, p in self.family()]
        self.assertEqual([e["job_kind"] for e in events],
                         ["metadata", "move", "result"])
        self.assertTrue(all(e["parent_job_id"] == "film-1" for e in events))
        self.assertEqual(len({e["job_id"] for e in events}), 3)
        self.assertEqual(len({e["event_id"] for e in events}), 3)
        self.assertTrue(all(e["job_kind"] not in ter_ai.FAMILY_COUNTED_KINDS
                            for e in events))

    def test_family_failure_never_takes_the_job_down(self):
        payload = tt_status.send_progress("film-1", "running", "download",
                                          "Mengunduh", percent=10,
                                          app_package="com.example.app",
                                          am_path="/tidak/ada/am")
        self.assertEqual(payload["percent"], 10.0)

    def test_resend_result_cli_reports_result_kind(self):
        job = os.path.join(self.folder.name, "job")
        os.makedirs(job)
        env = dict(os.environ, PATH=self.folder.name + os.pathsep + os.environ["PATH"],
                   HOME=self.folder.name)
        result = subprocess.run(
            [sys.executable, os.path.join(SCRIPTS, "tt_status.py"),
             "--resend-result", job, "--job-id", "result-1",
             "--parent-job-id", "film-1", "--app-package", "com.example.app"],
            capture_output=True, text=True, env=env, timeout=60)
        self.assertEqual(result.returncode, 1)
        event = self.family()[-1][1]
        self.assertEqual((event["job_kind"], event["state"], event["parent_job_id"]),
                         ("result", "failed", "film-1"))


class SharedConfigTest(unittest.TestCase):
    def test_missing_broken_and_old_config_all_mean_gemini_default(self):
        with tempfile.TemporaryDirectory() as root:
            resolved = ter_ai.resolve_provider(root=root)
            self.assertEqual((resolved.provider, resolved.source),
                             ("gemini", "bawaan"))
            path = ter_ai.config_path(root)
            os.makedirs(os.path.dirname(path))
            open(path, "w").write("{bukan json")
            self.assertEqual(ter_ai.resolve_provider(root=root).provider, "gemini")
            write_config(root, {"default": "groq", "models": {"groq": "x"}})
            resolved = ter_ai.resolve_provider(root=root)
            self.assertEqual((resolved.provider, resolved.source),
                             ("gemini", "bawaan"))

    def test_setting_gemini_model_keeps_everything_else(self):
        with tempfile.TemporaryDirectory() as root:
            write_config(root, {"schema_version": 1, "default": "openrouter",
                                "enabled": {"gemini": True, "openrouter": True},
                                "models": {"openrouter": "model/pilihan"},
                                "kolom_masa_depan": {"tetap": 1},
                                "updated_by": "TerIntegrasi"})
            payload = tt_status.set_gemini_model("models/gemini-baru", root=root)
            raw = json.load(open(ter_ai.config_path(root)))
            self.assertEqual(raw["default"], "openrouter")   # penyedia utuh
            self.assertEqual(raw["models"], {"openrouter": "model/pilihan",
                                             "gemini": "gemini-baru"})
            self.assertEqual(raw["kolom_masa_depan"], {"tetap": 1})
            self.assertEqual(payload["ai"]["provider"], "openrouter")
            self.assertEqual(payload["ai"]["models"]["gemini"], "gemini-baru")
            self.assertEqual(payload["ai"]["module_version"], ter_ai.TER_AI_VERSION)
            for bad in ("", "ada spasi", "x" * 201):
                with self.assertRaises(ValueError):
                    tt_status.set_gemini_model(bad, root=root)

    def test_missing_config_does_not_invent_a_provider_choice(self):
        with tempfile.TemporaryDirectory() as root:
            tt_status.set_gemini_model("gemini-baru", root=root)
            raw = json.load(open(ter_ai.config_path(root)))
            self.assertNotIn("default", raw)
            self.assertEqual(ter_ai.resolve_provider(root=root).model, "gemini-baru")


class SwitchTest(unittest.TestCase):
    def translate_and_metadata(self, root):
        common = dict(root=root, environ=fake_env(KEY), bashrc="/tidak/ada")
        t_server = FakeServer(echo_handler())
        ai.Translator(transport=t_server, sleep=t_server.sleep, condense=False,
                      **common).translate(cues(2))
        m_server = FakeServer(lambda *a: GOOD)
        client = mm.make_client(transport=m_server, sleep=m_server.sleep, **common)
        mm.request_metadata(client, {"seluruhnya": "dialog"}, FACTS, "subtitle",
                            "https://www.youtube.com/watch?v=abc")
        return t_server.calls[0], m_server.calls[0]

    def test_switch_changes_the_provider_both_jobs_actually_use(self):
        with tempfile.TemporaryDirectory() as root:
            for call in self.translate_and_metadata(root):
                self.assertIn("generativelanguage.googleapis.com", call["url"])
            write_config(root, {"schema_version": 1, "default": "openrouter",
                                "models": {"openrouter": "vendor/model-pilihan",
                                           "gemini": "gemini-pilihan"}})
            for call in self.translate_and_metadata(root):
                self.assertIn("openrouter.ai", call["url"])
                self.assertEqual(call["body"]["model"], "vendor/model-pilihan")
                self.assertNotIn("gemini-pilihan", json.dumps(call["body"]))
            write_config(root, {"schema_version": 1, "default": "gemini",
                                "models": {"gemini": "gemini-pilihan"}})
            for call in self.translate_and_metadata(root):
                self.assertIn("gemini-pilihan:", call["url"])

    def test_contract_numbers_and_waiting_percent(self):
        call = ai.AiCall.__init__.__defaults__
        # temperature ada di badan permintaan, bukan cuma di komentar.
        server = FakeServer(echo_handler())
        make_translator(server).translate(cues(1))
        self.assertEqual(
            server.calls[0]["body"]["generationConfig"]["temperature"], 0.3)
        import inspect
        params = inspect.signature(ai.AiCall.__init__).parameters
        self.assertEqual(params["max_rate_retries"].default, 4)
        self.assertEqual(params["max_server_retries"].default, 2)
        self.assertIs(params["use_fallback"].default, True)
        self.assertIsNotNone(call)

    def test_rate_limit_honours_retry_after_then_stops_with_a_choice(self):
        reports = []

        class Reporter:
            def report(self, stage, label, percent=None, message="", force=False, **kw):
                reports.append((stage, label, percent, message))

        server = FakeServer(lambda *a: error(429, "kuota habis",
                                             {"retry-after": "37"}))
        translator = make_translator(server, reporter=Reporter(), api_key=KEY)
        with self.assertRaises(ai.TranslationError) as caught:
            translator.translate(cues(2))
        # Retry-After jadi lantai tunggunya; backoff yang lebih panjang menang.
        self.assertEqual(server.sleeps, [37.0, 37.0, 60.0, 120.0])
        self.assertEqual(len(server.calls), 5)
        self.assertTrue(all("generativelanguage" in c["url"] for c in server.calls),
                        "limit tidak boleh pindah penyedia diam-diam")
        message = str(caught.exception)
        self.assertIn("sakelar", message.lower())
        self.assertNotIn(KEY, message)
        waits = [r for r in reports if r[1] == "Menunggu AI"]
        self.assertTrue(waits)
        self.assertTrue(all(r[2] is None for r in waits))

    def test_permanent_error_stops_at_once(self):
        server = FakeServer(lambda *a: error(401, "key ditolak"))
        with self.assertRaises(ai.PermanentError):
            make_translator(server, api_key=KEY).translate(cues(2))
        self.assertEqual((len(server.calls), server.sleeps), (1, []))

    def test_key_never_leaves_the_header(self):
        with tempfile.TemporaryDirectory() as root:
            am, record = fake_am(root)
            server = FakeServer(lambda *a: error(401, f"key {KEY} ditolak"))
            translator = make_translator(server, api_key=KEY)
            with self.assertRaises(ai.PermanentError) as caught:
                translator.translate(cues(2))
            tt_status.send_progress("film-1", "failed", "translate",
                                    "Menerjemahkan", message=str(caught.exception),
                                    app_package="com.example.app", am_path=am)
            for text in (server.calls[0]["url"], json.dumps(server.calls[0]["body"]),
                         str(caught.exception), open(record).read(),
                         repr(translator._ai._client),
                         json.dumps(tt_status.ai_config_payload(root=root))):
                self.assertNotIn(KEY, text)
            self.assertIn(KEY, json.dumps(server.calls[0]["headers"]))


class CopyAndDeployTest(unittest.TestCase):
    # Sidik ter_ai.py v1.0.0.  Memperbarui modul bersama berarti mengubah
    # angka ini dengan sadar, sesudah salinannya memang diganti.
    SIDIK = "8425557045cfc47d894f7b8796e9b07493da2ec1a3e3b86827e0bd58935b8857"

    def test_copy_is_word_for_word_the_shared_module(self):
        with open(os.path.join(SCRIPTS, "ter_ai.py"), "rb") as f:
            copy = f.read()
        self.assertEqual(hashlib.sha256(copy).hexdigest(), self.SIDIK)
        canonical = os.path.join(REPO, "..", "..", "ter-family", "ter_ai.py")
        if os.path.isfile(canonical):
            with open(canonical, "rb") as f:
                self.assertEqual(copy, f.read())

    def _deploy_shell(self):
        source = kotlin("TermuxRunner.kt")
        version = re.search(r'SCRIPTS_VERSION = "([^"]+)"',
                            kotlin("TermuxScripts.kt")).group(1)

        def block(name):
            return source.split(f"fun {name}", 1)[1].split('"""', 2)[1]

        names = re.findall(r'fileName = "([^"]+)"', kotlin("TermuxScripts.kt"))
        parts = [block("deployPreamble")]
        parts += [f"check_existing '{n}'" for n in names]
        parts.append(block("deployRefusalGate"))
        for name in names:
            with open(os.path.join(SCRIPTS, name), "rb") as f:
                payload = base64.b64encode(gzip.compress(f.read())).decode()
            parts.append(f"install_script '{name}' '{payload}'")
        parts.append("echo '[PERINGATAN] font dilewati di tes'")
        parts.append(block("deploySharedModule"))
        parts.append(block("deployEpilogue"))
        shell = "\n".join(parts).replace("§", "$")
        shell = shell.replace("${TermuxScripts.SCRIPTS_VERSION}", version)
        return "\n".join(x[6:] if x.startswith("      ") else
                         x[4:] if x.startswith("    ") else x
                         for x in shell.splitlines())

    def _deploy(self, home):
        return subprocess.run(["bash", "-lc", self._deploy_shell()],
                              capture_output=True, text=True, input="\n",
                              env={**os.environ, "HOME": home}, timeout=120)

    def test_deploy_new_old_and_newer_module(self):
        with tempfile.TemporaryDirectory() as home:
            result = self._deploy(home)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertEqual(hashlib.sha256(
                open(os.path.join(home, ".ter-family/ter_ai.py"), "rb").read()
            ).hexdigest(), self.SIDIK)
            self.assertEqual(len(os.listdir(os.path.join(home, "bin"))), 7)

        with tempfile.TemporaryDirectory() as home:
            os.makedirs(os.path.join(home, ".ter-family"))
            open(os.path.join(home, ".ter-family/ter_ai.py"), "w").write(
                'TER_AI_VERSION = "0.9.0"\n# lama\n')
            result = self._deploy(home)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            backups = [d for d in os.listdir(os.path.join(home, ".ter-family"))
                       if d.startswith("backup-")]
            self.assertEqual(len(backups), 1)
            self.assertIn("# lama", open(os.path.join(
                home, ".ter-family", backups[0], "ter_ai.py")).read())

        with tempfile.TemporaryDirectory() as home:
            os.makedirs(os.path.join(home, ".ter-family"))
            open(os.path.join(home, ".ter-family/ter_ai.py"), "w").write(
                'TER_AI_VERSION = "9.0.0"\n# lebih baru\n')
            result = self._deploy(home)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn("[LEWATI]", result.stdout)
            self.assertIn("# lebih baru",
                          open(os.path.join(home, ".ter-family/ter_ai.py")).read())
            self.assertTrue(os.path.isfile(os.path.join(home, "bin/tt_status.py")))


class GuardTest(unittest.TestCase):
    def test_ai_config_action_matches_kotlin_manifest_and_python(self):
        package = re.search(r'applicationId = "([^"]+)"',
                            read("app/build.gradle.kts")).group(1)
        suffix = re.search(r'ACTION_SUFFIX = "\.([A-Z_]+)"',
                           kotlin("AiShared.kt")).group(1)
        self.assertIn(f'"{suffix}"', read("app/src/main/assets/scripts/tt_status.py"))
        self.assertIn(f'android:name="{package}.{suffix}"',
                      read("app/src/main/AndroidManifest.xml"))
        self.assertIn(f'android:name="{ter_ai.FAMILY_PACKAGE}"',
                      read("app/src/main/AndroidManifest.xml"))
        self.assertIn(ter_ai.FAMILY_PACKAGE, kotlin("TermuxRunner.kt"))

    def test_optional_kinds_match_kotlin_and_the_shared_module(self):
        kinds = set(re.findall(r'"(\w+)"', re.search(
            r"OPTIONAL_KINDS = setOf\(([^)]+)\)", kotlin("JobProgress.kt")).group(1)))
        self.assertEqual(kinds, {"metadata", "move", "result"})
        self.assertTrue(kinds <= set(ter_ai.FAMILY_JOB_KINDS))
        self.assertFalse(kinds & set(ter_ai.FAMILY_COUNTED_KINDS))
        opener = read("app/src/main/assets/scripts/termux-url-opener")
        for kind in kinds:
            self.assertTrue(kind in opener or kind in read(
                "app/src/main/assets/scripts/tt_status.py"), kind)

    def test_key_names_match_kotlin_sync_and_shared_module(self):
        runner = kotlin("TermuxRunner.kt")
        known = re.search(r"known = \[([^\]]+)\]", runner).group(1)
        self.assertEqual(set(re.findall(r'"([A-Z_]+)"', known)),
                         {names[0] for names in ter_ai.API_KEY_ENV.values()})

    def test_mode_5_is_hidden_but_still_runnable(self):
        models = ""
        for root, _d, files in os.walk(os.path.join(REPO, "app/src/main/java")):
            for name in files:
                if name.endswith(".kt"):
                    models += open(os.path.join(root, name), encoding="utf-8").read()
        self.assertIn("TRANSCRIPT_LEGACY_5", models)
        opener = read("app/src/main/assets/scripts/termux-url-opener")
        self.assertRegex(opener, r"5\)|4\|5|MODE.*5")

    def test_legacy_arguments_are_accepted_but_ignored(self):
        with tempfile.TemporaryDirectory() as root:
            source = os.path.join(root, "in.srt")
            tt.write_srt(source, cues(1))
            env = dict(os.environ, HOME=root)
            env.pop("GEMINI_API_KEY", None); env.pop("GOOGLE_API_KEY", None)
            result = subprocess.run(
                [sys.executable, os.path.join(SCRIPTS, "translate_ai.py"),
                 "--input", source, "--output", os.path.join(root, "out.srt"),
                 "--provider", "groq", "--model", "model-lama",
                 "--fallback-model", "lain"],
                capture_output=True, text=True, env=env, timeout=60)
            text = result.stdout + result.stderr
            self.assertIn("diabaikan", text)
            self.assertIn("GEMINI_API_KEY", text)   # sakelarnya Gemini, bukan Groq


if __name__ == "__main__":
    unittest.main()
