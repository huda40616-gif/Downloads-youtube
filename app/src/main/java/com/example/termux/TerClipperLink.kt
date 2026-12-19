package com.example.termux

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent

/**
 * Hasil yang benar-benar bisa diserahkan ke TerClipper.
 *
 * Path-nya datang dari kabar selesai skrip Termux, bukan ditebak aplikasi dari
 * judul atau folder Download. Video dan subtitle harus dua-duanya ada; kalau
 * salah satu tidak diketahui, tombolnya memang tidak boleh tampil aktif.
 */
data class TerClipperResult(
  val videoPath: String,
  val subtitlePath: String,
  val title: String? = null,
) {
  /** Folder hasil, dikirim juga supaya TerClipper bisa menemukan metadata-nya. */
  val folderPath: String?
    get() = videoPath.substringBeforeLast('/', missingDelimiterValue = "").takeIf { it.isNotBlank() }
}

/**
 * Kontrak intent TerClipper, persis seperti README-ANDROID.md di proyek itu:
 * action `com.ulil.terclipper.OPEN_RESULT`, paket disebut eksplisit, dan
 * extras String `folder`, `video`, `subtitle`, `title`. Hasil TermuxTube rata
 * di Download dan beberapa film berbagi folder yang sama, jadi berkas
 * persisnya selalu ikut dikirim, bukan cuma foldernya.
 */
object TerClipperLink {
  const val PACKAGE_NAME = "com.ulil.terclipper"
  const val ACTION_OPEN_RESULT = "com.ulil.terclipper.OPEN_RESULT"

  private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "avi", "m4v", "ts")

  /**
   * Pilih pasangan video + subtitle dari daftar hasil skrip.
   *
   * Subtitle Indonesia SRT yang diutamakan, karena timing barisnya persis dari
   * terjemahan dan teksnya bersih dari penataan ASS. ASS jadi pilihan kedua,
   * lalu SRT lain (mode transkrip). Path yang tidak absolut ditolak, sama
   * seperti yang dilakukan TerClipper di sisi penerimanya.
   */
  fun fromOutputs(outputs: List<String>, title: String?): TerClipperResult? {
    val paths = outputs.map { it.trim() }.filter { it.startsWith("/") && it.length > 1 }
    val video = paths.firstOrNull { it.extension() in VIDEO_EXTENSIONS } ?: return null
    val subtitle =
      paths.firstOrNull { it.lowercase().endsWith(".id.srt") }
        ?: paths.firstOrNull { it.lowercase().endsWith(".id.ass") }
        ?: paths.firstOrNull { it.extension() in setOf("srt", "ass", "ssa", "vtt") }
        ?: return null
    return TerClipperResult(video, subtitle, title?.trim()?.takeIf { it.isNotBlank() })
  }

  /** Hasil tersimpan hanya sah kalau dua path-nya sama-sama ada dan absolut. */
  fun fromStored(videoPath: String?, subtitlePath: String?, title: String?): TerClipperResult? {
    val video = videoPath?.trim()?.takeIf { it.startsWith("/") } ?: return null
    val subtitle = subtitlePath?.trim()?.takeIf { it.startsWith("/") } ?: return null
    return TerClipperResult(video, subtitle, title?.trim()?.takeIf { it.isNotBlank() })
  }

  fun isInstalled(context: Context): Boolean =
    try {
      // Butuh <queries> di manifest supaya jawabannya benar di Android 11+.
      @Suppress("DEPRECATION")
      context.packageManager.getPackageInfo(PACKAGE_NAME, 0)
      true
    } catch (_: Exception) {
      false
    }

  fun buildIntent(result: TerClipperResult): Intent =
    Intent(ACTION_OPEN_RESULT).apply {
      setPackage(PACKAGE_NAME)
      addCategory(Intent.CATEGORY_DEFAULT)
      result.folderPath?.let { putExtra("folder", it) }
      putExtra("video", result.videoPath)
      putExtra("subtitle", result.subtitlePath)
      result.title?.let { putExtra("title", it) }
    }

  /** false berarti TerClipper belum terpasang atau tidak menerima intent ini. */
  fun open(context: Context, result: TerClipperResult): Boolean {
    val intent = buildIntent(result)
    @Suppress("DEPRECATION")
    if (context.packageManager.resolveActivity(intent, 0) == null) return false
    return try {
      context.startActivity(intent)
      true
    } catch (_: ActivityNotFoundException) {
      false
    } catch (_: Exception) {
      false
    }
  }

  private fun String.extension(): String = substringAfterLast('.', "").lowercase()
}
