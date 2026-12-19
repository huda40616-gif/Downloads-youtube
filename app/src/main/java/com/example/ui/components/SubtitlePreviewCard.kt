package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.SubtitleStyle
import com.example.ui.theme.MontserratFontFamily
import com.example.ui.theme.SubtitleBoxBlack55
import com.example.ui.theme.SubtitleIvory
import com.example.ui.theme.SubtitleSafeGuide
import com.example.ui.theme.SubtitleShadowBlack

@Composable
fun SubtitlePreviewCard(
  selectedStyle: SubtitleStyle,
  fontName: String,
  showSafeGuides: Boolean,
  onSelectStyle: (SubtitleStyle) -> Unit,
  onToggleSafeGuides: () -> Unit,
  modifier: Modifier = Modifier,
) {
  StudioCard(modifier = modifier) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.Subtitles,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.secondary,
          modifier = Modifier.size(18.dp),
        )
        Column {
          Text(
            text = "Gaya Subtitle (ASS)",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = "$fontName • ukuran mengikuti resolusi video",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      IconButton(
        onClick = onToggleSafeGuides,
        modifier = Modifier.testTag("toggle_safe_guides_button"),
      ) {
        Icon(
          imageVector = Icons.Rounded.GridOn,
          contentDescription = "Tampilkan garis safe margin",
          tint =
            if (showSafeGuides) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(20.dp),
        )
      }
    }

    // Pratinjau 16:9. Skrip menyesuaikan ukuran dan margin dengan resolusi video sebenarnya, jadi ini gambaran gaya, bukan janji piksel.
    Box(
      modifier =
        Modifier.fillMaxWidth()
          .aspectRatio(16f / 9f)
          .clip(RoundedCornerShape(14.dp))
          .background(Color.Black),
    ) {
      Image(
        painter = painterResource(id = R.drawable.subtitle_preview_bg_1797632130852),
        contentDescription = "Pratinjau visual frame video 16:9 dengan gaya subtitle ASS",
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )

      // Subtle cinema vignette gradient for readability
      Box(
        modifier =
          Modifier.fillMaxSize()
            .background(
              Brush.verticalGradient(
                colorStops =
                  arrayOf(
                    0.0f to Color.Black.copy(alpha = 0.25f),
                    0.5f to Color.Transparent,
                    1.0f to Color.Black.copy(alpha = 0.55f),
                  )
              )
            )
      )

      // Optional 10% safe margin & 115px bottom safe zone overlay
      if (showSafeGuides) {
        Canvas(modifier = Modifier.fillMaxSize()) {
          val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
          val marginX = size.width * 0.10f // 192px / 1920px
          val marginBottom = size.height * (115f / 1080f) // ~10.6%
          drawLine(
            color = SubtitleSafeGuide,
            start = Offset(marginX, 0f),
            end = Offset(marginX, size.height),
            strokeWidth = 1.5f,
            pathEffect = dash,
          )
          drawLine(
            color = SubtitleSafeGuide,
            start = Offset(size.width - marginX, 0f),
            end = Offset(size.width - marginX, size.height),
            strokeWidth = 1.5f,
            pathEffect = dash,
          )
          drawLine(
            color = SubtitleSafeGuide,
            start = Offset(0f, size.height - marginBottom),
            end = Offset(size.width, size.height - marginBottom),
            strokeWidth = 1.5f,
            pathEffect = dash,
          )
        }
      }

      // Top corner resolution badge
      Surface(
        modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
        shape = RoundedCornerShape(6.dp),
        color = Color.Black.copy(alpha = 0.62f),
      ) {
        Text(
          text = "PRATINJAU • ${selectedStyle.displayName.uppercase()}",
          style = MaterialTheme.typography.labelSmall,
          color = SubtitleIvory,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
      }

      // Rendered ASS subtitle sample aligned Bottom Center with 10% safe margin & ~11% bottom offset
      Box(
        modifier =
          Modifier.align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 22.dp),
        contentAlignment = Alignment.Center,
      ) {
        val sampleText = stringResource(id = R.string.subtitle_preview_sample)
        when (selectedStyle) {
          SubtitleStyle.CINEMATIC -> {
            Text(
              text = sampleText,
              textAlign = TextAlign.Center,
              style =
                TextStyle(
                  fontFamily = MontserratFontFamily,
                  fontWeight = FontWeight.Normal,
                  fontSize = 13.5.sp,
                  lineHeight = 18.sp,
                  color = SubtitleIvory,
                  shadow =
                    Shadow(
                      color = SubtitleShadowBlack,
                      offset = Offset(2f, 2.5f),
                      blurRadius = 5f,
                    ),
                ),
            )
          }

          SubtitleStyle.OUTLINE -> {
            Box(contentAlignment = Alignment.Center) {
              // Simulated thin black libass outline
              Text(
                text = sampleText,
                textAlign = TextAlign.Center,
                style =
                  TextStyle(
                    fontFamily = MontserratFontFamily,
                    fontWeight = FontWeight.Normal,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    color = Color.Black,
                    drawStyle = Stroke(width = 4.5f, join = StrokeJoin.Round),
                  ),
              )
              Text(
                text = sampleText,
                textAlign = TextAlign.Center,
                style =
                  TextStyle(
                    fontFamily = MontserratFontFamily,
                    fontWeight = FontWeight.Normal,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    color = SubtitleIvory,
                  ),
              )
            }
          }

          SubtitleStyle.BOX -> {
            Box(
              modifier =
                Modifier.clip(RoundedCornerShape(4.dp))
                  .background(SubtitleBoxBlack55)
                  .padding(horizontal = 10.dp, vertical = 5.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = sampleText,
                textAlign = TextAlign.Center,
                style =
                  TextStyle(
                    fontFamily = MontserratFontFamily,
                    fontWeight = FontWeight.Normal,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    color = SubtitleIvory,
                  ),
              )
            }
          }
        }
      }
    }

    // 3 Preset selector cards
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      SubtitleStyle.entries.forEach { preset ->
        val isSelected = preset == selectedStyle
        val bg by
          animateColorAsState(
            targetValue =
              if (isSelected) MaterialTheme.colorScheme.secondaryContainer
              else MaterialTheme.colorScheme.surfaceContainerLow,
            animationSpec = spring(),
            label = "presetBg",
          )
        val border by
          animateColorAsState(
            targetValue =
              if (isSelected) MaterialTheme.colorScheme.secondary
              else MaterialTheme.colorScheme.outlineVariant,
            animationSpec = spring(),
            label = "presetBorder",
          )
        Surface(
          modifier =
            Modifier.weight(1f)
              .clip(RoundedCornerShape(12.dp))
              .clickable { onSelectStyle(preset) }
              .testTag("subtitle_style_${preset.id}"),
          shape = RoundedCornerShape(12.dp),
          color = bg,
          border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, border),
        ) {
          Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Text(
              text = preset.displayName,
              style = MaterialTheme.typography.titleSmall,
              color =
                if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer
                else MaterialTheme.colorScheme.onSurface,
              textAlign = TextAlign.Center,
              maxLines = 1,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
              text = preset.id,
              style = MaterialTheme.typography.labelSmall,
              color =
                if (isSelected) MaterialTheme.colorScheme.secondary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    Text(
      text = "${selectedStyle.summary} (${selectedStyle.assSpec})",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
