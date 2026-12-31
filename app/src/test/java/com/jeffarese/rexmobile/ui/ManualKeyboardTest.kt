package com.jeffarese.rexmobile.ui

import android.content.Context
import android.content.res.Configuration
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.jeffarese.rexmobile.FakeRex
import com.jeffarese.rexmobile.model.AppModel
import com.jeffarese.rexmobile.model.PaneId
import com.jeffarese.rexmobile.terminal.TerminalViewport
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What opens the keyboard while typing straight into a terminal, with and without Open keyboard manually. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class ManualKeyboardTest {
    @get:Rule val rule = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val rex = FakeRex("b1", "b2")
    private val model = AppModel(context, rex)
    private val config = model.hostStore.add("test", "fake.test")
    private val shown = mutableStateOf(true)
    private val hardware = mutableStateOf(false)
    private val input = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    private lateinit var root: View

    private val keyboardOpen get() = shadowOf(input).isSoftInputVisible

    private fun waitFor(condition: () -> Boolean) {
        rule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    }

    private fun viewport(view: View = root.rootView): TerminalViewport? = when (view) {
        is TerminalViewport -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { viewport(view.getChildAt(it)) }
        else -> null
    }

    /** Tells the screen the keyboard is [open], as the system does. */
    private fun insets(open: Boolean) {
        rule.runOnIdle {
            root.dispatchApplyWindowInsets(WindowInsets.Builder().setVisible(WindowInsets.Type.ime(), open).build())
        }
        rule.waitForIdle()
    }

    /** Closes the keyboard, as Back does. */
    private fun closeKeyboard() {
        rule.runOnIdle { input.hideSoftInputFromWindow(root.windowToken, 0) }
        insets(open = false)
        assertFalse(keyboardOpen)
    }

    private fun tapTerminal() {
        rule.runOnIdle { viewport()!!.onTap() }
        rule.waitForIdle()
    }

    private fun startTyping() {
        rule.onNodeWithContentDescription("Type straight into the terminal").performClick()
        waitFor { keyboardOpen }
        insets(open = true)
    }

    @Before
    fun open() {
        rex.block("b1").title = "First"
        rex.block("b2").title = "Second"
        model.onForeground()
        waitFor { model.connection(config.id)?.state?.value?.blocks?.get("b2")?.title == "Second" }
        rule.setContent {
            root = LocalView.current
            val configuration = Configuration(LocalConfiguration.current)
            if (hardware.value) configuration.hardKeyboardHidden = Configuration.HARDKEYBOARDHIDDEN_NO
            if (shown.value) CompositionLocalProvider(LocalConfiguration provides configuration) {
                RexTheme { TerminalScreen(model, Target(config.id, "s1", "w1", "b1"), onBack = {}) }
            }
        }
        waitFor { model.visiblePane == PaneId(config.id, "b1") }
        insets(open = false)
    }

    @After
    fun disconnect() {
        rule.runOnUiThread { shown.value = false }
        rule.waitForIdle()
        rule.runOnUiThread {
            listOf("b1", "b2").forEach { model.dropTerminal(PaneId(config.id, it)) }
            model.connections.value.forEach { it.disconnect() }
            model.scope.cancel()
        }
    }

    @Test
    fun aTapAndAnotherPaneOpenTheKeyboardByDefault() {
        startTyping()
        closeKeyboard()
        tapTerminal()
        waitFor { keyboardOpen }

        closeKeyboard()
        rule.onNodeWithText("Second").performClick()
        waitFor { model.visiblePane == PaneId(config.id, "b2") }
        waitFor { keyboardOpen }
    }

    @Test
    fun manuallyOnlyTheButtonOpensIt() {
        model.settings.openKeyboardManually.value = true
        startTyping()
        closeKeyboard()
        tapTerminal()
        assertFalse(keyboardOpen)

        rule.onNodeWithText("Second").performClick()
        waitFor { model.visiblePane == PaneId(config.id, "b2") }
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        assertFalse(keyboardOpen)

        // Still typing straight in: the button brings the keyboard back, and then goes to the message box.
        rule.onNodeWithContentDescription("Open the keyboard").performClick()
        waitFor { keyboardOpen }
        insets(open = true)
        rule.onNodeWithContentDescription("Use the message box").performClick()
        rule.onNodeWithContentDescription("Type straight into the terminal").assertExists()
    }

    @Test
    fun withAHardwareKeyboardTheButtonStillGoesToTheMessageBox() {
        hardware.value = true
        model.settings.openKeyboardManually.value = true
        rule.onNodeWithContentDescription("Type straight into the terminal").performClick()
        rule.onNodeWithContentDescription("Use the message box").performClick()
        rule.onNodeWithContentDescription("Type straight into the terminal").assertExists()
    }
}
