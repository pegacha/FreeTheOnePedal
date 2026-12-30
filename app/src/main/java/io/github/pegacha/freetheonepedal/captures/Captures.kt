package io.github.pegacha.freetheonepedal.captures

import android.util.Log
import io.github.pegacha.freetheonepedal.nam.Cabinet
import io.github.pegacha.freetheonepedal.nam.NamCapture
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

enum class Kind(val label: String, val badge: String, val extension: String) {
    NAM("Captures", "NAM", ".nam"),
    CABINET("Cabinets", "IR", ".wav"),
}

/** What TONE3000 tells of a tone: one or more files that belong together. */
data class ToneInfo(
    val id: Long,
    val title: String,
    val kind: Kind,
    val creator: String,
    val page: String,
    val license: String? = null,
    val gear: String? = null,
    /** In milliseconds, as the phone's clock counts. */
    val published: Long? = null,
    val downloads: Int? = null,
    val files: Int = 1,
    val image: String? = null,
    val avatar: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("title", title).put("kind", kind.name).put("creator", creator).put("page", page)
        .put("license", license).put("gear", gear).put("published", published).put("downloads", downloads)
        .put("files", files).put("image", image).put("avatar", avatar)

    companion object {
        fun fromJson(json: JSONObject) = ToneInfo(
            id = json.getLong("id"),
            title = json.getString("title"),
            kind = Kind.valueOf(json.getString("kind")),
            creator = json.getString("creator"),
            page = json.getString("page"),
            license = json.text("license"),
            gear = json.text("gear"),
            published = if (json.has("published")) json.getLong("published") else null,
            downloads = if (json.has("downloads")) json.getInt("downloads") else null,
            files = json.optInt("files", 1),
            image = json.text("image"),
            avatar = json.text("avatar"),
        )
    }
}

internal fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).ifEmpty { null }

/** A NAM capture or a cabinet kept on the phone. [tone] is the number of the tone it came with. */
data class Capture(val file: File, val name: String, val kind: Kind, val tone: Long? = null)

/** What is shown as one: the files of a tone, or a single file that came alone. */
data class CaptureGroup(val key: String, val title: String, val kind: Kind, val captures: List<Capture>, val tone: ToneInfo?, val image: File?, val avatar: File?)

/** The captures and cabinets kept on the phone: each file as it came, and small notes with names and origins. */
class Captures(private val folder: File) {
    private val changes = Mutex()
    private val _groups = MutableStateFlow<List<CaptureGroup>>(emptyList())

    /** Newest first. */
    val groups: StateFlow<List<CaptureGroup>> = _groups.asStateFlow()

    suspend fun load() = change {}

    /** Throws if the pedal couldn't play it. */
    suspend fun add(content: ByteArray, name: String, kind: Kind, tone: ToneInfo? = null, image: ByteArray? = null, avatar: ByteArray? = null) {
        withContext(Dispatchers.Default) { if (kind == Kind.NAM) NamCapture.read(content) else Cabinet.read(content) }
        change {
            val newest = files().maxOfOrNull { it.nameWithoutExtension.toLongOrNull() ?: 0 } ?: 0
            val file = File(folder, "${maxOf(System.currentTimeMillis(), newest + 1)}${kind.extension}")
            // A name the user gave the tone stays.
            if (tone != null && !toneFile(tone.id).exists()) describeTone(tone, image, avatar)
            write(noteOf(file), JSONObject().put("name", name).put("tone", tone?.id))
            write(file, content)
        }
    }

    /** For captures from before the app kept what TONE3000 tells. */
    suspend fun describe(tone: ToneInfo, image: ByteArray?, avatar: ByteArray?) = change { describeTone(tone, image, avatar) }

    suspend fun readCapture(capture: Capture): NamCapture = withContext(Dispatchers.IO) { NamCapture.read(capture.file.readBytes()) }

    suspend fun readCabinet(capture: Capture): Cabinet = withContext(Dispatchers.IO) { Cabinet.read(capture.file.readBytes()) }

    suspend fun rename(capture: Capture, name: String) = change { renameFile(capture, name) }

    suspend fun rename(group: CaptureGroup, title: String) = change {
        group.tone?.let { write(toneFile(it.id), it.copy(title = title).toJson()) }
        group.captures.singleOrNull()?.let { renameFile(it, title) }
    }

    suspend fun delete(captures: List<Capture>) = change {
        for (capture in captures) {
            capture.file.delete()
            noteOf(capture.file).delete()
        }
        for (id in captures.mapNotNull { it.tone }.distinct()) {
            if (files().none { read(it).tone == id }) listOf(toneFile(id), imageFile(id), avatarFile(id)).forEach(File::delete)
        }
    }

    private fun renameFile(capture: Capture, name: String) = write(noteOf(capture.file), (note(capture.file) ?: JSONObject()).put("name", name))

    private fun describeTone(tone: ToneInfo, image: ByteArray?, avatar: ByteArray?) {
        image?.let { write(imageFile(tone.id), it) }
        avatar?.let { write(avatarFile(tone.id), it) }
        write(toneFile(tone.id), tone.toJson())
    }

    private fun files(): List<File> = folder.listFiles { file -> Kind.entries.any { file.name.endsWith(it.extension) } }.orEmpty().toList()

    private fun noteOf(file: File) = File(folder, "${file.nameWithoutExtension}.json")
    private fun toneFile(id: Long) = File(folder, "$id.tone")
    private fun imageFile(id: Long) = File(folder, "$id.image")
    private fun avatarFile(id: Long) = File(folder, "$id.avatar")

    private fun write(file: File, json: JSONObject) = write(file, json.toString().toByteArray())

    private fun write(file: File, content: ByteArray) {
        folder.mkdirs()
        val partial = File(folder, "partial")
        partial.writeBytes(content)
        if (!partial.renameTo(file)) throw IOException("Couldn't save on the phone")
    }

    private fun note(file: File) = readJson(noteOf(file))

    private fun readJson(file: File): JSONObject? = try {
        JSONObject(file.readText())
    } catch (e: IOException) {
        Log.w("Captures", "${file.name}: ${e.message}")
        null
    } catch (e: JSONException) {
        Log.w("Captures", "${file.name}: ${e.message}")
        null
    }

    private fun read(file: File): Capture {
        val note = note(file)
        val kind = Kind.entries.first { file.name.endsWith(it.extension) }
        // The first versions only kept the address of the tone, which ends in its number.
        val tone = note?.optLong("tone")?.takeIf { it > 0 } ?: note?.text("page")?.let { Regex("(\\d+)/?$").find(it)?.groupValues?.get(1)?.toLongOrNull() }
        return Capture(file, note?.text("name") ?: "No name", kind, tone)
    }

    private fun readTone(id: Long): ToneInfo? = toneFile(id).takeIf(File::exists)?.let(::readJson)?.let {
        try {
            ToneInfo.fromJson(it)
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: JSONException) {
            null
        }
    }

    private fun readAll(): List<CaptureGroup> = files().sortedByDescending { it.name }.map(::read)
        .groupBy { it.tone?.let { id -> "$id ${it.kind}" } ?: it.file.name }
        .map { (key, captures) ->
            val first = captures.first()
            val tone = first.tone?.let(::readTone)
            CaptureGroup(
                key, tone?.title ?: first.name, first.kind, captures.sortedBy { it.file.name }, tone,
                image = first.tone?.let(::imageFile)?.takeIf(File::exists),
                avatar = first.tone?.let(::avatarFile)?.takeIf(File::exists),
            )
        }

    private suspend fun change(block: () -> Unit) = withContext(Dispatchers.IO) {
        changes.withLock {
            block()
            _groups.value = readAll()
        }
    }
}
