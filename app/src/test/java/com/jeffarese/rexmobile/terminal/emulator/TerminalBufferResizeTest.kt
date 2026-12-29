package com.jeffarese.rexmobile.terminal.emulator

import com.jeffarese.rexmobile.terminal.view.TestSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TerminalBufferResizeTest {
    @Test
    fun aWiderScreenCanNeedMoreStylesEvenWhenAllRowOffsetsFit() {
        // Both grids have 8,100 text offsets. The second grid needs 50 more cell styles.
        val t = TestSession(80, 100)
        try {
            val screen = t.emulator.screen
            screen.allocateFullLineIfNecessary(0)
            t.session.setRemoteSize(161, 50)
            t.print("\u001b[50;161H\u001b[31mZ\u001b[0m")
            assertEquals("Z", screen.getSelectedText(160, 49, 160, 49))
            assertNotEquals(screen.getStyleAt(49, 159), screen.getStyleAt(49, 160))
            t.session.setRemoteSize(80, 100)
            assertEquals(80, screen.allocateFullLineIfNecessary(99).spaceUsed)
        } finally {
            t.session.release()
        }
    }
}
