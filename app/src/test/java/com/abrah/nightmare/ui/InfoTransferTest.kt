package com.abrah.nightmare.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ⭐ GitHub #33: which Info rows can go to the open flow, and as what. */
class InfoTransferTest {

    private val words: (Int) -> String = {
        when (it) {
            com.abrah.nightmare.R.string.transfer_prompt -> "Prompt"
            com.abrah.nightmare.R.string.transfer_negative -> "Negative"
            else -> "Seed"
        }
    }

    @Test
    fun promptNegativeAndARealSeedTransfer() {
        assertEquals(TransferItem.Prompt("a cat"), transferItemOf("Prompt", "a cat", words))
        assertEquals(TransferItem.Negative("blurry"), transferItemOf("Negative", "blurry", words))
        assertEquals(TransferItem.Seed("1563986482"), transferItemOf("Seed", " 1563986482 ", words))
        // ⚠ "0" is "new every Run", and a seed nobody rolled is not a seed to lock.
        assertNull(transferItemOf("Seed", "0", words))
        assertEquals(TransferItem.Seed("18446744073709551615"), transferItemOf("Seed", "18446744073709551615", words))
        assertNull(transferItemOf("Seed", "random", words))
        assertNull(transferItemOf("Model", "Qwen Image 2.1 Turbo", words))
    }
}
