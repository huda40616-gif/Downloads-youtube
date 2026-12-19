package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.StoredMetadata
import com.example.model.AiProvider
import com.example.model.AutomationMode
import com.example.model.DEFAULT_TRANSCRIPT_LANG
import com.example.model.DefaultTranscriptLanguages
import com.example.model.ModelConfig
import com.example.model.OutputMode
import com.example.model.VideoQualityOptions
import com.example.model.TermuxLaunchResult
import com.example.model.UserSettings
import com.example.termux.TermuxRunner
import com.example.ui.HomeUiState
import com.example.ui.toRequest
import com.example.ui.components.JobProgressCard
import com.example.ui.components.MetadataCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.components.SubtitlePreviewCard
import com.example.ui.components.TerminalCommandBox
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
  state: HomeUiState,
  settings: UserSettings,
  metadata: StoredMetadata,
  onUrlChange: (String) -> Unit,
  onPasteUrl: (String) -> Unit,
  onClearUrl: () -> Unit,
  onSelectMode: (AutomationMode) -> Unit,
  onSelectProvider: (AiProvider) -> Unit,
  onSelectModel: (String) -> Unit,
  onSelectSubLang: (String) -> Unit,
  onSelectSubtitleStyle: (com.example.model.SubtitleStyle) -> Unit,
  onSelectOutputMode: (OutputMode) -> Unit,
  onSelectMaxHeight: (Int) -> Unit,
  onDismissActiveJob: () -> Unit,
  onToggleSafeGuides: () -> Unit,
  onToggleBackground: (Boolean) -> Unit,
  onToggleMetadata: (Boolean) -> Unit,
  onMoveToSd: (String, com.example.termux.TerClipperResult) -> Unit = { _, _ -> },
  onSelectMetadataTitle: (Int) -> Unit,
  onRegenerateMetadata: (String) -> Unit,
  onResendMetadata: (String) -> Unit,
  onDismissMetadataFailure: () -> Unit,
  onNotice: (String) -> Unit,
  onStartProcess: () -> Unit,
  onSetupDependencies: () -> Unit,
  onDeployScripts: () -> Unit,
  onRequestTermuxPermission: () -> Unit,
  onOpenFDroid: () -> Unit,
  onOpenSettings: () -> Unit,
  onCopyText: (String, String) -> Unit,
  contentPadding: PaddingValues = PaddingValues(0.dp),
) {
  val clipboard = LocalClipboardManager.current
  val focusManager = LocalFocusManager.current
  val context = LocalContext.current

  val isSelectedProviderKeySet =
    when (state.selectedProvider) {
      AiProvider.GEMINI -> settings.geminiApiKey.isNotBlank()
      AiProvider.OPENAI -> settings.openaiApiKey.isNotBlank()
      AiProvider.GROQ -> settings.groqApiKey.isNotBlank()
    }

  Box(
    modifier =
      Modifier.fillMaxSize()
        .background(
          Brush.verticalGradient(
            colors =
              listOf(
                MaterialTheme.colorScheme.primary.copy(alpha = 0.06f),
                Color.Transparent,
              ),
            endY = 520f,
          )
        ),
    contentAlignment = Alignment.TopCenter,
  ) {
    LazyColumn(
      modifier = Modifier.widthIn(max = 760.dp).fillMaxSize(),
      contentPadding =
        PaddingValues(
          start = 16.dp,
          end = 16.dp,
          top = contentPadding.calculateTopPadding() + 12.dp,
          bottom = contentPadding.calculateBottomPadding() + 28.dp,
        ),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      // Top Studio Hero Header
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Box(
                modifier =
                  Modifier.size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = Icons.Rounded.Terminal,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(20.dp),
                )
              }
              Text(
                text = "TermuxTube",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
              )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
              text = "Film Arab dari YouTube jadi subtitle Bahasa Indonesia",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusPill(
              label =
                if (state.termuxStatus.isTermuxInstalled) {
                  "Termux ${state.termuxStatus.termuxVersion ?: "OK"}"
                } else {
                  "Termux N/A"
                },
              active = state.termuxStatus.isTermuxInstalled,
            )
            StatusPill(
              label = if (state.termuxStatus.hasRunCommandPermission) "Izin Aktif" else "Perlu Izin",
              active = state.termuxStatus.hasRunCommandPermission,
              inactiveColor = MaterialTheme.colorScheme.secondary,
            )
          }
        }
      }

      // Kabar nyata dari Termux, ditaruh paling atas supaya tidak perlu dicari
      item {
        val activeJob = state.activeJob
        if (activeJob != null) {
          JobProgressCard(job = activeJob, onDismiss = onDismissActiveJob, onMoveToSd = onMoveToSd)
        }
      }

      // Teks yang sudah disiapkan juga di atas: inilah yang dicari pengguna
      // waktu membuka aplikasi lagi, dan ia memang disimpan untuk itu.
      item {
        MetadataCard(
          metadata = metadata,
          jobRunning = state.activeJob?.isTerminal == false,
          onSelectTitle = onSelectMetadataTitle,
          onRegenerate = onRegenerateMetadata,
          onResend = onResendMetadata,
          onDismissFailure = onDismissMetadataFailure,
          onCopyText = onCopyText,
          onNotice = onNotice,
        )
      }

      // Quick Termux Setup & Dependency Strip
      item {
        StudioCard(
          containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
          borderColor =
            if (!state.termuxStatus.isTermuxInstalled || !state.termuxStatus.hasRunCommandPermission) {
              MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
            } else {
              MaterialTheme.colorScheme.outlineVariant
            },
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.Build,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Setup & Cek Dependensi Termux",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Text(
                text = "python • ffmpeg • yt-dlp • termux-api • termux-am • enam skrip • font",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedButton(
              onClick = onSetupDependencies,
              modifier = Modifier.weight(1f).testTag("setup_dependencies_button"),
              shape = RoundedCornerShape(12.dp),
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.Terminal,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.primary,
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                text = "Setup & Cek",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
              )
            }

            OutlinedButton(
              onClick = onDeployScripts,
              modifier = Modifier.weight(1f).testTag("deploy_scripts_home_button"),
              shape = RoundedCornerShape(12.dp),
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.UploadFile,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurface,
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                text = "Sebarkan Skrip",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
              )
            }
          }

          if (!state.termuxStatus.hasRunCommandPermission && state.termuxStatus.isTermuxInstalled) {
            TextButton(
              onClick = onRequestTermuxPermission,
              modifier = Modifier.align(Alignment.End).testTag("request_permission_button"),
            ) {
              Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(16.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                text = "Aktifkan Izin RUN_COMMAND",
                color = MaterialTheme.colorScheme.secondary,
              )
            }
          }
        }
      }

      // YouTube URL Input Card
      item {
        StudioCard {
          SectionHeader(
            title = "URL YouTube",
            icon = Icons.Rounded.Link,
            trailing = {
              if (state.receivedFromShare) {
                Surface(
                  shape = CircleShape,
                  color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                  ) {
                    Icon(
                      imageVector = Icons.Rounded.Share,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.primary,
                      modifier = Modifier.size(12.dp),
                    )
                    Text(
                      text = stringResource(id = R.string.share_badge_label),
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.primary,
                    )
                  }
                }
              }
            },
          )

          OutlinedTextField(
            value = state.url,
            onValueChange = onUrlChange,
            modifier = Modifier.fillMaxWidth().testTag("youtube_url_input"),
            placeholder = {
              Text(
                text = "https://youtu.be/... atau bagikan dari YouTube",
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            },
            singleLine = true,
            isError = state.urlError != null,
            supportingText =
              state.urlError?.let { err ->
                { Text(text = err, color = MaterialTheme.colorScheme.error) }
              },
            textStyle =
              MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
            keyboardOptions =
              KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
              ),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            trailingIcon = {
              if (state.url.isNotEmpty()) {
                IconButton(
                  onClick = onClearUrl,
                  modifier = Modifier.testTag("clear_url_button"),
                ) {
                  Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Hapus URL",
                  )
                }
              }
            },
            shape = RoundedCornerShape(12.dp),
            colors =
              OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
              ),
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            OutlinedButton(
              onClick = {
                val clipText = clipboard.getText()?.text.orEmpty()
                if (clipText.isNotBlank()) {
                  onPasteUrl(clipText)
                }
              },
              modifier = Modifier.testTag("paste_url_button"),
              shape = RoundedCornerShape(10.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.ContentPaste,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(text = stringResource(id = R.string.action_paste))
            }

            Spacer(modifier = Modifier.weight(1f))

            Text(
              text = "Share > TermuxTube",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      // 6 Automation Modes
      item {
        StudioCard {
          SectionHeader(
            title = "Mau Hasil yang Mana?",
            icon = Icons.Rounded.VideoLibrary,
          )

          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AutomationMode.entries.forEach { mode ->
              ModeOptionRow(
                mode = mode,
                selected = mode == state.selectedMode,
                onClick = { onSelectMode(mode) },
              )
            }
          }
        }
      }

      // Transcript Source Language (Modes 3, 4, 5, 6)
      item {
        AnimatedVisibility(
          visible = state.selectedMode.usesTranscriptLang,
          enter = expandVertically(spring()) + fadeIn(),
          exit = shrinkVertically(spring()) + fadeOut(),
        ) {
          StudioCard {
            SectionHeader(
              title = "Transkrip Arab yang Diambil",
              icon = Icons.Rounded.Translate,
              trailing = {
                Text(
                  text = "SUB_LANGS=${state.subLang.ifBlank { DEFAULT_TRANSCRIPT_LANG }}",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.primary,
                )
              },
            )

            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              DefaultTranscriptLanguages.forEach { lang ->
                val selected = state.subLang.equals(lang.code, ignoreCase = true)
                FilterChip(
                  selected = selected,
                  onClick = { onSelectSubLang(lang.code) },
                  label = {
                    Text(
                      text = lang.label,
                      style = MaterialTheme.typography.labelMedium,
                    )
                  },
                  colors =
                    FilterChipDefaults.filterChipColors(
                      selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                      selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                  border =
                    FilterChipDefaults.filterChipBorder(
                      enabled = true,
                      selected = selected,
                      selectedBorderColor = MaterialTheme.colorScheme.primary,
                      borderColor = MaterialTheme.colorScheme.outlineVariant,
                    ),
                  modifier = Modifier.testTag("lang_chip_${lang.code}"),
                )
              }
            }

            Text(
              text = "Prompt terjemahannya khusus dialek Arab, jadi bawaannya hanya ar lalu ar-orig. Kode manual tetap boleh diisi, tetapi bahasa selain Arab hasilnya bisa melenceng.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
              value = state.subLang,
              onValueChange = onSelectSubLang,
              modifier = Modifier.fillMaxWidth().testTag("custom_lang_input"),
              label = { Text("Kode bahasa manual (kalau memang perlu)") },
              placeholder = { Text("Contoh: ar-EG, ar-SA") },
              singleLine = true,
              textStyle =
                MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
              shape = RoundedCornerShape(10.dp),
              colors =
                OutlinedTextFieldDefaults.colors(
                  focusedBorderColor = MaterialTheme.colorScheme.primary,
                  unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                  focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                  unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                ),
            )
          }
        }
      }

      // AI Provider & Model Selector (Modes 4, 5, 6)
      item {
        AnimatedVisibility(
          visible = state.selectedMode.usesAi,
          enter = expandVertically(spring()) + fadeIn(),
          exit = shrinkVertically(spring()) + fadeOut(),
        ) {
          val allowedProviders =
            when (state.selectedMode) {
              AutomationMode.TRANSCRIPT_GEMINI -> listOf(AiProvider.GEMINI)
              AutomationMode.TRANSCRIPT_OPENAI_GROQ -> listOf(AiProvider.OPENAI, AiProvider.GROQ)
              else -> AiProvider.entries
            }

          StudioCard {
            SectionHeader(
              title = "Provider & Model AI",
              icon = Icons.Rounded.AutoAwesome,
              trailing = {
                Text(
                  text = "BATCH=${settings.batchSize}",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.tertiary,
                )
              },
            )

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              allowedProviders.forEach { provider ->
                val isSelected = provider == state.selectedProvider
                Surface(
                  modifier =
                    Modifier.weight(1f)
                      .clip(RoundedCornerShape(12.dp))
                      .clickable { onSelectProvider(provider) }
                      .testTag("provider_chip_${provider.id}"),
                  shape = RoundedCornerShape(12.dp),
                  color =
                    if (isSelected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerLow,
                  border =
                    BorderStroke(
                      width = if (isSelected) 1.5.dp else 1.dp,
                      color =
                        if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant,
                    ),
                ) {
                  Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                  ) {
                    Text(
                      text = provider.displayName,
                      style = MaterialTheme.typography.titleSmall,
                      color =
                        if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                      text = if (provider.isDefault) "bawaan" else "lanjutan",
                      style = MaterialTheme.typography.labelSmall,
                      color =
                        if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
            }

            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              ModelConfig.choicesWithCustom(
                provider = state.selectedProvider,
                customModel =
                  if (state.selectedProvider == AiProvider.GEMINI) settings.geminiModel else "",
              ).forEach { model ->
                val selected = model == state.selectedModel
                FilterChip(
                  selected = selected,
                  onClick = { onSelectModel(model) },
                  label = {
                    Text(
                      text = model,
                      fontFamily = JetBrainsMonoFontFamily,
                      style = MaterialTheme.typography.labelSmall,
                    )
                  },
                  colors =
                    FilterChipDefaults.filterChipColors(
                      selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                      selectedLabelColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    ),
                  border =
                    FilterChipDefaults.filterChipBorder(
                      enabled = true,
                      selected = selected,
                      selectedBorderColor = MaterialTheme.colorScheme.tertiary,
                      borderColor = MaterialTheme.colorScheme.outlineVariant,
                    ),
                  modifier = Modifier.testTag("model_chip_$model"),
                )
              }
            }

            Text(
              text =
                if (state.selectedProvider == AiProvider.GEMINI) {
                  "Gemini adalah bawaan aplikasi. Model cadangan ${settings.geminiFallbackModel} dipakai skrip kalau model utama sibuk. Kalau model ini pensiun nanti, ganti saja di Pengaturan atau pakai Cek model aktif."
                } else {
                  "Pilihan lanjutan. Jalur yang paling terawat tetap Gemini, dan model cadangan untuk provider ini dipilih otomatis."
                },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (!isSelectedProviderKeySet) {
              Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth().clickable { onOpenSettings() },
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(18.dp),
                  )
                  Text(
                    text =
                      "${state.selectedProvider.envKeyName} belum diisi di aplikasi. Ketuk untuk mengatur & sinkron ke ~/.bashrc.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f),
                  )
                }
              }
            }
          }
        }
      }

      // Bentuk hasil dan kualitas video
      item {
        AnimatedVisibility(
          visible = state.selectedMode.usesVideoQuality,
          enter = expandVertically(spring()) + fadeIn(),
          exit = shrinkVertically(spring()) + fadeOut(),
        ) {
          StudioCard {
            SectionHeader(
              title =
                if (state.selectedMode == AutomationMode.ARAB_FILM) "Hasil Film dan Kualitas"
                else "Kualitas Video",
              icon = Icons.Rounded.Movie,
            )

            if (state.selectedMode == AutomationMode.ARAB_FILM) {
              Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutputMode.entries.forEach { output ->
                  val isSelected = output == state.selectedOutputMode
                  Surface(
                    modifier =
                      Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectOutputMode(output) }
                        .testTag("output_mode_${output.id}"),
                    shape = RoundedCornerShape(12.dp),
                    color =
                      if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                      else MaterialTheme.colorScheme.surfaceContainerLow,
                    border =
                      BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color =
                          if (isSelected) MaterialTheme.colorScheme.primary
                          else MaterialTheme.colorScheme.outlineVariant,
                      ),
                  ) {
                    Column(
                      modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                      verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                      Text(
                        text =
                          if (output == OutputMode.SOFTSUB) "${output.displayName} (bawaan)"
                          else output.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                      )
                      Text(
                        text = output.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                    }
                  }
                }
              }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Text(
                text = "Kualitas video paling tinggi yang diunduh",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VideoQualityOptions.forEach { height ->
                  val isSelected = height == state.selectedMaxHeight
                  FilterChip(
                    selected = isSelected,
                    onClick = { onSelectMaxHeight(height) },
                    label = { Text("${height}p", style = MaterialTheme.typography.labelMedium) },
                    colors =
                      FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                      ),
                    border =
                      FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = isSelected,
                        selectedBorderColor = MaterialTheme.colorScheme.primary,
                        borderColor = MaterialTheme.colorScheme.outlineVariant,
                      ),
                    modifier = Modifier.testTag("quality_chip_$height"),
                  )
                }
              }
              Text(
                text = "720p jauh lebih ringan untuk kuota dan penyimpanan tablet. Film Arab lama sering memang tidak punya sumber di atas itu, jadi 1080p hanya berguna kalau sumbernya ada.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }

      // Pratinjau gaya subtitle ASS (mode 6)
      item {
        AnimatedVisibility(
          visible = state.selectedMode.usesSubtitleStyle,
          enter = expandVertically(spring()) + fadeIn(),
          exit = shrinkVertically(spring()) + fadeOut(),
        ) {
          SubtitlePreviewCard(
            selectedStyle = state.selectedSubtitleStyle,
            fontName = settings.subtitleFont,
            showSafeGuides = state.showSafeAreaGuides,
            onSelectStyle = onSelectSubtitleStyle,
            onToggleSafeGuides = onToggleSafeGuides,
          )
        }
      }

      // Judul, deskripsi, dan hashtag
      item {
        val modeMakesSubtitles = state.selectedMode.producesIndonesianSubtitles
        val jobRunning = state.activeJob?.isTerminal == false
        val hasUrl = TermuxRunner.isValidYouTubeUrl(TermuxRunner.extractYouTubeUrl(state.url))
        StudioCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
              Text(
                text = "Siapkan judul, deskripsi & hashtag",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Text(
                text =
                  when {
                    !modeMakesSubtitles ->
                      "Mode ini tidak menghasilkan subtitle Indonesia, padahal subtitle " +
                        "itulah bahan judul dan deskripsinya. Pilihanmu tetap tersimpan " +
                        "untuk mode 4, 5, dan 6."
                    settings.wantMetadata ->
                      "Sesudah subtitle Indonesia selesai, Termux membuat tiga judul, " +
                        "deskripsi siap salin, dan hashtag. Satu panggilan AI tambahan, " +
                        "dan kalau langkah ini gagal, film dan subtitlenya tetap selesai."
                    else ->
                      "Mati, jadi job ini berhenti di subtitle dan videonya. Teksnya " +
                        "tetap bisa dibuat kapan pun dari subtitle yang sudah ada."
                  },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
              checked = settings.wantMetadata,
              onCheckedChange = onToggleMetadata,
              enabled = modeMakesSubtitles,
              colors =
                SwitchDefaults.colors(
                  checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                  checkedTrackColor = MaterialTheme.colorScheme.primary,
                ),
              modifier = Modifier.testTag("metadata_switch"),
            )
          }

          Text(
            text =
              "Sudah punya subtitle Indonesia untuk tautan di atas? Teksnya bisa dibuat " +
                "sendiri, tanpa mengunduh atau menerjemahkan ulang.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedButton(
              onClick = { onRegenerateMetadata(state.url) },
              enabled = hasUrl && !jobRunning,
              modifier = Modifier.testTag("metadata_only_button"),
            ) {
              Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
              Text("  Buat metadata saja")
            }
            OutlinedButton(
              onClick = { onResendMetadata(state.url) },
              enabled = hasUrl && !jobRunning,
              modifier = Modifier.testTag("resend_metadata_home_button"),
            ) {
              Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
              Text("  Ambil ulang dari Termux")
            }
          }
          if (!hasUrl) {
            Text(
              text = "Tempel tautan YouTube dulu supaya dua tombol ini bisa dipakai.",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          } else if (jobRunning) {
            Text(
              text = "Tunggu job yang sedang berjalan selesai dulu.",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      item {
        StudioCard {
          Text("Hasil dan kartu SD", style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface)
          Text("Hasil selesai di Downloads, satu folder sendiri per video berisi video, " +
              "subtitle ASS, SRT, dan metadatanya. TermuxTube tidak memindahkannya sendiri: " +
              "sesudah selesai ada tombol Pindahkan ke kartu SD di kartu hasil dan riwayat, " +
              "dan tombol itu hanya jalan kalau kamu menekannya. Sekali saja di Termux, " +
              "jalankan termux-setup-storage lalu beri izin penyimpanan supaya kartu SD " +
              "terlihat sebagai ~/storage/external-1.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }

      // Execution Control & Launch CTA
      item {
        val previewCmd =
          TermuxRunner.buildAutomationCommandPreview(
            request =
              state.toRequest(jobId = "<id-job>", settings = settings)
                .copy(url = state.url.ifBlank { "https://youtu.be/VIDEO_ID" }),
            settings = settings,
            appPackage = context.packageName,
          )

        StudioCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
              Text(
                text = "Jalankan di Background",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Text(
                text =
                  if (settings.runInBackground) {
                    "Terminal tidak dibuka. Kabar progress tetap masuk selama proses aplikasi ini hidup."
                  } else {
                    "Buka jendela terminal Termux, jadi kamu bisa melihat lognya sendiri"
                  },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
              checked = settings.runInBackground,
              onCheckedChange = onToggleBackground,
              colors =
                SwitchDefaults.colors(
                  checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                  checkedTrackColor = MaterialTheme.colorScheme.primary,
                ),
              modifier = Modifier.testTag("background_mode_switch"),
            )
          }

          TerminalCommandBox(
            command = previewCmd,
            label = "PRATINJAU PERINTAH TERMUX",
            onCopy = { onCopyText(previewCmd, "Perintah disalin ke clipboard.") },
            copyTestTag = "copy_preview_command_button",
          )

          Button(
            onClick = {
              focusManager.clearFocus()
              onStartProcess()
            },
            modifier = Modifier.fillMaxWidth().height(54.dp).testTag("start_process_button"),
            shape = RoundedCornerShape(14.dp),
            colors =
              ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
              ),
          ) {
            Icon(
              imageVector = Icons.Rounded.PlayArrow,
              contentDescription = null,
              modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = stringResource(id = R.string.action_start_termux),
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            )
          }
        }
      }

      // Status / Last Log Card
      item {
        val lastResult = state.lastResult
        if (lastResult != null) {
          val isSuccess = lastResult is TermuxLaunchResult.Success
          val accentColor =
            if (isSuccess) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
          val title =
            when (lastResult) {
              is TermuxLaunchResult.Success -> lastResult.title
              is TermuxLaunchResult.Error -> lastResult.title
            }
          val message =
            when (lastResult) {
              is TermuxLaunchResult.Success -> lastResult.message
              is TermuxLaunchResult.Error -> lastResult.message
            }
          val cmd =
            when (lastResult) {
              is TermuxLaunchResult.Success -> lastResult.commandPreview
              is TermuxLaunchResult.Error -> lastResult.commandPreview
            }

          StudioCard(
            borderColor = accentColor.copy(alpha = 0.55f),
            containerColor = accentColor.copy(alpha = 0.08f),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                imageVector =
                  if (isSuccess) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(22.dp),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = title,
                  style = MaterialTheme.typography.titleSmall,
                  color = accentColor,
                )
                Text(
                  text = message,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurface,
                )
              }
            }

            if (cmd.isNotBlank()) {
              TerminalCommandBox(
                command = cmd,
                label = "LOG TERAKHIR",
                onCopy = {
                  clipboard.setText(AnnotatedString(cmd))
                  onCopyText(cmd, "Log perintah disalin.")
                },
                copyTestTag = "copy_last_log_button",
              )
            }

            if (lastResult is TermuxLaunchResult.Error && lastResult.requiresPermission) {
              OutlinedButton(
                onClick = onRequestTermuxPermission,
                modifier = Modifier.testTag("fix_permission_button"),
              ) {
                Text("Minta Izin RUN_COMMAND")
              }
            }

            if (lastResult is TermuxLaunchResult.Error && lastResult.requiresTermuxInstall) {
              Button(
                onClick = onOpenFDroid,
                modifier = Modifier.testTag("open_fdroid_error_button"),
                colors =
                  ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                  ),
              ) {
                Text(stringResource(id = R.string.action_install_fdroid))
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ModeOptionRow(
  mode: AutomationMode,
  selected: Boolean,
  onClick: () -> Unit,
) {
  val bgColor by
    animateColorAsState(
      targetValue =
        if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        else MaterialTheme.colorScheme.surfaceContainerLow,
      animationSpec = spring(),
      label = "modeBg",
    )
  val borderColor by
    animateColorAsState(
      targetValue =
        if (selected) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.outlineVariant,
      animationSpec = spring(),
      label = "modeBorder",
    )

  val icon: ImageVector =
    when (mode) {
      AutomationMode.VIDEO_MP4 -> Icons.Rounded.Movie
      AutomationMode.AUDIO_MP3 -> Icons.Rounded.GraphicEq
      AutomationMode.VIDEO_SRT -> Icons.Rounded.Subtitles
      AutomationMode.TRANSCRIPT_GEMINI -> Icons.Rounded.AutoAwesome
      AutomationMode.TRANSCRIPT_OPENAI_GROQ -> Icons.Rounded.Translate
      AutomationMode.ARAB_FILM -> Icons.Rounded.Download
    }

  Surface(
    modifier =
      Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .clickable(onClick = onClick)
        .testTag("mode_option_${mode.code}"),
    shape = RoundedCornerShape(12.dp),
    color = bgColor,
    border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(
        modifier =
          Modifier.size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
              if (selected) MaterialTheme.colorScheme.primary
              else MaterialTheme.colorScheme.surfaceContainerHigh
            ),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint =
            if (selected) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(18.dp),
        )
      }

      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "${mode.code}) ${mode.title}",
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = mode.description,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      if (mode == AutomationMode.ARAB_FILM) {
        Surface(
          shape = RoundedCornerShape(6.dp),
          color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
          Text(
            text = "UTAMA",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
          )
        }
      }
    }
  }
}
