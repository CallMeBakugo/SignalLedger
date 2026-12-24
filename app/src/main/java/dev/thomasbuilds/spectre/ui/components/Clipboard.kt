package dev.thomasbuilds.spectre.ui.components

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle

internal fun copyToClipboard(
  context: Context,
  label: String,
  text: String
) = copyToClipboard(context, ClipData.newPlainText(label, text))

internal fun copyToClipboard(
  context: Context,
  clip: ClipData
) {
  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
  cm.setPrimaryClip(clip)
}

internal fun gattClip(text: String): ClipData =
  ClipData.newPlainText("GATT inspection", text).apply {
    val key =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ClipDescription.EXTRA_IS_SENSITIVE
      } else {
        "android.content.extra.IS_SENSITIVE"
      }
    description.extras = PersistableBundle().apply { putBoolean(key, true) }
  }
