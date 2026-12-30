package io.github.pegacha.freetheonepedal

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.pegacha.freetheonepedal.appearance.Appearance
import io.github.pegacha.freetheonepedal.appearance.BackgroundStyle
import io.github.pegacha.freetheonepedal.appearance.ThemeMode
import io.github.pegacha.freetheonepedal.captures.Kind
import io.github.pegacha.freetheonepedal.captures.Scenes
import io.github.pegacha.freetheonepedal.captures.SignIn
import io.github.pegacha.freetheonepedal.captures.Tokens
import io.github.pegacha.freetheonepedal.captures.ToneFile
import io.github.pegacha.freetheonepedal.captures.ToneInfo
import io.github.pegacha.freetheonepedal.captures.TonePage
import io.github.pegacha.freetheonepedal.captures.ToneQuery
import io.github.pegacha.freetheonepedal.captures.ToneService
import io.github.pegacha.freetheonepedal.nam.DemoNam
import io.github.pegacha.freetheonepedal.nam.NamMode
import io.github.pegacha.freetheonepedal.nam.InstalledState
import io.github.pegacha.freetheonepedal.nam.NamSettings
import io.github.pegacha.freetheonepedal.protocol.Slot
import io.github.pegacha.freetheonepedal.protocol.ValueKey
import io.github.pegacha.freetheonepedal.ui.MainScreen
import io.github.pegacha.freetheonepedal.ui.MainViewModel
import io.github.pegacha.freetheonepedal.ui.theme.AppTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Walks through the app with the demo pedal, saving a picture of each screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi")
class ScreensTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var viewModel: MainViewModel

    @Before
    fun start() {
        viewModel = MainViewModel(ApplicationProvider.getApplicationContext<Application>(), Tones())
        // The moving backgrounds would never let the test settle.
        viewModel.setAppearance(Appearance(themeMode = ThemeMode.DARK, background = BackgroundStyle.NONE))
        val appearance = viewModel.appearance.value
        compose.setContent { AppTheme(appearance) { MainScreen(viewModel) } }
    }

    private fun picture(name: String) {
        compose.waitForIdle()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun wait(what: () -> Boolean) = compose.waitUntil(5_000) {
        // Robolectric only runs what the app posts to its main thread when told to.
        shadowOf(Looper.getMainLooper()).idle()
        what()
    }

    private fun connectDemo() {
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText("Try the demo").performClick()
        wait { viewModel.status.value.let { it.ready && it.masterVolume != null && it.presets.none { preset -> preset == null } } }
    }

    /** As the back button does. */
    private fun closeSheet() {
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Close sheet", substring = true, ignoreCase = true)).onFirst().performClick()
        compose.waitForIdle()
    }

    private fun tab(name: String) = compose.onAllNodesWithText(name).let { nodes ->
        nodes[nodes.fetchSemanticsNodes().size - 1].performClick()
    }

    @Test
    fun `credits everyone`() {
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText("About").performClick()
        compose.onNodeWithText("Credits").performClick()
        compose.onNodeWithText("stands on other people's work", substring = true).assertIsDisplayed()
        picture("51-credits")
        val text = ApplicationProvider.getApplicationContext<Application>().assets.open("credits.txt").use { it.readBytes().decodeToString() }
        for (part in listOf("johnborillo", "Greg Smith", "Steven Atkinson", "BSD 3 Clause", "Apache License", "Permission is hereby granted")) assertTrue(part, part in text)
    }

    @Test
    fun `without the pedal`() {
        compose.onNodeWithText("Connect the pedal").assertIsDisplayed()
        val content = File("../protocol/src/test/resources/a2_example.nam")
        viewModel.importCaptures(listOf(Uri.fromFile(content)))
        wait { viewModel.captures.value.size == 1 && viewModel.busy.value == null }
        picture("44-unplugged")
        // To look at, rename and delete, but there is nothing to load it into.
        compose.onNodeWithText("a2_example").performClick()
        compose.onNodeWithText("Delete").assertIsDisplayed()
        compose.onNodeWithText("Load in A").assertDoesNotExist()
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("TONE3000").performClick()
        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("ToneX presets").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Connect the pedal").assertDoesNotExist()
    }

    @Test
    fun `the NAM pages without the pedal`() {
        val phone = ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("nam", 0)
        viewModel.importCaptures(listOf(Uri.fromFile(File("../protocol/src/test/resources/a2_example.nam"))))
        wait { viewModel.captures.value.size == 1 && viewModel.busy.value == null }
        fun open() {
            compose.onAllNodesWithText("NAM").onFirst().performClick()
            wait { viewModel.nam.value.ready && viewModel.busy.value == null }
            compose.waitForIdle()
        }
        val before = phone.all
        open()
        compose.onNodeWithText("Unplugged").assertIsDisplayed()
        viewModel.load(viewModel.captures.value.single().captures.single(), 0)
        wait { viewModel.nam.value.slots[0].name == "a2_example" && viewModel.busy.value == null }
        for (hidden in listOf("Live", "Sound on", "Max volume", "In")) compose.onNodeWithText(hidden).assertDoesNotExist()
        picture("45-offline-play")
        // Its message covers the bottom of the page.
        compose.onNodeWithContentDescription("Dismiss").performClick()
        tab("Effects")
        compose.onNodeWithContentDescription("Reverb on").performScrollTo().performClick()
        viewModel.setNamValue(0x10, 35)
        wait { viewModel.nam.value.settings[0x30] == 1 && viewModel.nam.value.settings[0x10] == 35 }
        viewModel.saveScene("At home")
        wait { viewModel.scenes.value.size == 1 }
        assertEquals(35, viewModel.scenes.value.single().settings[0x10])
        tab("Pedal")
        compose.onNodeWithText("Back to IK's firmware").assertDoesNotExist()
        picture("46-offline-pedal")
        // With nothing plugged in it stays where it is.
        compose.onNodeWithText("Connect the pedal").performClick()
        wait { viewModel.message.value == "Plug the pedal in first" }
        assertTrue(viewModel.offline.value && viewModel.nam.value.ready)

        // The phone listens, not a pedal.
        compose.onNodeWithContentDescription("Tuner").performClick()
        compose.waitForIdle()
        assertEquals(false, viewModel.nam.value.tuning)
        compose.onNodeWithText("Back").performClick()

        viewModel.disconnect()
        wait { !viewModel.nam.value.ready && !viewModel.offline.value }
        assertEquals("what is known of the pedal stays", before, phone.all)
        open()
        assertEquals("a2_example", viewModel.nam.value.slots[0].name)
        assertEquals(listOf(1, 35), listOf(0x30, 0x10).map { viewModel.nam.value.settings[it] })

        // A real one goes by its own memory, and a scene brings over what was made here.
        viewModel.disconnect()
        wait { !viewModel.nam.value.ready }
        viewModel.connectDemo()
        wait { viewModel.status.value.ready }
        viewModel.startNam()
        wait { viewModel.nam.value.ready && viewModel.busy.value == null }
        assertEquals(null, viewModel.nam.value.slots[0].name)
        viewModel.loadScene(viewModel.scenes.value.single())
        wait { viewModel.nam.value.slots[0].name == "a2_example" && viewModel.nam.value.settings[0x10] == 35 && viewModel.busy.value == null }
    }

    @Test
    fun `every tab`() {
        picture("1-connect")
        connectDemo()
        picture("2-play")
        tab("Edit")
        picture("3-edit-amp")
        compose.onNodeWithText("Delay").performScrollTo().performClick()
        picture("4-edit-delay")
        tab("Presets")
        picture("5-presets")
        tab("Pedal")
        picture("6-pedal")
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText("Appearance").assertIsDisplayed()
        picture("7-menu")
    }

    @Test
    fun `renaming keeps the old preset in the library`() {
        connectDemo()
        tab("Presets")
        compose.onNodeWithText("Tweed Growl").performClick()
        compose.onNodeWithText("Rename").performScrollTo().assertIsDisplayed()
        // Not by typing: a focused text field in a dialog never comes to rest in Robolectric.
        viewModel.rename(2, "My Tweed")
        wait { viewModel.status.value.presets[2]?.name == "My Tweed" && viewModel.busy.value == null }
        assertEquals("Tweed Growl", viewModel.libraryPresets.value.single().name)
        assertEquals(2, viewModel.libraryPresets.value.single().replacedAt)
    }

    @Test
    fun `a txp file goes through the library to the pedal`() {
        connectDemo()
        val file = File("../protocol/src/test/resources/made_up.txp")
        viewModel.import(listOf(Uri.fromFile(file)))
        wait { viewModel.libraryPresets.value.size == 1 && viewModel.busy.value == null }
        tab("Presets")
        compose.onNodeWithText("Library").performClick()
        picture("8-library")
        viewModel.putOnPedal(viewModel.libraryPresets.value.single(), 6)
        wait { viewModel.status.value.presets[6]?.name == "Made Up Lead" && viewModel.busy.value == null }
        assertEquals("Modern Tight", viewModel.libraryPresets.value.first().name)
    }

    @Test
    fun `a backup puts everything back`() {
        connectDemo()
        val file = Uri.fromFile(File.createTempFile("backup", ".freetheonepedal"))
        viewModel.backUp(file)
        wait { viewModel.message.value != null && viewModel.busy.value == null }
        assertEquals("Backed up", viewModel.message.value)
        val before = viewModel.status.value

        viewModel.rename(4, "Changed")
        wait { viewModel.status.value.presets[4]?.name == "Changed" && viewModel.busy.value == null }
        viewModel.play(9, Slot.STOMP)
        wait { viewModel.status.value.state?.activeSlot == Slot.STOMP }

        viewModel.openBackup(file)
        wait { viewModel.restoring.value != null }
        compose.onAllNodesWithText("Restore").onFirst().assertIsDisplayed()
        viewModel.restore()
        wait { viewModel.busy.value == null && viewModel.status.value.state?.activeSlot == before.state!!.activeSlot }
        assertEquals(before.presets[4], viewModel.status.value.presets[4])
        assertEquals(before.state!!.colors, viewModel.status.value.state!!.colors)
        assertEquals(before.state!!.presetIn(Slot.STOMP), viewModel.status.value.state!!.presetIn(Slot.STOMP))
    }

    @Test
    fun `undo goes back to how the preset was`() {
        connectDemo()
        val before = viewModel.status.value.active!!
        viewModel.setValue(ValueKey.parameter(20), 9.5f)
        viewModel.setValue(ValueKey.parameter(37), 1f)
        wait { viewModel.status.value.active?.parameters?.get(20) == 9.5f }
        tab("Edit")
        compose.onNodeWithText("Undo all").performClick()
        wait { viewModel.status.value.active?.parameters == before.parameters }
    }

    @Test
    fun `to the NAM firmware and back`() {
        connectDemo()
        // TONE3000 is for the NAM firmware only.
        for (name in listOf("Play", "Edit", "Presets", "Pedal")) {
            tab(name)
            compose.waitForIdle()
            compose.onAllNodesWithText("TONE3000", substring = true).assertCountEquals(0)
        }
        compose.onNodeWithText("Switch to NAM").performScrollTo()
        picture("9-switch")
        compose.onNodeWithText("Switch to NAM").performClick()
        compose.onNodeWithText("Switch").performClick()
        wait { viewModel.nam.value.ready && viewModel.busy.value == null }
        assertEquals(false, viewModel.nam.value.sound)
        picture("10-nam-start")

        tab("Captures")
        compose.onNodeWithText("TONE3000").assertIsDisplayed()
        val sample = File("../protocol/src/test/resources/a2_example.nam")
        viewModel.importCaptures(listOf(Uri.fromFile(sample)))
        wait { viewModel.captures.value.size == 1 && viewModel.busy.value == null }
        picture("11-nam-captures")
        viewModel.load(viewModel.captures.value.single().captures.single(), 0)
        wait { viewModel.nam.value.slots[0].name == "a2_example" && viewModel.busy.value == null }
        viewModel.setNamSound(true)
        wait { viewModel.nam.value.sound }
        val cab = File("../protocol/src/test/resources/cab_mono48.wav")
        viewModel.importCaptures(listOf(Uri.fromFile(cab)))
        wait { viewModel.captures.value.size == 2 && viewModel.busy.value == null }
        viewModel.load(viewModel.captures.value.first { it.kind == Kind.CABINET }.captures.single(), 0)
        wait { viewModel.nam.value.slots[0].cabinet == "cab_mono48" && viewModel.nam.value.settings[NamSettings.CABINET] == 1 && viewModel.busy.value == null }
        tab("Play")
        compose.onNodeWithText("Volume: -12dB").assertIsDisplayed()
        compose.onNodeWithText("Auto").performScrollTo().performClick()
        wait { (viewModel.findingGain.value ?: 0f) > 0.2f }
        compose.onNodeWithText("Play a riff").assertIsDisplayed()
        compose.waitUntil(9_000) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); viewModel.nam.value.inputGain == 12 }
        picture("28-gain")
        wait { viewModel.findingGain.value == null }
        compose.onNodeWithText("+12 dB").performScrollTo().assertIsDisplayed()
        picture("29-gain-row")
        compose.onNodeWithText("Reset").performClick()
        wait { viewModel.nam.value.inputGain == 0 }
        compose.onNodeWithContentDescription("About Max volume").performClick()
        compose.onNodeWithText("Listens as you play", substring = true).assertIsDisplayed()
        picture("26-about-max")
        assertEquals("only explained", false, viewModel.loudest.value)
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("Max volume").performClick()
        wait { viewModel.loudest.value }
        wait { (viewModel.nam.value.raising ?: 0f) > 0.2f }
        compose.onNodeWithText("Play a riff").assertIsDisplayed()
        picture("27-finding")
        wait { viewModel.nam.value.raising == 1f }
        assertEquals(40.0, viewModel.nam.value.settings[0x03]!!.toDouble(), 2.0)
        wait { compose.mainClock.advanceTimeBy(100); compose.onAllNodesWithText("Hide").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Max volume").performClick()
        wait { !viewModel.loudest.value && viewModel.nam.value.settings[0x03] == 0 }
        picture("12-nam-play")
        tab("Effects")
        picture("13-nam-effects")
        tab("Pedal")
        picture("14-nam-pedal")

        compose.onNodeWithText("Back to IK's firmware").performClick()
        wait { viewModel.status.value.ready && viewModel.busy.value == null }
        assertEquals(false, viewModel.nam.value.ready)

        // It had forgotten the capture; the app hadn't.
        viewModel.startNam()
        wait { viewModel.nam.value.ready && viewModel.busy.value == null }
        assertEquals("a2_example" to "cab_mono48", viewModel.nam.value.slots[0].let { it.name to it.cabinet })
        assertEquals(1, viewModel.nam.value.settings[NamSettings.CABINET])

        compose.onNodeWithContentDescription("Tuner").performClick()
        wait { viewModel.nam.value.tuning }
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText("E").assertIsDisplayed()
        picture("15-tuner")
        compose.onNodeWithText("Strobe").performClick()
        compose.onNodeWithText("-10.7 cents").assertIsDisplayed()
        picture("21-strobe")
        compose.onNodeWithText("Needle").performClick()
        compose.onNodeWithText("-11 cents").assertIsDisplayed()
        compose.onNodeWithText("Microphone").performClick()
        compose.mainClock.advanceTimeBy(3000)
        compose.waitForIdle()
        compose.onNodeWithText("E").assertDoesNotExist()
        compose.onNodeWithText("Allow the microphone").assertIsDisplayed()
        picture("20-tuner-microphone")
        compose.onNodeWithText("Microphone").performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText("E").assertIsDisplayed()
        // As by the pedal's footswitch.
        viewModel.setTuner(false)
        wait { !viewModel.nam.value.tuning }
        compose.waitForIdle()
        compose.onNodeWithText("Live").assertIsDisplayed()
    }

    @Test
    fun `installs the NAM firmware and removes it`() {
        connectDemo()
        viewModel.startNam()
        wait { viewModel.nam.value.ready && viewModel.busy.value == null }
        tab("Pedal")
        compose.onNodeWithText("NAM, until power-off").assertIsDisplayed()
        compose.onNodeWithText("Remove").assertDoesNotExist()
        compose.onNodeWithText("Install").performClick()
        compose.onNodeWithText("Install the NAM firmware?").assertIsDisplayed()
        picture("52-install")
        compose.onNodeWithText("Cancel").performClick()

        // Nowhere to save it: nothing may be written.
        viewModel.install(Uri.fromFile(File("/nowhere/backup.bin")))
        wait { viewModel.message.value != null && viewModel.busy.value == null }
        assertEquals(false, viewModel.nam.value.ready)
        viewModel.messageShown()
        connectDemo()
        viewModel.startNam()
        wait { viewModel.nam.value.ready && viewModel.busy.value == null }
        assertEquals(InstalledState.NONE, viewModel.installed.value)

        tab("Pedal")
        compose.onNodeWithText("Full backup").assertIsDisplayed()
        val copy = File.createTempFile("copy", ".bin").apply { deleteOnExit() }
        viewModel.backUpAll(Uri.fromFile(copy))
        compose.waitUntil(30_000) { shadowOf(Looper.getMainLooper()).idle(); viewModel.busy.value == null }
        assertEquals("Backed up", viewModel.message.value)
        assertEquals(1L shl 24, copy.length())
        assertEquals(true, viewModel.nam.value.ready)
        assertEquals(InstalledState.NONE, viewModel.installed.value)

        val file = File.createTempFile("full", ".bin").apply { deleteOnExit() }
        // What plays from memory now is what stays, not what the pedal had stored.
        val amp = File(ApplicationProvider.getApplicationContext<Application>().cacheDir, "Amp A.nam").apply { writeBytes(File("../protocol/src/test/resources/a2_example.nam").readBytes()) }
        viewModel.importCaptures(listOf(Uri.fromFile(amp)))
        wait { viewModel.captures.value.isNotEmpty() && viewModel.busy.value == null }
        viewModel.load(viewModel.captures.value.flatMap { it.captures }.single(), 0)
        wait { viewModel.nam.value.slots[0].name == "Amp A" && viewModel.busy.value == null }
        viewModel.setNamValue(NamSettings.CHORUS, 1)
        wait { viewModel.nam.value.settings[NamSettings.CHORUS] == 1 }
        viewModel.install(Uri.fromFile(file))
        compose.waitUntil(30_000) { shadowOf(Looper.getMainLooper()).idle(); viewModel.busy.value == null }
        assertEquals("Installed", viewModel.message.value)
        assertEquals(1L shl 24, file.length())
        assertEquals("Amp A", viewModel.nam.value.slots[0].name)
        assertEquals(1, viewModel.nam.value.settings[NamSettings.CHORUS])
        wait { viewModel.installed.value == InstalledState.CURRENT }
        tab("Pedal")
        compose.onNodeWithText("NAM, installed").assertIsDisplayed()
        compose.onNodeWithText("Install").assertDoesNotExist()
        compose.onNodeWithText("Update").assertDoesNotExist()
        picture("53-installed")
        compose.onNodeWithText("Remove").performClick()
        compose.onNodeWithText("Remove the NAM firmware?").assertIsDisplayed()
        viewModel.uninstall()
        wait { viewModel.status.value.ready && viewModel.busy.value == null }
        viewModel.startNam()
        wait { viewModel.nam.value.ready && viewModel.busy.value == null && viewModel.installed.value == InstalledState.NONE }
        assertEquals(false, viewModel.nam.value.installed)
    }

    @Test
    fun `levels stay matched when captures change`() {
        connectDemo()
        viewModel.startNam()
        wait { viewModel.nam.value.ready && viewModel.busy.value == null }
        val nam = File("../protocol/src/test/resources/a2_example.nam")
        val loud = File.createTempFile("loud", ".nam").apply {
            deleteOnExit()
            writeText(nam.readText().replace(Regex("\"loudness\":\\s*-[0-9.]+"), "\"loudness\": -14"))
        }
        viewModel.importCaptures(listOf(Uri.fromFile(nam), Uri.fromFile(loud)))
        wait { viewModel.captures.value.size == 2 && viewModel.busy.value == null }
        fun load(name: String, slot: Int) {
            viewModel.load(viewModel.captures.value.first { it.title.startsWith(name) }.captures.single(), slot)
            wait { viewModel.nam.value.slots[slot].name?.startsWith(name) == true && viewModel.busy.value == null }
        }
        fun levels() = listOf(0x10, 0x18).map { viewModel.nam.value.settings[it] }
        load("a2", 0)
        compose.onNodeWithText("Match levels").assertDoesNotExist()
        load("loud", 1)
        viewModel.setNamValue(0x18, 15)
        tab("Play")
        compose.onNodeWithText("Change").performScrollTo()
        compose.onNodeWithText("Match levels").performClick()
        wait { levels()[1]!! < -90 }
        assertEquals(0, levels()[0])
        picture("24-match")
        load("loud", 0)
        assertEquals(listOf(0, 0), levels())
        load("a2", 1)
        assertTrue(levels()[0]!! < -90 && levels()[1] == 0)
        compose.onNodeWithText("Change").performScrollTo()
        compose.onNodeWithText("Match levels").performClick()
        wait { levels() == listOf(0, 15) }
    }

    @Test
    fun `the picture follows the capture`() {
        connectDemo()
        viewModel.startNam()
        wait { viewModel.nam.value.ready && viewModel.busy.value == null }
        for (id in 1L..2L) {
            val info = ToneInfo(id, "Tone $id", Kind.NAM, "ann", "https://www.tone3000.com/tones/$id", image = "https://x/image$id")
            viewModel.download(info, listOf(ToneFile("File $id", "lite", "https://x/nam")))
            wait { viewModel.captures.value.size == id.toInt() && viewModel.busy.value == null }
            viewModel.load(viewModel.captures.value.first { it.title == "Tone $id" }.captures.single(), id.toInt() - 1)
            wait { viewModel.nam.value.slots[id.toInt() - 1].name == "File $id" && viewModel.busy.value == null }
        }
        fun colorIn(mode: NamMode, name: String): Int {
            viewModel.setNamMode(mode)
            wait { viewModel.nam.value.mode == mode }
            wait { compose.waitForIdle(); compose.onAllNodesWithContentDescription("Picture of $name").fetchSemanticsNodes().isNotEmpty() }
            return compose.onNodeWithContentDescription("Picture of $name").captureToImage().asAndroidBitmap().let { it.getPixel(it.width / 2, it.height / 2) }
        }
        assertEquals(0xFF8A5A2B.toInt(), colorIn(NamMode.A, "File 1"))
        assertEquals(0xFF2B5A8A.toInt(), colorIn(NamMode.B, "File 2"))
        assertEquals(0xFF8A5A2B.toInt(), colorIn(NamMode.A, "File 1"))
    }

    @Test
    fun `a scene brings everything back`() {
        connectDemo()
        viewModel.startNam()
        wait { viewModel.nam.value.ready && viewModel.busy.value == null }
        viewModel.importCaptures(listOf("a2_example.nam", "cab_mono48.wav").map { Uri.fromFile(File("../protocol/src/test/resources/$it")) })
        wait { viewModel.captures.value.size == 2 && viewModel.busy.value == null }
        val amp = viewModel.captures.value.first { it.kind == Kind.NAM }.captures.single()
        val cabinet = viewModel.captures.value.first { it.kind == Kind.CABINET }.captures.single()
        fun act(until: () -> Boolean, what: () -> Unit) {
            what()
            wait { until() && viewModel.busy.value == null }
        }
        val nam = { viewModel.nam.value }
        act({ nam().slots[1].name != null }) { viewModel.load(amp, 1) }
        act({ nam().slots[1].cabinet != null && nam().settings[NamSettings.CABINET] == 1 }) { viewModel.load(cabinet, 1) }
        act({ nam().sound }) { viewModel.setNamSound(true) }
        viewModel.setNamValue(0x18, -35)
        viewModel.setNamValue(0x30, 1)
        compose.waitForIdle()
        val saved = nam().let { Triple(it.slots, it.settings, it.mode) }

        // Its text field never comes to rest in Robolectric, so what it does is called here.
        compose.onNodeWithContentDescription("Save scene").assertIsDisplayed()
        viewModel.saveScene("Verse")
        wait { viewModel.scenes.value.singleOrNull()?.name == "Verse" }

        act({ nam().slots[0].name != null }) { viewModel.load(amp, 0) }
        act({ nam().mode == NamMode.A }) { viewModel.setNamMode(NamMode.A) }
        act({ nam().slots[1].cabinet == null }) { viewModel.removeCabinet(1) }
        viewModel.setNamValue(0x18, 20)
        viewModel.setNamValue(0x30, 0)
        viewModel.setNamValue(NamSettings.CABINET, 0)

        compose.onNodeWithText("Scene: Verse").performScrollTo().performClick()
        picture("31-scenes")
        compose.onNodeWithText("Verse").performClick()
        wait { nam().slots[0].name == null && nam().sound && viewModel.busy.value == null }
        assertEquals(saved, nam().let { Triple(it.slots, it.settings, it.mode) })

        // As after starting the app again.
        val again = Scenes(File(ApplicationProvider.getApplicationContext<Application>().filesDir, "scenes.json"))
        kotlinx.coroutines.runBlocking { again.load() }
        assertEquals(viewModel.scenes.value, again.all.value)

        viewModel.delete(listOf(amp))
        wait { viewModel.captures.value.size == 1 }
        viewModel.loadScene(viewModel.scenes.value.single())
        compose.waitForIdle()
        assertTrue("a scene without its capture changes nothing", nam().sound)
        viewModel.renameScene(viewModel.scenes.value.single(), "Chorus")
        wait { viewModel.scenes.value.single().name == "Chorus" }
        viewModel.deleteScene(viewModel.scenes.value.single())
        wait { viewModel.scenes.value.isEmpty() }
    }

    @Test
    fun `a stomp has its own capture`() {
        connectDemo()
        viewModel.startNam()
        wait { viewModel.nam.value.ready && viewModel.busy.value == null }
        val content = File("../protocol/src/test/resources/a2_example.nam").readBytes()
        val files = listOf("Amp A", "Amp B", "Fuzz").map { name -> File(ApplicationProvider.getApplicationContext<Application>().cacheDir, "$name.nam").apply { writeBytes(content + name.map { ' '.code.toByte() }) } }
        viewModel.importCaptures(files.map(Uri::fromFile))
        wait { viewModel.captures.value.flatMap { it.captures }.size == 3 && viewModel.busy.value == null }
        fun capture(name: String) = viewModel.captures.value.flatMap { it.captures }.first { it.name == name }
        val nam = { viewModel.nam.value }
        fun act(until: () -> Boolean, what: () -> Unit) {
            what()
            wait { until() && viewModel.busy.value == null }
        }
        fun names() = nam().slots.map { it.name }
        act({ nam().slots[0].name == "Amp A" }) { viewModel.load(capture("Amp A"), 0) }
        act({ nam().slots[1].name == "Amp B" }) { viewModel.load(capture("Amp B"), 1) }
        act({ nam().mode == NamMode.B }) { viewModel.setNamMode(NamMode.B) }
        act({ nam().sound }) { viewModel.setNamSound(true) }
        viewModel.setNamValue(0x10, 30)
        compose.onAllNodesWithText("A left, B right").assertCountEquals(0)

        act({ nam().stomp && nam().sound && names() == listOf(null, null) }) { compose.onNodeWithText("Stomp").performScrollTo().performClick() }
        assertEquals(0, nam().settings[0x10])
        act({ nam().slots[0].name == "Fuzz" && nam().mode == NamMode.A }) { viewModel.load(capture("Fuzz"), 0) }
        act({ nam().mode == NamMode.BOTH }) { viewModel.load(capture("Amp A"), 1) }
        compose.waitForIdle()
        picture("32-stomp")
        act({ names() == listOf("Fuzz", null) && nam().mode == NamMode.A }) { viewModel.removeCapture(1) }
        act({ nam().bypassed }) { compose.onNodeWithText("Stomp on").performScrollTo().performClick() }
        act({ !nam().bypassed }) { compose.onNodeWithText("Stomp on").performClick() }
        viewModel.saveScene("Solo")
        wait { viewModel.scenes.value.size == 1 }

        act({ !nam().stomp && nam().sound && names() == listOf("Amp A", "Amp B") && nam().mode == NamMode.B }) { compose.onNodeWithText("Regular").performScrollTo().performClick() }
        assertEquals(30, nam().settings[0x10])
        act({ nam().stomp && nam().sound && names() == listOf("Fuzz", null) }) { viewModel.loadScene(viewModel.scenes.value.single()) }
        assertTrue(viewModel.stomp.value)
        act({ !nam().stomp && nam().sound && names() == listOf("Amp A", "Amp B") }) { viewModel.setStomp(false) }

        // Its message covers the bottom of the page.
        compose.onNodeWithContentDescription("Dismiss").performClick()
        tab("Effects")
        repeat(3) {
            compose.onNodeWithContentDescription("Lower").performScrollTo().performClick()
            wait { nam().settings[NamSettings.DROP] == it + 1 }
            compose.waitForIdle()
        }
        compose.onNodeWithText("−3").assertIsDisplayed()
        picture("33-drop")

        // Tapping the name changes to the other, on the pedal too.
        compose.onNodeWithText("Amp B").performScrollTo()
        picture("39-effects")
        // Its own effects, not those of the other.
        compose.onNodeWithContentDescription("Chorus on").performScrollTo().performClick()
        wait { nam().settings[NamSettings.twin(NamSettings.CHORUS)] == 1 }
        assertEquals(0, nam().settings[NamSettings.CHORUS])
        compose.onNodeWithContentDescription("Chorus on").assertIsOn()
        compose.onNodeWithText("Doubler").performScrollTo().performClick()
        compose.onNodeWithText("Stereo").performScrollTo().performClick()
        wait { nam().settings[NamSettings.twin(NamSettings.DOUBLER_WIDTH)] == 100 }
        compose.onNodeWithContentDescription("Width").assertExists()
        closeSheet()
        assertEquals(0, nam().settings[NamSettings.DOUBLER_WIDTH])
        compose.onNodeWithText("Shared by both captures").assertDoesNotExist()
        compose.onNodeWithText("Gate").performScrollTo().performClick()
        picture("54-gate")
        compose.onNodeWithText("Auto").performClick()
        compose.onNodeWithText("Don't play").assertIsDisplayed()
        picture("55-gate-auto")
        compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); viewModel.findingGate.value == null }
        assertEquals(listOf(0, 1), listOf(nam().settings[NamSettings.GATE], nam().settings[NamSettings.twin(NamSettings.GATE)]))
        closeSheet()
        compose.onNodeWithText("Amp B").performScrollTo()
        act({ nam().mode == NamMode.A }) { compose.onNodeWithText("Amp B").performClick() }
        compose.onNodeWithText("Amp A").assertIsDisplayed()
        compose.onNodeWithContentDescription("Chorus on").performScrollTo().assertIsOff()

        for ((effect, knob, picture) in listOf(Triple("Boost", "Boost", "48-boost"), Triple("Phaser", "Feedback", null), Triple("Chorus", "Depth", null), Triple("Delay", "Repeats", "49-delay"))) {
            val id = NamSettings.effects.first { it.name == effect }.switch
            compose.onNodeWithContentDescription("$effect on").performScrollTo().performClick()
            wait { nam().settings[id] == 1 }
            compose.onNodeWithText(effect).performClick()
            compose.onNodeWithContentDescription(knob).assertIsDisplayed()
            picture?.let(::picture)
            closeSheet()
            act({ nam().settings[id] == 0 }) { viewModel.setNamValue(id, 0) }
        }
        val mid = NamSettings.mid(0)
        compose.onNodeWithContentDescription("Mid").performScrollTo().performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, -viewConfiguration.touchSlop - 1f)); moveBy(androidx.compose.ui.geometry.Offset(0f, -48.dp.toPx())); up() }
        wait { nam().settings[mid]!! > 0 }
        picture("47-mid")
        val turned = nam().settings[mid]
        act({ nam().stomp && nam().settings[mid] == 0 }) { viewModel.setStomp(true) }
        // Effects belong to a capture as much as its knobs do.
        act({ nam().settings[NamSettings.PHASER] == 1 }) { viewModel.setNamValue(NamSettings.PHASER, 1) }
        act({ !nam().stomp && nam().settings[mid] == turned }) { viewModel.setStomp(false) }
        assertEquals(listOf(0, 1), listOf(nam().settings[NamSettings.PHASER], nam().settings[NamSettings.twin(NamSettings.CHORUS)]))
        compose.onNodeWithContentDescription("Doubler on").performScrollTo().performClick()
        wait { nam().settings[NamSettings.DOUBLER] == 1 }
        compose.onNodeWithContentDescription("Level").assertDoesNotExist()
        compose.onNodeWithText("Doubler").performClick()
        compose.onNodeWithContentDescription("Level").performScrollTo()
        picture("41-doubler")
        compose.onNodeWithContentDescription("About Doubler").performScrollTo().performClick()
        picture("43-doubler-about")
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("Stereo").performScrollTo().performClick()
        wait { nam().settings[NamSettings.DOUBLER_WIDTH] == 100 }
        compose.onNodeWithContentDescription("Width").performScrollTo()
        picture("42-doubler-stereo")
        closeSheet()
        act({ nam().settings[NamSettings.DOUBLER] == 0 }) { viewModel.setNamValue(NamSettings.DOUBLER, 0) }
        compose.onNodeWithContentDescription("Light").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Purple").performClick()
        wait { nam().settings[NamSettings.light(0)] == 7 }
        picture("40-light")
        compose.onNodeWithText("Close").performClick()
        act({ nam().stomp }) { viewModel.setStomp(true) }
        assertEquals(NamSettings.BLUE, nam().settings[NamSettings.light(0)])
        act({ !nam().stomp }) { viewModel.setStomp(false) }
        assertEquals(7, nam().settings[NamSettings.light(0)])
        act({ nam().mode == NamMode.A }) { viewModel.setNamMode(NamMode.A) }

        // At 5.6 from the last time. A finger's way of 240 dp is from 0 to 10.
        val volume = compose.onNodeWithContentDescription("Volume").performScrollTo()
        compose.onNodeWithText("5.6").assertIsDisplayed()
        volume.performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, -viewConfiguration.touchSlop - 1f)); moveBy(androidx.compose.ui.geometry.Offset(0f, -24.dp.toPx())) }
        compose.waitForIdle()
        assertTrue(nam().settings[0x10]!! in 70..90)
        compose.onNodeWithText("${"%.1f".format(nam().settings[0x10]!! / 10f)} dB").assertIsDisplayed()
        picture("35-turning")
        volume.performTouchInput { up() }
        volume.performTouchInput { doubleClick() }
        wait { nam().settings[0x10] == 0 }
        for (id in listOf(0x20, 0x28, 0x30, 0x40)) viewModel.setNamValue(id, 1)
        viewModel.setNamValue(0x4A, -60)
        viewModel.setNamValue(0x4D, 45)
        compose.waitForIdle()
        for ((effect, place, picture) in listOf(Triple("Comp", "Sustain", "36-comp"), Triple("EQ", "1 kHz", "37-eq"), Triple("Reverb", "Lows", "38-reverb"))) {
            compose.onNodeWithText(effect).performScrollTo().performClick()
            compose.onNodeWithContentDescription(place).performScrollTo()
            picture(picture)
            closeSheet()
        }
        compose.onNodeWithContentDescription("Lower").performScrollTo()
        compose.onNodeWithContentDescription("Higher").performClick()
        wait { nam().settings[NamSettings.DROP] == 2 }
        compose.onNodeWithContentDescription("About Drop").performClick()
        picture("34-drop-about")
        compose.onNodeWithText("Close").performClick()
    }

    @Test
    fun `an installed pedal is taken as it is`() {
        val content = File("../protocol/src/test/resources/a2_example.nam").readBytes()
        val files = listOf("Amp A", "Amp B", "Fuzz").map { name -> File(ApplicationProvider.getApplicationContext<Application>().cacheDir, "$name.nam").apply { writeBytes(content + name.map { ' '.code.toByte() }) } }
        viewModel.importCaptures(files.map(Uri::fromFile))
        wait { viewModel.captures.value.flatMap { it.captures }.size == 3 && viewModel.busy.value == null }
        fun capture(name: String) = viewModel.captures.value.flatMap { it.captures }.first { it.name == name }
        val pedal = DemoNam(installed = true)
        fun connect() {
            kotlinx.coroutines.runBlocking { viewModel.connectRunning(pedal) }
            wait { viewModel.nam.value.ready }
        }
        connect()
        assertTrue(viewModel.nam.value.installed)
        viewModel.load(capture("Amp A"), 0)
        wait { viewModel.nam.value.slots[0].name == "Amp A" && viewModel.busy.value == null }
        viewModel.setStomp(true)
        wait { viewModel.nam.value.stomp && viewModel.nam.value.slots[0].name == null && viewModel.busy.value == null }
        viewModel.load(capture("Fuzz"), 0)
        wait { viewModel.nam.value.slots[0].name == "Fuzz" && viewModel.busy.value == null }

        // Another phone, or an older memory of this one.
        ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("nam", 0).edit().putBoolean("stomp", false).remove("stomp.slot0").apply()
        pedal.commands.clear()
        connect()
        assertTrue(viewModel.stomp.value)
        assertEquals("Fuzz", viewModel.nam.value.slots[0].name)
        assertTrue(pedal.commands.none { it.startsWith("!sU0") || it.startsWith("!#") })
        viewModel.setStomp(false)
        wait { !viewModel.nam.value.stomp && viewModel.nam.value.slots[0].name == "Amp A" && viewModel.busy.value == null }
        viewModel.setStomp(true)
        wait { viewModel.nam.value.stomp && viewModel.nam.value.slots[0].name == "Fuzz" && viewModel.busy.value == null }

        // Its own knobs, in setup.
        pedal.turn(NamSettings.STOMP, 0)
        wait { !viewModel.stomp.value && viewModel.nam.value.slots[0].name == "Amp A" && viewModel.busy.value == null }
        pedal.turn(NamSettings.STOMP, 1)
        wait { viewModel.stomp.value && viewModel.nam.value.slots[0].name == "Fuzz" && viewModel.busy.value == null }
        pedal.turn(NamSettings.output.id, 60)
        connect()
        assertEquals(60, viewModel.nam.value.settings[NamSettings.output.id])
    }

    @Test
    fun `trying a capture keeps nothing`() {
        connectDemo()
        viewModel.startNam()
        wait { viewModel.nam.value.ready && viewModel.busy.value == null }
        val nam = File("../protocol/src/test/resources/a2_example.nam")
        viewModel.importCaptures(listOf(Uri.fromFile(nam)))
        wait { viewModel.captures.value.size == 1 && viewModel.busy.value == null }
        for (slot in 0..1) {
            viewModel.load(viewModel.captures.value.single().captures.single(), slot)
            wait { viewModel.nam.value.slots[slot].name == "a2_example" && viewModel.busy.value == null }
        }
        viewModel.setNamMode(NamMode.BOTH)
        wait { viewModel.nam.value.mode == NamMode.BOTH }

        tab("Captures")
        compose.onNodeWithText("TONE3000").performClick()
        wait { viewModel.browsing.value.tones.size == 2 }
        compose.onNodeWithText("ENGL 120").performClick()
        wait { viewModel.tone.value?.files != null }
        compose.waitForIdle()
        compose.onAllNodesWithText("Try").onFirst().performClick()
        wait { viewModel.nam.value.slots[1].name == "ENGL 120 1" && viewModel.nam.value.mode == NamMode.B && viewModel.busy.value == null }
        picture("22-trying")
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        picture("23-trying-browse")
        compose.onNodeWithText("Back").performClick()
        compose.waitForIdle()
        wait { viewModel.nam.value.slots[1].name == "a2_example" && viewModel.nam.value.mode == NamMode.BOTH && viewModel.busy.value == null }
        assertEquals(1, viewModel.captures.value.size)
        assertEquals(null, viewModel.trial.value)
    }

    @Test
    fun `trying in an empty place empties it again`() {
        connectDemo()
        viewModel.startNam()
        wait { viewModel.nam.value.ready && viewModel.busy.value == null }
        val info = ToneInfo(1, "Tone", Kind.NAM, "ann", "https://www.tone3000.com/tones/1")
        viewModel.tryOut(info, ToneFile("One", "lite", "https://x/nam"))
        // Not on the TONE3000 page, so it is taken back right away.
        wait { viewModel.trial.value != null }
        wait { compose.waitForIdle(); viewModel.trial.value == null && viewModel.nam.value.slots.all { it.name == null } && viewModel.busy.value == null }
    }

    @Test
    fun `the tuner works without a pedal`() {
        compose.onNodeWithContentDescription("Tuner").performClick()
        compose.onNodeWithText("Allow the microphone").assertIsDisplayed()
        compose.onNodeWithText("Microphone").assertDoesNotExist()
        viewModel.setPhoneReference(442)
        compose.waitForIdle()
        compose.onNodeWithText("442 Hz").assertIsDisplayed()
        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("Connect the pedal").assertExists()
    }

    /** Stands in for the website. */
    private class Tones : ToneService {
        private fun info(id: Long, title: String, files: Int) = ToneInfo(
            id, title, Kind.NAM, "ann", "https://www.tone3000.com/tones/$id", "t3k", "Amp + Cab",
            System.currentTimeMillis() - 8 * 86_400_000L, 29_000, files, "https://x/image$id", "https://x/avatar",
        )
        override fun signInPage(signIn: SignIn): Uri = Uri.EMPTY
        override suspend fun finishSignIn(answer: Uri, signIn: SignIn): Tokens? = null
        override fun signOut() {}
        override suspend fun search(query: ToneQuery, page: Int) =
            TonePage(listOf(info(1, "British Crunch", 1), info(2, "ENGL 120", 3)).filter { query.text in it.title }, more = false)
        override suspend fun tone(id: Long) = info(id, "Tone", 1)
        override suspend fun files(tone: ToneInfo) = List(tone.files) { ToneFile("${tone.title} ${it + 1}", "lite", "https://x/nam") }
        override suspend fun download(address: String): ByteArray = when (address) {
            "https://x/nam" -> File("../protocol/src/test/resources/a2_example.nam").readBytes()
            else -> java.io.ByteArrayOutputStream().also {
                Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(if (address.endsWith("2")) 0xFF2B5A8A.toInt() else 0xFF8A5A2B.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, it)
            }.toByteArray()
        }
    }

    @Test
    fun `from TONE3000 to a group of captures`() {
        connectDemo()
        viewModel.startNam()
        wait { viewModel.nam.value.ready && viewModel.busy.value == null }
        tab("Captures")
        compose.onNodeWithText("TONE3000").performClick()
        wait { viewModel.browsing.value.tones.size == 2 }
        picture("16-browse")
        compose.onNodeWithText("ENGL 120").performClick()
        wait { viewModel.tone.value?.files != null }
        compose.onNodeWithText("All 3").performClick()
        picture("17-tone")
        compose.onNodeWithText("Download").performClick()
        wait { viewModel.captures.value.singleOrNull()?.captures?.size == 3 && viewModel.busy.value == null }
        compose.onNodeWithText("Back").performClick()
        tab("Captures")
        compose.waitForIdle()
        compose.onNodeWithText("ENGL 120 2").assertDoesNotExist()
        compose.onNodeWithText("ENGL 120").performClick()
        compose.onNodeWithText("ENGL 120 2").assertIsDisplayed()
        picture("18-group")
        compose.onNodeWithText("ENGL 120 2").performClick()
        picture("19-capture")
        compose.onNodeWithText("Load in B").performClick()
        wait { viewModel.nam.value.slots[1].name == "ENGL 120 2" && viewModel.busy.value == null }
        tab("Play")
        wait { compose.waitForIdle(); compose.onAllNodesWithContentDescription("Picture of ENGL 120 2").fetchSemanticsNodes().isNotEmpty() }
        picture("25-live-picture")
        tab("Captures")
        viewModel.rename(viewModel.captures.value.single(), "Lead sounds")
        wait { viewModel.captures.value.single().title == "Lead sounds" }
        compose.onNodeWithText("Lead sounds").assertIsDisplayed()
    }

    @Test
    fun `a file the pedal can't play is refused by name`() {
        val file = File.createTempFile("wrong", ".nam").apply { writeText("""{"architecture":"LSTM","config":{},"weights":[]}""") }
        viewModel.importCaptures(listOf(Uri.fromFile(file)))
        wait { viewModel.message.value != null }
        assertEquals("${file.name}: not an A2-Lite model, the only kind the pedal can play", viewModel.message.value)
        assertEquals(0, viewModel.captures.value.size)
    }
}
