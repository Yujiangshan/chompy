package com.jeffarese.rexmobile.terminal

import android.graphics.Typeface
import android.os.Looper
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import com.jeffarese.rexmobile.terminal.view.TestSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** In phone mode the size the view last asked for is the size it fits, whatever the remote has now. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalViewportSizeTest {
    private lateinit var activity: ActivityController<ComponentActivity>
    private lateinit var viewport: TerminalViewport
    private lateinit var term: TestSession
    private val wishes = mutableListOf<RemoteSize>()

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        viewport = TerminalViewport(activity.get(), Typeface.MONOSPACE)
        viewport.mode = TerminalViewport.Mode.PHONE
        term = TestSession(40, 10, onViewSize = { c, r -> wishes += RemoteSize(c, r) }) { viewport.terminalView.onScreenUpdated() }
        activity.get().setContentView(FrameLayout(activity.get()).apply { addView(viewport, FrameLayout.LayoutParams(480, 800)) })
        idle()
        viewport.attach(term.session)
        idle()
    }

    @After
    fun tearDown() = activity.pause().stop().destroy().let { }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun aFontThatFitsTheRemoteSizeStillAsksForIt() {
        viewport.phoneTextSize = BIG
        idle()
        val big = wishes.last()
        // The server has applied it.
        term.session.setRemoteSize(big.columns, big.rows)
        idle()

        // A smaller font asks for more, and before the server answers, the font goes back.
        viewport.phoneTextSize = SMALL
        idle()
        assertNotEquals(big, wishes.last())
        viewport.phoneTextSize = BIG
        idle()

        // The view fits the remote's size again, but the last thing it asked for was the smaller font's.
        assertEquals(big, wishes.last())
    }

    @Test
    fun theSavedFontIsMeasuredBeforeTheFirstLayout() {
        viewport.phoneTextSize = BIG
        idle()
        val saved = wishes.last()

        // A new viewport, as when coming back to the tab, given the saved size before it is laid out.
        val fresh = TerminalViewport(activity.get(), Typeface.MONOSPACE)
        val asked = mutableListOf<RemoteSize>()
        val session = TestSession(40, 10, onViewSize = { c, r -> asked += RemoteSize(c, r) })
        fresh.phoneTextSize = BIG
        fresh.mode = TerminalViewport.Mode.PHONE
        fresh.attach(session.session)
        activity.get().setContentView(FrameLayout(activity.get()).apply { addView(fresh, FrameLayout.LayoutParams(480, 800)) })
        idle()

        // Every size it asked for is the saved font's, none the default font's on the way there.
        assertEquals(listOf(saved), asked.distinct())
    }

    @Test
    fun phoneColumnsFitInsideTheSidePadding() {
        val side = (TerminalViewport.SIDE_PADDING_DP * viewport.resources.displayMetrics.density).toInt()
        val view = viewport.terminalView
        assertEquals(480 - 2 * side, view.width)
        assertEquals(side, view.left)
        assertEquals(((480 - 2 * side) / view.fontWidth).toInt(), wishes.last().columns)
    }

    /** The keyboard opening or closing: the view's height changes in steps, as the keyboard slides. */
    private fun slide(from: Int, to: Int) {
        for (i in 1..5) {
            viewport.layoutParams = viewport.layoutParams.apply { height = from + (to - from) * i / 5 }
            idle()
        }
    }

    /** The server has given the terminal the size the view asked for. */
    private fun applyWish() {
        term.session.setRemoteSize(wishes.last().columns, wishes.last().rows)
        idle()
        wishes.clear()
    }

    private val view get() = viewport.terminalView

    /** The bottom of the screen's row [row] as drawn, in the view's pixels. */
    private fun bottomOf(row: Int) = view.fontLineSpacingAndAscent + (row + 1) * view.fontLineSpacing - view.bottomLiftPixels

    @Test
    fun theKeyboardNeverResizesTheRemoteTerminal() {
        applyWish()
        term.printLines(0, 100)
        idle()
        val rows = term.emulator.mRows
        val gap = view.height - bottomOf(rows - 1)

        repeat(2) {
            viewport.keyboardShown = true
            slide(800, 420)
            assertEquals("a size asked for makes agents print the whole session again", emptyList<RemoteSize>(), wishes)
            assertEquals(rows, term.emulator.mRows)
            // The last row sits on the keyboard, where it sat on the bottom of the screen.
            assertEquals(view.height, bottomOf(rows - 1))

            // The tabs above come back only once the keyboard has gone: until then the view is taller by them.
            slide(420, 840)
            assertEquals("the text stays where it will end up", gap, view.height - bottomOf(rows - 1))
            slide(840, 800)
            viewport.keyboardShown = false
            idle()
            assertEquals(emptyList<RemoteSize>(), wishes)
            assertEquals(0, view.bottomLiftPixels)
            assertEquals(gap, view.height - bottomOf(rows - 1))
        }
    }

    @Test
    fun withoutAKeyboardAShorterViewStillAsksForFewerRows() {
        applyWish()
        slide(800, 420)
        assertTrue(wishes.last().rows < term.emulator.mRows)
    }

    @Test
    fun aNewTextSizeUnderTheKeyboardCountsRowsForTheWholeView() {
        viewport.phoneTextSize = BIG
        idle()
        applyWish()
        viewport.phoneTextSize = SMALL
        idle()
        val open = wishes.last()
        viewport.phoneTextSize = BIG
        viewport.keyboardShown = true
        slide(800, 420)
        viewport.phoneTextSize = SMALL
        idle()
        assertEquals(open, wishes.last())
    }

    @Test
    fun aScreenUsedOnlyAtItsTopStaysPutUnderTheKeyboard() {
        applyWish()
        term.print("$ ls\r\nREADME.md\r\n$ ")
        idle()
        viewport.keyboardShown = true
        slide(800, 420)
        assertEquals("the prompt would go off the top", 0, view.bottomLiftPixels)

        // As output fills the screen, it moves up just enough to keep the prompt in sight.
        term.printLines(0, term.emulator.mRows - 4)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertTrue(view.bottomLiftPixels > 0)
        assertEquals(view.height, bottomOf(term.emulator.cursorRow))
    }

    @Test
    fun anEditorsCursorStaysInSightUnderTheKeyboard() {
        applyWish()
        val rows = term.emulator.mRows
        term.print("${ESC}[?1049h" + (1..rows).joinToString("\r\n") { "text $it" })
        // The cursor on the second row, with text to the bottom of the screen.
        term.print("${ESC}[2;1H")
        idle()
        viewport.keyboardShown = true
        slide(800, 420)
        assertEquals(view.fontLineSpacing, view.bottomLiftPixels)

        term.print("${ESC}[$rows;1H")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertEquals(view.height, bottomOf(rows - 1))
    }

    private companion object {
        val ESC = 27.toChar()
        // Pixels, inside the phone-mode range at Robolectric's density.
        const val BIG = 22
        const val SMALL = 11
    }
}
