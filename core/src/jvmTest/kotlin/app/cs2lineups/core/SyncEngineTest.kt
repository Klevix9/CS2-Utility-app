package app.cs2lineups.core

import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun <T> runSync(block: suspend () -> T): T {
    var outcome: Result<T>? = null
    block.startCoroutine(object : Continuation<T> {
        override val context = EmptyCoroutineContext
        override fun resumeWith(result: Result<T>) {
            outcome = result
        }
    })
    return outcome!!.getOrThrow()
}

class SyncEngineTest {

    private fun lineup(id: String, title: String, aimDesc: String = "Top of box") = Lineup(
        id = id,
        title = title,
        grenade = Grenade.SMOKE,
        side = Side.T,
        from = WorldPos(-350.0, -820.0),
        fromName = "T spawn",
        target = WorldPos(-380.0, 1350.0),
        targetName = "Xbox",
        aim = Aim(aimDesc),
    )

    private class FakeCloudServer {
        val rowsByUser = mutableMapOf<String, MutableMap<String, RemoteMapRow>>()
        var failNetwork: Boolean = false
        var legacyMode: Boolean = false
        var beforeSaveHook: ((accountId: String, mapId: String) -> Unit)? = null

        fun remoteFor(accountId: String): SyncRemote = object : SyncRemote {
            override suspend fun fetchAll(): Map<String, RemoteMapRow> {
                if (failNetwork) throw RuntimeException("Offline")
                return rowsByUser[accountId]?.toMap().orEmpty()
            }

            override suspend fun saveMap(
                mapId: String,
                expectedVersion: Long,
                lineups: List<Lineup>,
                favourites: Set<String>,
                syncState: SyncSnapshot,
            ): RemoteSaveResult {
                if (failNetwork) throw RuntimeException("Offline")
                beforeSaveHook?.invoke(accountId, mapId)
                val userRows = rowsByUser.getOrPut(accountId) { mutableMapOf() }
                val existing = userRows[mapId]

                if (!legacyMode) {
                    val actualVersion = existing?.version ?: 0L
                    if (actualVersion != expectedVersion) {
                        val currentRow = existing ?: RemoteMapRow(mapId, emptyList(), emptySet(), SyncSnapshot(), 0L, null)
                        return RemoteSaveResult(applied = false, row = currentRow)
                    }
                }

                val nextVer = (existing?.version ?: 0L) + 1L
                val saved = RemoteMapRow(
                    mapId = mapId,
                    lineups = lineups,
                    favourites = favourites,
                    syncState = if (legacyMode) null else syncState,
                    version = nextVer,
                    updatedAt = "2026-12-12T12:00:0${nextVer}Z",
                )
                userRows[mapId] = saved
                return RemoteSaveResult(applied = true, row = saved)
            }
        }
    }

    private class FakeDevice(
        val deviceId: String,
        private val mapIds: List<String> = listOf("de_dust2"),
    ) : SyncLocalStore {
        val lineupsByMap = mutableMapOf<String, List<Lineup>>()
        val favsByMap = mutableMapOf<String, Set<String>>()
        val syncStates = mutableMapOf<String, LocalMapSyncState>()
        val switchBackups = mutableListOf<Triple<String, String?, List<Lineup>>>()
        private var seq = 0

        fun newId(): String = "user-$deviceId-${++seq}"

        override fun readLineups(mapId: String): List<Lineup> = lineupsByMap[mapId].orEmpty()
        override fun readFavourites(mapId: String): Set<String> = favsByMap[mapId].orEmpty()
        override fun writeMapData(mapId: String, lineups: List<Lineup>, favourites: Set<String>) {
            lineupsByMap[mapId] = lineups
            favsByMap[mapId] = favourites
        }
        override fun readSyncState(mapId: String): LocalMapSyncState = syncStates[mapId] ?: LocalMapSyncState()
        override fun writeSyncState(mapId: String, state: LocalMapSyncState) {
            syncStates[mapId] = state
        }
        override fun backupUnsyncedForAccountSwitch(
            mapId: String,
            previousAccountId: String?,
            lineups: List<Lineup>,
            favourites: Set<String>,
        ) {
            switchBackups += Triple(mapId, previousAccountId, lineups)
        }

        fun editLocally(mapId: String, nowMs: Long = 100L, transform: (List<Lineup>, Set<String>) -> Pair<List<Lineup>, Set<String>>) {
            val (nextL, nextF) = transform(readLineups(mapId), readFavourites(mapId))
            writeMapData(mapId, nextL, nextF)
            val recorded = SyncEngine.recordLocalChanges(readSyncState(mapId), nextL, nextF, deviceId, nowMs)
            writeSyncState(mapId, recorded)
        }

        fun sync(server: FakeCloudServer, accountId: String, switchMode: AccountSwitchMode = AccountSwitchMode.SAME_ACCOUNT, nowMs: Long = 200L): SyncRunSummary =
            runSync { SyncRunner.syncAll(accountId, deviceId, mapIds, this, server.remoteFor(accountId), switchMode, nowMs) }

        fun resolve(server: FakeCloudServer, accountId: String, conflict: SyncConflict, resolution: SyncConflictResolution, nowMs: Long = 300L): SyncRunSummary {
            val resolved = SyncEngine.resolveConflict(readSyncState(conflict.mapId), conflict, resolution, deviceId, nowMs, ::newId)
            writeMapData(conflict.mapId, SyncEngine.activeLineups(resolved.local), SyncEngine.activeFavourites(resolved.local))
            writeSyncState(conflict.mapId, resolved)
            return sync(server, accountId, AccountSwitchMode.SAME_ACCOUNT, nowMs)
        }
    }

    @Test
    fun `concurrent edits to unrelated lineups on separate devices survive without overwriting`() {
        val server = FakeCloudServer()
        val devA = FakeDevice("phone")
        val devB = FakeDevice("web")

        val l1 = lineup("user-1", "Xbox")
        val l2 = lineup("user-2", "CT mid")
        devA.writeMapData("de_dust2", listOf(l1, l2), emptySet())
        devA.sync(server, "acct-1", AccountSwitchMode.MERGE_GUEST)
        devB.sync(server, "acct-1", AccountSwitchMode.SAME_ACCOUNT)

        // Both go offline and edit different lineups + add new ones
        devA.editLocally("de_dust2") { ls, fs ->
            ls.map { if (it.id == "user-1") it.copy(title = "Xbox from phone") else it } + lineup("user-3", "Long") to fs
        }
        devB.editLocally("de_dust2") { ls, fs ->
            ls.map { if (it.id == "user-2") it.copy(title = "CT mid from web") else it } + lineup("user-4", "B doors") to fs
        }

        val resA = devA.sync(server, "acct-1")
        val resB = devB.sync(server, "acct-1")
        assertTrue(resA.conflicts.isEmpty())
        assertTrue(resB.conflicts.isEmpty())

        // Device A pulls Device B's concurrent changes
        devA.sync(server, "acct-1")

        val expectedTitles = mapOf(
            "user-1" to "Xbox from phone",
            "user-2" to "CT mid from web",
            "user-3" to "Long",
            "user-4" to "B doors",
        )
        assertEquals(expectedTitles, devA.readLineups("de_dust2").associate { it.id to it.title })
        assertEquals(expectedTitles, devB.readLineups("de_dust2").associate { it.id to it.title })
    }

    @Test
    fun `same-lineup concurrent edits raise explicit conflict and support all resolutions`() {
        val server = FakeCloudServer()
        val devA = FakeDevice("phone")
        val devB = FakeDevice("web")

        val original = lineup("user-1", "Xbox", "Left antenna")
        devA.writeMapData("de_dust2", listOf(original), emptySet())
        devA.sync(server, "acct-1", AccountSwitchMode.MERGE_GUEST)
        devB.sync(server, "acct-1", AccountSwitchMode.SAME_ACCOUNT)

        // Both edit user-1 differently offline
        devA.editLocally("de_dust2") { _, fs -> listOf(original.copy(title = "Phone title")) to fs }
        devB.editLocally("de_dust2") { _, fs -> listOf(original.copy(title = "Web title")) to fs }

        devA.sync(server, "acct-1")
        val conflictRun = devB.sync(server, "acct-1")
        assertEquals(1, conflictRun.conflicts.size)
        val conflict = conflictRun.conflicts.single()
        assertEquals(SyncConflictKind.EDIT_EDIT, conflict.kind)
        // Server still holds Phone title while unresolved
        assertEquals("Phone title", server.rowsByUser["acct-1"]!!["de_dust2"]!!.lineups.single().title)

        // Resolve with KEEP_BOTH -> keeps remote under original ID and saves local copy under fresh ID
        val afterKeepBoth = devB.resolve(server, "acct-1", conflict, SyncConflictResolution.KEEP_BOTH)
        assertTrue(afterKeepBoth.conflicts.isEmpty())
        devA.sync(server, "acct-1")

        val titlesA = devA.readLineups("de_dust2").map { it.title }.toSet()
        val titlesB = devB.readLineups("de_dust2").map { it.title }.toSet()
        assertEquals(setOf("Phone title", "Web title"), titlesA)
        assertEquals(titlesA, titlesB)

        // Identical concurrent edits converge with zero conflicts
        val shared = devA.readLineups("de_dust2").first { it.id == "user-1" }
        devA.editLocally("de_dust2") { ls, fs -> ls.map { if (it.id == "user-1") shared.copy(notes = "Same note") else it } to fs }
        devB.editLocally("de_dust2") { ls, fs -> ls.map { if (it.id == "user-1") shared.copy(notes = "Same note") else it } to fs }
        devA.sync(server, "acct-1")
        val identicalRes = devB.sync(server, "acct-1")
        assertTrue(identicalRes.conflicts.isEmpty())
    }

    @Test
    fun `deletion tombstones propagate and edit-delete conflicts require explicit choice`() {
        val server = FakeCloudServer()
        val devA = FakeDevice("phone")
        val devB = FakeDevice("web")

        val l1 = lineup("user-1", "Delete cleanly")
        val l2 = lineup("user-2", "Edit vs delete")
        val l3 = lineup("user-3", "Delete vs edit")
        devA.writeMapData("de_dust2", listOf(l1, l2, l3), emptySet())
        devA.sync(server, "acct-1", AccountSwitchMode.MERGE_GUEST)
        devB.sync(server, "acct-1", AccountSwitchMode.SAME_ACCOUNT)

        // Device A deletes l1 and l2, edits l3
        devA.editLocally("de_dust2") { _, fs -> listOf(l3.copy(title = "Edited l3 on A")) to fs }
        // Device B leaves l1 alone, edits l2, deletes l3
        devB.editLocally("de_dust2") { _, fs -> listOf(l1, l2.copy(title = "Edited l2 on B")) to fs }

        devA.sync(server, "acct-1")
        val resB = devB.sync(server, "acct-1")

        // l1 was cleanly deleted by tombstone (did not resurrect from B!)
        assertFalse(devB.readLineups("de_dust2").any { it.id == "user-1" })
        // l2 and l3 surfaced explicit edit/delete conflicts
        assertEquals(2, resB.conflicts.size)
        val c2 = resB.conflicts.first { it.lineupId == "user-2" }
        val c3 = resB.conflicts.first { it.lineupId == "user-3" }
        assertEquals(SyncConflictKind.LOCAL_EDIT_REMOTE_DELETE, c2.kind)
        assertEquals(SyncConflictKind.LOCAL_DELETE_REMOTE_EDIT, c3.kind)

        // Resolve c2 with KEEP_LOCAL (restores B's edit everywhere) and c3 with USE_REMOTE (restores A's edit)
        devB.resolve(server, "acct-1", c2, SyncConflictResolution.KEEP_LOCAL)
        val finalB = devB.resolve(server, "acct-1", c3, SyncConflictResolution.USE_REMOTE)
        assertTrue(finalB.conflicts.isEmpty())

        devA.sync(server, "acct-1")
        assertEquals(
            mapOf("user-2" to "Edited l2 on B", "user-3" to "Edited l3 on A"),
            devA.readLineups("de_dust2").associate { it.id to it.title },
        )
        assertEquals(
            devA.readLineups("de_dust2"),
            devB.readLineups("de_dust2"),
        )
    }

    @Test
    fun `favourites merge independently across devices`() {
        val server = FakeCloudServer()
        val devA = FakeDevice("phone")
        val devB = FakeDevice("web")

        devA.writeMapData("de_dust2", emptyList(), setOf("f1", "f2"))
        devA.sync(server, "acct-1", AccountSwitchMode.MERGE_GUEST)
        devB.sync(server, "acct-1", AccountSwitchMode.SAME_ACCOUNT)

        // A unstars f1 and stars f3; B unstars f2 and stars f4
        devA.editLocally("de_dust2") { ls, _ -> ls to setOf("f2", "f3") }
        devB.editLocally("de_dust2") { ls, _ -> ls to setOf("f1", "f4") }

        devA.sync(server, "acct-1")
        devB.sync(server, "acct-1")
        devA.sync(server, "acct-1")

        assertEquals(setOf("f3", "f4"), devA.readFavourites("de_dust2"))
        assertEquals(setOf("f3", "f4"), devB.readFavourites("de_dust2"))
    }

    @Test
    fun `cas retry recovers from concurrent server write during push`() {
        val server = FakeCloudServer()
        val devA = FakeDevice("phone")
        val devB = FakeDevice("web")

        val base = lineup("user-1", "Shared")
        devA.writeMapData("de_dust2", listOf(base), emptySet())
        devA.sync(server, "acct-1", AccountSwitchMode.MERGE_GUEST)
        devB.sync(server, "acct-1", AccountSwitchMode.SAME_ACCOUNT)

        devA.editLocally("de_dust2") { ls, fs -> ls + lineup("user-a", "Added by A") to fs }
        devB.editLocally("de_dust2") { ls, fs -> ls + lineup("user-b", "Added by B") to fs }

        // Simulate A winning the race right after B fetches and right before B calls saveMap
        var injected = false
        server.beforeSaveHook = { _, _ ->
            if (!injected) {
                injected = true
                val cur = server.rowsByUser["acct-1"]!!["de_dust2"]!!
                val snap = SyncEngine.normalizeRemote(cur).let { s ->
                    s.copy(lineups = s.lineups + ("user-a" to SyncLineupEntry("user-a", 1L, false, lineup("user-a", "Added by A"))))
                }
                server.rowsByUser["acct-1"]!!["de_dust2"] = cur.copy(
                    lineups = SyncEngine.activeLineups(snap),
                    syncState = snap,
                    version = cur.version + 1L,
                )
            }
        }

        val summary = devB.sync(server, "acct-1")
        assertTrue(summary.conflicts.isEmpty())
        assertEquals(setOf("user-1", "user-a", "user-b"), devB.readLineups("de_dust2").map { it.id }.toSet())
        assertEquals(
            setOf("user-1", "user-a", "user-b"),
            server.rowsByUser["acct-1"]!!["de_dust2"]!!.lineups.map { it.id }.toSet(),
        )
    }

    @Test
    fun `offline failure preserves dirty state and retry completes sync`() {
        val server = FakeCloudServer()
        val dev = FakeDevice("phone")
        dev.editLocally("de_dust2") { _, _ -> listOf(lineup("user-1", "Offline smoke")) to setOf("fav-1") }

        val pendingStatus = SyncEngine.computeStatus(true, false, dev.syncStates, null, null)
        assertEquals(SyncStateKind.PENDING, pendingStatus.kind)

        server.failNetwork = true
        assertFailsWith<RuntimeException> { dev.sync(server, "acct-1") }
        assertTrue(dev.readSyncState("de_dust2").dirty)

        val failedStatus = SyncEngine.computeStatus(true, false, dev.syncStates, null, "Offline")
        assertEquals(SyncStateKind.FAILED, failedStatus.kind)

        // Network recovers and user retries
        server.failNetwork = false
        dev.sync(server, "acct-1")
        assertFalse(dev.readSyncState("de_dust2").dirty)
        val syncedStatus = SyncEngine.computeStatus(true, false, dev.syncStates, 500L, null)
        assertEquals(SyncStateKind.SYNCED, syncedStatus.kind)
        assertEquals(listOf("user-1"), server.rowsByUser["acct-1"]!!["de_dust2"]!!.lineups.map { it.id })
    }

    @Test
    fun `backward compatibility migrates legacy rows and handles unmigrated servers`() {
        val server = FakeCloudServer()
        // Pre-existing row from older client (no syncState, version = 0)
        server.rowsByUser["acct-1"] = mutableMapOf(
            "de_dust2" to RemoteMapRow(
                mapId = "de_dust2",
                lineups = listOf(lineup("user-legacy", "Legacy cloud smoke")),
                favourites = setOf("d2-fav"),
                syncState = null,
                version = 0L,
            ),
        )

        val dev = FakeDevice("phone")
        dev.writeMapData("de_dust2", listOf(lineup("user-phone", "Phone smoke")), setOf("phone-fav"))
        val summary = dev.sync(server, "acct-1", AccountSwitchMode.MERGE_GUEST)

        assertTrue(summary.conflicts.isEmpty())
        assertEquals(setOf("user-legacy", "user-phone"), dev.readLineups("de_dust2").map { it.id }.toSet())
        assertEquals(setOf("d2-fav", "phone-fav"), dev.readFavourites("de_dust2"))

        // Older client directly mutates server row without updating sync_state
        val row = server.rowsByUser["acct-1"]!!["de_dust2"]!!
        server.rowsByUser["acct-1"]!!["de_dust2"] = row.copy(
            lineups = row.lineups + lineup("user-old-client", "From old client"),
            version = row.version + 1L,
        )
        dev.sync(server, "acct-1")
        assertTrue(dev.readLineups("de_dust2").any { it.id == "user-old-client" })

        // Unmigrated server fallback (legacyMode) still works
        server.legacyMode = true
        dev.editLocally("de_dust2") { ls, fs -> ls + lineup("user-new-on-old-srv", "Still works") to fs }
        dev.sync(server, "acct-1")
        assertTrue(server.rowsByUser["acct-1"]!!["de_dust2"]!!.lineups.any { it.id == "user-new-on-old-srv" })
    }

    @Test
    fun `account switching backs up unsynced previous account edits and prevents data leakage`() {
        val server = FakeCloudServer()
        server.rowsByUser["acct-b"] = mutableMapOf(
            "de_dust2" to RemoteMapRow(
                mapId = "de_dust2",
                lineups = listOf(lineup("user-b1", "Account B smoke")),
                favourites = setOf("b-fav"),
                version = 1L,
            ),
        )

        val dev = FakeDevice("shared-phone")
        // Signed in as Account A
        dev.writeMapData("de_dust2", listOf(lineup("user-a1", "Account A synced")), setOf("a-fav"))
        dev.sync(server, "acct-a", AccountSwitchMode.MERGE_GUEST)

        // Signed out, then made offline edit belonging to Account A
        dev.editLocally("de_dust2") { ls, fs -> ls + lineup("user-a-unsynced", "Unsynced A") to fs }

        // Sign in as Account B (SWITCH_ACCOUNT): must back up A's unsynced work and load ONLY B's data
        dev.sync(server, "acct-b", AccountSwitchMode.SWITCH_ACCOUNT)

        assertEquals(1, dev.switchBackups.size)
        assertEquals("acct-a", dev.switchBackups.single().second)
        assertEquals(setOf("user-a1", "user-a-unsynced"), dev.switchBackups.single().third.map { it.id }.toSet())

        // No Account A data leaked into Account B locally or remotely
        assertEquals(listOf("user-b1"), dev.readLineups("de_dust2").map { it.id })
        assertEquals(setOf("b-fav"), dev.readFavourites("de_dust2"))
        assertFalse(server.rowsByUser["acct-b"]!!["de_dust2"]!!.lineups.any { it.id.startsWith("user-a") })
    }
}
