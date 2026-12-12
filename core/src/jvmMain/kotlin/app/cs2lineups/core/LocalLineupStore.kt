package app.cs2lineups.core

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

sealed interface LocalLoadResult {
    data class Ok(val lineups: List<Lineup>) : LocalLoadResult
    data class Corrupted(val file: File, val message: String, val cause: Throwable? = null) : LocalLoadResult
}

class CorruptedLineupStoreException(
    val file: File,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Atomic file-based persistence for user lineups on JVM/Android.
 * Preserves previous valid files on write failures and refuses to silently overwrite corrupted files.
 */
object LocalLineupStore {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val listSerializer = ListSerializer(Lineup.serializer())

    fun load(file: File): LocalLoadResult {
        if (!file.exists()) return LocalLoadResult.Ok(emptyList())
        return try {
            val text = file.readText(Charsets.UTF_8)
            val decoded = json.decodeFromString(listSerializer, text)
            LocalLoadResult.Ok(decoded)
        } catch (t: Throwable) {
            val detail = t.message?.substringBefore('\n')?.take(160) ?: "Unreadable or malformed JSON."
            LocalLoadResult.Corrupted(file, "Saved lineups file is unreadable: $detail", t)
        }
    }

    fun save(
        file: File,
        lineups: List<Lineup>,
        allowOverwriteCorrupted: Boolean = false,
    ) {
        if (!allowOverwriteCorrupted && file.exists()) {
            when (val existing = load(file)) {
                is LocalLoadResult.Corrupted -> throw CorruptedLineupStoreException(
                    file = file,
                    message = "Refusing to overwrite corrupted file ${file.name}: ${existing.message}",
                    cause = existing.cause,
                )
                is LocalLoadResult.Ok -> Unit
            }
        }
        val bytes = json.encodeToString(listSerializer, lineups).toByteArray(Charsets.UTF_8)
        writeBytesAtomically(file, bytes)
    }

    fun writeBytesAtomically(file: File, bytes: ByteArray) {
        writeBytesAtomicallyInternal(file, bytes)
    }

    internal fun writeBytesAtomicallyInternal(
        file: File,
        bytes: ByteArray,
        writeTemp: (File, ByteArray) -> Unit = ::defaultWriteTemp,
        moveTemp: (File, File) -> Unit = ::defaultMoveTemp,
    ) {
        val parent = file.absoluteFile.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.exists()) {
            throw IOException("Couldn't create directory ${parent.path}")
        }
        val tmp = File(parent, ".${file.name}.${UUID.randomUUID()}.tmp")
        try {
            writeTemp(tmp, bytes)
            moveTemp(tmp, file)
        } catch (t: Throwable) {
            runCatching { if (tmp.exists()) tmp.delete() }
            throw t
        } finally {
            if (tmp.exists()) runCatching { tmp.delete() }
        }
    }

    /**
     * Saves an intact copy of the corrupted [file] next to it and resets [file] to an empty list.
     */
    fun backupCorruptedAndReset(file: File, timestamp: Long = System.currentTimeMillis()): File {
        val rawBytes = if (file.exists()) file.readBytes() else ByteArray(0)
        val parent = file.absoluteFile.parentFile
        val base = file.nameWithoutExtension.ifBlank { "lineups" }
        var backup = File(parent, "$base.corrupted-$timestamp.json")
        var suffix = 1
        while (backup.exists()) {
            backup = File(parent, "$base.corrupted-$timestamp-$suffix.json")
            suffix++
        }
        writeBytesAtomically(backup, rawBytes)
        writeBytesAtomically(file, "[]".toByteArray(Charsets.UTF_8))
        return backup
    }

    private fun defaultWriteTemp(tmp: File, bytes: ByteArray) {
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
    }

    private fun defaultMoveTemp(tmp: File, dest: File) {
        val src = tmp.toPath()
        val target = dest.toPath()
        try {
            Files.move(src, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(src, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
