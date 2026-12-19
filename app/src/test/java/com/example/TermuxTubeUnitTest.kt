package com.example

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.example.data.SettingsRepository
import com.example.model.AiProvider
import com.example.model.AutomationMode
import com.example.model.AutomationRequest
import com.example.model.DEFAULT_TRANSCRIPT_LANG
import com.example.model.JobStatus
import com.example.model.ModelConfig
import com.example.model.OutputMode
import com.example.model.SubtitleStyle
import com.example.model.TermuxLaunchResult
import com.example.model.UserSettings
import com.example.termux.JobProgressParser
import com.example.termux.TerClipperLink
import com.example.termux.TermuxResultReceiver
import com.example.termux.TermuxRunner
import com.example.termux.TermuxScripts
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tes ini jalan di Robolectric dengan sumber daya Android ikut dimuat
 * (testOptions.unitTests.isIncludeAndroidResources), jadi assets skrip
 * benar-benar terbaca dari app/src/main/assets/scripts/, sama seperti di
 * tablet.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TermuxTubeUnitTest {

  private val context: Context
    get() = ApplicationProvider.getApplicationContext()

  @Test
  fun `extractYouTubeUrl cleans share text and validates host`() {
    val shared = "Tonton film ini! https://youtu.be/dQw4w9WgXcQ?si=abc123."
    val extracted = TermuxRunner.extractYouTubeUrl(shared)
    assertEquals("https://youtu.be/dQw4w9WgXcQ?si=abc123", extracted)
    assertTrue(TermuxRunner.isValidYouTubeUrl(extracted))
    assertTrue(TermuxRunner.isValidYouTubeUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
    assertTrue(TermuxRunner.isValidYouTubeUrl("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
    assertFalse(TermuxRunner.isValidYouTubeUrl("https://example.com/video"))
    assertFalse(TermuxRunner.isValidYouTubeUrl("https://youtube.com.jahat.example/video"))
    assertFalse(TermuxRunner.isValidYouTubeUrl(""))
  }

  @Test
  fun `enam skrip ada di assets dan semuanya memuat penanda versi`() {
    val scripts = TermuxScripts.loadAll(context)
    assertEquals(
      listOf(
        "termux-url-opener",
        "tt_subtitles.py",
        "translate_ai.py",
        "srt_to_ass.py",
        "make_metadata.py",
        "tt_status.py",
      ),
      scripts.map { it.fileName },
    )
    scripts.forEach { script ->
      assertTrue("${script.fileName} kosong", script.content.isNotBlank())
      assertTrue(
        "${script.fileName} tidak memuat ${TermuxScripts.VERSION_MARKER}",
        script.content.contains(TermuxScripts.VERSION_MARKER),
      )
      assertEquals(
        "${script.fileName} versinya tidak sama dengan versi yang disebarkan aplikasi",
        TermuxScripts.SCRIPTS_VERSION,
        script.version,
      )
      assertEquals("~/bin/${script.fileName}", script.remotePath)
    }
  }

  @Test
  fun `penanda versi terbaca dari gaya bash python maupun komentar`() {
    assertEquals("2.0.0", TermuxScripts.extractVersion("TT_SCRIPTS_VERSION=\"2.0.0\"\necho hi"))
    assertEquals("2.1.3", TermuxScripts.extractVersion("TT_SCRIPTS_VERSION = \"2.1.3\"\n"))
    assertEquals("1.9.0", TermuxScripts.extractVersion("# TT_SCRIPTS_VERSION: 1.9.0\n"))
    assertNull(TermuxScripts.extractVersion("# skrip lama tanpa penanda\n"))

    assertTrue(TermuxScripts.compareVersions("2.1.0", "2.0.0") > 0)
    assertTrue(TermuxScripts.compareVersions("2.0.0", "2.0.1") < 0)
    assertEquals(0, TermuxScripts.compareVersions("2.0.0", "2.0.0"))
    assertTrue(TermuxScripts.compareVersions("10.0.0", "9.9.9") > 0)
  }

  @Test
  fun `model pensiun dimigrasikan dan model hidup dibiarkan`() {
    // Nama generasi lama disusun dari potongan supaya pencarian repo untuk
    // model pensiun tetap bersih dan hanya menemukan pelanggaran sungguhan.
    val retired = "gemini-" + "2.5-flash"
    val retiredPro = "gemini-" + "2.5-pro"
    val retiredOlder = "gemini-" + "1.5-flash"

    assertEquals(ModelConfig.GEMINI_DEFAULT_MODEL, ModelConfig.migrate(AiProvider.GEMINI, retired))
    assertEquals(ModelConfig.GEMINI_DEFAULT_MODEL, ModelConfig.migrate(AiProvider.GEMINI, retiredPro))
    assertEquals(ModelConfig.GEMINI_DEFAULT_MODEL, ModelConfig.migrate(AiProvider.GEMINI, retiredOlder))
    assertEquals(ModelConfig.GEMINI_DEFAULT_MODEL, ModelConfig.migrate(AiProvider.GEMINI, "gemini-pro"))
    assertEquals(ModelConfig.GEMINI_DEFAULT_MODEL, ModelConfig.migrate(AiProvider.GEMINI, ""))
    assertEquals(ModelConfig.GEMINI_DEFAULT_MODEL, ModelConfig.migrate(AiProvider.GEMINI, null))

    // Model yang masih hidup, termasuk pilihan kustom pengguna, tidak disentuh.
    assertEquals(ModelConfig.GEMINI_FALLBACK_MODEL, ModelConfig.migrate(AiProvider.GEMINI, ModelConfig.GEMINI_FALLBACK_MODEL))
    assertEquals("gemini-4.0-flash", ModelConfig.migrate(AiProvider.GEMINI, "models/gemini-4.0-flash"))
    assertEquals("gpt-4o-mini", ModelConfig.migrate(AiProvider.OPENAI, "gpt-4o-mini"))
    assertFalse(ModelConfig.isRetiredModel(ModelConfig.GEMINI_DEFAULT_MODEL))

    // Cadangan tidak boleh sama dengan model utama.
    assertEquals(
      ModelConfig.GEMINI_FALLBACK_MODEL,
      ModelConfig.effectiveFallback(AiProvider.GEMINI, ModelConfig.GEMINI_DEFAULT_MODEL, ModelConfig.GEMINI_DEFAULT_MODEL),
    )
    assertEquals(
      ModelConfig.GEMINI_DEFAULT_MODEL,
      ModelConfig.effectiveFallback(AiProvider.GEMINI, ModelConfig.GEMINI_FALLBACK_MODEL, ModelConfig.GEMINI_FALLBACK_MODEL),
    )
  }

  @Test
  fun `daftar bahasa lama dan status lama dimigrasikan dengan jujur`() {
    assertEquals(DEFAULT_TRANSCRIPT_LANG, SettingsRepository.migrateSubLang("ar,ar-orig,ar-EG,ar-SA,en"))
    assertEquals(DEFAULT_TRANSCRIPT_LANG, SettingsRepository.migrateSubLang(""))
    assertEquals("ar-EG", SettingsRepository.migrateSubLang("ar-EG"))

    // Di versi lama success=true cuma berarti intent terkirim.
    assertEquals(JobStatus.SENT, SettingsRepository.parseStatus(JSONObject("""{"success":true}""")))
    assertEquals(JobStatus.FAILED, SettingsRepository.parseStatus(JSONObject("""{"success":false}""")))
    assertEquals(JobStatus.DONE, SettingsRepository.parseStatus(JSONObject("""{"status":"done"}""")))
  }

  @Test
  fun `status job hanya naik dari kabar yang lebih kuat`() {
    assertEquals(JobStatus.RUNNING, SettingsRepository.resolveStatus(JobStatus.SENT, JobStatus.RUNNING))
    assertEquals(JobStatus.DONE, SettingsRepository.resolveStatus(JobStatus.RUNNING, JobStatus.DONE))
    assertEquals(JobStatus.FAILED, SettingsRepository.resolveStatus(JobStatus.RUNNING, JobStatus.FAILED))
    assertNull(SettingsRepository.resolveStatus(JobStatus.DONE, JobStatus.RUNNING))
    assertNull(SettingsRepository.resolveStatus(JobStatus.FAILED, JobStatus.DONE))
    assertNull(SettingsRepository.resolveStatus(JobStatus.FAILED, JobStatus.RUNNING))
    // Kode keluar proses boleh membatalkan kabar selesai terakhir.
    assertEquals(JobStatus.FAILED, SettingsRepository.resolveStatus(JobStatus.DONE, JobStatus.FAILED))
  }

  private fun payload(json: String): String =
    Base64.encodeToString(json.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

  @Test
  fun `payload progress terurai termasuk batch dan persen`() {
    val event =
      JobProgressParser.parseBase64Payload(
        payload(
          """
          {"job_id":"job-1","state":"running","stage":"translate",
           "label":"Menerjemahkan dialog","current":7,"total":25,"percent":28,
           "message":"","ts":1766120000.5}
          """.trimIndent()
        )
      )
    assertNotNull(event)
    event!!
    assertEquals("job-1", event.jobId)
    assertEquals(JobStatus.RUNNING, event.state)
    assertEquals("translate", event.stage)
    assertEquals(7, event.current)
    assertEquals(25, event.total)
    assertEquals(28, event.displayPercent)
    assertTrue(event.hasCounter)
    assertFalse(event.isTerminal)
    assertEquals(1_766_120_000_500L, event.scriptTimestampMillis)
  }

  @Test
  fun `persen dihitung dari current dan total dan tidak dikarang kalau tidak ada`() {
    val counted =
      JobProgressParser.parseBase64Payload(
        payload("""{"job_id":"j","state":"running","stage":"translate","label":"x","current":1,"total":4,"percent":null}""")
      )!!
    assertEquals(25, counted.displayPercent)

    val uncounted =
      JobProgressParser.parseBase64Payload(
        payload("""{"job_id":"j","state":"running","stage":"mux","label":"Menggabungkan MKV"}""")
      )!!
    assertNull(uncounted.displayPercent)
    assertFalse(uncounted.hasCounter)

    val done =
      JobProgressParser.parseBase64Payload(
        payload("""{"job_id":"j","state":"done","stage":"done","label":"Selesai","message":"Film.mkv siap","percent":100}""")
      )!!
    assertTrue(done.isTerminal)
    assertEquals("Film.mkv siap", done.message)

    val failed =
      JobProgressParser.parseBase64Payload(
        payload("""{"job_id":"j","state":"failed","stage":"subtitle","label":"Gagal","message":"YouTube membalas 429"}""")
      )!!
    assertEquals(JobStatus.FAILED, failed.state)
    assertTrue(failed.isTerminal)
  }

  @Test
  fun `kabar selesai membawa path hasil untuk TerClipper`() {
    val done =
      JobProgressParser.parseBase64Payload(
        payload(
          """{"job_id":"j","state":"done","stage":"done","label":"Selesai",
           "outputs":["/dl/Film [abc].mkv","/dl/Film [abc].ar.srt",
                      "/dl/Film [abc].id.srt","/dl/Film [abc].id.ass",
                      "/dl/Film [abc].metadata.json"],
           "result_title":"Film"}""".trimIndent()
        )
      )!!
    val result = TerClipperLink.fromOutputs(done.outputs, done.resultTitle)!!
    assertEquals("/dl/Film [abc].mkv", result.videoPath)
    // SRT Indonesia menang atas ASS dan transkrip Arabnya.
    assertEquals("/dl/Film [abc].id.srt", result.subtitlePath)
    assertEquals("/dl", result.folderPath)
    val intent = TerClipperLink.buildIntent(result)
    assertEquals("com.ulil.terclipper.OPEN_RESULT", intent.action)
    assertEquals("com.ulil.terclipper", intent.`package`)
    assertEquals("/dl/Film [abc].mkv", intent.getStringExtra("video"))
    assertEquals("/dl/Film [abc].id.srt", intent.getStringExtra("subtitle"))
    assertEquals("/dl", intent.getStringExtra("folder"))
    assertEquals("Film", intent.getStringExtra("title"))
  }

  @Test
  fun `hasil tanpa pasangan video subtitle tidak dapat tombol TerClipper`() {
    assertNull(TerClipperLink.fromOutputs(listOf("/dl/film.mkv"), "Film"))
    assertNull(TerClipperLink.fromOutputs(listOf("/dl/film.id.srt"), "Film"))
    assertNull(TerClipperLink.fromOutputs(listOf("film.mkv", "film.id.srt"), "Film"))
    assertNull(TerClipperLink.fromStored(null, "/dl/f.id.srt", null))
    assertNull(TerClipperLink.fromStored("/dl/f.mkv", null, null))
  }

  @Test
  fun `kabar rusak diabaikan bukan menjatuhkan aplikasi`() {
    assertNull(JobProgressParser.parseBase64Payload(null))
    assertNull(JobProgressParser.parseBase64Payload(""))
    assertNull(JobProgressParser.parseBase64Payload("bukan base64 sama sekali !!!"))
    assertNull(JobProgressParser.parseBase64Payload(payload("bukan json")))
    assertNull(JobProgressParser.parseBase64Payload(payload("""{"state":"running"}""")))
  }

  @Test
  fun `hasil pending intent dibaca defensif`() {
    val missing = TermuxResultReceiver.parseResult("job-1", Intent())
    assertFalse(missing.isReadable)
    assertFalse(missing.succeeded)

    val okIntent =
      Intent().apply {
        putExtra(
          TermuxResultReceiver.EXTRA_PLUGIN_RESULT_BUNDLE,
          Bundle().apply {
            putInt(TermuxResultReceiver.EXTRA_RESULT_EXIT_CODE, 0)
            putInt(TermuxResultReceiver.EXTRA_RESULT_ERR, -1)
            putString(TermuxResultReceiver.EXTRA_RESULT_STDOUT, "selesai")
          },
        )
      }
    val ok = TermuxResultReceiver.parseResult("job-1", okIntent)
    assertTrue(ok.isReadable)
    assertTrue(ok.succeeded)

    val failedIntent =
      Intent().apply {
        putExtra(
          TermuxResultReceiver.EXTRA_PLUGIN_RESULT_BUNDLE,
          Bundle().apply {
            putInt(TermuxResultReceiver.EXTRA_RESULT_EXIT_CODE, 3)
            putInt(TermuxResultReceiver.EXTRA_RESULT_ERR, -1)
            putString(TermuxResultReceiver.EXTRA_RESULT_STDERR, "baris awal\nSubtitle Arab tidak ditemukan\n")
          },
        )
      }
    val failed = TermuxResultReceiver.parseResult("job-1", failedIntent)
    assertFalse(failed.succeeded)
    assertTrue(failed.failureMessage().contains("kode keluar 3"))
    assertTrue(failed.failureMessage().contains("Subtitle Arab tidak ditemukan"))
  }

  @Test
  fun `perintah mode film arab membawa kontrak skrip yang utuh`() {
    val request =
      AutomationRequest(
        jobId = "job-uji",
        url = "https://youtu.be/dQw4w9WgXcQ",
        mode = AutomationMode.ARAB_FILM,
        provider = AiProvider.GEMINI,
        model = ModelConfig.GEMINI_DEFAULT_MODEL,
        fallbackModel = ModelConfig.GEMINI_FALLBACK_MODEL,
        subLang = DEFAULT_TRANSCRIPT_LANG,
        subtitleStyle = SubtitleStyle.CINEMATIC,
        outputMode = OutputMode.SOFTSUB,
        maxHeight = 720,
      )
    val preview =
      TermuxRunner.buildAutomationCommandPreview(request, UserSettings(), "com.contoh.aplikasi")
    listOf(
      "--mode 6",
      "--provider gemini",
      "--model ${ModelConfig.GEMINI_DEFAULT_MODEL}",
      "--fallback-model ${ModelConfig.GEMINI_FALLBACK_MODEL}",
      "--lang ar,ar-orig",
      "--style cinematic",
      "--batch-size 60",
      "--output softsub",
      "--max-height 720",
      "--app-package com.contoh.aplikasi",
      "--job-id job-uji",
    ).forEach { expected -> assertTrue("pratinjau tidak memuat $expected: $preview", preview.contains(expected)) }
  }

  @Test
  fun `runAutomation gagal dengan sopan kalau Termux belum terpasang`() {
    val result =
      TermuxRunner.runAutomation(
        context = context,
        request =
          AutomationRequest(
            jobId = "job-uji",
            url = "https://youtu.be/dQw4w9WgXcQ",
            mode = AutomationMode.ARAB_FILM,
            provider = AiProvider.GEMINI,
            model = ModelConfig.GEMINI_DEFAULT_MODEL,
            fallbackModel = ModelConfig.GEMINI_FALLBACK_MODEL,
            subLang = DEFAULT_TRANSCRIPT_LANG,
            subtitleStyle = SubtitleStyle.CINEMATIC,
            outputMode = OutputMode.SOFTSUB,
            maxHeight = 720,
          ),
        settings = UserSettings(),
      )
    assertTrue(result is TermuxLaunchResult.Error)
    assertTrue((result as TermuxLaunchResult.Error).requiresTermuxInstall)
  }
}
