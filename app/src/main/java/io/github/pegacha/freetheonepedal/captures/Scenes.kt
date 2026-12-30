package io.github.pegacha.freetheonepedal.captures

import android.util.Log
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A capture or cabinet as a scene remembers it: its file, and its name for when that is gone. */
data class SceneFile(val file: String, val name: String)

/** How the NAM pages were set. Null in [captures] and [cabinets] is an empty place. */
data class Scene(
    val name: String,
    val captures: List<SceneFile?>,
    val cabinets: List<SceneFile?>,
    /** The firmware's own settings, by number. */
    val settings: Map<Int, Int>,
    val inputGain: Int,
    val loudest: Boolean,
    val matched: Boolean,
    /** The levels that turning off the matching goes back to. */
    val unmatchedLevels: List<Float>,
) {
    fun toJson(): JSONObject {
        fun files(list: List<SceneFile?>) = JSONArray(list.map { if (it == null) JSONObject.NULL else JSONObject().put("file", it.file).put("name", it.name) })
        return JSONObject().put("name", name).put("captures", files(captures)).put("cabinets", files(cabinets))
            .put("settings", JSONObject(settings.mapKeys { "${it.key}" }))
            .put("inputGain", inputGain).put("loudest", loudest).put("matched", matched)
            .put("unmatchedLevels", JSONArray(unmatchedLevels.map { it.toDouble() }))
    }

    companion object {
        fun fromJson(json: JSONObject): Scene {
            fun files(key: String) = json.getJSONArray(key).let { list ->
                List(2) { index -> list.optJSONObject(index)?.let { SceneFile(it.getString("file"), it.getString("name")) } }
            }
            val settings = json.getJSONObject("settings")
            return Scene(
                json.getString("name"), files("captures"), files("cabinets"),
                settings.keys().asSequence().associate { it.toInt() to settings.getInt(it) },
                json.getInt("inputGain"), json.getBoolean("loudest"), json.getBoolean("matched"),
                json.getJSONArray("unmatchedLevels").let { list -> List(2) { list.getDouble(it).toFloat() } },
            )
        }
    }
}

/** The scenes kept on the phone, all in one file, by name. */
class Scenes(private val file: File) {
    private val changes = Mutex()
    private val _all = MutableStateFlow<List<Scene>>(emptyList())
    val all: StateFlow<List<Scene>> = _all.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        changes.withLock {
            if (!file.exists()) return@withLock
            try {
                val list = JSONArray(file.readText())
                _all.value = List(list.length()) { Scene.fromJson(list.getJSONObject(it)) }
            } catch (e: JSONException) {
                // Kept aside rather than written over by the next scene.
                Log.w("Scenes", e)
                file.renameTo(File(file.path + ".damaged"))
            }
        }
    }

    /** Takes the place of one with the same name. */
    suspend fun save(scene: Scene) = change { list ->
        if (list.any { it.name == scene.name }) list.map { if (it.name == scene.name) scene else it } else list + scene
    }

    suspend fun rename(scene: Scene, name: String) {
        if (name == scene.name) return
        if (_all.value.any { it.name == name }) throw IOException("There is already a scene called $name")
        change { list -> list.map { if (it.name == scene.name) it.copy(name = name) else it } }
    }

    suspend fun delete(scene: Scene) = change { list -> list.filter { it.name != scene.name } }

    private suspend fun change(how: (List<Scene>) -> List<Scene>) = withContext(Dispatchers.IO) {
        changes.withLock {
            val new = how(_all.value)
            file.parentFile?.mkdirs()
            val partial = File(file.path + ".partial")
            partial.writeText(JSONArray(new.map { it.toJson() }).toString())
            if (!partial.renameTo(file)) throw IOException("Couldn't save on the phone")
            _all.value = new
        }
    }
}
