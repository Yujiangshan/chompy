package com.jeffarese.rexmobile.ui

import android.graphics.Typeface
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import com.jeffarese.rexmobile.terminal.RemoteSize
import com.jeffarese.rexmobile.terminal.TerminalViewport
import com.jeffarese.rexmobile.terminal.view.TestSession
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EinkTerminalTapTest {
    @Test fun wrappedChineseFilenameStaysOnPhoneButOtherTapsReachTheTerminal() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val viewport = TerminalViewport(activity.get(), Typeface.MONOSPACE)
            val view = viewport.terminalView
            val term = TestSession(40, 10) { view.onScreenUpdated() }
            viewport.remoteSize = RemoteSize(40, 10)
            activity.get().setContentView(FrameLayout(activity.get()).apply {
                addView(viewport, FrameLayout.LayoutParams(480, 800))
            })
            shadowOf(Looper.getMainLooper()).idle()
            viewport.attach(term.session)
            shadowOf(Looper.getMainLooper()).idle()
            val name = "對讀版本-1234567890-1234567890-1234567890.html"
            term.print("\u001b[?1049h\u001b[?1000h\u001b[?1006h$name\r\nOK")
            shadowOf(Looper.getMainLooper()).idle()
            term.typed.reset()
            val hits = mutableListOf<MediaTap>()
            view.setTapInterceptor { col, row, line ->
                val tap = readTap(view.mEmulator, col, row, line)
                if (tap.looksLikeFile()) { hits += tap; true } else false
            }
            fun tap(row: Int) {
                val time = SystemClock.uptimeMillis()
                val x = view.fontWidth * 1.5f
                val y = view.fontLineSpacingAndAscent + (row + 0.5f) * view.fontLineSpacing
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(time, time + action * 30, action, x, y, 0)
                    view.dispatchTouchEvent(event)
                    event.recycle()
                }
            }
            tap(0)
            tap(1)
            assertEquals(2, hits.size)
            assertTrue(hits.all { it.containsLabel(name) })
            assertEquals(0, term.typed.size())
            tap(2)
            assertTrue(term.typed.toString().contains("\u001b[<0;"))
        } finally {
            activity.pause().stop().destroy()
        }
    }
}
