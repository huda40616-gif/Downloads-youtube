package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.TermuxStatus
import com.example.model.UserSettings
import com.example.termux.TermuxRunner
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.components.TerminalCommandBox
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
  settings: UserSettings,
  termuxStatus: TermuxStatus,
  onSaveSettings: (UserSettings) -> Unit,
  onSaveAndSyncBashrc: (UserSettings) -> Unit,
  onCheckFont: (String) -> Unit,
  onRequestPermission: () -> Unit,
  onOpenAppInfo: () -> Unit,
  onOpenTermux: () -> Unit,
  onCopyText: (String, String) -> Unit,
  contentPadding: PaddingValues = PaddingValues(0.dp),
) {
  var geminiKey by remember { mutableStateOf(settings.geminiApiKey) }
  var openaiKey by remember { mutableStateOf(settings.openaiApiKey) }
  var groqKey by remember { mutableStateOf(settings.groqApiKey) }
  var batchSlider by remember { mutableFloatStateOf(settings.batchSize.toFloat()) }
  var fontName by remember { mutableStateOf(settings.subtitleFont) }

  LaunchedEffect(settings) {
    geminiKey = settings.geminiApiKey
    openaiKey = settings.openaiApiKey
    groqKey = settings.groqApiKey
    batchSlider = settings.batchSize.toFloat()
    fontName = settings.subtitleFont
  }

  val draftSettings =
    settings.copy(
      geminiApiKey = geminiKey.trim(),
      openaiApiKey = openaiKey.trim(),
      groqApiKey = groqKey.trim(),
      batchSize = batchSlider.roundToInt().coerceIn(10, 200),
      subtitleFont = fontName.trim().ifEmpty { "Montserrat Medium" },
    )

  Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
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
      item {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            text = "Pengaturan & API Key",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
          )
          Text(
            text = "Terenkripsi lokal via Android Keystore (AES-256-GCM) & siap sinkron ke ~/.bashrc",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      // API Keys Card
      item {
        StudioCard {
          SectionHeader(
            title = "API Key Provider AI",
            icon = Icons.Rounded.Key,
            trailing = {
              Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  Icon(
                    imageVector = Icons.Rounded.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(12.dp),
                  )
                  Text(
                    text = "AES-GCM",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                  )
                }
              }
            },
          )

          SecretApiKeyField(
            label = "GEMINI_API_KEY",
            value = geminiKey,
            onValueChange = { geminiKey = it },
            placeholder = "AIza...",
            testTag = "gemini_api_key_input",
          )

          SecretApiKeyField(
            label = "OPENAI_API_KEY",
            value = openaiKey,
            onValueChange = { openaiKey = it },
            placeholder = "sk-...",
            testTag = "openai_api_key_input",
          )

          SecretApiKeyField(
            label = "GROQ_API_KEY",
            value = groqKey,
            onValueChange = { groqKey = it },
            placeholder = "gsk_...",
            testTag = "groq_api_key_input",
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedButton(
              onClick = { onSaveSettings(draftSettings) },
              modifier = Modifier.weight(1f).height(48.dp).testTag("save_settings_button"),
              shape = RoundedCornerShape(12.dp),
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
              Icon(
                imageVector = Icons.Rounded.Save,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text("Simpan", maxLines = 1)
            }

            Button(
              onClick = { onSaveAndSyncBashrc(draftSettings) },
              modifier = Modifier.weight(1.4f).height(48.dp).testTag("sync_bashrc_button"),
              shape = RoundedCornerShape(12.dp),
              colors =
                ButtonDefaults.buttonColors(
                  containerColor = MaterialTheme.colorScheme.primary,
                  contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
              Icon(
                imageVector = Icons.Rounded.Sync,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                text = "Sinkron ~/.bashrc",
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
              )
            }
          }

          Text(
            text =
              "API key dikirim ke Termux secara ter-encode Base64 dan ditulis aman memakai single-quote escaping ke ~/.bashrc.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      // Pipeline Defaults (BATCH_SIZE & Font)
      item {
        StudioCard {
          SectionHeader(
            title = "Parameter Translasi & Subtitle",
            icon = Icons.Rounded.Tune,
          )

          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "BATCH_SIZE (Blok SRT per Request AI)",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Text(
                text = "${batchSlider.roundToInt()} blok",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
              )
            }

            Slider(
              value = batchSlider,
              onValueChange = { batchSlider = it },
              valueRange = 20f..160f,
              steps = 13,
              colors =
                SliderDefaults.colors(
                  thumbColor = MaterialTheme.colorScheme.primary,
                  activeTrackColor = MaterialTheme.colorScheme.primary,
                ),
              modifier = Modifier.testTag("batch_size_slider"),
            )

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              listOf(40, 60, 80, 100, 120).forEach { preset ->
                val selected = batchSlider.roundToInt() == preset
                FilterChip(
                  selected = selected,
                  onClick = { batchSlider = preset.toFloat() },
                  label = { Text("$preset", fontFamily = JetBrainsMonoFontFamily) },
                  colors =
                    FilterChipDefaults.filterChipColors(
                      selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                      selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                  modifier = Modifier.testTag("batch_chip_$preset"),
                )
              }
            }

            Text(
              text = "Sliding window context aktif otomatis: 3 blok sebelum & 3 blok sesudah sebagai referensi.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          Spacer(modifier = Modifier.height(4.dp))

          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.FontDownload,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(16.dp),
              )
              Text(
                text = "Font Subtitle di ~/fonts/",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
              )
            }

            OutlinedTextField(
              value = fontName,
              onValueChange = { fontName = it },
              modifier = Modifier.fillMaxWidth().testTag("subtitle_font_input"),
              label = { Text("Nama Font (libass / ~/fonts/)") },
              singleLine = true,
              textStyle =
                MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
              shape = RoundedCornerShape(12.dp),
              colors =
                OutlinedTextFieldDefaults.colors(
                  focusedBorderColor = MaterialTheme.colorScheme.secondary,
                  unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                  focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                  unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                ),
            )

            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              listOf("Montserrat Medium", "Netflix Sans", "Proxima Nova", "Plus Jakarta Sans").forEach { presetFont ->
                FilterChip(
                  selected = fontName.equals(presetFont, ignoreCase = true),
                  onClick = { fontName = presetFont },
                  label = { Text(presetFont, style = MaterialTheme.typography.labelMedium) },
                  colors =
                    FilterChipDefaults.filterChipColors(
                      selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                      selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ),
                )
              }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedButton(
                onClick = { onCheckFont(draftSettings.subtitleFont) },
                modifier = Modifier.testTag("check_font_button"),
                shape = RoundedCornerShape(10.dp),
              ) {
                Text("Cek Font di Termux")
              }
              OutlinedButton(
                onClick = { onSaveSettings(draftSettings) },
                modifier = Modifier.testTag("save_pipeline_defaults_button"),
                shape = RoundedCornerShape(10.dp),
              ) {
                Text("Simpan Default")
              }
            }
          }
        }
      }

      // allow-external-apps = true Guide
      item {
        StudioCard(borderColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)) {
          SectionHeader(
            title = "Aktifkan allow-external-apps = true",
            icon = Icons.Rounded.AdminPanelSettings,
          )

          Text(
            text =
              "Agar Termux mengizinkan aplikasi Android menjalankan perintah melalui RUN_COMMAND, jalankan perintah ini satu kali di Termux:",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          TerminalCommandBox(
            command = TermuxRunner.ALLOW_EXTERNAL_CMD,
            label = "~/.TERMUX/TERMUX.PROPERTIES",
            onCopy = {
              onCopyText(
                TermuxRunner.ALLOW_EXTERNAL_CMD,
                "Perintah allow-external-apps disalin.",
              )
            },
            copyTestTag = "copy_allow_external_button",
          )

          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
              text = "1. Pastikan Termux dipasang dari F-Droid (bukan Play Store).",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
              text = "2. Tempel perintah di atas ke terminal Termux lalu tekan Enter.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
              text = "3. Berikan izin 'Run commands in Termux environment' di Info Aplikasi TermuxTube.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
        }
      }

      // Termux Diagnostics Card
      item {
        StudioCard {
          SectionHeader(title = "Status Integrasi Termux")

          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DiagnosticRow(
              label = "Termux (com.termux)",
              ok = termuxStatus.isTermuxInstalled,
              value =
                if (termuxStatus.isTermuxInstalled) "Terpasang (${termuxStatus.termuxVersion ?: "OK"})"
                else "Belum terpasang",
            )
            DiagnosticRow(
              label = "Termux:API (com.termux.api)",
              ok = termuxStatus.isTermuxApiInstalled,
              value = if (termuxStatus.isTermuxApiInstalled) "Terpasang" else "Opsional (notifikasi)",
            )
            DiagnosticRow(
              label = "Izin RUN_COMMAND",
              ok = termuxStatus.hasRunCommandPermission,
              value = if (termuxStatus.hasRunCommandPermission) "Diizinkan" else "Belum diizinkan",
            )
          }

          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            if (!termuxStatus.hasRunCommandPermission) {
              OutlinedButton(
                onClick = onRequestPermission,
                modifier = Modifier.testTag("settings_request_permission_button"),
              ) {
                Text(stringResource(id = R.string.action_grant_permission))
              }
            }
            OutlinedButton(
              onClick = onOpenAppInfo,
              modifier = Modifier.testTag("open_app_info_button"),
            ) {
              Text("Info Aplikasi")
            }
            if (termuxStatus.isTermuxInstalled) {
              OutlinedButton(
                onClick = onOpenTermux,
                modifier = Modifier.testTag("open_termux_app_button"),
              ) {
                Icon(
                  imageVector = Icons.Rounded.OpenInNew,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Buka Termux")
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SecretApiKeyField(
  label: String,
  value: String,
  onValueChange: (String) -> Unit,
  placeholder: String,
  testTag: String,
) {
  var visible by remember { mutableStateOf(false) }
  OutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    modifier = Modifier.fillMaxWidth().testTag(testTag),
    label = {
      Text(
        text = label,
        fontFamily = JetBrainsMonoFontFamily,
        style = MaterialTheme.typography.labelSmall,
      )
    },
    placeholder = { Text(placeholder) },
    singleLine = true,
    visualTransformation =
      if (visible) VisualTransformation.None else PasswordVisualTransformation(),
    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
    trailingIcon = {
      IconButton(onClick = { visible = !visible }) {
        Icon(
          imageVector = if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
          contentDescription = if (visible) "Sembunyikan key" else "Tampilkan key",
        )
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
}

@Composable
private fun DiagnosticRow(
  label: String,
  ok: Boolean,
  value: String,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.weight(1f),
    )
    StatusPill(
      label = value,
      active = ok,
      inactiveColor = MaterialTheme.colorScheme.secondary,
    )
  }
}
