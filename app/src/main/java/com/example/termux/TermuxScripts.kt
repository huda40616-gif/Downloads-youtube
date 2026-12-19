package com.example.termux

import android.content.Context

data class TermuxBackendScript(
  val fileName: String,
  val remotePath: String,
  val language: String,
  val summary: String,
  val content: String,
  val version: String?,
)

/**
 * Skrip backend tinggal sebagai berkas asli di assets/scripts/, bukan lagi
 * string raksasa di dalam Kotlin. Dengan begitu skrip Python bisa diuji
 * sungguhan, skrip bash bisa dibaca apa adanya, dan tidak ada tanda dolar yang
 * harus di-escape manual.
 *
 * Kontraknya: enam berkas, versi [SCRIPTS_VERSION], dan setiap berkas memuat
 * penanda [VERSION_MARKER]. Penanda itulah yang membuat deploy bisa menolak
 * menimpa skrip tablet yang lebih baru.
 */
object TermuxScripts {
  const val SCRIPTS_VERSION = "2.4.0"
  const val VERSION_MARKER = "TT_SCRIPTS_VERSION"
  const val ASSETS_DIR = "scripts"

  data class ScriptDescriptor(
    val fileName: String,
    val language: String,
    val summary: String,
  )

  val DESCRIPTORS: List<ScriptDescriptor> =
    listOf(
      ScriptDescriptor(
        fileName = "termux-url-opener",
        language = "Bash",
        summary = "Pengatur job film Arab: subtitle dulu, terjemahan, baru video. Job bisa dilanjutkan dan kabar progress dikirim ke aplikasi.",
      ),
      ScriptDescriptor(
        fileName = "tt_subtitles.py",
        language = "Python",
        summary = "Membersihkan transkrip otomatis Arab: baris bergulir dibuang, potongan pendek digabung, tumpang tindih dirapikan.",
      ),
      ScriptDescriptor(
        fileName = "translate_ai.py",
        language = "Python",
        summary = "Terjemahan film Arab ke Indonesia tanpa SDK tambahan, dengan checkpoint tiap batch dan error permanen yang berhenti seketika.",
      ),
      ScriptDescriptor(
        fileName = "srt_to_ass.py",
        language = "Python",
        summary = "Subtitle ASS yang mengikuti resolusi video sebenarnya, tiga gaya, dan batas dua baris yang ditegakkan.",
      ),
      ScriptDescriptor(
        fileName = "make_metadata.py",
        language = "Python",
        summary = "Tiga judul Indonesia, deskripsi siap salin, dan hashtag dari cuplikan subtitle yang sudah jadi. Hanya teks; tidak ada yang diunggah.",
      ),
      ScriptDescriptor(
        fileName = "ter_ai.py",
        language = "Python",
        summary = "Modul bersama keluarga Ter: sakelar penyedia AI, kebijakan limit, dan kabar langsung ke TerIntegrasi. Disebarkan ke ~/.ter-family/.",
      ),
      ScriptDescriptor(
        fileName = "tt_status.py",
        language = "Python",
        summary = "Menulis status job dan mengirim broadcast progress supaya aplikasi tahu tahap, batch, dan hasil akhirnya.",
      ),
    )

  /**
   * Penanda versi bisa ditulis dengan beberapa gaya yang wajar, misalnya
   * TT_SCRIPTS_VERSION="2.2.0" di bash atau TT_SCRIPTS_VERSION = "2.4.0" di
   * Python. Polanya sengaja longgar di bagian tengah, tetapi tetap menuntut
   * nomor versi tiga bagian di baris yang sama.
   */
  private val VERSION_REGEX = Regex("""TT_SCRIPTS_VERSION[^\d\n]{0,20}(\d+\.\d+\.\d+)""")

  private val SHARED_VERSION_REGEX = Regex("""TER_AI_VERSION[^\d\n]{0,20}(\d+\.\d+\.\d+)""")

  fun extractVersion(content: String): String? =
    VERSION_REGEX.find(content)?.groupValues?.get(1)

  fun extractSharedVersion(content: String): String? =
    SHARED_VERSION_REGEX.find(content)?.groupValues?.get(1)

  /** Versi satu berkas menurut penandanya sendiri. */
  fun versionOf(fileName: String, content: String): String? =
    if (fileName == "ter_ai.py") extractSharedVersion(content) else extractVersion(content)

  fun assetPath(fileName: String): String = "$ASSETS_DIR/$fileName"

  fun load(context: Context, descriptor: ScriptDescriptor): TermuxBackendScript {
    val content =
      context.assets.open(assetPath(descriptor.fileName)).use { stream ->
        stream.readBytes().toString(Charsets.UTF_8)
      }
    return TermuxBackendScript(
      fileName = descriptor.fileName,
      remotePath = "~/bin/${descriptor.fileName}",
      language = descriptor.language,
      summary = descriptor.summary,
      content = content,
      version = versionOf(descriptor.fileName, content),
    )
  }

  fun loadAll(context: Context): List<TermuxBackendScript> =
    DESCRIPTORS.map { load(context, it) }

  /**
   * Bandingkan dua nomor versi tiga bagian. Hasilnya negatif, nol, atau
   * positif seperti compareTo biasa; bagian yang tidak terbaca dianggap nol.
   */
  fun compareVersions(left: String, right: String): Int {
    fun parts(version: String): List<Int> =
      version.split('.').map { it.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 0 }

    val a = parts(left)
    val b = parts(right)
    for (i in 0 until maxOf(a.size, b.size)) {
      val diff = (a.getOrElse(i) { 0 }) - (b.getOrElse(i) { 0 })
      if (diff != 0) return diff
    }
    return 0
  }
}
