package app.cs2lineups.web

import kotlinx.browser.localStorage
import kotlinx.browser.window
import kotlinx.coroutines.await
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.w3c.fetch.RequestInit
import kotlin.js.Date
import kotlin.js.json

/** An error the server answered with; [message] is its own text (e.g. "No group with that code"). */
class ServerError(message: String) : Exception(message)

/**
 * Minimal Supabase client over fetch: anonymous sign-in, RPC and selects. No SDK, so the
 * site stays small. Session in localStorage, refreshed before it expires.
 */
internal object Supa {
    val enabled = WebConfig.SUPABASE_URL.isNotBlank() && WebConfig.SUPABASE_KEY.isNotBlank()
    private val base = WebConfig.SUPABASE_URL.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true }
    private const val KEY = "team_session"

    @Serializable
    private data class Session(
        @SerialName("access_token") val accessToken: String,
        @SerialName("refresh_token") val refreshToken: String,
        @SerialName("expires_at") val expiresAt: Double = 0.0,
        @SerialName("expires_in") val expiresIn: Double = 3600.0,
        val user: User? = null,
    )

    @Serializable
    private data class User(val id: String, val email: String? = null)

    private var session: Session? =
        localStorage.getItem(KEY)?.let { runCatching { json.decodeFromString(Session.serializer(), it) }.getOrNull() }

    val userId: String? get() = session?.user?.id
    /** The signed-in email; null for guests and anonymous (team-only) players. */
    val email: String? get() = session?.user?.email?.takeIf { it.isNotBlank() }

    private fun save(s: Session) {
        // Some responses give expires_in only; store an absolute time either way.
        val fixed = if (s.expiresAt > 0) s else s.copy(expiresAt = Date.now() / 1000 + s.expiresIn)
        session = fixed
        localStorage.setItem(KEY, json.encodeToString(Session.serializer(), fixed))
    }

    private fun clearSession() { session = null; localStorage.removeItem(KEY) }

    /** The saved player, refreshed if needed, or a new anonymous one. */
    suspend fun ensureSignedIn(): String {
        val s = session
        if (s != null && s.user != null) {
            if (s.expiresAt - Date.now() / 1000 > 60) return s.user.id
            val r = refresh(s)
            if (r.isSuccess) return session!!.user!!.id
            // Never swap an email account for an anonymous one behind the player's back.
            if (!s.user.email.isNullOrBlank()) {
                if (r.exceptionOrNull() is ServerError) clearSession()
                throw r.exceptionOrNull()!!
            }
        }
        save(json.decodeFromString(Session.serializer(), call("POST", "/auth/v1/signup", "{}", auth = false)))
        return session!!.user!!.id
    }

    private suspend fun refresh(s: Session) = runCatching {
        val t = call("POST", "/auth/v1/token?grant_type=refresh_token", """{"refresh_token":${q(s.refreshToken)}}""", auth = false)
        save(json.decodeFromString(Session.serializer(), t))
    }

    /** Emails a 6-digit code; creates the account if it's new. */
    suspend fun sendCode(address: String) {
        call("POST", "/auth/v1/otp", """{"email":${q(address)},"create_user":true}""", auth = false)
    }

    /** Checks the code and replaces any anonymous session with the email account. */
    suspend fun verify(address: String, code: String) {
        val t = call("POST", "/auth/v1/verify", """{"type":"email","email":${q(address)},"token":${q(code)}}""", auth = false)
        save(json.decodeFromString(Session.serializer(), t))
    }

    suspend fun signOut() {
        runCatching { call("POST", "/auth/v1/logout", "{}") }
        clearSession()
    }

    /** Raw request for storage (screenshots). [body] may be a Blob. */
    suspend fun storage(method: String, path: String, body: dynamic = undefined, headers: Map<String, String> = emptyMap()): org.w3c.fetch.Response {
        ensureFresh()
        val h = json("apikey" to WebConfig.SUPABASE_KEY)
        session?.let { h["Authorization"] = "Bearer ${it.accessToken}" }
        for ((k, v) in headers) h[k] = v
        val r = window.fetch("$base/storage/v1/$path", RequestInit(method = method, headers = h, body = body)).await()
        if (!r.ok) throw ServerError(errorText(r.text().await()) ?: "HTTP ${r.status}")
        return r
    }

    suspend fun upsert(table: String, conflict: String, body: String): String =
        call("POST", "/rest/v1/$table?on_conflict=$conflict", body, extra = mapOf("Prefer" to "resolution=merge-duplicates,return=representation"))

    suspend fun rpc(name: String, body: JsonObject = JsonObject(emptyMap())): String =
        call("POST", "/rest/v1/rpc/$name", body.toString())

    suspend fun select(pathAndQuery: String): String = call("GET", "/rest/v1/$pathAndQuery", null)

    private suspend fun call(method: String, path: String, body: String?, auth: Boolean = true, extra: Map<String, String> = emptyMap()): String {
        if (auth) ensureFresh()
        val headers = json("apikey" to WebConfig.SUPABASE_KEY, "Content-Type" to "application/json")
        if (auth) session?.let { headers["Authorization"] = "Bearer ${it.accessToken}" }
        for ((k, v) in extra) headers[k] = v
        val init = RequestInit(method = method, headers = headers, body = body ?: undefined)
        val r = window.fetch(base + path, init).await()
        val text = r.text().await()
        if (!r.ok) throw ServerError(errorText(text) ?: "HTTP ${r.status}")
        return text
    }

    private suspend fun ensureFresh() {
        val s = session ?: return
        if (s.expiresAt - Date.now() / 1000 < 60) runCatching { ensureSignedIn() }
    }

    private fun errorText(body: String): String? = runCatching {
        val o = json.parseToJsonElement(body).jsonObject
        listOf("message", "msg", "error_description", "error").firstNotNullOfOrNull { k -> o[k]?.jsonPrimitive?.content }
    }.getOrNull()

    private fun q(s: String) = kotlinx.serialization.json.JsonPrimitive(s).toString()

    /** Postgres timestamptz text to epoch ms (Safari wants at most 3 fraction digits and a T). */
    fun parseTime(s: String): Double {
        val t = s.replace(' ', 'T').replace(Regex("(\\.\\d{3})\\d+"), "$1")
        return Date.parse(t)
    }

    fun decode(e: String): JsonElement = json.parseToJsonElement(e)
}
