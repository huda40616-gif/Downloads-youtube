import json
import os
import sys
import tempfile
import unittest
import unittest.mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from _support import FakeServer, echo_handler, error, make_translator  # noqa: E402

import translate_ai as ai  # noqa: E402
import tt_subtitles as tt  # noqa: E402


def cues(n=4, step=3000):
    return [tt.Cue(i * step, i * step + 2000, f"جملة رقم {i + 1}.") for i in range(n)]


class ValidationTest(unittest.TestCase):
    def test_swapped_ids_are_rejected_even_when_the_count_matches(self):
        data = {"terjemahan": [{"id": 2, "teks": "Pertama."},
                               {"id": 1, "teks": "Kedua."}]}
        with self.assertRaises(ai.MismatchError):
            ai.validate_translations([1, 2], data)

    def test_duplicate_and_missing_ids_are_rejected(self):
        for items in ([{"id": 1, "teks": "a"}, {"id": 1, "teks": "b"}],
                      [{"id": 1, "teks": "a"}],
                      [{"id": 1, "teks": "a"}, {"id": 3, "teks": "b"}]):
            with self.assertRaises(ai.MismatchError):
                ai.validate_translations([1, 2], {"terjemahan": items})

    def test_empty_cue_is_a_failure_not_arabic_filler(self):
        data = {"terjemahan": [{"id": 1, "teks": "Ada."}, {"id": 2, "teks": "  "}]}
        with self.assertRaises(ai.BatchValidationError) as caught:
            ai.validate_translations([1, 2], data)
        self.assertNotIsInstance(caught.exception, ai.MismatchError)


class ErrorPolicyTest(unittest.TestCase):
    def test_404_stops_after_one_call_and_names_the_retired_model(self):
        server = FakeServer(lambda *a: error(404, "model not found"))
        translator = make_translator(server, model="gemini-lama",
                                     fallback_model="gemini-3.5-flash")
        with self.assertRaises(ai.PermanentError) as caught:
            translator.translate(cues(8))
        self.assertEqual(len(server.calls), 1)
        self.assertEqual(server.sleeps, [])
        message = str(caught.exception)
        self.assertIn("gemini-lama", message)
        self.assertIn("pensiun", message)
        self.assertIn("Cek model", message)

    def test_401_and_400_are_not_retried_or_split(self):
        for status in (400, 401, 403):
            server = FakeServer(lambda *a, s=status: error(s))
            with self.assertRaises(ai.PermanentError):
                make_translator(server).translate(cues(8))
            self.assertEqual(len(server.calls), 1, status)

    def test_429_honours_retry_after_with_a_long_backoff(self):
        attempts = {"n": 0}

        def handler(server, data, user, body, url):
            attempts["n"] += 1
            if attempts["n"] == 1:
                return error(429, headers={"retry-after": "90"})
            if attempts["n"] == 2:
                return error(429)               # tanpa petunjuk server
            return echo_handler()(server, data, user, body, url)

        server = FakeServer(handler)
        result = make_translator(server).translate(cues(2))
        self.assertEqual(len(result), 2)
        self.assertEqual(server.sleeps[0], 90)  # Retry-After, bukan tebakan
        self.assertGreaterEqual(server.sleeps[1], 15)

    def test_429_eventually_gives_up_and_keeps_the_checkpoint(self):
        server = FakeServer(lambda *a: error(429))
        with tempfile.TemporaryDirectory() as folder:
            checkpoint = os.path.join(folder, "cp.json")
            with self.assertRaises(ai.TranslationError) as caught:
                make_translator(server, max_rate_retries=2).translate(
                    cues(2), checkpoint)
            self.assertIn("checkpoint", str(caught.exception))
        self.assertEqual(len(server.calls), 3)
        self.assertEqual(len(server.sleeps), 2)

    def test_503_retries_then_moves_to_the_fallback_model(self):
        def handler(server, data, user, body, url):
            if "gemini-3.5-flash-lite" in url:
                return error(503, "overloaded")
            return echo_handler()(server, data, user, body, url)

        server = FakeServer(handler)
        translator = make_translator(server)
        self.assertEqual(len(translator.translate(cues(2))), 2)
        urls = [c["url"] for c in server.calls]
        self.assertEqual(sum("flash-lite" in u for u in urls), 3)
        self.assertIn("gemini-3.5-flash:", urls[-1])
        self.assertEqual(translator.active_model, "gemini-3.5-flash")

    def test_only_a_mismatch_splits_the_batch(self):
        def handler(server, data, user, body, url):
            items = data["terjemahkan"]
            if len(items) > 2:                  # model kehilangan satu cue
                items = items[:-1]
            return {"terjemahan": [{"id": i["id"], "teks": f"Baris {i['id']}."}
                                   for i in items]}

        server = FakeServer(handler)
        result = make_translator(server, batch_size=4).translate(cues(4))
        self.assertEqual([c.plain for c in result],
                         [f"Baris {i}." for i in range(1, 5)])
        self.assertEqual(server.requested_ids, [[1, 2, 3, 4], [1, 2], [3, 4]])
        self.assertEqual(server.sleeps, [])

    def test_broken_json_retries_the_same_batch_without_splitting(self):
        attempts = {"n": 0}

        def handler(server, data, user, body, url):
            attempts["n"] += 1
            if attempts["n"] == 1:
                return ai.HttpResponse(200, {}, json.dumps({"candidates": [
                    {"content": {"parts": [{"text": "maaf, ini bukan JSON"}]}}]}))
            return echo_handler()(server, data, user, body, url)

        server = FakeServer(handler)
        make_translator(server, batch_size=4).translate(cues(4))
        self.assertEqual(server.requested_ids, [[1, 2, 3, 4], [1, 2, 3, 4]])


class CheckpointTest(unittest.TestCase):
    def test_resume_never_calls_a_finished_batch_again(self):
        source = cues(4)
        with tempfile.TemporaryDirectory() as folder:
            checkpoint = os.path.join(folder, "cp.json")

            def dies_on_second(server, data, user, body, url):
                if data["terjemahkan"][0]["id"] > 2:
                    return error(404, "model not found")
                return {"terjemahan": [{"id": i["id"], "teks": f"Awal {i['id']}."}
                                       for i in data["terjemahkan"]],
                        "glosarium": {"خالد": "Khalid"}}

            first = FakeServer(dies_on_second)
            with self.assertRaises(ai.PermanentError):
                make_translator(first, batch_size=2).translate(source, checkpoint)
            saved = json.loads(open(checkpoint, encoding="utf-8").read())
            self.assertEqual(sorted(saved["translations"]), ["1", "2"])
            self.assertEqual(saved["glossary"], {"خالد": "Khalid"})

            second = FakeServer(echo_handler("Lanjutan"))
            result = make_translator(second, batch_size=2).translate(source, checkpoint)
            self.assertEqual(second.requested_ids, [[3, 4]])   # 1-2 tidak dipanggil
            self.assertEqual([c.plain for c in result],
                             ["Awal 1.", "Awal 2.", "Lanjutan 3.", "Lanjutan 4."])
            # Glosarium dan terjemahan terakhir ikut terbawa ke batch lanjutan.
            sent = second.calls[0]["data"]
            self.assertEqual(sent["glosarium"], {"خالد": "Khalid"})
            self.assertEqual(sent["konteks_sebelum"][-1]["indonesia"], "Awal 2.")

    def test_checkpoint_for_a_different_transcript_is_ignored(self):
        with tempfile.TemporaryDirectory() as folder:
            checkpoint = os.path.join(folder, "cp.json")
            make_translator(FakeServer(echo_handler()), batch_size=2).translate(
                cues(2), checkpoint)
            server = FakeServer(echo_handler("Baru"))
            changed = [tt.Cue(0, 2000, "نص مختلف تماماً."), tt.Cue(3000, 5000, "وآخر.")]
            make_translator(server, batch_size=2).translate(changed, checkpoint)
            self.assertEqual(server.requested_ids, [[1, 2]])


class RequestShapeTest(unittest.TestCase):
    def test_timestamps_never_leave_the_tablet(self):
        server = FakeServer(echo_handler())
        make_translator(server).translate(cues(3))
        user = server.calls[0]["user"]
        self.assertNotIn("-->", user)
        self.assertNotIn("00:00", user)
        self.assertEqual(server.calls[0]["data"]["terjemahkan"][0],
                         {"id": 1, "teks": "جملة رقم 1."})

    def test_context_carries_source_both_ways_and_recent_translation(self):
        server = FakeServer(echo_handler())
        make_translator(server, batch_size=2, context_size=2).translate(cues(6))
        middle = server.calls[1]["data"]
        self.assertEqual([i["id"] for i in middle["konteks_sebelum"]], [1, 2])
        self.assertEqual([i["id"] for i in middle["konteks_sesudah"]], [5, 6])
        self.assertEqual(middle["konteks_sebelum"][0]["indonesia"], "Terjemahan 1.")

    def test_gemini_key_travels_in_a_header_not_the_url(self):
        server = FakeServer(echo_handler())
        make_translator(server).translate(cues(1))
        self.assertNotIn("key-tiruan", server.calls[0]["url"])
        self.assertEqual(server.calls[0]["headers"]["x-goog-api-key"], "key-tiruan")

    def test_openai_and_groq_use_plain_http_chat(self):
        for provider, host in (("openai", "api.openai.com"),
                               ("groq", "api.groq.com")):
            server = FakeServer(echo_handler())
            result = make_translator(server, provider=provider, model="m",
                                     fallback_model=None).translate(cues(2))
            self.assertEqual(len(result), 2)
            self.assertIn(host, server.calls[0]["url"])
            self.assertEqual(server.calls[0]["headers"]["Authorization"],
                             "Bearer key-tiruan")

    def test_missing_key_fails_before_any_call(self):
        server = FakeServer(echo_handler())
        env = {k: v for k, v in os.environ.items()
               if k not in ("GEMINI_API_KEY", "GOOGLE_API_KEY")}
        with unittest.mock.patch.dict(os.environ, env, clear=True):
            with self.assertRaises(ai.PermanentError):
                ai.Translator(transport=server)
        self.assertEqual(server.calls, [])

    def test_prompt_is_written_for_arabic_film(self):
        for phrase in ("Fusha", "Ammiyah", "Kata ganti", "Sapaan kehormatan",
                       "Lagu dan puisi", "[musik]", "Jangan menambah makna"):
            self.assertIn(phrase, ai.SYSTEM_PROMPT)


class CondenseTest(unittest.TestCase):
    def _server(self):
        def handler(server, data, user, body, url):
            if "padatkan" in data:
                return {"terjemahan": [{"id": i["id"], "teks": "Kita pergi sekarang."}
                                       for i in data["padatkan"]]}
            return {"terjemahan": [
                {"id": i["id"],
                 "teks": ("Kita harus segera pergi dari tempat ini sekarang juga "
                          "sebelum mereka datang dan menemukan kita di sini.")}
                for i in data["terjemahkan"]]}
        return FakeServer(handler)

    def test_fast_cue_is_condensed_once(self):
        source = [tt.Cue(0, 1200, "يجب أن نذهب الآن."), tt.Cue(1400, 4000, "حسناً.")]
        server = self._server()
        result = make_translator(server, condense=True).translate(source)
        self.assertEqual(result[0].plain, "Kita pergi sekarang.")
        self.assertEqual(result[0].start_ms, 0)
        self.assertEqual(sum("padatkan" in c["data"] for c in server.calls), 1)
        self.assertLessEqual(tt.cps(result[0]), 20)

    def test_condense_can_be_switched_off(self):
        source = [tt.Cue(0, 1200, "يجب أن نذهب الآن.")]
        server = self._server()
        make_translator(server, condense=False).translate(source)
        self.assertEqual(len(server.calls), 1)

    def test_failed_condense_keeps_the_translation(self):
        def handler(server, data, user, body, url):
            if "padatkan" in data:
                return error(503)
            return {"terjemahan": [{"id": 1, "teks": "Kalimat panjang " * 6}]}
        server = FakeServer(handler)
        result = make_translator(server, condense=True,
                                 fallback_model=None).translate(
                                     [tt.Cue(0, 1000, "نص.")])
        self.assertTrue(result[0].plain.startswith("Kalimat panjang"))


if __name__ == "__main__":
    unittest.main()
