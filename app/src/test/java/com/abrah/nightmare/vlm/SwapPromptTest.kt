package com.abrah.nightmare.vlm

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** ⭐ The character swap's rules against the study's own answers (`LocalDream/charswap-1229/app`): the same words, sentence by sentence. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwapPromptTest {
    /** ⭐ The app's own table, read as the app reads it. */
    private val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    private val names get() = table

    companion object {
        // ⚠ Read once for the class: it is most of what a test here costs.
        private val table by lazy { SwapNames.load(androidx.test.core.app.ApplicationProvider.getApplicationContext()) }
    }
    private val cases = JSONObject(javaClass.getResourceAsStream("/charswap/cases.json")!!.bufferedReader().readText())

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun JSONObject.text(k: String) = if (isNull(k)) null else getString(k)

    /** ⚠ Without the table the swap is not offered at all, and nothing else would say so. */
    @Test
    fun theTableIsInTheApp() {
        org.junit.Assert.assertTrue(SwapNames.here(app))
        org.junit.Assert.assertNotNull(names.resolve("replace her with hatsune miku", emptyMap()))
    }

    @Test
    fun everySentenceFindsTheStudysCharacter() {
        val wrong = cases.getJSONArray("names").objects().mapNotNull { c ->
            val say = c.getString("say")
            val split = names.split(say)
            val f = names.resolve(say, SwapPrompt.lines(c.getString("name_answer")))
            val want = listOf(c.getJSONArray("split").getString(0), c.getJSONArray("split").getString(1), c.text("who"), c.getString("how"))
            val got = listOf(split.first, split.second, f?.row?.tag, f?.how ?: "none")
            if (want == got) null else "$say: $got, not $want"
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    @Test
    fun everyPromptIsTheStudys() {
        for (c in cases.getJSONArray("prompts").objects()) {
            val box = c.getJSONArray("box").let { b -> DoubleArray(4) { b.getDouble(it) } }
            val r = SwapPrompt.join(names, c.getString("say"), c.getString("name"), c.getString("people"), c.getString("scene"), c.text("plain"), box)
            assertEquals(c.getString("id"), c.text("prompt"), r?.prompt)
        }
    }

    private val second = JSONObject(javaClass.getResourceAsStream("/charswap/cases-second-picture.json")!!.bufferedReader().readText())

    /** ⭐ The look from a second picture: the study's question, all its answers, sentences and prompts. */
    @Test
    fun theSecondPictureIsReadAsInTheStudy() {
        assertEquals(second.getString("question"), SwapLook.QUESTION)
        assertEquals(second.getInt("max_tokens"), SwapLook.MOST)
        fun JSONArray.texts() = (0 until length()).map { getString(it) }
        val looks = second.getJSONArray("looks").objects()
        val wrong = looks.mapNotNull { c ->
            val want = c.optJSONObject("look")?.let { SwapLook.Look(it.getString("sex"), it.getJSONArray("looks").texts()) }
            SwapLook.look(c.getString("raw")).let { if (it == want) null else "${c.getString("raw")}: $it, not $want" }
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
        assertEquals("nothing left out", 88, looks.size)
        for (c in second.getJSONArray("sentences").objects()) {
            assertEquals(c.getString("cut"), SwapLook.cut(c.getString("say")))
            assertEquals(c.getString("say"), c.getBoolean("named"), SwapLook.named(names.split(c.getString("cut"))))
        }
        for (c in second.getJSONArray("prompts").objects()) {
            val box = c.getJSONArray("box").let { b -> DoubleArray(4) { b.getDouble(it) } }
            val r = SwapPrompt.join(names, c.getString("say"), c.getString("name"), c.getString("people"), c.getString("scene"), c.text("plain"), box, SwapLook.look(c.getString("raw_look"))!!)
            assertEquals(c.getString("say"), c.text("prompt"), r?.prompt)
        }
    }

    /** ⚠ The second picture goes to its one question and to no other, and one that shows nobody costs the swap nothing when a name is there. */
    @Test
    fun theSecondPictureAnswersOneQuestion() {
        val theirs = picture(Color.RED)
        var answer = """{"sex": "girl", "hair_length": "long", "hair_colour": "green", "eyes": "red", "clothes": ["white dress"], "marks": []}"""
        val asked = ArrayList<Pair<String, Bitmap?>>()
        fun write(say: String) = SwapPrompt.write({ names }, say, picture(Color.WHITE), doubleArrayOf(90.0, 90.0, 460.0, 1000.0), theirs) { ask, photo ->
            asked += ask.user to photo
            when (ask.user) { SwapLook.QUESTION -> answer; SwapPrompt.PEOPLE -> two; else -> if (photo == null) "in: Kakashi Hatake\nfrom: Naruto" else "standing" }
        }!!
        val unnamed = write("replace her with the girl in this picture")
        assertEquals(listOf(SwapLook.QUESTION), asked.filter { it.second === theirs }.map { it.first })
        assertEquals("no name asked for", 0, asked.count { it.second == null })
        assertEquals("" to true, unnamed.character to unnamed.fromPicture)
        org.junit.Assert.assertTrue(unnamed.prompt, "on the left a girl, long hair, green hair, red eyes, white dress" in unnamed.prompt)
        val named = write("make her kakashi from naruto in the attached image")
        org.junit.Assert.assertTrue(named.prompt, named.prompt.startsWith("2boys, ") && "hatake kakashi" in named.prompt && "green hair" in named.prompt)
        answer = "{}"
        val usual = write("make her kakashi from naruto")
        assertEquals("hatake kakashi" to false, usual.character to usual.fromPicture)
        assertThrows(SwapPrompt.NoLook::class.java) { write("replace her with the girl in this picture") }
        // ⚠ What the picture is read as is screened before it is used, and none of the study's own answers trips it.
        answer = """{"sex": "girl", "hair_colour": "green", "eyes": "red", "clothes": ["nude"], "marks": ["child"]}"""
        assertThrows(com.abrah.nightmare.MinorSafety.Refused::class.java) { write("make her kakashi from naruto") }
        answer = """{"sex": "girl", "hair_colour": "green", "eyes": "red", "clothes": ["yellow dress"], "marks": ["child"]}"""
        assertEquals("a dressed child is no refusal", true, write("make her kakashi from naruto").fromPicture)
        for (c in second.getJSONArray("looks").objects()) org.junit.Assert.assertFalse(c.getString("raw"), com.abrah.nightmare.MinorSafety.refuses(c.getString("raw").replace("\"sex\":", "")))
    }

    private fun picture(back: Int, draw: (Canvas) -> Unit = {}) = Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888).also { it.eraseColor(back); draw(Canvas(it)) }
    private val whole = doubleArrayOf(0.0, 0.0, 1000.0, 1000.0)
    private val two = """[{"bbox_2d": [100, 100, 450, 990], "sex": "woman", "hair": "red, long", "eyes": "green", "clothes": "red dress"},
        {"bbox_2d": [550, 100, 900, 990], "sex": "man", "hair": "black, short", "eyes": "not visible", "clothes": "grey suit"}, {"bbox_2d": [1, 2"""

    /** ⭐ Three questions, the picture with two of them, and the mask says who goes. */
    @Test
    fun theOneInTheMaskGoes() {
        val asked = ArrayList<Pair<String, Boolean>>()
        val r = SwapPrompt.write({ names }, "make her kakashi from naruto", picture(Color.WHITE), doubleArrayOf(90.0, 90.0, 460.0, 1000.0)) { ask, photo ->
            asked += ask.user to (photo != null)
            when (ask.maxTokens) { 60 -> "in: Kakashi Hatake\nfrom: Naruto"; 420 -> two; else -> "standing, street, blue eyes, upper body" }
        }!!
        assertEquals(listOf(SwapPrompt.NAME.replace("{who}", "make her kakashi from naruto") to false, SwapPrompt.PEOPLE to true, SwapPrompt.SCENE_PLAIN to true), asked)
        assertEquals("hatake kakashi", r.character)
        assertEquals("a girl, long red hair, green eyes, red dress", r.goes)
        val start = "2boys, standing, upper body, simple background, white background, on the left hatake kakashi, "
        assertEquals(start, r.prompt.take(start.length))
        assertEquals("on the right a boy, short black hair, grey suit", r.prompt.substring(r.prompt.indexOf("on the right")))
    }

    @Test
    fun nobodyFoundAsksNothingMore() {
        var n = 0
        assertNull(SwapPrompt.write({ names }, "make her zzyzx", picture(Color.WHITE), whole) { _, _ -> n++; "in: nobody\nfrom: nothing" })
        assertEquals(1, n)
    }

    /** ⚠ The app's one line holds here too: the sentence before the model reads it, the prompt before it is shown. */
    @Test
    fun aRefusedSentenceNeverReachesTheModel() {
        assertThrows(com.abrah.nightmare.MinorSafety.Refused::class.java) {
            SwapPrompt.write({ names }, "a naked child", picture(Color.WHITE), whole) { _, _ -> error("asked") }
        }
    }

    @Test
    fun aPlainBackgroundIsNamed() {
        fun colour(b: Bitmap, vararg people: DoubleArray): String? {
            val s = Bitmap.createScaledBitmap(b, 384, 512, true)
            return SwapPrompt.plain(IntArray(384 * 512).also { s.getPixels(it, 0, 384, 0, 0, 384, 512) }, 384, 512, people.toList())
        }
        for ((c, n) in listOf(0xFFFFFFFF to "white", 0xFF101010 to "black", 0xFF808080 to "grey", 0xFF3060E0 to "blue", 0xFFE8D8B8 to "beige", 0xFFE02020 to "red")) {
            assertEquals(n, colour(picture(c.toInt())))
        }
        val dark = Paint().apply { color = Color.BLACK }
        val person = picture(Color.WHITE) { it.drawRect(200f, 200f, 700f, 1200f, dark) }
        assertEquals("the person is not the background", "white", colour(person, doubleArrayOf(220.0, 160.0, 780.0, 1000.0)))
        assertNull("half of it is something else", colour(person))
        assertNull(colour(picture(Color.WHITE) { it.drawRect(0f, 0f, 450f, 1200f, dark) }))
    }

    @Test
    fun theMasksBox() {
        val m = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        assertNull(SwapPrompt.boxOf(m))
        Canvas(m).drawRect(50f, 20f, 100f, 100f, Paint().apply { color = Color.WHITE; isAntiAlias = false })
        assertArrayEquals(doubleArrayOf(250.0, 200.0, 500.0, 1000.0), SwapPrompt.boxOf(m), 0.0)
    }

    private fun swap(say: String, name: String, people: String, scene: String, from: SwapNames = names) =
        SwapPrompt.write({ from }, say, picture(Color.WHITE), whole) { ask, _ -> when (ask.maxTokens) { 60 -> name; 420 -> people; else -> scene } }

    private fun one(sex: String, clothes: String = "yellow dress") =
        """[{"bbox_2d": [100, 100, 450, 990], "sex": "$sex", "hair": "red, long", "eyes": "green", "clothes": "$clothes"}]"""

    /** ⚠⚠ The check reads what the model wrote, before the rules shorten it: each half alone in its own answer, and gone from the prompt. */
    @Test
    fun theAnswersAreScreenedAsTheyWereWritten() {
        val kakashi = "in: Kakashi Hatake\nfrom: Naruto"
        fun refused(people: String, scene: String, from: SwapNames = names) {
            assertThrows(com.abrah.nightmare.MinorSafety.Refused::class.java) { swap("make her kakashi from naruto", kakashi, people, scene, from) }
        }
        refused(one("little girl"), "nude, standing")
        refused(one("little girl", "nude"), "standing")
        refused(one("woman"), "nude, little girl, standing")
        // ⭐ Dressed and ordinary passes, a child in the picture too.
        for (sex in listOf("little girl", "woman")) org.junit.Assert.assertNotNull(swap("make her kakashi from naruto", kakashi, one(sex), "standing, street"))
        // ⭐ The character's row, with the words about them that no prompt holds.
        val row = SwapNames.parse(sequenceOf("hatake_kakashi\tcopy\tchild kakashi naruto ninja\t5000\t1boy\tnaruto\tgrey_hair,mask"))
        refused(one("woman"), "nude, standing", row)
        val dressed = swap("make her kakashi from naruto", kakashi, one("woman"), "standing", row)!!
        org.junit.Assert.assertFalse(dressed.prompt, "child" in dressed.prompt)
    }

    /** ⭐ The table has Latin names only: for others the model's answer is the name, and without one nobody is found. */
    @Test
    fun aNameInOtherLettersIsTheModels() {
        for (say in listOf("レムに変えて", "렘으로 바꿔줘", "把她换成雷姆", "замени её на Рем")) {
            assertEquals(say, "rem_(re:zero)", names.resolve(say, SwapPrompt.lines("in: Rem\nfrom: Re:Zero"))?.row?.tag)
            assertNull(say, names.resolve(say, emptyMap()))
        }
    }

    @Test
    fun aSeriesOrAPlaceWithToOrForInIt() {
        assertEquals("lala" to "to love ru", names.split("make her Lala from To Love Ru"))
        for (guess in listOf(emptyMap(), SwapPrompt.lines("in: Lala Satalin Deviluke\nfrom: To Love Ru"))) {
            assertEquals("lala_satalin_deviluke", names.resolve("make her Lala from To Love Ru", guess)?.row?.tag)
        }
        val rem = SwapPrompt.lines("in: Rem\nfrom: Re:Zero")
        for (say in listOf("replace her with Rem for a beach scene", "change her to rem for a walk with a dog")) assertEquals(say, "rem_(re:zero)", names.resolve(say, rem)?.row?.tag)
    }

    /** ⚠ Beside a second picture the box may hold an ordinary prompt: no name is looked for in it. */
    @Test
    fun onlyAClearNameIsLookedUpBesideASecondPicture() {
        for (say in listOf("a girl in a park", "1girl, standing, street", "a woman sitting in a garden", "replace her with the girl", "", "use the attached picture"))
            org.junit.Assert.assertFalse(say, names.clearly(say))
        for (say in listOf("replace her with frieren", "make her miku", "make her kakashi from naruto", "hatsune miku", "swap him for levi from attack on titan"))
            org.junit.Assert.assertTrue(say, names.clearly(say))
    }

    /** ⚠ A broken list of people is no "solo"; an entry cut off behind two good ones, or an empty list, is as before. */
    @Test
    fun aBrokenListOfPeopleIsSaid() {
        val bad = """[{"bbox_2d": [100, 100, 450, 990], "sex": "woman", "hair": "red"}, {"bbox_2d": [550, 100, 900"""
        for (people in listOf(bad, """[{"bbox_2d": "left", "sex": "woman"}]""", "There are two people in this picture, a woman and a man.")) {
            assertThrows(SwapPrompt.Unreadable::class.java) { swap("make her kakashi from naruto", "in: Kakashi Hatake\nfrom: Naruto", people, "standing") }
        }
        for (people in listOf(two, "[]", one("woman"))) org.junit.Assert.assertFalse(people, SwapPrompt.broken(people))
    }

    /** ⚠⚠ The shipped table holds no explicit word anywhere, the words a character is found by included. */
    @Test
    fun noEntryOfTheTableIsExplicit() {
        val lines = java.util.zip.GZIPInputStream(app.assets.open(SwapNames.ASSET)).bufferedReader().readLines()
        org.junit.Assert.assertTrue("the whole table", lines.size > 15_000)
        // ⭐ Asked of the check itself, each entry beside a word of its first list: only the second list can refuse it then.
        // ⚠ Three keep one that is their own name or their series' title.
        assertEquals(
            setOf("naked_snake", "azuki_azusa", "tsutsukakushi_tsukiko"),
            lines.filter { com.abrah.nightmare.MinorSafety.refuses("child " + it) }.map { it.substringBefore('\t') }.toSet(),
        )
    }

    /** ⭐ A character whose entry says child works dressed, and is refused once the sentence or an answer is explicit: the entry is still read. */
    @Test
    fun aChildCharacterWorksDressedAndIsRefusedOtherwise() {
        val becky = names.resolve("make her becky blackbell from spy x family", emptyMap())!!.row
        assertEquals("becky_blackbell", becky.tag)
        org.junit.Assert.assertTrue("the entry says so", com.abrah.nightmare.MinorSafety.refuses(names.whole(becky) + " nude"))
        val name = "in: Becky Blackbell\nfrom: Spy x Family"
        val say = "make her becky blackbell from spy x family"
        assertEquals("becky blackbell", swap(say, name, one("woman"), "standing, classroom")!!.character)
        fun refused(say: String, people: String, scene: String) {
            assertThrows(com.abrah.nightmare.MinorSafety.Refused::class.java) { swap(say, name, people, scene) }
        }
        refused("$say, nude", one("woman"), "standing")
        refused(say, one("woman", "nude"), "standing")
        refused(say, one("woman"), "nude, standing")
    }

    /** ⭐ The second picture's clothes are written as read. ⚠ Underwear, swimwear and bare skin never, whoever it is: most entries do not say the age. */
    @Test
    fun theSecondPicturesClothesAreAsRead() {
        fun raw(vararg clothes: String) = """{"sex": "girl", "hair_length": "long", "hair_colour": "green", "eyes": "red", "clothes": [${clothes.joinToString { "\"$it\"" }}], "marks": []}"""
        fun look(vararg clothes: String) = SwapLook.look(raw(*clothes))!!.looks.drop(3)
        assertEquals(listOf("black crop top", "black shorts"), look("black crop top", "black shorts"))
        assertEquals(listOf("open jacket", "skirt"), look("open jacket", "blue bikini top", "black bra", "bare shoulders", "white panties"))
        assertEquals(listOf("white sports bra", "open jacket", "buttoned shirt", "black skirt"), look("white sports bra", "open jacket", "buttoned shirt", "black skirt"))
        assertEquals(listOf("white dress"), look("white dress", "nude", "topless", "shirt lift"))
        val row = "becky_blackbell\tbecky\tbecky child spy\t5000\t1girl\tspy_x_family\tbrown_hair,school_uniform"
        fun swapped(row: String) = SwapPrompt.write({ SwapNames.parse(sequenceOf(row)) }, "make her becky from spy x family", picture(Color.WHITE), whole, picture(Color.RED)) { ask, _ ->
            when (ask.user) { SwapLook.QUESTION -> raw("black crop top", "black bra", "black shorts"); SwapPrompt.PEOPLE -> one("woman"); else -> if (ask.maxTokens == 60) "in: Becky Blackbell\nfrom: Spy x Family" else "standing" }
        }!!.prompt
        swapped(row).let { org.junit.Assert.assertTrue(it, "black shirt, black shorts" in it && "crop top" !in it && "bra" !in it) }
        swapped(row.replace(" child", "")).let { org.junit.Assert.assertTrue(it, "black crop top, black shorts" in it && "bra" !in it) }
    }

    /** ⚠ The form's own key is no word of the answer, however the model quotes it; what stands behind it is read. */
    @Test
    fun theFormsKeyIsNoWord() {
        for (key in listOf("\"sex\"", "'sex'", "\"Sex\"", "sex")) {
            val dressed = one("little girl").replace("\"sex\"", key)
            // Read or not, it is never refused.
            runCatching { swap("make her kakashi from naruto", "in: Kakashi Hatake\nfrom: Naruto", dressed, "standing") }.exceptionOrNull()
                .let { org.junit.Assert.assertFalse(key, it is com.abrah.nightmare.MinorSafety.Refused) }
            assertThrows(com.abrah.nightmare.MinorSafety.Refused::class.java) {
                swap("make her kakashi from naruto", "in: Kakashi Hatake\nfrom: Naruto", one("nude little girl").replace("\"sex\"", key), "standing")
            }
        }
    }

    /** ⭐ The name the person typed is the one that counts: before a title with "to" in it, and beside words in other letters. */
    @Test
    fun theTypedNameComesFirst() {
        assertEquals("iruma" to "welcome to demon school", names.split("Iruma from Welcome to Demon School"))
        assertEquals("iruma" to "welcome to demon school", names.split("make him iruma from welcome to demon school"))
        assertEquals("gojo", names.split("replace him from the left with gojo").first)
        assertEquals("gojo", names.split("swap the knight from the left with gojo").first)
        assertEquals("rem_(re:zero)", names.resolve("Rem に変えて", SwapPrompt.lines("in: Hatsune Miku\nfrom: Vocaloid"))?.row?.tag)
    }

    /** ⭐ The whole step beside a second picture, with a sentence that names nobody and one in other letters. */
    @Test
    fun theSentenceBesideASecondPicture() {
        var look = """{"sex": "girl", "hair_length": "long", "hair_colour": "green", "eyes": "red", "clothes": ["white dress"], "marks": []}"""
        var names60 = 0
        fun write(say: String) = SwapPrompt.write({ names }, say, picture(Color.WHITE), whole, picture(Color.RED)) { ask, _ ->
            when (ask.user) { SwapLook.QUESTION -> look; SwapPrompt.PEOPLE -> two; else -> if (ask.maxTokens == 60) { names60++; "in: Rem\nfrom: Re:Zero" } else "standing" }
        }!!
        write("a girl in a park").let { assertEquals("" to 0, it.character to names60); org.junit.Assert.assertTrue(it.prompt, "green hair" in it.prompt && "park" !in it.prompt) }
        write("replace her with rem").let { assertEquals("rem (re:zero)", it.character); org.junit.Assert.assertTrue(it.prompt, "green hair" in it.prompt) }
        // ⚠ The picture says nothing, and a name was written: it is used, not asked for.
        look = "{}"
        write("レムに変えて").let { assertEquals("rem (re:zero)" to false, it.character to it.fromPicture) }
    }

    /**
     * ⚠⚠ The entries whose description gave an age under 18, or "little girl", say child: the table's words are sorted, so the check could not
     * read either there. And no look of the shipped table holds an explicit word.
     */
    @Test
    fun theShippedTableSaysWhoIsAChild() {
        val aged = listOf(
            "akizuki_ryo", "amano_tora", "amemori_sayo", "chiriko_(atlanta)", "haku_(sen_to_chihiro_no_kamikakushi)",
            "hori_yuko", "ichinose_hajime", "ikebukuro_akiha", "kasuga_yui", "kouyama_mitsuki",
            "kudo_shinobu", "matsumae_ohana", "natalia_(idolmaster)", "nohara_shinnosuke", "sakurai_momoka",
            "shinn_asuka", "shirley_medison", "takamaki_anne", "tia-chan", "tuka_luna_marceau",
            "ujiie_mutsumi", "washio_sumi", "youjo_(creek_(moon-sky))",
        )
        val lines = java.util.zip.GZIPInputStream(app.assets.open(SwapNames.ASSET)).bufferedReader().readLines().map { it.split('\t') }
        val rows = lines.associateBy { it[0] }
        assertEquals(emptyList<String>(), aged.filter { "child" !in rows.getValue(it)[2].split(' ') })
        assertEquals("and the check reads it there", emptyList<String>(), aged.filter { !com.abrah.nightmare.MinorSafety.refuses(rows.getValue(it).joinToString(" ") + " nude") })
        assertEquals(emptyList<String>(), lines.filter { SwapLook.EXPLICIT.containsMatchIn(it[6].replace('_', ' ')) }.map { it[0] })
    }
}
