package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.SuccessStats

/**
 * Sistem desain bersama keluarga Ter, diputuskan 19 Desember 2026 dari
 * gambar acuan ulil dan dipakai persis sama di TermuxTube, TerClipper, dan
 * TerUpload. Jangan ditafsir ulang per aplikasi: latar hijau sangat gelap
 * dengan cahaya lembut, kartu kaca, satu gradasi limau ke toska untuk
 * pilihan aktif, tombol utama, cincin persen, dan penanda navigasi.
 * Gradasi tidak untuk teks panjang, dan warna status tidak pernah
 * menggantikan kata.
 */
object Ter {
  val Bg = Color(0xFF07130E)
  val Card = Color(0xD116241D) // #16241D, alpha sekitar 82%
  val CardSmall = Color(0xEB0E1C15)
  val Border = Color(0xFF2E4A3C)
  val Lime = Color(0xFFC6F432)
  val Teal = Color(0xFF2DD4C4)
  val Text = Color(0xFFF2F7F3)
  val Muted = Color(0xFFA8BDB0)
  val Dim = Color(0xFF72887B)
  val Green = Color(0xFF7EE787)
  val Amber = Color(0xFFF2C94C)
  val Red = Color(0xFFFF7A6B)
  val RedChip = Color(0xDC3A1712)
  val OnGradient = Color(0xFF07130E)
  val Gradient = Brush.horizontalGradient(listOf(Lime, Teal))
}

/**
 * Kolom untuk Samsung Tab A9+ 5G 1920x1200. Landscape isi 2-3 kolom di
 * samping rel kiri, portrait satu-dua kolom di atas navigasi bawah
 * mengambang. Layar sempit tetap satu kolom, bukan tata letak tablet yang
 * dipaksa menyusut.
 */
fun terColumns(width: Dp, height: Dp): Int = when {
  width > height && width >= 1180.dp -> 3
  width > height && width >= 700.dp -> 2
  width >= 760.dp -> 2
  else -> 1
}

/** Latar #07130E dengan cahaya hijau radial halus di kanan atas dan kiri bawah. */
@Composable
fun TerBackground(modifier: Modifier = Modifier) {
  Canvas(modifier.fillMaxSize()) {
    drawRect(Ter.Bg)
    val r = maxOf(size.width, size.height) * 0.72f
    drawRect(Brush.radialGradient(
      listOf(Color(0x782E6B45), Color(0x2E1B452F), Color.Transparent),
      center = Offset(size.width * 0.92f, size.height * 0.02f), radius = r))
    drawRect(Brush.radialGradient(
      listOf(Color(0x60165A50), Color(0x24123A33), Color.Transparent),
      center = Offset(size.width * 0.04f, size.height * 0.98f), radius = r * 0.9f))
  }
}

/**
 * Pil tersegmentasi untuk pilihan pendek; pilihan aktif bergradasi
 * limau-toska dengan teks gelap, sisanya kaca redup. Target sentuhnya
 * minimal 56dp.
 */
@Composable
fun <T> TerSegmented(
  options: List<T>,
  selected: T,
  label: (T) -> String,
  onSelect: (T) -> Unit,
  testTag: (T) -> String,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
      .background(Ter.CardSmall).border(1.dp, Ter.Border, RoundedCornerShape(28.dp))
      .padding(4.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    options.forEach { option ->
      val active = option == selected
      Box(
        Modifier.weight(1f).heightIn(min = 56.dp).clip(RoundedCornerShape(24.dp))
          .then(if (active) Modifier.background(Ter.Gradient) else Modifier)
          .clickable { onSelect(option) }.testTag(testTag(option))
          .padding(horizontal = 8.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(label(option), style = MaterialTheme.typography.labelLarge,
          fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
          color = if (active) Ter.OnGradient else Ter.Muted,
          textAlign = TextAlign.Center, maxLines = 2)
      }
    }
  }
}

/** Tombol utama bergradasi keluarga Ter. */
@Composable
fun TerPrimaryButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  Box(
    modifier.heightIn(min = 60.dp).clip(RoundedCornerShape(20.dp))
      .then(if (enabled) Modifier.background(Ter.Gradient)
            else Modifier.background(Ter.Border.copy(alpha = 0.45f)))
      .clickable(enabled = enabled, onClick = onClick)
      .padding(horizontal = 20.dp, vertical = 14.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
      color = if (enabled) Ter.OnGradient else Ter.Dim, textAlign = TextAlign.Center)
  }
}

/**
 * Cincin keberhasilan seperti gambar acuan: cincin tebal bergradasi dengan
 * celah, angka besar di tengah, dan pecahannya selalu ikut supaya persennya
 * bisa dipercaya. Belum ada pekerjaan berakhir berarti cincin redup dan
 * "belum ada data", bukan 0%.
 */
@Composable
fun SuccessRingCard(stats: SuccessStats, modifier: Modifier = Modifier) {
  StudioCard(modifier = modifier.testTag("success_ring_card")) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp)) {
      Box(Modifier.size(148.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
          val stroke = size.minDimension * 0.115f
          val inset = stroke / 2 + size.minDimension * 0.02f
          val boxSize = Size(size.width - inset * 2, size.height - inset * 2)
          fun segments(sweep: Float, brush: Brush?, color: Color) {
            var i = 0
            while (i * 36f < sweep) {
              val start = i * 36f
              val end = minOf(start + 31f, sweep)
              if (end - start > 0.5f) {
                if (brush != null) drawArc(brush, -90f + start, end - start, false,
                  topLeft = Offset(inset, inset), size = boxSize,
                  style = Stroke(stroke, cap = StrokeCap.Round))
                else drawArc(color, -90f + start, end - start, false,
                  topLeft = Offset(inset, inset), size = boxSize,
                  style = Stroke(stroke, cap = StrokeCap.Round))
              }
              i++
            }
          }
          segments(360f, null, Ter.Border.copy(alpha = if (stats.percent == null) 0.35f else 0.45f))
          stats.percent?.let { segments(360f * it.coerceIn(0, 100) / 100f, Ter.Gradient, Ter.Lime) }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          Text(stats.percent?.let { "$it%" } ?: "—", fontSize = 38.sp,
            fontWeight = FontWeight.Bold, color = Ter.Text)
          if (stats.percent == null) Text("belum ada data",
            style = MaterialTheme.typography.labelSmall, color = Ter.Dim)
        }
      }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Keberhasilan", style = MaterialTheme.typography.titleMedium, color = Ter.Text)
        Text(
          if (stats.percent == null)
            "Belum ada pekerjaan yang berakhir tercatat. Persennya muncul sesudah film pertama selesai atau gagal."
          else "${stats.fraction} yang berakhir selesai. ${stats.failed} gagal; yang masih berjalan tidak dihitung.",
          style = MaterialTheme.typography.bodySmall, color = Ter.Muted)
      }
    }
  }
}

/**
 * Tanda keluarga Ter: huruf T bergradasi dalam cincin tipis toska, dengan
 * tombol putar kecil di kanan bawah sebagai pembeda TermuxTube. Bentuk yang
 * sama dengan ikon peluncurnya; TerClipper mengganti pembedanya dengan
 * gunting dan TerUpload dengan panah naik.
 */
@Composable
fun TerLogo(modifier: Modifier = Modifier) {
  Canvas(modifier) {
    val s = size.minDimension
    val cx = size.width / 2; val cy = size.height / 2
    drawCircle(Ter.Teal, s * 0.44f, Offset(cx, cy), style = Stroke(s * 0.045f))
    val brush = Brush.horizontalGradient(listOf(Ter.Lime, Ter.Teal),
      startX = cx - s * 0.24f, endX = cx + s * 0.24f)
    val barH = s * 0.13f; val top = cy - s * 0.26f
    drawRoundRect(brush, Offset(cx - s * 0.24f, top), Size(s * 0.48f, barH),
      androidx.compose.ui.geometry.CornerRadius(barH / 2))
    drawRoundRect(brush, Offset(cx - barH / 2, top), Size(barH, s * 0.52f),
      androidx.compose.ui.geometry.CornerRadius(barH / 2))
    val gx = cx + s * 0.33f; val gy = cy + s * 0.33f
    drawCircle(Color(0xFF0B1F16), s * 0.17f, Offset(gx, gy))
    drawCircle(Ter.Teal, s * 0.17f, Offset(gx, gy), style = Stroke(s * 0.028f))
    val d = s * 0.085f
    drawPath(Path().apply {
      moveTo(gx - d * 0.55f, gy - d); lineTo(gx + d, gy); lineTo(gx - d * 0.55f, gy + d); close()
    }, Ter.Lime)
  }
}
