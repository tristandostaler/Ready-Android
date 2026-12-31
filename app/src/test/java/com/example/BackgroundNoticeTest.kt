package com.example

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.test.core.app.ApplicationProvider
import com.example.notifications.BackgroundNotice
import com.example.notifications.BackgroundNotice.Kind
import com.example.notifications.BackgroundNoticeSwiped
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackgroundNoticeTest {
    class Plain : Service() { override fun onBind(intent: Intent?): IBinder? = null }

    private val nm = ApplicationProvider.getApplicationContext<Context>().getSystemService(NotificationManager::class.java)
    private val position = Robolectric.setupService(Plain::class.java)
    private val nearby = Robolectric.setupService(Plain::class.java)
    private val alerts = Robolectric.setupService(Plain::class.java)

    private fun shown() = nm.activeNotifications.map { it.notification }
    private fun Notification.text(key: String) = extras.getCharSequence(key).toString()
    private fun swipe() {
        nm.activeNotifications.forEach { nm.cancel(it.id) }
        BackgroundNoticeSwiped().onReceive(position, Intent())
    }
    private fun startAll() {
        assertTrue(BackgroundNotice.start(alerts, Kind.ALERTS, 0, "Watching"))
        assertTrue(BackgroundNotice.start(nearby, Kind.NEARBY, 0, "Looking"))
        assertTrue(BackgroundNotice.start(position, Kind.POSITION, 0, "Your family can see you"))
    }

    @After
    fun stopAll() {
        BackgroundNotice.stop(position, Kind.POSITION); BackgroundNotice.stop(nearby, Kind.NEARBY); BackgroundNotice.stop(alerts, Kind.ALERTS)
    }

    @Test
    fun `three services show one notification that names them all`() {
        startAll()
        BackgroundNotice.update(nearby, Kind.NEARBY, "In reach: Anna")
        val n = shown().single()
        assertEquals("Sharing your position", n.text(Notification.EXTRA_TITLE))
        assertEquals("Also on: nearby phones, instant alerts", n.text(Notification.EXTRA_TEXT))
        assertEquals("Your family can see you\nNearby phones: In reach: Anna\nInstant alerts: Watching", n.text(Notification.EXTRA_BIG_TEXT))
    }

    @Test
    fun `it follows what stops and goes with the last one`() {
        startAll()
        BackgroundNotice.stop(position, Kind.POSITION)
        assertEquals("Nearby phones", shown().single().text(Notification.EXTRA_TITLE))
        BackgroundNotice.stop(alerts, Kind.ALERTS)
        assertEquals("Looking", shown().single().text(Notification.EXTRA_TEXT))
        BackgroundNotice.stop(nearby, Kind.NEARBY)
        assertEquals(0, shown().size)
    }

    @Test
    fun `swiped away it stays away until something else starts`() {
        assertTrue(BackgroundNotice.start(nearby, Kind.NEARBY, 0, "Looking"))
        assertTrue(BackgroundNotice.start(alerts, Kind.ALERTS, 0, "Watching"))
        swipe()
        // A phone comes in reach, the settings are looked at again, one of them stops.
        BackgroundNotice.update(nearby, Kind.NEARBY, "In reach: Anna")
        assertTrue(BackgroundNotice.start(nearby, Kind.NEARBY, 0, "Looking"))
        BackgroundNotice.stop(alerts, Kind.ALERTS)
        assertEquals(0, shown().size)
        assertTrue(BackgroundNotice.start(position, Kind.POSITION, 0, "Your family can see you"))
        assertTrue(shown().single().text(Notification.EXTRA_BIG_TEXT).contains("In reach: Anna"))
    }
}
