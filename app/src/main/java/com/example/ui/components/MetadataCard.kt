package com.example.ui.components

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.StoredMetadata
import com.example.termux.VideoMetadata

/**
 * Judul, deskripsi, dan hashtag yang sudah disiapkan Termux.
 *
 * Semuanya teks siap salin. Aplikasi ini tidak mengunggah apa pun dan tidak
 * punya kredensial unggahan, jadi tombol bagikannya pun hanya membagikan
 * teksnya. Berkas videonya tinggal di folder Download milik Termux, di luar
 * jangkauan aplikasi ini, dan tombol yang berpura-pura bisa membagikannya
 * hanya akan gagal di tangan pengguna.
 *
 * Kegagalan tampil di kartu yang sama, di atas hasil lama yang masih bagus
 * kalau memang ada. Membuat ulang yang gagal tidak menghapus teks lama.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MetadataCard(
  metadata: StoredMetadata,
  jobRunning: Boolean,
  onSelectTitle: (Int) -> Unit,
  onRegenerate: (String) -> Unit,
  onResend: (String) -> Unit,
  onDismissFailure: () -> Unit,
  onCopyText: (String, String) -> Unit,
  onNotice: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val result = metadata.result
  val failure = metadata.failure
  if (result == null && failure == null) return

  StudioCard(modifier = modifier.testTag("metadata_card")) {
    SectionHeader(title = "Judul, Deskripsi & Hashtag", icon = Icons.Rounded.AutoAwesome)

    if (failure != null) {
      MetadataFailureSection(
        failure = failure,
        hasOlderResult = result != null,
        jobRunning = jobRunning,
        onRegenerate = { onRegenerate(failure.sourceUrl) },
        onResend = { onResend(failure.sourceUrl) },
        onDismiss = onDismissFailure,
      )
    }

    if (result != null) {
      if (failure != null) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (result.originalTitle.isNotBlank()) {
          Text(
            text = "Untuk: ${result.originalTitle}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        val facts = result.factsLine()
        if (facts.isNotBlank()) {
          Text(
            text = facts,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }

      result.warnings.forEach { warning ->
        Surface(shape = RoundedCornerShape(16.dp),
          color = com.example.ui.components.Ter.Amber.copy(alpha = 0.12f),
          border = BorderStroke(1.dp, com.example.ui.components.Ter.Amber.copy(alpha = 0.6f))) {
          Text(warning, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(12.dp).testTag("metadata_warning"))
        }
      }
      if (result.videoFile.isNotBlank() || result.folderName.isNotBlank()) {
        Text(
          listOf(result.folderName, result.videoFile, result.subtitleFile)
            .filter { it.isNotBlank() }.joinToString(" • "),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant)
      }

      // Tiga judul, satu yang dipilih. Judul terpilih itulah yang ikut
      // tersalin di "Salin semua" dan di teks yang dibagikan.
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "Pilih satu judul",
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
        result.titles.forEachIndexed { index, title ->
          val isSelected = index == metadata.selectedTitleIndex
          Surface(
            modifier =
              Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { onSelectTitle(index) }
                .testTag("metadata_title_$index"),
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
            Row(
              modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = if (isSelected) "Judul terpilih" else null,
                tint =
                  if (isSelected) MaterialTheme.colorScheme.primary
                  else MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.size(18.dp),
              )
              Column(modifier = Modifier.weight(1f)) {
                SelectionContainer {
                  Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface,
                  )
                }
                Text(
                  text = "${title.length} karakter",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              IconButton(
                onClick = { onCopyText(title, "Judul disalin.") },
                modifier = Modifier.testTag("copy_metadata_title_$index"),
              ) {
                Icon(
                  imageVector = Icons.Rounded.ContentCopy,
                  contentDescription = "Salin judul ini",
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }
      }

      MetadataTextSection(
        title = "Deskripsi",
        text = result.description,
        copyTestTag = "copy_metadata_description",
        onCopy = { onCopyText(result.description, "Deskripsi disalin.") },
      )

      if (result.hashtags.isNotEmpty()) {
        MetadataTextSection(
          title = "Hashtag",
          text = result.hashtagsText,
          copyTestTag = "copy_metadata_hashtags",
          onCopy = { onCopyText(result.hashtagsText, "Hashtag disalin.") },
        )
      }

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = {
            onCopyText(
              result.fullText(metadata.selectedTitleIndex),
              "Judul pilihanmu, deskripsi, dan hashtag disalin semua.",
            )
          },
          colors =
            ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.primary,
              contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
          modifier = Modifier.testTag("copy_metadata_all"),
        ) {
          Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
          Text("  Salin semua")
        }
        OutlinedButton(
          onClick = {
            val text = result.fullText(metadata.selectedTitleIndex)
            val sendIntent =
              Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, result.titleAt(metadata.selectedTitleIndex))
                putExtra(Intent.EXTRA_TEXT, text)
              }
            try {
              context.startActivity(Intent.createChooser(sendIntent, "Bagikan judul dan deskripsi"))
            } catch (_: Exception) {
              onNotice("Tidak ada aplikasi yang bisa menerima teks ini. Pakai \"Salin semua\" saja.")
            }
          },
          modifier = Modifier.testTag("share_metadata_text"),
        ) {
          Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
          Text("  Bagikan teks")
        }
        OutlinedButton(
          onClick = { onRegenerate(result.sourceUrl) },
          enabled = !jobRunning && result.sourceUrl.isNotBlank(),
          modifier = Modifier.testTag("regenerate_metadata"),
        ) {
          Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
          Text("  Buat ulang metadata")
        }
        OutlinedButton(
          onClick = { onResend(result.sourceUrl) },
          enabled = !jobRunning && result.sourceUrl.isNotBlank(),
          modifier = Modifier.testTag("resend_metadata"),
        ) {
          Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
          Text("  Ambil ulang dari Termux")
        }
      }

      Text(
        text =
          "Yang dibagikan hanya teksnya. Berkas videonya ada di folder Download dan " +
            "aplikasi ini tidak bisa menjangkaunya, jadi unggah videonya lewat aplikasi " +
            "YouTube lalu tempel teks ini di sana. \"Buat ulang\" memanggil AI sekali dari " +
            "subtitle yang sudah ada; \"Ambil ulang\" hanya mengambil simpanan Termux dan " +
            "tidak memakai kuota.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (result.metadataTxtPath.isNotBlank()) {
        Text(
          text = "Salinannya juga tersimpan di Termux: ${result.metadataTxtPath}",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      if (jobRunning) {
        Text(
          text = "Tombol buat ulang dan ambil ulang menunggu job yang sedang berjalan selesai.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MetadataFailureSection(
  failure: VideoMetadata,
  hasOlderResult: Boolean,
  jobRunning: Boolean,
  onRegenerate: () -> Unit,
  onResend: () -> Unit,
  onDismiss: () -> Unit,
) {
  val accent = MaterialTheme.colorScheme.error
  Surface(
    modifier = Modifier.fillMaxWidth().testTag("metadata_failure"),
    shape = RoundedCornerShape(12.dp),
    color = accent.copy(alpha = 0.08f),
    border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
  ) {
    Column(
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
        Text(
          text = "Metadatanya belum berhasil dibuat",
          style = MaterialTheme.typography.titleSmall,
          color = accent,
        )
      }
      SelectionContainer {
        Text(
          text =
            failure.error.ifBlank {
              "Skrip Termux mengabarkan metadatanya gagal, tanpa menyebut sebabnya. " +
                "Lihat terminal Termux untuk rinciannya."
            },
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
      Text(
        text =
          if (hasOlderResult) {
            "Film dan subtitlenya tidak terpengaruh, dan teks lama di bawah ini masih bagus dipakai."
          } else {
            "Film dan subtitlenya tidak terpengaruh. Metadatanya bisa dibuat lagi dari subtitle yang sudah ada, tanpa mengunduh ulang."
          },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = onRegenerate,
          enabled = !jobRunning && failure.sourceUrl.isNotBlank(),
          modifier = Modifier.testTag("retry_metadata"),
        ) {
          Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
          Text("  Buat ulang metadata")
        }
        OutlinedButton(
          onClick = onResend,
          enabled = !jobRunning && failure.sourceUrl.isNotBlank(),
          modifier = Modifier.testTag("resend_metadata_after_failure"),
        ) {
          Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
          Text("  Ambil ulang dari Termux")
        }
        TextButton(onClick = onDismiss, modifier = Modifier.testTag("dismiss_metadata_failure")) {
          Text("Tutup pesan ini")
        }
      }
      if (jobRunning) {
        Text(
          text = "Tunggu job yang sedang berjalan selesai dulu, baru coba lagi.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun MetadataTextSection(
  title: String,
  text: String,
  copyTestTag: String,
  onCopy: () -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
      )
      TextButton(onClick = onCopy, modifier = Modifier.testTag(copyTestTag)) {
        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
        Text("  Salin")
      }
    }
    Surface(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(12.dp),
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
      SelectionContainer {
        Text(
          text = text,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.padding(12.dp),
        )
      }
    }
  }
}
