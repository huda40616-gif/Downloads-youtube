package com.example.termux

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.example.data.SettingsRepository
import com.example.model.JobStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * Jembatan hasil akhir RUN_COMMAND ke ViewModel saat proses aplikasi masih
 * hidup. Kalau prosesnya sudah mati, receiver tetap menulis hasil ke riwayat
 * sendiri, jadi kabar akhirnya tidak hilang.
 */
object JobEvents {
  private val _commandResults = MutableSharedFlow<TermuxCommandResult>(extraBufferCapacity = 8)
  val commandResults = _commandResults.asSharedFlow()

  fun emit(result: TermuxCommandResult) {
    _commandResults.tryEmit(result)
  }

  private val _progress = MutableSharedFlow<Pair<JobProgressEvent, Long>>(extraBufferCapacity = 32)
  val progress = _progress.asSharedFlow()
  fun emitProgress(event: JobProgressEvent, receivedAt: Long) { _progress.tryEmit(event to receivedAt) }

  private val _metadata = MutableSharedFlow<VideoMetadata>(extraBufferCapacity = 8)
  val metadata = _metadata.asSharedFlow()
  fun emitMetadata(metadata: VideoMetadata) { _metadata.tryEmit(metadata) }
}

/**
 * Menerima bundle hasil yang dikembalikan Termux lewat pending intent
 * com.termux.RUN_COMMAND_PENDING_INTENT.
 *
 * Nama kuncinya diambil dari TermuxConstants di termux-shared:
 * bundle "result", lalu "stdout", "stderr", "exitCode", "err", dan "errmsg"
 * di dalamnya. Pembacaannya tetap defensif, karena versi Termux di tablet
 * bisa berbeda: bundle atau kunci yang hilang berarti "hasil tidak terbaca",
 * bukan crash dan bukan sukses karangan.
 *
 * Receiver ini didaftarkan di manifest dengan exported=false. Pending intent
 * dikirim atas nama aplikasi ini sendiri, jadi ia tetap sampai, dan ia juga
 * bisa menghidupkan lagi proses yang sudah dimatikan Android selama film
 * diproses.
 */
class TermuxResultReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent?) {
    val jobId = intent?.getStringExtra(EXTRA_JOB_ID)?.trim().orEmpty()
    if (jobId.isEmpty()) return

    val result = parseResult(jobId, intent)
    JobEvents.emit(result)

    if (!result.isReadable) return
    // Pekerjaan pilihan dan metadata tidak punya riwayat sendiri, dan kode
    // keluarnya tidak boleh menyentuh riwayat film mana pun.
    if (intent?.getStringExtra(EXTRA_JOB_KIND).orEmpty() in setOf("move", "result", "metadata")) return

    val pendingResult = goAsync()
    val appContext = context.applicationContext
    CoroutineScope(Dispatchers.IO).launch {
      try {
        val repository = SettingsRepository(appContext)
        if (result.succeeded) {
          repository.updateJobStatus(
            jobId = jobId,
            status = JobStatus.DONE,
            message = "Termux melaporkan proses selesai dengan kode keluar 0.",
          )
        } else {
          repository.updateJobStatus(
            jobId = jobId,
            status = JobStatus.FAILED,
            message = result.failureMessage(),
          )
        }
      } catch (_: Exception) {
        // Riwayat gagal ditulis bukan alasan untuk menjatuhkan aplikasi;
        // kabar progress terakhir tetap jadi sumber status yang lain.
      } finally {
        pendingResult.finish()
      }
    }
  }

  companion object {
    const val EXTRA_JOB_ID = "com.example.termuxtube.JOB_ID"
    const val EXTRA_JOB_KIND = "com.example.termuxtube.JOB_KIND"

    // TermuxConstants.TERMUX_APP.TERMUX_SERVICE di termux-shared.
    const val EXTRA_PLUGIN_RESULT_BUNDLE = "result"
    const val EXTRA_RESULT_STDOUT = "stdout"
    const val EXTRA_RESULT_STDERR = "stderr"
    const val EXTRA_RESULT_EXIT_CODE = "exitCode"
    const val EXTRA_RESULT_ERR = "err"
    const val EXTRA_RESULT_ERRMSG = "errmsg"

    private const val TAIL_CHARS = 2_000

    @Suppress("DEPRECATION")
    fun parseResult(jobId: String, intent: Intent?): TermuxCommandResult {
      val bundle: Bundle? =
        try {
          intent?.getBundleExtra(EXTRA_PLUGIN_RESULT_BUNDLE)
        } catch (_: Exception) {
          null
        }

      fun intOrNull(key: String): Int? {
        if (bundle == null || !bundle.containsKey(key)) return null
        return try {
          when (val value = bundle.get(key)) {
            is Number -> value.toInt()
            is String -> value.trim().toIntOrNull()
            else -> null
          }
        } catch (_: Exception) {
          null
        }
      }

      fun stringOrEmpty(key: String): String =
        try {
          bundle?.getString(key).orEmpty()
        } catch (_: Exception) {
          ""
        }

      return TermuxCommandResult(
        jobId = jobId,
        exitCode = intOrNull(EXTRA_RESULT_EXIT_CODE),
        internalErrorCode = intOrNull(EXTRA_RESULT_ERR),
        internalErrorMessage = stringOrEmpty(EXTRA_RESULT_ERRMSG),
        stdoutTail = stringOrEmpty(EXTRA_RESULT_STDOUT).takeLast(TAIL_CHARS),
        stderrTail = stringOrEmpty(EXTRA_RESULT_STDERR).takeLast(TAIL_CHARS),
        receivedAtMillis = System.currentTimeMillis(),
      )
    }
  }
}
