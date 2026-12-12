package app.cs2lineups.web

import app.cs2lineups.core.AccountSwitchMode
import app.cs2lineups.core.Favourites
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LocalMapSyncState
import app.cs2lineups.core.Maps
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
import kotlinx.browser.document
import kotlinx.browser.localStorage
import kotlinx.browser.window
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
import kotlin.js.Date
import kotlin.js.console
import kotlin.random.Random

/**
 * Email-code account on the web, sharing the same conflict-safe sync model as Android:
 * per-lineup revisions, deletion tombstones, independent favourites, and explicit conflict resolution.
 */
object WebAccount {
    val enabled get() = Supa.enabled
    val email get() = Supa.email
    var busy = false; private set
    var syncing = false; private set
    var syncStatus = SyncStatus(); private set
    var conflicts: List<SyncConflict> = emptyList(); private set

    /** Called when state changes (sign in/out, sync start/end, status/conflicts). */
    var onChange: () -> Unit = {}
    /** Called after a sync rewrote saved lineups, so the open map reloads them. */
    var onDataChanged: () -> Unit = {}

    private val scope = MainScope()
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lineupList = ListSerializer(Lineup.serializer())
    private val mapIds get() = Maps.all.map { it.first }

    private val deviceId: String
        get() = localStorage.getItem("sync_device_id") ?: run {
            val id = "web-" + (1..12).map { "0123456789abcdef"[Random.nextInt(16)] }.joinToString("")
            localStorage.setItem("sync_device_id", id)
            id
        }

    private var lastAccountId: String?
        get() = localStorage.getItem("sync_last_account_id")
        set(v) = if (v == null) localStorage.removeItem("sync_last_account_id") else localStorage.setItem("sync_last_account_id", v)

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

    private fun pref(k: String) = localStorage.getItem("acct_$k")
    private fun setPref(k: String, v: String?) = if (v == null) localStorage.removeItem("acct_$k") else localStorage.setItem("acct_$k", v)
    private var uploaded: Set<String>
        get() = pref("uploaded")?.let { runCatching { json.decodeFromString(SetSerializer(String.serializer()), it) }.getOrNull() }.orEmpty()
        set(v) = setPref("uploaded", json.encodeToString(SetSerializer(String.serializer()), v))

    private val localStore = object : SyncLocalStore {
        override fun readLineups(mapId: String): List<Lineup> = readLineupsOrThrow(mapId)
        override fun readFavourites(mapId: String): Set<String> = Store.favourites(mapId)
        override fun writeMapData(mapId: String, lineups: List<Lineup>, favourites: Set<String>) {
            Store.putLineups(mapId, lineups)
            Store.putFavourites(mapId, favourites)
        }
        override fun readSyncState(mapId: String): LocalMapSyncState = this@WebAccount.readSyncState(mapId)
        override fun writeSyncState(mapId: String, state: LocalMapSyncState) = this@WebAccount.writeSyncState(mapId, state)
        override fun backupUnsyncedForAccountSwitch(
            mapId: String,
            previousAccountId: String?,
            lineups: List<Lineup>,
            favourites: Set<String>,
        ) {
            localStorage.setItem("lineups_${mapId}_account_backup", json.encodeToString(lineupList, lineups))
        }
    }

    fun start() {
        if (!enabled) return
        Store.onChanged = ::changed
        if (email != null) {
            if (lastAccountId == null && Supa.userId != null) {
                lastAccountId = Supa.userId
            }
            refreshStatus()
            sync()
        }
        // Pick up changes from the other device when the player comes back or regains connectivity.
        document.addEventListener("visibilitychange", {
            if (document.asDynamic().visibilityState == "visible" && email != null) sync()
        })
        window.addEventListener("online", {
            if (email != null) sync()
        })
    }

    fun sendCode(address: String, onError: (String) -> Unit, done: () -> Unit) = act(onError) {
        Supa.sendCode(address.trim())
        done()
    }

    fun verify(address: String, code: String, onError: (String) -> Unit, done: () -> Unit) = act(onError) {
        // A team group joined as a guest belongs to the anonymous player; leave it first.
        if (WebTeam.group != null) runCatching { WebTeam.leaveNow() }
        Supa.verify(address.trim(), code.trim())
        val uid = Supa.userId ?: ""
        val prev = lastAccountId
        val mode = when {
            prev == null -> AccountSwitchMode.MERGE_GUEST
            prev == uid -> AccountSwitchMode.SAME_ACCOUNT
            else -> AccountSwitchMode.SWITCH_ACCOUNT
        }
        setPref("mergePending", "true")
        setPref("pendingSwitchMode", mode.name)
        refreshStatus()
        done()
        sync()
    }

    /** Lineups stay in this browser as guest data. */
    fun signOut(done: () -> Unit) = act({}) {
        if (WebTeam.group != null) runCatching { WebTeam.leaveNow() }
        Supa.signOut()
        clearPrefs()
        conflicts = emptyList()
        syncStatus = SyncStatus()
        done()
    }

    /** Deletes screenshots, then the account and its rows. This browser's data stays. */
    fun deleteAccount(onError: (String) -> Unit, done: () -> Unit) = act(onError) {
        val uid = Supa.userId ?: return@act
        if (WebTeam.group != null) runCatching { WebTeam.leaveNow() }
        val list = Supa.storage("POST", "object/list/$BUCKET", """{"prefix":"$uid","limit":1000}""", mapOf("Content-Type" to "application/json")).text().await()
        val names = Json.parseToJsonElement(list).let { e ->
            (e as kotlinx.serialization.json.JsonArray).mapNotNull {
                (it as? kotlinx.serialization.json.JsonObject)?.get("name")?.let { n -> "$uid/" + n.toString().trim('"') }
            }
        }
        if (names.isNotEmpty()) {
            val body = buildJsonObject { put("prefixes", kotlinx.serialization.json.JsonArray(names.map { kotlinx.serialization.json.JsonPrimitive(it) })) }.toString()
            Supa.storage("DELETE", "object/$BUCKET", body, mapOf("Content-Type" to "application/json"))
        }
        Supa.rpc("delete_account")
        Supa.signOut()
        lastAccountId = null
        for (mapId in mapIds) localStorage.removeItem("sync_meta_$mapId")
        clearPrefs()
        conflicts = emptyList()
        syncStatus = SyncStatus()
        done()
    }

    fun sync() {
        if (email == null) return
        val mode = if (pref("mergePending") == "true") {
            pref("pendingSwitchMode")?.let { runCatching { AccountSwitchMode.valueOf(it) }.getOrNull() }
                ?: AccountSwitchMode.MERGE_GUEST
        } else {
            AccountSwitchMode.SAME_ACCOUNT
        }
        scope.launch {
            runCatching { runFullSync(mode) }.onFailure { console.warn("Sync:", it.toString()) }
        }
    }

    fun retrySync() = sync()

    fun resolveConflict(conflict: SyncConflict, resolution: SyncConflictResolution, onError: (String) -> Unit) {
        val now = Date.now().toLong()
        val resolved = runCatching {
            val state = readSyncState(conflict.mapId)
            val next = SyncEngine.resolveConflict(state, conflict, resolution, deviceId, now, Store::newId)
            localStore.writeMapData(
                conflict.mapId,
                SyncEngine.activeLineups(next.local),
                SyncEngine.activeFavourites(next.local),
            )
            writeSyncState(conflict.mapId, next)
            next
        }.getOrElse {
            onError(it.message ?: "Couldn't resolve conflict.")
            return
        }
        onDataChanged()
        refreshStatus(lastError = null)
        if (resolved.dirty && email != null) {
            scope.launch {
                runCatching { runMapSync(conflict.mapId) }.onFailure { console.warn("Sync:", it.toString()) }
            }
        }
    }

    private fun changed(mapId: String) {
        if (email == null) return
        val now = Date.now().toLong()
        runCatching {
            val updated = SyncEngine.recordLocalChanges(
                state = readSyncState(mapId),
                currentLineups = readLineupsOrThrow(mapId),
                currentFavourites = Store.favourites(mapId),
                deviceId = deviceId,
                nowMs = now,
            )
            writeSyncState(mapId, updated)
        }
        refreshStatus(lastError = null)
        scope.launch { runCatching { runMapSync(mapId) }.onFailure { console.warn("Sync:", it.toString()) } }
    }

    private suspend fun runFullSync(mode: AccountSwitchMode) {
        val uid = Supa.userId ?: return
        if (email == null) return
        locked {
            try {
                val summary = SyncRunner.syncAll(
                    accountId = uid,
                    deviceId = deviceId,
                    mapIds = mapIds,
                    store = localStore,
                    remote = createRemote(uid),
                    switchMode = mode,
                    nowMs = Date.now().toLong(),
                )
                lastAccountId = uid
                setPref("mergePending", null)
                setPref("pendingSwitchMode", null)
                setPref("lastSyncedAtMs", Date.now().toLong().toString())
                if (summary.localDataChanged) onDataChanged()
                refreshStatus(lastError = null)
            } catch (t: Throwable) {
                refreshStatus(lastError = friendlySyncError(t))
                throw t
            }
        }
    }

    private suspend fun runMapSync(mapId: String) {
        val uid = Supa.userId ?: return
        if (email == null) return
        if (pref("mergePending") == "true") {
            sync()
            return
        }
        locked {
            try {
                val (changed, _) = SyncRunner.syncMap(
                    accountId = uid,
                    deviceId = deviceId,
                    mapId = mapId,
                    store = localStore,
                    remote = createRemote(uid),
                    nowMs = Date.now().toLong(),
                )
                setPref("lastSyncedAtMs", Date.now().toLong().toString())
                if (changed) onDataChanged()
                refreshStatus(lastError = null)
            } catch (t: Throwable) {
                refreshStatus(lastError = friendlySyncError(t))
                throw t
            }
        }
    }

    private fun createRemote(uid: String): SyncRemote = object : SyncRemote {
        override suspend fun fetchAll(): Map<String, RemoteMapRow> {
            return try {
                json.decodeFromString(
                    ListSerializer(Row.serializer()),
                    Supa.select("$TABLE?select=map_id,lineups,favourites,sync_state,version,updated_at"),
                ).associate { it.mapId to it.toRemoteRow() }
            } catch (t: Throwable) {
                if (!isMissingMigrationSchemaError(t)) throw t
                json.decodeFromString(
                    ListSerializer(LegacyRow.serializer()),
                    Supa.select("$TABLE?select=map_id,lineups,favourites,updated_at"),
                ).associate { it.mapId to it.toRemoteRow() }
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
                val rpcText = Supa.rpc(
                    "sync_save_map",
                    buildJsonObject {
                        put("p_map_id", mapId)
                        put("p_expected_version", expectedVersion)
                        put("p_lineups", lineupsJson)
                        put("p_favourites", favText)
                        put("p_sync_state", syncStateJson)
                    },
                )
                val rpcRow = json.decodeFromString(ListSerializer(SyncSaveRpcRow.serializer()), rpcText).first()
                RemoteSaveResult(applied = rpcRow.applied, row = rpcRow.toRemoteRow())
            } catch (t: Throwable) {
                if (!isMissingMigrationSchemaError(t)) throw t
                val saved = json.decodeFromString(
                    ListSerializer(LegacyRow.serializer()),
                    Supa.upsert(
                        TABLE,
                        "user_id,map_id",
                        json.encodeToString(LegacyRow.serializer(), LegacyRow(mapId, lineupsJson, favText)),
                    ),
                ).first()
                RemoteSaveResult(applied = true, row = saved.toRemoteRow())
            }
        }

        override suspend fun uploadMedia(lineups: List<Lineup>) = uploadImages(uid, lineups)
        override suspend fun downloadMedia(lineups: List<Lineup>) = downloadImages(lineups)
    }

    private fun isMissingMigrationSchemaError(t: Throwable): Boolean {
        val m = t.message.orEmpty().lowercase()
        return ("sync_state" in m || "version" in m || "sync_save_map" in m) &&
            ("does not exist" in m || "could not find" in m || "pgrst" in m || "schema cache" in m)
    }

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

    private fun readLineupsOrThrow(mapId: String): List<Lineup> = when (val res = Store.loadLineups(mapId)) {
        is StoreLoadResult.Ok -> res.lineups
        is StoreLoadResult.Corrupted -> throw IllegalStateException("Local lineups for $mapId are corrupted: ${res.message}")
    }

    private fun readSyncState(mapId: String): LocalMapSyncState {
        val raw = localStorage.getItem("sync_meta_$mapId") ?: return LocalMapSyncState()
        return runCatching { json.decodeFromString(LocalMapSyncState.serializer(), raw) }
            .getOrDefault(LocalMapSyncState())
    }

    private fun writeSyncState(mapId: String, state: LocalMapSyncState) {
        localStorage.setItem("sync_meta_$mapId", json.encodeToString(LocalMapSyncState.serializer(), state))
    }

    private fun refreshStatus(lastError: String? = syncStatus.lastError) {
        val states = mapIds.associateWith { readSyncState(it) }
        val lastSynced = pref("lastSyncedAtMs")?.toLongOrNull()
        syncStatus = SyncEngine.computeStatus(
            signedIn = email != null,
            syncing = syncing,
            states = states,
            lastSyncedAtMs = lastSynced,
            lastError = lastError,
        )
        conflicts = states.values.flatMap { it.conflicts }
        onChange()
    }

    private fun decodeLineups(e: JsonElement): List<Lineup> = json.decodeFromJsonElement(lineupList, e)

    private fun decodeSyncSnapshot(e: JsonElement?): SyncSnapshot? =
        e?.let { runCatching { json.decodeFromJsonElement(SyncSnapshot.serializer(), it) }.getOrNull() }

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

    private fun clearPrefs() {
        val keys = (0 until localStorage.length).mapNotNull { localStorage.key(it) }.filter { it.startsWith("acct_") }
        keys.forEach { localStorage.removeItem(it) }
    }

    private suspend fun <T> locked(block: suspend () -> T): T {
        syncing = true; refreshStatus()
        try { return lock.withLock { block() } } finally { syncing = false; refreshStatus() }
    }

    private fun act(onError: (String) -> Unit, block: suspend () -> Unit) {
        if (busy) return
        busy = true; onChange()
        scope.launch {
            try { block() } catch (e: Throwable) { console.warn("Account:", e.toString()); onError(friendly(e)) } finally { busy = false; onChange() }
        }
    }

    private fun friendlySyncError(e: Throwable): String =
        if (e is ServerError) "Server error: ${e.message}" else e.message ?: "Offline or unreachable server."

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
