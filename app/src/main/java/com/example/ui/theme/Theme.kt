package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val TermuxTubeColorScheme = darkColorScheme(
  primary = EmeraldPrimary,
  onPrimary = EmeraldOnPrimary,
  primaryContainer = EmeraldContainer,
  onPrimaryContainer = EmeraldOnContainer,
  secondary = AmberSecondary,
  onSecondary = AmberOnSecondary,
  secondaryContainer = AmberContainer,
  onSecondaryContainer = AmberOnContainer,
  tertiary = CyanTertiary,
  onTertiary = CyanOnTertiary,
  tertiaryContainer = CyanContainer,
  onTertiaryContainer = CyanOnContainer,
  background = ObsidianCanvas,
  onBackground = IvoryText,
  surface = SlateSurfaceLow,
  onSurface = IvoryText,
  surfaceVariant = SlateSurfaceHigh,
  onSurfaceVariant = CoolSlateText,
  surfaceContainerLowest = SlateSurfaceLowest,
  surfaceContainerLow = SlateSurfaceLow,
  surfaceContainer = SlateSurface,
  surfaceContainerHigh = SlateSurfaceHigh,
  surfaceContainerHighest = SlateSurfaceHighest,
  outline = HairlineBorderStrong,
  outlineVariant = HairlineBorder,
  error = CoralError,
  onError = CoralOnError,
  errorContainer = CoralContainer,
  onErrorContainer = CoralOnContainer,
)

val TermuxTubeShapes = Shapes(
  extraSmall = RoundedCornerShape(12.dp),
  small = RoundedCornerShape(16.dp),
  medium = RoundedCornerShape(20.dp),
  large = RoundedCornerShape(24.dp),
  extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun TermuxTubeTheme(
  content: @Composable () -> Unit,
) {
  MaterialTheme(
    colorScheme = TermuxTubeColorScheme,
    typography = AppTypography,
    shapes = TermuxTubeShapes,
    content = content,
  )
}
