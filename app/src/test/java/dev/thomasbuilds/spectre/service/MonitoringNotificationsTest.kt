package dev.thomasbuilds.spectre.service

import android.app.NotificationManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitoringNotificationsTest {
  private val enabled = NotificationManager.IMPORTANCE_LOW
  private val blocked = NotificationManager.IMPORTANCE_NONE

  @Test
  fun bothModesRequireVisibleControls() {
    for (app in listOf(false, true)) {
      for (channel in listOf(null, blocked, enabled)) {
        if (app && channel == enabled) continue
        val settings = MonitoringNotifications(app, channel, enabled)
        assertFalse(settings.allowsTrip)
        assertFalse(settings.allowsWatch)
      }
    }
  }

  @Test
  fun blockingWatchAlertsLeavesTripAvailable() {
    val visible = MonitoringNotifications(true, enabled, enabled)
    assertTrue(visible.allowsWatch)
    assertTrue(visible.allowsTrip)
    for (alerts in listOf(null, blocked)) {
      val muted = MonitoringNotifications(true, enabled, alerts)
      assertFalse(muted.allowsWatch)
      assertTrue(muted.allowsTrip)
    }
  }
}
