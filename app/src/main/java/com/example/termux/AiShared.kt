package com.example.termux

import android.util.Base64
import org.json.JSONObject

/**
 * Penyedia AI bersama seperti yang diselesaikan ter_ai.py di Termux.
 *
 * Datangnya dari kabar TT_AI_CONFIG yang dikirim tt_status.py sesudah
 * membaca sakelar TerIntegrasi, bukan dari salinan nama model di Kotlin dan
 * bukan dari pilihan lokal. Null berarti belum pernah terbaca, dan layar
 * bilang begitu, bukan menebak bawaannya. Tidak ada key di sini; yang ikut
 * cuma ada atau tidaknya.
 */
data class AiShared(
  val provider: String,
  val providerName: String,
  val model: String,
  val fallbackModel: String,
  val source: String, // "konfigurasi" atau "bawaan"
  val configExists: Boolean,
  val moduleVersion: String,
  val geminiModel: String,
  val openrouterModel: String,
  val keyPresent: Boolean?,
  val receivedAtMillis: Long = 0,
)

object AiSharedParser {
  const val ACTION_SUFFIX = ".TT_AI_CONFIG"

  fun actionFor(packageName: String): String = packageName + ACTION_SUFFIX

  fun parseBase64Payload(payloadB64: String?, receivedAt: Long = 0): Pair<AiShared, String>? {
    if (payloadB64.isNullOrBlank()) return null
    val json =
      try {
        String(Base64.decode(payloadB64.trim(), Base64.DEFAULT), Charsets.UTF_8)
      } catch (_: Exception) {
        return null
      }
    return parseJson(json, receivedAt)?.let { it to json }
  }

  fun parseJson(json: String, receivedAt: Long = 0): AiShared? {
    val root = try { JSONObject(json) } catch (_: Exception) { return null }
    if (root.optInt("version", -1) != 1) return null
    val ai = root.optJSONObject("ai") ?: return null
    val provider = ai.optString("provider").trim()
    val model = ai.optString("model").trim()
    if (provider.isBlank() || model.isBlank()) return null
    val models = ai.optJSONObject("models")
    val keys = root.optJSONObject("key_present")
    return AiShared(
      provider = provider,
      providerName = ai.optString("provider_name").trim().ifBlank { provider },
      model = model,
      fallbackModel = ai.optString("fallback_model").trim(),
      source = ai.optString("source").trim(),
      configExists = ai.optBoolean("config_exists", false),
      moduleVersion = ai.optString("module_version").trim(),
      geminiModel = models?.optString("gemini")?.trim().orEmpty(),
      openrouterModel = models?.optString("openrouter")?.trim().orEmpty(),
      keyPresent = keys?.takeIf { it.has(provider) }?.optBoolean(provider),
      receivedAtMillis = receivedAt,
    )
  }
}
