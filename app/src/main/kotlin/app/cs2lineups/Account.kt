package app.cs2lineups

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.cs2lineups.core.CloudMerge
import app.cs2lineups.core.Favourites
import app.cs2lineups.core.Lineup
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.OTP
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.storage.Storage
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.File

/**
 * Optional account. Guests have no session and never touch the network; signing in
 * uploads what's on the device and syncs own lineups, favourites and screenshots.
 */
class Account private constructor(private val context: Context) {
    val enabled = BuildConfig.SUPABASE_URL.isNotBlank() && BuildConfig.SUPABASE_KEY.isNotBlank()

    /** Shared with [Team], so both use the same session. */
    internal val client = if (!enabled) null else createSupabaseClient(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_KEY) {
        install(Auth)
        install(Postgrest)
        install(Storage)
        install(Realtime)
    }
    private val scope = MainScope()
    private val lock = Mutex()
    private val prefs = context.getSharedPreferences("sync", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val lineupList = ListSerializer(Lineup.serializer())

    /** Signed-in email, or null for a guest (also when [Team] signed in anonymously for a group). */
    var email by mutableStateOf<String?>(null)
        private set
    var syncing by mutableStateOf(false)
        private set

    /** Bumped when a sync rewrites local files, so open screens reload them. */
    var dataVersion by mutableIntStateOf(0)
        private set

    init {
        client?.let { c ->
            scope.launch {
                c.auth.awaitInitialization()
                // Anonymous (group-only) sessions have no email and count as guests.
                email = c.auth.currentUserOrNull()?.email?.takeIf { it.isNotBlank() }
                if (email != null) runCatching { syncNow() }
            }
        }
    }

    suspend fun sendCode(address: String) {
        client!!.auth.signInWith(OTP) { email = address; createUser = true }
    }

    /**
     * Checks the emailed code, then merges this device's data into the account.
     * Returns false if signed in but the merge failed; it retries on the next sync.
     */
    suspend fun verify(address: String, code: String): Boolean {
        val c = client!!
        c.auth.verifyEmailOtp(type = OtpType.Email.EMAIL, email = address, token = code)
        // Set before merging, so an interrupted merge is redone rather than replaced by a pull.
        prefs.edit().putBoolean("mergePending", true).apply()
        email = c.auth.currentUserOrNull()?.email ?: address
        // Account scope: leaving the sign-in screen mustn't cancel the merge.
        return runCatching { scope.async { mergeOnSignIn() }.await() }.isSuccess
    }

    /** Lineups stay on the device as guest data. */
    suspend fun signOut() {
        runCatching { client!!.auth.signOut() }
        prefs.edit().clear().apply()
        email = null
    }

    /** Deletes screenshots, then the account and its rows (server-side cascade). Device data stays. */
    suspend fun deleteAccount() {
        val c = client!!
        val uid = c.auth.currentUserOrNull()!!.id
        val bucket = c.storage.from(BUCKET)
        val files = bucket.list(uid).map { "$uid/${it.name}" }
        if (files.isNotEmpty()) bucket.delete(files)
        c.postgrest.rpc("delete_account")
        signOut()
    }

    /** Called by the repository after any local change to a map's own lineups or favourites. */
    fun changed(mapId: String) {
        if (email == null) return
        prefs.edit().putBoolean("dirty_$mapId", true).apply()
        scope.launch { runCatching { lock.withLock { push(mapId) } } }
    }

    suspend fun syncNow() = if (prefs.getBoolean("mergePending", false)) mergeOnSignIn() else pull()

    // shortcut: sign-out keeps lineups on the device, so the next account to sign in here absorbs them.
    // Upgrade to asking "keep these lineups?" on sign-out if shared devices become common.
    private suspend fun mergeOnSignIn() = locked {
        val remote = fetchAll()
        for (mapId in mapIds) {
            val r = remote[mapId]
            val lineups = CloudMerge.lineups(readLineups(mapId), r?.let { decode(it.lineups) }.orEmpty())
            val favs = readFavourites(mapId) + Favourites.decode(r?.favourites)
            if (lineups.isEmpty() && favs.isEmpty()) continue
            write(mapId, lineups, favs)
            downloadImages(lineups)
            push(mapId)
        }
        prefs.edit().putBoolean("mergePending", false).apply()
        dataVersion++
    }

    // shortcut: whole-map last-write-wins; offline edits on two devices at once keep only this device's copy.
    // Upgrade to per-lineup timestamps if players report lost edits.
    private suspend fun pull() = locked {
        val remote = fetchAll()
        var rewrote = false
        for (mapId in mapIds) {
            val r = remote[mapId]
            when {
                prefs.getBoolean("dirty_$mapId", false) -> push(mapId)
                r != null && r.updatedAt != prefs.getString("syncedAt_$mapId", null) -> {
                    val lineups = decode(r.lineups)
                    downloadImages(lineups)
                    write(mapId, lineups, Favourites.decode(r.favourites))
                    prefs.edit().putString("syncedAt_$mapId", r.updatedAt).apply()
                    rewrote = true
                }
            }
        }
        if (rewrote) dataVersion++
    }

    private suspend fun push(mapId: String) {
        val c = client ?: return
        val uid = c.auth.currentUserOrNull()?.id ?: return
        val lineups = readLineups(mapId)
        uploadImages(uid, lineups)
        val row = Row(mapId, json.encodeToJsonElement(lineupList, lineups), Favourites.encode(readFavourites(mapId)))
        val saved = c.postgrest.from(TABLE).upsert(row) { onConflict = "user_id,map_id"; select() }.decodeSingle<Row>()
        prefs.edit().putString("syncedAt_$mapId", saved.updatedAt).putBoolean("dirty_$mapId", false).apply()
    }

    private suspend fun fetchAll(): Map<String, Row> =
        client!!.postgrest.from(TABLE).select().decodeList<Row>().associateBy { it.mapId }

    private suspend fun uploadImages(uid: String, lineups: List<Lineup>) {
        val done = prefs.getStringSet("uploaded", emptySet())!!
        for (name in imageNames(lineups) - done) {
            val file = LineupRepository.userImageFile(context, name)
            if (!file.exists()) continue
            client!!.storage.from(BUCKET).upload("$uid/$name", file.readBytes()) { upsert = true }
            prefs.edit().putStringSet("uploaded", prefs.getStringSet("uploaded", emptySet())!! + name).apply()
        }
    }

    private suspend fun downloadImages(lineups: List<Lineup>) {
        val c = client ?: return
        val uid = c.auth.currentUserOrNull()?.id ?: return
        for (name in imageNames(lineups)) {
            val file = LineupRepository.userImageFile(context, name)
            if (file.exists()) continue
            // A missing screenshot shouldn't stop the lineups syncing.
            val bytes = runCatching { c.storage.from(BUCKET).downloadAuthenticated("$uid/$name") }.getOrNull() ?: continue
            withContext(Dispatchers.IO) { writeAtomically(file, bytes) }
        }
    }

    private fun imageNames(lineups: List<Lineup>) =
        lineups.mapNotNull { l -> l.image?.takeIf { it.startsWith(LineupRepository.USER_PREFIX) }?.removePrefix(LineupRepository.USER_PREFIX) }.toSet()

    private fun decode(e: JsonElement): List<Lineup> = json.decodeFromJsonElement(lineupList, e)

    private fun readLineups(mapId: String): List<Lineup> = LineupRepository.userFile(context, mapId).let { f ->
        if (f.exists()) runCatching { json.decodeFromString(lineupList, f.readText()) }.getOrDefault(emptyList()) else emptyList()
    }

    private fun readFavourites(mapId: String) =
        Favourites.decode(context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("fav_$mapId", null))

    private suspend fun write(mapId: String, lineups: List<Lineup>, favs: Set<String>) = withContext(Dispatchers.IO) {
        writeAtomically(LineupRepository.userFile(context, mapId), json.encodeToString(lineupList, lineups).toByteArray())
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("fav_$mapId", Favourites.encode(favs)).apply()
    }

    /** Temp file then rename, so a failed sync never leaves a half-written file. */
    private fun writeAtomically(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeBytes(bytes)
        check(tmp.renameTo(file)) { "Couldn't save ${file.name}" }
    }

    private suspend fun <T> locked(block: suspend () -> T): T {
        syncing = true
        try { return lock.withLock { block() } } finally { syncing = false }
    }

    @Serializable
    private data class Row(
        @SerialName("map_id") val mapId: String,
        val lineups: JsonElement,
        val favourites: String,
        // Set by the server (trigger); null when sending.
        @SerialName("updated_at") val updatedAt: String? = null,
    )

    companion object {
        private const val TABLE = "map_data"
        private const val BUCKET = "screenshots"
        private val mapIds get() = MainActivity.MAPS.map { it.first }

        @Volatile private var instance: Account? = null

        /** One per process, so rotating the screen doesn't sync again. */
        fun get(context: Context): Account =
            instance ?: synchronized(this) { instance ?: Account(context.applicationContext).also { instance = it } }
    }
}
