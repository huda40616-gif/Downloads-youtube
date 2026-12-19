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
                f.write('#!/bin/sh\nprintf "%s\\n" "$@" >> ' + record + "\n")
            os.chmod(fake_am, os.stat(fake_am).st_mode | stat.S_IEXEC)
            tt_status.send_progress("job-9", "running", "download", "Mengunduh",
                                    percent=41.25, app_package="com.example.app",
                                    am_path=fake_am)
            args = open(record).read().splitlines()
        # -p menyebut paket tujuan supaya penerima manifest dibangunkan
        # Android walaupun proses aplikasinya sudah mati.
        self.assertEqual(args[:7], ["broadcast", "-a", "com.example.app.TT_PROGRESS",
                                    "-p", "com.example.app", "--es", "payload_b64"])
        payload = json.loads(base64.b64decode(args[7]))
        self.assertEqual((payload["job_id"], payload["percent"]), ("job-9", 41.2))
        # Kabar kedua ke TerIntegrasi, dari pintu yang sama.
        self.assertEqual(args[8:15], ["broadcast", "-a",
                                      "id.ulil.terintegrasi.FAMILY_EVENT",
                                      "-p", "id.ulil.terintegrasi",
                                      "--es", "payload_b64"])
        family = json.loads(base64.b64decode(args[15]))
        self.assertEqual((family["v"], family["app"], family["job_kind"],
                          family["percent"]),
                         (1, "termuxtube", "main", 41.2))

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
        self.assertEqual(data["scripts_version"], "2.4.0")

    def test_script_version_markers_are_present_verbatim(self):
        scripts = os.path.join(os.path.dirname(os.path.abspath(tt_status.__file__)))
        opener = open(os.path.join(scripts, "termux-url-opener"), encoding="utf-8").read()
        self.assertIn('TT_SCRIPTS_VERSION="2.4.0"', opener)
        self.assertEqual(tt_status.TT_SCRIPTS_VERSION, "2.4.0")
        # Semua skrip Python membawa penanda yang sama persis: aplikasi
        # membacanya sebelum menimpa apa pun di tablet, dan satu skrip yang
        # tertinggal berarti satu skrip yang bisa ditimpa versi lebih tua.
        for name in ("tt_status.py", "tt_subtitles.py", "translate_ai.py",
                     "srt_to_ass.py", "make_metadata.py"):
            self.assertIsNotNone(
                re.search(r'^TT_SCRIPTS_VERSION = "2\.4\.0"$',
                          open(os.path.join(scripts, name), encoding="utf-8").read(),
                          re.M), name)


class StorageTest(unittest.TestCase):
    def home(self, folder, sd=True):
        home = os.path.join(folder, "home")
        os.makedirs(os.path.join(home, "storage", "downloads"))
        if sd:
            os.makedirs(os.path.join(home, "storage", "external-1"))
        return home

    def test_sd_present_and_writable_is_chosen(self):
        with tempfile.TemporaryDirectory() as folder:
            home = self.home(folder)
            c = tt_status.choose_storage(home, "sd", mounts_text="")
            self.assertEqual(c["kind"], "sd")
            self.assertTrue(c["out_dir"].endswith(os.path.join("external-1", "TermuxTube")))
            self.assertFalse(c["fallback"]); self.assertTrue(os.path.isdir(c["out_dir"]))
            self.assertIn("kartu SD", c["message"])

    def test_missing_sd_falls_back_loudly(self):
        with tempfile.TemporaryDirectory() as folder:
            home = self.home(folder, sd=False)
            c = tt_status.choose_storage(home, "sd", mounts_text="")
            self.assertEqual(c["kind"], "downloads"); self.assertTrue(c["fallback"])
            self.assertIn("tidak terdeteksi", c["message"])
            self.assertIn("termux-setup-storage", c["message"])
            self.assertIn("Downloads", c["message"])

    def test_unwritable_sd_falls_back_with_steps(self):
        with tempfile.TemporaryDirectory() as folder:
            home = self.home(folder)
            sd = os.path.join(home, "storage", "external-1")
            # Berkas biasa di tempat folder TermuxTube membuat probe gagal
            # walaupun tes jalan sebagai root.
            open(os.path.join(sd, "TermuxTube"), "w").close()
            c = tt_status.choose_storage(home, "sd", mounts_text="")
            self.assertTrue(c["fallback"]); self.assertIn("tidak bisa menulis", c["message"])

    def test_downloads_preference_and_fat32_detection(self):
        with tempfile.TemporaryDirectory() as folder:
            home = self.home(folder)
            self.assertEqual(tt_status.choose_storage(home, "downloads", "")["kind"], "downloads")
            mounts = f"/dev/block/vold {os.path.realpath(home)} vfat rw 0 0\n"
            self.assertEqual(tt_status.choose_storage(home, "sd", mounts)["fstype"], "vfat")

    def test_copy_reports_real_percent_and_refuses_fat32_over_4gb(self):
        with tempfile.TemporaryDirectory() as folder:
            src = os.path.join(folder, "a.bin"); open(src, "wb").write(b"x" * 300000)
            seen = []
            tt_status.copy_with_progress(src, os.path.join(folder, "sd", "a.bin"),
                                         lambda p, d, s: seen.append(p))
            self.assertEqual(seen[-1], 100)
            self.assertEqual(open(os.path.join(folder, "sd", "a.bin"), "rb").read(),
                             b"x" * 300000)
            big = os.path.join(folder, "big.bin")
            with open(big, "wb") as fh:
                fh.truncate(tt_status.FAT32_LIMIT + 1)
            with self.assertRaises(OSError) as ctx:
                tt_status.copy_with_progress(big, os.path.join(folder, "sd", "big.bin"),
                                             fstype="vfat")
            self.assertIn("FAT32", str(ctx.exception))


    def make_result(self, home):
        src = os.path.join(home, "storage", "downloads", "Film [abc]")
        os.makedirs(src, exist_ok=True)
        for n, b in [("Film [abc].mkv", b"v"*300000), ("Film [abc].id.srt", b"s"*1000),
                     ("Film [abc].id.ass", b"a"*1000), ("Film [abc].metadata.json", b"{}")]:
            open(os.path.join(src, n), "wb").write(b)
        return src

    def test_manual_move_copies_whole_folder_then_removes_original(self):
        with tempfile.TemporaryDirectory() as folder:
            home = self.home(folder); src = self.make_result(home); seen = []
            r = tt_status.move_folder_to_sd(home, src, lambda p,d,t,rel: seen.append(p), mounts_text="")
            self.assertFalse(os.path.exists(src)); self.assertEqual(len(r["outputs"]), 4)
            self.assertEqual(seen[-1], 100)
            self.assertIn(os.path.join("external-1","TermuxTube","Film [abc]"), r["dest"])

    def test_manual_move_without_sd_moves_nothing(self):
        with tempfile.TemporaryDirectory() as folder:
            home = self.home(folder, sd=False); src = self.make_result(home)
            with self.assertRaises(OSError) as c:
                tt_status.move_folder_to_sd(home, src, mounts_text="")
            self.assertIn("termux-setup-storage", str(c.exception))
            self.assertTrue(os.path.isfile(os.path.join(src, "Film [abc].mkv")))

    def test_manual_move_failure_keeps_original(self):
        with tempfile.TemporaryDirectory() as folder:
            home = self.home(folder); src = self.make_result(home)
            dest = os.path.join(home,"storage","external-1","TermuxTube","Film [abc]")
            os.makedirs(dest); open(os.path.join(dest,"lama.txt"),"w").write("x")
            with self.assertRaises(OSError):
                tt_status.move_folder_to_sd(home, src, mounts_text="")
            self.assertTrue(os.path.isfile(os.path.join(src, "Film [abc].mkv")))

if __name__ == "__main__":
    unittest.main()
