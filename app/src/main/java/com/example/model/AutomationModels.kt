package com.example.model

/** Bahasa transkrip bawaan: aplikasi ini khusus film Arab. */
const val DEFAULT_TRANSCRIPT_LANG = "ar,ar-orig"

/**
 * Nama font subtitle bawaan. Berkasnya ikut disebarkan aplikasi dari
 * res/font/montserrat.ttf ke ~/fonts/Montserrat.ttf di Termux, jadi nama ini
 * benar-benar punya berkas di tablet (bukan preset berlisensi yang tidak ada).
 */
const val DEFAULT_SUBTITLE_FONT = "Montserrat"

enum class AutomationMode(
  val code: Int,
  val title: String,
  val shortTitle: String,
  val description: String,
  val usesAi: Boolean,
  val usesSubtitleStyle: Boolean,
  val usesTranscriptLang: Boolean,
  val usesVideoQuality: Boolean,
) {
  VIDEO_MP4(
    code = 1,
    title = "Video Saja",
    shortTitle = "Video",
    description = "Unduh video saja pada kualitas pilihanmu, tanpa subtitle.",
    usesAi = false,
    usesSubtitleStyle = false,
    usesTranscriptLang = false,
    usesVideoQuality = true,
  ),
  AUDIO_MP3(
    code = 2,
    title = "Audio MP3",
    shortTitle = "MP3 Audio",
    description = "Ambil audio terbaik yang tersedia lalu ubah jadi MP3. Bitrate mengikuti sumbernya, jadi tidak ada janji angka tertentu.",
    usesAi = false,
    usesSubtitleStyle = false,
    usesTranscriptLang = false,
    usesVideoQuality = false,
  ),
  VIDEO_SRT(
    code = 3,
    title = "Video + Transkrip Arab Asli (.srt)",
    shortTitle = "Video + SRT Arab",
    description = "Unduh video lengkap dengan transkrip Arab aslinya, tanpa terjemahan AI.",
    usesAi = false,
    usesSubtitleStyle = false,
    usesTranscriptLang = true,
    usesVideoQuality = true,
  ),
  TRANSCRIPT_GEMINI(
    code = 4,
    title = "Subtitle Indonesia Saja (Gemini)",
    shortTitle = "Subtitle Indo",
    description = "Ambil transkrip Arab lalu terjemahkan jadi subtitle Indonesia via Gemini, tanpa mengunduh video.",
    usesAi = true,
    usesSubtitleStyle = false,
    usesTranscriptLang = true,
    usesVideoQuality = false,
  ),
  TRANSCRIPT_OPENAI_GROQ(
    code = 5,
    title = "Subtitle Indonesia Saja (OpenAI / Groq)",
    shortTitle = "Subtitle OpenAI/Groq",
    description = "Pilihan lanjutan: transkrip Arab diterjemahkan via OpenAI atau Groq. Bawaan aplikasi tetap Gemini.",
    usesAi = true,
    usesSubtitleStyle = false,
    usesTranscriptLang = true,
    usesVideoQuality = false,
  ),
  ARAB_FILM(
    code = 6,
    title = "Film Arab + Subtitle Indonesia",
    shortTitle = "Film Arab + Sub Indo",
    description = "Subtitle diambil dan diterjemahkan dulu, video belakangan. Hasilnya softsub MKV (cepat) atau hardsub (dibakar, lama).",
    usesAi = true,
    usesSubtitleStyle = true,
    usesTranscriptLang = true,
    usesVideoQuality = true,
  ),
  ;

  /**
   * Mode yang menghasilkan subtitle Indonesia (4, 5, dan 6). Subtitle itulah
   * bahan judul, deskripsi, dan hashtag, jadi pilihan metadata hanya berlaku
   * untuk mode-mode ini. Skripnya sendiri juga melewati metadata untuk mode
   * lain, tetapi aplikasi tidak perlu menjanjikan yang tidak akan terjadi.
   */
  val producesIndonesianSubtitles: Boolean
    get() = code == 4 || code == 5 || code == 6
}

/**
 * Provider AI. Nama model TIDAK disimpan di sini; satu-satunya sumber nama model
 * adalah [ModelConfig], supaya pensiunnya satu model cukup diperbaiki di satu
 * tempat (atau bahkan cukup dari kolom model di Pengaturan).
 */
enum class AiProvider(
  val id: String,
  val displayName: String,
  val envKeyName: String,
  val isDefault: Boolean,
) {
  GEMINI(id = "gemini", displayName = "Gemini", envKeyName = "GEMINI_API_KEY", isDefault = true),
  OPENAI(id = "openai", displayName = "OpenAI", envKeyName = "OPENAI_API_KEY", isDefault = false),
  GROQ(id = "groq", displayName = "Groq", envKeyName = "GROQ_API_KEY", isDefault = false),
}

/**
 * Satu-satunya sumber nama model di aplikasi.
 *
 * Pengguna tetap bisa menimpa model Gemini dari kolom bebas di Pengaturan
 * (lihat [UserSettings.geminiModel]), karena model bisa pensiun kapan saja dan
 * itu tidak boleh menunggu rilis aplikasi baru.
 */
object ModelConfig {
  const val GEMINI_DEFAULT_MODEL = "gemini-3.5-flash-lite"
  const val GEMINI_FALLBACK_MODEL = "gemini-3.5-flash"

  private data class ProviderModels(
    val defaultModel: String,
    val fallbackModel: String,
    val choices: List<String>,
  )

  private val byProvider =
    mapOf(
      AiProvider.GEMINI to
        ProviderModels(
          defaultModel = GEMINI_DEFAULT_MODEL,
          fallbackModel = GEMINI_FALLBACK_MODEL,
          choices = listOf(GEMINI_DEFAULT_MODEL, GEMINI_FALLBACK_MODEL),
        ),
      AiProvider.OPENAI to
        ProviderModels(
          defaultModel = "gpt-4o-mini",
          fallbackModel = "gpt-4.1-mini",
          choices = listOf("gpt-4o-mini", "gpt-4.1-mini", "gpt-4o"),
        ),
      AiProvider.GROQ to
        ProviderModels(
          defaultModel = "llama-3.3-70b-versatile",
          fallbackModel = "llama-3.1-8b-instant",
          choices = listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant"),
        ),
    )

  fun defaultModel(provider: AiProvider): String = byProvider.getValue(provider).defaultModel

  fun fallbackModel(provider: AiProvider): String = byProvider.getValue(provider).fallbackModel

  fun choices(provider: AiProvider): List<String> = byProvider.getValue(provider).choices

  /**
   * Model Gemini generasi sebelum 3 sudah pensiun dan API membalas 404 untuk
   * semuanya. Deteksinya memakai pola nomor versi, bukan daftar nama, supaya
   * varian apa pun dari generasi lama ikut tertangkap.
   */
  private val GEMINI_VERSION_REGEX = Regex("""^gemini-(\d+)(?:\.\d+)?(?:-.*)?$""")

  fun isRetiredModel(model: String): Boolean {
    val cleaned = model.trim().lowercase().removePrefix("models/")
    if (cleaned.isEmpty()) return false
    val major = GEMINI_VERSION_REGEX.matchEntire(cleaned)?.groupValues?.get(1)?.toIntOrNull()
    if (major != null) return major < 3
    // Nama Gemini lama tanpa nomor versi yang jelas, misalnya "gemini-pro".
    return cleaned.startsWith("gemini-") && cleaned.none { it.isDigit() }
  }

  /**
   * Kembalikan model yang aman dipakai: kosong atau sudah pensiun diganti
   * bawaan provider. Dipakai saat membaca riwayat, saat menjalankan ulang job
   * lama, dan saat membaca pengaturan tersimpan.
   */
  fun migrate(provider: AiProvider, model: String?): String {
    val cleaned = model?.trim().orEmpty().removePrefix("models/")
    return if (cleaned.isEmpty() || isRetiredModel(cleaned)) defaultModel(provider) else cleaned
  }

  /** Pilihan model yang ditampilkan, termasuk model kustom pengguna bila ada. */
  fun choicesWithCustom(provider: AiProvider, customModel: String): List<String> {
    val base = choices(provider)
    val custom = customModel.trim()
    return if (custom.isEmpty() || base.contains(custom) || isRetiredModel(custom)) {
      base
    } else {
      listOf(custom) + base
    }
  }

  /**
   * Model cadangan yang benar-benar dikirim ke skrip. Kalau cadangan sama
   * dengan model utama, cadangannya tidak berguna, jadi pakai sisi lain dari
   * pasangan bawaan/cadangan.
   */
  fun effectiveFallback(provider: AiProvider, model: String, configuredFallback: String): String {
    val fallback = migrate(provider, configuredFallback.ifBlank { fallbackModel(provider) })
    if (fallback != model) return fallback
    return if (model == defaultModel(provider)) fallbackModel(provider) else defaultModel(provider)
  }
}

enum class SubtitleStyle(
  val id: String,
  val displayName: String,
  val summary: String,
  val assSpec: String,
) {
  CINEMATIC(
    id = "cinematic",
    displayName = "Sinematik",
    summary = "Tanpa outline, drop shadow halus tajam ({\\be0}).",
    assSpec = "BorderStyle: 1 • Outline: 0 • Shadow: 3 • BackColour: &H40000000 • {\\be0}",
  ),
  OUTLINE(
    id = "outline",
    displayName = "YouTube Outline",
    summary = "Stroke hitam tipis tajam tanpa bayangan.",
    assSpec = "BorderStyle: 1 • Outline: 2 • Shadow: 0 • OutlineColour: &H00000000",
  ),
  BOX(
    id = "box",
    displayName = "YouTube Box",
    summary = "Kotak latar hitam transparan 55% (libass).",
    assSpec = "BorderStyle: 3 • Outline: 10 • Shadow: 0 • OutlineColour: &H73000000",
  ),
}

/** Bentuk hasil mode 6. Softsub adalah bawaan karena jauh lebih cepat. */
enum class OutputMode(
  val id: String,
  val displayName: String,
  val description: String,
) {
  SOFTSUB(
    id = "softsub",
    displayName = "Softsub MKV",
    description = "Cepat, selesai dalam hitungan detik setelah unduhan. Kualitas gambar utuh dan subtitle bisa dimatikan di pemutar yang mendukung MKV.",
  ),
  HARDSUB(
    id = "hardsub",
    displayName = "Hardsub (dibakar)",
    description = "Lama, karena seluruh film di-encode ulang di tablet. Pilih ini hanya kalau TV atau tempat berbagimu tidak bisa membaca subtitle MKV.",
  ),
}

// Lokasi hasil tidak lagi pilihan di Beranda sejak v2.2.0: hasil selalu
// selesai di folder per video di Downloads, dan pemindahan ke kartu SD
// manual lewat tombol. Enum pilihannya dibuang di v2.3.0 supaya layar dan
// kode tidak lagi menjanjikan pilihan yang tidak ada.

/** Kualitas video yang boleh diminta ke skrip (--max-height). */
val VideoQualityOptions = listOf(720, 1080)

data class TranscriptLangOption(
  val code: String,
  val label: String,
)

/**
 * Hanya Arab. Prompt terjemahannya memang khusus dialek Arab, jadi menawarkan
 * bahasa lain hanya menghasilkan terjemahan yang melenceng. Kolom manual bebas
 * tetap ada untuk kebutuhan lain.
 */
val DefaultTranscriptLanguages =
  listOf(
    TranscriptLangOption(DEFAULT_TRANSCRIPT_LANG, "Arab (ar, lalu ar-orig)"),
    TranscriptLangOption("ar", "Arab saja (ar)"),
    TranscriptLangOption("ar-orig", "Arab asli saja (ar-orig)"),
  )

data class TermuxStatus(
  val isTermuxInstalled: Boolean = false,
  val isTermuxApiInstalled: Boolean = false,
  val hasRunCommandPermission: Boolean = false,
  val termuxVersion: String? = null,
)

/** Status job. Selesai/gagal hanya boleh datang dari kabar nyata Termux. */
object JobStatus {
  const val SENT = "sent"
  const val RUNNING = "running"
  const val DONE = "done"
  const val FAILED = "failed"

  fun isTerminal(status: String): Boolean = status == DONE || status == FAILED

  fun label(status: String): String =
    when (status) {
      SENT -> "Terkirim"
      RUNNING -> "Berjalan"
      DONE -> "Selesai"
      FAILED -> "Gagal"
      else -> "Terkirim"
    }
}

data class JobRecord(
  val id: String,
  val timestampMillis: Long,
  val title: String,
  val url: String,
  val modeCode: Int,
  val providerId: String,
  val model: String,
  val subLang: String,
  val subtitleStyleId: String,
  val commandPreview: String,
  val status: String,
  val message: String,
  val outputModeId: String = OutputMode.SOFTSUB.id,
  val maxHeight: Int = 720,
  /**
   * Path hasil persis dari kabar selesai skrip (v2.2.0 ke atas). Riwayat lama
   * tidak punya ini dan memang tidak bisa direka ulang dari judul, jadi hasil
   * lama tidak mendapat tombol TerClipper.
   */
  val resultVideoPath: String? = null,
  val resultSubtitlePath: String? = null,
  val resultTitle: String? = null,
)

data class UserSettings(
  val geminiApiKey: String = "",
  val openaiApiKey: String = "",
  val groqApiKey: String = "",
  val batchSize: Int = 60,
  val subtitleFont: String = DEFAULT_SUBTITLE_FONT,
  val runInBackground: Boolean = false,
  val geminiModel: String = ModelConfig.GEMINI_DEFAULT_MODEL,
  val geminiFallbackModel: String = ModelConfig.GEMINI_FALLBACK_MODEL,
  /**
   * Siapkan judul, deskripsi, dan hashtag sesudah subtitle Indonesia selesai.
   * Bawaannya menyala, karena teks itu bagian dari hasil yang memang diminta;
   * sekali pengguna mengubahnya, pilihan tersimpan itulah yang dipakai.
   */
  val wantMetadata: Boolean = true,
)

/** Satu permintaan job yang utuh, supaya tanda tangan fungsi tidak membengkak. */
data class AutomationRequest(
  val jobId: String,
  val url: String,
  val mode: AutomationMode,
  val provider: AiProvider,
  val model: String,
  val fallbackModel: String,
  val subLang: String,
  val subtitleStyle: SubtitleStyle,
  val outputMode: OutputMode,
  val maxHeight: Int,
  /** Kirim --metadata ke opener. Sudah disaring per mode oleh pemanggil. */
  val wantMetadata: Boolean = false,
)

sealed class TermuxLaunchResult {
  data class Success(
    val title: String,
    val message: String,
    val commandPreview: String,
  ) : TermuxLaunchResult()

  data class Error(
    val title: String,
    val message: String,
    val commandPreview: String = "",
    val requiresPermission: Boolean = false,
    val requiresTermuxInstall: Boolean = false,
  ) : TermuxLaunchResult()
}

/**
 * Persen keberhasilan dari riwayat sungguhan, rumus bersama keluarga Ter:
 * pekerjaan selesai dibagi pekerjaan berakhir (selesai + gagal). Pekerjaan
 * yang masih berjalan atau baru terkirim tidak masuk penyebut, dan satu id
 * dihitung sekali. Penyebut nol berarti belum ada data, bukan 0%.
 */
data class SuccessStats(val done: Int, val failed: Int) {
  val finished: Int get() = done + failed
  val percent: Int?
    get() = if (finished == 0) null else kotlin.math.round(done * 100.0 / finished).toInt()
  val fraction: String get() = "$done dari $finished pekerjaan"

  companion object {
    fun from(history: List<JobRecord>): SuccessStats {
      val byId = history.filter { it.id.isNotBlank() }.associateBy { it.id }.values
      return SuccessStats(
        done = byId.count { it.status == JobStatus.DONE },
        failed = byId.count { it.status == JobStatus.FAILED },
      )
    }
  }
}
