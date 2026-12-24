package dev.thomasbuilds.spectre.service

import android.app.NotificationManager

internal class MonitoringNotifications(
  appEnabled: Boolean,
  ongoingImportance: Int?,
  watchImportance: Int?
) {
  val allowsTrip = appEnabled && enabled(ongoingImportance)
  val allowsWatch = allowsTrip && enabled(watchImportance)

  private fun enabled(importance: Int?) = importance != null && importance > NotificationManager.IMPORTANCE_NONE
}
