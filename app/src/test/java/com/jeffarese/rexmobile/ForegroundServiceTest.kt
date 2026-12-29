package com.jeffarese.rexmobile

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.Service
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowService

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [ForegroundServiceTest.Promotion::class])
class ForegroundServiceTest {
    @Implements(Service::class)
    class Promotion : ShadowService() {
        var failure: IllegalStateException? = ForegroundServiceStartNotAllowedException("App went to background")

        @Implementation(minSdk = 29)
        override fun startForeground(id: Int, notification: Notification, foregroundServiceType: Int) {
            failure?.let { throw it }
            super.startForeground(id, notification, foregroundServiceType)
        }
    }

    @Test
    fun deniedWatchRestartStopsThatStartAndKeepsThePreferenceForNextLaunch() {
        val app = ApplicationProvider.getApplicationContext<RexMobileApp>()
        app.model.settings.watchInBackground.value = true
        val controller = Robolectric.buildService(WatchService::class.java).create()
        try {
            val service = controller.get()
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(null, 0, 7))
            assertEquals(7, shadowOf(service).stopSelfId)
            assertTrue(app.model.settings.watchInBackground.value)
        } finally {
            controller.destroy()
        }

        app.model.onForeground()
        assertEquals(WatchService::class.java.name, shadowOf(app).nextStartedService?.component?.className)
        val retry = Robolectric.buildService(WatchService::class.java).create()
        try {
            val service = retry.get()
            (shadowOf(service) as Promotion).failure = null
            assertEquals(Service.START_STICKY, service.onStartCommand(null, 0, 8))
        } finally {
            retry.destroy()
        }
    }

    @Test
    fun unrelatedServiceFailuresAreStillReported() {
        val controller = Robolectric.buildService(WatchService::class.java).create()
        try {
            val service = controller.get()
            val error = IllegalStateException("unrelated error")
            (shadowOf(service) as Promotion).failure = error
            assertEquals(error, assertThrows(IllegalStateException::class.java) {
                service.onStartCommand(null, 0, 1)
            })
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun deniedBrowserHandoffStopsOnlyTheTemporaryService() {
        val controller = Robolectric.buildService(SignInService::class.java).create()
        try {
            val service = controller.get()
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(null, 0, 9))
            assertEquals(9, shadowOf(service).stopSelfId)
        } finally {
            controller.destroy()
        }
    }
}
