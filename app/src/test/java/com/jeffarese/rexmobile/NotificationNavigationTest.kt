package com.jeffarese.rexmobile

import android.view.WindowInsets
import androidx.activity.BackEventCompat
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.jeffarese.rexmobile.model.AppModel
import com.jeffarese.rexmobile.model.Notifier
import com.jeffarese.rexmobile.model.PaneId
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A notification targets the first pane, after a local selection changed what the visit shows. */
@RunWith(RobolectricTestRunner::class)
@Config(application = NotificationNavigationTest.TestApp::class, sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class NotificationNavigationTest {
    class TestApp : RexMobileApp() {
        val rex = FakeRex("b1", "b2").apply {
            block("b1").title = "First"
            block("b2").title = "Second"
        }

        override fun createModel() = AppModel(this, rex)
    }

    @get:Rule(order = 0) val skipWelcome = SkipWelcome()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = rule.activity.application as TestApp
    private val model get() = app.model
    private lateinit var hostId: String

    private fun tapNotification() {
        val intent = Notifier.paneIntent(rule.activity, hostId, "s1", "b1")
        rule.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, intent) }
    }

    @Before
    fun openFirstThenSwitch() {
        hostId = model.hostStore.add("test", "fake.test").id
        rule.runOnUiThread { model.onForeground() }
        rule.waitUntil(5_000) { model.connection(hostId)?.state?.value?.blocks?.get("b2")?.title == "Second" }
        tapNotification()
        rule.waitUntil(5_000) { model.visiblePane == PaneId(hostId, "b1") }
        rule.runOnIdle {
            val hidden = WindowInsets.Builder().setVisible(WindowInsets.Type.ime(), false).build()
            rule.activity.window.decorView.dispatchApplyWindowInsets(hidden)
        }
        rule.onNodeWithText("Second").performClick()
        rule.waitUntil(5_000) { model.visiblePane == PaneId(hostId, "b2") }
    }

    @After
    fun disconnect() {
        rule.runOnUiThread {
            model.connections.value.forEach { it.disconnect() }
            model.scope.cancel()
        }
    }

    @Test
    fun aNewIntentCanReopenTheOriginalPane() {
        tapNotification()
        rule.waitUntil(5_000) { model.visiblePane == PaneId(hostId, "b1") }
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithContentDescription("Settings").assertExists()
    }

    @Test
    fun aBannerCanReopenTheOriginalPane() {
        rule.waitForIdle()
        // A terminal can also have a short-lived control connection for files.
        val notification = buildJsonObject { put("title", "Back to first") }
        app.rex.controls.forEach { it.blockEvent("b1", "desktop_notification", notification) }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Back to first").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Back to first").performClick()
        rule.waitUntil(5_000) { model.visiblePane == PaneId(hostId, "b1") }
    }

    @Test
    fun aNotificationDuringASwipeKeepsTheNewlyOpenedPane() {
        val back = rule.activity.onBackPressedDispatcher
        rule.runOnUiThread {
            back.dispatchOnBackStarted(BackEventCompat(0f, 500f, 0f, BackEventCompat.EDGE_LEFT))
            back.dispatchOnBackProgressed(BackEventCompat(70f, 500f, 0.4f, BackEventCompat.EDGE_LEFT))
        }
        rule.waitForIdle()
        tapNotification()
        rule.waitUntil(5_000) { model.visiblePane == PaneId(hostId, "b1") }
        rule.runOnUiThread { back.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Switch terminal").assertTextContains("First")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithContentDescription("Settings").assertExists()
    }
}
