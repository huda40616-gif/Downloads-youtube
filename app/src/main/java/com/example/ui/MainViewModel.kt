package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.GeminiModelCheckState
import com.example.data.GeminiModelsApi
import com.example.data.SettingsRepository
import com.example.data.StoredMetadata
import com.example.model.AutomationMode
import com.example.model.AutomationRequest
import com.example.model.DEFAULT_TRANSCRIPT_LANG
import com.example.model.JobRecord
import com.example.model.JobStatus
import com.example.model.ModelNames
import com.example.model.OutputMode
import com.example.model.SubtitleStyle
import com.example.model.TermuxLaunchResult
import com.example.model.TermuxStatus
import com.example.model.UserSettings
import com.example.termux.AiShared
import com.example.termux.JobEvents
import com.example.termux.JobProgressEvent
import com.example.termux.ProgressApplier
import com.example.termux.TermuxCommandResult
import com.example.termux.TerClipperLink
import com.example.termux.TerClipperResult
import com.example.termux.TermuxRunner
import com.example.termux.VideoMetadata
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Job yang sedang dipantau kartu proses.
 *
 * [lastEvent] null berarti belum ada kabar apa pun dari Termux, dan UI harus
 * mengaku menunggu alih-alih mengarang persen. [startedAtMillis] null berarti
 * job ini ditemukan kembali dari broadcast setelah aplikasi dibuka lagi,
 * jadi aplikasi memang tidak tahu kapan job itu mulai.
 */
data class ActiveJobState(
  val jobId: String,
  val title: String,
  val modeCode: Int?,
  val startedAtMillis: Long?,
  val lastEvent: JobProgressEvent? = null,
  val lastEventAtMillis: Long? = null,
  val terminalStatus: String? = null,
  val terminalMessage: String? = null,
  val finishedAtMillis: Long? = null,
  val exitCode: Int? = null,
  val notice: String? = null,
  /**
   * Pekerjaan metadata yang berdiri sendiri, bukan job film. Bedanya penting:
   * kegagalan metadata boleh menutup kartu ini, tetapi tidak pernah boleh
   * menandai job utama gagal atau menyentuh riwayatnya.
   */
  val isMetadataJob: Boolean = false,
  /** Hasil yang siap diserahkan ke TerClipper, dari kabar selesai skrip. */
  val clipResult: TerClipperResult? = null,
  /** Film di riwayat yang dilayani kartu ini; beda dari [jobId] untuk pekerjaan pilihan. */
  val sourceJobId: String = jobId,
  /** Pindah SD atau minta ulang path: gagalnya tidak menjatuhkan filmnya. */
  val isOptionalJob: Boolean = false,
) {
  val isTerminal: Boolean
    get() = terminalStatus != null
}

data class HomeUiState(
  val url: String = "",
  val urlError: String? = null,
  val receivedFromShare: Boolean = false,
  val selectedMode: AutomationMode = AutomationMode.ARAB_FILM,
  val subLang: String = DEFAULT_TRANSCRIPT_LANG,
  val selectedSubtitleStyle: SubtitleStyle = SubtitleStyle.CINEMATIC,
  val selectedOutputMode: OutputMode = OutputMode.SOFTSUB,
  val selectedMaxHeight: Int = 720,
  val showSafeAreaGuides: Boolean = true,
  val lastResult: TermuxLaunchResult? = null,
  val termuxStatus: TermuxStatus = TermuxStatus(),
  val activeJob: ActiveJobState? = null,
)

/** Susun permintaan job dari pilihan di layar dan pengaturan tersimpan. */
fun HomeUiState.toRequest(jobId: String, settings: UserSettings): AutomationRequest =
  AutomationRequest(
    jobId = jobId,
    url = url,
    mode = selectedMode,
    subLang = subLang.ifBlank { DEFAULT_TRANSCRIPT_LANG },
    subtitleStyle = selectedSubtitleStyle,
    outputMode = selectedOutputMode,
    maxHeight = selectedMaxHeight,
    wantMetadata = settings.wantMetadata && selectedMode.producesIndonesianSubtitles,
  )

/** Nama tahap metadata di kabar progress skrip. */
internal const val METADATA_STAGE = "metadata"

class MainViewModel(application: Application) : AndroidViewModel(application) {
  private val repository = SettingsRepository(application.applicationContext)

  val settings: StateFlow<UserSettings> =
    repository.settingsFlow.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = UserSettings(),
    )

  val jobHistory: StateFlow<List<JobRecord>> =
    repository.jobHistoryFlow.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = emptyList(),
    )

  val aiShared: StateFlow<AiShared?> =
    repository.aiSharedFlow.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = null,
    )

  val metadata: StateFlow<StoredMetadata> =
    repository.metadataFlow.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = StoredMetadata(),
    )

  private val _homeState = MutableStateFlow(HomeUiState())
  val homeState: StateFlow<HomeUiState> = _homeState.asStateFlow()

  private val _modelCheckState = MutableStateFlow(GeminiModelCheckState())
  val modelCheckState: StateFlow<GeminiModelCheckState> = _modelCheckState.asStateFlow()

  private val _snackbarMessage = MutableSharedFlow<String>(extraBufferCapacity = 4)
  val snackbarMessage = _snackbarMessage.asSharedFlow()

  init {
    refreshTermuxStatus()

    viewModelScope.launch { JobEvents.commandResults.collect { onCommandResult(it) } }
    viewModelScope.launch { JobEvents.progress.collect { (e, at) -> onProgressEvent(e, at) } }
    viewModelScope.launch { JobEvents.metadata.collect { onMetadataEvent(it) } }
    // Kabar yang datang saat proses mati sudah disimpan penerima manifest.
    // Tampilkan lagi di sini, dengan waktu kabar itu benar-benar diterima.
    viewModelScope.launch {
      val stored = repository.lastProgressFlow.first() ?: return@launch
      if (_homeState.value.activeJob == null) onProgressEvent(stored.first, stored.second, restored = true)
    }
  }

  fun refreshTermuxStatus() {
    val status = TermuxRunner.checkTermuxStatus(getApplication())
    _homeState.update { it.copy(termuxStatus = status) }
  }

  fun onUrlChange(value: String) {
    _homeState.update {
      it.copy(
        url = value,
        urlError = null,
        receivedFromShare = if (value.isBlank()) false else it.receivedFromShare,
      )
    }
  }

  fun onPasteUrl(rawClipboard: String) {
    _homeState.update {
      it.copy(url = TermuxRunner.extractYouTubeUrl(rawClipboard), urlError = null, receivedFromShare = false)
    }
  }

  fun onSharedTextReceived(rawSharedText: String) {
    val extracted = TermuxRunner.extractYouTubeUrl(rawSharedText)
    if (extracted.isNotBlank()) {
      _homeState.update { it.copy(url = extracted, urlError = null, receivedFromShare = true) }
      _snackbarMessage.tryEmit("URL YouTube diterima dari menu Bagikan.")
    }
  }

  fun clearUrl() {
    _homeState.update { it.copy(url = "", urlError = null, receivedFromShare = false) }
  }

  fun selectMode(mode: AutomationMode) {
    // Mode tidak lagi menentukan penyedia: sakelar TerIntegrasi yang
    // menentukan untuk semua mode AI.
    _homeState.update { it.copy(selectedMode = mode) }
  }

  fun readAiSwitch() {
    refreshTermuxStatus()
    val result = TermuxRunner.readAiSwitch(getApplication())
    _homeState.update { it.copy(lastResult = result) }
    emitResultSnackbar(result)
  }

  fun openTerIntegrasi() {
    if (!TermuxRunner.openTerIntegrasi(getApplication())) {
      _snackbarMessage.tryEmit(
        "TerIntegrasi belum terlihat terpasang. Sakelar penyedia AI ada di aplikasi itu.")
    }
  }

  /** Model Gemini pilihan ulil ditulis ke konfigurasi bersama di Termux. */
  fun saveGeminiModel(model: String) {
    val name = ModelNames.clean(model)
    if (name.isBlank()) {
      _snackbarMessage.tryEmit("Nama model itu tidak masuk akal, jadi sakelar bersama tidak diubah.")
      return
    }
    if (ModelNames.isRetiredModel(name)) {
      _snackbarMessage.tryEmit(
        "Model itu generasi lama dan sudah pensiun, jadi API akan membalas 404. " +
          "Sakelar bersama tidak diubah; pilih dari daftar Cek model aktif.")
      return
    }
    refreshTermuxStatus()
    val result = TermuxRunner.setGeminiModel(getApplication(), name)
    _homeState.update { it.copy(lastResult = result) }
    emitResultSnackbar(result)
  }

  fun selectSubLang(lang: String) {
    _homeState.update { it.copy(subLang = lang.trim()) }
  }

  fun selectSubtitleStyle(style: SubtitleStyle) {
    _homeState.update { it.copy(selectedSubtitleStyle = style) }
  }

  fun selectOutputMode(outputMode: OutputMode) {
    _homeState.update { it.copy(selectedOutputMode = outputMode) }
  }

  fun selectMaxHeight(maxHeight: Int) {
    _homeState.update { it.copy(selectedMaxHeight = if (maxHeight == 1080) 1080 else 720) }
  }

  fun toggleSafeAreaGuides() {
    _homeState.update { it.copy(showSafeAreaGuides = !it.showSafeAreaGuides) }
  }

  fun toggleRunInBackground(enabled: Boolean) {
    viewModelScope.launch { repository.setRunInBackground(enabled) }
  }


  /** Manual atas tekanan pengguna; tidak ada jalur otomatis ke SD. */
  fun moveResultToSd(jobId: String, result: com.example.termux.TerClipperResult) {
    val folder = result.folderPath ?: return
    val active = _homeState.value.activeJob
    if (active != null && !active.isTerminal) {
      _snackbarMessage.tryEmit("Tunggu job yang sedang berjalan selesai dulu.")
      return
    }
    // ID sendiri, filmnya jadi induknya. Inilah perbaikan intinya: SD yang
    // tidak terpasang tidak bisa lagi menandai film selesai sebagai gagal.
    val moveId = UUID.randomUUID().toString()
    val launch = TermuxRunner.runMoveToSd(getApplication(), folder, moveId, jobId, result.title,
                                          settings.value.runInBackground)
    if (launch is TermuxLaunchResult.Success) {
      _homeState.update { it.copy(lastResult = launch, activeJob = ActiveJobState(
        jobId = moveId, title = "Pindahkan ke kartu SD", modeCode = null,
        startedAtMillis = System.currentTimeMillis(), clipResult = result,
        sourceJobId = jobId, isOptionalJob = true)) }
    } else {
      _homeState.update { it.copy(lastResult = launch) }
    }
  }

  /** Minta ulang path hasil satu film selesai dari done.json di Termux. */
  fun resendResult(record: JobRecord) {
    val active = _homeState.value.activeJob
    if (active != null && !active.isTerminal) {
      _snackbarMessage.tryEmit("Tunggu job yang sedang berjalan selesai dulu.")
      return
    }
    val jobId = UUID.randomUUID().toString()
    val launch = TermuxRunner.runResendResult(getApplication(), record.url, jobId, record.id,
                                              settings.value.runInBackground)
    _homeState.update { it.copy(lastResult = launch, activeJob =
      if (launch is TermuxLaunchResult.Success) ActiveJobState(
        jobId = jobId, title = "Mencari path hasil", modeCode = null,
        startedAtMillis = System.currentTimeMillis(), sourceJobId = record.id,
        isOptionalJob = true) else it.activeJob) }
    emitResultSnackbar(launch)
  }

  fun toggleWantMetadata(enabled: Boolean) {
    viewModelScope.launch { repository.setWantMetadata(enabled) }
  }

  fun selectMetadataTitle(index: Int) {
    viewModelScope.launch { repository.setSelectedTitleIndex(index) }
  }

  fun dismissMetadataFailure() {
    viewModelScope.launch { repository.clearMetadataFailure() }
  }

  /** Buat ulang teksnya dari subtitle yang sudah ada: satu panggilan AI. */
  fun regenerateMetadata(url: String) = startMetadataCommand(url, resendOnly = false)

  /** Ambil lagi metadata tersimpan dari Termux, tanpa memanggil API. */
  fun resendMetadata(url: String) = startMetadataCommand(url, resendOnly = true)

  private fun startMetadataCommand(rawUrl: String, resendOnly: Boolean) {
    refreshTermuxStatus()
    val url = TermuxRunner.extractYouTubeUrl(rawUrl)
    if (!TermuxRunner.isValidYouTubeUrl(url)) {
      _snackbarMessage.tryEmit(
        "Tautan videonya tidak terbaca, jadi metadata belum bisa diminta. " +
          "Tempel tautan YouTube video itu di kolom atas, lalu coba lagi."
      )
      return
    }
    val active = _homeState.value.activeJob
    if (active != null && !active.isTerminal) {
      _snackbarMessage.tryEmit(
        "Masih ada job yang berjalan di Termux. Tunggu job itu selesai dulu, " +
          "supaya folder job yang sama tidak dikerjakan dua proses sekaligus."
      )
      return
    }

    val currentSettings = settings.value
    val jobId = UUID.randomUUID().toString()
    // Film yang dilayani, bila riwayat mengenal tautannya. Bila tidak,
    // skrip menurunkannya dari done.json job itu sendiri.
    val parentJobId = jobHistory.value.firstOrNull { it.url == url }?.id.orEmpty()
    val result =
      if (resendOnly) {
        TermuxRunner.runResendMetadata(getApplication(), url, jobId, currentSettings.runInBackground, parentJobId)
      } else {
        TermuxRunner.runMetadataOnly(
          context = getApplication(),
          url = url,
          jobId = jobId,
          runInBackground = currentSettings.runInBackground,
          parentJobId = parentJobId,
        )
      }
    val dispatched = result is TermuxLaunchResult.Success

    _homeState.update {
      it.copy(
        lastResult = result,
        activeJob =
          if (dispatched) {
            ActiveJobState(
              jobId = jobId,
              title = if (resendOnly) "Ambil ulang metadata" else "Judul, deskripsi & hashtag",
              modeCode = null,
              startedAtMillis = System.currentTimeMillis(),
              isMetadataJob = true,
              sourceJobId = parentJobId.ifBlank { jobId },
              isOptionalJob = true,
            )
          } else {
            it.activeJob
          },
      )
    }
    // Sengaja tidak ada catatan riwayat: ini bukan job unduhan, dan riwayat
    // yang penuh pekerjaan metadata hanya akan menyembunyikan filmnya.
    emitResultSnackbar(result)
  }

  /**
   * Teks metadata dari skrip. Kegagalan di sini disimpan apa adanya dan tidak
   * menyentuh status job mana pun; film dan subtitlenya sudah selesai sebelum
   * langkah ini mulai.
   */
  private fun onMetadataEvent(metadata: VideoMetadata) {
    // Penerima manifest sudah menyimpannya sebelum meneruskannya ke sini.
    _snackbarMessage.tryEmit(
      if (metadata.isOk) "Judul, deskripsi, dan hashtag siap disalin."
      else "Metadata gagal dibuat. Hasil utamanya tidak terpengaruh; sebabnya ada di kartu metadata."
    )
  }

  fun dismissActiveJob() {
    if (_homeState.value.activeJob?.isTerminal == true) {
      _homeState.update { it.copy(activeJob = null) }
      viewModelScope.launch { repository.clearLastProgress() }
    }
  }

  fun startAutomation() {
    refreshTermuxStatus()
    val state = _homeState.value
    val cleanedUrl = TermuxRunner.extractYouTubeUrl(state.url)

    if (cleanedUrl.isBlank()) {
      _homeState.update { it.copy(urlError = "Masukkan URL YouTube terlebih dahulu.") }
      return
    }
    if (!TermuxRunner.isValidYouTubeUrl(cleanedUrl)) {
      _homeState.update {
        it.copy(urlError = "URL tidak valid. Gunakan tautan youtube.com atau youtu.be.")
      }
      return
    }

    val currentSettings = settings.value
    val jobId = UUID.randomUUID().toString()
    val request = state.copy(url = cleanedUrl).toRequest(jobId, currentSettings)
    val result = TermuxRunner.runAutomation(getApplication(), request, currentSettings)
    val dispatched = result is TermuxLaunchResult.Success
    val title = "Mode ${request.mode.code} • ${request.mode.shortTitle}"

    _homeState.update {
      it.copy(
        url = cleanedUrl,
        lastResult = result,
        activeJob =
          if (dispatched) {
            ActiveJobState(
              jobId = jobId,
              title = title,
              modeCode = request.mode.code,
              startedAtMillis = System.currentTimeMillis(),
            )
          } else {
            it.activeJob
          },
      )
    }

    val message =
      when (result) {
        is TermuxLaunchResult.Success ->
          "Perintah terkirim ke Termux. Menunggu kabar progress dari skripnya."
        is TermuxLaunchResult.Error -> result.message
      }
    val preview =
      when (result) {
        is TermuxLaunchResult.Success -> result.commandPreview
        is TermuxLaunchResult.Error -> result.commandPreview
      }

    viewModelScope.launch {
      repository.addJobRecord(
        JobRecord(
          id = jobId,
          timestampMillis = System.currentTimeMillis(),
          title = title,
          url = cleanedUrl,
          modeCode = request.mode.code,
          // Bacaan sakelar terakhir, atau kosong bila belum terbaca.
          // Skripnya sendiri selalu membaca yang paling baru.
          providerId = if (request.mode.usesAi) aiShared.value?.provider.orEmpty() else "",
          model = if (request.mode.usesAi) aiShared.value?.model.orEmpty() else "",
          subLang = request.subLang,
          subtitleStyleId = request.subtitleStyle.id,
          commandPreview = preview,
          // Intent yang terkirim bukan job yang selesai. Selesai atau gagal
          // hanya ditulis setelah Termux sendiri yang mengabarkannya.
          status = if (dispatched) JobStatus.SENT else JobStatus.FAILED,
          message = message,
          outputModeId = request.outputMode.id,
          maxHeight = request.maxHeight,
        )
      )
    }

    _snackbarMessage.tryEmit(
      when (result) {
        is TermuxLaunchResult.Success -> result.title
        is TermuxLaunchResult.Error -> result.title
      }
    )
  }

  /**
   * Kabar progress dari skrip. Kartu proses hanya mengikuti satu job, tetapi
   * riwayat diperbarui untuk job mana pun yang dikenal, jadi job yang
   * ditinggalkan tetap mendapat status akhirnya.
   */
  private fun onProgressEvent(event: JobProgressEvent, receivedAt: Long = System.currentTimeMillis(),
                              restored: Boolean = false) {
    val now = if (receivedAt > 0) receivedAt else System.currentTimeMillis()
    _homeState.update { state ->
      val active = state.activeJob
      when {
        active == null ->
          state.copy(
            activeJob =
              ActiveJobState(
                jobId = event.jobId,
                title = when {
                  event.jobKind == "move" -> "Pindahkan ke kartu SD"
                  event.jobKind == "result" -> "Mencari path hasil"
                  event.jobKind == "metadata" -> "Judul, deskripsi & hashtag"
                  event.stage == METADATA_STAGE -> "Judul, deskripsi & hashtag"
                  else -> "Job dari Termux"
                },
                modeCode = null,
                startedAtMillis = null,
                notice = if (restored)
                  "Kabar ini diterima dan disimpan saat aplikasi tidak berjalan, " +
                    "lalu ditampilkan lagi di sini. Aplikasi tidak tahu kapan jobnya mulai."
                else "Job ini ditemukan lagi dari kabar Termux, jadi aplikasi tidak tahu kapan job ini mulai.",
                isMetadataJob = event.jobKind == "metadata" || event.stage == METADATA_STAGE,
                sourceJobId = event.resultJobId,
                isOptionalJob = event.isOptional,
              ).withEvent(event, now)
          )
        active.jobId == event.jobId -> state.copy(activeJob = active.withEvent(event, now))
        else -> state
      }
    }
    // Riwayat dan simpanan kabar terakhir sudah ditulis penerima manifest
    // lewat ProgressApplier, termasuk aturan pekerjaan pilihan. Layar ini
    // tidak menulisnya kedua kali.
  }

  private fun ActiveJobState.withEvent(event: JobProgressEvent, now: Long): ActiveJobState {
    // Metadata yang gagal di tengah job film bukan akhir job filmnya. Kartunya
    // tetap menunjukkan tahap yang sedang berjalan, dan sebab kegagalannya
    // tampil di kartu metadata, tempat tombol buat ulangnya berada.
    if (event.isTerminal && event.stage == METADATA_STAGE && !isMetadataJob) {
      return if (event.state == JobStatus.FAILED) {
        copy(
          notice =
            "Judul dan deskripsinya gagal dibuat, tetapi job utama ini tetap berjalan " +
              "dan hasilnya tidak terpengaruh."
        )
      } else {
        this
      }
    }
    val updated =
      copy(
        lastEvent = event,
        lastEventAtMillis = now,
        clipResult =
          if (event.state == JobStatus.DONE) {
            TerClipperLink.fromOutputs(event.outputs, event.resultTitle) ?: clipResult
          } else {
            clipResult
          },
      )
    if (!event.isTerminal) return updated
    // Kegagalan tidak boleh ditimpa kabar selesai yang datang belakangan.
    if (terminalStatus == JobStatus.FAILED) return updated
    if (terminalStatus == JobStatus.DONE && event.state == JobStatus.DONE) return updated
    return updated.copy(
      terminalStatus = event.state,
      terminalMessage = ProgressApplier.terminalMessage(event, event.state == JobStatus.DONE),
      finishedAtMillis = now,
    )
  }

  /**
   * Hasil akhir RUN_COMMAND dari pending intent. Ini jaring pengaman kalau
   * broadcast progress tidak pernah sampai, misalnya termux-am belum terpasang
   * atau proses aplikasi dimatikan Android di tengah job.
   */
  private fun onCommandResult(result: TermuxCommandResult) {
    _homeState.update { state ->
      val active = state.activeJob
      if (active == null || active.jobId != result.jobId) {
        state
      } else if (!result.isReadable) {
        state.copy(
          activeJob =
            active.copy(
              notice =
                "Termux mengirim hasil akhir, tetapi isinya tidak bisa dibaca aplikasi ini. " +
                  "Status job tidak diubah dari tebakan; lihat terminal Termux untuk kepastiannya."
            )
        )
      } else if (result.succeeded) {
        if (active.terminalStatus != null) {
          state.copy(activeJob = active.copy(exitCode = result.exitCode))
        } else {
          state.copy(
            activeJob =
              active.copy(
                terminalStatus = JobStatus.DONE,
                terminalMessage = "Termux melaporkan proses selesai dengan kode keluar 0.",
                finishedAtMillis = result.receivedAtMillis,
                exitCode = result.exitCode,
              )
          )
        }
      } else {
        state.copy(
          activeJob =
            active.copy(
              terminalStatus = JobStatus.FAILED,
              terminalMessage = result.failureMessage(),
              finishedAtMillis = result.receivedAtMillis,
              exitCode = result.exitCode,
            )
        )
      }
    }
    // Riwayatnya sudah ditulis TermuxResultReceiver, yang juga jalan saat
    // proses aplikasi sedang mati.
  }

  fun rerunJob(record: JobRecord) {
    val mode = AutomationMode.entries.find { it.code == record.modeCode } ?: AutomationMode.ARAB_FILM
    val style = SubtitleStyle.entries.find { it.id == record.subtitleStyleId } ?: SubtitleStyle.CINEMATIC
    val outputMode = OutputMode.entries.find { it.id == record.outputModeId } ?: OutputMode.SOFTSUB
    _homeState.update {
      it.copy(
        url = record.url,
        urlError = null,
        selectedMode = mode,
        // Penyedia dan model lama tidak dihidupkan lagi: sakelar bersama.
        subLang = record.subLang.ifBlank { DEFAULT_TRANSCRIPT_LANG },
        selectedSubtitleStyle = style,
        selectedOutputMode = outputMode,
        selectedMaxHeight = if (record.maxHeight == 1080) 1080 else 720,
      )
    }
    startAutomation()
  }

  /** Ambil daftar model Gemini yang aktif memakai key yang pengguna isi sendiri. */
  fun checkGeminiModels(apiKey: String) {
    if (_modelCheckState.value.isLoading) return
    _modelCheckState.update { it.copy(isLoading = true, errorMessage = null) }
    viewModelScope.launch {
      val result = withContext(Dispatchers.IO) { GeminiModelsApi.fetchActiveModels(apiKey) }
      _modelCheckState.value =
        when (result) {
          is GeminiModelsApi.Result.Success ->
            GeminiModelCheckState(isLoading = false, models = result.models, hasChecked = true)
          is GeminiModelsApi.Result.Failure ->
            GeminiModelCheckState(isLoading = false, errorMessage = result.message, hasChecked = true)
        }
    }
  }

  fun runSetupDependencies() {
    refreshTermuxStatus()
    val result = TermuxRunner.setupAndCheckDependencies(getApplication())
    _homeState.update { it.copy(lastResult = result) }
    emitResultSnackbar(result)
  }

  fun deployBackendScripts() {
    refreshTermuxStatus()
    val result = TermuxRunner.deployAllScripts(getApplication())
    _homeState.update { it.copy(lastResult = result) }
    emitResultSnackbar(result)
  }

  fun saveSettings(updated: UserSettings, showToast: Boolean = true) {
    viewModelScope.launch {
      val error = repository.saveSettings(updated)
      if (error != null) {
        _snackbarMessage.tryEmit(error)
        return@launch
      }
      if (showToast) {
        _snackbarMessage.tryEmit("Pengaturan disimpan. API key terenkripsi di dalam aplikasi.")
      }
    }
  }

  fun saveAndSyncToBashrc(updated: UserSettings) {
    viewModelScope.launch {
      val error = repository.saveSettings(updated)
      if (error != null) {
        _snackbarMessage.tryEmit(error)
        return@launch
      }
      refreshTermuxStatus()
      val result = TermuxRunner.syncApiKeysToBashrc(getApplication(), updated)
      _homeState.update { it.copy(lastResult = result) }
      emitResultSnackbar(result)
    }
  }

  fun checkSubtitleFont(fontName: String) {
    refreshTermuxStatus()
    val result = TermuxRunner.checkFontsInTermux(getApplication(), fontName)
    _homeState.update { it.copy(lastResult = result) }
    emitResultSnackbar(result)
  }

  fun cleanTempFolder() {
    refreshTermuxStatus()
    val result = TermuxRunner.cleanTempDirectory(getApplication())
    _homeState.update { it.copy(lastResult = result) }
    emitResultSnackbar(result)
  }

  fun clearJobHistory() {
    viewModelScope.launch {
      repository.clearHistory()
      _snackbarMessage.tryEmit("Riwayat job lokal dibersihkan.")
    }
  }

  fun notifyMessage(message: String) {
    _snackbarMessage.tryEmit(message)
  }

  private fun emitResultSnackbar(result: TermuxLaunchResult) {
    when (result) {
      is TermuxLaunchResult.Success -> _snackbarMessage.tryEmit(result.title)
      is TermuxLaunchResult.Error -> _snackbarMessage.tryEmit("${result.title}: ${result.message}")
    }
  }
}
