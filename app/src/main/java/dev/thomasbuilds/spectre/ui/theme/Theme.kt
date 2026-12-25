package dev.thomasbuilds.spectre.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import dev.thomasbuilds.spectre.settings.AppTheme
import dev.thomasbuilds.spectre.settings.ThemeMode

internal val LocalLedgerPalette = staticCompositionLocalOf { Hackerman }

@Composable
fun SpectreTheme(theme: AppTheme, mode: ThemeMode, content: @Composable () -> Unit) {
  val palette = when (theme) {
    AppTheme.HACKERMAN -> Hackerman
    AppTheme.GREEN -> when (mode) {
      ThemeMode.SYSTEM -> if (isSystemInDarkTheme()) GreenDark else GreenLight
      ThemeMode.LIGHT -> GreenLight
      ThemeMode.DARK -> GreenDark
    }
    AppTheme.CATPPUCCIN -> Catppuccin
  }
  CompositionLocalProvider(LocalLedgerPalette provides palette) {
    MaterialTheme(colorScheme = palette.scheme) {
      Surface(
        modifier = Modifier.fillMaxSize(),
        color = palette.scheme.background,
        contentColor = palette.scheme.onBackground,
        content = content
      )
    }
  }
}
