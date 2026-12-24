package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.music.MusicModel
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Review music-4: an imported YuE2 downloads YuE2's VAE alone ([HarnessViewModel.installMusicYueVae]). The YuE2 3B
 * card then said Not installed with 0 bytes and no Delete, so its 530 MB stayed on the phone where Models could not
 * free it. With any YuE2 file there and YuE2 3B not whole, the card is Incomplete (Repair, and Delete in its menu) and
 * says what is on disk.
 */
@RunWith(RobolectricTestRunner::class)
class YueVaeCardTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @After fun stop() {
        vm.viewModelScope.cancel()
        MusicModel.YUE_FILES.dir(app).deleteRecursively()
    }

    @Test
    fun theVaeAloneShowsOnTheCardWithDelete() {
        MusicModel.YUE_FILES.dir(app).deleteRecursively()
        vm.refreshMusicYue()
        val none = vm.musicYueRow!!
        assertFalse("nothing there: Not installed", none.partial)
        assertEquals(0L, none.onDisk)

        val vae = MusicModel.yueFile(app, MusicModel.YUE_VAE)
        vae.parentFile!!.mkdirs()
        vae.writeBytes(ByteArray(4096))
        vm.refreshMusicYue()
        val row = vm.musicYueRow!!
        assertFalse(row.installed)
        assertTrue("the VAE alone: Incomplete, so its menu has Delete", row.partial)
        assertEquals("its bytes are counted", 4096L, row.onDisk)
    }
}
