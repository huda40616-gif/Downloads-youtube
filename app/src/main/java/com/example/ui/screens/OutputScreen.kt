package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.JobRecord
import com.example.model.JobStatus
import com.example.termux.TermuxBackendScript
import com.example.termux.TermuxScripts
import com.example.termux.TerClipperLink
import com.example.ui.components.SectionHeader
import com.example.ui.components.TerClipperButton
import com.example.ui.components.MoveToSdButton
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OutputScreen(
  jobHistory: List<JobRecord>,
  onOpenDownloads: () -> Unit,
  onCleanTempFolder: () -> Unit,
  onDeployScripts: () -> Unit,
  onRerunJob: (JobRecord) -> Unit,
  onClearHistory: () -> Unit,
  onCopyText: (String, String) -> Unit,
  onMoveToSd: (String, com.example.termux.TerClipperResult) -> Unit = { _, _ -> },
  onResendResult: (JobRecord) -> Unit = {},
  contentPadding: PaddingValues = PaddingValues(0.dp),
) {
  var showCleanDialog by remember { mutableStateOf(false) }
  var showClearDialog by remember { mutableStateOf(false) }
  var expandedScript by remember { mutableStateOf<String?>(null) }
  val context = LocalContext.current
  // Skrip tinggal di assets sebagai berkas asli. Kalau satu berkas tidak
  // terbaca, layar ini mengaku, bukan jatuh.
  val backendScripts = remember { runCatching { TermuxScripts.loadAll(context) } }

  if (showCleanDialog) {
    AlertDialog(
      onDismissRequest = { showCleanDialog = false },
      containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
      title = { Text("Bersihkan Job yang Sudah Selesai?") },
      text = {
        Text(
          "Hanya folder job yang punya done.json, tanda job itu benar-benar selesai, yang dihapus dari ~/.yt_automation_tmp. Job yang belum selesai sengaja disimpan, karena video dan checkpoint terjemahannya membuat job itu bisa dilanjutkan alih-alih diulang dari nol. Hasil akhir di folder Download tidak disentuh. Kalau kamu memang yakin ingin membuang job yang belum selesai, hapus foldernya sendiri di Termux."
        )
      },
      confirmButton = {
        Button(
          onClick = {
            showCleanDialog = false
            onCleanTempFolder()
          },
          colors =
            ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.error,
              contentColor = MaterialTheme.colorScheme.onError,
            ),
          modifier = Modifier.testTag("confirm_clean_tmp_button"),
        ) {
          Text("Bersihkan")
        }
      },
      dismissButton = {
        TextButton(onClick = { showCleanDialog = false }) { Text("Batal") }
      },
    )
  }

  if (showClearDialog) {
    AlertDialog(
      onDismissRequest = { showClearDialog = false },
      title = { Text("Hapus riwayat job?") },
      text = { Text("Riwayat di aplikasi ini dihapus, termasuk path hasil dan persen keberhasilan. Berkas film di Downloads atau kartu SD tidak disentuh.") },
      confirmButton = { Button(onClick = { showClearDialog = false; onClearHistory() }) { Text("Hapus riwayat") } },
      dismissButton = { TextButton(onClick = { showClearDialog = false }) { Text("Batal") } },
    )
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val columns = com.example.ui.components.terColumns(maxWidth, maxHeight)
    LazyVerticalStaggeredGrid(
      columns = StaggeredGridCells.Fixed(columns),
      horizontalArrangement = Arrangement.spacedBy(16.dp),
      modifier = Modifier.fillMaxSize(),
      contentPadding =
        PaddingValues(
          start = 20.dp,
          end = 20.dp,
          top = contentPadding.calculateTopPadding() + 12.dp,
          bottom = contentPadding.calculateBottomPadding() + 28.dp,
        ),
      verticalItemSpacing = 16.dp,
    ) {
      item(span = StaggeredGridItemSpan.FullLine) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            text = "Output & Skrip Backend",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
          )
          Text(
            text = "Folder Download, job di Termux, skrip beserta modul bersama dan font, dan riwayat job",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      item { com.example.ui.components.SuccessRingCard(com.example.model.SuccessStats.from(jobHistory)) }

      // Downloads Folder Access Card
      item {
        StudioCard {
          SectionHeader(
            title = "Folder Hasil (Download)",
            icon = Icons.Rounded.FolderOpen,
          )

          Text(
            text = "Hasil baru selalu selesai di folder per videonya sendiri di Downloads. Memindahkannya ke kartu SD tetap keputusanmu lewat tombol di kartu filmnya, jadi SD yang tidak terpasang tidak pernah menggagalkan unduhan. Hasil lama tidak dipindahkan sendiri.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            listOf(".mkv", ".mp4", ".mp3", ".srt", ".id.srt", ".id.ass").forEach { ext ->
              Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
              ) {
                Text(
                  text = ext,
                  fontFamily = JetBrainsMonoFontFamily,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
              }
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Button(
              onClick = onOpenDownloads,
              modifier = Modifier.weight(1f).height(48.dp).testTag("open_downloads_button"),
              shape = RoundedCornerShape(12.dp),
              colors =
                ButtonDefaults.buttonColors(
                  containerColor = MaterialTheme.colorScheme.primary,
                  contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
              Icon(
                imageVector = Icons.Rounded.FolderOpen,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                text = "Buka Download",
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
              )
            }

          }
        }
      }

      // Clean Temp Folder Card
      item {
        StudioCard(
          borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.35f),
        ) {
          SectionHeader(
            title = "Folder Sementara Termux",
            icon = Icons.Rounded.DeleteSweep,
          )
          Text(
            text =
              "Tiap job punya folder sendiri di ~/.yt_automation_tmp, diberi nama dari ID videonya. Tombol ini hanya menghapus job yang sudah selesai; job yang belum selesai tetap bisa dilanjutkan.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          OutlinedButton(
            onClick = { showCleanDialog = true },
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("clean_tmp_button"),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
          ) {
            Icon(
              imageVector = Icons.Rounded.DeleteSweep,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.error,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = stringResource(id = R.string.action_clean_tmp),
              color = MaterialTheme.colorScheme.error,
              style = MaterialTheme.typography.labelLarge,
            )
          }
        }
      }

      // Backend Scripts Inspector & Deployer
      item {
        StudioCard {
          SectionHeader(
            title = "Skrip Backend Termux (~/bin/)",
            icon = Icons.Rounded.Code,
          )
          Text(
            text =
              "Enam skrip versi ${TermuxScripts.SCRIPTS_VERSION} dari assets aplikasi, plus font Montserrat ke ~/fonts/. Termux memeriksa versi yang sudah ada dulu: skrip tablet yang lebih baru tidak ditimpa, dan berkas lama selalu dicadangkan dengan stempel waktu.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          Button(
            onClick = onDeployScripts,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("deploy_all_scripts_button"),
            shape = RoundedCornerShape(12.dp),
            colors =
              ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary,
              ),
          ) {
            Icon(
              imageVector = Icons.Rounded.UploadFile,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = stringResource(id = R.string.action_deploy_scripts),
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            )
          }

          val scriptsError = backendScripts.exceptionOrNull()
          if (scriptsError != null) {
            Text(
              text = "Skrip di assets aplikasi tidak terbaca (${scriptsError.localizedMessage ?: scriptsError.javaClass.simpleName}). Deploy akan menolak jalan sampai aplikasinya diperbaiki.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
            )
          }

          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            backendScripts.getOrDefault(emptyList()).forEach { script ->
              ScriptInspectorItem(
                script = script,
                expanded = expandedScript == script.fileName,
                onToggle = {
                  expandedScript =
                    if (expandedScript == script.fileName) null else script.fileName
                },
                onCopy = {
                  onCopyText(script.content, "Kode ${script.fileName} disalin.")
                },
              )
            }
          }
        }
      }

      // Job History Header
      item(span = StaggeredGridItemSpan.FullLine) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.History,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = "Riwayat Job (${jobHistory.size})",
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onBackground,
            )
          }
          if (jobHistory.isNotEmpty()) {
            TextButton(
              onClick = { showClearDialog = true },
              modifier = Modifier.testTag("clear_history_button"),
            ) {
              Text("Hapus Semua", color = MaterialTheme.colorScheme.error)
            }
          }
        }
      }

      if (jobHistory.isEmpty()) {
        item {
          StudioCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(
              modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.History,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp),
              )
              Text(
                text = "Belum ada job yang dijalankan",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Text(
                text = "Jalankan satu film dari Beranda. Statusnya di sini datang dari kabar Termux, bukan dari intent yang terkirim.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      } else {
        items(jobHistory, key = { it.id }) { record ->
          JobHistoryCard(
            record = record,
            onRerun = { onRerunJob(record) },
            onMoveToSd = onMoveToSd,
            onResendResult = { onResendResult(record) },
            onCopy = {
              onCopyText(record.commandPreview, "Perintah job disalin.")
            },
          )
        }
      }
    }
  }
}

@Composable
private fun ScriptInspectorItem(
  script: TermuxBackendScript,
  expanded: Boolean,
  onToggle: () -> Unit,
  onCopy: () -> Unit,
) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)
            .testTag("script_item_${script.fileName}"),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = script.remotePath,
              fontFamily = JetBrainsMonoFontFamily,
              style = MaterialTheme.typography.titleSmall,
              color = MaterialTheme.colorScheme.primary,
            )
            Surface(
              shape = RoundedCornerShape(4.dp),
              color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
              Text(
                text = script.language,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
              )
            }
          }
          Text(
            text = script.summary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = "${if (script.fileName == "ter_ai.py") "TER_AI_VERSION" else "TT_SCRIPTS_VERSION"} ${script.version ?: "tidak ada penanda"}",
            fontFamily = JetBrainsMonoFontFamily,
            style = MaterialTheme.typography.labelSmall,
            color =
              if (script.version == null) MaterialTheme.colorScheme.error
              else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(onClick = onCopy) {
          Icon(
            imageVector = Icons.Rounded.ContentCopy,
            contentDescription = "Salin ${script.fileName}",
            modifier = Modifier.size(18.dp),
          )
        }
        IconButton(onClick = onToggle) {
          Icon(
            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
            contentDescription = if (expanded) "Tutup kode" else "Lihat kode",
          )
        }
      }

      AnimatedVisibility(visible = expanded) {
        Surface(
          modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
          shape = RoundedCornerShape(10.dp),
          color = MaterialTheme.colorScheme.surfaceContainerLowest,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
          Box(
            modifier =
              Modifier.fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(12.dp),
          ) {
            Text(
              text = script.content.lines().take(65).joinToString("\n") +
                if (script.content.lines().size > 65) {
                  "\n\n# ... (${script.content.lines().size} baris total — gunakan tombol Salin atau Deploy)"
                } else {
                  ""
                },
              fontFamily = JetBrainsMonoFontFamily,
              fontSize = 11.sp,
              lineHeight = 16.sp,
              color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun JobHistoryCard(
  record: JobRecord,
  onRerun: () -> Unit,
  onCopy: () -> Unit,
  onMoveToSd: (String, com.example.termux.TerClipperResult) -> Unit = { _, _ -> },
  onResendResult: () -> Unit = {},
) {
  val formattedTime =
    remember(record.timestampMillis) {
      SimpleDateFormat("dd MMM • HH:mm", Locale.getDefault()).format(Date(record.timestampMillis))
    }

  StudioCard(
    containerColor = MaterialTheme.colorScheme.surfaceContainer,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = record.title,
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = formattedTime,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      StatusPill(
        label = JobStatus.label(record.status),
        active = record.status != JobStatus.FAILED,
        activeColor =
          when (record.status) {
            JobStatus.DONE -> MaterialTheme.colorScheme.primary
            JobStatus.RUNNING -> MaterialTheme.colorScheme.tertiary
            else -> MaterialTheme.colorScheme.secondary
          },
      )
    }

    Text(
      text = record.url,
      fontFamily = JetBrainsMonoFontFamily,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.tertiary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )

    Text(
      text =
        buildString {
          append(listOf(record.providerId, record.model, record.subLang).filter { it.isNotBlank() }.joinToString(" • "))
          if (record.modeCode == 6) append(" • ${record.outputModeId} • ${record.maxHeight}p")
        },
      fontFamily = JetBrainsMonoFontFamily,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = record.message,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f).padding(end = 8.dp),
      )

      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onCopy) {
          Icon(
            imageVector = Icons.Rounded.ContentCopy,
            contentDescription = "Salin perintah",
            modifier = Modifier.size(18.dp),
          )
        }
        IconButton(
          onClick = onRerun,
          modifier = Modifier.clip(RoundedCornerShape(8.dp)),
        ) {
          Icon(
            imageVector = Icons.Rounded.Replay,
            contentDescription = "Jalankan ulang",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
          )
        }
      }
    }
 
    val clipResult =
      TerClipperLink.fromStored(record.resultVideoPath, record.resultSubtitlePath, record.resultTitle)
    if (record.status == JobStatus.DONE && clipResult != null) {
      TerClipperButton(result = clipResult)
      MoveToSdButton(result = clipResult) { onMoveToSd(record.id, clipResult) }
    } else if (record.status == JobStatus.DONE && record.modeCode == 6) {
      Text(
        text =
          "Aplikasi belum tahu path berkas persisnya — kabar selesainya mungkin " +
            "hilang, atau hasil ini dari versi lama. Pathnya tidak ditebak: " +
            "tombol di bawah memintanya lagi dari done.json di Termux, tanpa " +
            "mengunduh filmnya lagi.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      OutlinedButton(
        onClick = onResendResult,
        modifier = Modifier.fillMaxWidth().height(56.dp).testTag("resend_result_button"),
        shape = RoundedCornerShape(20.dp),
      ) { Text("Minta ulang path hasil") }
    }
  }
}
