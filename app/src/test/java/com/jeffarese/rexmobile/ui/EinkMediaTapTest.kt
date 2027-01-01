package com.jeffarese.rexmobile.ui

import org.junit.Assert.*
import org.junit.Test

class EinkMediaTapTest {
    private val first = "http://localhost:18790/preview/" + "a".repeat(32)
    private val second = first.replace("aaaa", "bbbb")
    private fun item(name: String, id: String = "1") = RecentMediaItem(id, name, "take-$id", "video", first)

    @Test fun newLabelsAreClaimedBeforeAnyRecentListArrives() {
        for (name in listOf("對讀稿.html", "clip.MP4", "畫面 1.png", "test.Aac", "音訊.mp3", "long-cut.webm")) {
            val tap = MediaTap("│  $name   │", 4)
            assertTrue(name, tap.looksLikeFile())
            assertTrue(tap.candidates(emptyList()).isEmpty())
            assertEquals(listOf(item(name)), tap.candidates(listOf(item(name))))
        }
    }

    @Test fun twoFoldersDoNotSilentlyPickTheFirstResult() {
        val tap = MediaTap("片段.mp4", 0)
        val choices = listOf(item("片段.mp4"), item("片段.mp4", "2"))
        assertEquals(choices, tap.candidates(choices + choices))
        assertEquals(2, tap.links(listOf("片段.mp4" to first, "片段.mp4" to second), null).size)
    }

    @Test fun wholeNamesAndTapPositionsMatter() {
        val row = "old-film.mp4    film.mp4"
        val recent = listOf(item("film.mp4"), item("old-film.mp4", "2"))
        assertEquals("2", MediaTap(row, 5).candidates(recent).single().id)
        assertEquals("1", MediaTap(row, 18).candidates(recent).single().id)
        assertFalse(MediaTap(row, 14).looksLikeFile())
        assertFalse(MediaTap("film.mp4.bak", 2).looksLikeFile())
        assertFalse(MediaTap("確認    draft.mp3", 0).looksLikeFile())
        assertFalse(MediaTap("README.md", 3).looksLikeFile())
        assertTrue(MediaTap("film.mp4", 3).links(listOf("other.mp4" to first), null).isEmpty())
    }

    @Test fun visibleUrlAndOscLabelUseLocalNetwork() {
        val mapped = rewriteLocalPreviewUrl(first, null)
        assertFalse(mapped.contains("localhost"))
        assertEquals(mapped, MediaTap(first, 20).links(emptyList(), null).single().resolvedUrl)
        assertEquals(mapped, MediaTap("試聽", 1).links(listOf("試聽" to first), null).single().resolvedUrl)
        assertEquals("/tmp/照片.jpg", MediaTap("/tmp/照片.jpg", 6).path())
    }
}
