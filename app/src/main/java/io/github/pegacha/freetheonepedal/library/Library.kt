package io.github.pegacha.freetheonepedal.library

import android.util.Log
import io.github.pegacha.freetheonepedal.protocol.LayoutException
import io.github.pegacha.freetheonepedal.protocol.Preset
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A preset kept on the phone. [replacedAt] is the place it had on the pedal if it's an automatic copy. */
data class LibraryPreset(
    val file: File,
    val name: String,
    val toneModel: String,
    val savedAt: Long,
    val replacedAt: Int?,
)

/**
 * The presets kept on the phone, a file each: those saved or imported by the user, and a copy
 * of every preset the app has replaced on the pedal, so that nothing is lost by a wrong tap.
 */
class Library(private val folder: File) {
    private val changes = Mutex()
    private val _presets = MutableStateFlow<List<LibraryPreset>>(emptyList())

    /** Newest first. */
    val presets: StateFlow<List<LibraryPreset>> = _presets.asStateFlow()

    suspend fun load() = change {
        _presets.value = folder.listFiles { file -> file.name.endsWith(EXTENSION) }.orEmpty()
            .mapNotNull { file ->
                try {
                    describe(file, Preset.parse(file.readBytes()))
                } catch (e: LayoutException) {
                    Log.w("Library", "${file.name}: ${e.message}")
                    null
                }
            }
            .sortedByDescending { it.savedAt }
    }

    suspend fun save(preset: Preset) = add(preset, replacedAt = null)

    /** Throws if the copy can't be written; the pedal's preset mustn't be replaced then. */
    suspend fun keepReplaced(preset: Preset, index: Int) = add(preset, replacedAt = index)

    suspend fun read(preset: LibraryPreset): Preset = withContext(Dispatchers.IO) { Preset.parse(preset.file.readBytes()) }

    suspend fun delete(preset: LibraryPreset) = change {
        preset.file.delete()
        _presets.value -= preset
    }

    private suspend fun add(preset: Preset, replacedAt: Int?) = change {
        folder.mkdirs()
        // Two saved within a millisecond mustn't share a name.
        val time = maxOf(System.currentTimeMillis(), (_presets.value.firstOrNull()?.savedAt ?: 0) + 1)
        val file = File(folder, "$time${replacedAt?.let { "-$it" }.orEmpty()}$EXTENSION")
        val partial = File(folder, "partial")
        partial.outputStream().use {
            it.write(preset.body)
            it.fd.sync()
        }
        if (!partial.renameTo(file)) throw IOException("The preset couldn't be saved on the phone")
        val added = listOf(describe(file, preset)) + _presets.value
        val old = added.filter { it.replacedAt != null }.drop(MAX_REPLACED).toSet()
        old.forEach { it.file.delete() }
        _presets.value = added - old
    }

    private fun describe(file: File, preset: Preset): LibraryPreset {
        val parts = file.name.removeSuffix(EXTENSION).split('-')
        return LibraryPreset(file, preset.name, preset.toneModelName, parts[0].toLongOrNull() ?: file.lastModified(), parts.getOrNull(1)?.toIntOrNull())
    }

    private suspend fun change(block: () -> Unit) = withContext(Dispatchers.IO) { changes.withLock { block() } }

    private companion object {
        const val EXTENSION = ".preset"

        /** About 12 MB of automatic copies: twenty restores of a whole pedal. */
        const val MAX_REPLACED = 400
    }
}
