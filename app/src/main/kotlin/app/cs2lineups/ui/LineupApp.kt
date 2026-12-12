package app.cs2lineups.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.produceState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Checkbox
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.key
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.min
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.cs2lineups.Account
import app.cs2lineups.AppSettings
import app.cs2lineups.LineupRepository
import app.cs2lineups.Team
import app.cs2lineups.core.Aim
import app.cs2lineups.core.Grenade
import app.cs2lineups.core.Level
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LineupFilter
import app.cs2lineups.core.LineupSteps
import app.cs2lineups.core.Playlist
import app.cs2lineups.core.Playlists
import app.cs2lineups.core.Radar
import app.cs2lineups.core.Target
import app.cs2lineups.core.Targets
import app.cs2lineups.core.LineupMatch
import app.cs2lineups.core.Side
import app.cs2lineups.core.WorldPos
import app.cs2lineups.ui.EnhancedChoiceChips
import app.cs2lineups.ui.EnhancedDot
import app.cs2lineups.ui.EnhancedButton
import app.cs2lineups.ui.EnhancedTextField
import app.cs2lineups.ui.EnhancedCard
import app.cs2lineups.ui.EnhancedDivider
import app.cs2lineups.ui.EnhancedRadarView

private enum class Mode { BROWSE, PICK_FROM, PICK_TARGET }

// Lineup/WorldPos are kotlinx @Serializable, not Bundle-able, so save them as JSON strings.
private inline fun <reified T> jsonSaver() = Saver<T, String>(
    save = { Json.encodeToString(serializer<T>(), it) },
    restore = { Json.decodeFromString(serializer<T>(), it) },
)

private val grenadesSaver = Saver<Set<Grenade>, ArrayList<String>>(
    save = { ArrayList(it.map { g -> g.name }) },
    restore = { it.mapTo(mutableSetOf()) { n -> Grenade.valueOf(n) } },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LineupApp(repo: LineupRepository, settings: AppSettings, account: Account, team: Team, maps: List<Pair<String, String>>, onSwitchMap: (String) -> Unit) {
    val map = repo.map
    var grenades by rememberSaveable(stateSaver = grenadesSaver) { mutableStateOf(setOf(settings.defaultGrenade)) }
    var side by rememberSaveable { mutableStateOf(settings.defaultSide) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var signInOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var favouritesOnly by rememberSaveable { mutableStateOf(false) }
    var level by rememberSaveable { mutableStateOf(Level.UPPER) }
    var me by rememberSaveable(stateSaver = jsonSaver<WorldPos?>()) { mutableStateOf(null) }
    var targetId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = selectedId?.let { id -> repo.allLineups.firstOrNull { it.id == id } }
    var mode by rememberSaveable { mutableStateOf(Mode.BROWSE) }
    var draft by rememberSaveable(stateSaver = jsonSaver<List<WorldPos>>()) { mutableStateOf(emptyList()) }
    var editing by rememberSaveable(stateSaver = jsonSaver<Lineup?>()) { mutableStateOf(null) }
    var mapMenuOpen by remember { mutableStateOf(false) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    var playlistsOpen by rememberSaveable { mutableStateOf(false) }
    var playingId by rememberSaveable { mutableStateOf<String?>(null) }
    var executesOpen by rememberSaveable { mutableStateOf(false) }
    var walkthroughId by rememberSaveable { mutableStateOf<String?>(null) }
    var creatingFrom by rememberSaveable { mutableStateOf<String?>(null) }
    var teamOpen by rememberSaveable { mutableStateOf(false) }
    var jobOpen by rememberSaveable { mutableStateOf(false) }

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun toast(msg: String) { scope.launch { snackbar.showSnackbar(msg) } }

    val radarPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) repo.setRadar(uri)
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) runCatching { repo.exportTo(uri) }
            .onSuccess { toast("Exported $it lineup${if (it == 1) "" else "s"}") }
            .onFailure { toast("Couldn't save the file. Try another folder.") }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { repo.importFrom(uri) }
            .onSuccess { toast(if (it == 0) "No ${map.displayName} lineups in that file" else "Imported $it lineup${if (it == 1) "" else "s"}") }
            .onFailure { toast("That file isn't a lineup export.") }
    }

    // Grenade type for a new lineup: the only selected one, else smoke.
    val grenade = grenades.singleOrNull() ?: Grenade.SMOKE
    val filter = LineupFilter(query = query, grenades = grenades, side = side, favouritesOnly = favouritesOnly)
    val visible = filter.apply(repo.allLineups, repo.favourites)
    val targets = Targets.group(visible)
    val target = targets.firstOrNull { it.id == targetId }
    val options = target?.let { Targets.throwOptions(it, me) } ?: emptyList()
    val reachable: (Target) -> Boolean = { t -> me?.let { Targets.reachable(t, it) } ?: true }

    fun cancelAdd() { mode = Mode.BROWSE; draft = emptyList() }
    BackHandler(enabled = mode != Mode.BROWSE || target != null || selected != null) {
        when {
            mode != Mode.BROWSE -> cancelAdd()
            selected != null -> selectedId = null
            else -> targetId = null
        }
    }
    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
    fun fromMenu(action: () -> Unit) { scope.launch { drawer.close() }; action() }

    // Swipe-to-open stays off so it can't fight panning the map; the ☰ button opens it.
    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = drawer.isOpen,
        drawerContent = {
            ModalDrawerSheet(Modifier.width(300.dp)) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 16.dp)) {
                    Text(
                        "CS2 UTILITY", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
                        letterSpacing = 1.5.sp, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
                    )
                    MenuHeader("Lineups")
                    MenuItem("+ Add lineup") {
                        fromMenu { mode = Mode.PICK_FROM; draft = emptyList(); targetId = null; selectedId = null }
                    }
                    MenuItem("Export my lineups…") {
                        fromMenu {
                            if (repo.userLineups.isEmpty()) toast("You haven't added any lineups yet")
                            else exporter.launch("${map.id.removePrefix("de_")}-lineups.json")
                        }
                    }
                    MenuItem("Import lineups…") {
                        fromMenu { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
                    }
                    MenuItem("Playlists…") { fromMenu { playlistsOpen = true } }
                    MenuItem("Executes…") { fromMenu { executesOpen = true } }
                    if (team.enabled) {
                        MenuHeader("Team")
                        MenuItem(team.group?.let { "Team group (${it.code})" } ?: "Create or join a team…") { fromMenu { teamOpen = true } }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    MenuItem("⚙ Settings") { fromMenu { settingsOpen = true } }
                }
            }
        },
    ) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Box(Modifier.fillMaxSize()) {
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).safeDrawingPadding())
        Column(Modifier.safeDrawingPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { scope.launch { drawer.open() } }) { Text("☰", fontSize = 24.sp) }
                Column(Modifier.weight(1f)) {
                    Text("CS2 UTILITY", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.5.sp)
                    Box {
                        Text(
                            map.displayName + " ▾", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { mapMenuOpen = true },
                        )
                        DropdownMenu(expanded = mapMenuOpen, onDismissRequest = { mapMenuOpen = false }) {
                            for ((id, name) in maps) DropdownMenuItem(
                                text = { Text(name) },
                                onClick = { mapMenuOpen = false; if (id != map.id) onSwitchMap(id) },
                            )
                        }
                    }
                }
                team.group?.let { g ->
                    // In a group: one tap to the called layout, or to the group.
                    if (g.plan != null && g.mapId == map.id) TextButton(onClick = { jobOpen = true }) { Text("My job") }
                    else TextButton(onClick = { teamOpen = true }) { Text("Team ${g.code}") }
                }
            }

          BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val w = maxWidth
            val h = maxHeight
            val wide = w > h
            val controls = @Composable {
                if (mode == Mode.BROWSE) {
                    OutlinedTextField(
                        query, { query = it; targetId = null },
                        placeholder = { Text("Search lineups") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                    MultiChoiceChips(
                        Grenade.entries, grenades, { it.label },
                        { grenades = it; targetId = null },
                        modifier = Modifier.padding(horizontal = 12.dp),
                        dotColor = { it.color },
                    )
                    EnhancedChoiceChips(
                        listOf<Side?>(null, Side.T, Side.CT), side, { it?.label ?: "Both sides" },
                        { side = it; targetId = null },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    ) {
                        FilterChip(
                            selected = favouritesOnly,
                            onClick = { favouritesOnly = !favouritesOnly; targetId = null },
                            label = { Text("★ Favourites only") },
                        )
                    }
                } else {
                    EnhancedChoiceChips(
                        Grenade.entries, grenade, { it.label },
                        { grenades = setOf(it) },
                        modifier = Modifier.padding(horizontal = 12.dp),
                        dotColor = { it.color },
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                            .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.small)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (mode == Mode.PICK_FROM) "Step 1 of 2: tap where you throw from"
                            else "Step 2 of 2: tap where the grenade lands",
                            modifier = Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        TextButton(onClick = ::cancelAdd) { Text("Cancel") }
                    }
                }
            }

            val hasLower = map.radar.hasLowerLevel
            val shownLevel = if (hasLower) level else Level.UPPER
            val radarPane: @Composable (Modifier) -> Unit = { m ->
                Box(m) {
                    EnhancedRadarView(
                        map = map,
                        radarImage = if (shownLevel == Level.LOWER) repo.lowerRadarImage ?: repo.radarImage else repo.radarImage,
                        targets = if (mode == Mode.BROWSE) targets else emptyList(),
                        reachable = reachable,
                        selectedTarget = if (mode == Mode.BROWSE) target else null,
                        options = if (mode == Mode.BROWSE) options.map { it.lineup } else emptyList(),
                        me = if (mode == Mode.BROWSE) me else null,
                        picking = mode != Mode.BROWSE,
                        draft = draft,
                        onMapTap = { p ->
                            when (mode) {
                                Mode.BROWSE -> { me = p; targetId = null; selectedId = null }
                                Mode.PICK_FROM -> { draft = listOf(p); mode = Mode.PICK_TARGET }
                                Mode.PICK_TARGET -> {
                                    editing = Lineup(
                                        id = repo.newId(),
                                        title = "",
                                        grenade = grenade,
                                        side = side ?: Side.T,
                                        from = draft[0],
                                        fromName = "",
                                        target = p,
                                        targetName = "",
                                        aim = Aim(""),
                                    )
                                    draft = draft + p
                                }
                            }
                        },
                        onTargetTap = { targetId = it.id; selectedId = null },
                        onOptionTap = { selectedId = it.id },
                        level = if (hasLower && mode == Mode.BROWSE) shownLevel else null,
                        highlighted = selected,
                    )
                    if (hasLower) {
                        ChoiceChips(
                            listOf(Level.UPPER, Level.LOWER), shownLevel,
                            { if (it == Level.UPPER) "Upper" else "Lower" },
                            { level = it },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), MaterialTheme.shapes.small)
                                .padding(horizontal = 6.dp),
                        )
                    }
                }
            }

            val listPane: @Composable (Modifier) -> Unit = { m ->
                if (selected != null) {
                    // key: a newly tapped lineup starts scrolled to the top with fresh state.
                    key(selected.id) {
                        LineupDetail(
                            l = selected,
                            repo = repo,
                            loadImage = repo::loadImage,
                            radar = map.radar,
                            favourite = selected.id in repo.favourites,
                            onToggleFavourite = { repo.toggleFavourite(selected.id) },
                            mine = repo.isUserLineup(selected),
                            onEdit = { selectedId = null; editing = selected },
                            onDelete = { repo.delete(selected); selectedId = null },
                            onRecord = {
                                selectedId = null
                                editing = selected.copy(
                                    id = repo.newId(), aim = Aim(""), placeholder = false, replaces = selected.id,
                                )
                            },
                            playlists = repo.playlists,
                            onToggleIn = { p ->
                                repo.savePlaylist(if (Playlists.contains(p, selected)) Playlists.without(p, selected) else Playlists.add(p, selected.id))
                            },
                            onNewPlaylist = { creatingFrom = selected.id },
                            sameSpot = Playlists.sameSpot(selected, repo.allLineups),
                            onOpen = { l ->
                                selectedId = l.id
                                // Move the map to that lineup's landing spot (kept as is if filters hide it).
                                targets.firstOrNull { t -> t.lineups.any { it.id == l.id } }?.let { targetId = it.id }
                            },
                            onWalkthrough = { walkthroughId = selected.id },
                            onClose = { selectedId = null },
                            modifier = m,
                        )
                    }
                } else if (target != null) {
                    ThrowOptions(target, options, me != null, onSelect = { selectedId = it.id }, onBack = { targetId = null }, modifier = m)
                } else {
                    TargetList(
                        g = grenades.singleOrNull()?.label?.lowercase() ?: "grenade",
                        filtered = !filter.copy(grenades = emptySet()).isDefault,
                        targets = targets,
                        me = me,
                        onSelect = { targetId = it.id },
                        modifier = m,
                    )
                }
            }

            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    radarPane(Modifier.align(Alignment.CenterVertically).size(min(h, w * 0.6f)))
                    if (selected != null) {
                        listPane(Modifier.weight(1f).fillMaxHeight())
                    } else {
                        // Scrolls as one so a short landscape phone can't squeeze the list to nothing.
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            controls()
                            listPane(Modifier.height(h))
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    if (selected == null) controls()
                    radarPane(
                        Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp)
                            .size(min(w, h * 0.55f)),
                    )
                    listPane(Modifier.weight(1f))
                }
            }
          }
        }
      }
    }
    }

    if (settingsOpen) {
        BackHandler { settingsOpen = false }
        Box(Modifier.fillMaxSize()) {
            SettingsScreen(
                settings = settings,
                repo = repo,
                account = account,
                onSignIn = { signInOpen = true },
                onShowUnrecordedChanged = { targetId = null; selectedId = null },
                onPickRadar = { radarPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onCopied = ::toast,
                onClose = { settingsOpen = false },
            )
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).safeDrawingPadding())
        }
    }

    if (teamOpen) {
        BackHandler { teamOpen = false }
        Box(Modifier.fillMaxSize()) {
            TeamScreen(team, repo, onShowJob = { teamOpen = false; jobOpen = true }, onMessage = ::toast, onClose = { teamOpen = false })
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).safeDrawingPadding())
        }
    }

    // A new call (and each new phase of a layout) pops up by itself once MainActivity has switched to the call's map.
    if (jobOpen || (team.hasNewCall && team.group?.mapId == map.id)) {
        TeamPrompt(
            team, repo,
            onClose = { jobOpen = false },
            // Layout done: back to the main map screen, still in the group.
            onOver = { jobOpen = false; teamOpen = false },
        )
    }

    val showWelcome = account.enabled && account.email == null && !settings.welcomeSeen
    if (signInOpen || showWelcome) {
        fun close() { signInOpen = false; settings.markWelcomeSeen() }
        BackHandler { close() }
        SignInScreen(
            account,
            guestLabel = if (showWelcome) "Continue as guest" else "Not now",
            onGuest = ::close,
            onSignedIn = { synced ->
                close()
                toast(if (synced) "Signed in. Your lineups are synced." else "Signed in. Sync didn't finish; it will retry next time.")
            },
        )
    }

    editing?.let { lineup ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { editing = null; cancelAdd() },
            sheetState = sheetState,
        ) {
            LineupForm(
                initial = lineup,
                importImage = repo::importScreenshot,
                importVideo = repo::importVideo,
                loadImage = repo::loadImage,
                onSave = { saved ->
                    repo.save(saved)
                    editing = null
                    cancelAdd()
                    if (grenades.isNotEmpty() && saved.grenade !in grenades) grenades = grenades + saved.grenade
                    targetId = Targets.group(filter.copy(grenades = grenades).apply(repo.allLineups, repo.favourites))
                        .firstOrNull { t -> t.lineups.any { it.id == saved.id } }?.id
                    selectedId = saved.id
                },
                onCancel = { editing = null; cancelAdd() },
            )
        }
    }

    walkthroughId?.let { id -> repo.allLineups.firstOrNull { it.id == id } }?.let { lineup ->
        // Full-screen overlay like Settings: a Dialog window wraps its content and pushed the buttons off-screen.
        BackHandler { walkthroughId = null }
        LineupWalkthrough(
            l = lineup,
            map = map,
            radarImage = repo.radarImage,
            me = me,
            aimImage = remember(lineup.image) { lineup.image?.let(repo::loadImage) },
            videoPath = produceState<String?>(null, lineup.video) {
                value = lineup.video?.let { withContext(Dispatchers.IO) { repo.videoPath(it) } }
            }.value,
            animate = repo.animateWalkthrough,
            onClose = { walkthroughId = null },
        )
    }

    PlaylistSheets(
        repo = repo,
        listOpen = playlistsOpen,
        onCloseList = { playlistsOpen = false },
        playingId = playingId,
        onPlay = { playingId = it },
        creatingFrom = creatingFrom?.let { id -> repo.allLineups.firstOrNull { it.id == id } },
        onCreated = { p -> creatingFrom = null; toast("Saved playlist \"${p.name}\"") },
        onCancelCreate = { creatingFrom = null },
    )

    ExecuteSheets(repo, executesOpen, side, onClose = { executesOpen = false })
}

/** Landing spots for the current grenade; reachable ones first when your position is set. */
@Composable
private fun TargetList(
    g: String,
    filtered: Boolean,
    targets: List<Target>,
    me: WorldPos?,
    onSelect: (Target) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (targets.isEmpty()) {
        Hint(
            if (filtered) "No $g lineups match your search or filters."
            else "No $g lineups yet. Use ☰ → Add lineup to record one.",
            modifier,
        )
        return
    }
    val rows = targets
        .map { t -> t to (me?.let { m -> t.lineups.minOf { it.from.distanceTo(m) } }) }
        .sortedBy { it.second ?: 0.0 }
    LazyColumn(modifier.fillMaxWidth()) {
        item {
            Text(
                if (me == null) "Tap a $g icon on the map for where you want it to land. Tap the map to mark where you are."
                else "Faded icons can't be reached from near you. Tap an icon to see where to throw from.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
        items(rows, key = { it.first.id }) { (t, d) ->
            val reachable = me == null || Targets.reachable(t, me)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(t) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Dot(t.grenade.color.copy(alpha = if (reachable) 1f else 0.35f))
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(t.name, fontWeight = FontWeight.SemiBold, color = if (reachable) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "${t.lineups.size} throw spot${if (t.lineups.size == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                d?.let {
                    Text("nearest ${it.toInt()} u", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HorizontalDivider()
        }
    }
}

/** Where you can throw to reach one landing spot, numbered like the map markers. */
@Composable
private fun ThrowOptions(
    target: Target,
    options: List<LineupMatch>,
    hasMe: Boolean,
    onSelect: (Lineup) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier.fillMaxWidth()) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("${target.grenade.label} ${target.name}", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Pick where to throw from",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onBack) { Text("All spots") }
            }
        }
        itemsIndexed(options, key = { _, m -> m.lineup.id }) { i, m ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(m.lineup) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(24.dp).background(Color.White, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Text("${i + 1}", color = Color.Black, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium) }
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(m.lineup.fromName, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${m.lineup.stance.label} · ${m.lineup.movement.label} · ${m.lineup.click.label.substringBefore(" (")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    if (hasMe) Text("${m.distance.toInt()} u away", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (m.lineup.placeholder) Text("Unrecorded", style = MaterialTheme.typography.labelSmall, color = Palette.warn)
                    else if (m.lineup.id.startsWith("user-")) Text("Mine", style = MaterialTheme.typography.labelSmall, color = Palette.mine)
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun MenuHeader(text: String) {
    Text(
        text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
    )
}

@Composable
private fun MenuItem(label: String, onClick: () -> Unit) {
    NavigationDrawerItem(label = { Text(label) }, selected = false, onClick = onClick)
}

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.TopCenter) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LineupDetail(
    l: Lineup,
    repo: LineupRepository,
    loadImage: (String) -> ImageBitmap?,
    radar: Radar,
    favourite: Boolean,
    onToggleFavourite: () -> Unit,
    mine: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onRecord: () -> Unit,
    onWalkthrough: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    playlists: List<Playlist>,
    onToggleIn: (Playlist) -> Unit,
    onNewPlaylist: () -> Unit,
    sameSpot: List<Lineup>,
    onOpen: (Lineup) -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(l.grenade.color)
            Text(
                "${l.grenade.label.uppercase()} · ${l.side.label} SIDE",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                letterSpacing = 1.sp,
                modifier = Modifier.padding(start = 8.dp).weight(1f),
            )
            TextButton(onClick = onToggleFavourite) {
                Text(if (favourite) "★" else "☆", fontSize = 22.sp, color = if (favourite) Palette.warn else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onClose) { Text("✕", fontSize = 20.sp) }
        }
        Text(l.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(
            "From ${l.fromName} to ${l.targetName}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!repo.cardLayout) l.positionHint?.let { Text("Position: $it") }
        Button(onClick = onWalkthrough) { Text("Show walkthrough") }
        if (l.placeholder) {
            Text(
                "Not recorded yet. The spot is approximate and there's no aim point. On a practice server, stand here, aim, and tap Record this lineup.",
                color = Palette.warn,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Palette.warn.copy(alpha = 0.10f), MaterialTheme.shapes.small)
                    .padding(10.dp),
            )
        }
        CardLayoutSwitch(repo)
        ThrowInstructions(l, repo)
        PlaylistButton(l, playlists, onToggleIn, onNewPlaylist)
        if (sameSpot.isNotEmpty()) {
            Text("Also from this spot", style = MaterialTheme.typography.titleSmall)
            for (o in sameSpot) {
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(o) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Dot(o.grenade.color)
                    Text(o.title, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
        if (l.placeholder) {
            Button(onClick = onRecord) { Text("Record this lineup") }
        }
        if (mine) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onEdit) { Text("Edit") }
                if (confirmDelete) {
                    OutlinedButton(onClick = onDelete) { Text("Really delete?") }
                } else {
                    TextButton(onClick = { confirmDelete = true }) { Text("Delete") }
                }
            }
        }
    }
}

/** Aim screenshot, numbered steps and the practice-server command for one throw. */
@Composable
internal fun ThrowInstructions(l: Lineup, repo: LineupRepository) {
    if (repo.cardLayout) { InstructionCards(l, repo); return }
    val loadImage: (String) -> ImageBitmap? = repo::loadImage
    val radar = repo.map.radar
    val image = remember(l.image) { l.image?.let(loadImage) }
    val clipboard = LocalClipboardManager.current
    val setpos = LineupSteps.setposCommand(l)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        image?.let {
            Image(
                it, contentDescription = "Aim point", contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium),
            )
        }
        LineupSteps.of(l, radar).forEachIndexed { i, step ->
            val isSetpos = setpos != null && step.detail == setpos
            Step(i + 1, step.title, if (isSetpos) "Practice server: $setpos" else step.detail)
            if (isSetpos && setpos != null) {
                TextButton(
                    onClick = { clipboard.setText(AnnotatedString(setpos)) },
                    modifier = Modifier.padding(start = 32.dp),
                ) { Text("Copy command") }
            }
        }
    }
}

/** One numbered step of the throw instructions. */
@Composable
private fun Step(n: Int, title: String, detail: String?) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(28.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("$n", color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            detail?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
