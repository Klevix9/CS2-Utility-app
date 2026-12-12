package app.cs2lineups.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.cs2lineups.LineupRepository
import app.cs2lineups.core.ArchiveImportPreview
import app.cs2lineups.core.ConflictResolution
import app.cs2lineups.core.ImportMapStatus
import app.cs2lineups.core.ImportOptions
import app.cs2lineups.core.ImportPreview
import app.cs2lineups.core.ParsedImportFile
import app.cs2lineups.core.ParsedPortableArchive

/**
 * Shows import validation results (map check, additions, updates, conflicts, rejected entries)
 * and requires explicit user confirmation before any data is written.
 */
@Composable
fun ImportPreviewDialog(
    parsed: ParsedImportFile,
    repo: LineupRepository,
    maps: List<Pair<String, String>>,
    onSwitchMap: (String) -> Unit,
    onConfirm: (targetMapId: String, options: ImportOptions) -> Unit,
    onDismiss: () -> Unit,
) {
    var targetMapId by remember(parsed, repo.map.id) { mutableStateOf(repo.map.id) }
    var confirmLegacyMap by remember(parsed) { mutableStateOf(false) }
    var conflictResolution by remember(parsed) { mutableStateOf(ConflictResolution.ABORT) }
    var skipRejected by remember(parsed) { mutableStateOf(false) }
    var mapMenuOpen by remember { mutableStateOf(false) }

    val previewResult = remember(parsed, targetMapId, confirmLegacyMap) {
        runCatching { repo.previewImport(parsed, targetMapId, confirmLegacyMap) }
    }
    val preview = previewResult.getOrNull()
    val previewError = previewResult.exceptionOrNull()?.message

    val options = ImportOptions(
        confirmLegacyMap = confirmLegacyMap,
        conflictResolution = conflictResolution,
        skipRejected = skipRejected,
    )

    val wrongMap = preview?.mapStatus as? ImportMapStatus.WrongMap
    val switchableMap = wrongMap?.takeIf { wm -> maps.any { it.first == wm.fileMapId } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import preview") },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (previewError != null) {
                    BannerBox(
                        text = previewError,
                        isError = true,
                    )
                } else if (preview != null) {
                    when (val status = preview.mapStatus) {
                        is ImportMapStatus.WrongMap -> {
                            BannerBox(text = status.message, isError = true)
                        }
                        ImportMapStatus.LegacyNeedsConfirmation,
                        ImportMapStatus.LegacyConfirmed -> {
                            BannerBox(
                                text = "This file has no map identifier (legacy format). Choose the destination map and confirm below.",
                                isError = false,
                            )
                            Box {
                                OutlinedButton(onClick = { mapMenuOpen = true }) {
                                    Text("Target map: ${preview.targetMapName}")
                                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                                }
                                DropdownMenu(expanded = mapMenuOpen, onDismissRequest = { mapMenuOpen = false }) {
                                    for ((id, name) in maps) {
                                        DropdownMenuItem(
                                            text = { Text(name) },
                                            onClick = {
                                                mapMenuOpen = false
                                                if (targetMapId != id) {
                                                    targetMapId = id
                                                    confirmLegacyMap = false
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                            CheckRow(
                                checked = confirmLegacyMap,
                                onCheckedChange = { confirmLegacyMap = it },
                                label = "I confirm these lineups belong to ${preview.targetMapName}",
                            )
                        }
                        ImportMapStatus.Matched -> {
                            Text(
                                "Target map: ${preview.targetMapName} (${preview.totalEntries} entries in file)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    if (preview.mapStatus !is ImportMapStatus.WrongMap) {
                        SummarySection(preview)

                        if (preview.conflicts.isNotEmpty()) {
                            HorizontalDivider()
                            Text(
                                "Conflicts (${preview.conflicts.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                            for (c in preview.conflicts) {
                                Text(
                                    "• ${c.incoming.title.ifBlank { c.incoming.id }}: ${c.reason}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Text(
                                "Choose how to handle conflicts:",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = conflictResolution == ConflictResolution.SKIP,
                                    onClick = { conflictResolution = ConflictResolution.SKIP },
                                    label = { Text("Skip conflicts") },
                                )
                                FilterChip(
                                    selected = conflictResolution == ConflictResolution.KEEP_BOTH,
                                    onClick = { conflictResolution = ConflictResolution.KEEP_BOTH },
                                    label = { Text("Import as new copies") },
                                )
                            }
                        }

                        if (preview.rejected.isNotEmpty()) {
                            HorizontalDivider()
                            Text(
                                "Rejected entries (${preview.rejected.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            for (r in preview.rejected) {
                                val label = r.title?.takeIf { it.isNotBlank() } ?: r.id?.takeIf { it.isNotBlank() } ?: "Entry #${r.index + 1}"
                                Text(
                                    "• $label: ${r.reason}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            val hasValidWork = preview.additions.isNotEmpty() || preview.updates.isNotEmpty() || preview.conflicts.isNotEmpty()
                            if (hasValidWork) {
                                CheckRow(
                                    checked = skipRejected,
                                    onCheckedChange = { skipRejected = it },
                                    label = "Skip ${preview.rejected.size} invalid entr${if (preview.rejected.size == 1) "y" else "ies"} and import the valid ones",
                                )
                            }
                        }

                        if (preview.additions.isNotEmpty()) {
                            HorizontalDivider()
                            Text(
                                "Additions (${preview.additions.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            for (a in preview.additions.take(12)) {
                                Text(
                                    "• ${a.lineup.title.ifBlank { a.lineup.id }} (${a.lineup.fromName} → ${a.lineup.targetName})",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (preview.additions.size > 12) {
                                Text(
                                    "…and ${preview.additions.size - 12} more",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        if (preview.updates.isNotEmpty()) {
                            HorizontalDivider()
                            Text(
                                "Updates (${preview.updates.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            for (u in preview.updates.take(12)) {
                                Text(
                                    "• ${u.updated.title.ifBlank { u.updated.id }}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (preview.updates.size > 12) {
                                Text(
                                    "…and ${preview.updates.size - 12} more",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        preview.blockingReason(options)?.let { reason ->
                            BannerBox(text = reason, isError = false)
                        }
                    }
                }
            }
        },
        confirmButton = {
            when {
                switchableMap != null -> {
                    Button(onClick = { onSwitchMap(switchableMap.fileMapId) }) {
                        Text("Switch to ${switchableMap.fileMapName}")
                    }
                }
                preview != null -> {
                    val enabled = preview.canApply(options) && preview.willImportCount(options) > 0
                    Button(
                        onClick = { onConfirm(targetMapId, options) },
                        enabled = enabled,
                    ) {
                        val count = preview.willImportCount(options)
                        Text(if (count > 0) "Import $count" else "Import")
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun ArchiveImportPreviewDialog(
    parsed: ParsedPortableArchive,
    repo: LineupRepository,
    maps: List<Pair<String, String>>,
    onSwitchMap: (String) -> Unit,
    onConfirm: (options: ImportOptions) -> Unit,
    onDismiss: () -> Unit,
) {
    var conflictResolution by remember(parsed) { mutableStateOf(ConflictResolution.ABORT) }
    var skipRejected by remember(parsed) { mutableStateOf(false) }

    val previewResult = remember(parsed, repo.map.id) {
        runCatching { repo.previewArchiveImport(parsed, repo.map.id) }
    }
    val archivePreview = previewResult.getOrNull()
    val previewError = previewResult.exceptionOrNull()?.message

    val options = ImportOptions(
        confirmLegacyMap = false,
        conflictResolution = conflictResolution,
        skipRejected = skipRejected,
    )

    val lineupPreview = archivePreview?.lineupPreview
    val wrongMap = lineupPreview?.mapStatus as? ImportMapStatus.WrongMap
    val switchableMap = wrongMap?.takeIf { wm -> maps.any { it.first == wm.fileMapId } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Backup import preview") },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (previewError != null) {
                    BannerBox(text = previewError, isError = true)
                } else if (archivePreview != null && lineupPreview != null) {
                    if (wrongMap != null) {
                        BannerBox(text = wrongMap.message, isError = true)
                    } else {
                        Text(
                            "Target map: ${lineupPreview.targetMapName} · Backup v${parsed.manifest.schemaVersion}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        SummarySection(lineupPreview)
                        ArchiveExtrasSummary(archivePreview)

                        if (archivePreview.missingMedia.isNotEmpty()) {
                            HorizontalDivider()
                            Text(
                                "Missing media (${archivePreview.missingMedia.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                            for (m in archivePreview.missingMedia.take(8)) {
                                Text("• ${m.lineupTitle} (${m.kind}): ${m.reason}", style = MaterialTheme.typography.bodySmall)
                            }
                            if (archivePreview.missingMedia.size > 8) {
                                Text(
                                    "…and ${archivePreview.missingMedia.size - 8} more",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        if (lineupPreview.conflicts.isNotEmpty()) {
                            HorizontalDivider()
                            Text(
                                "Conflicts (${lineupPreview.conflicts.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                            for (c in lineupPreview.conflicts) {
                                Text(
                                    "• ${c.incoming.title.ifBlank { c.incoming.id }}: ${c.reason}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = conflictResolution == ConflictResolution.SKIP,
                                    onClick = { conflictResolution = ConflictResolution.SKIP },
                                    label = { Text("Skip conflicts") },
                                )
                                FilterChip(
                                    selected = conflictResolution == ConflictResolution.KEEP_BOTH,
                                    onClick = { conflictResolution = ConflictResolution.KEEP_BOTH },
                                    label = { Text("Import as new copies") },
                                )
                            }
                        }

                        val totalRejected = lineupPreview.rejected.size + archivePreview.playlistPreview.rejected.size
                        if (totalRejected > 0) {
                            HorizontalDivider()
                            Text(
                                "Rejected entries ($totalRejected)",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            for (r in lineupPreview.rejected) {
                                val label = r.title?.takeIf { it.isNotBlank() } ?: r.id?.takeIf { it.isNotBlank() } ?: "Entry #${r.index + 1}"
                                Text("• $label: ${r.reason}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                            for (pr in archivePreview.playlistPreview.rejected) {
                                Text("• Playlist ${pr.name ?: pr.id ?: "#${pr.index + 1}"}: ${pr.reason}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                            val hasValidWork = lineupPreview.additions.isNotEmpty() ||
                                lineupPreview.updates.isNotEmpty() ||
                                lineupPreview.conflicts.isNotEmpty() ||
                                archivePreview.playlistPreview.additions.isNotEmpty() ||
                                archivePreview.playlistPreview.updates.isNotEmpty()
                            if (hasValidWork) {
                                CheckRow(
                                    checked = skipRejected,
                                    onCheckedChange = { skipRejected = it },
                                    label = "Skip $totalRejected invalid entr${if (totalRejected == 1) "y" else "ies"} and import valid ones",
                                )
                            }
                        }

                        if (archivePreview.playlistPreview.additions.isNotEmpty() || archivePreview.playlistPreview.updates.isNotEmpty()) {
                            HorizontalDivider()
                            Text(
                                "Playlists (add ${archivePreview.playlistPreview.additions.size}, update ${archivePreview.playlistPreview.updates.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            for (p in archivePreview.playlistPreview.additions.take(8)) {
                                Text("• + ${p.name} (${p.lineupIds.size} throws)", style = MaterialTheme.typography.bodySmall)
                            }
                            for (u in archivePreview.playlistPreview.updates.take(8)) {
                                Text("• Update ${u.updated.name} (${u.updated.lineupIds.size} throws)", style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        archivePreview.blockingReason(options)?.let { reason ->
                            BannerBox(text = reason, isError = false)
                        }
                    }
                }
            }
        },
        confirmButton = {
            when {
                switchableMap != null -> {
                    Button(onClick = { onSwitchMap(switchableMap.fileMapId) }) {
                        Text("Switch to ${switchableMap.fileMapName}")
                    }
                }
                archivePreview != null -> {
                    val count = archivePreview.willImportCount(options)
                    val enabled = archivePreview.canApply(options) && count > 0
                    Button(onClick = { onConfirm(options) }, enabled = enabled) {
                        Text(if (count > 0) "Import $count" else "Import")
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun ArchiveExtrasSummary(preview: ArchiveImportPreview) {
    val images = preview.mediaToImport.count { it.kind == "image" }
    val videos = preview.mediaToImport.count { it.kind == "video" }
    val pl = preview.playlistPreview
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            "Playlists: +${pl.additions.size} · Update ${pl.updates.size} · Unchanged ${pl.unchanged.size}" +
                if (pl.prunedLineupRefs > 0) " (${pl.prunedLineupRefs} missing refs pruned)" else "",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Media to import: $images screenshot${if (images == 1) "" else "s"}, $videos video${if (videos == 1) "" else "s"}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SummarySection(preview: ImportPreview) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            "Add: ${preview.additions.size} · Update: ${preview.updates.size} · Unchanged: ${preview.unchanged.size}",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
        )
        Text(
            "Conflicts: ${preview.conflicts.size} · Rejected: ${preview.rejected.size}",
            style = MaterialTheme.typography.bodySmall,
            color = if (preview.rejected.isNotEmpty() || preview.conflicts.isNotEmpty()) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Composable
private fun BannerBox(text: String, isError: Boolean) {
    val bg = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
    val fg = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = fg,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(10.dp),
    )
}

@Composable
private fun CheckRow(checked: Boolean, onCheckedChange: (Boolean) -> Unit, label: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
    }
}
