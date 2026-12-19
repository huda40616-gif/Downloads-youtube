package com.example.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

/** Keadaan tombol "Cek model aktif" di Pengaturan. */
data class GeminiModelCheckState(
  val isLoading: Boolean = false,
  val models: List<String> = emptyList(),
  val errorMessage: String? = null,
  val hasChecked: Boolean = false,
)

/**
 * Mengambil daftar model Gemini yang benar-benar aktif untuk key pengguna.
 *
 * Ini jawaban paling jujur untuk "model mana yang masih hidup": daftarnya
 * datang dari API memakai key yang pengguna isi sendiri, bukan dari ingatan
 * aplikasi. Key dikirim lewat header, tidak pernah masuk URL dan tidak pernah
 * dicatat ke log atau pesan kesalahan.
 */
object GeminiModelsApi {
  private const val MODELS_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models"
  private const val TIMEOUT_MILLIS = 20_000
  private const val MAX_PAGES = 5

  sealed class Result {
    data class Success(val models: List<String>) : Result()

    data class Failure(val message: String) : Result()
  }

  /** Panggilan jaringan; jalankan dari Dispatchers.IO. */
  fun fetchActiveModels(apiKey: String): Result {
    val key = apiKey.trim()
    if (key.isEmpty()) {
      return Result.Failure("Isi GEMINI_API_KEY dulu, lalu tekan Cek model aktif lagi.")
    }

    val collected = mutableListOf<String>()
    var pageToken: String? = null

    return try {
      repeat(MAX_PAGES) {
        val url = buildString {
          append(MODELS_ENDPOINT)
          append("?pageSize=1000")
          val token = pageToken
          if (!token.isNullOrBlank()) {
            append("&pageToken=")
            append(URLEncoder.encode(token, "UTF-8"))
          }
        }
        val page = requestPage(url, key)
        when (page) {
          is PageResult.Failure -> return Result.Failure(page.message)
          is PageResult.Success -> {
            collected.addAll(page.models)
            pageToken = page.nextPageToken
            if (pageToken.isNullOrBlank()) return finish(collected)
          }
        }
      }
      finish(collected)
    } catch (_: IOException) {
      Result.Failure(
        "Tidak bisa menghubungi API Gemini. Periksa internet tablet, lalu coba lagi."
      )
    } catch (_: Exception) {
      Result.Failure("Daftar model tidak bisa dibaca. Coba lagi beberapa saat lagi.")
    }
  }

  private fun finish(models: List<String>): Result {
    val usable = models.distinct().sorted()
    return if (usable.isEmpty()) {
      Result.Failure(
        "API menerima key-nya, tetapi tidak ada model teks yang tersedia untuk key ini."
      )
    } else {
      Result.Success(usable)
    }
  }

  private sealed class PageResult {
    data class Success(val models: List<String>, val nextPageToken: String?) : PageResult()

    data class Failure(val message: String) : PageResult()
  }

  private fun requestPage(url: String, apiKey: String): PageResult {
    var connection: HttpURLConnection? = null
    try {
      connection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = TIMEOUT_MILLIS
        readTimeout = TIMEOUT_MILLIS
        setRequestProperty("Accept", "application/json")
        setRequestProperty("x-goog-api-key", apiKey)
      }
      val code = connection.responseCode
      if (code !in 200..299) {
        // Badan balasan sengaja tidak ditampilkan: pesan sederhana lebih
        // berguna, dan tidak ada risiko key ikut terbawa ke layar atau log.
        return PageResult.Failure(messageForHttpCode(code))
      }
      val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
      val root = JSONObject(body)
      val array = root.optJSONArray("models")
      val models = mutableListOf<String>()
      if (array != null) {
        for (i in 0 until array.length()) {
          val item = array.optJSONObject(i) ?: continue
          val name = item.optString("name").removePrefix("models/").trim()
          if (name.isEmpty()) continue
          if (!supportsGenerateContent(item)) continue
          models.add(name)
        }
      }
      val next = root.optString("nextPageToken").takeIf { it.isNotBlank() }
      return PageResult.Success(models, next)
    } finally {
      connection?.disconnect()
    }
  }

  private fun supportsGenerateContent(model: JSONObject): Boolean {
    val methods = model.optJSONArray("supportedGenerationMethods") ?: return true
    if (methods.length() == 0) return true
    for (i in 0 until methods.length()) {
      if (methods.optString(i) == "generateContent") return true
    }
    return false
  }

  internal fun messageForHttpCode(code: Int): String =
    when (code) {
      400 -> "API menolak permintaannya (400). Biasanya format API key salah atau key terpotong saat disalin."
      401, 403 -> "API key ditolak ($code). Periksa key di Google AI Studio, lalu salin ulang seluruhnya."
      404 -> "Daftar model tidak ditemukan (404). Mungkin API Gemini belum aktif untuk key ini."
      429 -> "Kuota API sedang habis atau terlalu sering diminta (429). Tunggu beberapa menit, lalu coba lagi."
      in 500..599 -> "Server Gemini sedang bermasalah ($code). Ini bukan salah tabletmu; coba lagi nanti."
      else -> "API Gemini membalas kode $code. Coba lagi, dan periksa key kalau tetap gagal."
    }
}
