package com.abrah.nightmare.vlm

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.MinorSafety
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The prompts of Describe and Enhance (the user, 2026-12-29): the app's own always stays, a person's own are kept and one is the default. */
@RunWith(RobolectricTestRunner::class)
class PromptStoreTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val prefs get() = app.getSharedPreferences("vlm", 0)
    private val tags = PromptSlot(PromptKind.DESCRIBE_TAGS)

    @Before
    @After
    fun clean() { prefs.edit().clear().commit() }

    /** ⚠ A changed text of 1.6.493 and before is somebody's work: it becomes the first of the list and stays what runs. */
    @Test
    fun theOldChangedTextBecomesTheDefault() {
        prefs.edit().putString("enhance_text:moss", "Always at night.").commit()
        assertEquals("Always at night.", PromptStore.own(app, PromptSlot(PromptKind.ENHANCE_MOSS)))
        val one = PromptStore.items(app, PromptKind.ENHANCE_MOSS).single()
        assertEquals("My prompt", one.name)
        assertEquals("moved once", listOf(one), PromptStore.items(app, PromptKind.ENHANCE_MOSS))
        assertFalse(prefs.contains("enhance_text:moss"))
        for (k in PromptKind.entries - PromptKind.ENHANCE_MOSS) assertNull("$k", PromptStore.own(app, PromptSlot(k)))
        // ⚠ With a picture in the flow too: their instructions must not stop without a word.
        for (s in PromptScene.entries) assertEquals("$s", "Always at night.", PromptStore.own(app, PromptSlot(PromptKind.ENHANCE_MOSS, s)))
    }

    /** ⭐ A scene runs the plain slot's default until it has one of its own, the app's own included. */
    @Test
    fun aSceneFollowsThePlainDefaultUntilItHasItsOwn() {
        val plain = PromptSlot(PromptKind.ENHANCE_PROSE)
        val edit = PromptSlot(PromptKind.ENHANCE_PROSE, PromptScene.EDIT)
        val mine = PromptStore.save(app, plain, null, "Mine", "Short.", default = true)
        assertEquals(mine, PromptStore.default(app, edit))
        PromptStore.setDefault(app, edit, null)
        assertNull("the app's own, chosen for the scene", PromptStore.own(app, edit))
        assertEquals("Short.", PromptStore.own(app, plain))
        assertEquals("the others follow on", "Short.", PromptStore.own(app, edit.copy(scene = PromptScene.IMAGE)))
        val swap = PromptStore.save(app, edit, null, "Edit", "Only the hat.", default = true)
        assertEquals("Only the hat.", PromptStore.own(app, edit))
        PromptStore.delete(app, edit.kind, swap.id)
        assertEquals("gone: what the plain slot runs", "Short.", PromptStore.own(app, edit))
    }

    /** ⚠ A list that cannot be read whole gives what can be, and is not lost under the next save. */
    @Test
    fun aBadItemCostsOnlyItself() {
        val good = "{\"id\":\"a\",\"name\":\"A\",\"text\":\"a\"}"
        val stored = "{\"defaults\":{\"plain\":\"a\"},\"items\":[{\"id\":\"b\"},$good,7]}"
        prefs.edit().putString("prompts:describe_tags", stored).commit()
        assertEquals(listOf(SavedPrompt("a", "A", "a")), PromptStore.items(app, tags.kind))
        assertEquals("a", PromptStore.own(app, tags))
        PromptStore.save(app, tags, null, "C", "c", default = false)
        assertEquals(listOf("A", "C"), PromptStore.items(app, tags.kind).map { it.name })
        assertEquals(stored, prefs.getString("prompts_unread:describe_tags", null))
        prefs.edit().putString("prompts:describe_tags", "{\"items\":[").commit()
        assertEquals(0, PromptStore.items(app, tags.kind).size)
        PromptStore.save(app, tags, null, "D", "d", default = false)
        assertEquals("{\"items\":[", prefs.getString("prompts_unread:describe_tags", null))
        assertEquals("not again for a whole one", "D", PromptStore.items(app, tags.kind).single().name)
    }

    /** ⭐ Typing over the app's own starts ONE prompt; the app's text is stored nowhere. */
    @Test
    fun typingOverTheAppsOwnMakesOneOfOnesOwn() {
        assertNull(PromptStore.own(app, tags))
        for (n in 1..3) PromptStore.type(app, tags, tags.builtIn + "!".repeat(n))
        assertEquals(tags.builtIn + "!!!", PromptStore.items(app, tags.kind).single().text)
        PromptStore.setDefault(app, tags, null)
        assertNull("the app's own again", PromptStore.own(app, tags))
        assertEquals("the person's stays in the list", 1, PromptStore.items(app, tags.kind).size)
        PromptStore.type(app, tags, "second")
        assertEquals(listOf("My prompt", "My prompt 2"), PromptStore.items(app, tags.kind).map { it.name })
    }

    @Test
    fun whatBeganAndCameToNothingIsNoPrompt() {
        for (end in listOf("", "  ", tags.builtIn)) {
            PromptStore.type(app, tags, "x")
            PromptStore.type(app, tags, end)
            assertTrue("a blank one is never stored", PromptStore.items(app, tags.kind).all { it.text.isNotBlank() })
            PromptStore.settle(app, tags, before = null, text = end)
            assertEquals("'$end'", emptyList<SavedPrompt>(), PromptStore.items(app, tags.kind))
        }
        // ⚠ An older one that was emptied gets its text back: Delete is the way to lose it.
        val old = PromptStore.save(app, tags, null, "Clothes", "Only the clothes.", default = true)
        PromptStore.type(app, tags, "")
        assertEquals("at once, not only when the window closes", "Only the clothes.", PromptStore.own(app, tags))
        PromptStore.settle(app, tags, before = old.id, text = "")
        assertEquals(old, PromptStore.default(app, tags))
    }

    @Test
    fun theDefaultMovesAndADeletedOneLeavesTheAppsOwn() {
        val a = PromptStore.save(app, tags, null, "A", "a", default = true)
        val b = PromptStore.save(app, tags, null, "B", "b", default = false)
        assertEquals("a", PromptStore.own(app, tags))
        PromptStore.setDefault(app, tags, b.id)
        assertEquals("b", PromptStore.own(app, tags))
        PromptStore.delete(app, tags.kind, a.id)
        assertEquals("b", PromptStore.own(app, tags))
        PromptStore.save(app, tags, b.id, "B2", "b2", default = false)
        assertNull("switched off: the app's own", PromptStore.own(app, tags))
        assertEquals(listOf("B2"), PromptStore.items(app, tags.kind).map { it.name })
        PromptStore.setDefault(app, tags, b.id)
        PromptStore.delete(app, tags.kind, b.id)
        assertNull(PromptStore.own(app, tags))
    }

    /** ⚠ The app's fixed words stand in front of a person's own in Describe too, and a layout in another form is not lost. */
    @Test
    fun aDescribeWithOnesOwnInstructions() {
        for (s in VisionPrompts.Style.entries) {
            val plain = VisionPrompts.ask(s)
            assertEquals("$s", plain, VisionPrompts.ask(s, own = null))
            val own = VisionPrompts.ask(s, own = "Only the clothes.")
            assertEquals("$s", plain.system, own.system)
            assertEquals("$s", "Only the clothes.", own.user)
            assertEquals("$s: Try again differs", 7, VisionPrompts.ask(s, null, seed = 7).seed)
            assertEquals("$s", s.kind.builtIn, plain.user)
        }
        val prose = "A long sentence about the red woollen winter coat which the person wears, with its buttons and its collar."
        for (s in VisionPrompts.Style.entries) assertEquals("$s", prose, VisionPrompts.finishOwn(s, prose))
        assertEquals("One.\n\nTwo.", VisionPrompts.finishOwn(VisionPrompts.Style.PROSE, "One.\n\nTwo."))
        assertEquals("red coat, long hair", VisionPrompts.finishOwn(VisionPrompts.Style.TAGS, "Red_coat, long hair"))
        assertNotNull(VisionPrompts.layout("{\"caption\":\"x\",\"items\":[{\"label\":\"object\",\"caption\":\"a cup\",\"bbox\":[1,1,500,500]}]}"))
    }

    /** ⚠ Screened like the idea, and none of the app's own texts, which a person starts from, may trip it. */
    @Test
    fun onesOwnInstructionsAreScreened() {
        for (k in PromptKind.entries) for (s in PromptScene.entries + null) assertFalse("$k $s", MinorSafety.refuses(PromptSlot(k, s).builtIn))
        var ran = 0
        val r = runCatching { PromptEnhance.write(PromptEnhance.Target.TAGS, "a cat", 1, own = "1girl, loli, nude") { ran++; "cat" } }
        assertTrue(r.exceptionOrNull() is MinorSafety.Refused)
        assertEquals("the model never saw it", 0, ran)
        val photo = android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
        val d = runCatching { VisionDescriber.describe(app, photo, VisionPrompts.Style.TAGS, own = "1girl, loli, nude") }
        assertTrue(d.exceptionOrNull() is MinorSafety.Refused)
    }

    /** ⚠ A picture takes 1024 tokens of the context: long instructions beside one need the larger one. */
    @Test
    fun aPictureCountsInTheContext() {
        for (s in VisionPrompts.Style.entries) assertEquals("$s", PromptSources.CTX, PromptSources.ctxFor(VisionPrompts.ask(s), 1024))
        val long = VisionPrompts.ask(VisionPrompts.Style.TAGS, "word ".repeat(1300))
        assertEquals(PromptSources.CTX, PromptSources.ctxFor(long))
        assertEquals(2 * PromptSources.CTX, PromptSources.ctxFor(long, 1024))
    }

    /** ⭐ One list per way of writing, a default per scene: a swap prompt for Inpaint does not run in Text to image. */
    @Test
    fun aSceneHasItsOwnDefault() {
        val plain = PromptSlot(PromptKind.ENHANCE_TAGS)
        val inpaint = PromptSlot(PromptKind.ENHANCE_TAGS, PromptScene.INPAINT)
        val swap = PromptStore.save(app, inpaint, null, "Swap", "Put the new one there.", default = true)
        assertEquals("Put the new one there.", PromptStore.own(app, inpaint))
        assertNull(PromptStore.own(app, plain))
        assertNull(PromptStore.own(app, inpaint.copy(scene = PromptScene.EDIT)))
        assertEquals("in the one list", listOf(swap), PromptStore.items(app, plain.kind))
        PromptStore.setDefault(app, plain, swap.id)
        PromptStore.setDefault(app, inpaint, null)
        assertEquals("the other slot keeps it", "Put the new one there.", PromptStore.own(app, plain))
        PromptStore.delete(app, plain.kind, swap.id)
        assertNull(PromptStore.own(app, plain))
    }
}
