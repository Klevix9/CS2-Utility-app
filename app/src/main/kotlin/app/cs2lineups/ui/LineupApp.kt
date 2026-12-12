package app.cs2lineups.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import app.cs2lineups.Account
import app.cs2lineups.AppSettings
import app.cs2lineups.LineupRepository
import app.cs2lineups.Team
import app.cs2lineups.core.Aim
import app.cs2lineups.core.Cue
import app.cs2lineups.core.CueCard
import app.cs2lineups.core.Grenade
import app.cs2lineups.core.Level
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LineupFilter
import app.cs2lineups.core.LineupSteps
import app.cs2lineups.core.Playlist
import app.cs2lineups.core.Playlists
import app.cs2lineups.core.QuickPicks
import app.cs2lineups.core.Radar
import app.cs2lineups.core.Side
import app.cs2lineups.core.Target
import app.cs2lineups.core.Targets
import app.cs2lineups.core.UiMode
import app.cs2lineups.core.WorldPos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer

private enum class Mode { BROWSE, PICK_FROM, PICK_TARGET }

/** Situation cards shown at once in Beginner mode. */
private const val BEGINNER_LIMIT = 5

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
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var favouritesOnly by rememberSaveable { mutableStateOf(false) }
    var level by rememberSaveable { mutableStateOf(Level.UPPER) }
    var me by rememberSaveable(stateSaver = jsonSaver<WorldPos?>()) { mutableStateOf(null) }
    var targetId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = selectedId?.let { id -> repo.allLineups.firstOrNull { it.id == id } }
    // Beginner: which situation card is picked (null = the first one).
    var pickId by rememberSaveable { mutableStateOf<String?>(null) }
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
    // Hoisted so "Reset zoom" can float over the radar with the other chips. LineupApp is keyed per map.
    val radarZoom = remember { RadarZoom() }
    val pro = settings.uiMode == UiMode.PRO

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
    val filter = LineupFilter(
        query = query,
        grenades = grenades,
        side = side,
        favouritesOnly = favouritesOnly,
        includeUnrecorded = pro,
    )
    val visible = filter.apply(repo.allLineups, repo.favourites)
    val targets = Targets.group(visible)
    val target = targets.firstOrNull { it.id == targetId }
    val options = target?.let { Targets.throwOptions(it, me) } ?: emptyList()
    val reachable: (Target) -> Boolean = { t -> me?.let { Targets.reachable(t, it) } ?: true }
    val browsing = mode == Mode.BROWSE
    // The throws worth showing now (a picked landing spot's throw spots, or the ones near you), numbered like the radar.
    // A picked landing spot lists all its throw spots in Pro (as the old list did); from your position, the nearest few.
    val limit = if (!pro) BEGINNER_LIMIT else if (target != null) Int.MAX_VALUE else QuickPicks.LIMIT
    val cards = if (browsing) QuickPicks.cards(visible, me, target, limit) else emptyList()
    val pick = if (pro) null else cards.firstOrNull { it.lineup.id == pickId } ?: cards.firstOrNull()

    fun cancelAdd() { mode = Mode.BROWSE; draft = emptyList() }
    fun clearPosition() { me = null; targetId = null; selectedId = null; pickId = null }
    BackHandler(enabled = mode != Mode.BROWSE || target != null || selected != null) {
        when {
            mode != Mode.BROWSE -> cancelAdd()
            selected != null -> selectedId = null
            else -> { targetId = null; pickId = null }
        }
    }
    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
    fun fromMenu(action: () -> Unit) { scope.launch { drawer.close() }; action() }
    fun toggleMode() { settings.changeUiMode(if (pro) UiMode.BEGINNER else UiMode.PRO) }

    // Swipe-to-open stays off so it can't fight panning the map; the menu button opens it.
    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = drawer.isOpen,
        drawerContent = {
            ModalDrawerSheet(Modifier.width(300.dp)) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 16.dp)) {
                    MenuHeader("Play & Build")
                    NavigationDrawerItem(
                        label = { Text("Beginner mode") },
                        icon = { Icon(Icons.Filled.Face, contentDescription = null) },
                        badge = { Switch(checked = !pro, onCheckedChange = null) },
                        selected = false,
                        onClick = ::toggleMode,
                    )
                    MenuItem(Icons.AutoMirrored.Filled.List, "Playlists") { fromMenu { playlistsOpen = true } }
                    MenuItem(Icons.Filled.Build, "Executes") { fromMenu { executesOpen = true } }
                    MenuItem(Icons.Filled.Add, "Add lineup") {
                        fromMenu { mode = Mode.PICK_FROM; draft = emptyList(); targetId = null; selectedId = null }
                    }
                    if (team.enabled) {
                        MenuHeader("Team")
                        MenuItem(Icons.Filled.Person, team.group?.let { "Team group (${it.code})" } ?: "Create or join a team…") {
                            fromMenu { teamOpen = true }
                        }
                    }
                    MenuHeader("Share & Backup")
                    MenuItem(Icons.Filled.KeyboardArrowDown, "Import lineups…") {
                        fromMenu { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
                    }
                    MenuItem(Icons.Filled.Share, "Export my lineups…") {
                        fromMenu {
                            if (repo.userLineups.isEmpty()) toast("You haven't added any lineups yet")
                            else exporter.launch("${map.id.removePrefix("de_")}-lineups.json")
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    MenuItem(Icons.Filled.Settings, "Settings") { fromMenu { settingsOpen = true } }
                }
            }
        },
    ) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Box(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding()) {
            // One compact row; the same height whether the search field is open or not, so the map never jumps.
            Row(
                Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { scope.launch { drawer.open() } }) { Icon(Icons.Filled.Menu, contentDescription = "Menu") }
                if (searchOpen && browsing) {
                    SearchField(
                        value = query,
                        onChange = { query = it; targetId = null },
                        onClear = { if (query.isEmpty()) searchOpen = false else { query = ""; targetId = null } },
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Box(Modifier.weight(1f)) {
                        Row(
                            Modifier.clip(MaterialTheme.shapes.small).clickable { mapMenuOpen = true }.padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                map.displayName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Icon(Icons.Filled.ArrowDropDown, contentDescription = "Change map")
                        }
                        DropdownMenu(expanded = mapMenuOpen, onDismissRequest = { mapMenuOpen = false }) {
                            for ((id, name) in maps) DropdownMenuItem(
                                text = { Text(name) },
                                onClick = { mapMenuOpen = false; if (id != map.id) onSwitchMap(id) },
                            )
                        }
                    }
                    team.group?.let { g ->
                        // In a group: one tap to the called layout, or to the group.
                        if (g.plan != null && g.mapId == map.id) TextButton(onClick = { jobOpen = true }) { Text("My job") }
                        else TextButton(onClick = { teamOpen = true }) { Text("Team ${g.code}") }
                    }
                    ModePill(settings.uiMode, ::toggleMode)
                }
                if (browsing) {
                    IconButton(onClick = { searchOpen = !searchOpen }) {
                        Icon(
                            Icons.Filled.Search, contentDescription = if (searchOpen) "Hide search" else "Search",
                            tint = if (query.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            if (browsing) {
                // One scrollable row: grenades, side (Both -> T -> CT), favourites.
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (g in Grenade.entries) {
                        FilterChip(
                            selected = g in grenades,
                            onClick = { grenades = if (g in grenades) grenades - g else grenades + g; targetId = null },
                            label = { Text(g.label) },
                            leadingIcon = { Dot(g.color) },
                        )
                    }
                    FilterChip(
                        selected = side != null,
                        onClick = {
                            side = when (side) {
                                null -> Side.T
                                Side.T -> Side.CT
                                else -> null
                            }
                            targetId = null
                        },
                        label = { Text(side?.label ?: "Both") },
                    )
                    FilterChip(
                        selected = favouritesOnly,
                        onClick = { favouritesOnly = !favouritesOnly; targetId = null },
                        label = {
                            Icon(
                                Icons.Filled.Star,
                                contentDescription = if (favouritesOnly) "Showing favourites only" else "Favourites only",
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                }
            } else {
                ChoiceChips(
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

          BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val w = maxWidth
            val h = maxHeight
            val wide = w > h

            val hasLower = map.radar.hasLowerLevel
            val shownLevel = if (hasLower) level else Level.UPPER
            // Beginner shows just one lineup's path once there is something to throw.
            val beginnerPath = if (!pro && browsing && cards.isNotEmpty()) selected ?: pick?.lineup else null
            // Pro from your position: trajectories to numbered markers. A picked landing spot keeps its numbered throw spots.
            val proCards = if (pro && browsing && me != null && target == null) cards else emptyList()
            val radarPane: @Composable (Modifier) -> Unit = { m ->
                Box(m) {
                    EnhancedRadarView(
                        map = map,
                        radarImage = if (shownLevel == Level.LOWER) repo.lowerRadarImage ?: repo.radarImage else repo.radarImage,
                        targets = if (browsing && beginnerPath == null) targets else emptyList(),
                        reachable = reachable,
                        selectedTarget = if (browsing && beginnerPath == null) target else null,
                        options = if (browsing && beginnerPath == null) options.map { it.lineup } else emptyList(),
                        me = if (browsing) me else null,
                        picking = !browsing,
                        draft = draft,
                        onMapTap = { p ->
                            when (mode) {
                                Mode.BROWSE -> { me = p; targetId = null; selectedId = null; pickId = null }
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
                        onTargetTap = { targetId = it.id; selectedId = null; pickId = null },
                        onOptionTap = { selectedId = it.id },
                        level = if (hasLower && browsing) shownLevel else null,
                        highlighted = selected,
                        cards = proCards,
                        onCardTap = { selectedId = it.id },
                        path = beginnerPath,
                        zoomState = radarZoom,
                    )
                    if (browsing && me != null) {
                        OverlayChip(
                            Icons.Filled.Close, "Clear pos", ::clearPosition,
                            modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                        )
                    }
                    if (radarZoom.zoomed) {
                        OverlayChip(
                            Icons.Filled.Refresh, "1×", radarZoom::reset,
                            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                            iconDescription = "Reset zoom",
                        )
                    }
                    if (hasLower) {
                        ChoiceChips(
                            listOf(Level.UPPER, Level.LOWER), shownLevel,
                            { if (it == Level.UPPER) "Upper" else "Lower" },
                            { level = it },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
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
                            onCopied = ::toast,
                            onClose = { selectedId = null },
                            modifier = m,
                        )
                    }
                } else if (browsing && pro && cards.isNotEmpty()) {
                    CueGrid(
                        cards = cards,
                        numbered = me != null || target != null,
                        title = when {
                            target != null -> "${target.grenade.label} ${target.name}"
                            me != null -> "Near you"
                            else -> "Quick picks"
                        },
                        subtitle = when {
                            target != null -> "Pick where to throw from"
                            me != null -> "Throws from close to where you are"
                            else -> "Tap the map where you are, or tap a landing spot"
                        },
                        onBack = if (target != null) ({ targetId = null }) else null,
                        loadImage = repo::loadImage,
                        onOpen = { selectedId = it.id },
                        modifier = m,
                    )
                } else if (browsing && !pro && pick != null) {
                    BeginnerPane(
                        cards = cards,
                        current = pick,
                        target = target,
                        hasMe = me != null,
                        radar = map.radar,
                        loadImage = repo::loadImage,
                        onPick = { pickId = it.lineup.id },
                        onBack = { targetId = null; pickId = null },
                        onWalkthrough = { walkthroughId = it.id },
                        onDetails = { selectedId = it.id },
                        modifier = m,
                    )
                } else if (browsing && !pro) {
                    BeginnerGuide(hasSpots = targets.isNotEmpty(), modifier = m)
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
                    listPane(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    radarPane(
                        Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp)
                            .size(min(w, h * 0.55f)),
                    )
                    listPane(Modifier.weight(1f))
                }
            }
          }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).safeDrawingPadding())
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

/** PRO amber / BEGINNER teal; tap to switch. */
@Composable
private fun ModePill(mode: UiMode, onToggle: () -> Unit) {
    val pro = mode == UiMode.PRO
    val fg = if (pro) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
    val bg = if (pro) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer
    val shape = RoundedCornerShape(50)
    Text(
        mode.label.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = fg,
        letterSpacing = 1.sp,
        modifier = Modifier
            .padding(horizontal = 4.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, fg.copy(alpha = 0.6f), shape)
            .clickable(onClickLabel = "Switch interface mode", onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/** Compact one-line search that fits the top bar; the close button clears, then hides it. */
@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, onClear: () -> Unit, modifier: Modifier = Modifier) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        modifier
            .height(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text("Search lineups", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        IconButton(onClick = onClear, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Filled.Close, contentDescription = if (value.isEmpty()) "Close search" else "Clear search", modifier = Modifier.size(18.dp))
        }
    }
}

/** Pro: a 2-column grid of cue cards, numbered like the radar markers. */
@Composable
private fun CueGrid(
    cards: List<CueCard>,
    numbered: Boolean,
    title: String,
    subtitle: String?,
    onBack: (() -> Unit)?,
    loadImage: (String) -> ImageBitmap?,
    onOpen: (Lineup) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    subtitle?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                onBack?.let { TextButton(onClick = it) { Text("All spots") } }
            }
        }
        items(cards.size, key = { cards[it].lineup.id }) { i ->
            val c = cards[i]
            CueCardView(c, numbered = numbered, emphasised = i == 0, loadImage = loadImage, onClick = { onOpen(c.lineup) })
        }
    }
}

@Composable
private fun CueCardView(
    c: CueCard,
    numbered: Boolean,
    emphasised: Boolean,
    loadImage: (String) -> ImageBitmap?,
    onClick: () -> Unit,
) {
    val l = c.lineup
    val image = remember(l.image) { l.image?.let(loadImage) }
    val shape = RoundedCornerShape(12.dp)
    val amber = MaterialTheme.colorScheme.primary
    val teal = MaterialTheme.colorScheme.secondary
    val nadeColor = l.grenade.color
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 108.dp)
            .clip(shape)
            .background(Palette.cueCard)
            .border(if (emphasised) 1.5.dp else 1.dp, if (emphasised) amber else MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick),
    ) {
        if (image != null) {
            Image(
                image, contentDescription = null, contentScale = ContentScale.Crop, alpha = 0.65f,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            // Subtle tactical crosshair & trajectory motif when no aim screenshot is bundled.
            Canvas(Modifier.matchParentSize()) {
                val reticle = Offset(size.width * 0.78f, size.height * 0.34f)
                val radius = size.minDimension * 0.16f
                drawCircle(nadeColor.copy(alpha = 0.16f), radius = radius * 2.2f, center = reticle)
                val arc = Path().apply {
                    moveTo(size.width * 0.12f, size.height * 0.88f)
                    quadraticTo(size.width * 0.42f, size.height * 0.28f, reticle.x, reticle.y)
                }
                drawPath(
                    arc,
                    color = nadeColor.copy(alpha = 0.25f),
                    style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
                )
                val crossColor = Color(0xFF5DFF8A).copy(alpha = 0.32f)
                val stroke = 1.5.dp.toPx()
                drawCircle(
                    crossColor,
                    radius = radius,
                    center = reticle,
                    style = Stroke(width = stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))),
                )
                drawLine(crossColor, Offset(reticle.x - radius * 1.4f, reticle.y), Offset(reticle.x + radius * 1.4f, reticle.y), strokeWidth = stroke)
                drawLine(crossColor, Offset(reticle.x, reticle.y - radius * 1.4f), Offset(reticle.x, reticle.y + radius * 1.4f), strokeWidth = stroke)
            }
        }
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(listOf(Color(0xB80E0D0B), Color(0xDB0E0D0B), Color(0xF20E0D0B))),
            ),
        )
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    if (numbered) "${c.number}. ${l.title}" else l.title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = nadeColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 4.dp),
                )
                Text(
                    c.pill,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (emphasised) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    modifier = Modifier
                        .background(
                            if (emphasised) amber else MaterialTheme.colorScheme.secondaryContainer,
                            RoundedCornerShape(6.dp),
                        )
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            if (l.placeholder) Text("Unrecorded", style = MaterialTheme.typography.labelSmall, color = Palette.warn)
            CueLine("Stand:", c.stand, teal)
            CueLine("Aim:", c.aim, amber)
        }
    }
}

@Composable
private fun CueLine(label: String, value: String, labelColor: Color) {
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = labelColor, fontWeight = FontWeight.Bold)) { append(label) }
            append(" ")
            append(value)
        },
        style = MaterialTheme.typography.bodySmall,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Beginner: the situation strip, then the cue HUD for the picked lineup. */
@Composable
private fun BeginnerPane(
    cards: List<CueCard>,
    current: CueCard,
    target: Target?,
    hasMe: Boolean,
    radar: Radar,
    loadImage: (String) -> ImageBitmap?,
    onPick: (CueCard) -> Unit,
    onBack: () -> Unit,
    onWalkthrough: (Lineup) -> Unit,
    onDetails: (Lineup) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (target != null) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${target.grenade.label} ${target.name}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onBack) { Text("All spots") }
            }
        } else if (!hasMe) {
            Text(
                "Starter throws · tap the map where you're standing for nearby ones",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp).padding(top = 4.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (c in cards) SituationChip(c, c.lineup.id == current.lineup.id) { onPick(c) }
        }
        key(current.lineup.id) {
            CueHud(
                l = current.lineup,
                radar = radar,
                loadImage = loadImage,
                onWalkthrough = { onWalkthrough(current.lineup) },
                onDetails = { onDetails(current.lineup) },
            )
        }
    }
}

@Composable
private fun SituationChip(c: CueCard, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Text(
        "${c.number}. ${c.lineup.title}",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        modifier = Modifier
            .clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

/** One cue at a time: header, big instruction, Stance / Move / Click tiles, Walkthrough and Next cue. */
@Composable
private fun CueHud(
    l: Lineup,
    radar: Radar,
    loadImage: (String) -> ImageBitmap?,
    onWalkthrough: () -> Unit,
    onDetails: () -> Unit,
) {
    val cues = remember(l, radar) { QuickPicks.cues(l, radar) }
    var index by rememberSaveable(l.id) { mutableStateOf(0) }
    if (cues.isEmpty()) return
    val i = index.coerceIn(0, cues.size - 1)
    val cue = cues[i]
    val last = i == cues.size - 1
    val image = remember(l.image) { l.image?.let(loadImage) }
    val teal = MaterialTheme.colorScheme.secondary
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .padding(horizontal = 12.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f))
            .border(1.dp, teal.copy(alpha = 0.6f), shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                QuickPicks.cueHeader(i, cues),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = teal,
                letterSpacing = 1.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                QuickPicks.tag(l),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.3f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        Text(cue.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        cue.detail?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (cue.kind == Cue.Kind.AIM && image != null) {
            Image(
                image, contentDescription = "Aim point", contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CueTile("Stance", QuickPicks.stanceWord(l), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
            CueTile("Move", QuickPicks.moveWord(l), MaterialTheme.colorScheme.primary, Modifier.weight(1f))
            CueTile("Click", QuickPicks.clickWord(l), teal, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onWalkthrough, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Walkthrough", maxLines = 1, modifier = Modifier.padding(start = 6.dp))
            }
            OutlinedButton(onClick = { index = if (last) 0 else i + 1 }, modifier = Modifier.weight(1f)) {
                Text(if (last) "Start over" else "Next cue", maxLines = 1)
                if (!last) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            }
        }
        TextButton(onClick = onDetails, modifier = Modifier.align(Alignment.End)) { Text("Details") }
    }
}

@Composable
private fun CueTile(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier
            .background(Color.Black.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
            .padding(vertical = 8.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = color,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Beginner with nothing picked yet: say what to do first. */
@Composable
private fun BeginnerGuide(hasSpots: Boolean, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(12.dp)
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f))
                .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f), shape)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Filled.Place, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
            Text("Tap the map where you're standing", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                if (hasSpots) "You'll get the throws you can do from there, one cue at a time. " +
                    "Or tap a grenade icon on the map to pick where you want it to land."
                else "No lineups match your filters. Try another grenade or side.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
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
            else "No $g lineups yet. Open the menu and tap Add lineup to record one.",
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
                if (me == null) "Tap the map where you are to see throws near you, or tap a landing spot."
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

@Composable
private fun MenuHeader(text: String) {
    Text(
        text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
    )
}

@Composable
private fun MenuItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    NavigationDrawerItem(
        label = { Text(label) },
        icon = { Icon(icon, contentDescription = null) },
        selected = false,
        onClick = onClick,
    )
}

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.TopCenter) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * One lineup: header (grenade, favourite, close), title, the primary actions (Walkthrough,
 * playlist), the instructions, other throws from the same spot, and a separate Manage section.
 */
@Composable
private fun LineupDetail(
    l: Lineup,
    repo: LineupRepository,
    favourite: Boolean,
    onToggleFavourite: () -> Unit,
    mine: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onRecord: () -> Unit,
    onWalkthrough: () -> Unit,
    onCopied: (String) -> Unit,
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
            .padding(top = 4.dp, bottom = 32.dp),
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
            IconButton(onClick = onToggleFavourite) {
                if (favourite) Icon(Icons.Filled.Star, contentDescription = "Remove from favourites", tint = Palette.warn)
                else Icon(Icons.Outlined.Star, contentDescription = "Add to favourites", tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
            }
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close") }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(l.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text("From ${l.fromName} to ${l.targetName}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!repo.cardLayout) l.positionHint?.let { Text("Position: $it") }
        if (l.placeholder) {
            Text(
                "Not recorded yet. The spot is approximate and there's no aim point. On a practice server, stand here, aim, and tap Record this lineup below.",
                color = Palette.warn,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Palette.warn.copy(alpha = 0.10f), MaterialTheme.shapes.small)
                    .padding(10.dp),
            )
        }
        // Primary actions.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onWalkthrough) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Walkthrough", modifier = Modifier.padding(start = 6.dp))
            }
            PlaylistButton(l, playlists, onToggleIn, onNewPlaylist)
        }
        CardLayoutSwitch(repo)
        ThrowInstructions(l, repo, onCopied)
        if (sameSpot.isNotEmpty()) {
            Text("Also from this spot", style = MaterialTheme.typography.titleSmall)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (o in sameSpot) {
                    AssistChip(
                        onClick = { onOpen(o) },
                        label = { Text(o.title, maxLines = 1) },
                        leadingIcon = { Dot(o.grenade.color) },
                    )
                }
            }
        }
        if (l.placeholder || mine) {
            HorizontalDivider(Modifier.padding(top = 8.dp))
            Text("Manage", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (l.placeholder) {
                OutlinedButton(onClick = onRecord) { Text("Record this lineup") }
            }
            if (mine) {
                if (confirmDelete) {
                    Text(
                        "Delete this lineup? This can't be undone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onDelete,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                        ) { Text("Delete") }
                        TextButton(onClick = { confirmDelete = false }) { Text("Keep it") }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onEdit) {
                            Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("Edit", modifier = Modifier.padding(start = 6.dp))
                        }
                        TextButton(onClick = { confirmDelete = true }) {
                            Icon(
                                Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.error,
                            )
                            Text("Delete", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Aim screenshot, numbered steps and the practice-server command for one throw.
 * [onCopied] confirms a copied command (a snackbar); without one, a short toast.
 */
@Composable
internal fun ThrowInstructions(l: Lineup, repo: LineupRepository, onCopied: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    val notify: (String) -> Unit = onCopied ?: { msg -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    if (repo.cardLayout) { InstructionCards(l, repo, notify); return }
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
                    onClick = { clipboard.setText(AnnotatedString(setpos)); notify("Command copied") },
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
