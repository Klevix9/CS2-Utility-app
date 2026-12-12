package app.cs2lineups.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.cs2lineups.LineupRepository
import app.cs2lineups.core.BuyPlan
import app.cs2lineups.core.ExecStep
import app.cs2lineups.core.Execute
import app.cs2lineups.core.ExecutePlan
import app.cs2lineups.core.Executes
import app.cs2lineups.core.Grenade
import app.cs2lineups.core.Level
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LineupCards
import app.cs2lineups.core.Side
import app.cs2lineups.core.Targets

/** This map's executes: pick one, pick a role if it has several, then step through it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExecuteSheets(repo: LineupRepository, open: Boolean, side: Side?, onClose: () -> Unit) {
    if (!open) return
    var executeId by rememberSaveable { mutableStateOf<String?>(null) }
    var roleId by rememberSaveable { mutableStateOf<String?>(null) }
    fun close() { executeId = null; roleId = null; onClose() }
    val all = repo.map.lineups + repo.userLineups
    val execute = executeId?.let { id -> repo.map.executes.firstOrNull { it.id == id } }
    val role = execute?.let { e -> e.roles.singleOrNull() ?: e.roles.firstOrNull { it.id == roleId } }

    ModalBottomSheet(
        onDismissRequest = ::close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        when {
            execute == null -> ExecuteList(repo, all, side, onPick = { executeId = it.id; roleId = null })
            role == null -> RolePicker(execute, all, onPick = { roleId = it }, onBack = { executeId = null })
            else -> StepPlayer(
                key = "${execute.id}/${role.id}",
                title = if (execute.roles.size > 1) "${execute.name} · ${role.name}" else execute.name,
                buy = ExecutePlan.buyPlan(execute, role, all),
                steps = remember(execute, role, all) { ExecutePlan.steps(role, all, repo.map.radar) },
                repo = repo,
                onDone = ::close,
            )
        }
    }
}

@Composable
private fun ExecuteList(repo: LineupRepository, all: List<Lineup>, side: Side?, onPick: (Execute) -> Unit) {
    val executes = repo.map.executes.filter { side == null || it.side == side || it.side == Side.BOTH }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Executes", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        when {
            repo.map.executes.isEmpty() -> Faint("Executes are on Mirage for now.")
            executes.isEmpty() -> Faint("No ${side?.label} side executes on this map.")
        }
        for (e in executes) {
            val counts = counts(ExecutePlan.needs(e.roles.flatMap { Executes.throwsOf(it, all) }), " · ")
            Column(Modifier.fillMaxWidth().clickable { onPick(e) }.padding(vertical = 6.dp)) {
                Text(e.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Faint(
                    listOfNotNull(
                        e.site?.let { "$it site" },
                        if (e.roles.size > 1) "${e.roles.size} players" else "Solo",
                        counts.ifBlank { null },
                    ).joinToString(" · "),
                )
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun RolePicker(e: Execute, all: List<Lineup>, onPick: (String) -> Unit, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TextButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null)
            Text("Executes")
        }
        Text(e.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Faint("Pick your role")
        for (r in e.roles) {
            Column(Modifier.fillMaxWidth().clickable { onPick(r.id) }.padding(vertical = 8.dp)) {
                Text(r.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Faint(
                    listOfNotNull(
                        r.startName?.let { "Start: $it" },
                        counts(ExecutePlan.needs(Executes.throwsOf(r, all)), " · ").ifBlank { null },
                    ).joinToString(" · "),
                )
            }
            HorizontalDivider()
        }
    }
}

/**
 * One screen at a time: an optional buy card, then each step. Autoplay moves on every
 * [AUTOPLAY_MS]; tapping Back or Next pauses it. No GO timer here: that is the team flow's job.
 */
@Composable
internal fun StepPlayer(
    key: String,
    title: String,
    buy: BuyPlan?,
    steps: List<ExecStep>,
    repo: LineupRepository,
    onDone: () -> Unit,
) {
    val showBuy = buy != null && !buy.isEmpty
    val total = steps.size + if (showBuy) 1 else 0
    var index by rememberSaveable(key) { mutableStateOf(0) }
    var autoplay by remember(key) { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }
    val i = index.coerceIn(0, (total - 1).coerceAtLeast(0))
    val last = i >= total - 1

    LaunchedEffect(i, autoplay) {
        progress.snapTo(0f)
        if (!autoplay) return@LaunchedEffect
        if (last) { autoplay = false; return@LaunchedEffect }
        progress.animateTo(1f, tween(AUTOPLAY_MS, easing = LinearEasing))
        index = i + 1
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            FilterChip(selected = autoplay, onClick = { autoplay = !autoplay }, label = { Text("Autoplay") }, enabled = total > 1)
        }
        if (autoplay) LinearProgressIndicator(progress = { progress.value }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
        else Spacer(Modifier.height(12.dp))

        if (total == 0) {
            Text("Nothing to throw here.", modifier = Modifier.padding(vertical = 20.dp))
        } else if (showBuy && i == 0) {
            BuyCard(buy!!)
        } else {
            StepCard(steps[i - if (showBuy) 1 else 0], repo)
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(enabled = i > 0, onClick = { autoplay = false; index = i - 1 }, modifier = Modifier.height(64.dp)) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null)
                Text("Back", style = MaterialTheme.typography.titleMedium)
            }
            Button(
                onClick = { autoplay = false; if (last) onDone() else index = i + 1 },
                modifier = Modifier.weight(1f).height(64.dp),
            ) {
                Text(if (last) "Done" else "Next", style = MaterialTheme.typography.titleLarge)
                if (!last) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            }
        }
    }
}

private const val AUTOPLAY_MS = 3000

@Composable
private fun BuyCard(b: BuyPlan) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("BEFORE THE ROUND", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (b.buy.isNotEmpty()) {
            Text("Buy: ${counts(b.buy, ", ")}", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        }
        for ((g, to) in b.give) Big("Drop ${ExecutePlan.name(g)} to $to")
        for ((g, from) in b.receive) Big("Pick up ${ExecutePlan.name(g)} from $from")
        for ((g, n) in b.fromAnyTeammate) Big("Ask a teammate to drop $n ${ExecutePlan.name(g)} at your spot")
    }
}

@Composable
private fun StepCard(s: ExecStep, repo: LineupRepository) {
    val l = s.lineup
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(l.grenade.color)
            Text(
                "Throw ${s.throwIndex + 1}/${s.throwCount} · ${s.kind.name}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        if (repo.cardLayout) {
            CardPanel(LineupCards.kindOf(s.kind).title) {
                StepPicture(s, repo)
                CardText(s.title, s.detail?.split("\n").orEmpty())
                if (s.kind == ExecStep.Kind.THROW) s.at?.let { Faint("at +${seconds(it)} s in team mode") }
            }
            return@Column
        }
        Text(s.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        s.detail?.let { Big(it, MaterialTheme.colorScheme.onSurfaceVariant) }
        if (s.kind == ExecStep.Kind.THROW) s.at?.let { Faint("at +${seconds(it)} s in team mode") }
        StepPicture(s, repo)
    }
}

/** The radar spot for a position step, the aim screenshot for an aim step. */
@Composable
private fun StepPicture(s: ExecStep, repo: LineupRepository) {
    val l = s.lineup
    when (s.kind) {
        ExecStep.Kind.POSITION -> SpotRadar(l, repo)
        ExecStep.Kind.AIM -> {
            val image = remember(l.image) { l.image?.let(repo::loadImage) }
            image?.let {
                Image(
                    it, contentDescription = "Aim point", contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium),
                )
            }
        }
        ExecStep.Kind.THROW -> {}
    }
}

/** The radar with just this throw's spot and where it lands. */
@Composable
internal fun SpotRadar(l: Lineup, repo: LineupRepository) {
    val map = repo.map
    val target = remember(l) { Targets.group(listOf(l)).firstOrNull() }
    val level = if (map.radar.hasLowerLevel) l.fromLevel(map.radar) else null
    EnhancedRadarView(
        map = map,
        radarImage = if (level == Level.LOWER) repo.lowerRadarImage ?: repo.radarImage else repo.radarImage,
        targets = listOfNotNull(target),
        reachable = { true },
        selectedTarget = target,
        options = listOf(l),
        me = null,
        picking = false,
        draft = emptyList(),
        onMapTap = {},
        onTargetTap = {},
        onOptionTap = {},
        modifier = Modifier.widthIn(max = 360.dp).clip(MaterialTheme.shapes.medium),
        level = level,
        // Sits in scrolling screens: a drag must scroll the page, not pan the map.
        zoomable = false,
    )
}

private fun counts(m: Map<Grenade, Int>, sep: String) =
    m.entries.joinToString(sep) { (g, n) -> "$n ${ExecutePlan.name(g)}" }

private fun seconds(s: Double) = if (s % 1.0 == 0.0) s.toInt().toString() else s.toString()

@Composable
private fun Big(text: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface) {
    Text(text, style = MaterialTheme.typography.titleLarge, color = color)
}

@Composable
private fun Faint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
