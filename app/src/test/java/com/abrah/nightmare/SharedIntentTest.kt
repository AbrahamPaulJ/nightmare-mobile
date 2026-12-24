package com.abrah.nightmare

import android.content.Intent
import android.net.Uri
import android.os.Parcelable
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Security review, 2026-12-24: the launcher activity is exported and takes shares, so any app in front writes the
 * extras it reads ([MainActivity.sharedUris]). A share brings addresses of pictures and nothing else: whatever else
 * sits in the stream extra is dropped where it is read, not found later on the copying thread.
 * ⚠ Not shown here: extras that cannot be read at all (a class only the sender has). Robolectric keeps a bundle made
 * in the test as objects, so nothing is unparcelled and nothing can fail; [MainActivity.sharedUris] catches that read.
 */
@RunWith(RobolectricTestRunner::class)
class SharedIntentTest {
    private val one = Uri.parse("content://another.app/pictures/1")
    private val two = Uri.parse("content://another.app/pictures/2")

    @Test
    fun aSharedPictureIsTaken() {
        assertEquals(listOf(one), MainActivity.sharedUris(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, one)))
        val several = Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(one, two))
        assertEquals(listOf(one, two), MainActivity.sharedUris(several))
    }

    @Test
    fun aShareOfSomethingElseBringsNoPicture() {
        val none = emptyList<Uri>()
        assertEquals(none, MainActivity.sharedUris(Intent(Intent.ACTION_SEND)))
        assertEquals(none, MainActivity.sharedUris(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, "some text")))
        assertEquals(none, MainActivity.sharedUris(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, Intent("another.app.ACTION"))))
        assertEquals(none, MainActivity.sharedUris(Intent(Intent.ACTION_SEND_MULTIPLE).putExtra(Intent.EXTRA_STREAM, one)))
        // ⚠ A plain open with a stream extra is no share.
        assertEquals(none, MainActivity.sharedUris(Intent(Intent.ACTION_MAIN).putExtra(Intent.EXTRA_STREAM, one)))
    }

    /** ⚠ Before Android 14 nothing checks what a shared list holds: the first other thing in it failed on the copying thread. */
    @Test
    fun aListOfMixedThingsKeepsItsPicturesOnly() {
        val mixed = arrayListOf<Parcelable>(one, Intent("another.app.ACTION"), two)
        val share = Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, mixed)
        assertEquals(listOf(one, two), MainActivity.sharedUris(share))
    }
}
