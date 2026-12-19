import base64
import json
import os
import re
import stat
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import _support  # noqa: F401,E402

import srt_to_ass as ass  # noqa: E402
import tt_status  # noqa: E402
import tt_subtitles as tt  # noqa: E402

CUES = [tt.Cue(0, 2500, "Aku sudah mencarimu ke mana-mana sejak pagi tadi."),
        tt.Cue(3000, 5000, "Maaf. {Aku} tersesat.")]


def style_fields(text):
    line = next(x for x in text.splitlines() if x.startswith("Style: Default,"))
    return line[len("Style: "):].split(",")


class LayoutTest(unittest.TestCase):
    def test_landscape_keeps_the_familiar_1080p_look(self):
        layout = ass.layout_for(1920, 1080)
        self.assertEqual((layout.font_size, layout.margin_l, layout.line_chars),
                         (52, 192, 42))

    def test_portrait_gets_shorter_lines_and_relatively_bigger_type(self):
        wide = ass.layout_for(1920, 1080)
        tall = ass.layout_for(1080, 1920)
        self.assertLess(tall.line_chars, wide.line_chars)
        self.assertGreater(tall.font_size / tall.width, wide.font_size / wide.width)
        self.assertLess(tall.margin_l / tall.width, wide.margin_l / wide.width)

    def test_old_film_shapes_are_not_treated_as_1080p(self):
        four_three = ass.layout_for(640, 480)
        small = ass.layout_for(854, 480)
        self.assertEqual(four_three.line_chars, 38)
        self.assertLess(four_three.font_size, 30)
        self.assertLess(small.margin_l, 100)

    def test_playres_is_the_real_display_size(self):
        for width, height in ((1920, 1080), (1080, 1920), (640, 480)):
            text = ass.build_ass(CUES, ass.layout_for(width, height))
            self.assertIn(f"PlayResX: {width}", text)
            self.assertIn(f"PlayResY: {height}", text)

    def test_rotation_and_pixel_aspect_change_the_display_size(self):
        probe = {"streams": [{
            "codec_type": "video", "width": 1920, "height": 1080,
            "sample_aspect_ratio": "1:1",
            "side_data_list": [{"side_data_type": "Display Matrix",
                                "rotation": -90}]}]}
        self.assertEqual(ass.size_from_ffprobe(probe), (1080, 1920))
        anamorphic = {"streams": [{"codec_type": "video", "width": 720,
                                   "height": 480, "sample_aspect_ratio": "32:27",
                                   "tags": {"rotate": "0"}}]}
        self.assertEqual(ass.size_from_ffprobe(anamorphic), (853, 480))

    def test_cover_art_is_not_mistaken_for_the_film(self):
        probe = {"streams": [
            {"codec_type": "video", "width": 320, "height": 180},
            {"codec_type": "video", "width": 1280, "height": 720}]}
        self.assertEqual(ass.size_from_ffprobe(probe), (1280, 720))


class StyleTest(unittest.TestCase):
    def test_the_three_libass_styles_survived(self):
        layout = ass.layout_for(1920, 1080)
        cinematic = ass.build_ass(CUES, layout, "cinematic")
        self.assertIn(r"{\be0}", cinematic)
        self.assertEqual(style_fields(cinematic)[16:18], ["0", "3"])  # outline, shadow

        outline = ass.build_ass(CUES, layout, "outline")
        self.assertEqual(style_fields(outline)[16:18], ["2", "0"])

        box = ass.build_ass(CUES, layout, "box")
        fields = style_fields(box)
        self.assertEqual(fields[15], "3")               # BorderStyle
        self.assertEqual(fields[5], "&H73000000")       # OutlineColour = kotak
        self.assertEqual(fields[16], "10")

    def test_outline_thickness_scales_with_the_video(self):
        small = style_fields(ass.build_ass(CUES, ass.layout_for(640, 480), "outline"))
        self.assertLess(int(small[16]), 2 + 1)
        self.assertGreaterEqual(int(small[16]), 1)

    def test_montserrat_is_the_default_and_dialogue_cannot_inject_styles(self):
        text = ass.build_ass(CUES, ass.layout_for(1920, 1080))
        self.assertEqual(style_fields(text)[1], "Montserrat")
        self.assertNotIn("{Aku}", text)
        self.assertEqual(ass.normalize_font("Montserrat Medium"), "Montserrat")

    def test_text_is_rewrapped_for_the_video_it_will_play_on(self):
        tall = ass.build_ass(CUES, ass.layout_for(1080, 1920))
        dialogue = [x for x in tall.splitlines() if x.startswith("Dialogue:")][0]
        shown = dialogue.rsplit(",,", 1)[-1].replace(r"{\be0}", "")
        self.assertTrue(all(len(x) <= 27 for x in shown.split(r"\N")), shown)


class StatusTest(unittest.TestCase):
    def test_payload_matches_the_app_contract(self):
        payload = tt_status.build_payload("job-1", "running", "translate",
                                          "Menerjemahkan", 3, 12, 25, "Batch 3",
                                          ts=1700000000)
        self.assertEqual(payload, {
            "job_id": "job-1", "state": "running", "stage": "translate",
            "label": "Menerjemahkan", "current": 3, "total": 12,
            "percent": 25.0, "message": "Batch 3", "ts": 1700000000,
            "outputs": [], "result_title": ""})
        self.assertIsInstance(payload["percent"], float)
        empty = tt_status.build_payload("j", "failed", "download")
        self.assertIsNone(empty["current"])
        self.assertIsNone(empty["percent"])
        with self.assertRaises(ValueError):
            tt_status.build_payload("j", "hampir", "x")

    def test_broadcast_sends_base64_json_to_the_app_action(self):
        with tempfile.TemporaryDirectory() as folder:
            record = os.path.join(folder, "args.txt")
            fake_am = os.path.join(folder, "am")
            with open(fake_am, "w") as f:
                f.write('#!/bin/sh\nprintf "%s\\n" "$@" > ' + record + "\n")
            os.chmod(fake_am, os.stat(fake_am).st_mode | stat.S_IEXEC)
            tt_status.send_progress("job-9", "running", "download", "Mengunduh",
                                    percent=41.25, app_package="com.example.app",
                                    am_path=fake_am)
            args = open(record).read().splitlines()
        self.assertEqual(args[:5], ["broadcast", "-a", "com.example.app.TT_PROGRESS",
                                    "--es", "payload_b64"])
        payload = json.loads(base64.b64decode(args[5]))
        self.assertEqual((payload["job_id"], payload["percent"]), ("job-9", 41.2))

    def test_missing_am_is_silent_but_status_json_is_still_written(self):
        with tempfile.TemporaryDirectory() as folder:
            status = os.path.join(folder, "job", "status.json")
            tt_status.send_progress("j", "failed", "translate", message="404",
                                    app_package="com.example.app",
                                    status_file=status, am_path="")
            self.assertEqual(tt_status.read_status(status)["message"], "404")
            import contextlib, io
            with contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(tt_status.main(["--print-failed-message", status]), 0)

    def test_done_broadcast_carries_exact_outputs_and_title(self):
        # Tombol "Buka di TerClipper" memakai path persis ini; aplikasi tidak
        # boleh menebaknya dari judul karena Download berisi banyak film.
        payload = tt_status.build_payload(
            "j", "done", "done", message="siap",
            outputs=["/dl/Film [abc].mkv", "/dl/Film [abc].id.srt", ""],
            result_title="Film")
        self.assertEqual(payload["outputs"],
                         ["/dl/Film [abc].mkv", "/dl/Film [abc].id.srt"])
        self.assertEqual(payload["result_title"], "Film")
        running = tt_status.build_payload("j", "running", "translate")
        self.assertEqual((running["outputs"], running["result_title"]), ([], ""))

    def test_done_json_marks_a_job_as_safe_to_clean(self):
        with tempfile.TemporaryDirectory() as folder:
            done = os.path.join(folder, "done.json")
            tt_status.write_done(done, "j", "abc123", "6", ["/dl/film.mkv"])
            data = json.load(open(done, encoding="utf-8"))
        self.assertEqual(data["video_id"], "abc123")
        self.assertEqual(data["outputs"], ["/dl/film.mkv"])
        self.assertEqual(data["scripts_version"], "2.2.0")

    def test_script_version_markers_are_present_verbatim(self):
        scripts = os.path.join(os.path.dirname(os.path.abspath(tt_status.__file__)))
        opener = open(os.path.join(scripts, "termux-url-opener"), encoding="utf-8").read()
        self.assertIn('TT_SCRIPTS_VERSION="2.2.0"', opener)
        self.assertEqual(tt_status.TT_SCRIPTS_VERSION, "2.2.0")
        # Semua skrip Python membawa penanda yang sama persis: aplikasi
        # membacanya sebelum menimpa apa pun di tablet, dan satu skrip yang
        # tertinggal berarti satu skrip yang bisa ditimpa versi lebih tua.
        for name in ("tt_status.py", "tt_subtitles.py", "translate_ai.py",
                     "srt_to_ass.py", "make_metadata.py"):
            self.assertIsNotNone(
                re.search(r'^TT_SCRIPTS_VERSION = "2\.2\.0"$',
                          open(os.path.join(scripts, name), encoding="utf-8").read(),
                          re.M), name)


if __name__ == "__main__":
    unittest.main()
