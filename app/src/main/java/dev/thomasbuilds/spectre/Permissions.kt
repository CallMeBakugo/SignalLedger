package dev.thomasbuilds.spectre

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

internal fun Context.hasPermission(permission: String): Boolean =
  ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

@Composable
internal fun rememberFeaturePermission(
  permission: String,
  onResult: (Boolean) -> Unit
): () -> Unit {
  val context = LocalContext.current
  val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), onResult)
  return {
    if (context.hasPermission(permission)) {
      onResult(true)
    } else {
      launcher.launch(permission)
    }
  }
}

@Composable
internal fun rememberNotificationPermission(onResult: (Boolean) -> Unit): () -> Unit =
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    rememberFeaturePermission(Manifest.permission.POST_NOTIFICATIONS, onResult)
  } else {
    { onResult(true) }
  }
