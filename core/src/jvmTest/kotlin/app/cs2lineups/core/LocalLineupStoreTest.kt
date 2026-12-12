package app.cs2lineups.core

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LocalLineupStoreTest {
    private fun sampleLineup(id: String, title: String) = Lineup(
        id = id,
        title = title,
        grenade = Grenade.SMOKE,
        side = Side.T,
        from = WorldPos(-350.0, -820.0),
        fromName = "T spawn",
        target = WorldPos(-380.0, 1350.0),
        targetName = "Xbox",
        aim = Aim("Top of box"),
    )

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("cs2-store-test-").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `round trips atomic save and load`() = withTempDir { dir ->
        val file = File(dir, "lineups/de_dust2.json")
        val initial = listOf(sampleLineup("user-1", "Xbox smoke"))
        LocalLineupStore.save(file, initial)

        val loaded = assertIs<LocalLoadResult.Ok>(LocalLineupStore.load(file))
        assertEquals(initial, loaded.lineups)
        assertTrue(dir.resolve("lineups").listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `failed write mid-stream preserves previous valid file and cleans temp`() = withTempDir { dir ->
        val file = File(dir, "de_dust2.json")
        val original = listOf(sampleLineup("user-1", "Original smoke"))
        LocalLineupStore.save(file, original)
        val originalBytes = file.readBytes()

        assertFailsWith<IOException> {
            LocalLineupStore.writeBytesAtomicallyInternal(
                file = file,
                bytes = "new-content".toByteArray(),
                writeTemp = { tmp, _ ->
                    tmp.writeText("[{\"partial\":")
                    throw IOException("Simulated disk full")
                },
            )
        }

        assertEquals(originalBytes.toList(), file.readBytes().toList())
        val loaded = assertIs<LocalLoadResult.Ok>(LocalLineupStore.load(file))
        assertEquals(original, loaded.lineups)
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `failed atomic move preserves previous valid file and cleans temp`() = withTempDir { dir ->
        val file = File(dir, "de_dust2.json")
        val original = listOf(sampleLineup("user-1", "Original smoke"))
        LocalLineupStore.save(file, original)
        val originalBytes = file.readBytes()

        assertFailsWith<IOException> {
            LocalLineupStore.writeBytesAtomicallyInternal(
                file = file,
                bytes = "[{\"id\":\"user-2\"}]".toByteArray(),
                moveTemp = { _, _ -> throw IOException("Simulated rename failure") },
            )
        }

        assertEquals(originalBytes.toList(), file.readBytes().toList())
        val loaded = assertIs<LocalLoadResult.Ok>(LocalLineupStore.load(file))
        assertEquals(original, loaded.lineups)
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `corrupted file is reported as corrupted and never silently treated as empty`() = withTempDir { dir ->
        val cases = listOf(
            "truncated" to "[{\"id\": \"user-1\", \"title\":",
            "invalid json" to "not json at all",
            "wrong root type" to "{\"map\": \"de_dust2\"}",
        )
        for ((name, raw) in cases) {
            val file = File(dir, "$name.json")
            file.writeText(raw)
            val result = assertIs<LocalLoadResult.Corrupted>(LocalLineupStore.load(file))
            assertEquals(file, result.file)
            assertEquals(raw, file.readText())
        }
    }

    @Test
    fun `save refuses to overwrite existing corrupted file`() = withTempDir { dir ->
        val file = File(dir, "de_dust2.json")
        val corruptedRaw = "[{\"id\": \"user-1\", \"title\": \"Half written"
        file.writeText(corruptedRaw)

        assertFailsWith<CorruptedLineupStoreException> {
            LocalLineupStore.save(file, listOf(sampleLineup("user-2", "New")))
        }
        assertEquals(corruptedRaw, file.readText())
    }

    @Test
    fun `backupCorruptedAndReset preserves backup bytes and restores working store`() = withTempDir { dir ->
        val file = File(dir, "de_dust2.json")
        val corruptedRaw = "{corrupted-json"
        file.writeText(corruptedRaw)

        val backup = LocalLineupStore.backupCorruptedAndReset(file, timestamp = 12345L)
        assertTrue(backup.exists())
        assertEquals(corruptedRaw, backup.readText())

        val loaded = assertIs<LocalLoadResult.Ok>(LocalLineupStore.load(file))
        assertTrue(loaded.lineups.isEmpty())

        val next = listOf(sampleLineup("user-3", "Recovered"))
        LocalLineupStore.save(file, next)
        assertEquals(next, (LocalLineupStore.load(file) as LocalLoadResult.Ok).lineups)
    }

    @Test
    fun `orphan temp file does not interfere with loading intact destination`() = withTempDir { dir ->
        val file = File(dir, "de_dust2.json")
        val original = listOf(sampleLineup("user-1", "Intact"))
        LocalLineupStore.save(file, original)
        File(dir, ".de_dust2.json.orphan.tmp").writeText("garbage")

        val loaded = assertIs<LocalLoadResult.Ok>(LocalLineupStore.load(file))
        assertEquals(original, loaded.lineups)
    }
}
