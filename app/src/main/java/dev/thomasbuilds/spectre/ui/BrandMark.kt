package dev.thomasbuilds.spectre.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import dev.thomasbuilds.spectre.R
import dev.thomasbuilds.spectre.ui.theme.LocalLedgerPalette

@Composable
internal fun BrandMark(size: Dp) {
  val palette = LocalLedgerPalette.current
  Image(
    painter = painterResource(R.drawable.ic_launcher_foreground),
    contentDescription = null,
    colorFilter = palette.markTint?.let { ColorFilter.tint(it) },
    modifier = Modifier.size(size).background(palette.markBackground, CircleShape)
  )
}
