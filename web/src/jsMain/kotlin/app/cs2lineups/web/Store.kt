package app.cs2lineups.web

import app.cs2lineups.core.Favourites
import app.cs2lineups.core.Grenade
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.Side
import app.cs2lineups.core.UiMode
import kotlinx.browser.localStorage
import kotlinx.browser.window
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.w3c.files.Blob
import kotlin.js.Promise
import kotlin.random.Random

sealed interface StoreLoadResult {
    data class Ok(val lineups: List<Lineup>) : StoreLoadResult
    data class Corrupted(val raw: String, val message: String) : StoreLoadResult
}

/**
 * Browser storage, using the same keys and formats as the Android app's preferences
 * and lineup files so data can move between them (and to account sync later).
 */
object Store {
    private val json = Json { ignoreUnknownKeys = true }
    private val list = ListSerializer(Lineup.serializer())

    private fun get(key: String) = localStorage.getItem(key)
    private fun set(key: String, value: String?) = if (value == null) localStorage.removeItem(key) else localStorage.setItem(key, value)

    var mapId: String? get() = get("map"); set(v) = set("map", v)
    var showUnrecorded: Boolean get() = get("showUnrecorded") != "false"; set(v) = set("showUnrecorded", v.toString())
    var keepScreenOn: Boolean get() = get("keepScreenOn") != "false"; set(v) = set("keepScreenOn", v.toString())
    /** Rotates the radar so the selected side's spawn sits at the bottom; off keeps the standard map orientation. */
    var rotateMapBySide: Boolean get() = get("rotateMapBySide") == "true"; set(v) = set("rotateMapBySide", v.toString())
    var defaultGrenade: Grenade
        get() = Grenade.entries.firstOrNull { it.name == get("defaultGrenade") } ?: Grenade.SMOKE
        set(v) = set("defaultGrenade", v.name)
    var defaultSide: Side?
        get() = Side.entries.firstOrNull { it.name == get("defaultSide") }
        set(v) = set("defaultSide", v?.name)
    /** Same key as Android: show a playlist's throws side by side. */
    var playlistSideBySide: Boolean get() = get("playlistSideBySide") == "true"; set(v) = set("playlistSideBySide", v.toString())
    /** Optional cards layout for throw instructions; same key as Android. Off by default. */
    var cardLayout: Boolean get() = get("cardLayout") == "true"; set(v) = set("cardLayout", v.toString())
    /** Simple or Advanced main screen; same key and values as Android ("simple" / "advanced", old "beginner" / "pro" still read). */
    var uiMode: UiMode get() = UiMode.parse(get("uiMode")); set(v) = set("uiMode", v.key)
    var installHintDismissed: Boolean get() = get("installHintDismissed") == "true"; set(v) = set("installHintDismissed", v.toString())

    fun favourites(mapId: String) = Favourites.decode(get("fav_$mapId"))
    fun saveFavourites(mapId: String, f: Set<String>) { putFavourites(mapId, f); onChanged(mapId) }
    /** Without telling the account (used by sync itself). */
    fun putFavourites(mapId: String, f: Set<String>) = set("fav_$mapId", Favourites.encode(f))

    /** Called after the player changes a map's own lineups or favourites. */
    var onChanged: (String) -> Unit = {}

    fun loadLineups(mapId: String): StoreLoadResult {
        val raw = get("lineups_$mapId") ?: return StoreLoadResult.Ok(emptyList())
        return try {
            StoreLoadResult.Ok(json.decodeFromString(list, raw))
        } catch (t: Throwable) {
            StoreLoadResult.Corrupted(raw, t.message?.substringBefore('\n') ?: "Malformed saved lineups")
        }
    }

    fun lineups(mapId: String): List<Lineup> =
        (loadLineups(mapId) as? StoreLoadResult.Ok)?.lineups.orEmpty()

    fun saveLineups(mapId: String, l: List<Lineup>) { putLineups(mapId, l); onChanged(mapId) }
    fun putLineups(mapId: String, l: List<Lineup>) {
        val existing = loadLineups(mapId)
        if (existing is StoreLoadResult.Corrupted) {
            throw IllegalStateException("Saved lineups for $mapId are unreadable. Back up or reset them before saving.")
        }
        set("lineups_$mapId", json.encodeToString(list, l))
    }

    fun backupCorruptedAndReset(mapId: String): String? {
        val raw = get("lineups_$mapId") ?: return null
        set("lineups_${mapId}_corrupted_backup", raw)
        set("lineups_$mapId", "[]")
        return raw
    }

    /** Same key and format as Android ("playlists_<map>"). */
    fun playlists(mapId: String) = app.cs2lineups.core.Playlists.decode(get("playlists_$mapId"))
    fun savePlaylists(mapId: String, p: List<app.cs2lineups.core.Playlist>) = set("playlists_$mapId", app.cs2lineups.core.Playlists.encode(p))
    fun newPlaylistId() = "pl-" + (1..8).map { "0123456789abcdef"[Random.nextInt(16)] }.joinToString("")

    /** Same id shape as Android ("user-" + 8 chars). */
    fun newId() = "user-" + (1..8).map { "0123456789abcdef"[Random.nextInt(16)] }.joinToString("")

    // Screenshots live in IndexedDB: localStorage holds only ~5 MB. Keys are the lineup's image path ("user:…").
    const val PREFIX = "user:"

    private fun db(): Promise<dynamic> = Promise { ok: (dynamic) -> Unit, fail: (Throwable) -> Unit ->
        val req = window.asDynamic().indexedDB.open("cs2-utility", 1)
        req.onupgradeneeded = { req.result.createObjectStore("images"); Unit }
        req.onsuccess = { ok(req.result); Unit }
        req.onerror = { fail(Error("IndexedDB unavailable")); Unit }
    }

    // then() flattens the inner promise at runtime; Kotlin's types don't know that, hence the cast.
    private fun <T> tx(mode: String, op: (dynamic) -> dynamic): Promise<T> = db().then { d: dynamic ->
        Promise { ok: (T) -> Unit, fail: (Throwable) -> Unit ->
            val r = op(d.transaction("images", mode).objectStore("images"))
            r.onsuccess = { ok(r.result.unsafeCast<T>()); Unit }
            r.onerror = { fail(Error("Couldn't access saved images")); Unit }
        }
    }.unsafeCast<Promise<T>>()

    fun saveImage(blob: Blob): Promise<String> {
        val name = PREFIX + (1..12).map { "0123456789abcdef"[Random.nextInt(16)] }.joinToString("") + ".img"
        return tx<Any?>("readwrite") { it.put(blob, name) }.then { name }
    }

    fun putImage(name: String, blob: Blob): Promise<Any?> = tx("readwrite") { it.put(blob, name) }

    fun loadImage(name: String): Promise<Blob?> = tx("readonly") { it.get(name) }

    fun deleteImage(name: String) { if (name.startsWith(PREFIX)) tx<Any?>("readwrite") { it.delete(name) } }
}
