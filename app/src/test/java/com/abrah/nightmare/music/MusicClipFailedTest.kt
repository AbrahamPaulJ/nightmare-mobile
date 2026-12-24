package com.abrah.nightmare.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    /**
     * ⭐ Review of bd9e9956: with MP3 off, ACE-Step's and YuE2's own MP3 is deleted before the clip is made, so a
     * failed clip must encode the song again from its sound instead of publishing a file that is gone.
     */
    @Test
    fun aDeletedEngineMp3IsEncodedAgain() {
        assertTrue("ACE-Step or YuE2 after its MP3 was deleted", MusicNode.mp3NeedsEncode(fromEngine = true, engineFileThere = false))
        assertFalse("the engine's MP3 is kept as it is", MusicNode.mp3NeedsEncode(fromEngine = true, engineFileThere = true))
        assertTrue("Flash writes WAV only", MusicNode.mp3NeedsEncode(fromEngine = false, engineFileThere = true))
        assertTrue("Flash writes WAV only", MusicNode.mp3NeedsEncode(fromEngine = false, engineFileThere = false))
    }
}
