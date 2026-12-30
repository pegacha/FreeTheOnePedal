package io.github.pegacha.freetheonepedal.protocol

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * One preset or a whole pedal, as a zip: `preset-01` to `preset-20` as the pedal sends them and,
 * in a backup, `state`.
 */
class PresetFile(val presets: Map<Int, Preset>, val state: PedalState? = null) {

    fun write(output: OutputStream) {
        ZipOutputStream(output).use { zip ->
            fun entry(name: String, content: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }
            state?.let { entry(STATE, it.body) }
            presets.toSortedMap().forEach { (index, preset) -> entry("$PRESET%02d".format(index + 1), preset.body) }
        }
    }

    companion object {
        private const val STATE = "state"
        private const val PRESET = "preset-"

        /** Far more than a real preset, and small enough for memory. */
        private const val MAX_ENTRY = 1024 * 1024

        /** Throws [LayoutException] unless everything in the file is sound. */
        fun read(input: InputStream): PresetFile {
            val presets = sortedMapOf<Int, Preset>()
            var state: PedalState? = null
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val index = entry.name.takeIf { it.startsWith(PRESET) }?.removePrefix(PRESET)?.toIntOrNull()?.minus(1)
                    when {
                        entry.name == STATE -> state = PedalState.parse(zip.readEntry())
                        index != null && index in 0 until PRESET_COUNT -> presets[index] = Preset.parse(zip.readEntry())
                    }
                }
            }
            if (presets.isEmpty()) throw LayoutException("there are no presets in this file")
            return PresetFile(presets, state)
        }

        private fun ZipInputStream.readEntry(): ByteArray {
            // Not readNBytes, which Android only has since 13.
            val content = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            while (true) {
                val count = read(chunk)
                if (count < 0) return content.toByteArray()
                content.write(chunk, 0, count)
                if (content.size() > MAX_ENTRY) throw LayoutException("too big for a preset")
            }
        }
    }
}
