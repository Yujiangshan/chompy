package com.jeffarese.rexmobile.ui

import android.os.Looper
import android.view.View
import android.view.WindowInsets
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.jeffarese.rexmobile.FakeRex
import com.jeffarese.rexmobile.model.AppModel
import com.jeffarese.rexmobile.model.PaneId
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.util.concurrent.CompletableFuture

/** Rex can publish the new view on either side of the close reply. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class ClosePaneTest {
    @get:Rule val rule = createComposeRule()
    private val rex = FakeRex("b1", "b2")
    private val model = AppModel(ApplicationProvider.getApplicationContext(), rex)
    private val config = model.hostStore.add("test", "fake.test")
    private val original = PaneId(config.id, "b1")
    private val reply = CompletableFuture<JsonElement>()
    private val home = mutableStateOf(false)
    private lateinit var root: View

    private fun waitFor(condition: () -> Boolean) {
        rule.waitUntil(5_000) {
            // Complete the main-thread continuation posted by a response from FakeRex.
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    }

    @Before
    fun open() {
        rex.block("b1").title = "First"
        rex.block("b2").title = "Second"
        val answer = rex.handle
        rex.handle = { method, payload ->
            if (method == "block.close") reply else answer(method, payload)
        }
        model.onForeground()
        waitFor { model.connection(config.id)?.state?.value?.blocks?.get("b2")?.title == "Second" }
        rule.setContent {
            root = LocalView.current
            if (!home.value) RexTheme {
                TerminalScreen(model, Target(config.id, "s1", "w1", "b1"), onBack = { home.value = true })
            }
        }
        waitFor { model.visiblePane == original }
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("Close pane").performClick()
        rule.onNodeWithText("Close").performClick()
        waitFor { rex.count("block.close") == 1 }
    }

    @After
    fun disconnect() {
        rule.runOnUiThread { home.value = true }
        rule.waitForIdle()
        rule.runOnUiThread {
            model.dropTerminal(original)
            model.dropTerminal(PaneId(config.id, "b2"))
            model.connections.value.forEach { it.disconnect() }
            model.scope.cancel()
        }
    }

    @Test
    fun aViewWithoutThePaneBeforeTheReplyStillReturnsHome() {
        val answer = rex.handle
        rex.handle = { method, payload ->
            if (method == "session.view") CompletableFuture.completedFuture(buildJsonObject {
                put("session_id", "s1")
                put("revision", 2)
                putJsonArray("windows") {}
            }) else answer(method, payload)
        }
        rex.controls.forEach { it.viewChanged(2) }
        waitFor { model.visiblePane == null }
        rule.onNodeWithText("Closing pane…").assertExists()
        reply.complete(buildJsonObject {})
        waitFor { home.value }
        assertNull(model.openTerminal(original))
        rule.onNodeWithText("Opening terminal…").assertDoesNotExist()
    }

    @Test
    fun aSuccessfulReplyDoesNotWaitForAnotherView() {
        reply.complete(buildJsonObject {})
        waitFor { home.value }
        assertNull(model.openTerminal(original))
    }

    @Test
    fun aLateReplyDoesNotCloseTheNewSelection() {
        // The pane strip only has room to show with the keyboard hidden.
        rule.runOnIdle {
            root.dispatchApplyWindowInsets(WindowInsets.Builder().setVisible(WindowInsets.Type.ime(), false).build())
        }
        rule.onNodeWithText("Second").performClick()
        val second = PaneId(config.id, "b2")
        waitFor { model.visiblePane == second }
        reply.complete(buildJsonObject {})
        waitFor { model.openTerminal(original) == null }
        assertEquals(second, model.visiblePane)
        assertFalse(home.value)
    }

    @Test
    fun aFailedCloseKeepsThePaneOpen() {
        reply.completeExceptionally(FakeRex.Fail("bad_request", "Rejected"))
        waitFor { ShadowToast.getTextOfLatestToast()?.startsWith("Couldn't close the pane") == true }
        assertEquals(original, model.visiblePane)
        assertFalse(home.value)
    }
}
