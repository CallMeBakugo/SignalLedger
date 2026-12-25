package dev.thomasbuilds.spectre.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

internal data class LedgerPalette(
  val scheme: ColorScheme,
  val green: Color,
  val yellow: Color,
  val orange: Color,
  val red: Color,
  val markBackground: Color,
  val markTint: Color?,
  val navigationBar: Color = scheme.background
)

internal val Hackerman = darkPalette(
  background = Color(0xFF0B0C16), dark = Color(0xFF080910), darkest = Color(0xFF06060C),
  lighter = Color(0xFF151828), foreground = Color(0xFFDDF7FF), subdued = Color(0xFFB5C5DB),
  outline = Color(0xFF6A6E95), selection = Color(0xFF1F253A), muted = Color(0xFF2D3450),
  accent = Color(0xFF82FB9C), cyan = Color(0xFF7CF8F7), mark = Color(0xFF82FB9C),
  green = Color(0xFF4FE88F), yellow = Color(0xFF50F7D4), orange = Color(0xFF50F7A3),
  red = Color(0xFF50F872) // Hackerman intentionally uses green for red, including errors.
)

internal val Catppuccin = darkPalette(
  background = Color(0xFF1E1E2E), dark = Color(0xFF161622), darkest = Color(0xFF101019),
  lighter = Color(0xFF313244), foreground = Color(0xFFCDD6F4), subdued = Color(0xFFBAC2DE),
  outline = Color(0xFF6C7086), selection = Color(0xFF45475A), muted = Color(0xFF585B70),
  accent = Color(0xFF89B4FA), cyan = Color(0xFF94E2D5), mark = Color(0xFFCBA6F7),
  green = Color(0xFFA6E3A1), yellow = Color(0xFFF9E2AF), orange = Color(0xFFF6B6AB),
  red = Color(0xFFF38BA8)
)

private fun darkPalette(
  background: Color, dark: Color, darkest: Color, lighter: Color,
  foreground: Color, subdued: Color, outline: Color, selection: Color, muted: Color,
  accent: Color, cyan: Color, mark: Color, green: Color, yellow: Color, orange: Color, red: Color
) = LedgerPalette(
  scheme = darkColorScheme(
    primary = accent, onPrimary = darkest, inversePrimary = dark,
    primaryContainer = selection, onPrimaryContainer = accent,
    secondary = cyan, onSecondary = darkest,
    secondaryContainer = selection, onSecondaryContainer = foreground,
    tertiary = yellow, onTertiary = darkest,
    tertiaryContainer = selection, onTertiaryContainer = yellow,
    background = background, onBackground = foreground,
    surface = background, onSurface = foreground, surfaceTint = accent,
    surfaceVariant = lighter, onSurfaceVariant = subdued,
    surfaceDim = dark, surfaceBright = selection,
    surfaceContainerLowest = darkest, surfaceContainerLow = dark,
    surfaceContainer = lighter, surfaceContainerHigh = selection, surfaceContainerHighest = muted,
    inverseSurface = foreground, inverseOnSurface = background,
    outline = outline, outlineVariant = muted, scrim = darkest,
    error = red, onError = darkest, errorContainer = lighter, onErrorContainer = red,
    primaryFixed = accent, primaryFixedDim = green, onPrimaryFixed = darkest, onPrimaryFixedVariant = background,
    secondaryFixed = cyan, secondaryFixedDim = subdued, onSecondaryFixed = darkest, onSecondaryFixedVariant = background,
    tertiaryFixed = yellow, tertiaryFixedDim = orange, onTertiaryFixed = darkest, onTertiaryFixedVariant = background
  ),
  green = green, yellow = yellow, orange = orange, red = red,
  markBackground = lighter, markTint = mark
)

// Green retains the original day/night schemes, including Material defaults for unspecified roles.
val SpectreGreen = Color(0xFF22C55E)
val SpectreYellow = Color(0xFFEAB308)
val SpectreOrange = Color(0xFFF97316)
val SpectreRed = Color(0xFFEF4444)

val DarkBg = Color(0xFF0E0E0E)
val DarkSurface = Color(0xFF131313)
val DarkSurfaceVariant = Color(0xFF1F1F1F)
val DarkOnSurface = Color(0xFFE6E6E6)
val DarkOnSurfaceVariant = Color(0xFF9E9E9E)
val DarkAccent = Color(0xFFE6E6E6)
val DarkOutline = Color(0xFF2A2A2A)

val LightBg = Color(0xFFF1F1F1)
val LightSurface = Color(0xFFFCFCFC)
val LightSurfaceVariant = Color(0xFFECECEC)
val LightOnSurface = Color(0xFF111111)
val LightOnSurfaceVariant = Color(0xFF555555)
val LightAccent = Color(0xFF111111)
val LightOutline = Color(0xFFD4D4D4)

private val GreenDarkScheme = darkColorScheme(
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

private val GreenLightScheme = lightColorScheme(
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

internal val GreenDark = LedgerPalette(
  scheme = GreenDarkScheme,
  green = SpectreGreen, yellow = SpectreYellow, orange = SpectreOrange, red = SpectreRed,
  markBackground = Color(0xFF163B38), markTint = null
)

// Green keeps the original dark navigation bar and two-tone radar mark in light mode.
internal val GreenLight = GreenDark.copy(scheme = GreenLightScheme)
