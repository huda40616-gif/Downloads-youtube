package com.example.model

enum class AutomationMode(
  val code: Int,
  val title: String,
  val shortTitle: String,
  val description: String,
  val usesAi: Boolean,
  val usesSubtitleStyle: Boolean,
  val usesTranscriptLang: Boolean,
) {
  VIDEO_MP4(
    code = 1,
    title = "Video MP4 (Kualitas Terbaik)",
    shortTitle = "MP4 HD",
    description = "Unduh video MP4 kualitas tertinggi + audio terbaik.",
    usesAi = false,
    usesSubtitleStyle = false,
    usesTranscriptLang = false,
  ),
  AUDIO_MP3(
    code = 2,
    title = "Audio MP3",
    shortTitle = "MP3 Audio",
    description = "Ekstrak audio jernih dalam format MP3 320kbps.",
    usesAi = false,
    usesSubtitleStyle = false,
    usesTranscriptLang = false,
  ),
  VIDEO_SRT(
    code = 3,
    title = "Video MP4 + Transkrip Asli (.srt)",
    shortTitle = "MP4 + SRT",
    description = "Unduh video MP4 lengkap dengan subtitle asli.",
    usesAi = false,
    usesSubtitleStyle = false,
    usesTranscriptLang = true,
  ),
  TRANSCRIPT_GEMINI(
    code = 4,
    title = "Transkrip + Terjemahan AI (Gemini)",
    shortTitle = "SRT Gemini",
    description = "Ambil transkrip lalu terjemahkan natural via Gemini.",
    usesAi = true,
    usesSubtitleStyle = false,
    usesTranscriptLang = true,
  ),
  TRANSCRIPT_OPENAI_GROQ(
    code = 5,
    title = "Transkrip + Terjemahan AI (OpenAI / Groq)",
    shortTitle = "SRT OpenAI/Groq",
    description = "Ambil transkrip lalu terjemahkan via OpenAI atau Groq.",
    usesAi = true,
    usesSubtitleStyle = false,
    usesTranscriptLang = true,
  ),
  FULL_HARDSUB(
    code = 6,
    title = "Full Otomatis: Video + Transkrip + Terjemahan + Hardsub ASS",
    shortTitle = "Full Hardsub",
    description = "Pipeline lengkap hingga burn subtitle ASS profesional.",
    usesAi = true,
    usesSubtitleStyle = true,
    usesTranscriptLang = true,
  ),
}

enum class AiProvider(
  val id: String,
  val displayName: String,
  val defaultModel: String,
  val models: List<String>,
  val envKeyName: String,
) {
  GEMINI(
    id = "gemini",
    displayName = "Gemini",
    defaultModel = "gemini-2.5-flash",
    models = listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash"),
    envKeyName = "GEMINI_API_KEY",
  ),
  OPENAI(
    id = "openai",
    displayName = "OpenAI",
    defaultModel = "gpt-4o-mini",
    models = listOf("gpt-4o-mini", "gpt-4o", "gpt-4.1-mini"),
    envKeyName = "OPENAI_API_KEY",
  ),
  GROQ(
    id = "groq",
    displayName = "Groq",
    defaultModel = "llama-3.3-70b-versatile",
    models = listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant", "mixtral-8x7b-32768"),
    envKeyName = "GROQ_API_KEY",
  ),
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

data class TranscriptLangOption(
  val code: String,
  val label: String,
)

val DefaultTranscriptLanguages = listOf(
  TranscriptLangOption("ar,ar-orig,ar-EG,ar-SA,en", "AR • Arab (Prioritas)"),
  TranscriptLangOption("ar", "AR • Arab Baku"),
  TranscriptLangOption("en", "EN • Inggris"),
  TranscriptLangOption("ja", "JA • Jepang"),
  TranscriptLangOption("ko", "KO • Korea"),
  TranscriptLangOption("id", "ID • Indonesia"),
  TranscriptLangOption("zh-Hans", "ZH • Mandarin"),
  TranscriptLangOption("es", "ES • Spanyol"),
  TranscriptLangOption("fr", "FR • Prancis"),
  TranscriptLangOption("de", "DE • Jerman"),
)

data class TermuxStatus(
  val isTermuxInstalled: Boolean = false,
  val isTermuxApiInstalled: Boolean = false,
  val hasRunCommandPermission: Boolean = false,
  val termuxVersion: String? = null,
)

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
  val success: Boolean,
  val message: String,
)

data class UserSettings(
  val geminiApiKey: String = "",
  val openaiApiKey: String = "",
  val groqApiKey: String = "",
  val batchSize: Int = 80,
  val subtitleFont: String = "Montserrat Medium",
  val runInBackground: Boolean = false,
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
