package app.cs2lineups.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.cs2lineups.LineupRepository
import app.cs2lineups.core.ExecutePlan
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.Playlist
import app.cs2lineups.core.Playlists

/** "Add to playlist" in a lineup's detail sheet: tick existing playlists or start a new one. */
@Composable
internal fun PlaylistButton(
    l: Lineup,
    playlists: List<Playlist>,
    onToggleIn: (Playlist) -> Unit,
    onNew: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val count = playlists.count { Playlists.contains(it, l) }
    Box {
        OutlinedButton(onClick = { if (playlists.isEmpty()) onNew() else open = true }) {
            if (count == 0) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Add to playlist", modifier = Modifier.padding(start = 6.dp))
            } else {
                Text("In $count playlist${if (count == 1) "" else "s"}")
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (p in playlists) DropdownMenuItem(
                text = { Text(p.name) },
                trailingIcon = { Checkbox(checked = Playlists.contains(p, l), onCheckedChange = null) },
                onClick = { onToggleIn(p) },
            )
            HorizontalDivider()
            DropdownMenuItem(text = { Text("New playlist…") }, onClick = { open = false; onNew() })
        }
    }
}

/** Name a playlist; when [choices] is non-empty, also pick which throws go in it. */
@Composable
private fun PlaylistDialog(
    title: String,
    initialName: String,
    choices: List<Lineup>,
    onConfirm: (name: String, ids: List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    // Only the opened throw starts ticked: spawn spots can have many neighbours.
    var picked by rememberSaveable { mutableStateOf(choices.take(1).map { it.id }) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (choices.size > 1) {
                    Text(
                        "Throws from this spot",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    for (c in choices) Row(
                        Modifier.fillMaxWidth().clickable { picked = if (c.id in picked) picked - c.id else picked + c.id },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = c.id in picked, onCheckedChange = null, modifier = Modifier.padding(8.dp))
                        Dot(c.grenade.color)
                        Text(c.title, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && (choices.isEmpty() || picked.isNotEmpty()),
                // Keep the order the throws are listed in, not the order they were ticked.
                onClick = { onConfirm(name.trim(), choices.map { it.id }.filter { it in picked }) },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Everything playlist-related that opens over the main screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaylistSheets(
    repo: LineupRepository,
    listOpen: Boolean,
    onCloseList: () -> Unit,
    playingId: String?,
    onPlay: (String?) -> Unit,
    creatingFrom: Lineup?,
    onCreated: (Playlist) -> Unit,
    onCancelCreate: () -> Unit,
) {
    creatingFrom?.let { first ->
        PlaylistDialog(
            title = "New playlist",
            initialName = first.fromName.ifBlank { first.title },
            choices = listOf(first) + Playlists.sameSpot(first, repo.allLineups),
            onConfirm = { name, ids ->
                val p = Playlist(repo.newPlaylistId(), name, ids)
                repo.savePlaylist(p)
                onCreated(p)
            },
            onDismiss = onCancelCreate,
        )
    }

    if (listOpen) {
        var renaming by remember { mutableStateOf<Playlist?>(null) }
        var expandedId by rememberSaveable { mutableStateOf<String?>(null) }
        var confirmDeleteId by remember { mutableStateOf<String?>(null) }
        ModalBottomSheet(onDismissRequest = onCloseList) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Playlists", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                if (repo.playlists.isEmpty()) {
                    Text(
                        "No playlists yet. Open a lineup and tap Add to playlist. Throws from the same spot are suggested for you.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                for (p in repo.playlists) {
                    val throws = repo.resolve(p)
                    Row(
                        Modifier.fillMaxWidth().clickable { expandedId = if (expandedId == p.id) null else p.id },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${throws.size} throw${if (throws.size == 1) "" else "s"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(enabled = throws.isNotEmpty(), onClick = { onCloseList(); onPlay(p.id) }) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("Play", modifier = Modifier.padding(start = 4.dp))
                        }
                    }
                    if (expandedId == p.id) {
                        for (t in throws) Row(verticalAlignment = Alignment.CenterVertically) {
                            Dot(t.grenade.color)
                            Text(t.title, modifier = Modifier.padding(start = 8.dp).weight(1f))
                            TextButton(onClick = { repo.savePlaylist(Playlists.without(p, t)) }) { Text("Remove") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { renaming = p }) { Text("Rename") }
                            if (confirmDeleteId == p.id) {
                                OutlinedButton(onClick = { repo.deletePlaylist(p); expandedId = null; confirmDeleteId = null }) { Text("Really delete?") }
                            } else {
                                TextButton(onClick = { confirmDeleteId = p.id }) { Text("Delete playlist") }
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
        renaming?.let { p ->
            PlaylistDialog(
                title = "Rename playlist",
                initialName = p.name,
                choices = emptyList(),
                onConfirm = { name, _ -> repo.savePlaylist(p.copy(name = name)); renaming = null },
                onDismiss = { renaming = null },
            )
        }
    }

    val playing = playingId?.let { id -> repo.playlists.firstOrNull { it.id == id } }
    if (playing != null) {
        ModalBottomSheet(
            onDismissRequest = { onPlay(null) },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            PlaylistPlayer(playing, repo.resolve(playing), repo)
        }
    }
}

/** Shows a playlist's throws one after another, or side by side, per the player's setting. */
@Composable
internal fun PlaylistPlayer(p: Playlist, throws: List<Lineup>, repo: LineupRepository) {
    var index by rememberSaveable(p.id) { mutableStateOf(0) }
    var stepping by rememberSaveable(p.id) { mutableStateOf(false) }
    if (stepping && throws.isNotEmpty()) {
        StepPlayer(
            key = p.id,
            title = p.name,
            buy = null,
            steps = remember(throws) { ExecutePlan.steps(throws, repo.map.radar) },
            repo = repo,
            onDone = { stepping = false },
        )
        return
    }
    val i = index.coerceIn(0, (throws.size - 1).coerceAtLeast(0))
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(p.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            FilterChip(
                selected = repo.playlistSideBySide,
                onClick = { repo.changePlaylistSideBySide(!repo.playlistSideBySide) },
                label = { Text("Side by side") },
            )
        }
        if (throws.isEmpty()) {
            Text("This playlist has no throws left.", modifier = Modifier.padding(20.dp))
            return@Column
        }
        Button(onClick = { stepping = true }, modifier = Modifier.padding(horizontal = 20.dp).padding(top = 8.dp)) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("Play step by step", modifier = Modifier.padding(start = 6.dp))
        }
        if (repo.playlistSideBySide) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Two or three fit on a tablet/landscape; on a portrait phone, swipe between cards.
                val cardWidth = if (maxWidth >= 600.dp) (maxWidth - 40.dp) / minOf(throws.size, 3) - 12.dp else 300.dp
                LazyRow(
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(throws, key = { it.id }) { t ->
                        Column(Modifier.width(cardWidth).padding(top = 12.dp)) {
                            ThrowCard(throws.indexOf(t), throws.size, t, repo)
                        }
                    }
                }
            }
        } else {
            Column(Modifier.padding(horizontal = 20.dp)) {
                ThrowCard(i, throws.size, throws[i], repo)
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    OutlinedButton(enabled = i > 0, onClick = { index = i - 1 }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null)
                        Text("Previous")
                    }
                    OutlinedButton(enabled = i < throws.size - 1, onClick = { index = i + 1 }) {
                        Text("Next")
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                }
            }
        }
    }
}

@Composable
private fun ThrowCard(i: Int, n: Int, t: Lineup, repo: LineupRepository) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(t.grenade.color)
            Text(
                "${i + 1} / $n · ${t.grenade.label.uppercase()}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        Text(t.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text("From ${t.fromName} to ${t.targetName}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        ThrowInstructions(t, repo)
    }
}
