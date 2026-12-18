package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.JobRecord
import com.example.model.UserSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.termuxTubeDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "termuxtube_prefs")

class SettingsRepository(private val context: Context) {

  private object Keys {
    val GEMINI_KEY_ENC = stringPreferencesKey("gemini_api_key_enc")
    val OPENAI_KEY_ENC = stringPreferencesKey("openai_api_key_enc")
    val GROQ_KEY_ENC = stringPreferencesKey("groq_api_key_enc")
    val BATCH_SIZE = intPreferencesKey("batch_size")
    val SUBTITLE_FONT = stringPreferencesKey("subtitle_font")
    val RUN_IN_BACKGROUND = booleanPreferencesKey("run_in_background")
    val JOB_HISTORY_JSON = stringPreferencesKey("job_history_json")
  }

  val settingsFlow: Flow<UserSettings> =
    context.termuxTubeDataStore.data.map { prefs ->
      UserSettings(
        geminiApiKey = CryptoHelper.decrypt(prefs[Keys.GEMINI_KEY_ENC].orEmpty()),
        openaiApiKey = CryptoHelper.decrypt(prefs[Keys.OPENAI_KEY_ENC].orEmpty()),
        groqApiKey = CryptoHelper.decrypt(prefs[Keys.GROQ_KEY_ENC].orEmpty()),
        batchSize = prefs[Keys.BATCH_SIZE] ?: 80,
        subtitleFont = prefs[Keys.SUBTITLE_FONT]?.takeIf { it.isNotBlank() } ?: "Montserrat Medium",
        runInBackground = prefs[Keys.RUN_IN_BACKGROUND] ?: false,
      )
    }

  val jobHistoryFlow: Flow<List<JobRecord>> =
    context.termuxTubeDataStore.data.map { prefs ->
      parseHistory(prefs[Keys.JOB_HISTORY_JSON].orEmpty())
    }

  suspend fun saveSettings(settings: UserSettings) {
    val safeBatch = settings.batchSize.coerceIn(10, 200)
    val safeFont = settings.subtitleFont.trim().ifEmpty { "Montserrat Medium" }
    context.termuxTubeDataStore.edit { prefs ->
      prefs[Keys.GEMINI_KEY_ENC] = CryptoHelper.encrypt(settings.geminiApiKey.trim())
      prefs[Keys.OPENAI_KEY_ENC] = CryptoHelper.encrypt(settings.openaiApiKey.trim())
      prefs[Keys.GROQ_KEY_ENC] = CryptoHelper.encrypt(settings.groqApiKey.trim())
      prefs[Keys.BATCH_SIZE] = safeBatch
      prefs[Keys.SUBTITLE_FONT] = safeFont
      prefs[Keys.RUN_IN_BACKGROUND] = settings.runInBackground
    }
  }

  suspend fun setRunInBackground(enabled: Boolean) {
    context.termuxTubeDataStore.edit { prefs -> prefs[Keys.RUN_IN_BACKGROUND] = enabled }
  }

  suspend fun addJobRecord(record: JobRecord) {
    context.termuxTubeDataStore.edit { prefs ->
      val current = parseHistory(prefs[Keys.JOB_HISTORY_JSON].orEmpty()).toMutableList()
      current.add(0, record)
      val trimmed = current.take(20)
      prefs[Keys.JOB_HISTORY_JSON] = encodeHistory(trimmed)
    }
  }

  suspend fun clearHistory() {
    context.termuxTubeDataStore.edit { prefs -> prefs[Keys.JOB_HISTORY_JSON] = "[]" }
  }

  private fun parseHistory(raw: String): List<JobRecord> {
    if (raw.isBlank()) return emptyList()
    return try {
      val array = JSONArray(raw)
      buildList {
        for (i in 0 until array.length()) {
          val obj = array.getJSONObject(i)
          add(
            JobRecord(
              id = obj.optString("id"),
              timestampMillis = obj.optLong("timestampMillis"),
              title = obj.optString("title"),
              url = obj.optString("url"),
              modeCode = obj.optInt("modeCode", 1),
              providerId = obj.optString("providerId", "gemini"),
              model = obj.optString("model", "gemini-2.5-flash"),
              subLang = obj.optString("subLang", "en"),
              subtitleStyleId = obj.optString("subtitleStyleId", "cinematic"),
              commandPreview = obj.optString("commandPreview"),
              success = obj.optBoolean("success", false),
              message = obj.optString("message"),
            )
          )
        }
      }
    } catch (_: Exception) {
      emptyList()
    }
  }

  private fun encodeHistory(list: List<JobRecord>): String {
    val array = JSONArray()
    list.forEach { item ->
      array.put(
        JSONObject().apply {
          put("id", item.id)
          put("timestampMillis", item.timestampMillis)
          put("title", item.title)
          put("url", item.url)
          put("modeCode", item.modeCode)
          put("providerId", item.providerId)
          put("model", item.model)
          put("subLang", item.subLang)
          put("subtitleStyleId", item.subtitleStyleId)
          put("commandPreview", item.commandPreview)
          put("success", item.success)
          put("message", item.message)
        }
      )
    }
    return array.toString()
  }
}
