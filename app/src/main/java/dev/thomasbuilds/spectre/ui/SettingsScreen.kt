package dev.thomasbuilds.spectre.ui

import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.platform.LocalContext
import dev.thomasbuilds.spectre.recon.LanHistoryStore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.thomasbuilds.spectre.R
import dev.thomasbuilds.spectre.settings.AppTheme
import dev.thomasbuilds.spectre.settings.Settings
import dev.thomasbuilds.spectre.settings.SettingsRepository
import dev.thomasbuilds.spectre.settings.ThemeMode
import dev.thomasbuilds.spectre.ui.components.GithubRepoRow
import dev.thomasbuilds.spectre.ui.components.SponsorSectionContent
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
  repository: SettingsRepository,
  settings: Settings,
  appVersion: String,
  onBack: () -> Unit,
  onOpenHelp: () -> Unit
) {
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val history = remember { LanHistoryStore(context) }
  var confirmForget by remember { mutableStateOf(false) }
  var historyStatus by remember { mutableStateOf("") }
  if (confirmForget) AlertDialog(onDismissRequest = { confirmForget = false },
    title = { Text("Forget all LAN history?") }, text = { Text("Delete locally saved network scans and familiar-address labels.") },
    confirmButton = { TextButton(onClick = {
      confirmForget = false
      scope.launch {
        try { history.forgetAll(); historyStatus = "Saved LAN history cleared." }
        catch (_: java.io.IOException) { historyStatus = "Could not clear LAN history." }
      }
    }) { Text("Forget all") } }, dismissButton = { TextButton(onClick = { confirmForget = false }) { Text("Cancel") } })

  val insets = WindowInsets.safeDrawing.asPaddingValues()
  Surface(
    modifier = Modifier.fillMaxSize(),
    color = MaterialTheme.colorScheme.background
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxSize()
          .padding(insets)
    ) {
      BackTopBar(title = "Settings", onBack = onBack)
      Column(
        modifier =
          Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
      ) {
        Section(
          title = "Appearance",
          icon = Icons.Rounded.Brightness6
        ) {
          Column(Modifier.selectableGroup()) {
            AppTheme.entries.forEach { theme ->
              val label = when (theme) {
                AppTheme.HACKERMAN -> R.string.theme_hackerman
                AppTheme.GREEN -> R.string.theme_green
                AppTheme.CATPPUCCIN -> R.string.theme_catppuccin
              }
              ChoiceRow(
                label = stringResource(label),
                selected = settings.theme == theme,
                onClick = { scope.launch { repository.setTheme(theme) } }
              )
            }
          }
          if (settings.theme == AppTheme.GREEN) {
            Text(
              stringResource(R.string.green_mode),
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            Column(Modifier.selectableGroup()) {
              ThemeMode.entries.forEach { mode ->
                ChoiceRow(
                  label = themeLabel(mode),
                  selected = settings.themeMode == mode,
                  onClick = { scope.launch { repository.setThemeMode(mode) } }
                )
              }
            }
          }
        }
        Section(title = "Network history", icon = Icons.Outlined.Info) {
          TextButton(onClick = { confirmForget = true }) { Text("Forget all LAN history") }
          if (historyStatus.isNotEmpty()) Text(historyStatus, Modifier.padding(12.dp))
        }
        Section(title = "Help", icon = Icons.AutoMirrored.Rounded.HelpOutline) {
          Row(
            modifier =
              Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenHelp)
                .heightIn(min = SETTINGS_ROW_MIN_HEIGHT)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column {
              Text(
                "Help & glossary",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
              )
              Text(
                "What every screen / metric / heuristic means",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            Text(
              "›",
              style = MaterialTheme.typography.titleLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
        Section(
          title = "Support upstream Spectre",
          icon = Icons.Rounded.FavoriteBorder
        ) {
          SponsorSectionContent()
        }
        Section(
          title = "About",
          icon = Icons.Outlined.Info
        ) {
          GithubRepoRow()
          InfoRow("Version", appVersion)
          InfoRow("Package", androidx.compose.ui.platform.LocalContext.current.packageName)
          Text(
            "Signal Ledger builds on Spectre by Thomas Giudici. It includes the Bluetooth timeline, background watch, local network comparisons and offline wardriving.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
          )
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.End
          ) {
            TextButton(onClick = { scope.launch { repository.resetToDefaults() } }) {
              Text("Reset to defaults")
            }
          }
        }
        Spacer(Modifier.height(24.dp))
      }
    }
  }
}

@Composable
private fun Section(
  title: String,
  icon: ImageVector,
  content: @Composable () -> Unit
) {
  Column(modifier = Modifier.padding(vertical = 8.dp)) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(18.dp)
      )
      Spacer(Modifier.size(8.dp))
      Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary
      )
    }
    Surface(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(14.dp),
      color = MaterialTheme.colorScheme.surface
    ) {
      Column { content() }
    }
  }
}

@Composable
private fun ChoiceRow(
  label: String,
  selected: Boolean,
  onClick: () -> Unit
) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
        .heightIn(min = 48.dp)
        .padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    RadioButton(selected = selected, onClick = null)
    Spacer(Modifier.size(8.dp))
    Text(
      label,
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurface
    )
  }
}

@Composable
private fun InfoRow(
  label: String,
  value: String
) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .heightIn(min = SETTINGS_ROW_MIN_HEIGHT)
        .padding(horizontal = 16.dp, vertical = 10.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

private val SETTINGS_ROW_MIN_HEIGHT = 56.dp

private fun themeLabel(mode: ThemeMode): String =
  when (mode) {
    ThemeMode.SYSTEM -> "System default"
    ThemeMode.LIGHT -> "Light"
    ThemeMode.DARK -> "Dark"
  }
