import os
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from _support import FIXTURES, SCRIPTS  # noqa: E402

import tt_subtitles as tt  # noqa: E402


def fixture(name, kind):
    return tt.clean_file(os.path.join(FIXTURES, name), kind)


class Json3TimingTest(unittest.TestCase):
    def setUp(self):
        with open(os.path.join(FIXTURES, "auto_caption.json3"), encoding="utf-8") as f:
            self.raw = f.read()
        self.words = tt.words_from_json3(self.raw)
        self.cues = tt.cues_from_json3(self.raw)

    def test_words_keep_their_own_offsets(self):
        self.assertEqual([w.start_ms for w in self.words[:6]],
                         [0, 400, 800, 1200, 1600, 2000])
        self.assertEqual(self.words[0].text, "أنا")

    def test_cue_start_is_exactly_the_first_word_start(self):
        word_starts = {w.start_ms for w in self.words}
        for cue in self.cues:
            self.assertIn(cue.start_ms, word_starts, cue)
        self.assertEqual(self.cues[0].start_ms, 0)
        self.assertEqual(self.cues[1].start_ms, 3600)

    def test_pause_and_sentence_end_split_cues(self):
        self.assertEqual(self.cues[0].plain, "أنا لا أعرف أين ذهب أخي.")
        self.assertEqual(self.cues[1].plain, "انتظر قليلاً، سأتصل به الآن.")
        # Jeda 1,2 detik tidak boleh diseberangi satu cue.
        self.assertLess(self.cues[0].end_ms, self.cues[1].start_ms)

    def test_short_exclamation_gets_reading_time_without_moving(self):
        shout = next(c for c in self.cues if c.plain == "لا!")
        self.assertEqual(shout.start_ms, 7000)
        self.assertGreaterEqual(shout.duration_ms, tt.MIN_DURATION_MS)

    def test_duration_and_gap_limits_hold(self):
        for cue in self.cues:
            self.assertGreaterEqual(cue.duration_ms, tt.MIN_DURATION_MS, cue)
            self.assertLessEqual(cue.duration_ms, tt.MAX_DURATION_MS, cue)
            self.assertLessEqual(len(cue.text.split("\n")), 2, cue)
        for first, second in zip(self.cues, self.cues[1:]):
            self.assertGreaterEqual(second.start_ms - first.end_ms, tt.MIN_GAP_MS)

    def test_long_speech_is_split_instead_of_running_past_seven_seconds(self):
        long_cues = [c for c in self.cues if 13000 <= c.start_ms < 26000]
        self.assertGreaterEqual(len(long_cues), 2)
        self.assertEqual(long_cues[0].start_ms, 13000)
        # Tidak ada kata yang hilang atau terulang di titik potong.
        spoken = [w.text for w in self.words if 13000 <= w.start_ms < 26000]
        shown = " ".join(c.plain for c in long_cues).replace("،", "،").split()
        self.assertEqual(shown, spoken)

    def test_display_duration_does_not_swallow_the_pause(self):
        # Event pertama mengaku tampil 5,6 detik padahal ucapannya 2,4 detik.
        self.assertLess(self.cues[0].end_ms, 3600)

    def test_cps_target_is_met_when_the_pause_allows_it(self):
        self.assertTrue(all(tt.cps(c) <= tt.MAX_CPS for c in self.cues),
                        [(c.plain, round(tt.cps(c), 1)) for c in self.cues])


class RollingSrtTest(unittest.TestCase):
    def setUp(self):
        self.cues = fixture("rolling.srt", "auto-srt")

    def test_repeated_lines_and_duplicates_are_gone(self):
        joined = " ".join(c.plain for c in self.cues)
        self.assertEqual(joined.count("إلى السوق"), 1)
        self.assertEqual(joined.count("الآن لشراء الخبز"), 1)
        self.assertEqual(joined.count("هل تريد شيئاً آخر؟"), 1)

    def test_short_fragments_become_one_readable_cue(self):
        self.assertEqual(self.cues[0].plain,
                         "أنا ذاهب إلى السوق الآن لشراء الخبز والحليب")
        self.assertEqual(self.cues[0].start_ms, 0)

    def test_pause_still_separates_the_question(self):
        self.assertEqual([c.start_ms for c in self.cues], [0, 9000, 10200])
        for first, second in zip(self.cues, self.cues[1:]):
            self.assertGreaterEqual(second.start_ms - first.end_ms, tt.MIN_GAP_MS)


class ManualSrtTest(unittest.TestCase):
    def setUp(self):
        self.cues = fixture("manual.srt", "manual")

    def test_human_timing_is_preserved(self):
        self.assertEqual([c.start_ms for c in self.cues],
                         [1120, 3200, 8000, 12500])
        self.assertEqual(self.cues[1].end_ms, 6000)
        self.assertEqual(self.cues[3].end_ms, 16000)
        # Baris yang dipilih penerjemahnya juga tidak dibungkus ulang.
        self.assertEqual(self.cues[3].text,
                         "كان هذا بيت جدي،\nوكان يعرف كل حجر فيه.")

    def test_exact_duplicate_removed_but_repeated_dialogue_kept(self):
        self.assertEqual(len(self.cues), 4)
        self.assertEqual([c.plain for c in self.cues].count("لا!"), 2)

    def test_overlap_is_trimmed_from_the_earlier_cue(self):
        self.assertEqual(self.cues[0].end_ms, 3200 - tt.MIN_GAP_MS)


class ReadabilityTest(unittest.TestCase):
    def test_line_chars_follow_the_shape_of_the_video(self):
        self.assertEqual(tt.line_chars_for(1920, 1080), 42)
        self.assertEqual(tt.line_chars_for(640, 480), 38)
        self.assertEqual(tt.line_chars_for(1080, 1920), 27)
        self.assertEqual(tt.line_chars_for(None, None), 42)

    def test_wrap_differs_between_landscape_and_portrait(self):
        text = "Aku sudah mencarimu ke mana-mana sejak pagi tadi."
        wide = tt.wrap_text(text, tt.line_chars_for(1920, 1080))
        narrow = tt.wrap_text(text, tt.line_chars_for(1080, 1920))
        self.assertLessEqual(max(len(x) for x in narrow.split("\n")), 27)
        self.assertLess(len(wide.split("\n")[0]) - len(narrow.split("\n")[0]), 30)
        self.assertNotEqual(wide, narrow)
        for wrapped in (wide, narrow):
            self.assertLessEqual(len(wrapped.split("\n")), 2)
            self.assertEqual(" ".join(wrapped.split()), text)

    def test_wrap_prefers_a_phrase_boundary(self):
        wrapped = tt.wrap_text(
            "Kalau kamu memang tidak mau pergi, katakan saja sekarang.", 42)
        self.assertTrue(wrapped.split("\n")[0].endswith(","), wrapped)

    def test_qc_extends_only_the_end_and_stops_before_the_next_cue(self):
        cues = [tt.Cue(1000, 1600, "Kalimat yang perlu waktu dibaca."),
                tt.Cue(3000, 5000, "Jawaban."),
                tt.Cue(5200, 5600, "Cepat sekali ucapannya di sini.")]
        fixed = tt.apply_qc(cues, 42)
        self.assertEqual([c.start_ms for c in fixed], [1000, 3000, 5200])
        self.assertLessEqual(fixed[0].end_ms, 3000 - tt.MIN_GAP_MS)
        self.assertGreater(fixed[0].end_ms, 1600)
        self.assertLessEqual(tt.cps(fixed[0]), tt.MAX_CPS + 0.1)
        self.assertGreaterEqual(fixed[2].duration_ms, tt.MIN_DURATION_MS)

    def test_qc_reports_what_it_could_not_fix(self):
        cues = [tt.Cue(0, 1000, "x " * 40), tt.Cue(1080, 2000, "pendek")]
        kinds = {i.kind for i in tt.check_cues(tt.apply_qc(cues, 42), 42)}
        self.assertIn("cps", kinds)


class CliTest(unittest.TestCase):
    def test_cli_writes_clean_srt_and_check_agrees(self):
        with tempfile.TemporaryDirectory() as folder:
            out = os.path.join(folder, "clean.srt")
            result = subprocess.run(
                [sys.executable, os.path.join(SCRIPTS, "tt_subtitles.py"),
                 "--input", os.path.join(FIXTURES, "auto_caption.json3"),
                 "--output", out, "--kind", "json3"],
                capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertTrue(tt.is_valid_srt(out))
            check = subprocess.run(
                [sys.executable, os.path.join(SCRIPTS, "tt_subtitles.py"),
                 "--input", out, "--check"], capture_output=True, text=True)
            self.assertEqual(check.returncode, 0)

    def test_srt_round_trip(self):
        cues = fixture("manual.srt", "manual")
        self.assertEqual(tt.parse_srt(tt.format_srt(cues)), cues)


if __name__ == "__main__":
    unittest.main()
