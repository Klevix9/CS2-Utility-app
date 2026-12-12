package app.cs2lineups.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.cs2lineups.LineupRepository
import app.cs2lineups.Team
import app.cs2lineups.core.CallRole
import app.cs2lineups.core.Click
import app.cs2lineups.core.LayoutPhase
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LineupSteps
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
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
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
        Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = if (open) "Collapse" else "Expand")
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
/** Panel clock tick: short, so a countdown reaches 0 on time on every phone. */
private const val TICK_MS = 100L

/**
 * The layout panel every member gets: claim a position, wait for the leader's Start,
 * then count down to your throws. Driven by the group's phase on the server's clock.
 * Full screen and never scrolls: rows, the timer and the aim image shrink to fit instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeamPrompt(team: Team, repo: LineupRepository, onClose: () -> Unit, onOver: () -> Unit) {
    var now by remember { mutableLongStateOf(team.serverNowMs()) }
    LaunchedEffect(Unit) {
        while (true) { now = team.serverNowMs(); delay(TICK_MS) }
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
    BackHandler(onBack = ::done)
    val leader = team.members.firstOrNull { it.userId == group.leaderId }?.name ?: "Leader"
    val mine = TeamLayouts.rolesOf(group, me)
    val throws = mine.flatMap { r -> r.lineups.map { r to it } }.distinctBy { it.second.id }
    var details by rememberSaveable { mutableStateOf(true) }
    var stepByStep by remember { mutableStateOf(false) }
    // Which of my throws is shown; null = follow the next one due.
    var picked by remember(group.callSeq) { mutableStateOf<Int?>(null) }
    val running = phase as? LayoutPhase.Running
    val autoIndex = running?.let { r ->
        throws.indexOfFirst { (role, _) -> now - TeamLayouts.dueMs(plan, role, r.goAtMs) < THROW_SHOW_MS }
            .takeIf { it >= 0 } ?: (throws.size - 1)
    } ?: 0
    val shown = (picked ?: autoIndex).coerceIn(0, (throws.size - 1).coerceAtLeast(0))

    val step = when (phase) {
        is LayoutPhase.Claiming -> "pick positions"
        LayoutPhase.Ready -> "ready"
        is LayoutPhase.Running -> "go"
        LayoutPhase.None -> ""
    }
    val header: @Composable () -> Unit = {
        PanelHeader(
            title = plan.name,
            subtitle = "$leader called · $step",
            canCancel = team.isLeader,
            busy = team.busy,
            onCancel = { act { team.call(group.mapId ?: repo.map.id, null, emptyMap()) } },
            onClose = ::done,
        )
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    val toggle: @Composable () -> Unit = {
        DetailsToggle(details, onToggle = { details = !details }, onStepByStep = { stepByStep = true })
    }
    val detailsView: @Composable (Modifier) -> Unit = { m ->
        if (throws.isNotEmpty()) ThrowDetails(throws, shown, onIndex = { picked = it }, repo = repo, modifier = m)
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.safeDrawingPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
            val wide = maxWidth >= 600.dp || maxWidth > maxHeight
            val tall = maxHeight
            val timerH = (tall * 0.25f).coerceIn(72.dp, 200.dp)
            val showDetails = details && throws.isNotEmpty()
            when (phase) {
                is LayoutPhase.Claiming -> {
                    val timer = @Composable { m: Modifier ->
                        TimerBox(
                            if (phase.over) "…" else "${phase.secondsLeft}",
                            if (phase.over) "Handing out positions…" else "Pick your position",
                            accent = false, modifier = m,
                        )
                    }
                    val rows = @Composable { m: Modifier -> ClaimRows(team, group, plan, me, phase, ::act, m) }
                    val hint = "Tap yours again to let it go. Free ones are handed out when time is up."
                    if (wide) {
                        TwoColumns(
                            left = { header(); timer(Modifier.fillMaxWidth().weight(1f)); Muted(hint, maxLines = 2) },
                            right = { rows(Modifier.fillMaxSize()) },
                        )
                    } else {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            header()
                            timer(Modifier.fillMaxWidth().height(timerH))
                            rows(Modifier.fillMaxWidth().weight(1f))
                            Muted(hint, maxLines = 2)
                        }
                    }
                }
                LayoutPhase.Ready -> {
                    val title = @Composable {
                        Text(
                            if (mine.isEmpty()) "No util for you this time" else "Your position: " + mine.joinToString(" + ") { it.name },
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val rows = @Composable { m: Modifier -> ReadyRows(team, group, plan, me, m) }
                    val controls = @Composable { StartControls(team, leader, ::act) }
                    if (wide && showDetails) {
                        TwoColumns(
                            left = { header(); title(); rows(Modifier.fillMaxWidth().weight(1f)); controls() },
                            right = { toggle(); detailsView(Modifier.fillMaxWidth().weight(1f)) },
                        )
                    } else {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            header()
                            title()
                            if (showDetails) {
                                rows(Modifier.fillMaxWidth().height(minOf(ROW_MIN * plan.roles.size.coerceAtLeast(1) * 2, tall * 0.3f)))
                                toggle()
                                detailsView(Modifier.fillMaxWidth().weight(1f))
                            } else {
                                rows(Modifier.fillMaxWidth().weight(1f))
                                if (throws.isNotEmpty()) toggle()
                            }
                            controls()
                        }
                    }
                }
                is LayoutPhase.Running -> {
                    val timer = @Composable { m: Modifier -> RunningTimer(team, group, plan, mine, phase.goAtMs, now, m) }
                    val schedule = @Composable { Schedule(plan, mine, phase.goAtMs, now) }
                    if (wide && showDetails) {
                        TwoColumns(
                            left = { header(); timer(Modifier.fillMaxWidth().weight(1f)); schedule() },
                            right = { toggle(); detailsView(Modifier.fillMaxWidth().weight(1f)) },
                        )
                    } else {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            header()
                            timer(Modifier.fillMaxWidth().then(if (showDetails) Modifier.height(timerH) else Modifier.weight(1f)))
                            schedule()
                            if (mine.isEmpty()) Muted("No util for you this time. Play entry or hold your spot.", maxLines = 2)
                            if (throws.isNotEmpty()) toggle()
                            if (showDetails) detailsView(Modifier.fillMaxWidth().weight(1f))
                        }
                    }
                }
                LayoutPhase.None -> {}
            }
        }
    }

    if (stepByStep && throws.isNotEmpty()) {
        // The old step-by-step player, on demand; it scrolls, so it stays out of the panel itself.
        ModalBottomSheet(onDismissRequest = { stepByStep = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            // The player scrolls itself; a nested scroll needs a bounded height or Compose crashes.
            Box(Modifier.heightIn(max = 640.dp)) {
                val list = throws.map { it.second }
                PlaylistPlayer(Playlist("team-${group.callSeq}", "Your throws", list.map { it.id }), list, repo)
            }
        }
    }
}

/** Smallest and largest height of one position row; rows shrink to fit instead of scrolling. */
private val ROW_MIN = 16.dp
private val ROW_MAX = 48.dp

/** Wide screens: controls on the left, my throw on the right. */
@Composable
private fun TwoColumns(left: @Composable ColumnScope.() -> Unit, right: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp), content = left)
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp), content = right)
    }
}

/** Layout name, who called it and the phase; Cancel for the leader; Close keeps the layout going. */
@Composable
private fun PanelHeader(title: String, subtitle: String, canCancel: Boolean, busy: Boolean, onCancel: () -> Unit, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                subtitle.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                letterSpacing = 1.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (canCancel) TextButton(enabled = !busy, onClick = onCancel) { Text("Cancel") }
        TextButton(onClick = onClose) { Text("Close") }
    }
}

/** A big number (or THROW!) that grows with its box, with a one-line label under it. */
@Composable
private fun TimerBox(text: String, label: String, accent: Boolean, modifier: Modifier) {
    Column(
        modifier.background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            // Sized from the box: about 0.7 em per character keeps it on one line.
            val size = minOf(maxHeight * 0.75f, maxWidth / (text.length * 0.7f).coerceAtLeast(1f)).coerceAtLeast(12.dp)
            val fontSize = with(LocalDensity.current) { size.toSp() }
            Text(
                text, fontSize = fontSize, lineHeight = fontSize, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                color = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
        Text(
            label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Rows that share [modifier]'s height (between [ROW_MIN] and [ROW_MAX] each), text scaled to the row. */
@Composable
private fun <T> FitRows(items: List<T>, modifier: Modifier, row: @Composable (item: T, height: Dp, font: TextUnit) -> Unit) {
    BoxWithConstraints(modifier.clipToBounds()) {
        val h = (maxHeight / items.size.coerceAtLeast(1)).coerceIn(ROW_MIN, ROW_MAX)
        // From dp, so a large system font can't push rows off the screen.
        val font = with(LocalDensity.current) { (h * 0.42f).coerceIn(11.dp, 18.dp).toSp() }
        Column(Modifier.fillMaxWidth()) {
            for (item in items) row(item, h, font)
        }
    }
}

/** Claim window: tap a free position to take it, your own to let it go. */
@Composable
private fun ClaimRows(
    team: Team,
    group: TeamGroup,
    plan: TeamCall,
    me: String,
    phase: LayoutPhase.Claiming,
    act: (suspend () -> Unit) -> Unit,
    modifier: Modifier,
) {
    FitRows(plan.roles.withIndex().toList(), modifier) { (i, r), h, font ->
        val holder = TeamLayouts.holder(group, r, team.members)
        val isMine = holder?.userId == me
        PositionRow(
            i, r, h, font, highlight = isMine,
            modifier = Modifier.clickable(enabled = !phase.over && (holder == null || isMine)) {
                act { team.claim(if (isMine) null else r.id) }
            },
        ) {
            when {
                isMine -> Text("you", fontSize = font, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, maxLines = 1)
                holder != null -> Text(holder.name, fontSize = font, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                !phase.over -> Text("Claim", fontSize = font, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, maxLines = 1)
                else -> {}
            }
        }
    }
}

/** Who does what, once positions are handed out. */
@Composable
private fun ReadyRows(team: Team, group: TeamGroup, plan: TeamCall, me: String, modifier: Modifier) {
    FitRows(plan.roles.withIndex().toList(), modifier) { (i, r), h, font ->
        val holder = TeamLayouts.holder(group, r, team.members)
        val isMine = holder?.userId == me
        PositionRow(i, r, h, font, highlight = isMine) {
            Text(
                when {
                    holder == null -> "nobody"
                    isMine -> "you"
                    else -> holder.name
                },
                fontSize = font, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (isMine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (isMine) FontWeight.Bold else null,
            )
        }
    }
}

/** "1. Ticket booth smoke" with its grenade dot, and [end] (holder or Claim) on the right. */
@Composable
private fun PositionRow(
    index: Int,
    role: CallRole,
    height: Dp,
    font: TextUnit,
    highlight: Boolean,
    modifier: Modifier = Modifier,
    end: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(height).clip(MaterialTheme.shapes.small)
            .background(if (highlight) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .then(modifier)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        role.lineups.firstOrNull()?.let { Dot(it.grenade.color) }
        Text(
            "${index + 1}. ${role.name}", fontSize = font, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 8.dp).weight(1f),
        )
        Box(Modifier.padding(start = 8.dp).widthIn(max = 140.dp)) { end() }
    }
}

/** Leader: shared or staggered timers, then Start. Others: who they're waiting for. */
@Composable
private fun StartControls(team: Team, leader: String, act: (suspend () -> Unit) -> Unit) {
    if (!team.isLeader) {
        Muted("Waiting for $leader to start", maxLines = 1)
        return
    }
    var staggered by rememberSaveable { mutableStateOf(true) }
    Row(
        Modifier.fillMaxWidth().clickable { staggered = !staggered }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Staggered timers", style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Muted(if (staggered) "Each player counts down to their own throw." else "One timer, everyone throws together.", maxLines = 1)
        }
        Switch(checked = staggered, onCheckedChange = null)
    }
    Button(
        enabled = !team.busy,
        onClick = { act { team.startLayout(staggered) } },
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) { Text("Start", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
}

/** Hide/Show my throw details, plus the step-by-step player on demand. */
@Composable
private fun DetailsToggle(shown: Boolean, onToggle: () -> Unit, onStepByStep: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onToggle) { Text(if (shown) "Hide details" else "Show details") }
        Spacer(Modifier.weight(1f))
        if (shown) TextButton(onClick = onStepByStep) { Text("Step by step") }
    }
}

/**
 * One of my throws, compact: where to stand, where to aim, how to throw, and the aim screenshot
 * scaled to whatever height is left. Several throws: one at a time with ‹ 1/2 ›.
 */
@Composable
private fun ThrowDetails(
    throws: List<Pair<CallRole, Lineup>>,
    index: Int,
    onIndex: (Int) -> Unit,
    repo: LineupRepository,
    modifier: Modifier,
) {
    val l = throws[index].second
    val instructions = LineupSteps.of(l, repo.map.radar)
    val image = remember(l.image) { l.image?.let(repo::loadImage) }
    Column(modifier.clipToBounds(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Dot(l.grenade.color)
            Text(
                l.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp).weight(1f),
            )
            if (throws.size > 1) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous throw",
                    modifier = Modifier.clickable { onIndex((index - 1).mod(throws.size)) }.padding(horizontal = 8.dp).size(28.dp),
                )
                Text("${index + 1}/${throws.size}", style = MaterialTheme.typography.labelLarge)
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next throw",
                    modifier = Modifier.clickable { onIndex((index + 1) % throws.size) }.padding(horizontal = 8.dp).size(28.dp),
                )
            }
        }
        Text(
            "${instructions[0].title} · ${instructions[0].detail.orEmpty()}",
            style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${instructions[1].title}: ${instructions[1].detail.orEmpty()}", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (chip in listOf(l.stance.label, l.movement.label, l.click.short)) {
                Text(
                    chip, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
        instructions[2].detail?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        image?.let {
            Image(
                it, contentDescription = "Aim point", contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().weight(1f).clip(MaterialTheme.shapes.medium),
            )
        }
    }
}

/** Short chip text for the click. */
private val Click.short: String
    get() = when (this) {
        Click.LEFT -> "Left click"
        Click.RIGHT -> "Right click"
        Click.BOTH -> "Left + right"
    }

/** Synced countdown to this player's next throw ("THROW!" when due); the team timer if they have none. */
@Composable
private fun RunningTimer(team: Team, group: TeamGroup, plan: TeamCall, mine: List<CallRole>, goAtMs: Long, now: Long, modifier: Modifier) {
    val dues = mine.map { it to TeamLayouts.dueMs(plan, it, goAtMs) }
    // Beep and buzz once per position as it comes due (not when the panel opens long after).
    val dueNow = dues.filter { (_, due) -> now >= due && now - due < THROW_SHOW_MS }.map { it.first.id }
    LaunchedEffect(dueNow) { for (id in dueNow) team.throwCue("${group.goAt}/$id") }
    val recent = dues.filter { (_, due) -> now >= due && now - due < THROW_SHOW_MS }.maxByOrNull { it.second }
    val upcoming = dues.filter { (_, due) -> now < due }.minByOrNull { it.second }
    val (label, secs) = when {
        mine.isEmpty() -> "Team timer" to TeamLayouts.secondsLeft(goAtMs, now)
        // One shared timer: everyone throws together, so no per-position offsets.
        !plan.staggered -> "Everyone throws together" to TeamLayouts.secondsLeft(goAtMs, now)
        recent != null -> recent.first.name to 0
        upcoming != null -> upcoming.first.name to TeamLayouts.secondsLeft(upcoming.second, now)
        else -> dues.maxBy { it.second }.first.name to 0
    }
    TimerBox(
        if (secs > 0) "$secs" else if (mine.isEmpty()) "GO!" else "THROW!",
        label, accent = secs == 0, modifier = modifier,
    )
}

/** One line with each of my positions' countdowns, when I have several on staggered timers. */
@Composable
private fun Schedule(plan: TeamCall, mine: List<CallRole>, goAtMs: Long, now: Long) {
    if (mine.size < 2 || !plan.staggered) return
    Muted(
        mine.joinToString(" · ") { r ->
            val due = TeamLayouts.dueMs(plan, r, goAtMs)
            "${r.name}: " + when {
                now < due -> "in ${TeamLayouts.secondsLeft(due, now)} s"
                now - due < THROW_SHOW_MS -> "now"
                else -> "done"
            }
        },
        maxLines = 2,
    )
}

@Composable
private fun Muted(text: String, maxLines: Int = Int.MAX_VALUE) {
    Text(
        text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = maxLines, overflow = TextOverflow.Ellipsis,
    )
}
