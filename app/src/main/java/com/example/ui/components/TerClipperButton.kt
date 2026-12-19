package com.example.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.termux.TerClipperLink
import com.example.termux.TerClipperResult

/**
 * Tombol penghubung ke TerClipper.
 *
 * Hanya digambar kalau path video dan subtitle-nya benar-benar diketahui.
 * Kalau TerClipper belum terpasang, tombolnya mati dan keterangannya bilang
 * terus terang, lengkap dengan langkah memasangnya. Tombol yang kelihatan
 * jalan padahal tidak membuka apa pun itu lebih buruk daripada tidak ada
 * tombol sama sekali.
 */
@Composable
fun TerClipperButton(result: TerClipperResult, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  // Diperiksa ulang tiap kartu digambar dari awal, jadi memasang TerClipper
  // lalu kembali ke sini cukup untuk menghidupkan tombolnya.
  val installed = remember(result) { TerClipperLink.isInstalled(context) }
  var failedToOpen by remember(result) { mutableStateOf(false) }

  Column(modifier = modifier.fillMaxWidth()) {
    Button(
      onClick = { failedToOpen = !TerClipperLink.open(context, result) },
      enabled = installed,
      modifier = Modifier.fillMaxWidth().height(48.dp).testTag("open_terclipper_button"),
      shape = RoundedCornerShape(12.dp),
    ) {
      Icon(
        imageVector = Icons.Rounded.ContentCut,
        contentDescription = null,
        modifier = Modifier.size(18.dp),
      )
      Spacer(modifier = Modifier.width(8.dp))
      Text(
        text = if (installed) "Buka di TerClipper" else "TerClipper belum terpasang",
        style = MaterialTheme.typography.labelLarge,
      )
    }
    if (!installed) {
      Text(
        text =
          "Hasil ini siap dijadikan klip pendek, tetapi aplikasi TerClipper-nya belum ada di " +
            "tablet ini. Pasang dulu berkas TerClipper-v1.0.0-debug.apk, buka TerClipper sekali " +
            "dan tekan Sebarkan Skrip di sana, lalu kembali ke sini. Tombolnya akan hidup sendiri, " +
            "dan video serta subtitle ini tidak perlu kamu cari lagi.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else if (failedToOpen) {
      Text(
        text =
          "TerClipper terpasang, tetapi Android menolak membukanya dari sini. Buka TerClipper " +
            "sendiri lalu tekan Cari Hasil TermuxTube di Berandanya; hasil ini tetap ada di " +
            "folder Download.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
      )
    }
  }
}

/**
 * Pemindahan ke kartu SD yang manual, atas keputusan pengguna.
 *
 * TermuxTube tidak pernah memindahkan hasil sendiri. Tombol ini hanya alat
 * bantu: skrip memeriksa SD, menyalin foldernya utuh dengan persen nyata,
 * membuktikan ukuran tiap berkas, baru menghapus aslinya.
 */
@Composable
fun MoveToSdButton(result: TerClipperResult, onMove: () -> Unit) {
  if (result.videoPath.contains("/storage/external-")) {
    Text("Folder ini sudah ada di kartu SD.", style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant)
    return
  }
  OutlinedButton(onClick = onMove, modifier = Modifier.fillMaxWidth().height(48.dp)
      .testTag("move_to_sd_button"), shape = RoundedCornerShape(12.dp)) {
    Text("Pindahkan ke kartu SD", style = MaterialTheme.typography.labelLarge)
  }
  Text("Tidak otomatis: hanya jalan kalau kamu menekan tombol ini. Foldernya disalin " +
      "utuh ke TermuxTube di kartu SD, ukurannya dibuktikan dulu, baru aslinya di " +
      "Downloads dihapus. Kalau SD tidak tersedia, alasannya ditampilkan dan tidak " +
      "ada yang dipindahkan.",
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant)
}
