package io.github.pegacha.freetheonepedal.captures

import android.net.Uri
import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Tone3000Test {
    // The verifier and its challenge are the example of RFC 7636.
    private val signIn = SignIn("STATE", "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk")
    private val service = Tone3000("t3k_pub_abc", null) {}

    private val tone = """{"id":7,"title":"Plexi","format":"nam","gear":"amp-cab","license":"cc-by","url":null,
        "published_at":"2026-12-22T10:00:00.5+00:00","downloads_count":29123,"models_count":9,"a2_models_count":2,
        "images":["https://x/i.jpg"],"user":{"username":"ann","display_name":null,"avatar_url":"https://x/a.png"}}"""

    @Test
    fun `only a publishable key will do`() {
        assertTrue(Tone3000.isKey("t3k_pub_aB3-_x"))
        for (bad in listOf("", "t3k_pub_", "t3k_cs_abc", "t3k_pub_a b")) assertFalse(bad, Tone3000.isKey(bad))
    }

    @Test
    fun `the page to sign in`() {
        val page = service.signInPage(signIn)
        assertEquals("www.tone3000.com", page.host)
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", page.getQueryParameter("code_challenge"))
        assertEquals(Tone3000.REDIRECT, page.getQueryParameter("redirect_uri"))
        assertFalse(signIn.verifier in page.toString())
        assertNotEquals(Tone3000.newSignIn(), Tone3000.newSignIn())
    }

    @Test
    fun `answers that don't sign in`() {
        fun answer(query: String) = runBlocking { service.finishSignIn(Uri.parse("${Tone3000.REDIRECT}?$query"), signIn) }
        assertThrows(IOException::class.java) { answer("state=OTHER&code=1") }
        assertNull(answer("state=STATE"))
        assertNull(answer("state=STATE&error=access_denied"))
        assertThrows(IOException::class.java) { answer("state=STATE&error=invalid_client") }
        assertThrows(SignedOutException::class.java) { runBlocking { service.search(ToneQuery(), 1) } }
    }

    @Test
    fun `reads what a card shows`() {
        val page = Tone3000.readPage(JSONObject("""{"data":[$tone,{"id":8,"format":"aida-x"},{"id":9,"format":"ir"}],"page":1,"total_pages":3}"""), Kind.NAM)
        assertTrue(page.more)
        val read = page.tones.single()
        assertEquals(listOf("Plexi", "Amp + Cab", "ann", "cc-by", "https://www.tone3000.com/tones/7"), listOf(read.title, read.gear, read.creator, read.license, read.page))
        assertEquals(listOf(29123, 2), listOf(read.downloads, read.files))
        assertEquals(read, ToneInfo.fromJson(JSONObject(read.toJson().toString())))
    }

    @Test
    fun `lite files are preferred`() {
        val models = JSONObject("""{"data":[{"name":"a","size":"standard","model_url":"https://x/1"},{"name":"b","size":"lite","model_url":"https://x/2"}]}""")
        assertEquals(listOf(ToneFile("b", "lite", "https://x/2")), Tone3000.readFiles(models))
        assertEquals("a", Tone3000.readFiles(JSONObject("""{"data":[{"name":"a","model_url":"https://x/1"}]}""")).single().name)
    }

    @Test
    fun `the token only goes to TONE3000`() {
        assertTrue(Tone3000.isTone3000("api.tone3000.com"))
        assertFalse(Tone3000.isTone3000("tone3000.com.example.org"))
        assertFalse(Tone3000.isTone3000("nottone3000.com"))
    }

    @Test
    fun `files of a tone stay together, and names can change`() = runBlocking<Unit> {
        val folder = createTempDirectory().toFile()
        val nam = File("../protocol/src/test/resources/a2_example.nam").readBytes()
        val wav = File("../protocol/src/test/resources/cab_mono48.wav").readBytes()
        // As the first versions left it.
        File(folder, "1000.nam").writeBytes(nam)
        File(folder, "1000.json").writeText("""{"name":"Old","creator":"bob","page":"https://www.tone3000.com/tones/old-one-55"}""")
        val captures = Captures(folder)
        captures.load()
        assertEquals("Old" to 55L, captures.groups.value.single().let { it.title to it.captures.single().tone })

        val info = Tone3000.readTone(JSONObject(tone))!!
        captures.add(nam, "Clean", Kind.NAM, info, image = byteArrayOf(1))
        captures.add(nam, "Lead", Kind.NAM, info)
        captures.add(wav, "V30", Kind.CABINET)
        assertEquals(listOf("V30", "Plexi", "Old"), captures.groups.value.map { it.title })
        fun plexi() = captures.groups.value.first { it.tone?.id == 7L }
        assertEquals(listOf("Clean", "Lead"), plexi().captures.map { it.name })

        captures.rename(plexi(), "My Plexi")
        captures.rename(plexi().captures[1], "Solo")
        // More of the same tone doesn't undo it.
        captures.add(nam, "Crunch", Kind.NAM, info)
        assertEquals("My Plexi" to listOf("Clean", "Solo", "Crunch"), plexi().let { it.title to it.captures.map { capture -> capture.name } })

        captures.delete(plexi().captures)
        assertEquals(listOf("V30", "Old"), Captures(folder).also { it.load() }.groups.value.map { it.title })
        assertEquals(emptyList<String>(), folder.list()!!.filter { it.startsWith("7.") })
    }
}
