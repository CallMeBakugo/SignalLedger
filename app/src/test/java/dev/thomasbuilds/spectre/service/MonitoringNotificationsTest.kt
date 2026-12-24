package dev.thomasbuilds.spectre.service

import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Test

class MonitoringNotificationsTest {
  @Test
  fun requireTheStopChannelForBothModesAndAlertsOnlyForWatch() {
    val enabled = NotificationManager.IMPORTANCE_LOW
    val settings = listOf(null, NotificationManager.IMPORTANCE_NONE, enabled)
    for (app in listOf(false, true)) {
      for (monitor in settings) {
        for (alerts in settings) {
          fun allowed(watching: Boolean) =
            RFMonitorService.monitoringAllowed(app, watching) { channel ->
              when (channel) {
                "spectre_visible" -> monitor
                "background_watch_alerts" -> alerts
                else -> error("Unexpected channel $channel")
              }
            }

          assertEquals(app && monitor == enabled, allowed(false))
          assertEquals(app && monitor == enabled && alerts == enabled, allowed(true))
        }
      }
    }
  }
}
