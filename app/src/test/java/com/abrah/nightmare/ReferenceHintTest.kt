package com.abrah.nightmare

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ The Reference size hint is true on every chip: it said a reference is encoded "at your output size", and below the
 * 8 Elite it is capped at about half a megapixel ([BackendProcess.REF_CAP_PIXELS]).
 */
@RunWith(RobolectricTestRunner::class)
class ReferenceHintTest {
    @Test
    fun noLanguagePromisesTheOutputSize() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val claims = mapOf(
            "en" to "output size", "ru" to "размером результата", "zh" to "输出尺寸", "ja" to "出力サイズ", "ko" to "출력 크기",
        )
        val said = claims.map { (lang, claim) ->
            val c = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) }
            val hint = app.createConfigurationContext(c).getString(R.string.hint_reference_edge)
            assertFalse("$lang: $hint", claim in hint)
            hint
        }
        assertEquals("five languages, each its own", 5, said.toSet().size)
    }
}
