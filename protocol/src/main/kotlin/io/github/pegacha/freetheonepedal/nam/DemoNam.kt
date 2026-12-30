package io.github.pegacha.freetheonepedal.nam

import io.github.pegacha.freetheonepedal.protocol.PedalLink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Timer
import kotlin.concurrent.fixedRateTimer
import kotlin.math.pow

/**
 * A pretend pedal with the NAM firmware, for the demo and the tests. It answers as a real one was seen to. With [playing],
 * its meters keep going; with [shared], both captures have the same effects, as in older firmware.
 */
class DemoNam(private val playing: Boolean = false, private val installed: Boolean = false, private val flash: DemoFlash = DemoFlash(), shared: Boolean = false) : PedalLink {
    private var onLost: () -> Unit = {}
    private var gain = 0x22

    /** How hard it is played. */
    var guitar = 0x0A0000
    private var changes = 0
    private var player: Timer? = null
    private var onBytes: (ByteArray) -> Unit = {}
    private val received = java.io.ByteArrayOutputStream()
    private val names = arrayOfNulls<String>(2)
    private val valid = BooleanArray(2)
    private val cabinets = arrayOfNulls<String>(2)
    private var stagedCabinet: String? = null
    private var stagedWeights: Int? = null
    private var stagedName = ""
    private val loudness = arrayOf(0 to 0, 0 to 0)
    private var stagedLoudness = 0 to 0
    private var frame: Frame? = null
    private var controls = installed
    private var rate = 44100
    private var deferred = false
    private val settings = sortedMapOf(
        0x10 to 0, 0x11 to 0, 0x12 to 0, 0x13 to 0, 0x14 to 0, 0x1C to 0, 0x18 to 0, 0x19 to 0, 0x1A to 0, 0x1B to 0,
        0x20 to 0, 0x21 to -60, 0x22 to -40, 0x28 to 0, 0x29 to -24, 0x2A to 4, 0x2B to 0,
        0x30 to 0, 0x31 to -12, 0x32 to 18, 0x33 to 6, 0x34 to 10, 0x36 to 30, 0x37 to 10, 0x38 to 10,
        0x40 to 0, 0x41 to 1, 0x42 to 0, 0x43 to 80, 0x44 to 0, 0x45 to 80, 0x58 to 0, 0x59 to 100, 0x5A to 0, 0x5B to 0, 0x03 to 0, 0x60 to 0, 0x61 to 440, 0x62 to 0, 0x63 to 0, 0x64 to 0, 0x65 to 3, 0x66 to 0, 0x68 to 0, 0x69 to 50, 0x6A to 0, 0x6B to 100,
        0x70 to 0, 0x71 to 60, 0x72 to 60, 0x78 to 0, 0x79 to 5, 0x7A to 80, 0x7B to 40,
        0x80 to 0, 0x81 to 8, 0x82 to 60, 0x83 to 60, 0x88 to 0, 0x89 to 350, 0x8A to 35, 0x8B to 35, 0x8C to 50,
    ).apply {
        (0x48..0x51).forEach { put(it, 0) }
        if (!shared) putAll(NamSettings.forBoth(this))
    }

    /** How many commands it misses first, for the tests. */
    var deafTo = 0

    /** Everything it was told in text, for the tests. */
    val commands = mutableListOf<String>()

    private class Frame(val kind: Char, val slot: Int, val size: Int, val crc: Int)

    override suspend fun open(onBytes: (ByteArray) -> Unit, onLost: () -> Unit) {
        this.onBytes = onBytes
        this.onLost = onLost
        if (playing) player = fixedRateTimer(daemon = true, period = 50) { meter() }
    }

    override suspend fun close() {
        player?.cancel()
        onBytes = {}
    }

    override suspend fun write(bytes: ByteArray) {
        received.write(bytes)
        while (true) {
            val data = received.toByteArray()
            val used = if (flash.expectsData) takeSector(data) else frame?.let { takePayload(it, data) } ?: if (frame == null) takeCommand(data) else 0
            if (used == 0) return
            received.reset()
            received.write(data, used, data.size - used)
        }
    }

    private fun takeSector(data: ByteArray): Int {
        if (data.size < 4 + PedalFlash.SECTOR) return 0
        flashSays(flash.take(data.copyOf(4 + PedalFlash.SECTOR)))
        return 4 + PedalFlash.SECTOR
    }

    private fun flashSays(answer: ByteArray?) {
        if (answer != null) return onBytes(answer)
        val lost = onLost
        onBytes = {}
        onLost = {}
        lost()
    }

    private fun takePayload(waiting: Frame, data: ByteArray): Int? {
        if (data.size < waiting.size) return null
        val payload = data.copyOf(waiting.size)
        frame = null
        val crc = NamCapture.checksum(payload)
        if (waiting.slot !in 0..1) {
            stagedCabinet = payload.copyOfRange(8, 40).toString(Charsets.US_ASCII).trimEnd('\u0000')
            say("IRUPLOAD slot=${'0' + waiting.slot} ${if (crc == waiting.crc) "ok" else "crc"} crc=%08x".format(crc))
        } else if (crc != waiting.crc) {
            say("UPLOAD slot=${waiting.slot} kind=${waiting.kind} crc crc=%08x".format(crc))
        } else {
            if (waiting.kind == 'U') stagedWeights = waiting.slot
            else {
                stagedName = payload.copyOfRange(4, 36).toString(Charsets.US_ASCII).trimEnd('\u0000')
                stagedLoudness = payload[1].toInt() to (java.nio.ByteBuffer.wrap(payload).order(java.nio.ByteOrder.LITTLE_ENDIAN).getFloat(68) * 1000).toInt()
            }
            say("UPLOAD slot=${waiting.slot} kind=${waiting.kind} ok crc=%08x".format(crc))
        }
        return waiting.size
    }

    private fun takeCommand(data: ByteArray): Int {
        if (data.isEmpty()) return 0
        if (data[0] != '!'.code.toByte()) return 1
        if (data.size < 2) return 0
        val kind = data[1].toInt().toChar()
        if (kind == 'U' || kind == 'u') {
            if (data.size < 11) return 0
            val numbers = ByteBuffer.wrap(data, 3, 8).order(ByteOrder.LITTLE_ENDIAN)
            frame = Frame(kind, data[2] - '0'.code, numbers.getInt(), numbers.getInt()).also {
                say((if (it.slot in 0..1) "UPLOAD slot=${it.slot} kind=$kind" else "IRUPLOAD slot=${data[2].toInt().toChar()}") + " ready crc=%08x".format(it.crc))
            }
            return 11
        }
        val length = when (kind) {
            's', 'l', 'z' -> 5
            '#' -> 8
            'W', 'J' -> 6
            'O', 'r', 'm' -> 3
            '~' -> 4
            else -> 2
        }
        if (data.size < length) return 0
        val command = String(data, 0, length, Charsets.US_ASCII)
        commands += command
        if (deafTo > 0) deafTo-- else obey(command)
        return length
    }

    private fun obey(command: String) {
        when {
            command == "!O1" || command == "!O0" -> {
                val sound = if (command == "!O1") "ON" else "muted"
                say("[a 4x32 sync=1slot FSE=0 bcp=1 txfse=0] frames=109192 err rx=0 tx=0 out=$sound route=1 gain=-18dB")
            }
            command == "!~48" -> { rate = 48000; dsp() }
            command.startsWith("!J") -> flashSays(flash.obey(command.drop(2)))
            command == "!m1" -> { deferred = true; dsp() }
            command.startsWith("!W04") -> gain = command.substring(4, 6).toInt(16)
            command == "!Q" -> {
                say("CODEC 37 fd 1c 00 %02x 22 30 30 30 30 30 00 00 00 18 18 18 18 04 05 3a".format(gain))
                say("AUDIO fw=clean-start-1 ready=1 i2cerr=0 uptime_ms=5785 cpu_hz=600000000")
            }
            command == "!sCT1" -> controls = true
            command == "!sCTS" -> say("CTL on=${if (controls) 1 else 0} layer=0 vol=-120dB/10 ampA=0/0/0/0")
            command == "!sBTS" -> say("SEL st=00000000 ik=00000000 pedal=${if (installed) 1 else 0} bank=-1 rearms=0")
            command == "!sPRM" -> report()
            command == "!sULS" -> {
                for (slot in 0..1) say("""A2SLOT {"slot":$slot,"valid":${valid[slot]},"active":false,"flags":${loudness[slot].first},"name":"${names[slot].orEmpty()}","loudness_milli":${loudness[slot].second}}""")
                for (slot in 0..1) say("""IRSLOT {"slot":"${"ab"[slot]}","valid":${cabinets[slot] != null},"active":false,"name":"${cabinets[slot].orEmpty()}"}""")
            }
            command == "!sVST" -> say("KS opts=7f blocks=1000 proc_avg=150000 proc_max=172000 isr_avg=2500 isr_max=3500 late=0 guard=0")
            command == "!sMT1" -> meter()
            command.startsWith("!#") -> {
                settings[command.substring(2, 4).toInt(16)] = command.substring(4, 8).toInt(16).toShort().toInt()
                report()
                if (settings[0x60] != 0) say("TUN hz=8190")
            }
            command.startsWith("!sUa") || command.startsWith("!sUb") -> {
                cabinets["ab".indexOf(command[3])] = stagedCabinet.takeIf { command.endsWith("A") }
                say("IRSLOT slot=${command[3]} action=${command[4]} ok")
            }
            command.startsWith("!sU") && command.endsWith("X") -> {
                valid[command[3] - '0'] = false
                names[command[3] - '0'] = null
                say("SLOT slot=${command[3]} action=X ok")
            }
            command.startsWith("!sU") && command.endsWith("A") -> {
                val slot = command[3] - '0'
                val staged = stagedWeights == slot
                if (staged) {
                    valid[slot] = true
                    names[slot] = stagedName
                    loudness[slot] = stagedLoudness
                }
                stagedWeights = null
                say("SLOT slot=$slot action=A ${if (staged) "ok" else "not_staged"}")
            }
        }
    }

    /** A setting changed on the pedal itself. */
    fun turn(id: Int, value: Int) {
        settings[id] = value
        changes++
        meter()
    }

    fun meter() {
        val output = (0x080000 * 10.0.pow((settings[0x03] ?: 0) / 200.0)).toInt().coerceAtMost(0x7FFFFF)
        val input = (guitar * 10.0.pow(((gain shr 4) - 2) * 3 / 20.0)).toInt().coerceAtMost(0x7FFFFF)
        say("MTR in=%06x l=%06x r=%06x clips=0 gr=0 gate=-1 chg=$changes".format(input, output, output))
    }

    private fun dsp() = say("DSP rate=$rate mode=${if (deferred) "deferred" else "dry"} src=adc proc=bypass+0dB block=32")

    private fun report() = say("PRM " + settings.entries.joinToString(" ") { (id, value) -> "%02x=%d".format(id, value) })

    private fun say(line: String) = onBytes("$line\r\n".toByteArray())
}
