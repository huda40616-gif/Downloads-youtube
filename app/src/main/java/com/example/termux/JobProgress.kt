package com.example.termux

import android.util.Base64
import com.example.model.JobStatus
import org.json.JSONArray
import org.json.JSONObject

/**
 * Satu kabar progress dari skrip Termux.
 *
 * Skrip mengirimnya sebagai broadcast:
 * `am broadcast -a <package>.TT_PROGRESS --es payload_b64 <base64 JSON>`
 * dengan JSON berisi job_id, state (running|done|failed), stage, label,
 * current, total, percent, message, dan ts. Semua angka boleh tidak ada,
 * karena tahap seperti "menggabungkan MKV" memang tidak punya persen yang
 * jujur untuk dilaporkan.
 */
data class JobProgressEvent(
  val jobId: String,
  val state: String,
  val stage: String,
  val label: String,
  val current: Int?,
  val total: Int?,
  val percent: Int?,
  val message: String,
  val scriptTimestampMillis: Long?,
  /** Path hasil persis dari skrip; hanya terisi pada kabar selesai. */
  val outputs: List<String> = emptyList(),
  val resultTitle: String = "",
  /** Film yang dilayani pekerjaan pilihan ini; kosong untuk job utama. */
  val parentJobId: String = "",
  /** "metadata", "move", atau "result" untuk pekerjaan pilihan; kosong untuk job utama. */
  val jobKind: String = "",
) {
  /** Pekerjaan pilihan tidak pernah menentukan nasib job utamanya. */
  val isOptional: Boolean
    get() = parentJobId.isNotBlank() || jobKind in OPTIONAL_KINDS

  /** Riwayat yang boleh menerima path hasil dari kabar ini. */
  val resultJobId: String
    get() = parentJobId.ifBlank { jobId }

  companion object { val OPTIONAL_KINDS = setOf("move", "result", "metadata") }

  val isTerminal: Boolean
    get() = state == JobStatus.DONE || state == JobStatus.FAILED

  /** Persen yang boleh ditampilkan: dari skrip, atau dihitung dari current/total. */
  val displayPercent: Int?
    get() {
      percent?.let { return it.coerceIn(0, 100) }
      val c = current
      val t = total
      if (c != null && t != null && t > 0) {
        return ((c.toLong() * 100) / t).toInt().coerceIn(0, 100)
      }
      return null
    }

  val hasCounter: Boolean
    get() = current != null && total != null && total > 0
}

object JobProgressParser {
  const val ACTION_SUFFIX = ".TT_PROGRESS"
  const val EXTRA_PAYLOAD_B64 = "payload_b64"

  fun actionFor(packageName: String): String = packageName + ACTION_SUFFIX

  /**
   * Uraikan payload_b64. Kabar yang rusak mengembalikan null dan diabaikan;
   * aplikasi tidak boleh crash dan tidak boleh mengarang status dari kabar
   * yang tidak terbaca.
   */
  fun parseBase64Payload(payloadB64: String?): JobProgressEvent? {
    if (payloadB64.isNullOrBlank()) return null
    val json =
      try {
        String(Base64.decode(payloadB64.trim(), Base64.DEFAULT), Charsets.UTF_8)
      } catch (_: Exception) {
        return null
      }
    return parseJson(json)
  }

  fun parseJson(json: String): JobProgressEvent? {
    val obj =
      try {
        JSONObject(json)
      } catch (_: Exception) {
        return null
      }
    val jobId = obj.optString("job_id").trim()
    if (jobId.isEmpty()) return null

    val rawState = obj.optString("state").trim().lowercase()
    val state =
      when (rawState) {
        JobStatus.DONE, "finished", "complete", "completed", "success" -> JobStatus.DONE
        JobStatus.FAILED, "error", "failure" -> JobStatus.FAILED
        else -> JobStatus.RUNNING
      }

    return JobProgressEvent(
      jobId = jobId,
      state = state,
      stage = obj.optString("stage").trim(),
      label = obj.optString("label").trim(),
      current = obj.optIntOrNull("current"),
      total = obj.optIntOrNull("total"),
      percent = obj.optIntOrNull("percent"),
      message = obj.optString("message").trim(),
      scriptTimestampMillis = parseTimestamp(obj),
      outputs =
        obj.optJSONArray("outputs")?.let { array ->
          (0 until array.length()).mapNotNull { i ->
            array.optString(i).trim().takeIf { it.isNotBlank() }
          }
        } ?: emptyList(),
      resultTitle = obj.optString("result_title").trim(),
      parentJobId = obj.optString("parent_job_id").trim(),
      jobKind = obj.optString("job_kind").trim().lowercase(),
    )
  }

  /** Bentuk simpanan kabar terakhir; kontraknya sama dengan broadcastnya. */
  fun encode(event: JobProgressEvent, receivedAtMillis: Long): String =
    JSONObject().apply {
      put("job_id", event.jobId); put("state", event.state)
      put("stage", event.stage); put("label", event.label)
      put("current", event.current ?: JSONObject.NULL)
      put("total", event.total ?: JSONObject.NULL)
      put("percent", event.percent ?: JSONObject.NULL)
      put("message", event.message)
      put("ts", event.scriptTimestampMillis?.div(1000) ?: JSONObject.NULL)
      put("outputs", JSONArray(event.outputs)); put("result_title", event.resultTitle)
      if (event.parentJobId.isNotBlank()) put("parent_job_id", event.parentJobId)
      if (event.jobKind.isNotBlank()) put("job_kind", event.jobKind)
      put("_received_at", receivedAtMillis)
    }.toString()

  fun decodeStored(json: String): Pair<JobProgressEvent, Long>? {
    val event = parseJson(json) ?: return null
    val at = try { JSONObject(json).optLong("_received_at", 0L) } catch (_: Exception) { 0L }
    return event to at
  }

  private fun JSONObject.optIntOrNull(key: String): Int? {
    if (!has(key) || isNull(key)) return null
    val value = opt(key)
    return when (value) {
      is Number -> value.toDouble().takeIf { it.isFinite() }?.let { kotlin.math.round(it).toInt() }
      is String -> value.trim().toDoubleOrNull()?.let { kotlin.math.round(it).toInt() }
      else -> null
    }
  }

  /**
   * ts boleh berupa detik epoch, milidetik epoch, atau teks angka. Nilai ini
   * hanya keterangan tambahan; jam "kabar terakhir" di UI memakai waktu kabar
   * diterima tablet, yang tidak bisa meleset karena format.
   */
  private fun parseTimestamp(obj: JSONObject): Long? {
    if (!obj.has("ts") || obj.isNull("ts")) return null
    val raw: Double =
      when (val value = obj.opt("ts")) {
        is Number -> value.toDouble()
        is String -> value.trim().toDoubleOrNull() ?: return null
        else -> return null
      }
    if (!raw.isFinite() || raw <= 0) return null
    return if (raw < 100_000_000_000.0) (raw * 1000).toLong() else raw.toLong()
  }
}

/**
 * Hasil akhir satu perintah RUN_COMMAND, dikembalikan Termux lewat pending
 * intent. Semua kolom boleh null: kalau bundle-nya tidak cocok, aplikasi
 * mengaku tidak tahu alih-alih mengarang sukses.
 */
data class TermuxCommandResult(
  val jobId: String,
  val exitCode: Int?,
  val internalErrorCode: Int?,
  val internalErrorMessage: String,
  val stdoutTail: String,
  val stderrTail: String,
  val receivedAtMillis: Long,
) {
  /** true hanya kalau Termux benar-benar melaporkan kode keluar nol tanpa error internal. */
  val isReadable: Boolean
    get() = exitCode != null

  val succeeded: Boolean
    get() = exitCode == 0 && (internalErrorCode == null || internalErrorCode == RESULT_OK)

  /** Sebab kegagalan yang bisa dibaca manusia, tanpa membanjiri layar. */
  fun failureMessage(): String {
    if (internalErrorMessage.isNotBlank()) {
      return "Termux melaporkan masalah: ${internalErrorMessage.trim().take(300)}"
    }
    val detail = lastMeaningfulLine(stderrTail) ?: lastMeaningfulLine(stdoutTail)
    val base = "Proses di Termux berakhir dengan kode keluar ${exitCode ?: "tidak diketahui"}."
    return if (detail.isNullOrBlank()) base else "$base $detail"
  }

  companion object {
    /** Activity.RESULT_OK; Termux memakainya untuk "tidak ada error internal". */
    const val RESULT_OK = -1

    fun lastMeaningfulLine(text: String): String? =
      text.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .lastOrNull()
        ?.take(240)
  }
}
