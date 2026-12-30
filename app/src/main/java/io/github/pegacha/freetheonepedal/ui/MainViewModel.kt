package io.github.pegacha.freetheonepedal.ui

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.pegacha.freetheonepedal.appearance.Appearance
import io.github.pegacha.freetheonepedal.appearance.AppearanceStore
import io.github.pegacha.freetheonepedal.captures.Capture
import io.github.pegacha.freetheonepedal.captures.CaptureGroup
import io.github.pegacha.freetheonepedal.captures.Captures
import io.github.pegacha.freetheonepedal.captures.Kind
import io.github.pegacha.freetheonepedal.captures.Scene
import io.github.pegacha.freetheonepedal.captures.SceneFile
import io.github.pegacha.freetheonepedal.captures.Scenes
import io.github.pegacha.freetheonepedal.captures.SignIn
import io.github.pegacha.freetheonepedal.captures.Tokens
import io.github.pegacha.freetheonepedal.captures.Tone3000
import io.github.pegacha.freetheonepedal.captures.ToneFile
import io.github.pegacha.freetheonepedal.captures.ToneInfo
import io.github.pegacha.freetheonepedal.captures.ToneQuery
import io.github.pegacha.freetheonepedal.captures.ToneService
import io.github.pegacha.freetheonepedal.library.Library
import io.github.pegacha.freetheonepedal.library.LibraryPreset
import io.github.pegacha.freetheonepedal.nam.Cabinet
import io.github.pegacha.freetheonepedal.nam.DemoFlash
import io.github.pegacha.freetheonepedal.nam.DemoNam
import io.github.pegacha.freetheonepedal.nam.Installation
import io.github.pegacha.freetheonepedal.nam.InstalledState
import io.github.pegacha.freetheonepedal.nam.Installer
import io.github.pegacha.freetheonepedal.nam.Loader
import io.github.pegacha.freetheonepedal.nam.NamCapture
import io.github.pegacha.freetheonepedal.nam.NamClient
import io.github.pegacha.freetheonepedal.nam.NamMode
import io.github.pegacha.freetheonepedal.nam.NamSettings
import io.github.pegacha.freetheonepedal.nam.NamStatus
import io.github.pegacha.freetheonepedal.nam.PedalFlash
import io.github.pegacha.freetheonepedal.nam.RamFirmware
import io.github.pegacha.freetheonepedal.protocol.CABINET_ACTIVE
import io.github.pegacha.freetheonepedal.protocol.DemoPedal
import io.github.pegacha.freetheonepedal.protocol.LayoutException
import io.github.pegacha.freetheonepedal.protocol.LedColor
import io.github.pegacha.freetheonepedal.protocol.PRESET_COUNT
import io.github.pegacha.freetheonepedal.protocol.PedalClient
import io.github.pegacha.freetheonepedal.protocol.PedalException
import io.github.pegacha.freetheonepedal.protocol.PedalLink
import io.github.pegacha.freetheonepedal.protocol.PedalState
import io.github.pegacha.freetheonepedal.protocol.PedalStatus
import io.github.pegacha.freetheonepedal.protocol.Phase
import io.github.pegacha.freetheonepedal.protocol.Preset
import io.github.pegacha.freetheonepedal.protocol.PresetDetails
import io.github.pegacha.freetheonepedal.protocol.PresetFile
import io.github.pegacha.freetheonepedal.protocol.Slot
import io.github.pegacha.freetheonepedal.protocol.TxpFile
import io.github.pegacha.freetheonepedal.protocol.ValueKey
import io.github.pegacha.freetheonepedal.usb.PedalPort
import io.github.pegacha.freetheonepedal.usb.UsbLink
import io.github.pegacha.freetheonepedal.usb.UsbLoader
import io.github.pegacha.freetheonepedal.usb.UsbPorts
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.CheckedOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Work that takes a while, shown over the screen. [done] of [total] is null when it can't be told. */
data class Busy(val label: String, val done: Int? = null, val total: Int = 0, val pedal: Boolean = false, val progress: Float? = null)

/** What is seen of TONE3000. [page] is the last one that was read. */
data class Browsing(
    val query: ToneQuery = ToneQuery(),
    val tones: List<ToneInfo> = emptyList(),
    val page: Int = 0,
    val more: Boolean = false,
    val loading: Boolean = false,
    val problem: String? = null,
)

/** Something from TONE3000 that is only on the pedal, and what was there before. */
data class Trial(val file: ToneFile, val mode: NamMode?, val cabinetOn: Boolean, val slots: Set<Int> = emptySet(), val cabinets: Set<Int> = emptySet())

/** A tone that was opened there; its [files] are null until they are known. */
data class OpenTone(val info: ToneInfo, val files: List<ToneFile>? = null)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel @JvmOverloads constructor(application: Application, testService: ToneService? = null) : AndroidViewModel(application) {
    private val appearanceStore = AppearanceStore(application)
    val appearance: StateFlow<Appearance> = appearanceStore.appearance

    private val library = Library(File(application.filesDir, "library"))
    val libraryPresets: StateFlow<List<LibraryPreset>> = library.presets

    /** Outlives the screen just long enough to let go of the pedal properly. */
    private val pedalScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val connecting = Mutex()
    private val client = MutableStateFlow<PedalClient?>(null)

    val status: StateFlow<PedalStatus> = client
        .flatMapLatest { it?.status ?: MutableStateFlow(PedalStatus()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PedalStatus())

    /** The other connection, when the pedal runs the NAM firmware. At most one of the two is there. */
    private val namClient = MutableStateFlow<NamClient?>(null)

    val nam: StateFlow<NamStatus> = namClient
        .flatMapLatest { it?.status ?: MutableStateFlow(NamStatus()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, NamStatus())

    private val storedCaptures = Captures(File(application.filesDir, "captures"))
    val captures: StateFlow<List<CaptureGroup>> = storedCaptures.groups
    private val storedScenes = Scenes(File(application.filesDir, "scenes.json"))
    val scenes: StateFlow<List<Scene>> = storedScenes.all
    private val phonePreferences = application.getSharedPreferences("nam", Context.MODE_PRIVATE)
    private val offlinePreferences = application.getSharedPreferences("nam-offline", Context.MODE_PRIVATE)

    /** What is known of the pedal, or of what was set up without one: neither changes the other. */
    @Volatile
    private var namPreferences = phonePreferences
    private val ports = UsbPorts(application)

    private val _demo = MutableStateFlow(false)
    val demo: StateFlow<Boolean> = _demo.asStateFlow()

    private val _offline = MutableStateFlow(false)

    /** The NAM pages without a pedal. What is set there stays on the phone; a scene takes it to the pedal. */
    val offline: StateFlow<Boolean> = _offline.asStateFlow()

    private val _busy = MutableStateFlow<Busy?>(null)
    val busy: StateFlow<Busy?> = _busy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Presets as they were before the first change made here, to be able to go back. */
    private val _original = MutableStateFlow<Map<Int, PresetDetails>>(emptyMap())
    val original: StateFlow<Map<Int, PresetDetails>> = _original.asStateFlow()

    /** A backup that was opened and waits for a yes. */
    private val _restoring = MutableStateFlow<PresetFile?>(null)
    val restoring: StateFlow<PresetFile?> = _restoring.asStateFlow()

    fun setAppearance(appearance: Appearance) = appearanceStore.save(appearance)

    fun messageShown() {
        _message.value = null
    }

    // Connection

    fun connectIfAllowed() {
        if (!_demo.value && ports.current?.let { it != PedalPort.LOADER && ports.isAllowed(it) } == true) connect()
    }

    /** A real pedal takes over from the demo. */
    fun onPluggedIn() = connect()

    fun connect() = connect(demo = false)

    fun connectDemo() = connect(demo = true)

    fun disconnect() {
        pedalScope.launch { connecting.withLock { letGo() } }
    }

    private fun connect(demo: Boolean) {
        val ready = status.value.ready || nam.value.ready
        if (connecting.isLocked || (ready && !_offline.value && _demo.value == demo)) return
        if (_offline.value && ports.current == null) {
            say("Plug the pedal in first")
            return
        }
        pedalScope.launch {
            connecting.withLock {
                letGo()
                useStore(phonePreferences)
                _demo.value = demo
                orReport {
                    when {
                        demo -> connectOriginal(DemoPedal())
                        ports.current == PedalPort.NAM -> connectRunning(UsbLink(getApplication(), PedalPort.NAM))
                        ports.current == PedalPort.LOADER -> {
                            // Also the way back if it can't start by itself any more.
                            val settings = rememberedSettings()
                            startFromMemory(ownFirmware())
                            putCapturesBack()
                            namClient.value?.applySettings(settings)
                        }
                        else -> connectOriginal(UsbLink(getApplication(), PedalPort.ORIGINAL))
                    }
                }
            }
        }
    }

    fun openOffline() {
        if (connecting.isLocked || _busy.value != null) return
        _busy.value = Busy("Opening")
        pedalScope.launch {
            try {
                connecting.withLock {
                    letGo()
                    loading.join()
                    useStore(offlinePreferences)
                    _offline.value = true
                    orReport {
                        connectNam(DemoNam())
                        val settings = rememberedSettings()
                        try {
                            putCapturesBack()
                        } catch (e: IOException) {
                            report(e)
                        }
                        namClient.value?.applySettings(settings)
                    }
                }
            } finally {
                _busy.value = null
            }
        }
    }

    /** The first time without a pedal starts from how the pedal was last. */
    private fun useStore(store: SharedPreferences) {
        if (store === namPreferences) return
        if (store === offlinePreferences && store.all.isEmpty()) {
            store.edit().apply {
                for ((key, value) in phonePreferences.all) when (value) {
                    is String -> putString(key, value)
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is Float -> putFloat(key, value)
                }
            }.apply()
        }
        namPreferences = store
        _stomp.value = store.getBoolean("stomp", false)
        _levelsMatched.value = store.getBoolean(key("matched"), false)
        _loudest.value = store.getBoolean("loudest", false)
    }

    private fun rememberSettings() {
        val pedal = namClient.value ?: return
        if (_demo.value || _trial.value != null || !pedal.status.value.ready) return
        namPreferences.edit().putString("settings", asText(pedal.sceneSettings() - NamSettings.STOMP)).apply()
    }

    /** Read before connecting: what the pedal then has replaces them. */
    private fun rememberedSettings(): Map<Int, Int> = settingsIn(namPreferences.getString("settings", null)) - NamSettings.BYPASS

    private suspend fun connectOriginal(link: PedalLink) {
        val new = PedalClient(link, pedalScope)
        client.value = new
        new.connect()
        // Frees the port when the pedal is unplugged, for the next time.
        pedalScope.launch {
            new.status.first { it.phase == Phase.OFFLINE }
            new.disconnect()
        }
    }

    private suspend fun connectNam(link: PedalLink) {
        val new = NamClient(link, pedalScope)
        namClient.value = new
        new.isLoudest = _loudest.value
        new.connect()
        val following = pedalScope.launch { follow(new) }
        pedalScope.launch {
            new.status.first { it.phase == Phase.OFFLINE }
            following.cancel()
            new.disconnect()
        }
    }

    /** Regular or Stomp can also be chosen on the pedal; each has its own captures. */
    private suspend fun follow(pedal: NamClient) {
        pedal.status.map { it.stomp }.distinctUntilChanged().drop(1).collect {
            busy.first { it == null }
            val stomp = pedal.status.value.stomp
            if (namClient.value === pedal && pedal.status.value.ready && stomp != _stomp.value) setStomp(stomp)
        }
    }

    /** The firmware was already there. If the pedal started it by itself, it also has its captures and settings. */
    internal suspend fun connectRunning(link: PedalLink) {
        connectNam(link)
        val pedal = namClient.value ?: return
        phonePreferences.edit().putBoolean("installed", pedal.status.value.installed).apply()
        if (!pedal.status.value.installed) return
        loading.join()
        if (filled(pedal).isEmpty()) putCapturesBack() else takeOver(pedal)
    }

    /** What is on the pedal counts, whatever the phone remembers. */
    private fun takeOver(pedal: NamClient) {
        val status = pedal.status.value
        _stomp.value = status.stomp
        _levelsMatched.value = namPreferences.getBoolean(key("matched"), false)
        val all = captures.value.flatMap { it.captures }
        fun file(key: String, kind: Kind, name: String?): String? {
            if (name == null) return null
            fun isIt(capture: Capture) = capture.kind == kind && NamCapture.cleanName(capture.name) == name
            return (stored(key)?.takeIf(::isIt) ?: all.firstOrNull(::isIt))?.file?.name
        }
        namPreferences.edit().apply {
            putBoolean("stomp", status.stomp)
            status.slots.forEachIndexed { index, slot ->
                putString(key("slot$index"), file(key("slot$index"), Kind.NAM, slot.name))
                putString(key("cabinet$index"), file(key("cabinet$index"), Kind.CABINET, slot.cabinet))
            }
            putString(key("mode"), status.mode?.name)
            putBoolean(key("cabinetOn"), status.settings[NamSettings.CABINET] == 1)
            status.inputGain?.let { putInt("inputGain", it) }
        }.apply()
    }

    /** For connecting: if it fails, there is no pedal. */
    private suspend fun orReport(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            letGo()
            report(e)
        }
    }

    private suspend fun letGo() {
        rememberSettings()
        client.value?.disconnect()
        client.value = null
        namClient.value?.disconnect()
        namClient.value = null
        gainSearch?.cancel()
        gateSearch?.cancel()
        _scene.value = null
        _trial.value = null
        _demo.value = false
        _offline.value = false
        _original.value = emptyMap()
    }

    // Changing firmware

    /**
     * Starts the NAM firmware from the pedal's memory; what is stored on the pedal isn't touched. If the pedal
     * has it installed, this one only makes it start that.
     */
    fun startNam() = switch("Starting the NAM firmware") {
        val demo = _demo.value
        letGo()
        val settings = rememberedSettings()
        if (demo) {
            _demo.value = true
            connectNam(DemoNam(playing = true, installed = demoFlash.startsNam, flash = demoFlash))
        } else {
            val firmware = ownFirmware()
            startFromMemory(firmware)
            if (phonePreferences.getBoolean("installed", false)) {
                namClient.value?.startInstalled()
                letGo()
                delay(1500)
                if (ports.await(PedalPort.NAM, 15_000) == null) {
                    phonePreferences.edit().remove("installed").apply()
                    throw PedalException("The pedal no longer has the NAM firmware installed. Switch again to start it from memory.")
                }
                delay(1000)
                connectRunning(UsbLink(getApplication(), PedalPort.NAM, justAppeared = true))
                return@switch
            }
        }
        try {
            putCapturesBack()
            // The demo starts afresh.
            if (!demo) namClient.value?.applySettings(settings)
        } catch (e: IOException) {
            // The firmware runs all the same.
            report(e)
        }
    }

    private suspend fun ownFirmware() =
        withContext(Dispatchers.IO) { getApplication<Application>().assets.open("nam.elf").use { RamFirmware.parse(it.readBytes()) } }

    /** Only IK's firmware knows the way to the loader in the chip. */
    private suspend fun startFromMemory(firmware: RamFirmware, justAppeared: Boolean = false) {
        if (ports.find(PedalPort.LOADER) == null) {
            val link = UsbLink(getApplication(), PedalPort.ORIGINAL, justAppeared)
            link.open({}, {})
            link.write(Loader.ENTER)
            delay(300)
            link.close()
            ports.await(PedalPort.LOADER, 15_000) ?: throw PedalException("The pedal didn't change over. Unplug it and plug it in again.")
        }
        UsbLoader(getApplication()).start(firmware, justAppeared = true)
        ports.await(PedalPort.NAM, 20_000) ?: throw PedalException("The NAM firmware didn't start. Unplug the pedal and plug it in again.")
        // Its sound chip takes a moment.
        delay(1000)
        connectNam(UsbLink(getApplication(), PedalPort.NAM, justAppeared = true))
    }

    /** The app's own firmware in place of an older one the pedal has installed, until it loses power. */
    fun tryFirmware() = switch("Starting the test firmware") {
        val pedal = namClient.value ?: return@switch
        val settings = pedal.sceneSettings()
        replaceRunning(pedal)
        try {
            putCapturesBack()
            namClient.value?.applySettings(settings)
        } catch (e: IOException) {
            report(e)
        }
    }

    /** Through IK's firmware, to the app's own in the pedal's memory. */
    private suspend fun replaceRunning(pedal: NamClient) {
        val firmware = ownFirmware()
        pedal.leave()
        letGo()
        ports.await(PedalPort.ORIGINAL, 20_000) ?: throw PedalException("The pedal didn't change over. Unplug it and plug it in again.")
        delay(2000)
        startFromMemory(firmware, justAppeared = true)
    }

    // Installing

    private val demoFlash = DemoFlash()

    private suspend fun installation(demo: Boolean): Installation {
        val firmware = ownFirmware()
        val selector = withContext(Dispatchers.IO) { getApplication<Application>().assets.open("selector.bin").use { it.readBytes() } }
        return Installation(firmware, selector, demoFlash.original.takeIf { demo })
    }

    /** What the pedal has installed, next to the app's own. */
    val installed: StateFlow<InstalledState> = nam
        .map { it.flash to it.installed }.distinctUntilChanged()
        .map { (flash, installed) ->
            (if (flash.isEmpty()) null else installation(_demo.value).state(flash)) ?: if (installed) InstalledState.OLDER else InstalledState.NONE
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, InstalledState.NONE)

    /** Installs the app's NAM firmware on the pedal. The first time, all that is on the pedal goes to [backup] before. */
    fun install(backup: Uri?) = changeFlash("Installing") { flash, installation ->
        val installer = Installer(flash, installation)
        if (backup != null) backUpFlash(installer, backup)
        _busy.value = Busy("Installing", pedal = true, progress = 0f)
        installer.install(::showProgress)
        PedalFlash.Restart.INSTALLED
    }

    /** All that is on the pedal. Only reads. */
    fun backUpAll(to: Uri) = changeFlash("Backing up") { flash, installation ->
        backUpFlash(Installer(flash, installation), to)
        null
    }

    fun uninstall() = changeFlash("Removing") { flash, installation ->
        Installer(flash, installation).remove(::showProgress)
        PedalFlash.Restart.PLAIN
    }

    private fun showProgress(progress: Float) = _busy.update { it?.copy(progress = progress) }

    private suspend fun backUpFlash(installer: Installer, to: Uri) {
        _busy.value = Busy("Backing up", pedal = true, progress = 0f)
        val resolver = getApplication<Application>().contentResolver
        val written = CRC32()
        val output = resolver.openOutputStream(to, "wt") ?: throw IOException("The file can't be written")
        output.buffered(1 shl 16).use { file -> installer.backUp(CheckedOutputStream(file, written), ::showProgress) }
        val saved = CRC32()
        open(to).use { file ->
            val chunk = ByteArray(1 shl 16)
            while (true) {
                val count = file.read(chunk)
                if (count < 0) break
                saved.update(chunk, 0, count)
            }
        }
        if (saved.value != written.value) throw IOException("The backup wasn't saved properly. Nothing was changed on the pedal.")
    }

    private fun changeFlash(label: String, change: suspend (PedalFlash, Installation) -> PedalFlash.Restart?) = switch(label) {
        val pedal = namClient.value ?: return@switch
        val demo = _demo.value
        val installation = installation(demo)
        val settings = pedal.sceneSettings()
        val sound = pedal.status.value.sound
        // Started from memory, the pedal has other captures stored than it plays, or none.
        val unsaved = !pedal.status.value.installed && (0..1).any { stored(key("slot$it")) != null }
        val hadIt = installed.value != InstalledState.NONE
        // The one that is installed may be from before this.
        if (!demo && pedal.status.value.flash.isEmpty()) replaceRunning(pedal)
        letGo()
        _demo.value = demo
        val flash = PedalFlash(if (demo) DemoNam(flash = demoFlash) else UsbLink(getApplication(), PedalPort.NAM))
        val restart = try {
            if (!flash.open()) throw PedalException("The pedal can't read its memory. Nothing was changed.")
            change(flash, installation).also { if (it != null) flash.restart(it) }
        } finally {
            withContext(NonCancellable) { flash.close() }
        }
        if (restart == null) {
            connectNam(if (demo) DemoNam(playing = true, installed = demoFlash.startsNam, flash = demoFlash) else UsbLink(getApplication(), PedalPort.NAM))
            val same = namClient.value ?: return@switch
            if (filled(same).isEmpty()) {
                putCapturesBack()
                same.applySettings(settings)
            }
            same.setSound(sound)
            say("Backed up")
            return@switch
        }
        val nam = restart == PedalFlash.Restart.INSTALLED
        if (demo) {
            if (nam) connectNam(DemoNam(playing = true, installed = true, flash = demoFlash)) else connectOriginal(DemoPedal())
        } else {
            phonePreferences.edit().putBoolean("installed", nam).apply()
            delay(1500)
            val port = if (nam) PedalPort.NAM else PedalPort.ORIGINAL
            ports.await(port, 20_000) ?: throw PedalException("Done, but the pedal didn't restart. Unplug it and plug it in again.")
            delay(1000)
            val link = UsbLink(getApplication(), port, justAppeared = true)
            if (!nam) connectOriginal(link) else if (unsaved) connectNam(link) else connectRunning(link)
        }
        val new = namClient.value
        if (nam && new != null) {
            if (unsaved) {
                putCapturesBack()
                removeOthers(new)
            }
            if (unsaved || !hadIt) new.applySettings(settings)
        }
        say(if (nam) "Installed" else "Removed")
    }

    fun startOriginal() = switch("Going back to IK's firmware") {
        val demo = _demo.value
        namClient.value?.leave()
        letGo()
        if (demo) {
            _demo.value = true
            connectOriginal(DemoPedal())
        } else {
            ports.await(PedalPort.ORIGINAL, 20_000) ?: throw PedalException("Unplug the pedal and plug it in again to get IK's firmware back.")
            delay(1000)
            connectOriginal(UsbLink(getApplication(), PedalPort.ORIGINAL, justAppeared = true))
        }
    }

    private fun switch(label: String, block: suspend () -> Unit) {
        if (connecting.isLocked || _busy.value != null) return
        _busy.value = Busy(label, pedal = true)
        pedalScope.launch {
            try {
                connecting.withLock { orReport(block) }
            } finally {
                _busy.value = null
            }
        }
    }

    // The NAM firmware

    /** It forgets its captures without power, so the app remembers which were in. */
    private suspend fun putCapturesBack() {
        val pedal = namClient.value ?: return
        for (slot in 0..1) {
            stored(key("slot$slot"))?.let { pedal.load(slot, storedCaptures.readCapture(it), it.name) }
            stored(key("cabinet$slot"))?.let { pedal.loadCabinet(slot, storedCaptures.readCabinet(it), it.name) }
        }
        pedal.setCabinetOn(namPreferences.getBoolean(key("cabinetOn"), false))
        namPreferences.getInt("inputGain", 0).let { if (it != pedal.status.value.inputGain) pedal.setInputGain(it) }
        matchLevels(pedal)
        if (_stomp.value != pedal.status.value.stomp) pedal.setStomp(_stomp.value)
        chooseMode(pedal, (0..1).filter { stored(key("slot$it")) != null })
    }

    private val _stomp = MutableStateFlow(namPreferences.getBoolean("stomp", false))

    /** Whether the footswitch turns a capture of its own on and off, rather than changing between A and B. */
    val stomp: StateFlow<Boolean> = _stomp.asStateFlow()

    /** The two keep their own captures and levels. */
    private fun key(name: String) = if (_stomp.value) "stomp.$name" else name

    /** Silent meanwhile, like [loadScene]. */
    fun setStomp(on: Boolean) = actNam("Loading") { pedal ->
        if (_stomp.value == on) return@actNam
        val sound = pedal.status.value.sound
        pedal.setSound(false)
        changeOver(on, pedal)
        pedal.applySettings(ampSettings())
        putCapturesBack()
        removeOthers(pedal)
        _scene.value = null
        if (sound) pedal.setSound(true)
    }

    /** Takes out what the phone doesn't remember putting in. */
    private suspend fun removeOthers(pedal: NamClient) {
        val status = pedal.status.value
        val empty = (0..1).filter { status.slots[it].name != null && stored(key("slot$it")) == null }
        for (slot in empty) pedal.remove(slot)
        for (slot in 0..1) if (status.slots[slot].cabinet != null && stored(key("cabinet$slot")) == null) pedal.removeCabinet(slot)
        if (empty.isNotEmpty()) matchLevels(pedal)
    }

    private fun changeOver(stomp: Boolean, pedal: NamClient) {
        val amps = asText(pedal.status.value.settings.filterKeys { it in AMP_SETTINGS || NamSettings.isEffect(it) })
        namPreferences.edit().putString(key("amps"), amps).putBoolean("stomp", stomp).apply()
        _stomp.value = stomp
        _levelsMatched.value = namPreferences.getBoolean(key("matched"), false)
    }

    /** Level, drive, bass, mid, treble, light and effects as they were when it was changed over. */
    private fun ampSettings(): Map<Int, Int> = AMP_SETTINGS.associateWith { 0 } +
        mapOf(NamSettings.light(0) to if (_stomp.value) NamSettings.BLUE else NamSettings.GREEN, NamSettings.light(1) to NamSettings.RED) +
        settingsIn(namPreferences.getString(key("amps"), null))

    private fun asText(settings: Map<Int, Int>) = settings.entries.joinToString(" ") { "${it.key}=${it.value}" }

    private fun settingsIn(text: String?): Map<Int, Int> =
        text.orEmpty().split(' ').filter { '=' in it }.associate { it.substringBefore('=').toInt() to it.substringAfter('=').toInt() }

    /** A stomp plays all it has; otherwise it is A or B, never both. Slots without a capture on the phone don't count. */
    private suspend fun chooseMode(pedal: NamClient, filled: List<Int>) {
        val now = pedal.status.value.mode
        val mode = when {
            filled.isEmpty() -> return
            _stomp.value -> if (filled.size == 2) NamMode.BOTH else if (0 in filled) NamMode.A else NamMode.B
            else -> listOf(namPreferences.getString(key("mode"), null), now?.name).firstNotNullOfOrNull { name ->
                NamMode.entries.firstOrNull { it.name == name && it != NamMode.BOTH && it.slots.single() in filled }
            } ?: if (0 in filled) NamMode.A else NamMode.B
        }
        pedal.setMode(mode)
    }

    private fun filled(pedal: NamClient) = (0..1).filter { pedal.status.value.slots[it].name != null }

    /** For the right side of a stomp, which can do without. */
    fun removeCapture(slot: Int) = actNam { pedal ->
        chooseMode(pedal, filled(pedal) - slot)
        pedal.remove(slot)
        matchLevels(pedal)
        namPreferences.edit().remove(key("slot$slot")).apply()
    }

    /** What the user put in "slot0", "cabinet1" and so on. */
    private fun stored(key: String): Capture? = captures.value.flatMap { it.captures }.firstOrNull { it.file.name == namPreferences.getString(key, null) }

    /** The picture of what is in a slot. By name first: that is what the pedal tells. */
    fun pictureIn(slot: Int, groups: List<CaptureGroup>): File? {
        val name = nam.value.slots[slot].name ?: return null
        val put = namPreferences.getString(key("slot$slot"), null)
        fun group(isIt: (Capture) -> Boolean) = groups.firstOrNull { group -> group.kind == Kind.NAM && group.captures.any(isIt) }
        fun isNamed(capture: Capture) = NamCapture.cleanName(capture.name) == name
        return (group { isNamed(it) && it.file.name == put } ?: group(::isNamed) ?: group { it.file.name == put })?.image
    }

    fun load(capture: Capture, slot: Int) = actNam("Loading") { pedal ->
        if (capture.kind == Kind.NAM) {
            val new = pedal.status.value.slots[slot].name == null
            pedal.load(slot, storedCaptures.readCapture(capture), capture.name)
            matchLevels(pedal)
            if (new) chooseMode(pedal, filled(pedal))
            namPreferences.edit().putString(key("slot$slot"), capture.file.name).apply()
        } else {
            pedal.loadCabinet(slot, storedCaptures.readCabinet(capture), capture.name)
            pedal.setCabinetOn(true)
            namPreferences.edit().putString(key("cabinet$slot"), capture.file.name).putBoolean(key("cabinetOn"), true).apply()
        }
    }

    private val _levelsMatched = MutableStateFlow(namPreferences.getBoolean(key("matched"), false))
    val levelsMatched: StateFlow<Boolean> = _levelsMatched.asStateFlow()

    /** Turns the louder capture down to the other. Turning it off brings back the levels from before. */
    fun setLevelsMatched(on: Boolean) = actNam { pedal ->
        val levels = List(2, NamSettings::level)
        if (on) {
            if (pedal.matchingLevels() == null) throw IOException("One of these captures doesn't say how loud it is")
            val before = levels.map { it.fromWire(pedal.status.value.settings[it.id] ?: 0) }
            namPreferences.edit().putBoolean(key("matched"), true).putFloat(key("level0"), before[0]).putFloat(key("level1"), before[1]).apply()
            _levelsMatched.value = true
            matchLevels(pedal)
        } else {
            namPreferences.edit().putBoolean(key("matched"), false).apply()
            _levelsMatched.value = false
            pedal.setLevels(List(2) { namPreferences.getFloat(key("level$it"), 0f) })
        }
    }

    /** Whenever a capture changes. With only one, or one that doesn't tell, both stay as they are made. */
    private suspend fun matchLevels(pedal: NamClient) {
        if (_levelsMatched.value) pedal.setLevels(pedal.matchingLevels() ?: listOf(0f, 0f))
    }

    fun removeCabinet(slot: Int) = actNam {
        it.removeCabinet(slot)
        namPreferences.edit().remove(key("cabinet$slot")).apply()
    }

    private val _tunerMicrophone = MutableStateFlow(phonePreferences.getBoolean("microphone", false))

    /** Whether the tuner hears the room rather than the pedal. */
    val tunerMicrophone: StateFlow<Boolean> = _tunerMicrophone.asStateFlow()

    fun setTunerMicrophone(on: Boolean) {
        phonePreferences.edit().putBoolean("microphone", on).apply()
        _tunerMicrophone.value = on
    }

    private val _tunerStrobe = MutableStateFlow(phonePreferences.getBoolean("strobe", false))
    val tunerStrobe: StateFlow<Boolean> = _tunerStrobe.asStateFlow()

    fun setTunerStrobe(on: Boolean) {
        phonePreferences.edit().putBoolean("strobe", on).apply()
        _tunerStrobe.value = on
    }

    private val _phoneReference = MutableStateFlow(phonePreferences.getInt("reference", 440))

    /** For tuning without a pedal. */
    val phoneReference: StateFlow<Int> = _phoneReference.asStateFlow()

    fun setPhoneReference(hz: Int) {
        phonePreferences.edit().putInt("reference", hz).apply()
        _phoneReference.value = hz
    }

    fun setTuner(on: Boolean, muted: Boolean = true) = actNam { it.setTuner(on, muted) }

    fun setNamMode(mode: NamMode) = actNam {
        it.setMode(mode)
        namPreferences.edit().putString(key("mode"), mode.name).apply()
    }

    fun setNamSound(on: Boolean) = actNam { it.setSound(on) }

    private val _scene = MutableStateFlow<String?>(null)

    /** The name of the scene that was loaded or saved last. */
    val scene: StateFlow<String?> = _scene.asStateFlow()

    fun saveScene(name: String) = actNam { pedal ->
        val status = pedal.status.value
        fun file(key: String, onPedal: String?): SceneFile? {
            if (onPedal == null) return null
            val capture = stored(key) ?: throw IOException("$onPedal isn't kept on the phone, so it can't be in a scene")
            return SceneFile(capture.file.name, capture.name)
        }
        storedScenes.save(
            Scene(
                name,
                captures = List(2) { file(key("slot$it"), status.slots[it].name) },
                cabinets = List(2) { file(key("cabinet$it"), status.slots[it].cabinet) },
                settings = pedal.sceneSettings(),
                inputGain = status.inputGain ?: 0,
                loudest = _loudest.value,
                matched = _levelsMatched.value,
                unmatchedLevels = List(2) { namPreferences.getFloat(key("level$it"), 0f) },
            ),
        )
        _scene.value = name
        say("Saved $name")
    }

    /** Silent meanwhile. If something goes wrong the sound stays off, as nobody knows how loud it would be. */
    fun loadScene(scene: Scene) = actNam("Loading") { pedal ->
        val all = captures.value.flatMap { it.captures }
        fun find(file: SceneFile?) = file?.let { wanted -> all.firstOrNull { it.file.name == wanted.file } ?: throw IOException("${wanted.name} was deleted from the phone") }
        val amps = scene.captures.map(::find)
        val cabinets = scene.cabinets.map(::find)
        val before = pedal.status.value
        val sound = before.sound
        pedal.setSound(false)
        val were = List(2) { stored(key("slot$it")) to stored(key("cabinet$it")) }
        // Older scenes know no stomp, but could play both captures at once.
        val stomp = scene.settings[NamSettings.STOMP]?.let { it == 1 } ?: (scene.settings[NamSettings.MODE] == NamMode.BOTH.wire)
        if (stomp != _stomp.value) changeOver(stomp, pedal)
        for (slot in 0..1) {
            // Remembered one by one, as the next may fail.
            amps[slot]?.let {
                if (before.slots[slot].name == null || were[slot].first != it) pedal.load(slot, storedCaptures.readCapture(it), it.name)
                namPreferences.edit().putString(key("slot$slot"), it.file.name).apply()
            }
            val cabinet = cabinets[slot]
            if (cabinet == null) {
                if (before.slots[slot].cabinet != null) pedal.removeCabinet(slot)
            } else if (before.slots[slot].cabinet == null || were[slot].second != cabinet) {
                pedal.loadCabinet(slot, storedCaptures.readCabinet(cabinet), cabinet.name)
            }
            namPreferences.edit().putString(key("cabinet$slot"), cabinet?.file?.name).apply()
        }
        setLoudest(false)
        if (pedal.status.value.inputGain != scene.inputGain) pedal.setInputGain(scene.inputGain)
        // Older scenes don't mention what was added later.
        pedal.applySettings(NamSettings.added.associateWith { 0 } + scene.settings + (NamSettings.STOMP to if (stomp) 1 else 0))
        val mode = NamMode.entries.firstOrNull { it.wire == scene.settings[NamSettings.MODE] }?.takeIf { mode -> mode.slots.all { amps[it] != null } }
        mode?.let { pedal.setMode(it) }
        for (slot in 0..1) if (amps[slot] == null && pedal.status.value.slots[slot].name != null) pedal.remove(slot)
        namPreferences.edit().apply {
            for (slot in 0..1) {
                putString(key("slot$slot"), amps[slot]?.file?.name)
                putFloat(key("level$slot"), scene.unmatchedLevels[slot])
            }
            putString(key("mode"), mode?.name)
            putBoolean(key("cabinetOn"), scene.settings[NamSettings.CABINET] == 1)
            putBoolean(key("matched"), scene.matched)
            putInt("inputGain", scene.inputGain)
        }.apply()
        _levelsMatched.value = scene.matched
        // It starts from the level that was saved.
        setLoudest(scene.loudest)
        _scene.value = scene.name
        if (sound) pedal.setSound(true)
    }

    fun renameScene(scene: Scene, name: String) = onPhone {
        storedScenes.rename(scene, name)
        if (_scene.value == scene.name) _scene.value = name
    }

    fun deleteScene(scene: Scene) = onPhone {
        storedScenes.delete(scene)
        if (_scene.value == scene.name) _scene.value = null
    }

    private val _findingGain = MutableStateFlow<Float?>(null)

    /** How far it is with listening for the input gain, up to 1; null when it isn't. */
    val findingGain: StateFlow<Float?> = _findingGain.asStateFlow()
    private var gainSearch: Job? = null

    fun findInputGain() {
        val pedal = namClient.value ?: return
        if (gainSearch?.isActive == true) return
        _findingGain.value = 0f
        gainSearch = pedalScope.launch {
            try {
                val gain = pedal.findInputGain { _findingGain.value = it }
                namPreferences.edit().putInt("inputGain", gain).apply()
                delay(1200)
            } catch (e: IOException) {
                report(e)
            } finally {
                _findingGain.value = null
            }
        }
    }

    fun stopFindingGain() {
        gainSearch?.cancel()
    }

    private val _findingGate = MutableStateFlow<Float?>(null)

    /** Like [findingGain], for the noise the gate shuts out. */
    val findingGate: StateFlow<Float?> = _findingGate.asStateFlow()
    private var gateSearch: Job? = null

    fun findGate(slot: Int) {
        val pedal = namClient.value ?: return
        if (gateSearch?.isActive == true) return
        _findingGate.value = 0f
        gateSearch = pedalScope.launch {
            try {
                pedal.findGate(slot) { _findingGate.value = it }
                delay(1200)
            } catch (e: IOException) {
                report(e)
            } finally {
                _findingGate.value = null
            }
        }
    }

    fun stopFindingGate() {
        gateSearch?.cancel()
    }

    fun resetInputGain() = actNam {
        it.setInputGain(0)
        namPreferences.edit().remove("inputGain").apply()
    }

    private val _loudest = MutableStateFlow(namPreferences.getBoolean("loudest", false))
    val loudest: StateFlow<Boolean> = _loudest.asStateFlow()

    fun setLoudest(on: Boolean) {
        namPreferences.edit().putBoolean("loudest", on).apply()
        _loudest.value = on
        namClient.value?.isLoudest = on
    }

    fun measureLoad() = actNam { it.measureLoad() }

    fun setNamBypass(on: Boolean) = actNam { it.setBypass(on) }

    fun setNamValue(id: Int, value: Int) {
        namClient.value?.setValue(id, value)
        if (id == NamSettings.CABINET) namPreferences.edit().putBoolean(key("cabinetOn"), value == 1).apply()
    }

    private fun actNam(label: String? = null, block: suspend (NamClient) -> Unit) {
        val pedal = namClient.value ?: return
        run(label) { block(pedal) }
    }

    // Captures on the phone

    fun importCaptures(files: List<Uri>) = onPhone("Importing") {
        val failures = mutableListOf<String>()
        var count = 0
        for (uri in files) {
            val name = fileName(uri)
            try {
                val content = withContext(Dispatchers.IO) { open(uri).use { it.readUpTo(MAX_CAPTURE) } }
                val kind = if (content.size > 4 && String(content, 0, 4, Charsets.US_ASCII) == "RIFF") Kind.CABINET else Kind.NAM
                storedCaptures.add(content, name.substringBeforeLast('.'), kind)
                count++
            } catch (e: LayoutException) {
                failures += "$name: ${e.message}"
            }
        }
        tellAdded(count, failures)
    }

    private fun tellAdded(count: Int, failures: List<String>) = say((listOfNotNull("Added $count".takeIf { count > 0 }) + failures).joinToString("\n"))

    fun delete(captures: List<Capture>) = onPhone { storedCaptures.delete(captures) }

    fun rename(capture: Capture, name: String) = onPhone { storedCaptures.rename(capture, name.trim()) }

    fun rename(group: CaptureGroup, title: String) = onPhone { storedCaptures.rename(group, title.trim()) }

    // TONE3000

    private val _signedIn = MutableStateFlow(testService != null || phonePreferences.contains(TONE_KEY) && phonePreferences.contains("access"))
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    /** Null until the user gives the app their own key. */
    private var tones: ToneService? = testService ?: phonePreferences.getString(TONE_KEY, null)?.let { Tone3000(it, storedTokens(), ::keep) }

    private val _hasToneKey = MutableStateFlow(tones != null)
    val hasToneKey: StateFlow<Boolean> = _hasToneKey.asStateFlow()

    fun setToneKey(key: String) {
        phonePreferences.edit().putString(TONE_KEY, key).apply()
        tones = Tone3000(key, null, ::keep)
        _hasToneKey.value = true
    }

    fun forgetToneKey() {
        signOut()
        phonePreferences.edit().remove(TONE_KEY).apply()
        tones = null
        _hasToneKey.value = false
    }

    private val _browsing = MutableStateFlow(Browsing())
    val browsing: StateFlow<Browsing> = _browsing.asStateFlow()
    private var searching: Job? = null

    private val _tone = MutableStateFlow<OpenTone?>(null)
    val tone: StateFlow<OpenTone?> = _tone.asStateFlow()

    private fun storedTokens(): Tokens? = phonePreferences.getString("access", null)?.let {
        Tokens(it, phonePreferences.getString("refresh", null), phonePreferences.getLong("expires", 0))
    }

    private fun keep(tokens: Tokens?) {
        phonePreferences.edit().apply {
            if (tokens == null) remove("access").remove("refresh").remove("expires")
            else putString("access", tokens.access).putString("refresh", tokens.refresh).putLong("expires", tokens.expires)
        }.apply()
        _signedIn.value = tokens != null
    }

    fun signOut() {
        tones?.signOut()
        _browsing.value = Browsing()
    }

    /** The page to open in the browser. Kept across the app being closed meanwhile. */
    fun signInPage(): Uri? {
        val signIn = Tone3000.newSignIn()
        phonePreferences.edit().putString("state", signIn.state).putString("verifier", signIn.verifier).apply()
        return tones?.signInPage(signIn)
    }

    fun onBrowserAnswer(answer: Uri) {
        val state = phonePreferences.getString("state", null) ?: return
        val signIn = SignIn(state, phonePreferences.getString("verifier", null) ?: return)
        // It works once.
        phonePreferences.edit().remove("state").remove("verifier").apply()
        onPhone("Signing in") {
            if (tones?.finishSignIn(answer, signIn) != null) {
                search(_browsing.value.query)
                describeOldCaptures()
            }
        }
    }

    fun search(query: ToneQuery) {
        val typing = query.text != _browsing.value.query.text
        _browsing.value = Browsing(query, loading = true)
        searching?.cancel()
        searching = viewModelScope.launch {
            // The site doesn't want a question for every letter.
            if (typing) delay(700)
            readPage()
        }
    }

    fun searchMore() {
        val now = _browsing.value
        if (now.loading || !now.more) return
        _browsing.value = now.copy(loading = true, problem = null)
        searching = viewModelScope.launch { readPage() }
    }

    private suspend fun readPage() {
        val service = tones ?: return
        val now = _browsing.value
        val next = try {
            val found = service.search(now.query, now.page + 1)
            now.copy(tones = (now.tones + found.tones).distinctBy { it.id }, page = now.page + 1, more = found.more, loading = false, problem = null)
        } catch (e: IOException) {
            now.copy(loading = false, more = false, problem = e.message)
        }
        _browsing.update { if (it.query == now.query) next else it }
    }

    fun openTone(info: ToneInfo) {
        val service = tones ?: return
        _tone.value = OpenTone(info)
        viewModelScope.launch {
            try {
                val files = service.files(info)
                _tone.update { if (it?.info == info) it.copy(files = files) else it }
            } catch (e: IOException) {
                closeTone()
                report(e)
            }
        }
    }

    fun closeTone() {
        _tone.value = null
    }

    private val _trial = MutableStateFlow<Trial?>(null)
    val trial: StateFlow<Trial?> = _trial.asStateFlow()

    /** The last file that was tried, so that keeping it doesn't take another download. */
    private var tried: Pair<String, ByteArray>? = null

    private suspend fun content(service: ToneService, file: ToneFile): ByteArray =
        tried?.takeIf { it.first == file.url }?.second ?: service.download(file.url)

    /** Plays it without keeping anything on the phone. */
    fun tryOut(info: ToneInfo, file: ToneFile) = actNam("Loading") { pedal ->
        val content = content(tones ?: return@actNam, file)
        tried = file.url to content
        val now = pedal.status.value
        val before = (_trial.value ?: Trial(file, now.mode, now.settings[NamSettings.CABINET] == 1)).copy(file = file)
        if (info.kind == Kind.NAM) {
            val capture = withContext(Dispatchers.Default) { NamCapture.read(content) }
            // Rather not in the place of something the app couldn't put back.
            val slot = before.slots.firstOrNull() ?: listOf(1, 0).let { all ->
                all.firstOrNull { now.slots[it].name == null } ?: all.firstOrNull { stored(key("slot$it")) != null } ?: 1
            }
            _trial.value = before.copy(slots = setOf(slot))
            pedal.load(slot, capture, file.name)
            matchLevels(pedal)
            pedal.setMode(if (slot == 0) NamMode.A else NamMode.B)
        } else {
            val cabinet = withContext(Dispatchers.Default) { Cabinet.read(content) }
            val slots = now.mode?.slots ?: throw IOException("Load a capture first")
            _trial.value = before.copy(cabinets = before.cabinets + slots)
            for (slot in slots) pedal.loadCabinet(slot, cabinet, file.name)
            pedal.setCabinetOn(true)
        }
    }

    /** Puts back what was on the pedal. */
    fun stopTrying() {
        if (_busy.value != null) return
        val before = _trial.value ?: return
        _trial.value = null
        actNam("Loading") { pedal ->
            for (slot in before.slots) stored(key("slot$slot"))?.let { pedal.load(slot, storedCaptures.readCapture(it), it.name) }
            for (slot in before.cabinets) stored(key("cabinet$slot"))?.let { pedal.loadCabinet(slot, storedCaptures.readCabinet(it), it.name) } ?: pedal.removeCabinet(slot)
            if (before.cabinets.isNotEmpty()) pedal.setCabinetOn(before.cabinetOn)
            matchLevels(pedal)
            val empty = before.slots.filter { stored(key("slot$it")) == null }
            before.mode?.takeIf { mode -> mode.slots.none { it in empty } }?.let { pedal.setMode(it) }
            for (slot in empty) pedal.remove(slot)
            if (empty.isNotEmpty()) matchLevels(pedal)
        }
    }

    fun download(info: ToneInfo, files: List<ToneFile>) {
        val service = tones ?: return
        closeTone()
        onPhone("Downloading") {
            val image = pictureOrNull(info.image)
            val avatar = pictureOrNull(info.avatar)
            val failures = mutableListOf<String>()
            for (file in files) {
                try {
                    storedCaptures.add(content(service, file), file.name.removeSuffix(".nam").removeSuffix(".wav"), info.kind, info, image, avatar)
                } catch (e: LayoutException) {
                    failures += "${file.name}: ${e.message}"
                }
            }
            tellAdded(files.size - failures.size, failures)
        }
    }

    suspend fun pictureOrNull(address: String?): ByteArray? = try {
        address?.let { tones?.download(it) }
    } catch (_: IOException) {
        null
    }

    /** Fills in the cards of captures from before the app kept what is on them. */
    private suspend fun describeOldCaptures() {
        if (!_signedIn.value) return
        val service = tones ?: return
        for (id in captures.value.filter { it.tone == null }.mapNotNull { it.captures.first().tone }.distinct()) {
            try {
                val info = service.tone(id)
                storedCaptures.describe(info, pictureOrNull(info.image), pictureOrNull(info.avatar))
            } catch (e: IOException) {
                Log.w("FreeTheOnePedal", "Tone $id: ${e.message}")
            }
        }
    }

    /** Whoever needs to know what is on the phone waits for this. */
    private val loading = viewModelScope.launch {
        storedCaptures.load()
        storedScenes.load()
    }

    init {
        viewModelScope.launch { library.load() }
        viewModelScope.launch {
            loading.join()
            describeOldCaptures()
        }
    }

    init {
        // The phone may end the app at any time, so not only when it lets go of the pedal.
        pedalScope.launch {
            combine(nam.map { it.settings }.distinctUntilChanged(), _busy) { _, busy -> busy }.collectLatest { busy ->
                if (busy != null) return@collectLatest
                delay(500)
                rememberSettings()
            }
        }
    }

    override fun onCleared() {
        pedalScope.launch {
            connecting.withLock { letGo() }
            pedalScope.cancel()
        }
    }

    // Playing and editing

    fun setValue(key: ValueKey, value: Float) {
        val active = status.value.active
        if (active != null && key != ValueKey.MasterVolume) _original.update { if (active.index in it) it else it + (active.index to active) }
        client.value?.setValue(key, value)
    }

    /** Puts the active preset's values back to what they were before the changes made here. */
    fun undoChanges() {
        val active = status.value.active ?: return
        val before = _original.value[active.index] ?: return
        before.parameters.forEachIndexed { index, value ->
            if (index != CABINET_ACTIVE && value != active.parameters[index]) client.value?.setValue(ValueKey.parameter(index), value)
        }
        if (before.tempo != active.tempo) client.value?.setValue(ValueKey.PresetTempo, before.tempo)
        _original.update { it - active.index }
    }

    fun selectSlot(slot: Slot) = act { it.selectSlot(slot) }

    fun play(preset: Int, slot: Slot) = act { it.play(preset, slot) }

    /** The next or previous preset, in the slot being played. */
    fun step(by: Int) {
        val state = status.value.state ?: return
        play((state.activePreset + by).mod(PRESET_COUNT), state.activeSlot)
    }

    fun setBypass(on: Boolean) = act { it.setBypass(on) }

    fun changeState(change: (PedalState) -> PedalState) = act { it.changeState(change) }

    fun setColor(preset: Int, color: LedColor) = changeState { it.withColor(preset, color) }

    // Presets on the pedal

    fun rename(index: Int, name: String) = act("Renaming") { pedal ->
        if (Preset.cleanName(name).isEmpty()) throw IOException("Only plain letters, numbers and signs")
        pedal.renamePreset(index, name) { library.keepReplaced(it, index) }
        _original.update { it - index }
    }

    fun copy(from: Int, to: Int) = act("Copying") { pedal -> write(pedal, pedal.readPreset(from), to) }

    fun saveToLibrary(index: Int) = act("Saving") { pedal ->
        val preset = pedal.readPreset(index)
        library.save(preset)
        say("Saved ${preset.name}")
    }

    fun putOnPedal(preset: LibraryPreset, index: Int) = act("Storing on the pedal") { pedal ->
        write(pedal, library.read(preset), index)
        say("Preset ${index + 1}: ${preset.name}")
    }

    private suspend fun write(pedal: PedalClient, preset: Preset, index: Int) {
        pedal.writePreset(preset, index) { library.keepReplaced(it, index) }
        _original.update { it - index }
    }

    // Library

    fun delete(preset: LibraryPreset) = onPhone { library.delete(preset) }

    /** Takes in `.txp` files from the TONEX editor, and this app's own files. */
    fun import(files: List<Uri>) = onPhone("Importing") {
        val failures = mutableListOf<String>()
        var count = 0
        for (uri in files) {
            try {
                readPresets(uri).forEach {
                    library.save(it)
                    count++
                }
            } catch (e: LayoutException) {
                failures += "${fileName(uri)}: ${e.message}"
            }
        }
        tellAdded(count, failures)
    }

    private suspend fun readPresets(uri: Uri): List<Preset> = withContext(Dispatchers.IO) {
        val content = open(uri).use { it.readUpTo(MAX_FILE) }
        // A zip is one of ours.
        if (content.size > 2 && content[0] == 'P'.code.toByte() && content[1] == 'K'.code.toByte()) {
            PresetFile.read(content.inputStream()).presets.values.toList()
        } else {
            listOf(TxpFile.read(content))
        }
    }

    fun export(index: Int, to: Uri) = act("Exporting") { pedal -> save(PresetFile(mapOf(index to pedal.readPreset(index))), to) }

    fun export(preset: LibraryPreset, to: Uri) = onPhone { save(PresetFile(mapOf((preset.replacedAt ?: 0) to library.read(preset))), to) }

    // The whole pedal

    fun backUp(to: Uri) = act("Backing up the pedal") { pedal ->
        try {
            val presets = (0 until PRESET_COUNT).associateWith { index ->
                _busy.value = Busy("Backing up the pedal", index, PRESET_COUNT)
                pedal.readPreset(index)
            }
            save(PresetFile(presets, pedal.status.value.state), to)
        } catch (e: Exception) {
            // Better no file than one that looks like a backup.
            runCatching { DocumentsContract.deleteDocument(getApplication<Application>().contentResolver, to) }
            throw e
        }
        say("Backed up")
    }

    fun openBackup(file: Uri) = onPhone {
        _restoring.value = withContext(Dispatchers.IO) { open(file).use { PresetFile.read(it) } }
    }

    fun cancelRestore() {
        _restoring.value = null
    }

    fun restore() {
        val backup = _restoring.value ?: return
        _restoring.value = null
        act("Restoring") { pedal ->
            backup.presets.entries.forEachIndexed { done, (index, preset) ->
                _busy.value = Busy("Restoring", done, backup.presets.size)
                write(pedal, preset, index)
            }
            backup.state?.let { saved ->
                pedal.changeState { current ->
                    Slot.entries.fold(current) { state, slot -> state.withPreset(slot, saved.presetIn(slot)) }
                        .withColors(saved.colors)
                        .withActiveSlot(saved.activeSlot)
                        .withInputTrim(saved.inputTrim)
                        .withCabBypass(saved.cabBypass)
                        .withTunerThru(saved.tunerThru)
                        .withDirectMonitor(saved.directMonitor)
                        .withTuningReference(saved.tuningReference)
                        .withTempoFromPreset(saved.tempoFromPreset)
                        .withTempo(saved.tempo)
                }
            }
            say("Restored")
        }
    }

    // Files

    private fun open(uri: Uri): InputStream = getApplication<Application>().contentResolver.openInputStream(uri)
        ?: throw IOException("The file can't be opened")

    private suspend fun save(file: PresetFile, to: Uri) = withContext(Dispatchers.IO) {
        // "wt" also empties a file that was there and longer.
        val output = getApplication<Application>().contentResolver.openOutputStream(to, "wt") ?: throw IOException("The file can't be written")
        output.use(file::write)
    }

    private fun InputStream.readUpTo(limit: Int): ByteArray {
        val content = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val count = read(chunk)
            if (count < 0) return content.toByteArray()
            content.write(chunk, 0, count)
            if (content.size() > limit) throw LayoutException("too big for a preset")
        }
    }

    private fun fileName(uri: Uri): String = runCatching {
        getApplication<Application>().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment ?: "file"

    // Running things

    /** Runs [block] with the connected pedal, telling the user if it fails. */
    private fun act(label: String? = null, block: suspend (PedalClient) -> Unit) {
        val pedal = client.value ?: return
        run(label) { block(pedal) }
    }

    private fun onPhone(label: String? = null, block: suspend () -> Unit) = run(label, block)

    private fun run(label: String?, block: suspend () -> Unit) {
        // The screen is covered meanwhile, but a tap can still slip in.
        if (_busy.value != null) return
        if (label != null) _busy.value = Busy(label)
        pedalScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report(e)
            } finally {
                if (label != null) _busy.value = null
            }
        }
    }

    private fun say(text: String) {
        _message.value = text
    }

    private fun report(e: Exception) {
        Log.w("FreeTheOnePedal", e)
        say(
            when (e) {
                is LayoutException -> "This can't be used: ${e.message}"
                is IOException -> e.message ?: "The file can't be read or written"
                else -> "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
            },
        )
    }

    private companion object {
        const val TONE_KEY = "tone3000-key"
        const val MAX_FILE = 4 * 1024 * 1024
        private val AMP_SETTINGS = (0x10..0x14) + (0x18..0x1C) + (0x65..0x66)
        const val MAX_CAPTURE = 8 * 1024 * 1024
    }
}
