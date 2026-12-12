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
import app.cs2lineups.core.ArchiveApplyResult
import app.cs2lineups.core.ArchiveExportSummary
import app.cs2lineups.core.ArchiveImportPreview
import app.cs2lineups.core.CorruptedLineupStoreException
import app.cs2lineups.core.Favourites
import app.cs2lineups.core.ImportApplyResult
import app.cs2lineups.core.ImportOptions
import app.cs2lineups.core.ImportPreview
import app.cs2lineups.core.JvmPortableArchive
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LineupExchange
import app.cs2lineups.core.LocalLineupStore
import app.cs2lineups.core.LocalLoadResult
import app.cs2lineups.core.MapData
import app.cs2lineups.core.MapParser
import app.cs2lineups.core.ParsedImportFile
import app.cs2lineups.core.ParsedPortableArchive
import app.cs2lineups.core.Playlist
import app.cs2lineups.core.Playlists
import app.cs2lineups.core.PortableArchive
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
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

    private val userFile = userFile(context, map.id)
    private val radarFile = File(context.filesDir, "radars/${map.id}.png")

    val userLineups = mutableStateListOf<Lineup>()

    /** Non-null when the saved lineups file exists on disk but failed to parse; kept intact for recovery. */
    var storageError by mutableStateOf<String?>(null)
        private set

    val hasCorruptedStorage: Boolean get() = storageError != null

    init {
        loadUserLineupsFromDisk()
    }

    private fun loadUserLineupsFromDisk(): Boolean = when (val res = LocalLineupStore.load(userFile)) {
        is LocalLoadResult.Ok -> {
            userLineups.clear()
            userLineups.addAll(res.lineups)
            storageError = null
            true
        }
        is LocalLoadResult.Corrupted -> {
            userLineups.clear()
            storageError = res.message
            false
        }
    }

    fun retryLoad(): Boolean = loadUserLineupsFromDisk()

    fun exportCorruptedTo(uri: Uri) {
        check(userFile.exists()) { "Saved lineups file is missing." }
        val bytes = userFile.readBytes()
        val out = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IllegalStateException("Couldn't open destination file.")
        out.use { it.write(bytes) }
    }

    fun backupCorruptedAndReset(): File {
        val backup = LocalLineupStore.backupCorruptedAndReset(userFile)
        userLineups.clear()
        storageError = null
        return backup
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

    /** Writes a portable ZIP backup (lineups, playlists, attached screenshots & videos). */
    fun exportBackupTo(uri: Uri): ArchiveExportSummary {
        val out = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IllegalStateException("Couldn't open destination file.")
        return JvmPortableArchive.writeArchive(
            out = out,
            mapId = map.id,
            lineups = userLineups.toList(),
            playlists = playlists,
            resolveMediaFile = { ref -> if (ref.startsWith(USER_PREFIX)) userImageFile(ref) else null },
        )
    }

    /** Inspects an import URI (either portable ZIP backup or JSON lineup file). */
    fun inspectImportUri(uri: Uri): PendingImport {
        val header = ByteArray(4)
        val n = context.contentResolver.openInputStream(uri)?.use { it.read(header) }
            ?: throw IllegalArgumentException("Couldn't read that file.")
        if (n >= 4 && PortableArchive.isZipHeader(header)) {
            val parsed = JvmPortableArchive.inspectArchive(openStream = {
                context.contentResolver.openInputStream(uri)
                    ?: throw IllegalArgumentException("Couldn't reopen backup file.")
            })
            return PendingImport.Archive(uri, parsed)
        }
        return PendingImport.Json(readImportFile(uri))
    }

    /** Validates and previews a portable backup archive without extracting media or modifying saved data. */
    fun previewArchiveImport(parsed: ParsedPortableArchive, targetMapId: String = map.id): ArchiveImportPreview {
        val targetMap = loadMapData(targetMapId)
        val existing = loadUserLineupsFor(targetMapId)
        val existingPlaylists = loadPlaylistsFor(targetMapId)
        return PortableArchive.prepareArchiveImport(
            parsed = parsed,
            targetMap = targetMap,
            existingUserLineups = existing,
            existingPlaylists = existingPlaylists,
            allowVideos = true,
            newId = ::newId,
        )
    }

    /** Extracts validated archive media and applies lineups + playlists atomically. */
    fun applyArchiveImport(
        uri: Uri,
        parsed: ParsedPortableArchive,
        targetMapId: String = map.id,
        options: ImportOptions = ImportOptions(),
    ): ArchiveApplyResult {
        val targetMap = loadMapData(targetMapId)
        val existing = loadUserLineupsFor(targetMapId)
        val existingPlaylists = loadPlaylistsFor(targetMapId)
        val preview = PortableArchive.prepareArchiveImport(
            parsed = parsed,
            targetMap = targetMap,
            existingUserLineups = existing,
            existingPlaylists = existingPlaylists,
            allowVideos = true,
            newId = ::newId,
        )
        preview.blockingReason(options)?.let { throw IllegalArgumentException(it) }

        val remap = JvmPortableArchive.extractReferencedMedia(
            openStream = {
                context.contentResolver.openInputStream(uri)
                    ?: throw IllegalArgumentException("Couldn't reopen backup file.")
            },
            mediaToImport = preview.mediaToImport,
        ) { plan ->
            val ext = if (plan.kind == "image") "img" else "mp4"
            val newRef = "$USER_PREFIX${UUID.randomUUID().toString().take(12)}.$ext"
            newRef to userImageFile(newRef)
        }

        try {
            val applied = PortableArchive.applyArchiveImport(
                preview = preview,
                existingUserLineups = existing,
                existingPlaylists = existingPlaylists,
                options = options,
                extractedMediaMap = remap,
                newId = ::newId,
            )
            if (targetMapId == map.id) {
                persistList(applied.lineupResult.resultingLineups)
                userLineups.clear()
                userLineups.addAll(applied.lineupResult.resultingLineups)
                storePlaylists(applied.resultingPlaylists)
                onChanged(map.id)
            } else {
                LocalLineupStore.save(userFile(context, targetMapId), applied.lineupResult.resultingLineups)
                storePlaylistsFor(targetMapId, applied.resultingPlaylists)
                onChanged(targetMapId)
            }
            return applied
        } catch (t: Throwable) {
            remap.values.forEach { ref -> runCatching { userImageFile(ref).delete() } }
            throw t
        }
    }

    private fun loadPlaylistsFor(targetMapId: String): List<Playlist> =
        if (targetMapId == map.id) playlists
        else Playlists.decode(prefs.getString("playlists_$targetMapId", null))

    private fun storePlaylistsFor(targetMapId: String, list: List<Playlist>) {
        if (targetMapId == map.id) storePlaylists(list)
        else prefs.edit().putString("playlists_$targetMapId", Playlists.encode(list)).apply()
    }

    /** Decodes a shared JSON lineup file before validating it against a map. */
    fun readImportFile(uri: Uri): ParsedImportFile {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: throw IllegalArgumentException("Couldn't read that file.")
        return LineupExchange.decode(text)
    }

    /** Validates and previews an import against [targetMapId] without modifying saved data. */
    fun previewImport(
        parsed: ParsedImportFile,
        targetMapId: String = map.id,
        confirmLegacyMap: Boolean = false,
    ): ImportPreview {
        val targetMap = loadMapData(targetMapId)
        val existing = loadUserLineupsFor(targetMapId)
        return LineupExchange.prepareImport(parsed, targetMap, existing, confirmLegacyMap, ::newId)
    }

    /** Applies a validated import atomically to [targetMapId]. Throws on failed validation or storage error. */
    fun applyImport(
        parsed: ParsedImportFile,
        targetMapId: String = map.id,
        options: ImportOptions = ImportOptions(),
    ): ImportApplyResult {
        val targetMap = loadMapData(targetMapId)
        val existing = loadUserLineupsFor(targetMapId)
        val preview = LineupExchange.prepareImport(parsed, targetMap, existing, options.confirmLegacyMap, ::newId)
        val result = LineupExchange.applyImport(preview, existing, options, ::newId)
        if (targetMapId == map.id) {
            persistList(result.resultingLineups)
            userLineups.clear()
            userLineups.addAll(result.resultingLineups)
            onChanged(map.id)
        } else {
            LocalLineupStore.save(userFile(context, targetMapId), result.resultingLineups)
            onChanged(targetMapId)
        }
        return result
    }

    /** Adds lineups from a shared file. Throws [IllegalArgumentException] on validation failure. */
    fun importFrom(uri: Uri, options: ImportOptions = ImportOptions()): ImportApplyResult =
        applyImport(readImportFile(uri), map.id, options)

    private fun loadMapData(targetMapId: String): MapData =
        if (targetMapId == map.id) map
        else MapParser.parse(context.assets.open("maps/$targetMapId.json").bufferedReader().use { it.readText() })

    private fun loadUserLineupsFor(targetMapId: String): List<Lineup> {
        if (targetMapId == map.id) {
            storageError?.let { throw CorruptedLineupStoreException(userFile, it) }
            return userLineups.toList()
        }
        return when (val res = LocalLineupStore.load(userFile(context, targetMapId))) {
            is LocalLoadResult.Ok -> res.lineups
            is LocalLoadResult.Corrupted -> throw CorruptedLineupStoreException(res.file, res.message, res.cause)
        }
    }

    fun isUserLineup(l: Lineup) = userLineups.any { it.id == l.id }

    fun newId() = "user-" + UUID.randomUUID().toString().take(8)

    fun save(lineup: Lineup) {
        storageError?.let { throw CorruptedLineupStoreException(userFile, it) }
        val next = userLineups.toMutableList()
        val i = next.indexOfFirst { it.id == lineup.id }
        if (i >= 0) next[i] = lineup else next.add(lineup)
        persistList(next)
        if (i >= 0) userLineups[i] = lineup else userLineups.add(lineup)
        onChanged(map.id)
    }

    fun delete(lineup: Lineup) {
        storageError?.let { throw CorruptedLineupStoreException(userFile, it) }
        val next = userLineups.filterNot { it.id == lineup.id }
        persistList(next)
        userLineups.removeAll { it.id == lineup.id }
        if (lineup.id in favourites) toggleFavourite(lineup.id)
        if (playlists.any { lineup.id in it.lineupIds }) storePlaylists(playlists.map { Playlists.remove(it, lineup.id) })
        listOfNotNull(lineup.image, lineup.video).filter { it.startsWith(USER_PREFIX) }.forEach { userImageFile(it).delete() }
        onChanged(map.id)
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
        val parent = dest.absoluteFile.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(parent, ".${dest.name}.${UUID.randomUUID()}.tmp")
        try {
            context.contentResolver.openInputStream(uri)!!.use { input ->
                FileOutputStream(tmp).use { output ->
                    input.copyTo(output)
                    output.flush()
                    output.fd.sync()
                }
            }
            try {
                Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            true
        } finally {
            if (tmp.exists()) runCatching { tmp.delete() }
        }
    }.getOrDefault(false)

    private fun persistList(lineups: List<Lineup>) {
        LocalLineupStore.save(userFile, lineups)
    }

    sealed interface PendingImport {
        data class Json(val parsed: ParsedImportFile) : PendingImport
        data class Archive(val uri: Uri, val parsed: ParsedPortableArchive) : PendingImport
    }

    companion object {
        const val USER_PREFIX = "user:"

        fun userFile(context: Context, mapId: String) = File(context.filesDir, "lineups/$mapId.json")

        /** [name] is the image path without [USER_PREFIX]. */
        fun userImageFile(context: Context, name: String) = File(context.filesDir, "images/$name")
    }
}
