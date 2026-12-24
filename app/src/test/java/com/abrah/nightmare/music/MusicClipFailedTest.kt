package com.abrah.nightmare.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Review error-paths-3: a clip that could not be made says where the song is. The song was deleted before the
 * clip was made, so an encoder or mux failure lost minutes of engine work with MP3 off. ⚠ The failure itself needs
 * a phone's encoder: what is checked here is the sentence each case ends with.
 */
class MusicClipFailedTest {
    @Test
    fun aKeptSongIsNamedInTheFailure() {
        assertTrue(MusicNode.clipFailed(inMusic = true).endsWith("The song is saved in Music/Nightmare"))
        assertEquals("nothing claimed when nothing was kept", "the song could not be put into the clip", MusicNode.clipFailed(inMusic = false))
    }
}
