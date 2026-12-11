package app.cs2lineups

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.cs2lineups.core.Favourites
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LineupExchange
import app.cs2lineups.core.RadarProjection
import app.cs2lineups.core.MapData
import app.cs2lineups.core.MapParser
import app.cs2lineups.core.Playlist
import app.cs2lineups.core.Playlists
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Bundled lineups (from /data, read-only) plus the player's own lineups and
 * radar image, saved in the app's private storage.
 */
class LineupRepository(
    private val context: Context,
    mapId: String,
    /** Told after the player's own lineups or favourites change, so they can sync. */
    private val onChanged: (String) -> Unit = {},
) {
    val map: MapData = MapParser.parse(
        context.assets.open("maps/$mapId.json").bufferedReader().use { it.readText() }
    )

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val listSerializer = ListSerializer(Lineup.serializer())
    private val userFile = userFile(context, map.id)
    private val radarFile = File(context.filesDir, "radars/${map.id}.png")

    val userLineups = mutableStateListOf<Lineup>().apply {
        if (userFile.exists()) {
            runCatching { json.decodeFromString(listSerializer, userFile.readText()) }
                .onSuccess { addAll(it) }
        }
    }

    var radarImage by mutableStateOf(loadRadar())
        private set

    /** Bundled radar for the lower level (e.g. Nuke), if the map has one. */
    val lowerRadarImage: ImageBitmap? = map.radar.lowerImage?.let { loadImage(it) }

    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Whether to show bundled lineups that haven't been recorded in-game yet. */
    var showUnrecorded by mutableStateOf(prefs.getBoolean("showUnrecorded", true))
        private set

    fun changeShowUnrecorded(show: Boolean) {
        showUnrecorded = show
        prefs.edit().putBoolean("showUnrecorded", show).apply()
    }

    /** Whether the lineup walkthrough animates; off shows each step as a still. */
    var animateWalkthrough by mutableStateOf(prefs.getBoolean("animateWalkthrough", true))
        private set

    fun changeAnimateWalkthrough(on: Boolean) {
        animateWalkthrough = on
        prefs.edit().putBoolean("animateWalkthrough", on).apply()
    }

    /** Optional "cards" layout for throw instructions (location, aim, throw panels). Off by default. */
    var cardLayout by mutableStateOf(prefs.getBoolean("cardLayout", false))
        private set

    fun changeCardLayout(on: Boolean) {
        cardLayout = on
        prefs.edit().putBoolean("cardLayout", on).apply()
    }

    private val favouritesKey = "fav_${map.id}"

    /** Ids of the player's starred lineups on this map. */
    var favourites by mutableStateOf(Favourites.decode(prefs.getString(favouritesKey, null)))
        private set

    fun toggleFavourite(id: String) {
        favourites = Favourites.toggle(favourites, id)
        prefs.edit().putString(favouritesKey, Favourites.encode(favourites)).apply()
        onChanged(map.id)
    }

    /** Show a playlist's throws side by side instead of one after another. */
    var playlistSideBySide by mutableStateOf(prefs.getBoolean("playlistSideBySide", false))
        private set

    fun changePlaylistSideBySide(on: Boolean) {
        playlistSideBySide = on
        prefs.edit().putBoolean("playlistSideBySide", on).apply()
    }

    private val playlistsKey = "playlists_${map.id}"

    /** The player's named throw playlists on this map. */
    var playlists by mutableStateOf(Playlists.decode(prefs.getString(playlistsKey, null)))
        private set

    fun savePlaylist(p: Playlist) {
        val i = playlists.indexOfFirst { it.id == p.id }
        storePlaylists(if (i >= 0) playlists.toMutableList().also { it[i] = p } else playlists + p)
    }

    fun deletePlaylist(p: Playlist) = storePlaylists(playlists.filter { it.id != p.id })

    private fun storePlaylists(list: List<Playlist>) {
        playlists = list
        prefs.edit().putString(playlistsKey, Playlists.encode(list)).apply()
    }

    /** A playlist's throws, following recordings of unrecorded lineups and ignoring the unrecorded filter. */
    fun resolve(p: Playlist): List<Lineup> = Playlists.resolve(p, map.lineups + userLineups)

    fun newPlaylistId() = "pl-" + UUID.randomUUID().toString().take(8)

    val allLineups: List<Lineup>
        get() {
            val replaced = userLineups.mapNotNull { it.replaces }.toSet()
            return map.lineups.filter { it.id !in replaced && (showUnrecorded || !it.placeholder) } + userLineups
        }

    /** Writes the player's own lineups to a file they picked. Returns how many were written. */
    fun exportTo(uri: Uri): Int {
        val list = userLineups.map { it.copy(image = null, video = it.video?.takeUnless { v -> v.startsWith(USER_PREFIX) }) }
        context.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use {
            it.write(LineupExchange.encode(map.id, list))
        }
        return list.size
    }

    /** Adds lineups from a shared file. Returns how many were added or updated. */
    fun importFrom(uri: Uri): Int {
        val text = context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
        val bundledIds = map.lineups.map { it.id }.toSet()
        val incoming = LineupExchange.decode(text)
            .filter { RadarProjection(map.radar).toRadar(it.from).let { (u, v) -> u in 0.0..1.0 && v in 0.0..1.0 } }
            .map { l ->
                val id = if (l.id in bundledIds || !l.id.startsWith("user-")) newId() else l.id
                l.copy(id = id, image = null, video = l.video?.takeUnless { it.startsWith(USER_PREFIX) }, placeholder = false)
            }
        for (l in incoming) {
            val i = userLineups.indexOfFirst { it.id == l.id }
            if (i >= 0) userLineups[i] = l else userLineups.add(l)
        }
        persist()
        return incoming.size
    }

    fun isUserLineup(l: Lineup) = userLineups.any { it.id == l.id }

    fun newId() = "user-" + UUID.randomUUID().toString().take(8)

    fun save(lineup: Lineup) {
        val i = userLineups.indexOfFirst { it.id == lineup.id }
        if (i >= 0) userLineups[i] = lineup else userLineups.add(lineup)
        persist()
    }

    fun delete(lineup: Lineup) {
        userLineups.removeAll { it.id == lineup.id }
        if (lineup.id in favourites) toggleFavourite(lineup.id)
        if (playlists.any { lineup.id in it.lineupIds }) storePlaylists(playlists.map { Playlists.remove(it, lineup.id) })
        listOfNotNull(lineup.image, lineup.video).filter { it.startsWith(USER_PREFIX) }.forEach { userImageFile(it).delete() }
        persist()
    }

    /** Copies a picked image into app storage and returns its image path for a lineup. */
    fun importScreenshot(uri: Uri): String? = importMedia(uri, "img")

    /** Copies a picked throw video into app storage and returns its path for a lineup. */
    fun importVideo(uri: Uri): String? = importMedia(uri, "mp4")

    private fun importMedia(uri: Uri, ext: String): String? {
        val name = "$USER_PREFIX${UUID.randomUUID().toString().take(12)}.$ext"
        return if (copy(uri, userImageFile(name))) name else null
    }

    fun setRadar(uri: Uri) {
        if (copy(uri, radarFile)) radarImage = loadRadar()
    }

    fun clearRadar() {
        radarFile.delete()
        radarImage = loadRadar()
    }

    val hasCustomRadar: Boolean get() = radarFile.exists()

    /** Loads a lineup image: player screenshots from storage, others from bundled data. */
    fun loadImage(path: String): ImageBitmap? = runCatching {
        if (path.startsWith(USER_PREFIX)) decode(userImageFile(path))
        else context.assets.open(path).use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
    }.getOrNull()

    /** A playable file path for a lineup video; bundled clips are copied out of the APK once. Call off the main thread. */
    fun videoPath(path: String): String? = runCatching {
        if (path.startsWith(USER_PREFIX)) return@runCatching userImageFile(path).takeIf { it.exists() }?.path
        val out = File(context.cacheDir, path)
        if (!out.exists()) {
            out.parentFile?.mkdirs()
            // Copy then rename, so an interrupted copy never leaves a truncated clip behind.
            val tmp = File(out.path + ".tmp")
            context.assets.open(path).use { input -> tmp.outputStream().use { input.copyTo(it) } }
            tmp.renameTo(out)
        }
        out.path
    }.getOrNull()

    /** Player-set radar first, then the bundled one, else null (grid fallback). */
    private fun loadRadar(): ImageBitmap? =
        (if (radarFile.exists()) decode(radarFile) else null) ?: loadImage(map.radar.image)

    private fun decode(f: File): ImageBitmap? = BitmapFactory.decodeFile(f.path)?.asImageBitmap()

    private fun userImageFile(path: String) = userImageFile(context, path.removePrefix(USER_PREFIX))

    private fun copy(uri: Uri, dest: File): Boolean = runCatching {
        dest.parentFile?.mkdirs()
        context.contentResolver.openInputStream(uri)!!.use { input ->
            dest.outputStream().use { input.copyTo(it) }
        }
        true
    }.getOrDefault(false)

    private fun persist() {
        userFile.parentFile?.mkdirs()
        userFile.writeText(json.encodeToString(listSerializer, userLineups.toList()))
        onChanged(map.id)
    }

    companion object {
        const val USER_PREFIX = "user:"

        fun userFile(context: Context, mapId: String) = File(context.filesDir, "lineups/$mapId.json")

        /** [name] is the image path without [USER_PREFIX]. */
        fun userImageFile(context: Context, name: String) = File(context.filesDir, "images/$name")
    }
}
