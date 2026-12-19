package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.JobStatus
import com.example.ui.ActiveJobState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/** Kabar yang berhenti lebih lama dari ini layak disebut terus terang. */
private const val STALE_AFTER_MILLIS = 90_000L
private const val WAITING_HINT_AFTER_MILLIS = 45_000L

/**
 * Kartu proses yang hanya menampilkan apa yang benar-benar dikabarkan Termux.
 *
 * Sebelum kabar pertama datang, kartu ini bilang menunggu dan bilangnya
 * indeterminate. Persen hanya muncul kalau skrip mengirim persen, atau kalau
 * skrip mengirim current/total yang bisa dihitung. Waktu yang berjalan memang
 * dihitung aplikasi, tetapi itu jam dinding, bukan tebakan kemajuan.
 */
@Composable
fun JobProgressCard(
  job: ActiveJobState,
  onDismiss: () -> Unit,
  onMoveToSd: (String, com.example.termux.TerClipperResult) -> Unit = { _, _ -> },
  modifier: Modifier = Modifier,
) {
  var nowMillis by remember(job.jobId) { mutableLongStateOf(System.currentTimeMillis()) }

  LaunchedEffect(job.jobId, job.isTerminal) {
    while (!job.isTerminal) {
      nowMillis = System.currentTimeMillis()
      delay(1_000L)
    }
    nowMillis = System.currentTimeMillis()
  }

  val event = job.lastEvent
  val accent =
    when (job.terminalStatus) {
      JobStatus.DONE -> MaterialTheme.colorScheme.primary
      JobStatus.FAILED -> MaterialTheme.colorScheme.error
      else -> MaterialTheme.colorScheme.tertiary
    }
  val icon =
    when {
      job.terminalStatus == JobStatus.DONE -> Icons.Rounded.CheckCircle
      job.terminalStatus == JobStatus.FAILED -> Icons.Rounded.ErrorOutline
      event == null -> Icons.Rounded.HourglassEmpty
      else -> Icons.Rounded.Sync
    }

  StudioCard(
    modifier = modifier.testTag("job_progress_card"),
    borderColor = accent.copy(alpha = 0.6f),
    containerColor = accent.copy(alpha = 0.08f),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text =
            when (job.terminalStatus) {
              JobStatus.DONE -> "Selesai — ${job.title}"
              JobStatus.FAILED -> "Gagal — ${job.title}"
              else -> if (event == null) "Menunggu Termux — ${job.title}" else "Berjalan — ${job.title}"
            },
          style = MaterialTheme.typography.titleSmall,
          color = accent,
        )
        val elapsed = elapsedText(job, nowMillis)
        if (elapsed != null) {
          Text(
            text = elapsed,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      if (job.isTerminal) {
        IconButton(onClick = onDismiss, modifier = Modifier.testTag("dismiss_job_progress_button")) {
          Icon(imageVector = Icons.Rounded.Close, contentDescription = "Tutup kartu proses")
        }
      }
    }

    if (!job.isTerminal) {
      val percent = event?.displayPercent
      if (percent != null) {
        LinearProgressIndicator(
          progress = { percent / 100f },
          modifier = Modifier.fillMaxWidth().height(8.dp).testTag("job_progress_bar"),
          color = accent,
          trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
          strokeCap = StrokeCap.Round,
        )
      } else {
        LinearProgressIndicator(
          modifier = Modifier.fillMaxWidth().height(8.dp).testTag("job_progress_bar"),
          color = accent,
          trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
          strokeCap = StrokeCap.Round,
        )
      }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      if (job.isTerminal) {
        Text(
          text = job.terminalMessage.orEmpty(),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        val finishedAt = job.finishedAtMillis
        if (finishedAt != null) {
          Text(
            text =
              buildString {
                append("Dikabarkan ${clockText(finishedAt)}")
                job.exitCode?.let { append(" • kode keluar $it") }
              },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else if (event == null) {
        Text(
          text = "Menunggu kabar pertama dari Termux. Belum ada persen yang bisa ditampilkan, karena skripnya belum mengabarkan apa pun.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        val startedAt = job.startedAtMillis
        if (startedAt != null && nowMillis - startedAt > WAITING_HINT_AFTER_MILLIS) {
          Text(
            text =
              "Sudah ${durationText(nowMillis - startedAt)} belum ada kabar. Periksa terminal Termux: " +
                "biasanya allow-external-apps belum aktif, skrip belum disebarkan, atau termux-am belum terpasang. " +
                "Hasil akhirnya tetap ditunggu aplikasi lewat pending intent Termux.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        Text(
          text = event.label.ifBlank { stageDisplayLabel(event.stage) },
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )

        val detail =
          buildList {
            if (event.hasCounter) add("${counterNoun(event.stage)} ${event.current} dari ${event.total}")
            event.displayPercent?.let { add("$it%") }
          }
        if (detail.isNotEmpty()) {
          Text(
            text = detail.joinToString(" • "),
            style = MaterialTheme.typography.labelSmall,
            color = accent,
          )
        }

        if (event.message.isNotBlank() && event.message != event.label) {
          Text(
            text = event.message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        val lastAt = job.lastEventAtMillis
        if (lastAt != null && nowMillis - lastAt > STALE_AFTER_MILLIS) {
          Text(
            text =
              "Kabar terakhir ${clockText(lastAt)} (${durationText(nowMillis - lastAt)} lalu). " +
                "Tahap yang lama seperti unduhan besar atau hardsub memang bisa diam selama ini, " +
                "tetapi kalau terminal Termux juga diam, jobnya kemungkinan berhenti.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      val clipResult = job.clipResult
      // Pindah SD yang gagal tidak menghilangkan tombol filmnya.
      if (clipResult != null && (job.terminalStatus == JobStatus.DONE ||
            (job.isOptionalJob && job.terminalStatus == JobStatus.FAILED))) {
        TerClipperButton(result = clipResult)
        MoveToSdButton(result = clipResult) { onMoveToSd(job.sourceJobId, clipResult) }
      }

      val notice = job.notice
      if (!notice.isNullOrBlank()) {
        Text(
          text = notice,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

/**
 * Nama tahap yang bisa dibaca manusia, untuk kabar yang datang tanpa label.
 * Skripnya sendiri selalu mengirim label, jadi ini jaring pengaman supaya
 * kartu proses tidak pernah menampilkan kata mentah seperti "metadata".
 */
internal fun stageDisplayLabel(stage: String): String =
  when (stage.trim().lowercase()) {
    "prereq" -> "Memeriksa prasyarat"
    "info" -> "Membaca info video"
    "adopt" -> "Mengadopsi folder job lama"
    "subtitle" -> "Mengambil transkrip Arab"
    "clean" -> "Membersihkan timing transkrip"
    "translate" -> "Menerjemahkan subtitle"
    "condense" -> "Memadatkan cue yang terlalu cepat"
    "download" -> "Mengunduh"
    "ass" -> "Menata subtitle ASS"
    "mux" -> "Menggabungkan softsub MKV"
    "encode" -> "Membakar hardsub"
    "metadata" -> "Membuat judul dan deskripsi"
    "move" -> "Memindahkan ke kartu SD"
    "result" -> "Mencari path hasil"
    "save" -> "Menyimpan hasil"
    "done" -> "Selesai"
    else -> "Termux sedang bekerja."
  }

/** Batch untuk terjemahan, bagian untuk tahap lain yang ikut menghitung. */
private fun counterNoun(stage: String): String {
  val lower = stage.lowercase()
  return if (lower.contains("translat") || lower.contains("terjemah")) "Batch" else "Bagian"
}

private fun elapsedText(job: ActiveJobState, nowMillis: Long): String? {
  val startedAt = job.startedAtMillis ?: return null
  val end = job.finishedAtMillis ?: nowMillis
  val duration = durationText((end - startedAt).coerceAtLeast(0L))
  return if (job.isTerminal) "Lama proses $duration" else "Sudah berjalan $duration"
}

internal fun durationText(millis: Long): String {
  val totalSeconds = millis / 1_000L
  val hours = totalSeconds / 3_600L
  val minutes = (totalSeconds % 3_600L) / 60L
  val seconds = totalSeconds % 60L
  return when {
    hours > 0 -> "$hours jam $minutes menit"
    minutes > 0 -> "$minutes menit $seconds detik"
    else -> "$seconds detik"
  }
}

private fun clockText(millis: Long): String =
  SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(millis))
