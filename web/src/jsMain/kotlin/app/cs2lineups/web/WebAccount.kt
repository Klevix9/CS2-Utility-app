package app.cs2lineups.web

import app.cs2lineups.core.CloudMerge
import app.cs2lineups.core.Favourites
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.Maps
import kotlinx.browser.document
import kotlinx.browser.localStorage
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.w3c.files.Blob
import kotlin.js.console

/**
 * Email-code account on the web, the same account and data as the Android app (supabase/schema.sql):
 * own lineups and favourites per map in `map_data`, screenshots in the `screenshots` bucket.
 * Same rules too: signing in merges this browser's data into the account; after that,
 * whole-map last write wins.
 */
object WebAccount {
    val enabled get() = Supa.enabled
    val email get() = Supa.email
    var busy = false; private set
    var syncing = false; private set
    /** Called when state changes (sign in/out, sync start/end). */
    var onChange: () -> Unit = {}
    /** Called after a sync rewrote saved lineups, so the open map reloads them. */
    var onDataChanged: () -> Unit = {}

    private val scope = MainScope()
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val lineupList = ListSerializer(Lineup.serializer())
    private val mapIds get() = Maps.all.map { it.first }

    @Serializable
    private data class Row(
        @SerialName("map_id") val mapId: String,
        val lineups: JsonElement,
        val favourites: String,
        @SerialName("updated_at") val updatedAt: String? = null,
    )

    private fun pref(k: String) = localStorage.getItem("acct_$k")
    private fun setPref(k: String, v: String?) = if (v == null) localStorage.removeItem("acct_$k") else localStorage.setItem("acct_$k", v)
    private var uploaded: Set<String>
        get() = pref("uploaded")?.let { runCatching { json.decodeFromString(SetSerializer(String.serializer()), it) }.getOrNull() }.orEmpty()
        set(v) = setPref("uploaded", json.encodeToString(SetSerializer(String.serializer()), v))

    fun start() {
        if (!enabled) return
        Store.onChanged = ::changed
        if (email != null) sync()
        // Pick up changes from the other device when the player comes back to the page.
        document.addEventListener("visibilitychange", { if (document.asDynamic().visibilityState == "visible" && email != null) sync() })
    }

    fun sendCode(address: String, onError: (String) -> Unit, done: () -> Unit) = act(onError) {
        Supa.sendCode(address.trim())
        done()
    }

    fun verify(address: String, code: String, onError: (String) -> Unit, done: () -> Unit) = act(onError) {
        // A team group joined as a guest belongs to the anonymous player; leave it first.
        if (WebTeam.group != null) runCatching { WebTeam.leaveNow() }
        Supa.verify(address.trim(), code.trim())
        // Set before merging, so an interrupted merge is redone rather than replaced by a pull.
        setPref("mergePending", "true")
        done()
        sync()
    }

    /** Lineups stay in this browser as guest data. */
    fun signOut(done: () -> Unit) = act({}) {
        if (WebTeam.group != null) runCatching { WebTeam.leaveNow() }
        Supa.signOut()
        clearPrefs()
        done()
    }

    /** Deletes screenshots, then the account and its rows. This browser's data stays. */
    fun deleteAccount(onError: (String) -> Unit, done: () -> Unit) = act(onError) {
        val uid = Supa.userId ?: return@act
        if (WebTeam.group != null) runCatching { WebTeam.leaveNow() }
        val list = Supa.storage("POST", "object/list/$BUCKET", """{"prefix":"$uid","limit":1000}""", mapOf("Content-Type" to "application/json")).text().await()
        val names = Json.parseToJsonElement(list).let { e -> (e as kotlinx.serialization.json.JsonArray).mapNotNull { (it as? kotlinx.serialization.json.JsonObject)?.get("name")?.let { n -> "$uid/" + n.toString().trim('"') } } }
        if (names.isNotEmpty()) {
            val body = buildJsonObject { put("prefixes", kotlinx.serialization.json.JsonArray(names.map { kotlinx.serialization.json.JsonPrimitive(it) })) }.toString()
            Supa.storage("DELETE", "object/$BUCKET", body, mapOf("Content-Type" to "application/json"))
        }
        Supa.rpc("delete_account")
        Supa.signOut()
        clearPrefs()
        done()
    }

    fun sync() { scope.launch { runCatching { runSync() }.onFailure { console.warn("Sync:", it.toString()) } } }

    private suspend fun runSync() = if (pref("mergePending") == "true") mergeOnSignIn() else pull()

    private fun changed(mapId: String) {
        if (email == null) return
        setPref("dirty_$mapId", "true")
        scope.launch { runCatching { lock.withLock { push(mapId) } }.onFailure { console.warn("Sync:", it.toString()) } }
    }

    private suspend fun mergeOnSignIn() = locked {
        val remote = fetchAll()
        for (mapId in mapIds) {
            val r = remote[mapId]
            val lineups = CloudMerge.lineups(Store.lineups(mapId), r?.let { decode(it.lineups) }.orEmpty())
            val favs = Store.favourites(mapId) + Favourites.decode(r?.favourites)
            if (lineups.isEmpty() && favs.isEmpty()) continue
            Store.putLineups(mapId, lineups); Store.putFavourites(mapId, favs)
            downloadImages(lineups)
            push(mapId)
        }
        setPref("mergePending", null)
        onDataChanged()
    }

    private suspend fun pull() = locked {
        val remote = fetchAll()
        var rewrote = false
        for (mapId in mapIds) {
            val r = remote[mapId]
            when {
                pref("dirty_$mapId") == "true" -> push(mapId)
                r != null && r.updatedAt != pref("syncedAt_$mapId") -> {
                    val lineups = decode(r.lineups)
                    downloadImages(lineups)
                    Store.putLineups(mapId, lineups); Store.putFavourites(mapId, Favourites.decode(r.favourites))
                    setPref("syncedAt_$mapId", r.updatedAt)
                    rewrote = true
                }
            }
        }
        if (rewrote) onDataChanged()
    }

    private suspend fun push(mapId: String) {
        val uid = Supa.userId ?: return
        if (email == null) return
        val lineups = Store.lineups(mapId)
        uploadImages(uid, lineups)
        val row = Row(mapId, json.encodeToJsonElement(lineupList, lineups), Favourites.encode(Store.favourites(mapId)))
        val saved = json.decodeFromString(ListSerializer(Row.serializer()), Supa.upsert(TABLE, "user_id,map_id", json.encodeToString(Row.serializer(), row))).first()
        setPref("syncedAt_$mapId", saved.updatedAt)
        setPref("dirty_$mapId", null)
    }

    private suspend fun fetchAll(): Map<String, Row> =
        json.decodeFromString(ListSerializer(Row.serializer()), Supa.select("$TABLE?select=map_id,lineups,favourites,updated_at")).associateBy { it.mapId }

    private suspend fun uploadImages(uid: String, lineups: List<Lineup>) {
        for (name in imageNames(lineups) - uploaded) {
            val blob = Store.loadImage(Store.PREFIX + name).await() ?: continue
            Supa.storage("POST", "object/$BUCKET/$uid/$name", blob, mapOf("x-upsert" to "true", "Content-Type" to (blob.type.ifBlank { "image/jpeg" })))
            uploaded = uploaded + name
        }
    }

    private suspend fun downloadImages(lineups: List<Lineup>) {
        val uid = Supa.userId ?: return
        for (name in imageNames(lineups)) {
            if (Store.loadImage(Store.PREFIX + name).await() != null) continue
            // A missing screenshot shouldn't stop the lineups syncing.
            val blob: Blob = runCatching { Supa.storage("GET", "object/authenticated/$BUCKET/$uid/$name").blob().await() }.getOrNull() ?: continue
            Store.putImage(Store.PREFIX + name, blob).await()
            uploaded = uploaded + name
        }
    }

    private fun imageNames(lineups: List<Lineup>) =
        lineups.mapNotNull { l -> l.image?.takeIf { it.startsWith(Store.PREFIX) }?.removePrefix(Store.PREFIX) }.toSet()

    private fun decode(e: JsonElement): List<Lineup> = json.decodeFromJsonElement(lineupList, e)

    private fun clearPrefs() {
        val keys = (0 until localStorage.length).mapNotNull { localStorage.key(it) }.filter { it.startsWith("acct_") }
        keys.forEach { localStorage.removeItem(it) }
    }

    private suspend fun <T> locked(block: suspend () -> T): T {
        syncing = true; onChange()
        try { return lock.withLock { block() } } finally { syncing = false; onChange() }
    }

    private fun act(onError: (String) -> Unit, block: suspend () -> Unit) {
        if (busy) return
        busy = true; onChange()
        scope.launch {
            try { block() } catch (e: Throwable) { console.warn("Account:", e.toString()); onError(friendly(e)) } finally { busy = false; onChange() }
        }
    }

    fun friendly(e: Throwable): String {
        val m = e.message.orEmpty()
        return when {
            "expired" in m || "invalid" in m.lowercase() && "token" in m.lowercase() -> "That code is wrong or has expired. Ask for a new one."
            "rate limit" in m.lowercase() || "security purposes" in m -> "Too many codes asked for. Wait a minute and try again."
            "email" in m.lowercase() && "invalid" in m.lowercase() -> "That email address doesn't look right."
            e is ServerError -> "Server error: $m"
            else -> "Couldn't reach the server. Check your connection and try again."
        }
    }

    private const val TABLE = "map_data"
    private const val BUCKET = "screenshots"
}
