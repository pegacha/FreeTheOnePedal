package io.github.pegacha.freetheonepedal.captures

import android.net.Uri
import android.util.Base64
import io.github.pegacha.freetheonepedal.BuildConfig
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/** One of the files of a tone on TONE3000. */
data class ToneFile(val name: String, val size: String, val url: String)

/** What must be remembered while the user is in the browser. */
data class SignIn(val state: String, val verifier: String)

data class TonePage(val tones: List<ToneInfo>, val more: Boolean)

enum class ToneOrder(val label: String, val wire: String?) {
    TRENDING("Trending", "trending"),
    POPULAR("Most downloaded", "downloads-all-time"),
    NEWEST("Newest", "newest"),
    FAVORITES("My favorites", null),
}

enum class Gear(val label: String, val wire: String) {
    AMP("Amp", "amp"),
    AMP_CAB("Amp + Cab", "amp-cab"),
    PEDAL("Pedal", "pedal"),
    OUTBOARD("Outboard", "outboard"),
    CAB("Cabinet", "cab"),
    SPACE("Space", "space"),
    EXPERIMENTAL("Experimental", "experimental"),
}

data class ToneQuery(val text: String = "", val kind: Kind = Kind.NAM, val gear: Gear? = null, val order: ToneOrder = ToneOrder.TRENDING)

/** The leave to read tones that TONE3000 gave, kept between uses. */
data class Tokens(val access: String, val refresh: String?, val expires: Long)

/** TONE3000 no longer lets the app in. */
class SignedOutException : IOException("Sign in to TONE3000 again")

interface ToneService {
    fun signInPage(signIn: SignIn): Uri

    /** With the address the browser came back with. Null if the user changed their mind. */
    suspend fun finishSignIn(answer: Uri, signIn: SignIn): Tokens?
    fun signOut()
    suspend fun search(query: ToneQuery, page: Int): TonePage
    suspend fun tone(id: Long): ToneInfo
    suspend fun files(tone: ToneInfo): List<ToneFile>
    suspend fun download(address: String): ByteArray
}

/**
 * tone3000.com by its public API. The user signs in on TONE3000's own page, in the browser; the app
 * gets leave to read the tones, and never sees the password.
 */
class Tone3000(private val key: String, private var tokens: Tokens?, private val onTokens: (Tokens?) -> Unit) : ToneService {
    private val refreshing = Mutex()

    override fun signInPage(signIn: SignIn): Uri = Uri.parse("$API/oauth/authorize").buildUpon()
        .appendQueryParameter("client_id", key)
        .appendQueryParameter("redirect_uri", REDIRECT)
        .appendQueryParameter("response_type", "code")
        .appendQueryParameter("code_challenge", encode(MessageDigest.getInstance("SHA-256").digest(signIn.verifier.toByteArray())))
        .appendQueryParameter("code_challenge_method", "S256")
        .appendQueryParameter("state", signIn.state)
        .build()

    override suspend fun finishSignIn(answer: Uri, signIn: SignIn): Tokens? = withContext(Dispatchers.IO) {
        if (answer.getQueryParameter("state") != signIn.state) throw IOException("That answer from TONE3000 isn't to this request. Try again.")
        answer.getQueryParameter("error")?.let {
            if (it == "access_denied") return@withContext null
            throw IOException("TONE3000 refused: $it")
        }
        val code = answer.getQueryParameter("code") ?: return@withContext null
        askTokens("grant_type" to "authorization_code", "code" to code, "code_verifier" to signIn.verifier, "redirect_uri" to REDIRECT)
    }

    override suspend fun search(query: ToneQuery, page: Int): TonePage {
        val order = query.order.wire
        val address = Uri.parse(if (order == null) "$API/tones/favorited" else "$API/tones/search").buildUpon()
            .appendQueryParameter("page", "$page")
            .appendQueryParameter("page_size", "$PAGE_SIZE")
        if (query.text.isNotBlank()) address.appendQueryParameter("query", query.text.trim())
        query.gear?.let { address.appendQueryParameter(if (order == null) "gear" else "gears", it.wire) }
        if (order != null) {
            address.appendQueryParameter("sort", order).appendQueryParameter("format", if (query.kind == Kind.NAM) "nam" else "ir")
            if (query.kind == Kind.NAM) address.appendQueryParameter("architecture", "2")
        }
        return readPage(json(ask(address.build().toString())), query.kind)
    }

    override suspend fun tone(id: Long): ToneInfo = readTone(json(ask("$API/tones/$id"))) ?: throw notUnderstood()

    override suspend fun files(tone: ToneInfo): List<ToneFile> {
        val only = if (tone.kind == Kind.NAM) "&architecture=2" else ""
        return readFiles(json(ask("$API/models?tone_id=${tone.id}$only&page_size=100")))
    }

    override suspend fun download(address: String): ByteArray = ask(address)

    // Leave to read

    private suspend fun ask(address: String): ByteArray = withContext(Dispatchers.IO) {
        val url = URL(address)
        if (!isTone3000(url.host)) return@withContext fetch(url, null)
        val now = tokens ?: throw SignedOutException()
        try {
            fetch(url, if (System.currentTimeMillis() > now.expires) refresh(now).access else now.access)
        } catch (_: NotAllowedException) {
            fetch(url, refresh(now).access)
        }
    }

    /** Several requests can find out at once that [old] is no longer good. */
    private suspend fun refresh(old: Tokens): Tokens = refreshing.withLock {
        val now = tokens ?: throw SignedOutException()
        if (now.access != old.access) return@withLock now
        val refresh = now.refresh ?: throw signedOut()
        try {
            askTokens("grant_type" to "refresh_token", "refresh_token" to refresh)
        } catch (_: NotAllowedException) {
            throw signedOut()
        }
    }

    override fun signOut() {
        tokens = null
        onTokens(null)
    }

    private fun signedOut(): SignedOutException {
        signOut()
        return SignedOutException()
    }

    private fun askTokens(vararg form: Pair<String, String>): Tokens {
        val body = (form.toList() + ("client_id" to key)).joinToString("&") { (name, value) -> "$name=${URLEncoder.encode(value, "UTF-8")}" }
        val answer = json(fetch(URL("$API/oauth/token"), null, body))
        val access = answer.text("access_token") ?: throw notUnderstood()
        // A little early, for clocks that differ.
        val expires = System.currentTimeMillis() + (answer.optLong("expires_in", 3600) - 60) * 1000
        return Tokens(access, answer.text("refresh_token") ?: tokens?.refresh, expires).also {
            tokens = it
            onTokens(it)
        }
    }

    private class NotAllowedException(status: Int) : IOException("TONE3000 didn't allow that ($status)")

    private fun fetch(first: URL, access: String?, form: String? = null): ByteArray {
        var url = first
        repeat(MAX_REDIRECTS) {
            if (url.protocol != "https") throw IOException("TONE3000 gave an address that isn't safe")
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = TIMEOUT
                connection.readTimeout = TIMEOUT
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", "FreeTheOnePedal/${BuildConfig.VERSION_NAME}")
                // The files may be kept elsewhere, where the token is nobody's business.
                if (access != null && isTone3000(url.host)) connection.setRequestProperty("Authorization", "Bearer $access")
                if (form != null) {
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    connection.outputStream.use { it.write(form.toByteArray()) }
                }
                val status = connection.responseCode
                if (status in 300..399 && form == null) {
                    url = URL(url, connection.getHeaderField("Location") ?: throw IOException("TONE3000 answered with an error ($status)"))
                    return@repeat
                }
                if (status == 429) throw IOException("TONE3000 asks for a pause. Try again in a minute.")
                if (status == 401 || status == 403 || status == 400 && form != null) throw NotAllowedException(status)
                if (status != 200) throw IOException("TONE3000 answered with an error ($status)")
                return connection.inputStream.use { input ->
                    val content = ByteArrayOutputStream()
                    val chunk = ByteArray(16 * 1024)
                    while (true) {
                        val count = input.read(chunk)
                        if (count < 0) break
                        content.write(chunk, 0, count)
                        if (content.size() > MAX_SIZE) throw IOException("That file is too big")
                    }
                    content.toByteArray()
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("TONE3000 answered in circles")
    }

    companion object {
        const val REDIRECT = "freetheonepedal://tone3000/callback"
        const val SITE = "https://www.tone3000.com"
        /** Where a user logs in and makes a key. */
        const val SETTINGS = "$SITE/settings"
        const val KEY_START = "t3k_pub_"
        const val SECRET_START = "t3k_cs_"
        private const val API = "$SITE/api/v1"
        private const val PAGE_SIZE = 25
        private const val TIMEOUT = 20_000
        private const val MAX_REDIRECTS = 5
        private const val MAX_SIZE = 8 * 1024 * 1024

        fun isKey(text: String) = Regex("$KEY_START[A-Za-z0-9_-]+").matches(text)

        fun newSignIn(): SignIn {
            val random = SecureRandom()
            fun word() = encode(ByteArray(32).also(random::nextBytes))
            return SignIn(state = word(), verifier = word())
        }

        internal fun isTone3000(host: String) = host == "tone3000.com" || host.endsWith(".tone3000.com")

        private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

        private fun notUnderstood() = IOException("TONE3000 gave an answer the app doesn't understand")

        private fun json(content: ByteArray) = try {
            JSONObject(content.decodeToString())
        } catch (_: JSONException) {
            throw notUnderstood()
        }

        internal fun readPage(answer: JSONObject, kind: Kind): TonePage {
            val list = answer.optJSONArray("data") ?: throw notUnderstood()
            val tones = (0 until list.length()).mapNotNull { list.optJSONObject(it)?.let(::readTone) }
            return TonePage(tones.filter { it.kind == kind }, more = answer.optInt("page") < answer.optInt("total_pages"))
        }

        /** Null for formats the pedal has no use for. */
        internal fun readTone(tone: JSONObject): ToneInfo? {
            val id = tone.optLong("id").takeIf { it > 0 } ?: return null
            val kind = when (tone.text("format")) {
                "nam" -> Kind.NAM
                "ir" -> Kind.CABINET
                else -> return null
            }
            val user = tone.optJSONObject("user")
            val published = try {
                (tone.text("published_at") ?: tone.text("created_at"))?.let { OffsetDateTime.parse(it).toInstant().toEpochMilli() }
            } catch (_: DateTimeParseException) {
                null
            }
            return ToneInfo(
                id = id,
                title = tone.text("title") ?: "Tone $id",
                kind = kind,
                creator = user?.text("display_name") ?: user?.text("username") ?: "unknown",
                page = tone.text("url") ?: "$SITE/tones/$id",
                license = tone.text("license"),
                gear = tone.text("gear")?.let { wire -> Gear.entries.firstOrNull { it.wire == wire }?.label ?: wire },
                published = published,
                downloads = if (tone.has("downloads_count")) tone.optInt("downloads_count") else null,
                files = tone.optInt(if (kind == Kind.NAM) "a2_models_count" else "irs_count", tone.optInt("models_count", 1)),
                image = tone.optJSONArray("images")?.takeIf { it.length() > 0 }?.optString(0)?.ifEmpty { null },
                avatar = user?.text("avatar_url"),
            )
        }

        /** Only the Lite files, if any are named so: the pedal has no power for the others. */
        internal fun readFiles(models: JSONObject): List<ToneFile> {
            val list = models.optJSONArray("data") ?: throw notUnderstood()
            val files = (0 until list.length()).mapNotNull(list::optJSONObject)
                .mapNotNull { model -> model.text("model_url")?.let { ToneFile(model.text("name") ?: "No name", model.text("size").orEmpty(), it) } }
            return files.filter { it.size.equals("lite", ignoreCase = true) }.ifEmpty { files }
        }
    }
}
