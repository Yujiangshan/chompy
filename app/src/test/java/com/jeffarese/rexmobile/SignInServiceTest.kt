package com.jeffarese.rexmobile

import androidx.test.core.app.ApplicationProvider
import com.jeffarese.rexmobile.model.Notifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The service that keeps the app awake while the browser is in front for Tailscale's sign-in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SignInServiceTest {
    private val tailnet get() = ApplicationProvider.getApplicationContext<RexMobileApp>().model.tailnet

    @Test
    fun staysInFrontUntilSigningInEnds() {
        tailnet.signIn()
        val service = Robolectric.buildService(SignInService::class.java).create().startCommand(0, 1).get()
        ShadowLooper.idleMainLooper()
        assertEquals(Notifier.SIGNING_IN_ID, shadowOf(service).lastForegroundNotificationId)
        assertFalse(shadowOf(service).isStoppedBySelf)

        tailnet.cancelSignIn()
        ShadowLooper.idleMainLooper()
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test
    fun stopsWhenItsTimeIsUp() {
        tailnet.signIn()
        val service = Robolectric.buildService(SignInService::class.java).create().startCommand(0, 1).get()
        service.onTimeout(1)
        assertTrue(shadowOf(service).isStoppedBySelf)
        tailnet.cancelSignIn()
    }
}
