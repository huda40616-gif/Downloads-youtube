package com.example.termux

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * Judul, deskripsi, dan hashtag Indonesia yang disiapkan skrip Termux.
 *
 * Skrip mengirimnya sebagai broadcast
 * `am broadcast -a <package>.TT_METADATA --es payload_b64 <base64 JSON>`,
 * dengan kontrak yang ditulis di docstring `make_metadata.py`. Ini teks siap
 * salin, bukan unggahan: tidak ada OAuth, token bot, atau cookie di mana pun,
 * dan aplikasi ini tidak pernah mengunggah apa pun sendiri.
 *
 * Status `failed` sama sahnya dengan `ok`, dan ia hanya berarti metadatanya
 * yang gagal. Subtitle dan film hasilnya sudah selesai sebelum langkah ini
 * mulai, jadi kegagalan di sini tidak pernah mengubah status job utama.
 */
data class VideoMetadata(
  val jobId: String,
  val videoId: String,
  val isOk: Boolean,
  val error: String,
  val titles: List<String>,
  val description: String,
  val hashtags: List<String>,
  val sourceUrl: String,
  val originalTitle: String,
  val durationSec: Double?,
  val width: Int?,
  val height: Int?,
  val orientation: String,
  val outputKind: String,
  val metadataJsonPath: String,
  val metadataTxtPath: String,
  val scriptTimestampSec: Long?,
) {
  val hashtagsText: String
    get() = hashtags.joinToString(" ")

  /** Judul terpilih yang aman, berapa pun indeks tersimpan yang lama. */
  fun titleAt(index: Int): String = titles.getOrNull(index.coerceIn(0, (titles.size - 1).coerceAtLeast(0))).orEmpty()

  /**
   * Teks utuh untuk disalin atau dibagikan: judul terpilih, deskripsi, lalu
   * hashtag. Deskripsinya sudah memuat kredit URL video asli dari skrip, jadi
   * di sini tidak ada yang ditambahkan atau dikurangi dari isinya.
   */
  fun fullText(selectedTitleIndex: Int): String =
    listOf(titleAt(selectedTitleIndex), description, hashtagsText)
      .filter { it.isNotBlank() }
      .joinToString("\n\n")

  /** Keterangan singkat dari fakta berkas, hanya bagian yang benar-benar ada. */
  fun factsLine(): String =
    buildList {
      durationSec?.let { add(durationText(it)) }
      if (width != null && height != null) add("${width}×${height}")
      when (orientation) {
        "landscape" -> add("mendatar")
        "portrait" -> add("tegak")
        "square" -> add("persegi")
      }
      when (outputKind) {
        "softsub-mkv" -> add("softsub MKV")
        "hardsub-mp4" -> add("hardsub MP4")
        "subtitle" -> add("subtitle saja")
      }
    }.joinToString(" • ")

  companion object {
    internal fun durationText(seconds: Double): String {
      val total = kotlin.math.round(seconds).toLong().coerceAtLeast(0L)
      val hours = total / 3_600L
      val minutes = (total % 3_600L) / 60L
      val secs = total % 60L
      return when {
        hours > 0 -> "$hours jam $minutes menit"
        minutes > 0 -> "$minutes menit $secs detik"
        else -> "$secs detik"
      }
    }
  }
}

object VideoMetadataParser {
  const val ACTION_SUFFIX = ".TT_METADATA"
  const val EXTRA_PAYLOAD_B64 = JobProgressParser.EXTRA_PAYLOAD_B64
  const val SUPPORTED_VERSION = 1

  /**
   * Skrip membatasi JSON broadcastnya 32.000 byte, jadi Base64-nya tidak
   * sampai 43.000 karakter. Receiver-nya diekspor (pengirimnya Termux),
   * jadi muatan yang jauh lebih besar dari itu bukan kabar skrip kita dan
   * tidak perlu diuraikan sama sekali.
   */
  private const val MAX_PAYLOAD_B64_CHARS = 100_000
  private const val MAX_TITLES = 3
  private const val MAX_HASHTAGS = 12

  fun actionFor(packageName: String): String = packageName + ACTION_SUFFIX

  /**
   * Uraikan payload_b64. Kabar yang rusak mengembalikan null dan diabaikan;
   * aplikasi tidak boleh crash dan tidak boleh mengarang judul dari kabar
   * yang tidak terbaca.
   */
  fun parseBase64Payload(payloadB64: String?): VideoMetadata? {
    val cleaned = payloadB64?.trim().orEmpty()
    if (cleaned.isEmpty() || cleaned.length > MAX_PAYLOAD_B64_CHARS) return null
    val json =
      try {
        String(Base64.decode(cleaned, Base64.DEFAULT), Charsets.UTF_8)
      } catch (_: Exception) {
        return null
      }
    return parseJson(json)
  }

  fun parseJson(json: String): VideoMetadata? {
    val obj =
      try {
        JSONObject(json)
      } catch (_: Exception) {
        return null
      }

    // Versi kontrak yang tidak dikenal ditolak, bukan ditebak. Skrip yang
    // lebih baru daripada aplikasi ini boleh saja mengubah arti kolomnya.
    val version = (obj.opt("version") as? Number)?.toInt() ?: return null
    if (version != SUPPORTED_VERSION) return null

    val status = obj.stringOrEmpty("status").trim().lowercase()
    if (status != "ok" && status != "failed") return null
    val isOk = status == "ok"

    val titles = obj.stringList("titles", maxItems = MAX_TITLES, maxChars = 300)
    val description = obj.stringOrEmpty("description").trim().take(20_000)
    if (isOk && (titles.isEmpty() || description.isBlank())) {
      // "Berhasil" tanpa judul atau deskripsi bukan metadata; menampilkannya
      // hanya akan terlihat seperti aplikasi mengarang hasil kosong.
      return null
    }

    val orientation = obj.stringOrEmpty("orientation").trim().lowercase()
    return VideoMetadata(
      jobId = obj.stringOrEmpty("job_id").trim().take(200),
      videoId = obj.stringOrEmpty("video_id").trim().take(100),
      isOk = isOk,
      error = if (isOk) "" else obj.stringOrEmpty("error").trim().take(2_000),
      titles = if (isOk) titles else emptyList(),
      description = if (isOk) description else "",
      hashtags =
        if (isOk) obj.stringList("hashtags", maxItems = MAX_HASHTAGS, maxChars = 100)
        else emptyList(),
      sourceUrl = obj.stringOrEmpty("source_url").trim().take(500),
      originalTitle = obj.stringOrEmpty("original_title").trim().take(500),
      durationSec = obj.positiveDoubleOrNull("duration_sec"),
      width = obj.positiveIntOrNull("width"),
      height = obj.positiveIntOrNull("height"),
      orientation = if (orientation in listOf("landscape", "portrait", "square")) orientation else "",
      outputKind = obj.stringOrEmpty("output_kind").trim().take(50),
      metadataJsonPath = obj.stringOrEmpty("metadata_json_path").trim().take(1_000),
      metadataTxtPath = obj.stringOrEmpty("metadata_txt_path").trim().take(1_000),
      scriptTimestampSec = (obj.opt("ts") as? Number)?.toLong()?.takeIf { it > 0 },
    )
  }

  /** Tulis lagi dengan kontrak yang sama, supaya DataStore dan skrip sependapat. */
  fun encode(metadata: VideoMetadata): String =
    JSONObject().apply {
      put("version", SUPPORTED_VERSION)
      put("job_id", metadata.jobId)
      put("video_id", metadata.videoId)
      put("status", if (metadata.isOk) "ok" else "failed")
      put("error", metadata.error)
      put("titles", JSONArray(metadata.titles))
      put("description", metadata.description)
      put("hashtags", JSONArray(metadata.hashtags))
      put("source_url", metadata.sourceUrl)
      put("original_title", metadata.originalTitle)
      put("duration_sec", metadata.durationSec ?: JSONObject.NULL)
      put("width", metadata.width ?: JSONObject.NULL)
      put("height", metadata.height ?: JSONObject.NULL)
      put("orientation", metadata.orientation)
      put("output_kind", metadata.outputKind)
      put("metadata_json_path", metadata.metadataJsonPath)
      put("metadata_txt_path", metadata.metadataTxtPath)
      put("ts", metadata.scriptTimestampSec ?: JSONObject.NULL)
    }.toString()

  // Hanya teks sungguhan yang diterima. optString akan mengubah angka atau
  // boolean jadi teks, dan itu cara halus untuk mengarang isi kolom.
  private fun JSONObject.stringOrEmpty(key: String): String = opt(key) as? String ?: ""

  private fun JSONObject.stringList(key: String, maxItems: Int, maxChars: Int): List<String> {
    val array = opt(key) as? JSONArray ?: return emptyList()
    val items = mutableListOf<String>()
    for (i in 0 until array.length()) {
      val text = (array.opt(i) as? String)?.trim().orEmpty()
      if (text.isNotEmpty() && text !in items) items.add(text.take(maxChars))
      if (items.size >= maxItems) break
    }
    return items
  }

  private fun JSONObject.positiveDoubleOrNull(key: String): Double? =
    (opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0 }

  private fun JSONObject.positiveIntOrNull(key: String): Int? =
    (opt(key) as? Number)?.toDouble()
      ?.takeIf { it.isFinite() && it > 0 && it <= 100_000 }
      ?.let { kotlin.math.round(it).toInt() }
}
