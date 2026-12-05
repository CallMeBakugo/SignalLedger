package dev.thomasbuilds.spectre.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import dev.thomasbuilds.spectre.settings.ThemeMode

private val DarkColors = darkColorScheme(
  primary = Color(0xFF72DFD0), onPrimary = Color(0xFF003B36),
  primaryContainer = Color(0xFF174B47), onPrimaryContainer = Color(0xFFB1F4E9),
  secondary = Color(0xFFA8CECA), onSecondary = Color(0xFF143634),
  secondaryContainer = Color(0xFF284744), onSecondaryContainer = Color(0xFFD5F3ED),
  tertiary = Color(0xFFFFCA72), onTertiary = Color(0xFF432D00),
  background = Color(0xFF101615), onBackground = Color(0xFFE3ECE9),
  surface = Color(0xFF101615), onSurface = Color(0xFFE3ECE9),
  surfaceVariant = Color(0xFF2D3D39), onSurfaceVariant = Color(0xFFB9C9C4),
  surfaceContainerLowest = Color(0xFF0C1110), surfaceContainerLow = Color(0xFF171F1D),
  surfaceContainer = Color(0xFF1D2825), surfaceContainerHigh = Color(0xFF25312E),
  surfaceContainerHighest = Color(0xFF2F3C38), outline = Color(0xFF8B9D97), outlineVariant = Color(0xFF40514B)
)

private val LightColors = lightColorScheme(
  primary = Color(0xFF00685E), onPrimary = Color.White,
  primaryContainer = Color(0xFFBCEFE5), onPrimaryContainer = Color(0xFF003B35),
  secondary = Color(0xFF3F645D), onSecondary = Color.White,
  secondaryContainer = Color(0xFFD7EAE4), onSecondaryContainer = Color(0xFF193B34),
  tertiary = Color(0xFF835600), onTertiary = Color.White,
  background = Color(0xFFF5F9F6), onBackground = Color(0xFF16221D),
  surface = Color(0xFFF5F9F6), onSurface = Color(0xFF16221D),
  surfaceVariant = Color(0xFFE0EAE4), onSurfaceVariant = Color(0xFF405049),
  surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFEFF5F0),
  surfaceContainer = Color(0xFFE8EFEA), surfaceContainerHigh = Color(0xFFE1E9E3),
  surfaceContainerHighest = Color(0xFFDBE4DD), outline = Color(0xFF657870), outlineVariant = Color(0xFFBAC9C1)
)

@Composable
fun SpectreTheme(mode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
  val dark = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
  }
  val scheme = if (dark) DarkColors else LightColors
  MaterialTheme(colorScheme = scheme) {
    Surface(Modifier.fillMaxSize(),color = scheme.background,contentColor = scheme.onBackground,content = content)
  }
}
