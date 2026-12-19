package com.example.ui

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.GeminiModelCheckState
import com.example.data.GeminiModelsApi
import com.example.data.SettingsRepository
import com.example.data.StoredMetadata
import com.example.model.AiProvider
import com.example.model.AutomationMode
import com.example.model.AutomationRequest
import com.example.model.DEFAULT_TRANSCRIPT_LANG
import com.example.model.JobRecord
import com.example.model.JobStatus
import com.example.model.ModelConfig
import com.example.model.OutputLocation
import com.example.model.OutputMode
import com.example.model.SubtitleStyle
import com.example.model.TermuxLaunchResult
import com.example.model.TermuxStatus
import com.example.model.UserSettings
import com.example.termux.JobEvents
import com.example.termux.JobProgressEvent
import com.example.termux.JobProgressParser
import com.example.termux.TermuxCommandResult
import com.example.termux.TerClipperLink
import com.example.termux.TerClipperResult
import com.example.termux.TermuxRunner
import com.example.termux.VideoMetadata
import com.example.termux.VideoMetadataParser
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
) {
  val isTerminal: Boolean
    get() = terminalStatus != null
}

data class HomeUiState(
  val url: String = "",
  val urlError: String? = null,
  val receivedFromShare: Boolean = false,
  val selectedMode: AutomationMode = AutomationMode.ARAB_FILM,
  val selectedProvider: AiProvider = AiProvider.GEMINI,
  val selectedModel: String = ModelConfig.GEMINI_DEFAULT_MODEL,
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
fun HomeUiState.toRequest(jobId: String, settings: UserSettings): AutomationRequest {
  val model = ModelConfig.migrate(selectedProvider, selectedModel)
  val configuredFallback =
    if (selectedProvider == AiProvider.GEMINI) settings.geminiFallbackModel
    else ModelConfig.fallbackModel(selectedProvider)
  return AutomationRequest(
    jobId = jobId,
    url = url,
    mode = selectedMode,
    provider = selectedProvider,
    model = model,
    fallbackModel = ModelConfig.effectiveFallback(selectedProvider, model, configuredFallback),
    subLang = subLang.ifBlank { DEFAULT_TRANSCRIPT_LANG },
    subtitleStyle = selectedSubtitleStyle,
    outputMode = selectedOutputMode,
    maxHeight = selectedMaxHeight,
    wantMetadata = settings.wantMetadata && selectedMode.producesIndonesianSubtitles,
    outputLocation = settings.outputLocation,
  )
}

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

  /** Job yang status riwayatnya sudah dinaikkan jadi "berjalan" di sesi ini. */
  private val jobsMarkedRunning = mutableSetOf<String>()

  private val progressReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context?, intent: Intent?) {
        val payload = intent?.getStringExtra(JobProgressParser.EXTRA_PAYLOAD_B64)
        val packageName = context?.packageName ?: getApplication<Application>().packageName
        when (intent?.action) {
          VideoMetadataParser.actionFor(packageName) ->
            VideoMetadataParser.parseBase64Payload(payload)?.let { onMetadataEvent(it) }
          else -> JobProgressParser.parseBase64Payload(payload)?.let { onProgressEvent(it) }
        }
      }
    }

  init {
    refreshTermuxStatus()
    registerProgressReceiver()

    viewModelScope.launch {
      JobEvents.commandResults.collect { onCommandResult(it) }
    }

    // Model Gemini pilihan pengguna tinggal di pengaturan, jadi pilihan di
    // Beranda harus mulai dari sana, bukan dari bawaan kode.
    viewModelScope.launch {
      val stored = repository.settingsFlow.first()
      _homeState.update { current ->
        if (current.selectedProvider == AiProvider.GEMINI) {
          current.copy(selectedModel = stored.geminiModel)
        } else {
          current
        }
      }
    }
  }

  /**
   * Dengarkan broadcast progress dan metadata dari skrip Termux.
   *
   * RECEIVER_EXPORTED itu wajib di sini, bukan kelalaian: pengirimnya proses
   * Termux, aplikasi lain, jadi receiver yang tidak diekspor tidak akan pernah
   * menerima apa pun di Android 13 ke atas. Kabar yang masuk hanya dipakai
   * untuk menampilkan status dan teks metadata, dan tidak pernah menjalankan
   * perintah; URL dari kabar metadata pun diperiksa lagi sebagai tautan
   * YouTube sebelum tombol mana pun boleh memakainya.
   */
  private fun registerProgressReceiver() {
    val context = getApplication<Application>().applicationContext
    val filter =
      IntentFilter().apply {
        addAction(JobProgressParser.actionFor(context.packageName))
        addAction(VideoMetadataParser.actionFor(context.packageName))
      }
    try {
      ContextCompat.registerReceiver(
        context,
        progressReceiver,
        filter,
        ContextCompat.RECEIVER_EXPORTED,
      )
    } catch (_: Exception) {
      // Tanpa receiver, pending intent hasil RUN_COMMAND masih memberi kabar
      // akhir. Aplikasi tetap tidak boleh jatuh hanya karena ini.
    }
  }

  override fun onCleared() {
    try {
      getApplication<Application>().applicationContext.unregisterReceiver(progressReceiver)
    } catch (_: Exception) {
      // Sudah tidak terdaftar.
    }
    super.onCleared()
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
    _homeState.update { current ->
      val nextProvider =
        when (mode) {
          AutomationMode.TRANSCRIPT_GEMINI -> AiProvider.GEMINI
          AutomationMode.TRANSCRIPT_OPENAI_GROQ ->
            if (current.selectedProvider == AiProvider.GEMINI) AiProvider.OPENAI
            else current.selectedProvider
          else -> current.selectedProvider
        }
      current.copy(
        selectedMode = mode,
        selectedProvider = nextProvider,
        selectedModel =
          if (nextProvider != current.selectedProvider) defaultModelFor(nextProvider)
          else current.selectedModel,
      )
    }
  }

  fun selectProvider(provider: AiProvider) {
    _homeState.update { it.copy(selectedProvider = provider, selectedModel = defaultModelFor(provider)) }
  }

  private fun defaultModelFor(provider: AiProvider): String =
    if (provider == AiProvider.GEMINI) settings.value.geminiModel
    else ModelConfig.defaultModel(provider)

  fun selectModel(model: String) {
    _homeState.update { it.copy(selectedModel = ModelConfig.migrate(it.selectedProvider, model)) }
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
    val launch = TermuxRunner.runMoveToSd(getApplication(), folder, jobId, result.title,
                                          settings.value.runInBackground)
    if (launch is TermuxLaunchResult.Success) {
      _homeState.update { it.copy(lastResult = launch, activeJob = ActiveJobState(
        jobId = jobId, title = "Pindahkan ke kartu SD", modeCode = null,
        startedAtMillis = System.currentTimeMillis())) }
    } else {
      _homeState.update { it.copy(lastResult = launch) }
    }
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

    val state = _homeState.value
    val currentSettings = settings.value
    val jobId = UUID.randomUUID().toString()
    val model = ModelConfig.migrate(state.selectedProvider, state.selectedModel)
    val configuredFallback =
      if (state.selectedProvider == AiProvider.GEMINI) currentSettings.geminiFallbackModel
      else ModelConfig.fallbackModel(state.selectedProvider)
    val result =
      if (resendOnly) {
        TermuxRunner.runResendMetadata(getApplication(), url, jobId, currentSettings.runInBackground, currentSettings.outputLocation)
      } else {
        TermuxRunner.runMetadataOnly(
          context = getApplication(),
          url = url,
          jobId = jobId,
          provider = state.selectedProvider,
          model = model,
          fallbackModel = ModelConfig.effectiveFallback(state.selectedProvider, model, configuredFallback),
          runInBackground = currentSettings.runInBackground,
          outputLocation = currentSettings.outputLocation,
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
    viewModelScope.launch {
      if (metadata.isOk) repository.saveMetadataResult(metadata)
      else repository.saveMetadataFailure(metadata)
    }
    _snackbarMessage.tryEmit(
      if (metadata.isOk) "Judul, deskripsi, dan hashtag siap disalin."
      else "Metadata gagal dibuat. Hasil utamanya tidak terpengaruh; sebabnya ada di kartu metadata."
    )
  }

  fun dismissActiveJob() {
    _homeState.update { if (it.activeJob?.isTerminal == true) it.copy(activeJob = null) else it }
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
          providerId = request.provider.id,
          model = request.model,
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
  private fun onProgressEvent(event: JobProgressEvent) {
    val now = System.currentTimeMillis()

    _homeState.update { state ->
      val active = state.activeJob
      when {
        active == null ->
          state.copy(
            activeJob =
              ActiveJobState(
                jobId = event.jobId,
                title =
                  if (event.stage == METADATA_STAGE) "Judul, deskripsi & hashtag"
                  else "Job dari Termux",
                modeCode = null,
                startedAtMillis = null,
                notice = "Job ini ditemukan lagi dari kabar Termux, jadi aplikasi tidak tahu kapan job ini mulai.",
                // Tanpa ini, kegagalan metadata yang ditemukan lagi sesudah
                // aplikasi dibuka akan menggantung sebagai job yang berjalan.
                isMetadataJob = event.stage == METADATA_STAGE,
              ).withEvent(event, now)
          )
        active.jobId == event.jobId -> state.copy(activeJob = active.withEvent(event, now))
        else -> state
      }
    }

    // Tahap metadata tidak pernah menulis riwayat. Di dalam job biasa
    // kegagalannya memang tidak dikabarkan sebagai job gagal, dan pekerjaan
    // metadata yang berdiri sendiri tidak punya catatan riwayat sama sekali;
    // aturan ini membuat keduanya tetap benar apa pun yang dikirim skrip.
    if (event.isTerminal && event.stage == METADATA_STAGE) return

    if (event.state == JobStatus.DONE) {
      TerClipperLink.fromOutputs(event.outputs, event.resultTitle)?.let { result ->
        viewModelScope.launch {
          repository.saveJobResult(event.jobId, result.videoPath, result.subtitlePath, result.title)
        }
      }
    }

    when (event.state) {
      JobStatus.DONE ->
        viewModelScope.launch {
          repository.updateJobStatus(event.jobId, JobStatus.DONE, terminalMessage(event, done = true))
        }
      JobStatus.FAILED ->
        viewModelScope.launch {
          repository.updateJobStatus(event.jobId, JobStatus.FAILED, terminalMessage(event, done = false))
        }
      else -> {
        if (jobsMarkedRunning.add(event.jobId)) {
          viewModelScope.launch {
            repository.updateJobStatus(event.jobId, JobStatus.RUNNING, "Termux mengabarkan job ini sedang berjalan.")
          }
        }
      }
    }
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
      terminalMessage = terminalMessage(event, done = event.state == JobStatus.DONE),
      finishedAtMillis = now,
    )
  }

  private fun terminalMessage(event: JobProgressEvent, done: Boolean): String {
    val detail = event.message.ifBlank { event.label }
    return when {
      detail.isNotBlank() -> detail
      done -> "Skrip Termux mengabarkan job ini selesai."
      else -> "Skrip Termux mengabarkan job ini gagal, tanpa menyebut sebabnya. Lihat terminal Termux untuk rinciannya."
    }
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
    val provider = AiProvider.entries.find { it.id == record.providerId } ?: AiProvider.GEMINI
    val style = SubtitleStyle.entries.find { it.id == record.subtitleStyleId } ?: SubtitleStyle.CINEMATIC
    val outputMode = OutputMode.entries.find { it.id == record.outputModeId } ?: OutputMode.SOFTSUB
    _homeState.update {
      it.copy(
        url = record.url,
        urlError = null,
        selectedMode = mode,
        selectedProvider = provider,
        // Sekali lagi di sini, bukan hanya saat riwayat dibaca: job lama tidak
        // boleh menghidupkan model pensiun lewat jalur mana pun.
        selectedModel = ModelConfig.migrate(provider, record.model),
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
      syncModelFromSettings(updated)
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
      syncModelFromSettings(updated)
      refreshTermuxStatus()
      val result = TermuxRunner.syncApiKeysToBashrc(getApplication(), updated)
      _homeState.update { it.copy(lastResult = result) }
      emitResultSnackbar(result)
    }
  }

  private fun syncModelFromSettings(updated: UserSettings) {
    _homeState.update { current ->
      if (current.selectedProvider == AiProvider.GEMINI) {
        current.copy(selectedModel = ModelConfig.migrate(AiProvider.GEMINI, updated.geminiModel))
      } else {
        current
      }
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
