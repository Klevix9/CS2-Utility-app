package app.cs2lineups

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.cs2lineups.core.AccountSwitchMode
import app.cs2lineups.core.CorruptedLineupStoreException
import app.cs2lineups.core.Favourites
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LocalLineupStore
import app.cs2lineups.core.LocalLoadResult
import app.cs2lineups.core.LocalMapSyncState
import app.cs2lineups.core.RemoteMapRow
import app.cs2lineups.core.RemoteSaveResult
import app.cs2lineups.core.SyncConflict
import app.cs2lineups.core.SyncConflictResolution
import app.cs2lineups.core.SyncEngine
import app.cs2lineups.core.SyncLocalStore
import app.cs2lineups.core.SyncRemote
import app.cs2lineups.core.SyncRunner
import app.cs2lineups.core.SyncSnapshot
import app.cs2lineups.core.SyncStatus
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.OTP
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID

/**
 * Optional account. Guests have no session and never touch the network; signing in
 * syncs own lineups, favourites, and screenshots per lineup using revisions and tombstones.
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
    private val metaPrefs = context.getSharedPreferences("sync_account", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    private val lineupList = ListSerializer(Lineup.serializer())

    private val deviceId: String by lazy {
        metaPrefs.getString("deviceId", null)
            ?: UUID.randomUUID().toString().also { metaPrefs.edit().putString("deviceId", it).apply() }
    }

    /** Signed-in email, or null for a guest (also when [Team] signed in anonymously for a group). */
    var email by mutableStateOf<String?>(null)
        private set
    var syncing by mutableStateOf(false)
        private set
    var syncStatus by mutableStateOf(SyncStatus())
        private set
    var conflicts by mutableStateOf<List<SyncConflict>>(emptyList())
        private set

    /** Bumped when a sync rewrites local files, so open screens reload them. */
    var dataVersion by mutableIntStateOf(0)
        private set

    private val localStore = object : SyncLocalStore {
        override fun readLineups(mapId: String): List<Lineup> = this@Account.readLineups(mapId)
        override fun readFavourites(mapId: String): Set<String> = this@Account.readFavourites(mapId)
        override fun writeMapData(mapId: String, lineups: List<Lineup>, favourites: Set<String>) {
            LocalLineupStore.save(LineupRepository.userFile(context, mapId), lineups)
            context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putString("fav_$mapId", Favourites.encode(favourites)).apply()
        }
        override fun readSyncState(mapId: String): LocalMapSyncState = this@Account.readSyncState(mapId)
        override fun writeSyncState(mapId: String, state: LocalMapSyncState) = this@Account.writeSyncState(mapId, state)
        override fun backupUnsyncedForAccountSwitch(
            mapId: String,
            previousAccountId: String?,
            lineups: List<Lineup>,
            favourites: Set<String>,
        ) {
            val backupFile = File(context.filesDir, "lineups/$mapId.account-backup-${System.currentTimeMillis()}.json")
            LocalLineupStore.writeBytesAtomically(
                backupFile,
                json.encodeToString(lineupList, lineups).toByteArray(Charsets.UTF_8),
            )
        }
    }

    init {
        client?.let { c ->
            scope.launch {
                c.auth.awaitInitialization()
                // Anonymous (group-only) sessions have no email and count as guests.
                val user = c.auth.currentUserOrNull()
                email = user?.email?.takeIf { it.isNotBlank() }
                if (email != null) {
                    if (user != null && metaPrefs.getString("lastAccountId", null) == null) {
                        metaPrefs.edit().putString("lastAccountId", user.id).apply()
                    }
                    refreshStatus()
                    runCatching { syncNow() }
                }
            }
        }
    }

    suspend fun sendCode(address: String) {
        client!!.auth.signInWith(OTP) { email = address; createUser = true }
    }

    /**
     * Checks the emailed code, then syncs this device's data with the account.
     * Returns false if signed in but the initial sync failed; it retries on the next sync.
     */
    suspend fun verify(address: String, code: String): Boolean {
        val c = client!!
        c.auth.verifyEmailOtp(type = OtpType.Email.EMAIL, email = address, token = code)
        val user = c.auth.currentUserOrNull()
        val uid = user?.id ?: ""
        val prevAccountId = metaPrefs.getString("lastAccountId", null)
        val mode = when {
            prevAccountId == null -> AccountSwitchMode.MERGE_GUEST
            prevAccountId == uid -> AccountSwitchMode.SAME_ACCOUNT
            else -> AccountSwitchMode.SWITCH_ACCOUNT
        }
        prefs.edit()
            .putBoolean("mergePending", true)
            .putString("pendingSwitchMode", mode.name)
            .apply()
        email = user?.email?.takeIf { it.isNotBlank() } ?: address
        refreshStatus()
        // Account scope: leaving the sign-in screen mustn't cancel the initial sync.
        return runCatching { scope.async { runFullSync(mode) }.await() }.isSuccess
    }

    /** Lineups stay on the device as guest data. */
    suspend fun signOut() {
        runCatching { client!!.auth.signOut() }
        prefs.edit().clear().apply()
        email = null
        conflicts = emptyList()
        syncStatus = SyncStatus()
    }

    /** Deletes screenshots, then the account and its rows (server-side cascade). Device data stays. */
    suspend fun deleteAccount() {
        val c = client!!
        val uid = c.auth.currentUserOrNull()!!.id
        val bucket = c.storage.from(BUCKET)
        val files = bucket.list(uid).map { "$uid/${it.name}" }
        if (files.isNotEmpty()) bucket.delete(files)
        c.postgrest.rpc("delete_account")
        metaPrefs.edit().remove("lastAccountId").apply()
        for (mapId in mapIds) syncStateFile(mapId).delete()
        signOut()
    }

    /** Called by the repository after any local change to a map's own lineups or favourites. */
    fun changed(mapId: String) {
        if (email == null) return
        val now = System.currentTimeMillis()
        runCatching {
            val updated = SyncEngine.recordLocalChanges(
                state = readSyncState(mapId),
                currentLineups = readLineups(mapId),
                currentFavourites = readFavourites(mapId),
                deviceId = deviceId,
                nowMs = now,
            )
            writeSyncState(mapId, updated)
        }
        refreshStatus(lastError = null)
        scope.launch { runCatching { runMapSync(mapId) } }
    }

    suspend fun syncNow() {
        if (email == null) return
        val mode = if (prefs.getBoolean("mergePending", false)) {
            prefs.getString("pendingSwitchMode", null)
                ?.let { runCatching { AccountSwitchMode.valueOf(it) }.getOrNull() }
                ?: AccountSwitchMode.MERGE_GUEST
        } else {
            AccountSwitchMode.SAME_ACCOUNT
        }
        runFullSync(mode)
    }

    suspend fun retrySync() = syncNow()

    suspend fun resolveConflict(conflict: SyncConflict, resolution: SyncConflictResolution) {
        val now = System.currentTimeMillis()
        val resolved = withContext(Dispatchers.IO) {
            val state = readSyncState(conflict.mapId)
            val next = SyncEngine.resolveConflict(state, conflict, resolution, deviceId, now) {
                "user-" + UUID.randomUUID().toString().take(8)
            }
            localStore.writeMapData(
                conflict.mapId,
                SyncEngine.activeLineups(next.local),
                SyncEngine.activeFavourites(next.local),
            )
            writeSyncState(conflict.mapId, next)
            next
        }
        dataVersion++
        refreshStatus(lastError = null)
        if (resolved.dirty && email != null) {
            runMapSync(conflict.mapId)
        }
    }

    private suspend fun runFullSync(mode: AccountSwitchMode) {
        val c = client ?: return
        val uid = c.auth.currentUserOrNull()?.id ?: return
        locked {
            try {
                val summary = withContext(Dispatchers.IO) {
                    SyncRunner.syncAll(
                        accountId = uid,
                        deviceId = deviceId,
                        mapIds = mapIds,
                        store = localStore,
                        remote = createRemote(c, uid),
                        switchMode = mode,
                        nowMs = System.currentTimeMillis(),
                    )
                }
                metaPrefs.edit().putString("lastAccountId", uid).apply()
                prefs.edit()
                    .putBoolean("mergePending", false)
                    .remove("pendingSwitchMode")
                    .putLong("lastSyncedAtMs", System.currentTimeMillis())
                    .apply()
                if (summary.localDataChanged) dataVersion++
                refreshStatus(lastError = null)
            } catch (t: Throwable) {
                refreshStatus(lastError = friendlySyncError(t))
                throw t
            }
        }
    }

    private suspend fun runMapSync(mapId: String) {
        val c = client ?: return
        val uid = c.auth.currentUserOrNull()?.id ?: return
        if (prefs.getBoolean("mergePending", false)) {
            syncNow()
            return
        }
        locked {
            try {
                val (changed, _) = withContext(Dispatchers.IO) {
                    SyncRunner.syncMap(
                        accountId = uid,
                        deviceId = deviceId,
                        mapId = mapId,
                        store = localStore,
                        remote = createRemote(c, uid),
                        nowMs = System.currentTimeMillis(),
                    )
                }
                prefs.edit().putLong("lastSyncedAtMs", System.currentTimeMillis()).apply()
                if (changed) dataVersion++
                refreshStatus(lastError = null)
            } catch (t: Throwable) {
                refreshStatus(lastError = friendlySyncError(t))
                throw t
            }
        }
    }

    private fun createRemote(c: io.github.jan.supabase.SupabaseClient, uid: String): SyncRemote = object : SyncRemote {
        override suspend fun fetchAll(): Map<String, RemoteMapRow> {
            return try {
                c.postgrest.from(TABLE)
                    .select(Columns.list("map_id", "lineups", "favourites", "sync_state", "version", "updated_at"))
                    .decodeList<Row>()
                    .associate { it.mapId to it.toRemoteRow() }
            } catch (t: Throwable) {
                if (!isMissingMigrationSchemaError(t)) throw t
                c.postgrest.from(TABLE)
                    .select(Columns.list("map_id", "lineups", "favourites", "updated_at"))
                    .decodeList<LegacyRow>()
                    .associate { it.mapId to it.toRemoteRow() }
            }
        }

        override suspend fun saveMap(
            mapId: String,
            expectedVersion: Long,
            lineups: List<Lineup>,
            favourites: Set<String>,
            syncState: SyncSnapshot,
        ): RemoteSaveResult {
            val lineupsJson = json.encodeToJsonElement(lineupList, lineups)
            val favText = Favourites.encode(favourites)
            val syncStateJson = json.encodeToJsonElement(SyncSnapshot.serializer(), syncState)

            return try {
                val rpcRow = c.postgrest.rpc(
                    "sync_save_map",
                    buildJsonObject {
                        put("p_map_id", mapId)
                        put("p_expected_version", expectedVersion)
                        put("p_lineups", lineupsJson)
                        put("p_favourites", favText)
                        put("p_sync_state", syncStateJson)
                    },
                ).decodeList<SyncSaveRpcRow>().first()
                RemoteSaveResult(applied = rpcRow.applied, row = rpcRow.toRemoteRow())
            } catch (t: Throwable) {
                if (!isMissingMigrationSchemaError(t)) throw t
                val saved = c.postgrest.from(TABLE).upsert(
                    LegacyRow(mapId = mapId, lineups = lineupsJson, favourites = favText),
                ) {
                    onConflict = "user_id,map_id"
                    select(Columns.list("map_id", "lineups", "favourites", "updated_at"))
                }.decodeSingle<LegacyRow>()
                RemoteSaveResult(applied = true, row = saved.toRemoteRow())
            }
        }

        override suspend fun uploadMedia(lineups: List<Lineup>) = uploadImages(uid, lineups)
        override suspend fun downloadMedia(lineups: List<Lineup>) = downloadImages(lineups)
    }

    private fun isMissingMigrationSchemaError(t: Throwable): Boolean {
        val m = t.message.orEmpty().lowercase()
        return ("sync_state" in m || "version" in m || "sync_save_map" in m) &&
            ("does not exist" in m || "could not find" in m || "pgrst" in m || "schema cache" in m || "42703" in m || "42883" in m)
    }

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
            withContext(Dispatchers.IO) { LocalLineupStore.writeBytesAtomically(file, bytes) }
        }
    }

    private fun imageNames(lineups: List<Lineup>) =
        lineups.mapNotNull { l -> l.image?.takeIf { it.startsWith(LineupRepository.USER_PREFIX) }?.removePrefix(LineupRepository.USER_PREFIX) }.toSet()

    private fun decodeLineups(e: JsonElement): List<Lineup> = json.decodeFromJsonElement(lineupList, e)

    private fun decodeSyncSnapshot(e: JsonElement?): SyncSnapshot? =
        e?.let { runCatching { json.decodeFromJsonElement(SyncSnapshot.serializer(), it) }.getOrNull() }

    private fun readLineups(mapId: String): List<Lineup> {
        val f = LineupRepository.userFile(context, mapId)
        return when (val res = LocalLineupStore.load(f)) {
            is LocalLoadResult.Ok -> res.lineups
            is LocalLoadResult.Corrupted -> throw CorruptedLineupStoreException(res.file, res.message, res.cause)
        }
    }

    private fun readFavourites(mapId: String) =
        Favourites.decode(context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("fav_$mapId", null))

    private fun syncStateFile(mapId: String) = File(context.filesDir, "sync/$mapId.json")

    private fun readSyncState(mapId: String): LocalMapSyncState {
        val f = syncStateFile(mapId)
        if (!f.exists()) return LocalMapSyncState()
        return runCatching { json.decodeFromString(LocalMapSyncState.serializer(), f.readText()) }
            .getOrDefault(LocalMapSyncState())
    }

    private fun writeSyncState(mapId: String, state: LocalMapSyncState) {
        LocalLineupStore.writeBytesAtomically(
            syncStateFile(mapId),
            json.encodeToString(LocalMapSyncState.serializer(), state).toByteArray(Charsets.UTF_8),
        )
    }

    private fun refreshStatus(lastError: String? = syncStatus.lastError) {
        val states = mapIds.associateWith { readSyncState(it) }
        val lastSynced = prefs.getLong("lastSyncedAtMs", 0L).takeIf { it > 0L }
        val computed = SyncEngine.computeStatus(
            signedIn = email != null,
            syncing = syncing,
            states = states,
            lastSyncedAtMs = lastSynced,
            lastError = lastError,
        )
        syncStatus = computed
        conflicts = states.values.flatMap { it.conflicts }
    }

    private suspend fun <T> locked(block: suspend () -> T): T {
        syncing = true
        refreshStatus()
        try {
            return lock.withLock { block() }
        } finally {
            syncing = false
            refreshStatus()
        }
    }

    private fun friendlySyncError(t: Throwable): String = when (t) {
        is CorruptedLineupStoreException -> t.message ?: "Local saved lineups file is unreadable."
        else -> {
            val m = t.message.orEmpty()
            if (m.contains("Unable to resolve", ignoreCase = true) || m.contains("timeout", ignoreCase = true)) {
                "Offline or unreachable server. Changes are saved locally and will retry."
            } else {
                m.ifBlank { "Sync failed. Changes are saved locally." }
            }
        }
    }

    private fun Row.toRemoteRow() = RemoteMapRow(
        mapId = mapId,
        lineups = decodeLineups(lineups),
        favourites = Favourites.decode(favourites),
        syncState = decodeSyncSnapshot(syncState),
        version = version,
        updatedAt = updatedAt,
    )

    private fun LegacyRow.toRemoteRow() = RemoteMapRow(
        mapId = mapId,
        lineups = decodeLineups(lineups),
        favourites = Favourites.decode(favourites),
        syncState = null,
        version = 0L,
        updatedAt = updatedAt,
    )

    private fun SyncSaveRpcRow.toRemoteRow() = RemoteMapRow(
        mapId = mapId,
        lineups = decodeLineups(lineups),
        favourites = Favourites.decode(favourites),
        syncState = decodeSyncSnapshot(syncState),
        version = version,
        updatedAt = updatedAt,
    )

    @Serializable
    private data class Row(
        @SerialName("map_id") val mapId: String,
        val lineups: JsonElement,
        val favourites: String,
        @SerialName("sync_state") val syncState: JsonElement? = null,
        val version: Long = 0L,
        @SerialName("updated_at") val updatedAt: String? = null,
    )

    @Serializable
    private data class LegacyRow(
        @SerialName("map_id") val mapId: String,
        val lineups: JsonElement,
        val favourites: String,
        @SerialName("updated_at") val updatedAt: String? = null,
    )

    @Serializable
    private data class SyncSaveRpcRow(
        val applied: Boolean,
        @SerialName("map_id") val mapId: String,
        val lineups: JsonElement,
        val favourites: String,
        @SerialName("sync_state") val syncState: JsonElement? = null,
        val version: Long = 0L,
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
