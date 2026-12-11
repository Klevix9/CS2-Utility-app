package app.cs2lineups.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.cs2lineups.LineupRepository
import app.cs2lineups.Team
import app.cs2lineups.core.Execute
import app.cs2lineups.core.Playlist
import app.cs2lineups.core.TeamMember
import app.cs2lineups.core.TeamPlan
import app.cs2lineups.core.ThrowTiming
import app.cs2lineups.core.TimedThrow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Create or join a group; in a group: share the code, see members, and (leader) call an execute. */
@Composable
fun TeamScreen(team: Team, repo: LineupRepository, onShowJob: () -> Unit, onMessage: (String) -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    fun act(block: suspend () -> Unit) {
        scope.launch { runCatching { block() }.onFailure { onMessage(Team.friendly(it)) } }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onClose) { Text("←", fontSize = 24.sp) }
                Text("Team", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            }
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val group = team.group
                when {
                    !team.enabled -> Muted("Team play needs the online setup. This build has no server configured.")
                    group == null -> JoinOrCreate(team, ::act)
                    else -> {
                        GroupCode(group.code)
                        Members(team, ::act)
                        HorizontalDivider()
                        val current = repo.map.executes.firstOrNull { it.id == group.executeId }
                        if (group.executeId != null) {
                            Text(
                                "Current call: ${current?.name ?: group.executeId}",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onShowJob) { Text("Show my job") }
                                if (team.isLeader) {
                                    OutlinedButton(enabled = !team.busy, onClick = { act { team.startTimer() } }) { Text("Start timer") }
                                    OutlinedButton(
                                        enabled = !team.busy,
                                        onClick = { act { team.call(repo.map.id, null, emptyMap()) } },
                                    ) { Text("Clear call") }
                                }
                            }
                        }
                        if (team.isLeader) {
                            CallPicker(team, repo) { e, a ->
                                act { team.call(repo.map.id, e.id, a); onMessage("Sent ${e.name} to the team") }
                            }
                        } else if (group.executeId == null) {
                            val leader = team.members.firstOrNull { it.userId == group.leaderId }?.name ?: "the leader"
                            Muted("Waiting for $leader to call an execute. Your job pops up here as soon as they do.")
                        }
                        HorizontalDivider()
                        OutlinedButton(enabled = !team.busy, onClick = { act { team.leave() } }) { Text("Leave group") }
                    }
                }
            }
        }
    }
}

@Composable
private fun JoinOrCreate(team: Team, act: (suspend () -> Unit) -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    val nameOk = TeamPlan.cleanName(team.nickname).isNotEmpty()
    Muted(
        "Play as a team: one player creates a group and shares the code. When the leader calls an execute, " +
            "everyone's phone shows where to go and what to throw.",
    )
    OutlinedTextField(
        team.nickname, { team.changeNickname(it.take(TeamPlan.MAX_NAME)) },
        label = { Text("Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    Button(enabled = nameOk && !team.busy, onClick = { act { team.create() } }) { Text("Create a group") }
    HorizontalDivider()
    Text("Or join one", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(
        code, { code = it.uppercase().take(8) },
        label = { Text("Group code") }, singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
        modifier = Modifier.fillMaxWidth(),
    )
    val normalised = TeamPlan.normaliseCode(code)
    Button(enabled = nameOk && normalised != null && !team.busy, onClick = { act { team.join(normalised!!) } }) { Text("Join") }
    if (!nameOk) Muted("Enter your name first.")
}

@Composable
private fun GroupCode(code: String) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    Column(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium)
            .padding(16.dp),
    ) {
        Text("GROUP CODE", style = MaterialTheme.typography.labelSmall, letterSpacing = 1.5.sp)
        Text(code, fontFamily = FontFamily.Monospace, fontSize = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { clipboard.setText(AnnotatedString(code)) }) { Text("Copy") }
            TextButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "Join my CS2 Utility team: open Team in the app and enter $code")
                context.startActivity(Intent.createChooser(send, null))
            }) { Text("Share") }
        }
    }
}

@Composable
private fun Members(team: Team, act: (suspend () -> Unit) -> Unit) {
    val group = team.group ?: return
    Text("Players (${team.members.size}/${TeamPlan.MAX_MEMBERS})", style = MaterialTheme.typography.titleMedium)
    for (m in team.members) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val tags = listOfNotNull("leader".takeIf { m.userId == group.leaderId }, "you".takeIf { m.userId == team.myId })
        Text(m.name + if (tags.isEmpty()) "" else "  ·  " + tags.joinToString(", "), modifier = Modifier.weight(1f))
        if (team.isLeader && m.userId != team.myId) {
            TextButton(enabled = !team.busy, onClick = { act { team.kick(m.userId) } }) { Text("Remove") }
        }
    }
}

/** Leader: pick one of this map's executes, check who does what, send it. */
@Composable
private fun CallPicker(team: Team, repo: LineupRepository, onSend: (Execute, Map<String, String>) -> Unit) {
    val executes = repo.map.executes.filter { it.roles.size > 1 }
    Text("Call an execute on ${repo.map.displayName}", style = MaterialTheme.typography.titleMedium)
    if (executes.isEmpty()) {
        Muted("No team executes for this map yet. Switch map from the main screen to see others.")
        return
    }
    var pickedId by rememberSaveable { mutableStateOf<String?>(null) }
    for (e in executes) {
        Row(
            Modifier.fillMaxWidth().clickable { pickedId = if (pickedId == e.id) null else e.id }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(e.name, fontWeight = FontWeight.SemiBold)
                Muted("${e.side.label} side · ${e.roles.size} roles" + (e.site?.let { " · $it site" } ?: ""))
            }
            Text(if (pickedId == e.id) "▴" else "▾")
        }
        if (pickedId == e.id) {
            // Re-run auto assignment when the team changes; edits stick until then.
            var assignments by remember(e.id, team.members) { mutableStateOf(TeamPlan.autoAssign(e, team.members)) }
            for (r in e.roles) RoleRow(r.name, team.members, assignments[r.id]) { uid -> assignments = assignments + (r.id to uid) }
            Button(enabled = !team.busy && team.members.isNotEmpty(), onClick = { onSend(e, assignments) }) { Text("Send to team") }
        }
        HorizontalDivider()
    }
}

@Composable
private fun RoleRow(role: String, members: List<TeamMember>, holder: String?, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(role, modifier = Modifier.weight(1f))
        Box {
            TextButton(onClick = { open = true }) { Text((members.firstOrNull { it.userId == holder }?.name ?: "Nobody") + " ▾") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for (m in members) DropdownMenuItem(text = { Text(m.name) }, onClick = { open = false; onPick(m.userId) })
            }
        }
    }
}

/** The pop-up every member gets when the leader calls: their role, where to start, then their throws. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeamPrompt(team: Team, repo: LineupRepository, onClose: () -> Unit) {
    val group = team.group ?: return
    val me = team.myId ?: return
    val task = TeamPlan.taskFor(group, repo.map.executes, repo.map.lineups + repo.userLineups, me)
    fun done() { team.markSeen(); onClose() }
    ModalBottomSheet(onDismissRequest = ::done, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val leader = team.members.firstOrNull { it.userId == group.leaderId }?.name ?: "Leader"
                Text("${leader.uppercase()} CALLED", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.sp)
                if (task == null) {
                    Text("An execute this app version doesn't have", style = MaterialTheme.typography.headlineSmall)
                    Muted("Update the app, or check you're on the same map as your leader.")
                } else {
                    Text(task.execute.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    if (task.roles.isEmpty()) {
                        Text("No utility for you this time. Play entry or hold your spot.", style = MaterialTheme.typography.titleMedium)
                    } else {
                        Text("Your job: " + task.roles.joinToString(" + ") { it.name }, style = MaterialTheme.typography.titleLarge)
                        task.roles.mapNotNull { it.startName }.distinct().takeIf { it.isNotEmpty() }?.let {
                            Text("Go to: " + it.joinToString(", "), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    for (r in task.execute.roles) {
                        val who = team.members.firstOrNull { it.userId == group.assignments[r.id] }?.name ?: "nobody"
                        Muted("${r.name}: $who")
                    }
                }
                if (task != null && task.timed.isNotEmpty()) TimerPanel(team, task.timed)
                if (team.isLeader && task != null) {
                    val scope = rememberCoroutineScope()
                    OutlinedButton(
                        enabled = !team.busy,
                        onClick = { scope.launch { runCatching { team.startTimer() } } },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (team.goAtMs == null) "Start team timer (GO in ${TeamPlan.GO_DELAY_SECONDS} s)" else "Restart team timer") }
                }
                Button(onClick = ::done, modifier = Modifier.fillMaxWidth()) { Text("Got it") }
            }
            if (task != null && task.throws.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                // The player scrolls itself; a nested scroll needs a bounded height or Compose crashes.
                Box(Modifier.heightIn(max = 640.dp)) {
                    PlaylistPlayer(Playlist("team-${group.callSeq}", "Your throws", task.throws.map { it.id }), task.throws, repo)
                }
            }
        }
    }
}

/** Team timer: "GO in 3", then each of this player's throws counts down and buzzes when due. */
@Composable
private fun TimerPanel(team: Team, timed: List<TimedThrow>) {
    val goAt = team.goAtMs ?: return
    var now by remember { mutableLongStateOf(team.serverNowMs()) }
    LaunchedEffect(goAt) {
        while (true) { now = team.serverNowMs(); delay(200) }
    }
    val goIn = ((goAt - now + 999) / 1000).toInt()
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(if (goIn > 0) "GO in $goIn" else "GO!", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        for (t in timed) key(t.lineup.id) {
            val timing = TeamPlan.timing(t, goAt, now)
            val due = timing == ThrowTiming.Now
            LaunchedEffect(due) { if (due) team.buzzThrow() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(t.lineup.grenade.color)
                Text(t.lineup.title, modifier = Modifier.padding(start = 8.dp).weight(1f))
                Text(
                    when (timing) {
                        is ThrowTiming.Wait -> "in ${timing.secondsLeft} s"
                        ThrowTiming.Now -> "THROW NOW"
                        ThrowTiming.Past -> "done"
                        ThrowTiming.Untimed -> "when ready"
                    },
                    fontWeight = if (due) FontWeight.Bold else FontWeight.Normal,
                    color = if (due) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = if (due) 20.sp else 14.sp,
                )
            }
            t.waitFor?.let { Muted("Wait for $it first") }
        }
    }
}

@Composable
private fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
