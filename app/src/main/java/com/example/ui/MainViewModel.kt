package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.SettingsRepository
import com.example.model.AiProvider
import com.example.model.AutomationMode
import com.example.model.JobRecord
import com.example.model.SubtitleStyle
import com.example.model.TermuxLaunchResult
import com.example.model.TermuxStatus
import com.example.model.UserSettings
import com.example.termux.TermuxRunner
import java.util.UUID
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
  val url: String = "",
  val urlError: String? = null,
  val receivedFromShare: Boolean = false,
  val selectedMode: AutomationMode = AutomationMode.FULL_HARDSUB,
  val selectedProvider: AiProvider = AiProvider.GEMINI,
  val selectedModel: String = AiProvider.GEMINI.defaultModel,
  val subLang: String = "ar,ar-orig,ar-EG,ar-SA,en",
  val selectedSubtitleStyle: SubtitleStyle = SubtitleStyle.CINEMATIC,
  val showSafeAreaGuides: Boolean = true,
  val lastResult: TermuxLaunchResult? = null,
  val termuxStatus: TermuxStatus = TermuxStatus(),
)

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

  private val _homeState = MutableStateFlow(HomeUiState())
  val homeState: StateFlow<HomeUiState> = _homeState.asStateFlow()

  private val _snackbarMessage = MutableSharedFlow<String>(extraBufferCapacity = 4)
  val snackbarMessage = _snackbarMessage.asSharedFlow()

  init {
    refreshTermuxStatus()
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
    val extracted = TermuxRunner.extractYouTubeUrl(rawClipboard)
    _homeState.update {
      it.copy(
        url = extracted,
        urlError = null,
        receivedFromShare = false,
      )
    }
  }

  fun onSharedTextReceived(rawSharedText: String) {
    val extracted = TermuxRunner.extractYouTubeUrl(rawSharedText)
    if (extracted.isNotBlank()) {
      _homeState.update {
        it.copy(
          url = extracted,
          urlError = null,
          receivedFromShare = true,
        )
      }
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
      val nextModel =
        if (nextProvider != current.selectedProvider) nextProvider.defaultModel
        else current.selectedModel
      current.copy(
        selectedMode = mode,
        selectedProvider = nextProvider,
        selectedModel = nextModel,
      )
    }
  }

  fun selectProvider(provider: AiProvider) {
    _homeState.update {
      it.copy(
        selectedProvider = provider,
        selectedModel = provider.defaultModel,
      )
    }
  }

  fun selectModel(model: String) {
    _homeState.update { it.copy(selectedModel = model) }
  }

  fun selectSubLang(lang: String) {
    _homeState.update { it.copy(subLang = lang.trim()) }
  }

  fun selectSubtitleStyle(style: SubtitleStyle) {
    _homeState.update { it.copy(selectedSubtitleStyle = style) }
  }

  fun toggleSafeAreaGuides() {
    _homeState.update { it.copy(showSafeAreaGuides = !it.showSafeAreaGuides) }
  }

  fun toggleRunInBackground(enabled: Boolean) {
    viewModelScope.launch { repository.setRunInBackground(enabled) }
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
        it.copy(
          urlError = "URL tidak valid. Gunakan tautan youtube.com atau youtu.be.",
        )
      }
      return
    }

    val currentSettings = settings.value
    val result =
      TermuxRunner.runAutomation(
        context = getApplication(),
        url = cleanedUrl,
        mode = state.selectedMode,
        provider = state.selectedProvider,
        model = state.selectedModel,
        subLang = state.subLang.ifBlank { "ar,ar-orig,ar-EG,ar-SA,en" },
        subtitleStyle = state.selectedSubtitleStyle,
        settings = currentSettings,
      )

    _homeState.update { it.copy(url = cleanedUrl, lastResult = result) }

    val (success, msg, preview) =
      when (result) {
        is TermuxLaunchResult.Success -> Triple(true, result.message, result.commandPreview)
        is TermuxLaunchResult.Error -> Triple(false, result.message, result.commandPreview)
      }

    viewModelScope.launch {
      repository.addJobRecord(
        JobRecord(
          id = UUID.randomUUID().toString(),
          timestampMillis = System.currentTimeMillis(),
          title = "Mode ${state.selectedMode.code} • ${state.selectedMode.shortTitle}",
          url = cleanedUrl,
          modeCode = state.selectedMode.code,
          providerId = state.selectedProvider.id,
          model = state.selectedModel,
          subLang = state.subLang.ifBlank { "ar,ar-orig,ar-EG,ar-SA,en" },
          subtitleStyleId = state.selectedSubtitleStyle.id,
          commandPreview = preview,
          success = success,
          message = msg,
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

  fun rerunJob(record: JobRecord) {
    val mode = AutomationMode.entries.find { it.code == record.modeCode } ?: AutomationMode.VIDEO_MP4
    val provider = AiProvider.entries.find { it.id == record.providerId } ?: AiProvider.GEMINI
    val style =
      SubtitleStyle.entries.find { it.id == record.subtitleStyleId } ?: SubtitleStyle.CINEMATIC
    _homeState.update {
      it.copy(
        url = record.url,
        urlError = null,
        selectedMode = mode,
        selectedProvider = provider,
        selectedModel = record.model.ifBlank { provider.defaultModel },
        subLang = record.subLang.ifBlank { "ar,ar-orig,ar-EG,ar-SA,en" },
        selectedSubtitleStyle = style,
      )
    }
    startAutomation()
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
      repository.saveSettings(updated)
      if (showToast) {
        _snackbarMessage.tryEmit("Pengaturan disimpan aman (terenkripsi Keystore).")
      }
    }
  }

  fun saveAndSyncToBashrc(updated: UserSettings) {
    viewModelScope.launch {
      repository.saveSettings(updated)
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
      _snackbarMessage.tryEmit("Riwayat perintah lokal dibersihkan.")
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
