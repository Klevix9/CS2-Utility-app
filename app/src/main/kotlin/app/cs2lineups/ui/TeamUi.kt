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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.cs2lineups.LineupRepository
import app.cs2lineups.Team
import app.cs2lineups.core.CallRole
import app.cs2lineups.core.LayoutPhase
import app.cs2lineups.core.Playlist
import app.cs2lineups.core.TeamCall
import app.cs2lineups.core.TeamGroup
import app.cs2lineups.core.TeamLayouts
import app.cs2lineups.core.TeamPlan
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Create or join a group; in a group: share the code, see members, and (leader) call a layout. */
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
                        val plan = group.plan
                        if (plan != null) {
                            Text("Current layout: ${plan.name}", style = MaterialTheme.typography.titleMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onShowJob) { Text("Open layout") }
                                if (team.isLeader) CancelLayout(team, repo, ::act)
                            }
                        } else if (group.executeId != null && team.isLeader) {
                            CancelLayout(team, repo, ::act)
                        }
                        if (team.isLeader) {
                            LayoutPicker(team, repo) { call ->
                                act { team.callLayout(repo.map.id, call); onMessage("Sent ${call.name} to the team") }
                            }
                        } else if (plan == null) {
                            val leader = team.members.firstOrNull { it.userId == group.leaderId }?.name ?: "the leader"
                            Muted("Waiting for $leader to call a layout. It pops up here as soon as they do.")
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

@Composable
private fun CancelLayout(team: Team, repo: LineupRepository, act: (suspend () -> Unit) -> Unit) {
    OutlinedButton(enabled = !team.busy, onClick = { act { team.call(repo.map.id, null, emptyMap()) } }) { Text("Cancel layout") }
}

/** Leader: pick one of this map's executes or your playlists, set the timing, send it. */
@Composable
private fun LayoutPicker(team: Team, repo: LineupRepository, onSend: (TeamCall) -> Unit) {
    val all = repo.map.lineups + repo.userLineups
    val executes = repo.map.executes.filter { it.roles.size > 1 }
    val playlists = repo.playlists.filter { repo.resolve(it).isNotEmpty() }
    Text("Call a layout on ${repo.map.displayName}", style = MaterialTheme.typography.titleMedium)
    if (executes.isEmpty() && playlists.isEmpty()) {
        Muted("No team executes or playlists for this map yet. Make a playlist, or switch map from the main screen.")
        return
    }
    var pickedId by rememberSaveable { mutableStateOf<String?>(null) }
    var countdown by rememberSaveable { mutableIntStateOf(TeamLayouts.DEFAULT_COUNTDOWN) }
    fun send(call: TeamCall) {
        val timed = call.copy(countdown = countdown)
        onSend(timed.copy(countdown = TeamLayouts.safeCountdown(timed)))
    }
    for (e in executes) key(e.id) {
        PickRow(e.name, "${e.side.label} side · ${e.roles.size} roles" + (e.site?.let { " · $it site" } ?: ""), pickedId == e.id) {
            pickedId = if (pickedId == e.id) null else e.id
        }
        if (pickedId == e.id) {
            // Timing edits last until the execute is closed.
            var call by remember { mutableStateOf(TeamLayouts.fromExecute(e, all)) }
            CallEditor(
                call, countdown, enabled = !team.busy,
                onOffset = { id, off -> call = call.copy(roles = call.roles.map { if (it.id == id) it.copy(offset = off) else it }) },
                onCountdown = { countdown = it },
                onSend = { send(call) },
            )
        }
        HorizontalDivider()
    }
    if (playlists.isNotEmpty()) {
        Text("Your playlists", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        for (p in playlists) key(p.id) {
            val call = TeamLayouts.fromPlaylist(p, all)
            val id = "playlist:${p.id}"
            PickRow(p.name, "${call.roles.size} position" + if (call.roles.size == 1) "" else "s", pickedId == id) {
                pickedId = if (pickedId == id) null else id
            }
            if (pickedId == id) {
                CallEditor(
                    call, countdown, enabled = !team.busy,
                    onOffset = { roleId, off ->
                        // Saved with the playlist, so it keeps its timing next round. A recording
                        // takes over the offset of the placeholder it replaced.
                        val replaced = call.roles.firstOrNull { it.id == roleId }?.lineups?.firstOrNull()?.replaces
                        val offsets = (p.offsets - setOfNotNull(replaced) + (roleId to off)).filterValues { it != 0.0 }
                        repo.savePlaylist(p.copy(offsets = offsets))
                    },
                    onCountdown = { countdown = it },
                    onSend = { send(call) },
                )
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun PickRow(title: String, detail: String, open: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Muted(detail)
        }
        Text(if (open) "▴" else "▾")
    }
}

/** A layout's positions in order, each with its timing against the others, plus the countdown. */
@Composable
private fun CallEditor(
    call: TeamCall,
    countdown: Int,
    enabled: Boolean,
    onOffset: (String, Double) -> Unit,
    onCountdown: (Int) -> Unit,
    onSend: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for ((i, r) in call.roles.withIndex()) key(r.id) {
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                r.lineups.firstOrNull()?.let { Dot(it.grenade.color) }
                Text("${i + 1}. ${r.name}", modifier = Modifier.padding(start = 8.dp).weight(1f))
            }
            Stepper(
                TeamLayouts.offsetLabel(r.offset),
                canDown = r.offset > -MAX_OFFSET, canUp = r.offset < MAX_OFFSET,
                onDown = { onOffset(r.id, r.offset - TeamLayouts.OFFSET_STEP) },
                onUp = { onOffset(r.id, r.offset + TeamLayouts.OFFSET_STEP) },
            )
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Stepper(
            "Countdown: $countdown s",
            canDown = countdown > TeamLayouts.MIN_COUNTDOWN, canUp = countdown < TeamLayouts.MAX_COUNTDOWN,
            onDown = { onCountdown(countdown - 1) },
            onUp = { onCountdown(countdown + 1) },
        )
        Button(enabled = enabled && call.roles.isNotEmpty(), onClick = onSend) { Text("Send to team") }
    }
}

@Composable
private fun Stepper(label: String, canDown: Boolean, canUp: Boolean, onDown: () -> Unit, onUp: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(enabled = canDown, onClick = onDown) { Text("−", fontSize = 20.sp) }
        Text(label, textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 140.dp))
        TextButton(enabled = canUp, onClick = onUp) { Text("+", fontSize = 20.sp) }
    }
}

/** Furthest one position can be timed from the others, in seconds (keeps the spread inside the countdown). */
private const val MAX_OFFSET = 20.0
/** How long "THROW!" stays up after a position is due. */
private const val THROW_SHOW_MS = 2000L

/**
 * The layout panel every member gets: claim a position, wait for the leader's Start,
 * then count down to your throws. Driven by the group's phase on the server's clock.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeamPrompt(team: Team, repo: LineupRepository, onClose: () -> Unit, onOver: () -> Unit) {
    var now by remember { mutableLongStateOf(team.serverNowMs()) }
    LaunchedEffect(Unit) {
        while (true) { now = team.serverNowMs(); delay(200) }
    }
    val group = team.group
    val plan = group?.plan
    val me = team.myId
    val phase = team.layoutPhase(now)
    if (group == null || plan == null || me == null || phase == LayoutPhase.None) {
        // Nothing called any more (or an old-style call): nothing to show.
        LaunchedEffect(Unit) { team.markSeen(); onClose() }
        return
    }
    if (phase is LayoutPhase.Claiming && phase.over) LaunchedEffect(group.callSeq) { team.finishClaims() }
    if (phase is LayoutPhase.Running && phase.over) LaunchedEffect(group.goAt) {
        team.endLayout()
        team.markSeen()
        onOver()
    }
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    fun act(block: suspend () -> Unit) {
        error = null
        scope.launch { runCatching { block() }.onFailure { error = Team.friendly(it) } }
    }
    fun done() { team.markSeen(); onClose() }
    val leader = team.members.firstOrNull { it.userId == group.leaderId }?.name ?: "Leader"
    val mine = TeamLayouts.rolesOf(group, me)
    var details by rememberSaveable { mutableStateOf(true) }
    ModalBottomSheet(onDismissRequest = ::done, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${leader.uppercase()} CALLED", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.sp)
                Text(plan.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                when (phase) {
                    is LayoutPhase.Claiming -> ClaimPositions(team, group, plan, me, phase, ::act)
                    LayoutPhase.Ready -> ReadyPositions(team, group, plan, me, leader, mine, ::act)
                    is LayoutPhase.Running -> LayoutTimer(team, group, plan, mine, phase.goAtMs, now)
                    LayoutPhase.None -> {}
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (team.isLeader) {
                    TextButton(
                        enabled = !team.busy,
                        onClick = { act { team.call(group.mapId ?: repo.map.id, null, emptyMap()) } },
                    ) { Text("Cancel") }
                }
            }
            if (phase is LayoutPhase.Running && mine.isNotEmpty()) {
                TextButton(onClick = { details = !details }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(if (details) "Hide details" else "Show details")
                }
                if (details) {
                    val throws = mine.flatMap { it.lineups }.distinctBy { it.id }
                    HorizontalDivider(Modifier.padding(bottom = 12.dp))
                    // The player scrolls itself; a nested scroll needs a bounded height or Compose crashes.
                    Box(Modifier.heightIn(max = 640.dp)) {
                        PlaylistPlayer(Playlist("team-${group.callSeq}", "Your throws", throws.map { it.id }), throws, repo)
                    }
                }
            }
        }
    }
}

/** Claim window: tap a free position to take it, your own to let it go. */
@Composable
private fun ClaimPositions(
    team: Team,
    group: TeamGroup,
    plan: TeamCall,
    me: String,
    phase: LayoutPhase.Claiming,
    act: (suspend () -> Unit) -> Unit,
) {
    Text(
        if (phase.over) "Handing out positions…" else "Pick your position — ${phase.secondsLeft} s",
        style = MaterialTheme.typography.titleLarge,
    )
    for ((i, r) in plan.roles.withIndex()) key(r.id) {
        val holder = TeamLayouts.holder(group, r, team.members)
        val isMine = holder?.userId == me
        Row(
            Modifier.fillMaxWidth()
                .clickable(enabled = !phase.over && (holder == null || isMine)) { act { team.claim(if (isMine) null else r.id) } }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            r.lineups.firstOrNull()?.let { Dot(it.grenade.color) }
            Text("${i + 1}. ${r.name}", modifier = Modifier.padding(start = 8.dp).weight(1f))
            when {
                isMine -> Text("you", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                holder != null -> Text(holder.name, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> OutlinedButton(enabled = !phase.over, onClick = { act { team.claim(r.id) } }) { Text("Claim") }
            }
        }
    }
    Muted("Tap your position again to let it go. Free positions are handed out at random when time is up.")
}

/** Everyone has a position: who does what, and the leader's Start. */
@Composable
private fun ReadyPositions(
    team: Team,
    group: TeamGroup,
    plan: TeamCall,
    me: String,
    leader: String,
    mine: List<CallRole>,
    act: (suspend () -> Unit) -> Unit,
) {
    Text(
        if (mine.isEmpty()) "No util for you this time" else "Your position: " + mine.joinToString(" + ") { it.name },
        style = MaterialTheme.typography.titleLarge,
    )
    for ((i, r) in plan.roles.withIndex()) {
        val holder = TeamLayouts.holder(group, r, team.members)
        val who = when {
            holder == null -> "nobody"
            holder.userId == me -> "you"
            else -> holder.name
        }
        Muted("${i + 1}. ${r.name}: $who")
    }
    if (team.isLeader) {
        Button(
            enabled = !team.busy,
            onClick = { act { team.startLayout() } },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) { Text("Start", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
    } else {
        Muted("Waiting for $leader to start")
    }
}

/** Synced countdown to this player's next throw ("THROW!" when due); the team timer if they have none. */
@Composable
private fun LayoutTimer(team: Team, group: TeamGroup, plan: TeamCall, mine: List<CallRole>, goAtMs: Long, now: Long) {
    val dues = mine.map { it to TeamLayouts.dueMs(plan, it, goAtMs) }
    // Beep and buzz once per position as it comes due (not when the panel opens long after).
    val dueNow = dues.filter { (_, due) -> now >= due && now - due < THROW_SHOW_MS }.map { it.first.id }
    LaunchedEffect(dueNow) { for (id in dueNow) team.throwCue("${group.goAt}/$id") }
    val recent = dues.filter { (_, due) -> now >= due && now - due < THROW_SHOW_MS }.maxByOrNull { it.second }
    val upcoming = dues.filter { (_, due) -> now < due }.minByOrNull { it.second }
    val (label, secs) = when {
        mine.isEmpty() -> "Team timer" to TeamLayouts.secondsLeft(goAtMs, now)
        recent != null -> recent.first.name to 0
        upcoming != null -> upcoming.first.name to TeamLayouts.secondsLeft(upcoming.second, now)
        else -> dues.maxBy { it.second }.first.name to 0
    }
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (secs > 0) {
            Text("$secs", fontSize = 64.sp, fontWeight = FontWeight.Bold)
        } else {
            Text(if (mine.isEmpty()) "GO!" else "THROW!", fontSize = 48.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
        Text(label, style = MaterialTheme.typography.titleMedium)
        if (mine.size > 1) for ((r, due) in dues) {
            Muted(
                "${r.name}: " + when {
                    now < due -> "in ${TeamLayouts.secondsLeft(due, now)} s"
                    now - due < THROW_SHOW_MS -> "now"
                    else -> "done"
                },
            )
        }
    }
    if (mine.isEmpty()) Muted("No util for you this time. Play entry or hold your spot.")
}

@Composable
private fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
