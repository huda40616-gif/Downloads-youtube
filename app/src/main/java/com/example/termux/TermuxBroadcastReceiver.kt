package com.example.termux

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.SettingsRepository
import com.example.model.JobStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Menerapkan satu kabar progress ke simpanan aplikasi.
 *
 * Aturan yang dijaga di sini, satu tempat saja:
 * - pekerjaan pilihan (metadata, pindah SD, minta ulang path hasil) punya ID sendiri
 *   dan tidak pernah menulis status film yang dilayaninya, berhasil maupun
 *   gagal; yang boleh ia perbarui hanya path hasil film itu;
 * - tahap metadata yang berakhir juga tidak menulis riwayat;
 * - selain itu status riwayat mengikuti kabar Termux apa adanya.
 */
object ProgressApplier {
  const val METADATA_STAGE = "metadata"

  suspend fun apply(repository: SettingsRepository, event: JobProgressEvent, receivedAt: Long) {
    repository.saveLastProgress(event, receivedAt)
    if (event.state == JobStatus.DONE) {
      TerClipperLink.fromOutputs(event.outputs, event.resultTitle)?.let { result ->
        repository.saveJobResult(event.resultJobId, result.videoPath, result.subtitlePath, result.title)
      }
    }
    if (event.isOptional) return
    if (event.isTerminal && event.stage == METADATA_STAGE) return
    when (event.state) {
      JobStatus.DONE -> repository.updateJobStatus(event.jobId, JobStatus.DONE, terminalMessage(event, true))
      JobStatus.FAILED -> repository.updateJobStatus(event.jobId, JobStatus.FAILED, terminalMessage(event, false))
      else -> repository.updateJobStatus(event.jobId, JobStatus.RUNNING, "Termux mengabarkan job ini sedang berjalan.")
    }
  }

  fun terminalMessage(event: JobProgressEvent, done: Boolean): String {
    val detail = event.message.ifBlank { event.label }
    return when {
      detail.isNotBlank() -> detail
      done -> "Skrip Termux mengabarkan job ini selesai."
      else -> "Skrip Termux mengabarkan job ini gagal, tanpa menyebut sebabnya. Lihat terminal Termux untuk rinciannya."
    }
  }
}

/**
 * Penerima manifest untuk kabar progress dan metadata dari skrip Termux.
 *
 * Skrip mengirimnya dengan paket tujuan yang jelas
 * (`am broadcast -a <paket>.TT_PROGRESS -p <paket> ...`), jadi Android
 * membangunkan penerima ini walaupun proses aplikasi sudah dimatikan di
 * tengah film dua jam. Kabarnya disimpan lebih dulu, baru diteruskan ke
 * layar yang kebetulan sedang hidup; urutan itu yang membuat kabar selesai
 * beserta path hasilnya tidak bisa hilang di antara keduanya.
 *
 * exported=true wajib, karena pengirimnya proses Termux. Isi kabar hanya
 * dipakai sebagai status, path, dan teks metadata, dan tidak pernah
 * menjalankan perintah apa pun.
 */
class TermuxBroadcastReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent?) {
    val payload = intent?.getStringExtra(JobProgressParser.EXTRA_PAYLOAD_B64) ?: return
    val receivedAt = System.currentTimeMillis()
    val pending = goAsync()
    val appContext = context.applicationContext
    CoroutineScope(Dispatchers.IO).launch {
      try {
        val repository = SettingsRepository(appContext)
        if (intent.action == AiSharedParser.actionFor(appContext.packageName)) {
          // Hanya tampilan sakelar; tidak ada jalur dari kabar ini ke
          // menjalankan pekerjaan atau mengubah berkas.
          AiSharedParser.parseBase64Payload(payload, receivedAt)?.let { (_, json) ->
            repository.saveAiShared(json, receivedAt)
          }
        } else if (intent.action == VideoMetadataParser.actionFor(appContext.packageName)) {
          VideoMetadataParser.parseBase64Payload(payload)?.let { metadata ->
            if (metadata.isOk) repository.saveMetadataResult(metadata)
            else repository.saveMetadataFailure(metadata)
            JobEvents.emitMetadata(metadata)
          }
        } else {
          JobProgressParser.parseBase64Payload(payload)?.let { event ->
            ProgressApplier.apply(repository, event, receivedAt)
            JobEvents.emitProgress(event, receivedAt)
          }
        }
      } catch (_: Exception) {
        // Kabar yang gagal disimpan tidak boleh menjatuhkan aplikasi;
        // pending intent hasil akhir dan tombol minta ulang path hasil
        // tetap jadi jalan pemulihannya.
      } finally {
        pending.finish()
      }
    }
  }
}
