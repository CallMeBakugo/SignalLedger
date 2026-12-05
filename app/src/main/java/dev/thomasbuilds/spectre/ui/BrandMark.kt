package dev.thomasbuilds.spectre.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import dev.thomasbuilds.spectre.R

@Composable
internal fun BrandMark(size: Dp) {
  Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null,
    modifier = Modifier.size(size).background(Color(0xFF163B38),CircleShape))
}
