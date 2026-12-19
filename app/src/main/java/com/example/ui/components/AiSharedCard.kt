package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.termux.AiShared

/**
 * Penyedia AI bersama, ditampilkan, bukan dipilih.
 *
 * Sakelar di TerIntegrasi menulis konfigurasi bersama dan ter_ai.py di
 * Termux menyelesaikannya; kartu ini cuma menunjukkan hasil bacaan
 * terakhir. Pilihan lokal kedua di TermuxTube hanya akan diam-diam
 * mengalahkan sakelar itu, persis kerusakan yang kontrak keluarga tutup.
 */
@Composable
fun AiSharedCard(
  ai: AiShared?,
  onReadSwitch: () -> Unit,
  onOpenTerIntegrasi: () -> Unit,
  trailingText: String = "",
) {
  StudioCard {
    SectionHeader(
      title = "Penyedia AI Bersama",
      icon = Icons.Rounded.AutoAwesome,
      trailing = if (trailingText.isBlank()) null else {
        { Text(trailingText, style = MaterialTheme.typography.labelSmall,
               color = MaterialTheme.colorScheme.tertiary) }
      },
    )
    if (ai == null) {
      Text("Penyedia bersama belum terbaca",
           style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
           color = MaterialTheme.colorScheme.onSurface)
      Text(
        "Sebarkan skrip dulu, lalu tekan Baca sakelar. Termux yang " +
          "menyebut penyedia dan model yang benar-benar akan dipakai, jadi " +
          "layar ini tidak perlu menebak bawaannya. Pekerjaan tetap jalan " +
          "tanpa bacaan ini; skripnya selalu membaca sakelar yang paling baru.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
      Text("${ai.providerName} · ${ai.model}",
           style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
           color = MaterialTheme.colorScheme.onSurface,
           modifier = Modifier.testTag("ai_shared_provider"))
      Text(
        when {
          ai.source == "konfigurasi" ->
            "Ini pilihan sakelar penyedia AI di TerIntegrasi, dan " +
              "terjemahan maupun metadata berikutnya memakainya apa adanya."
          ai.configExists ->
            "Konfigurasi bersama ada, tetapi belum menyebut penyedia utama " +
              "yang dikenal, jadi modul bersama memakai bawaannya."
          else ->
            "Sakelar TerIntegrasi belum pernah menulis konfigurasi bersama, " +
              "jadi modul bersama memakai bawaannya, sama seperti sebelum " +
              "sakelar itu ada."
        } + if (ai.fallbackModel.isNotBlank()) {
          " Kalau servernya bermasalah, model cadangan ${ai.fallbackModel} " +
            "di penyedia yang sama yang dicoba."
        } else "",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(
        when (ai.keyPresent) {
          true -> "Key ${ai.providerName} ada di Termux."
          false -> "Key ${ai.providerName} belum ada di Termux, jadi AI belum " +
            "bisa jalan. Isi key itu di Pengaturan lalu sinkronkan, atau " +
            "pindah penyedia lewat sakelar TerIntegrasi."
          null -> "Ada tidaknya key belum ikut terbaca; baca sakelarnya lagi."
        } + if (ai.moduleVersion.isNotBlank()) " Modul bersama ter_ai.py ${ai.moduleVersion}." else "",
        style = MaterialTheme.typography.bodySmall,
        color = if (ai.keyPresent == false) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text(
      "Mau ganti penyedia? Tempatnya satu: sakelar penyedia AI di " +
        "TerIntegrasi. Gemini bawaannya, OpenRouter pilihan sadar, satu key " +
        "per penyedia. Kalau penyedia aktif kena limit, pekerjaan berhenti " +
        "dengan pilihanmu, tunggu atau pindah lewat sakelar itu; tidak ada " +
        "pindah diam-diam dan tidak ada rotasi key.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedButton(onClick = onReadSwitch,
                     modifier = Modifier.weight(1f).height(48.dp).testTag("read_ai_switch_button"),
                     shape = RoundedCornerShape(12.dp)) {
        Text("Baca sakelar", maxLines = 1)
      }
      OutlinedButton(onClick = onOpenTerIntegrasi,
                     modifier = Modifier.weight(1f).height(48.dp).testTag("open_terintegrasi_button"),
                     shape = RoundedCornerShape(12.dp)) {
        Text("Buka TerIntegrasi", maxLines = 1)
      }
    }
  }
}
