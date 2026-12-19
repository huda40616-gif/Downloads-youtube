package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.DEFAULT_SUBTITLE_FONT
import com.example.model.DEFAULT_TRANSCRIPT_LANG
import com.example.model.JobRecord
import com.example.model.JobStatus
import com.example.model.OutputMode
import com.example.model.UserSettings
import com.example.termux.AiShared
import com.example.termux.AiSharedParser
import com.example.termux.JobProgressEvent
import com.example.termux.JobProgressParser
import com.example.termux.VideoMetadata
import com.example.termux.VideoMetadataParser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.termuxTubeDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "termuxtube_prefs")

/**
 * Metadata terakhir yang dikabarkan Termux, disimpan supaya aplikasi yang
 * ditutup tidak menghapus teks yang baru saja dibuat.
 *
 * Hasil baik dan kegagalan disimpan terpisah dengan sengaja. Buat ulang yang
 * gagal tidak boleh menghapus judul lama yang masih bagus, dan kegagalan yang
 * belum dibereskan tetap terlihat sesudah aplikasi dibuka lagi, lengkap
 * dengan tombol untuk mencobanya lagi.
 */
data class StoredMetadata(
  val result: VideoMetadata? = null,
  val failure: VideoMetadata? = null,
  val selectedTitleIndex: Int = 0,
) {
  val hasAnything: Boolean
    get() = result != null || failure != null
}

class SettingsRepository(private val context: Context) {

  private object Keys {
    val GEMINI_KEY_ENC = stringPreferencesKey("gemini_api_key_enc")
    // Key OpenAI/Groq lama tetap di DataStore dan tidak dihapus; keduanya
    // cuma keluar dari jalur aktif.
    val OPENROUTER_KEY_ENC = stringPreferencesKey("openrouter_api_key_enc")
    val BATCH_SIZE = intPreferencesKey("batch_size")
    val SUBTITLE_FONT = stringPreferencesKey("subtitle_font")
    val RUN_IN_BACKGROUND = booleanPreferencesKey("run_in_background")
    val AI_SHARED_JSON = stringPreferencesKey("ai_shared_json")
    val AI_SHARED_AT = stringPreferencesKey("ai_shared_at")
    val JOB_HISTORY_JSON = stringPreferencesKey("job_history_json")
    val WANT_METADATA = booleanPreferencesKey("want_metadata")
    val LAST_METADATA_JSON = stringPreferencesKey("last_metadata_json")
    val LAST_METADATA_FAILURE_JSON = stringPreferencesKey("last_metadata_failure_json")
    val SELECTED_TITLE_INDEX = intPreferencesKey("selected_title_index")
    val LAST_PROGRESS_JSON = stringPreferencesKey("last_progress_json")
  }

  val settingsFlow: Flow<UserSettings> =
    context.termuxTubeDataStore.data.map { prefs ->
      UserSettings(
        geminiApiKey = CryptoHelper.decrypt(prefs[Keys.GEMINI_KEY_ENC].orEmpty()),
        openrouterApiKey = CryptoHelper.decrypt(prefs[Keys.OPENROUTER_KEY_ENC].orEmpty()),
        batchSize = prefs[Keys.BATCH_SIZE] ?: 60,
        subtitleFont = migrateFont(prefs[Keys.SUBTITLE_FONT]),
        runInBackground = prefs[Keys.RUN_IN_BACKGROUND] ?: false,
        // Belum pernah dipilih berarti menyala; sesudah itu pilihan tersimpan
        // yang menang, termasuk kalau pengguna mematikannya.
        wantMetadata = prefs[Keys.WANT_METADATA] ?: true,
      )
    }

  val metadataFlow: Flow<StoredMetadata> =
    context.termuxTubeDataStore.data.map { prefs ->
      // Dibaca lewat parser yang sama dengan broadcastnya, jadi simpanan yang
      // rusak atau dari versi kontrak lain diabaikan, bukan ditampilkan.
      val result =
        prefs[Keys.LAST_METADATA_JSON]?.takeIf { it.isNotBlank() }
          ?.let { VideoMetadataParser.parseJson(it) }?.takeIf { it.isOk }
      StoredMetadata(
        result = result,
        failure =
          prefs[Keys.LAST_METADATA_FAILURE_JSON]?.takeIf { it.isNotBlank() }
            ?.let { VideoMetadataParser.parseJson(it) }?.takeIf { !it.isOk },
        selectedTitleIndex =
          (prefs[Keys.SELECTED_TITLE_INDEX] ?: 0)
            .coerceIn(0, ((result?.titles?.size ?: 1) - 1).coerceAtLeast(0)),
      )
    }

  val jobHistoryFlow: Flow<List<JobRecord>> =
    context.termuxTubeDataStore.data.map { prefs ->
      parseHistory(prefs[Keys.JOB_HISTORY_JSON].orEmpty())
    }

  /**
   * Keadaan sakelar AI bersama dari bacaan Termux terakhir. Ini tampilan,
   * bukan sumber kebenaran: pekerjaan selalu membaca sakelarnya sendiri di
   * tablet, jadi bacaan lama di sini tidak bisa mengalahkan sakelar baru.
   */
  val aiSharedFlow: Flow<AiShared?> =
    context.termuxTubeDataStore.data.map { prefs ->
      prefs[Keys.AI_SHARED_JSON]?.takeIf { it.isNotBlank() }
        ?.let { AiSharedParser.parseJson(it, prefs[Keys.AI_SHARED_AT]?.toLongOrNull() ?: 0) }
    }

  suspend fun saveAiShared(json: String, receivedAt: Long) {
    context.termuxTubeDataStore.edit { prefs ->
      prefs[Keys.AI_SHARED_JSON] = json
      prefs[Keys.AI_SHARED_AT] = receivedAt.toString()
    }
  }

  /**
   * Simpan pengaturan. Hasilnya null kalau berhasil, atau pesan kesalahan
   * kalau enkripsi Keystore gagal. Saat gagal tidak ada yang ditulis sama
   * sekali, jadi pengaturan lama tetap utuh dan aplikasi bisa jujur bilang
   * penyimpanan gagal.
   */
  suspend fun saveSettings(settings: UserSettings): String? {
    val geminiEnc = CryptoHelper.encrypt(settings.geminiApiKey.trim())
    val openrouterEnc = CryptoHelper.encrypt(settings.openrouterApiKey.trim())
    if (geminiEnc == null || openrouterEnc == null) {
      return "Penyimpanan gagal: Android Keystore menolak mengenkripsi API key. " +
        "Tidak ada yang diubah, jadi key lama masih utuh. Coba lagi, dan kalau tetap gagal, " +
        "hapus data aplikasi lalu isi ulang key-nya."
    }

    val safeBatch = settings.batchSize.coerceIn(10, 200)
    val safeFont = settings.subtitleFont.trim().ifEmpty { DEFAULT_SUBTITLE_FONT }
    context.termuxTubeDataStore.edit { prefs ->
      prefs[Keys.GEMINI_KEY_ENC] = geminiEnc
      prefs[Keys.OPENROUTER_KEY_ENC] = openrouterEnc
      prefs[Keys.BATCH_SIZE] = safeBatch
      prefs[Keys.SUBTITLE_FONT] = safeFont
      prefs[Keys.RUN_IN_BACKGROUND] = settings.runInBackground
      prefs[Keys.WANT_METADATA] = settings.wantMetadata
    }
    return null
  }

  suspend fun setRunInBackground(enabled: Boolean) {
    context.termuxTubeDataStore.edit { prefs -> prefs[Keys.RUN_IN_BACKGROUND] = enabled }
  }


  suspend fun setWantMetadata(enabled: Boolean) {
    context.termuxTubeDataStore.edit { prefs -> prefs[Keys.WANT_METADATA] = enabled }
  }

  /** Metadata baru yang berhasil juga membereskan kegagalan sebelumnya. */
  suspend fun saveMetadataResult(metadata: VideoMetadata) {
    if (!metadata.isOk) return
    context.termuxTubeDataStore.edit { prefs ->
      prefs[Keys.LAST_METADATA_JSON] = VideoMetadataParser.encode(metadata)
      prefs.remove(Keys.LAST_METADATA_FAILURE_JSON)
      prefs[Keys.SELECTED_TITLE_INDEX] = 0
    }
  }

  /** Kegagalan disimpan di tempatnya sendiri; hasil lama tidak disentuh. */
  suspend fun saveMetadataFailure(metadata: VideoMetadata) {
    if (metadata.isOk) return
    context.termuxTubeDataStore.edit { prefs ->
      prefs[Keys.LAST_METADATA_FAILURE_JSON] = VideoMetadataParser.encode(metadata)
    }
  }

  suspend fun clearMetadataFailure() {
    context.termuxTubeDataStore.edit { prefs -> prefs.remove(Keys.LAST_METADATA_FAILURE_JSON) }
  }

  suspend fun setSelectedTitleIndex(index: Int) {
    context.termuxTubeDataStore.edit { prefs ->
      prefs[Keys.SELECTED_TITLE_INDEX] = index.coerceAtLeast(0)
    }
  }

  suspend fun addJobRecord(record: JobRecord) {
    context.termuxTubeDataStore.edit { prefs ->
      val current = parseHistory(prefs[Keys.JOB_HISTORY_JSON].orEmpty()).toMutableList()
      current.removeAll { it.id == record.id }
      current.add(0, record)
      prefs[Keys.JOB_HISTORY_JSON] = encodeHistory(current.take(20))
    }
  }

  /**
   * Perbarui status satu job dari kabar nyata Termux (broadcast progress atau
   * pending intent hasil RUN_COMMAND).
   *
   * Aturannya sengaja ketat supaya dua sumber kabar tidak saling menimpa
   * dengan kesimpulan yang lebih lemah:
   * - job yang sudah gagal tidak pernah berubah lagi;
   * - job yang sudah selesai hanya boleh berubah jadi gagal (kode keluar
   *   proses lebih kuat daripada satu broadcast terakhir);
   * - kabar "berjalan" tidak pernah menimpa status akhir.
   */
  suspend fun updateJobStatus(jobId: String, status: String, message: String?) {
    if (jobId.isBlank()) return
    context.termuxTubeDataStore.edit { prefs ->
      val current = parseHistory(prefs[Keys.JOB_HISTORY_JSON].orEmpty())
      var changed = false
      val updated =
        current.map { record ->
          if (record.id != jobId) {
            record
          } else {
            val next = resolveStatus(record.status, status)
            if (next == null) {
              record
            } else {
              changed = true
              record.copy(
                status = next,
                message = message?.takeIf { it.isNotBlank() } ?: record.message,
              )
            }
          }
        }
      if (changed) {
        prefs[Keys.JOB_HISTORY_JSON] = encodeHistory(updated)
      }
    }
  }

  /**
   * Simpan path hasil satu job dari kabar selesai skrip.
   *
   * Terpisah dari [updateJobStatus] dengan sengaja: status selesai bisa lebih
   * dulu datang dari pending intent, dan aturan status akan mengabaikan kabar
   * selesai kedua. Path-nya tidak boleh ikut terbuang gara-gara itu.
   */
  suspend fun saveJobResult(
    jobId: String,
    videoPath: String,
    subtitlePath: String,
    title: String?,
  ) {
    if (jobId.isBlank()) return
    context.termuxTubeDataStore.edit { prefs ->
      val current = parseHistory(prefs[Keys.JOB_HISTORY_JSON].orEmpty())
      if (current.none { it.id == jobId }) return@edit
      prefs[Keys.JOB_HISTORY_JSON] =
        encodeHistory(
          current.map { record ->
            if (record.id != jobId) record
            else
              record.copy(
                resultVideoPath = videoPath,
                resultSubtitlePath = subtitlePath,
                resultTitle = title,
              )
          }
        )
    }
  }

  /**
   * Kabar progress terakhir, disimpan penerima manifest. Inilah yang membuat
   * kabar yang datang saat proses aplikasi mati tetap tampil saat dibuka
   * lagi, lengkap dengan path hasilnya.
   */
  val lastProgressFlow: Flow<Pair<JobProgressEvent, Long>?> =
    context.termuxTubeDataStore.data.map { prefs ->
      prefs[Keys.LAST_PROGRESS_JSON]?.takeIf { it.isNotBlank() }
        ?.let { JobProgressParser.decodeStored(it) }
    }

  suspend fun saveLastProgress(event: JobProgressEvent, receivedAtMillis: Long) {
    context.termuxTubeDataStore.edit { prefs ->
      prefs[Keys.LAST_PROGRESS_JSON] = JobProgressParser.encode(event, receivedAtMillis)
    }
  }

  suspend fun clearLastProgress() {
    context.termuxTubeDataStore.edit { it.remove(Keys.LAST_PROGRESS_JSON) }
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
              // Riwayat adalah catatan, bukan perintah: penyedia dan model
              // lama tampil apa adanya, dan jalankan ulang membaca sakelar
              // bersama, jadi model pensiun tidak bisa hidup lagi dari sini.
              providerId = obj.optString("providerId"),
              model = obj.optString("model"),
              subLang = migrateSubLang(obj.optString("subLang")),
              subtitleStyleId = obj.optString("subtitleStyleId", "cinematic"),
              commandPreview = obj.optString("commandPreview"),
              status = parseStatus(obj),
              message = obj.optString("message"),
              outputModeId =
                obj.optString("outputModeId").takeIf { id ->
                  OutputMode.entries.any { it.id == id }
                } ?: OutputMode.SOFTSUB.id,
              maxHeight = obj.optInt("maxHeight", 720).let { if (it == 1080) 1080 else 720 },
              resultVideoPath = obj.optString("resultVideoPath").takeIf { it.isNotBlank() },
              resultSubtitlePath = obj.optString("resultSubtitlePath").takeIf { it.isNotBlank() },
              resultTitle = obj.optString("resultTitle").takeIf { it.isNotBlank() },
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
          put("status", item.status)
          put("message", item.message)
          put("outputModeId", item.outputModeId)
          put("maxHeight", item.maxHeight)
          item.resultVideoPath?.let { put("resultVideoPath", it) }
          item.resultSubtitlePath?.let { put("resultSubtitlePath", it) }
          item.resultTitle?.let { put("resultTitle", it) }
        }
      )
    }
    return array.toString()
  }

  companion object {
    /**
     * Status dari riwayat. Catatan lama hanya punya boolean "success", dan di
     * versi lama true cuma berarti intent terkirim ke Termux, bukan job
     * selesai. Karena itu true dipetakan ke "terkirim", bukan "selesai".
     */
    internal fun parseStatus(obj: JSONObject): String {
      val stored = obj.optString("status")
      if (stored in listOf(JobStatus.SENT, JobStatus.RUNNING, JobStatus.DONE, JobStatus.FAILED)) {
        return stored
      }
      return if (obj.optBoolean("success", false)) JobStatus.SENT else JobStatus.FAILED
    }

    /** Status baru yang boleh diterapkan, atau null kalau kabar ini harus diabaikan. */
    internal fun resolveStatus(current: String, incoming: String): String? =
      when {
        current == JobStatus.FAILED -> null
        current == JobStatus.DONE -> if (incoming == JobStatus.FAILED) JobStatus.FAILED else null
        incoming == JobStatus.DONE -> JobStatus.DONE
        incoming == JobStatus.FAILED -> JobStatus.FAILED
        incoming == JobStatus.RUNNING && current != JobStatus.RUNNING -> JobStatus.RUNNING
        else -> null
      }

    /** Daftar lima bahasa versi lama diganti bawaan Arab yang ramping. */
    internal fun migrateSubLang(stored: String?): String {
      val cleaned = stored?.trim().orEmpty()
      return when {
        cleaned.isEmpty() -> DEFAULT_TRANSCRIPT_LANG
        cleaned.equals(LEGACY_DEFAULT_SUB_LANG, ignoreCase = true) -> DEFAULT_TRANSCRIPT_LANG
        else -> cleaned
      }
    }

    private const val LEGACY_DEFAULT_SUB_LANG = "ar,ar-orig,ar-EG,ar-SA,en"

    private fun migrateFont(stored: String?): String {
      val cleaned = stored?.trim().orEmpty()
      // Berkas yang benar-benar disebarkan bernama Montserrat; nama lama
      // "Montserrat Medium" membuat libass mencari keluarga yang tidak ada.
      return if (cleaned.isEmpty() || cleaned.equals("Montserrat Medium", ignoreCase = true)) {
        DEFAULT_SUBTITLE_FONT
      } else {
        cleaned
      }
    }
  }
}
