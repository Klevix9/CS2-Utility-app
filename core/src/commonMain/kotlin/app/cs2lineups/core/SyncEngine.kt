package app.cs2lineups.core

import kotlinx.serialization.Serializable

/** Per-lineup revision entry stored inside [SyncSnapshot] (supports deletion tombstones). */
@Serializable
data class SyncLineupEntry(
    val id: String,
    val rev: Long,
    val deleted: Boolean = false,
    val lineup: Lineup? = null,
    val updatedAtMs: Long = 0L,
    val updatedBy: String = "",
)

/** Per-favourite revision entry so starring/unstarring merges independently from lineups. */
@Serializable
data class SyncFavouriteEntry(
    val starred: Boolean,
    val rev: Long,
    val updatedAtMs: Long = 0L,
    val updatedBy: String = "",
)

/** Versioned per-map sync state stored alongside `map_data` and locally per device. */
@Serializable
data class SyncSnapshot(
    val schemaVersion: Int = 1,
    val lineups: Map<String, SyncLineupEntry> = emptyMap(),
    val favourites: Map<String, SyncFavouriteEntry> = emptyMap(),
)

enum class SyncConflictKind {
    EDIT_EDIT,
    LOCAL_EDIT_REMOTE_DELETE,
    LOCAL_DELETE_REMOTE_EDIT,
}

enum class SyncConflictResolution {
    KEEP_LOCAL,
    USE_REMOTE,
    KEEP_BOTH,
}

@Serializable
data class SyncConflict(
    val mapId: String,
    val lineupId: String,
    val kind: SyncConflictKind,
    val base: Lineup? = null,
    val local: Lineup? = null,
    val remote: Lineup? = null,
    val localRev: Long = 0L,
    val remoteRev: Long = 0L,
    val remoteUpdatedAtMs: Long = 0L,
    val remoteUpdatedBy: String = "",
)

@Serializable
data class LocalMapSyncState(
    val accountId: String? = null,
    val serverVersion: Long = 0L,
    val serverUpdatedAt: String? = null,
    val base: SyncSnapshot = SyncSnapshot(),
    val local: SyncSnapshot = SyncSnapshot(),
    val conflicts: List<SyncConflict> = emptyList(),
    val dirty: Boolean = false,
)

enum class SyncStateKind {
    LOCAL_ONLY,
    PENDING,
    SYNCING,
    SYNCED,
    FAILED,
    CONFLICT,
}

data class SyncStatus(
    val kind: SyncStateKind = SyncStateKind.LOCAL_ONLY,
    val pendingMaps: Set<String> = emptySet(),
    val conflictCount: Int = 0,
    val lastSyncedAtMs: Long? = null,
    val lastError: String? = null,
)

enum class AccountSwitchMode {
    MERGE_GUEST,
    SAME_ACCOUNT,
    SWITCH_ACCOUNT,
}

data class RemoteMapRow(
    val mapId: String,
    val lineups: List<Lineup>,
    val favourites: Set<String>,
    val syncState: SyncSnapshot? = null,
    val version: Long = 0L,
    val updatedAt: String? = null,
)

data class RemoteSaveResult(
    val applied: Boolean,
    val row: RemoteMapRow,
)

data class MapMergeOutput(
    val activeLineups: List<Lineup>,
    val activeFavourites: Set<String>,
    val remoteActiveLineups: List<Lineup>,
    val remoteActiveFavourites: Set<String>,
    val remoteToPush: SyncSnapshot,
    val nextState: LocalMapSyncState,
    val needsPush: Boolean,
    val localDataChanged: Boolean,
)

/**
 * Conflict-safe 3-way sync engine with per-lineup revisions, deletion tombstones,
 * independent favourites merging, and backward compatibility with legacy rows.
 */
object SyncEngine {
    fun activeLineups(snapshot: SyncSnapshot): List<Lineup> =
        snapshot.lineups.values
            .asSequence()
            .filter { !it.deleted && it.lineup != null }
            .map { it.lineup!! }
            .sortedBy { it.id }
            .toList()

    fun activeFavourites(snapshot: SyncSnapshot): Set<String> =
        snapshot.favourites
            .filterValues { it.starred }
            .keys
            .sorted()
            .toSet()

    /**
     * Converts a server row into a normalized [SyncSnapshot].
     * Handles legacy rows without `sync_state` and reconciles edits made by older clients
     * that updated `lineups`/`favourites` directly without touching `sync_state`.
     */
    fun normalizeRemote(row: RemoteMapRow): SyncSnapshot {
        val raw = row.syncState
        if (raw == null || (raw.lineups.isEmpty() && raw.favourites.isEmpty())) {
            val lineups = row.lineups.associate { l ->
                l.id to SyncLineupEntry(id = l.id, rev = 1L, deleted = false, lineup = l)
            }
            val favs = row.favourites.associateWith {
                SyncFavouriteEntry(starred = true, rev = 1L)
            }
            return SyncSnapshot(schemaVersion = 1, lineups = lineups, favourites = favs)
        }

        val lineups = raw.lineups.toMutableMap()
        val rowLineupMap = row.lineups.associateBy { it.id }
        for ((id, l) in rowLineupMap) {
            val prev = lineups[id]
            if (prev == null || prev.deleted || prev.lineup != l) {
                lineups[id] = SyncLineupEntry(
                    id = id,
                    rev = maxOf((prev?.rev ?: 0L) + 1L, 1L),
                    deleted = false,
                    lineup = l,
                    updatedAtMs = prev?.updatedAtMs ?: 0L,
                    updatedBy = "legacy",
                )
            }
        }
        for ((id, prev) in raw.lineups) {
            if (!prev.deleted && id !in rowLineupMap) {
                lineups[id] = prev.copy(
                    rev = prev.rev + 1L,
                    deleted = true,
                    lineup = null,
                    updatedBy = "legacy",
                )
            }
        }

        val favs = raw.favourites.toMutableMap()
        for (id in row.favourites) {
            val prev = favs[id]
            if (prev == null || !prev.starred) {
                favs[id] = SyncFavouriteEntry(
                    starred = true,
                    rev = (prev?.rev ?: 0L) + 1L,
                    updatedAtMs = prev?.updatedAtMs ?: 0L,
                    updatedBy = "legacy",
                )
            }
        }
        for ((id, prev) in raw.favourites) {
            if (prev.starred && id !in row.favourites) {
                favs[id] = prev.copy(
                    starred = false,
                    rev = prev.rev + 1L,
                    updatedBy = "legacy",
                )
            }
        }

        return raw.copy(lineups = lineups, favourites = favs)
    }

    /**
     * Records changes made locally (additions, edits, deletions, favourite toggles) into [state.local]
     * using monotonic per-item revisions and deletion tombstones.
     */
    fun recordLocalChanges(
        state: LocalMapSyncState,
        currentLineups: List<Lineup>,
        currentFavourites: Set<String>,
        deviceId: String,
        nowMs: Long,
    ): LocalMapSyncState {
        val nextLineups = state.local.lineups.toMutableMap()
        val currentMap = currentLineups.associateBy { it.id }
        var changed = false

        for ((id, l) in currentMap) {
            val prev = nextLineups[id]
            if (prev == null || prev.deleted || prev.lineup != l) {
                nextLineups[id] = SyncLineupEntry(
                    id = id,
                    rev = (prev?.rev ?: 0L) + 1L,
                    deleted = false,
                    lineup = l,
                    updatedAtMs = nowMs,
                    updatedBy = deviceId,
                )
                changed = true
            }
        }

        for ((id, prev) in state.local.lineups) {
            if (!prev.deleted && id !in currentMap) {
                nextLineups[id] = SyncLineupEntry(
                    id = id,
                    rev = prev.rev + 1L,
                    deleted = true,
                    lineup = null,
                    updatedAtMs = nowMs,
                    updatedBy = deviceId,
                )
                changed = true
            }
        }

        val nextFavs = state.local.favourites.toMutableMap()
        for (id in currentFavourites) {
            val prev = nextFavs[id]
            if (prev == null || !prev.starred) {
                nextFavs[id] = SyncFavouriteEntry(
                    starred = true,
                    rev = (prev?.rev ?: 0L) + 1L,
                    updatedAtMs = nowMs,
                    updatedBy = deviceId,
                )
                changed = true
            }
        }
        for ((id, prev) in state.local.favourites) {
            if (prev.starred && id !in currentFavourites) {
                nextFavs[id] = SyncFavouriteEntry(
                    starred = false,
                    rev = prev.rev + 1L,
                    updatedAtMs = nowMs,
                    updatedBy = deviceId,
                )
                changed = true
            }
        }

        if (!changed) return state
        return state.copy(
            local = state.local.copy(lineups = nextLineups, favourites = nextFavs),
            dirty = true,
        )
    }

    /**
     * Performs a 3-way per-item merge between [state.base], [state.local], and [remoteRow].
     * Unrelated edits survive on both sides; same-lineup divergent edits or edit/delete pairs
     * produce explicit [SyncConflict] entries without clobbering either side.
     */
    fun mergeMap(
        mapId: String,
        state: LocalMapSyncState,
        remoteRow: RemoteMapRow?,
    ): MapMergeOutput {
        val base = state.base
        val local = state.local
        val remote = remoteRow?.let(::normalizeRemote) ?: SyncSnapshot()

        val nextLocalLineups = mutableMapOf<String, SyncLineupEntry>()
        val nextBaseLineups = mutableMapOf<String, SyncLineupEntry>()
        val pushLineups = mutableMapOf<String, SyncLineupEntry>()
        val newConflicts = mutableListOf<SyncConflict>()

        val allLineupIds = (base.lineups.keys + local.lineups.keys + remote.lineups.keys).sorted()
        for (id in allLineupIds) {
            val b = base.lineups[id]
            val l = local.lineups[id]
            val r = remote.lineups[id]

            val lChanged = !sameLineupContent(l, b)
            val rChanged = !sameLineupContent(r, b)

            when {
                !lChanged && !rChanged -> {
                    val chosen = b ?: l ?: r
                    if (chosen != null) {
                        nextLocalLineups[id] = chosen
                        nextBaseLineups[id] = chosen
                        if (r != null) pushLineups[id] = r
                    }
                }
                lChanged && !rChanged -> {
                    val entry = l!!
                    val adjusted = if (r != null && entry.rev <= r.rev) entry.copy(rev = r.rev + 1L) else entry
                    nextLocalLineups[id] = adjusted
                    if (b != null) nextBaseLineups[id] = b
                    pushLineups[id] = adjusted
                }
                !lChanged && rChanged -> {
                    val entry = r!!
                    nextLocalLineups[id] = entry
                    nextBaseLineups[id] = entry
                    pushLineups[id] = entry
                }
                else -> {
                    val le = l!!
                    val re = r!!
                    when {
                        le.deleted && re.deleted -> {
                            val converged = re.copy(rev = maxOf(le.rev, re.rev))
                            nextLocalLineups[id] = converged
                            nextBaseLineups[id] = converged
                            pushLineups[id] = converged
                        }
                        !le.deleted && !re.deleted && le.lineup == re.lineup -> {
                            val converged = le.copy(rev = maxOf(le.rev, re.rev))
                            nextLocalLineups[id] = converged
                            nextBaseLineups[id] = converged
                            pushLineups[id] = converged
                        }
                        else -> {
                            val kind = when {
                                !le.deleted && !re.deleted -> SyncConflictKind.EDIT_EDIT
                                !le.deleted && re.deleted -> SyncConflictKind.LOCAL_EDIT_REMOTE_DELETE
                                else -> SyncConflictKind.LOCAL_DELETE_REMOTE_EDIT
                            }
                            newConflicts += SyncConflict(
                                mapId = mapId,
                                lineupId = id,
                                kind = kind,
                                base = b?.takeIf { !it.deleted }?.lineup,
                                local = le.takeIf { !it.deleted }?.lineup,
                                remote = re.takeIf { !it.deleted }?.lineup,
                                localRev = le.rev,
                                remoteRev = re.rev,
                                remoteUpdatedAtMs = re.updatedAtMs,
                                remoteUpdatedBy = re.updatedBy,
                            )
                            // Keep local version visible locally and remote version intact on the server until resolved.
                            nextLocalLineups[id] = le
                            if (b != null) nextBaseLineups[id] = b
                            pushLineups[id] = re
                        }
                    }
                }
            }
        }

        val nextLocalFavs = mutableMapOf<String, SyncFavouriteEntry>()
        val nextBaseFavs = mutableMapOf<String, SyncFavouriteEntry>()
        val pushFavs = mutableMapOf<String, SyncFavouriteEntry>()

        val allFavIds = (base.favourites.keys + local.favourites.keys + remote.favourites.keys).sorted()
        for (id in allFavIds) {
            val b = base.favourites[id]
            val l = local.favourites[id]
            val r = remote.favourites[id]

            val lChanged = !sameFavState(l, b)
            val rChanged = !sameFavState(r, b)

            when {
                !lChanged && !rChanged -> {
                    val chosen = b ?: l ?: r
                    if (chosen != null) {
                        nextLocalFavs[id] = chosen
                        nextBaseFavs[id] = chosen
                        if (r != null) pushFavs[id] = r
                    }
                }
                lChanged && !rChanged -> {
                    val entry = l!!
                    val adjusted = if (r != null && entry.rev <= r.rev) entry.copy(rev = r.rev + 1L) else entry
                    nextLocalFavs[id] = adjusted
                    if (b != null) nextBaseFavs[id] = b
                    pushFavs[id] = adjusted
                }
                !lChanged && rChanged -> {
                    val entry = r!!
                    nextLocalFavs[id] = entry
                    nextBaseFavs[id] = entry
                    pushFavs[id] = entry
                }
                else -> {
                    val le = l!!
                    val re = r!!
                    val converged = if (le.starred == re.starred) {
                        le.copy(rev = maxOf(le.rev, re.rev))
                    } else {
                        // Deterministic commutative winner for concurrent opposite favourite toggles.
                        when {
                            le.rev != re.rev -> if (le.rev > re.rev) le else re
                            le.updatedAtMs != re.updatedAtMs -> if (le.updatedAtMs > re.updatedAtMs) le else re
                            le.starred -> le.copy(rev = maxOf(le.rev, re.rev) + 1L)
                            else -> re.copy(rev = maxOf(le.rev, re.rev) + 1L)
                        }
                    }
                    nextLocalFavs[id] = converged
                    nextBaseFavs[id] = converged
                    pushFavs[id] = converged
                }
            }
        }

        val nextLocal = SyncSnapshot(schemaVersion = 1, lineups = nextLocalLineups, favourites = nextLocalFavs)
        val nextBase = SyncSnapshot(schemaVersion = 1, lineups = nextBaseLineups, favourites = nextBaseFavs)
        val remoteToPush = SyncSnapshot(schemaVersion = 1, lineups = pushLineups, favourites = pushFavs)

        val activeLocalLineups = activeLineups(nextLocal)
        val activeLocalFavs = activeFavourites(nextLocal)
        val prevLocalLineups = activeLineups(state.local)
        val prevLocalFavs = activeFavourites(state.local)

        val remoteActiveLineups = activeLineups(remoteToPush)
        val remoteActiveFavs = activeFavourites(remoteToPush)

        val needsPush = when {
            remoteRow == null -> remoteToPush.lineups.isNotEmpty() || remoteToPush.favourites.isNotEmpty()
            else -> remoteToPush != remote || remoteRow.syncState == null
        }

        val nextState = state.copy(
            serverVersion = remoteRow?.version ?: state.serverVersion,
            serverUpdatedAt = remoteRow?.updatedAt ?: state.serverUpdatedAt,
            base = nextBase,
            local = nextLocal,
            conflicts = newConflicts,
        )

        return MapMergeOutput(
            activeLineups = activeLocalLineups,
            activeFavourites = activeLocalFavs,
            remoteActiveLineups = remoteActiveLineups,
            remoteActiveFavourites = remoteActiveFavs,
            remoteToPush = remoteToPush,
            nextState = nextState,
            needsPush = needsPush,
            localDataChanged = activeLocalLineups != prevLocalLineups || activeLocalFavs != prevLocalFavs,
        )
    }

    /**
     * Applies a user's explicit choice for [conflict] and marks the map dirty when local/both
     * requires pushing a new revision.
     */
    fun resolveConflict(
        state: LocalMapSyncState,
        conflict: SyncConflict,
        resolution: SyncConflictResolution,
        deviceId: String,
        nowMs: Long,
        newId: () -> String,
    ): LocalMapSyncState {
        val nextBaseLineups = state.base.lineups.toMutableMap()
        val nextLocalLineups = state.local.lineups.toMutableMap()
        val remoteEntry = SyncLineupEntry(
            id = conflict.lineupId,
            rev = conflict.remoteRev,
            deleted = (conflict.remote == null),
            lineup = conflict.remote,
            updatedAtMs = conflict.remoteUpdatedAtMs,
            updatedBy = conflict.remoteUpdatedBy,
        )

        var dirty = state.dirty
        when (resolution) {
            SyncConflictResolution.KEEP_LOCAL -> {
                nextBaseLineups[conflict.lineupId] = remoteEntry
                nextLocalLineups[conflict.lineupId] = SyncLineupEntry(
                    id = conflict.lineupId,
                    rev = maxOf(conflict.localRev, conflict.remoteRev) + 1L,
                    deleted = (conflict.local == null),
                    lineup = conflict.local,
                    updatedAtMs = nowMs,
                    updatedBy = deviceId,
                )
                dirty = true
            }
            SyncConflictResolution.USE_REMOTE -> {
                nextBaseLineups[conflict.lineupId] = remoteEntry
                nextLocalLineups[conflict.lineupId] = remoteEntry
            }
            SyncConflictResolution.KEEP_BOTH -> {
                nextBaseLineups[conflict.lineupId] = remoteEntry
                nextLocalLineups[conflict.lineupId] = remoteEntry
                val localLineup = conflict.local
                if (localLineup != null) {
                    val copyId = uniqueCopyId(nextLocalLineups.keys, newId)
                    nextLocalLineups[copyId] = SyncLineupEntry(
                        id = copyId,
                        rev = 1L,
                        deleted = false,
                        lineup = localLineup.copy(id = copyId, replaces = null),
                        updatedAtMs = nowMs,
                        updatedBy = deviceId,
                    )
                    dirty = true
                }
            }
        }

        return state.copy(
            base = state.base.copy(lineups = nextBaseLineups),
            local = state.local.copy(lineups = nextLocalLineups),
            conflicts = state.conflicts.filterNot { it.mapId == conflict.mapId && it.lineupId == conflict.lineupId },
            dirty = dirty,
        )
    }

    fun computeStatus(
        signedIn: Boolean,
        syncing: Boolean,
        states: Map<String, LocalMapSyncState>,
        lastSyncedAtMs: Long?,
        lastError: String?,
    ): SyncStatus {
        if (!signedIn) return SyncStatus(kind = SyncStateKind.LOCAL_ONLY)
        val pendingMaps = states.filterValues { it.dirty }.keys
        val conflictCount = states.values.sumOf { it.conflicts.size }
        val kind = when {
            syncing -> SyncStateKind.SYNCING
            conflictCount > 0 -> SyncStateKind.CONFLICT
            lastError != null -> SyncStateKind.FAILED
            pendingMaps.isNotEmpty() -> SyncStateKind.PENDING
            else -> SyncStateKind.SYNCED
        }
        return SyncStatus(
            kind = kind,
            pendingMaps = pendingMaps,
            conflictCount = conflictCount,
            lastSyncedAtMs = lastSyncedAtMs,
            lastError = lastError,
        )
    }

    private fun sameLineupContent(a: SyncLineupEntry?, b: SyncLineupEntry?): Boolean =
        when {
            a == null && b == null -> true
            a == null || b == null -> false
            else -> a.deleted == b.deleted && a.lineup == b.lineup
        }

    private fun sameFavState(a: SyncFavouriteEntry?, b: SyncFavouriteEntry?): Boolean =
        when {
            a == null && b == null -> true
            a == null -> !b!!.starred
            b == null -> !a.starred
            else -> a.starred == b.starred
        }

    private fun uniqueCopyId(existingIds: Set<String>, newId: () -> String): String {
        repeat(100) {
            val candidate = newId()
            if (candidate.isNotBlank() && candidate !in existingIds) return candidate
        }
        var n = 1
        while (true) {
            val candidate = "user-copy-$n"
            if (candidate !in existingIds) return candidate
            n++
        }
    }
}

interface SyncLocalStore {
    fun readLineups(mapId: String): List<Lineup>
    fun readFavourites(mapId: String): Set<String>
    fun writeMapData(mapId: String, lineups: List<Lineup>, favourites: Set<String>)
    fun readSyncState(mapId: String): LocalMapSyncState
    fun writeSyncState(mapId: String, state: LocalMapSyncState)
    fun backupUnsyncedForAccountSwitch(mapId: String, previousAccountId: String?, lineups: List<Lineup>, favourites: Set<String>)
}

interface SyncRemote {
    suspend fun fetchAll(): Map<String, RemoteMapRow>
    suspend fun saveMap(
        mapId: String,
        expectedVersion: Long,
        lineups: List<Lineup>,
        favourites: Set<String>,
        syncState: SyncSnapshot,
    ): RemoteSaveResult
    suspend fun uploadMedia(lineups: List<Lineup>) {}
    suspend fun downloadMedia(lineups: List<Lineup>) {}
}

data class SyncRunSummary(
    val localDataChanged: Boolean,
    val states: Map<String, LocalMapSyncState>,
    val conflicts: List<SyncConflict>,
)

/**
 * Coordinates multi-map and single-map sync with optimistic concurrency (CAS) retries,
 * media transfer, and safe account switching.
 */
object SyncRunner {
    private const val MAX_CAS_ATTEMPTS = 3

    suspend fun syncAll(
        accountId: String,
        deviceId: String,
        mapIds: List<String>,
        store: SyncLocalStore,
        remote: SyncRemote,
        switchMode: AccountSwitchMode,
        nowMs: Long,
    ): SyncRunSummary {
        val remoteRows = remote.fetchAll()
        var anyDataChanged = false
        val resultStates = linkedMapOf<String, LocalMapSyncState>()

        for (mapId in mapIds) {
            val remoteRow = remoteRows[mapId]
            if (switchMode == AccountSwitchMode.SWITCH_ACCOUNT) {
                val prevState = store.readSyncState(mapId)
                val currentLineups = store.readLineups(mapId)
                val currentFavs = store.readFavourites(mapId)
                val recorded = SyncEngine.recordLocalChanges(prevState, currentLineups, currentFavs, deviceId, nowMs)
                if (recorded.dirty || recorded.local.lineups.values.any { !it.deleted } || recorded.local.favourites.values.any { it.starred }) {
                    val hasUnsyncedDiff = recorded.dirty ||
                        SyncEngine.activeLineups(recorded.local) != SyncEngine.activeLineups(recorded.base) ||
                        SyncEngine.activeFavourites(recorded.local) != SyncEngine.activeFavourites(recorded.base)
                    if (hasUnsyncedDiff && (currentLineups.isNotEmpty() || currentFavs.isNotEmpty())) {
                        store.backupUnsyncedForAccountSwitch(mapId, prevState.accountId, currentLineups, currentFavs)
                    }
                }
                val remoteSnap = remoteRow?.let(SyncEngine::normalizeRemote) ?: SyncSnapshot()
                val nextLineups = SyncEngine.activeLineups(remoteSnap)
                val nextFavs = SyncEngine.activeFavourites(remoteSnap)
                if (nextLineups.isNotEmpty()) remote.downloadMedia(nextLineups)
                if (nextLineups != currentLineups || nextFavs != currentFavs) {
                    store.writeMapData(mapId, nextLineups, nextFavs)
                    anyDataChanged = true
                }
                val cleanState = LocalMapSyncState(
                    accountId = accountId,
                    serverVersion = remoteRow?.version ?: 0L,
                    serverUpdatedAt = remoteRow?.updatedAt,
                    base = remoteSnap,
                    local = remoteSnap,
                    conflicts = emptyList(),
                    dirty = false,
                )
                store.writeSyncState(mapId, cleanState)
                resultStates[mapId] = cleanState
            } else {
                val (changed, finalState) = syncOneMap(
                    accountId = accountId,
                    deviceId = deviceId,
                    mapId = mapId,
                    initialRemote = remoteRow,
                    store = store,
                    remote = remote,
                    nowMs = nowMs,
                )
                if (changed) anyDataChanged = true
                resultStates[mapId] = finalState
            }
        }

        val conflicts = resultStates.values.flatMap { it.conflicts }
        return SyncRunSummary(
            localDataChanged = anyDataChanged,
            states = resultStates,
            conflicts = conflicts,
        )
    }

    suspend fun syncMap(
        accountId: String,
        deviceId: String,
        mapId: String,
        store: SyncLocalStore,
        remote: SyncRemote,
        nowMs: Long,
    ): Pair<Boolean, LocalMapSyncState> {
        val remoteRow = remote.fetchAll()[mapId]
        return syncOneMap(accountId, deviceId, mapId, remoteRow, store, remote, nowMs)
    }

    private suspend fun syncOneMap(
        accountId: String,
        deviceId: String,
        mapId: String,
        initialRemote: RemoteMapRow?,
        store: SyncLocalStore,
        remote: SyncRemote,
        nowMs: Long,
    ): Pair<Boolean, LocalMapSyncState> {
        var state = SyncEngine.recordLocalChanges(
            state = store.readSyncState(mapId),
            currentLineups = store.readLineups(mapId),
            currentFavourites = store.readFavourites(mapId),
            deviceId = deviceId,
            nowMs = nowMs,
        )
        store.writeSyncState(mapId, state)

        var currentRemote = initialRemote
        var anyDataChanged = false

        for (attempt in 0 until MAX_CAS_ATTEMPTS) {
            val merge = SyncEngine.mergeMap(mapId, state, currentRemote)
            if (merge.localDataChanged) {
                if (merge.activeLineups.isNotEmpty()) remote.downloadMedia(merge.activeLineups)
                store.writeMapData(mapId, merge.activeLineups, merge.activeFavourites)
                anyDataChanged = true
            }

            if (!merge.needsPush) {
                val finalState = merge.nextState.copy(
                    accountId = accountId,
                    serverVersion = currentRemote?.version ?: 0L,
                    serverUpdatedAt = currentRemote?.updatedAt,
                    dirty = false,
                )
                store.writeSyncState(mapId, finalState)
                return anyDataChanged to finalState
            }

            if (merge.remoteActiveLineups.isNotEmpty()) {
                remote.uploadMedia(merge.remoteActiveLineups)
            }
            val saveRes = remote.saveMap(
                mapId = mapId,
                expectedVersion = currentRemote?.version ?: 0L,
                lineups = merge.remoteActiveLineups,
                favourites = merge.remoteActiveFavourites,
                syncState = merge.remoteToPush,
            )

            if (saveRes.applied) {
                val conflictedIds = merge.nextState.conflicts.mapTo(HashSet()) { it.lineupId }
                val updatedBaseLineups = merge.remoteToPush.lineups.toMutableMap()
                for (cid in conflictedIds) {
                    val prevBase = merge.nextState.base.lineups[cid]
                    if (prevBase != null) updatedBaseLineups[cid] = prevBase else updatedBaseLineups.remove(cid)
                }
                val finalState = merge.nextState.copy(
                    accountId = accountId,
                    serverVersion = saveRes.row.version,
                    serverUpdatedAt = saveRes.row.updatedAt,
                    base = merge.remoteToPush.copy(lineups = updatedBaseLineups),
                    dirty = false,
                )
                store.writeSyncState(mapId, finalState)
                return anyDataChanged to finalState
            }

            // CAS conflict: save the merged local state and retry against the fresh server row.
            state = merge.nextState.copy(
                accountId = accountId,
                serverVersion = saveRes.row.version,
                serverUpdatedAt = saveRes.row.updatedAt,
            )
            store.writeSyncState(mapId, state)
            currentRemote = saveRes.row
        }

        throw IllegalStateException("Concurrent update conflict on $mapId. Please retry sync.")
    }
}
