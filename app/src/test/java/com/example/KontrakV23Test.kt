package com.example

import android.content.Context
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.SettingsRepository
import com.example.model.JobRecord
import com.example.model.JobStatus
import com.example.model.SuccessStats
import com.example.termux.JobProgressParser
import com.example.termux.ProgressApplier
import com.example.termux.VideoMetadataParser
import com.example.ui.components.terColumns
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Perbaikan v2.3.0 di sisi aplikasi, diuji lewat DataStore sungguhan. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class KontrakV23Test {
  private val context: Context get() = ApplicationProvider.getApplicationContext()

  private fun film(id: String = "film-1", status: String = JobStatus.DONE) = JobRecord(
    id = id, timestampMillis = 1, title = "Film", url = "https://youtu.be/abc12345",
    modeCode = 6, providerId = "gemini", model = "m", subLang = "ar",
    subtitleStyleId = "cinematic", commandPreview = "", status = status, message = "siap",
    resultVideoPath = "/dl/Film [abc12345]/Film.mkv",
    resultSubtitlePath = "/dl/Film [abc12345]/Film.id.srt", resultTitle = "Film")

  @Test
  fun `pindah SD yang gagal tidak menjatuhkan film selesai`() = runBlocking {
    val repo = SettingsRepository(context)
    repo.clearHistory(); repo.addJobRecord(film())
    val failed = JobProgressParser.parseJson(
      """{"job_id":"move-1","parent_job_id":"film-1","job_kind":"move","state":"failed",
          "stage":"move","label":"Pindah ke kartu SD gagal","message":"Kartu SD tidak terdeteksi."}""")!!
    assertTrue(failed.isOptional)
    ProgressApplier.apply(repo, failed, 1000)
    val record = repo.jobHistoryFlow.first().single()
    assertEquals(JobStatus.DONE, record.status)
    assertEquals("/dl/Film [abc12345]/Film.mkv", record.resultVideoPath)
    // Kabarnya tetap tersimpan, jadi layar bisa menampilkannya lagi.
    assertEquals("move-1", repo.lastProgressFlow.first()?.first?.jobId)
  }

  @Test
  fun `minta ulang path memperbarui filmnya tanpa mengubah nasibnya`() = runBlocking {
    val repo = SettingsRepository(context)
    repo.clearHistory()
    repo.addJobRecord(film().copy(resultVideoPath = null, resultSubtitlePath = null))
    ProgressApplier.apply(repo, JobProgressParser.parseJson(
      """{"job_id":"r1","parent_job_id":"film-1","job_kind":"result","state":"done",
          "stage":"result","label":"Path hasil ditemukan","result_title":"Film",
          "outputs":["/sd/TermuxTube/Film/Film.hardsub.mp4","/sd/TermuxTube/Film/Film.mkv",
                     "/sd/TermuxTube/Film/Film.id.srt"]}""")!!, 2000)
    val record = repo.jobHistoryFlow.first().single()
    assertEquals(JobStatus.DONE, record.status)
    // Video pertama dari done.json yang menang, urutannya adalah data.
    assertEquals("/sd/TermuxTube/Film/Film.hardsub.mp4", record.resultVideoPath)
  }

  private fun metadata(extra: String = "", version: String = """"schema_version":1,"version":1,""") =
    """{$version"job_id":"j","video_id":"abc","status":"ok","titles":["Judul"],
        "description":"Isi","hashtags":["#film"],"source_url":"https://youtu.be/abc",
        "duration_sec":60,"width":1080,"height":1920,"orientation":"portrait"$extra}"""

  @Test
  fun `metadata kontrak bersama dan berkas lama sama-sama terbaca`() {
    val baru = VideoMetadataParser.parseJson(metadata(
      ""","producer":"TermuxTube","video_file":"Film.mkv","subtitle_file":"Film.id.srt","folder_name":"Film [abc]""""))!!
    assertTrue(baru.isOk); assertEquals("Film.mkv", baru.videoFile)
    assertEquals("Film [abc]", baru.folderName); assertTrue(baru.warnings.isEmpty())
    val lama = VideoMetadataParser.parseJson(metadata(version = """"version":1,"""))!!
    assertTrue(lama.isOk); assertEquals("", lama.videoFile)
    assertTrue(VideoMetadataParser.parseJson("\uFEFF" + metadata())!!.isOk)
    // Simpanan aplikasi membawa kolom barunya pulang-pergi.
    assertEquals("Film.mkv", VideoMetadataParser.parseJson(VideoMetadataParser.encode(baru))!!.videoFile)
  }

  @Test
  fun `parser metadata tidak diam`() {
    val bentrok = VideoMetadataParser.parseJson(metadata(version = """"schema_version":2,"version":1,"""))!!
    assertFalse(bentrok.isOk); assertTrue(bentrok.error.contains("schema_version"))
    val lebihBaru = VideoMetadataParser.parseJson(metadata(version = """"schema_version":9,"version":9,"""))!!
    assertTrue(lebihBaru.isOk); assertTrue(lebihBaru.warnings.any { it.contains("lebih baru") })
    val nan = VideoMetadataParser.parseJson(metadata().replace("60", "NaN"))!!
    assertFalse(nan.isOk); assertTrue(nan.error.contains("NaN"))
    val tanpaKredit = VideoMetadataParser.parseJson(
      metadata().replace(""""source_url":"https://youtu.be/abc",""", ""))!!
    assertTrue(tanpaKredit.warnings.any { it.contains("kredit sumber") })
    val aneh = VideoMetadataParser.parseJson(metadata()
      .replace(""""duration_sec":60""", """"duration_sec":"60"""")
      .replace(""""orientation":"portrait"""", """"orientation":"potret""""))!!
    assertEquals("portrait", aneh.orientation) // diturunkan dari ukuran videonya
    assertEquals(60.0, aneh.durationSec!!, 0.01)
    assertEquals(2, aneh.warnings.size)
    val gagal = VideoMetadataParser.parseJson(
      """{"version":1,"status":"FAILED","error":"kuota habis"}""")!!
    assertFalse(gagal.isOk); assertEquals("kuota habis", gagal.error)
  }

  @Test
  fun `persen keberhasilan jujur dan kolom tablet`() {
    assertNull(SuccessStats.from(emptyList()).percent)
    assertNull(SuccessStats.from(listOf(film("a", JobStatus.RUNNING))).percent)
    val s = SuccessStats.from(listOf(film("a"), film("b"), film("c", JobStatus.FAILED),
                                     film("d", JobStatus.RUNNING), film("a")))
    assertEquals(67, s.percent); assertEquals("2 dari 3 pekerjaan", s.fraction)
    assertEquals(3, terColumns(1280.dp, 800.dp))  // Tab A9+ landscape
    assertEquals(2, terColumns(1100.dp, 800.dp))  // landscape di samping rel
    assertEquals(2, terColumns(800.dp, 1280.dp))  // portrait
    assertEquals(1, terColumns(400.dp, 800.dp))
  }
}
