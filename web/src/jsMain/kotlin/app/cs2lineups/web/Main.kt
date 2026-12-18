package app.cs2lineups.web

import app.cs2lineups.core.Playlists
import app.cs2lineups.core.QuickPicks
import app.cs2lineups.core.RadarOrientation
import app.cs2lineups.core.UiMode
import app.cs2lineups.core.Aim
import app.cs2lineups.core.ArchiveApplyResult
import app.cs2lineups.core.ArchiveEntryMeta
import app.cs2lineups.core.ArchiveImportPreview
import app.cs2lineups.core.ArchiveMediaEntry
import app.cs2lineups.core.GamePhase
import app.cs2lineups.core.GamePhases
import app.cs2lineups.core.Grenade
import app.cs2lineups.core.ImportApplyResult
import app.cs2lineups.core.ImportOptions
import app.cs2lineups.core.ImportPreview
import app.cs2lineups.core.Level
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LineupExchange
import app.cs2lineups.core.LineupFilter
import app.cs2lineups.core.MapData
import app.cs2lineups.core.MapParser
import app.cs2lineups.core.Maps
import app.cs2lineups.core.ParsedImportFile
import app.cs2lineups.core.ParsedPortableArchive
import app.cs2lineups.core.PickResult
import app.cs2lineups.core.PortableArchive
import app.cs2lineups.core.PortableArchiveManifest
import app.cs2lineups.core.Side
import app.cs2lineups.core.Target
import app.cs2lineups.core.Targets
import app.cs2lineups.core.WorldPos
import app.cs2lineups.core.ZipCodec
import app.cs2lineups.core.ZipEntryInput
import app.cs2lineups.core.ZipIndexEntry
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array
import org.khronos.webgl.get
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLImageElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.url.URL
import org.w3c.files.Blob
import org.w3c.files.BlobPropertyBag
import org.w3c.files.File
import org.w3c.files.FilePropertyBag
import kotlin.js.Date
import kotlin.js.Promise
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class Mode { BROWSE, PICK_FROM, PICK_TARGET }

private fun byId(id: String) = document.getElementById(id) as HTMLElement

/** The whole web app: one state, re-rendered on change (the map canvas just redraws). */
private object App {
    lateinit var map: MapData
    val loaded get() = ::map.isInitialized
    var image: HTMLImageElement? = null
    var lowerImage: HTMLImageElement? = null
    var userLineups = mutableListOf<Lineup>()
    var storageError: String? = null
    var corruptedRaw: String? = null
    var favourites = emptySet<String>()

    var grenades = setOf(Store.defaultGrenade)
    var side = Store.defaultSide
    var phase: GamePhase? = null
    var phaseMenuOpen = false
    var query = ""
    var favouritesOnly = false
    var level = Level.UPPER
    var me: WorldPos? = null
    var targetId: String? = null
    var selectedId: String? = null
    var mode = Mode.BROWSE
    var draft = emptyList<WorldPos>()
    var searchOpen = false
    var showAllMatches = false
    var browseSpots = false
    /** Simple: the situation card picked (default: the first) and which cue of it is showing. */
    var pickId: String? = null
    var cueIndex = 0

    val radar = Radar(
        byId("radar") as HTMLCanvasElement,
        onMapTap = ::mapTap,
        onTargetTap = { targetId = it.id; selectedId = null; pickId = null; cueIndex = 0; render() },
        // Simple: a numbered throw becomes the picked one (cue HUD); Advanced opens it.
        onOptionTap = {
            if (Store.uiMode == UiMode.ADVANCED) selectedId = it.id else { pickId = it.id; cueIndex = 0 }
            render()
        },
        onZoomChanged = { byId("resetZoom").hidden = !it },
    )

    val allLineups: List<Lineup>
        get() {
            val replaced = userLineups.mapNotNull { it.replaces }.toSet()
            return map.lineups.filter { it.id !in replaced && (Store.showUnrecorded || !it.placeholder) } + userLineups
        }

    val filter get() = LineupFilter(
        query = query,
        grenades = grenades,
        side = side,
        phase = phase,
        favouritesOnly = favouritesOnly,
        includeUnrecorded = Store.uiMode == UiMode.ADVANCED,
    )
    /** Simple's curated set (common landing spots, forgiving throws) plus your own lineups and favourites. */
    private var simpleKey: Pair<List<Lineup>, Set<String>>? = null
    private var simpleCache = emptySet<String>()
    private fun simpleIds(all: List<Lineup>): Set<String> {
        val key = all to favourites
        if (key != simpleKey) {
            simpleCache = QuickPicks.simpleSet(all) { isMine(it) || it.id in favourites }
            simpleKey = key
        }
        return simpleCache
    }
    private val baseWithoutPhase: List<Lineup> get() {
        val all = allLineups
        val shown = filter.copy(phase = null).apply(all, favourites)
        if (Store.uiMode == UiMode.ADVANCED) return shown
        val ids = simpleIds(all)
        return shown.filter { it.id in ids }
    }
    val visible: List<Lineup> get() {
        val base = baseWithoutPhase
        val p = phase ?: return base
        return base.filter { p in GamePhases.of(it) }
    }
    val targets get() = Targets.group(visible)
    val target get() = targets.firstOrNull { it.id == targetId }
    val selected get() = selectedId?.let { id -> allLineups.firstOrNull { it.id == id } }
    /** Grenade for a new lineup: the only selected one, else smoke. */
    val grenade get() = grenades.singleOrNull() ?: Grenade.SMOKE

    fun loadMap(id: String) {
        window.fetch("maps/$id.json").then { it.text() }.then { text ->
            map = MapParser.parse(text)
            Store.mapId = map.id
            refreshStoredLineups()
            favourites = Store.favourites(map.id)
            image = loadImage(map.radar.image)
            lowerImage = map.radar.lowerImage?.let(::loadImage)
            grenades = setOf(Store.defaultGrenade); side = Store.defaultSide
            phase = null; phaseMenuOpen = false
            query = ""; (byId("search") as HTMLInputElement).value = ""; searchOpen = false
            favouritesOnly = false; level = Level.UPPER; me = null; targetId = null; selectedId = null
            mode = Mode.BROWSE; draft = emptyList(); pickId = null; cueIndex = 0; showAllMatches = false; browseSpots = false
            (byId("mapSelect") as HTMLSelectElement).value = map.id
            render()
            TeamViews.mapLoaded()
        }.catch { toast("Couldn't load that map. Check your connection and try again.") }
    }

    private fun loadImage(path: String) = (document.createElement("img") as HTMLImageElement).apply {
        onload = { render(); Unit }
        src = path
    }

    fun mapTap(p: WorldPos) {
        when (mode) {
            Mode.BROWSE -> { me = p; targetId = null; selectedId = null; pickId = null; cueIndex = 0; showAllMatches = false; browseSpots = false }
            Mode.PICK_FROM -> { draft = listOf(p); mode = Mode.PICK_TARGET }
            Mode.PICK_TARGET -> {
                draft = draft + p
                openForm(Lineup(
                    id = Store.newId(), title = "", grenade = grenade, side = side ?: Side.T,
                    from = draft[0], fromName = "", target = p, targetName = "", aim = Aim(""),
                ))
            }
        }
        render()
    }

    fun clearPos() { me = null; targetId = null; selectedId = null; pickId = null; cueIndex = 0; showAllMatches = false; render() }

    fun cancelAdd() { mode = Mode.BROWSE; draft = emptyList(); render() }

    fun refreshStoredLineups() {
        when (val res = Store.loadLineups(map.id)) {
            is StoreLoadResult.Ok -> {
                userLineups = res.lineups.toMutableList()
                storageError = null
                corruptedRaw = null
            }
            is StoreLoadResult.Corrupted -> {
                userLineups = mutableListOf()
                storageError = res.message
                corruptedRaw = res.raw
            }
        }
    }

    fun saveLineup(l: Lineup) {
        if (storageError != null) { toast("Recover or reset corrupted lineups before saving"); return }
        val next = userLineups.toMutableList()
        val i = next.indexOfFirst { it.id == l.id }
        if (i >= 0) next[i] = l else next.add(l)
        runCatching { Store.saveLineups(map.id, next) }
            .onFailure { toast(it.message ?: "Couldn't save lineup"); return }
        userLineups = next
        mode = Mode.BROWSE; draft = emptyList()
        if (grenades.isNotEmpty() && l.grenade !in grenades) grenades = grenades + l.grenade
        targetId = targets.firstOrNull { t -> t.lineups.any { it.id == l.id } }?.id
        selectedId = l.id
        render()
    }

    fun deleteLineup(l: Lineup) {
        if (storageError != null) { toast("Recover or reset corrupted lineups before deleting"); return }
        val next = userLineups.filterNot { it.id == l.id }.toMutableList()
        runCatching { Store.saveLineups(map.id, next) }
            .onFailure { toast(it.message ?: "Couldn't delete lineup"); return }
        userLineups = next
        if (l.id in favourites) toggleFavourite(l.id)
        Store.playlists(map.id).let { ps -> if (ps.any { l.id in it.lineupIds }) Store.savePlaylists(map.id, ps.map { Playlists.remove(it, l.id) }) }
        l.image?.let(Store::deleteImage)
        selectedId = null
        render()
    }

    fun toggleFavourite(id: String) {
        favourites = if (id in favourites) favourites - id else favourites + id
        Store.saveFavourites(map.id, favourites)
        render()
    }

    fun isMine(l: Lineup) = userLineups.any { it.id == l.id }

    fun render() {
        if (!::map.isInitialized) return
        val selected = selected
        val target = target
        val hasLower = map.radar.hasLowerLevel
        val shownLevel = if (hasLower) level else Level.UPPER
        val browsing = mode == Mode.BROWSE
        val simple = Store.uiMode == UiMode.SIMPLE
        val pickResult = if (!browsing) PickResult(emptyList(), 0)
        else if (simple) QuickPicks.simpleCardsWithTotal(visible, me, target)
        else QuickPicks.cardsWithTotal(visible, me, target, QuickPicks.LIMIT)
        val radarCards = pickResult.cards.take(QuickPicks.LIMIT)
        val cards = if (browsing && showAllMatches) QuickPicks.allMatching(visible, me, target) else pickResult.cards
        val totalMatching = if (target != null) cards.size else pickResult.totalMatching
        val canShowAll = browsing && target == null && totalMatching > pickResult.cards.size
        val pick = if (simple) cards.firstOrNull { it.lineup.id == pickId } ?: cards.firstOrNull() else null
        renderTop(browsing, simple)
        renderControls()
        renderLevel(hasLower, shownLevel)
        val options = target?.let { Targets.throwOptions(it, me) }.orEmpty()
        val floorHint = if (hasLower) (if (shownLevel == Level.LOWER) ", lower floor" else ", upper floor") else ""
        byId("radar").setAttribute(
            "aria-label",
            "${map.displayName}$floorHint radar. ${targets.size} landing spot${if (targets.size == 1) "" else "s"} visible. " +
                "Tap to mark your position or select a spot, or use the selectable list in the panel.",
        )
        radar.scene = RadarScene(
            map = map,
            image = if (shownLevel == Level.LOWER) lowerImage ?: image else image,
            targets = if (browsing) targets else emptyList(),
            reachable = { t -> me?.let { Targets.reachable(t, it) } ?: true },
            selectedTarget = if (browsing) target else null,
            options = if (browsing) options.map { it.lineup } else emptyList(),
            me = if (browsing) me else null,
            picking = !browsing,
            draft = draft,
            level = if (hasLower && browsing) shownLevel else null,
            highlighted = selected ?: pick?.lineup,
            // Numbered trajectories capped at QuickPicks.LIMIT so the radar stays uncluttered.
            cards = if (browsing && me != null && target == null) radarCards else emptyList(),
            guide = if (browsing && simple) pick?.lineup else null,
            quarterTurns = if (Store.rotateMapBySide) RadarOrientation.quarterTurns(map, side) else 0,
        )
        val panel = byId("panel")
        val prevSitScroll = (panel.querySelector(".situations") as? HTMLElement)?.scrollLeft ?: 0.0
        panel.clear()
        when {
            selected != null -> Views.detail(panel, selected)
            !browsing -> Views.targetList(panel)
            browseSpots && target == null -> Views.targetList(panel)
            simple -> QuickViews.simple(panel, cards, totalMatching, showAllMatches, canShowAll, pick, target, cueIndex, me != null)
            cards.isNotEmpty() -> QuickViews.advanced(panel, cards, totalMatching, showAllMatches, canShowAll, target, me != null)
            else -> Views.targetList(panel)
        }
        if (prevSitScroll > 0.0) {
            (panel.querySelector(".situations") as? HTMLElement)?.scrollLeft = prevSitScroll
        }
    }

    /** One-row top bar: map picker or the expanded search field, the mode pill, the search toggle. */
    private fun renderTop(browsing: Boolean, simple: Boolean) {
        val searching = browsing && searchOpen
        byId("mapPick").hidden = searching
        byId("searchBox").hidden = !searching
        byId("searchBtn").apply {
            hidden = !browsing
            className = if (query.isNotEmpty()) "icon on" else "icon"
            setAttribute("aria-expanded", searching.toString())
        }
        byId("modePill").apply {
            textContent = Store.uiMode.label.uppercase()
            className = if (simple) "pill simple" else "pill advanced"
            setAttribute("aria-label", "Interface: ${Store.uiMode.label}. Tap to switch.")
        }
        byId("clearPos").hidden = !(browsing && me != null)
        byId("resetZoom").hidden = !radar.zoomed
    }

    fun toggleSearch() {
        searchOpen = !searchOpen
        render()
        if (searchOpen) (byId("search") as HTMLInputElement).focus()
    }

    fun clearSearch() {
        query = ""; (byId("search") as HTMLInputElement).value = ""; searchOpen = false; targetId = null; showAllMatches = false
        render()
    }

    fun setUiMode(m: UiMode) {
        Store.uiMode = m; targetId = null; selectedId = null; pickId = null; cueIndex = 0; showAllMatches = false; browseSpots = false; phaseMenuOpen = false
        render()
    }

    private class BrowseControls(
        val phaseBtn: HTMLElement,
        val phaseBtnText: HTMLElement,
        val phaseMenu: HTMLElement,
        val grenadeBtns: Map<Grenade, HTMLElement>,
        val sideBtns: Map<Side?, HTMLElement>,
        val favBtn: HTMLElement,
        val errorSlot: HTMLElement,
    )

    private var browseControls: BrowseControls? = null

    private fun buildBrowseControls(c: HTMLElement): BrowseControls {
        lateinit var phaseBtn: HTMLElement
        lateinit var phaseBtnText: HTMLElement
        lateinit var phaseMenu: HTMLElement
        val grenadeBtns = LinkedHashMap<Grenade, HTMLElement>()
        val sideBtns = LinkedHashMap<Side?, HTMLElement>()
        lateinit var favBtn: HTMLElement

        c.clear()
        c.add("div", "controlsbar") {
            add("div", "phasewrap") {
                addEventListener("click", { e -> e.stopPropagation() })
                phaseBtn = add("button", "phasebtn") {
                    setAttribute("type", "button")
                    setAttribute("aria-haspopup", "menu")
                    phaseBtnText = add("span", text = "All phases")
                    add("span", "caret", "▾")
                    addEventListener("click", {
                        phaseMenuOpen = !phaseMenuOpen
                        renderControls()
                    })
                }
                phaseMenu = add("div", "phasemenu") {
                    setAttribute("role", "menu")
                    hidden = true
                }
            }
            add("div", "chips scrollrow grow") {
                for (g in Grenade.entries) {
                    grenadeBtns[g] = chip(g.label, g in grenades, icon = Icons.grenadeSvg(g, 16)) {
                        grenades = if (g in grenades) grenades - g else grenades + g
                        targetId = null; showAllMatches = false
                        render()
                    }
                }
                add("div", "sidegroup") {
                    setAttribute("role", "group"); setAttribute("aria-label", "Side filter")
                    for (s in listOf<Side?>(null, Side.T, Side.CT)) {
                        val label = s?.label ?: "All"
                        sideBtns[s] = chip(label, side == s) {
                            side = s; targetId = null; showAllMatches = false
                            render()
                        }.apply {
                            setAttribute("aria-label", if (s == null) "All sides" else "${s.label} side")
                        }
                    }
                }
                favBtn = add("button", "chip fav") {
                    setAttribute("type", "button")
                    addEventListener("click", {
                        favouritesOnly = !favouritesOnly; targetId = null; showAllMatches = false
                        render()
                    })
                }
            }
        }
        val errorSlot = c.add("div", "storage-err-slot")
        return BrowseControls(phaseBtn, phaseBtnText, phaseMenu, grenadeBtns, sideBtns, favBtn, errorSlot)
    }

    /** Always-visible phase switcher + persistent scrollable filter bar (never resets scrollLeft on tap). */
    private fun renderControls() {
        val c = byId("controls")
        if (mode == Mode.BROWSE) {
            val ctrl = browseControls?.takeIf { it.phaseBtn.parentElement != null } ?: buildBrowseControls(c).also {
                browseControls = it
            }
            val pool = baseWithoutPhase
            val allCount = pool.size
            val counts = GamePhase.entries.associateWith { p -> pool.count { p in GamePhases.of(it) } }
            val currentLabel = phase?.shortLabel ?: "All phases"
            val fullLabel = phase?.label ?: "All phases"

            ctrl.phaseBtn.apply {
                className = if (phase != null) "phasebtn on" else "phasebtn"
                setAttribute("aria-expanded", phaseMenuOpen.toString())
                setAttribute("aria-label", "Round phase: $fullLabel")
            }
            ctrl.phaseBtnText.textContent = currentLabel
            ctrl.phaseMenu.hidden = !phaseMenuOpen
            if (phaseMenuOpen) {
                ctrl.phaseMenu.clear()
                fun option(p: GamePhase?, title: String, count: Int) {
                    ctrl.phaseMenu.add("button", if (phase == p) "phaseopt on" else "phaseopt") {
                        setAttribute("type", "button")
                        setAttribute("role", "menuitemradio")
                        setAttribute("aria-checked", (phase == p).toString())
                        add("span", "grow", title)
                        add("small", text = count.toString())
                        addEventListener("click", {
                            phase = p
                            phaseMenuOpen = false
                            targetId = null; pickId = null; cueIndex = 0; showAllMatches = false
                            render()
                        })
                    }
                }
                option(null, "All phases", allCount)
                for (p in GamePhase.entries) option(p, p.label, counts[p] ?: 0)
            }

            for ((g, btn) in ctrl.grenadeBtns) {
                val on = g in grenades
                btn.className = if (on) "chip on" else "chip"
                btn.setAttribute("aria-pressed", on.toString())
            }
            for ((s, btn) in ctrl.sideBtns) {
                val on = side == s
                btn.className = if (on) "chip on" else "chip"
                btn.setAttribute("aria-pressed", on.toString())
            }
            ctrl.favBtn.apply {
                className = if (favouritesOnly) "chip fav on" else "chip fav"
                setAttribute("aria-pressed", favouritesOnly.toString())
                setAttribute("aria-label", if (favouritesOnly) "Showing favourites only" else "Favourites only")
                setAttribute("title", "Favourites only")
                clear()
                appendChild(Icons.svg(if (favouritesOnly) Icons.STAR else Icons.STAR_BORDER, 20))
            }

            ctrl.errorSlot.clear()
            renderStorageErrorInto(ctrl.errorSlot)
        } else {
            browseControls = null
            c.clear()
            c.add("div", "chips scrollrow") {
                for (g in Grenade.entries) chip(g.label, g == grenade, icon = Icons.grenadeSvg(g, 16)) { grenades = setOf(g); render() }
            }
            c.add("div", "banner") {
                add("span", text = if (mode == Mode.PICK_FROM) "Step 1 of 2: tap where you throw from" else "Step 2 of 2: tap where the grenade lands")
                button("Cancel", "link") { cancelAdd() }
            }
            renderStorageErrorInto(c)
        }
    }

    private fun renderStorageErrorInto(host: HTMLElement) {
        storageError?.let { err ->
            host.add("div", "errbox") {
                add("div", text = "Saved ${map.displayName} lineups couldn't be read ($err). Your saved data was kept intact.")
                add("div", "actions") {
                    button("Download backup", "btn small") {
                        val raw = corruptedRaw ?: return@button
                        val name = "${map.id.removePrefix("de_")}-corrupted.json"
                        val a = el("a") {
                            setAttribute("download", name)
                            setAttribute("href", URL.createObjectURL(Blob(arrayOf(raw), BlobPropertyBag("application/json"))))
                        }
                        a.click()
                    }
                    button("Reset & keep backup", "btn small danger-outline") {
                        if (window.confirm("Keep a backup copy in browser storage and reset saved ${map.displayName} lineups to empty?")) {
                            Store.backupCorruptedAndReset(map.id)
                            refreshStoredLineups()
                            render()
                            toast("Backed up corrupted data and reset")
                        }
                    }
                }
            }
        }
    }

    private fun HTMLElement.chip(
        text: String,
        on: Boolean,
        dot: String? = null,
        icon: Element? = null,
        onTap: () -> Unit,
    ) = button(text, if (on) "chip on" else "chip") { onTap() }.apply {
        setAttribute("aria-pressed", on.toString())
        when {
            icon != null -> insertBefore(icon, firstChild)
            dot != null -> insertBefore(el("span", "dot") { style.background = dot }, firstChild)
        }
    }

    private fun renderLevel(hasLower: Boolean, shown: Level) {
        val box = byId("level")
        box.clear()
        box.hidden = !hasLower
        if (hasLower) box.chips(listOf(Level.UPPER, Level.LOWER), { it == shown }, { if (it == Level.UPPER) "Upper" else "Lower" }) { level = it; render() }
    }

    fun openForm(l: Lineup) = Views.form(l, onSave = ::saveLineup, onCancel = ::cancelAdd)

    fun startAdd() { mode = Mode.PICK_FROM; draft = emptyList(); targetId = null; selectedId = null; searchOpen = false; render() }

    private val ioScope = MainScope()

    fun export() {
        if (!WebAccount.enabled || WebAccount.email == null) { toast("Sign in to import or export lineups"); return }
        if (userLineups.isEmpty()) { toast("You haven't added any lineups yet"); return }
        val text = LineupExchange.encode(map.id, userLineups.map { it.copy(image = null) })
        val name = "${map.id.removePrefix("de_")}-lineups.json"
        shareOrDownload(Blob(arrayOf(text), BlobPropertyBag("application/json")), name, "application/json")
        toast("Exported ${userLineups.size} lineup${if (userLineups.size == 1) "" else "s"} (JSON only, excludes media)")
    }

    fun exportBackup() {
        if (!WebAccount.enabled || WebAccount.email == null) { toast("Sign in to import or export lineups"); return }
        val playlists = Store.playlists(map.id)
        if (userLineups.isEmpty() && playlists.isEmpty()) {
            toast("You haven't added any lineups or playlists yet")
            return
        }
        ioScope.launch {
            runCatching {
                val usedNames = HashSet<String>()
                val seenRefs = HashSet<String>()
                val mediaEntries = mutableListOf<ArchiveMediaEntry>()
                val zipInputs = mutableListOf<ZipEntryInput>()
                for (l in userLineups) {
                    val ref = l.image ?: continue
                    if (!ref.startsWith(Store.PREFIX) || !seenRefs.add(ref)) continue
                    val blob = Store.loadImage(ref).await() ?: continue
                    val bytes = blobToBytes(blob)
                    val safeName = PortableArchive.safeArchiveMediaFilename(ref, "img", usedNames)
                    val path = PortableArchive.MEDIA_DIR_PREFIX + safeName
                    mediaEntries += ArchiveMediaEntry(path = path, kind = "image", ref = ref, sizeBytes = bytes.size.toLong())
                    zipInputs += ZipEntryInput(path, bytes)
                }
                val manifest = PortableArchiveManifest(
                    format = PortableArchive.FORMAT_ID,
                    schemaVersion = PortableArchive.CURRENT_SCHEMA_VERSION,
                    map = map.id,
                    exportedAtMs = Date.now().toLong(),
                    lineups = userLineups.toList(),
                    playlists = playlists,
                    media = mediaEntries,
                )
                val allInputs = listOf(
                    ZipEntryInput(PortableArchive.MANIFEST_PATH, PortableArchive.encodeManifest(manifest).encodeToByteArray()),
                ) + zipInputs
                val zipBytes = ZipCodec.writeStore(allInputs)
                val name = "${map.id.removePrefix("de_")}-backup.zip"
                shareOrDownload(bytesToBlob(zipBytes, "application/zip"), name, "application/zip")
                toast("Exported backup: ${userLineups.size} lineups, ${playlists.size} playlists, ${mediaEntries.size} screenshots")
            }.onFailure {
                toast(it.message ?: "Couldn't export backup.")
            }
        }
    }

    fun import(file: File) {
        if (!WebAccount.enabled || WebAccount.email == null) { toast("Sign in to import or export lineups"); return }
        ioScope.launch {
            runCatching {
                val bytes = blobToBytes(file)
                if (PortableArchive.isZipHeader(bytes)) {
                    val index = ZipCodec.readIndex(bytes)
                    val metas = index.map { ArchiveEntryMeta(it.path, it.uncompressedSize) }
                    val entriesByPath = PortableArchive.validateArchiveEntries(metas)
                    val manifestEntry = index.first { it.path == PortableArchive.MANIFEST_PATH }
                    val manifestBytes = readZipEntryBytes(bytes, manifestEntry, PortableArchive.MAX_MANIFEST_BYTES)
                    val manifest = PortableArchive.parseManifest(manifestBytes.decodeToString())
                    for (m in manifest.media) {
                        val actual = entriesByPath[m.path]?.uncompressedSize ?: m.sizeBytes
                        val limit = if (m.kind == "image") PortableArchive.MAX_IMAGE_BYTES else PortableArchive.MAX_VIDEO_BYTES
                        require(m.sizeBytes <= limit && actual <= limit) {
                            "Media entry \"${m.path}\" exceeds ${m.kind} size limit."
                        }
                    }
                    Views.archiveImportPreview(ParsedPortableArchive(manifest, entriesByPath), bytes, index)
                } else {
                    val parsed = LineupExchange.decode(bytes.decodeToString())
                    Views.importPreview(parsed)
                }
            }.onFailure {
                toast(it.message ?: "That file isn't a valid lineup export or backup.")
            }
        }
    }

    fun previewArchiveImport(parsed: ParsedPortableArchive): ArchiveImportPreview {
        val existing = existingLineupsOrThrow(map.id)
        return PortableArchive.prepareArchiveImport(
            parsed = parsed,
            targetMap = map,
            existingUserLineups = existing,
            existingPlaylists = Store.playlists(map.id),
            allowVideos = false,
            newId = Store::newId,
        )
    }

    suspend fun applyArchiveImport(
        parsed: ParsedPortableArchive,
        archiveBytes: ByteArray,
        index: List<ZipIndexEntry>,
        options: ImportOptions,
    ): ArchiveApplyResult {
        val existing = existingLineupsOrThrow(map.id)
        val existingPlaylists = Store.playlists(map.id)
        val preview = PortableArchive.prepareArchiveImport(
            parsed = parsed,
            targetMap = map,
            existingUserLineups = existing,
            existingPlaylists = existingPlaylists,
            allowVideos = false,
            newId = Store::newId,
        )
        preview.blockingReason(options)?.let { throw IllegalArgumentException(it) }

        val indexByPath = index.associateBy { it.path }
        val remap = linkedMapOf<String, String>()
        val createdRefs = mutableListOf<String>()
        try {
            for (plan in preview.mediaToImport) {
                val entry = indexByPath[plan.archivePath]
                    ?: throw IllegalArgumentException("Media ${plan.archivePath} is missing from archive.")
                val mediaBytes = readZipEntryBytes(archiveBytes, entry, PortableArchive.MAX_IMAGE_BYTES)
                require(mediaBytes.size.toLong() == plan.sizeBytes) {
                    "Media ${plan.archivePath} size mismatch."
                }
                val newRef = Store.saveImage(bytesToBlob(mediaBytes, "image/jpeg")).await()
                createdRefs += newRef
                remap[plan.sourceRef] = newRef
            }
            val applied = PortableArchive.applyArchiveImport(
                preview = preview,
                existingUserLineups = existing,
                existingPlaylists = existingPlaylists,
                options = options,
                extractedMediaMap = remap,
                newId = Store::newId,
            )
            Store.saveLineups(map.id, applied.lineupResult.resultingLineups)
            Store.savePlaylists(map.id, applied.resultingPlaylists)
            userLineups = applied.lineupResult.resultingLineups.toMutableList()
            render()
            return applied
        } catch (t: Throwable) {
            createdRefs.forEach { Store.deleteImage(it) }
            throw t
        }
    }

    private fun shareOrDownload(blob: Blob, name: String, mime: String) {
        val file = File(arrayOf(blob), name, FilePropertyBag(type = mime))
        val nav = window.navigator.asDynamic()
        val data: dynamic = js("({})")
        data.files = arrayOf(file)
        if (nav.canShare != null && nav.canShare(data) == true) {
            nav.share(data).catch { }
        } else {
            val a = el("a") { setAttribute("download", name); setAttribute("href", URL.createObjectURL(blob)) }
            a.click()
        }
    }

    private suspend fun blobToBytes(blob: Blob): ByteArray {
        val buf = blob.asDynamic().arrayBuffer().unsafeCast<Promise<ArrayBuffer>>().await()
        val arr = Int8Array(buf)
        return ByteArray(arr.length) { i -> arr[i] }
    }

    private fun bytesToBlob(bytes: ByteArray, mime: String): Blob {
        val arr = Int8Array(bytes.size)
        val dyn = arr.asDynamic()
        for (i in bytes.indices) dyn[i] = bytes[i]
        return Blob(arrayOf(Uint8Array(arr.buffer)), BlobPropertyBag(mime))
    }

    private suspend fun readZipEntryBytes(archiveBytes: ByteArray, entry: ZipIndexEntry, maxBytes: Long): ByteArray {
        if (entry.compressionMethod == 0) {
            return ZipCodec.readStoredEntryBytes(archiveBytes, entry, maxBytes)
        }
        if (entry.compressionMethod == ZipCodec.METHOD_DEFLATE) {
            require(entry.uncompressedSize in 0..maxBytes) { "Entry ${entry.path} exceeds size limit ($maxBytes bytes)." }
            val hasStream = js("typeof DecompressionStream !== 'undefined'") as Boolean
            require(hasStream) { "Compressed backup entry ${entry.path} is not supported in this browser." }
            val raw = ZipCodec.readRawCompressedPayload(archiveBytes, entry, maxBytes * 2)
            val blob = bytesToBlob(raw, "application/octet-stream")
            val buf = inflateRawDeflate(blob).await()
            val arr = Int8Array(buf)
            val out = ByteArray(arr.length) { i -> arr[i] }
            require(out.size.toLong() <= maxBytes && out.size.toLong() == entry.uncompressedSize) {
                "Decompressed size mismatch for ${entry.path}."
            }
            require(ZipCodec.crc32(out) == entry.crc32) {
                "Entry ${entry.path} failed CRC-32 integrity check."
            }
            return out
        }
        throw IllegalArgumentException("Unsupported ZIP compression method ${entry.compressionMethod} for ${entry.path}.")
    }

    private fun inflateRawDeflate(blob: Blob): Promise<ArrayBuffer> {
        val fn: dynamic = js("(function(b){ return new Response(b.stream().pipeThrough(new DecompressionStream('deflate-raw'))).arrayBuffer(); })")
        return fn(blob).unsafeCast<Promise<ArrayBuffer>>()
    }

    private fun existingLineupsOrThrow(targetMapId: String): List<Lineup> {
        if (targetMapId == map.id) {
            storageError?.let { throw IllegalStateException("Saved lineups for ${map.displayName} are corrupted: $it") }
            return userLineups
        }
        return when (val res = Store.loadLineups(targetMapId)) {
            is StoreLoadResult.Ok -> res.lineups
            is StoreLoadResult.Corrupted -> throw IllegalStateException("Saved lineups for $targetMapId are corrupted: ${res.message}")
        }
    }

    fun previewImport(parsed: ParsedImportFile, targetMap: MapData, confirmLegacyMap: Boolean): ImportPreview {
        val existing = existingLineupsOrThrow(targetMap.id)
        return LineupExchange.prepareImport(parsed, targetMap, existing, confirmLegacyMap, Store::newId)
    }

    fun applyImport(parsed: ParsedImportFile, targetMap: MapData, options: ImportOptions): ImportApplyResult {
        val existing = existingLineupsOrThrow(targetMap.id)
        val preview = LineupExchange.prepareImport(parsed, targetMap, existing, options.confirmLegacyMap, Store::newId)
        val result = LineupExchange.applyImport(preview, existing, options, Store::newId)
        Store.saveLineups(targetMap.id, result.resultingLineups)
        if (targetMap.id == map.id) {
            userLineups = result.resultingLineups.toMutableList()
            render()
        } else {
            loadMap(targetMap.id)
        }
        return result
    }

    fun fetchMap(id: String): Promise<MapData> =
        if (loaded && id == map.id) Promise.resolve(map)
        else window.fetch("maps/$id.json").then { it.text() }.then { MapParser.parse(it) }
}

fun toast(msg: String) {
    val t = byId("toast")
    t.textContent = msg
    t.classList.add("show")
    window.setTimeout({ t.classList.remove("show") }, 2800)
}

/** Copies [text] and always confirms with a toast (falls back to a hidden textarea where the Clipboard API is missing). */
fun copy(text: String, done: String) {
    val clip = window.navigator.asDynamic().clipboard
    if (clip?.writeText != null) {
        clip.writeText(text).then { toast(done) }.catch { if (legacyCopy(text)) toast(done) else toast("Couldn't copy") }
    } else toast(if (legacyCopy(text)) done else "Couldn't copy")
}

private fun legacyCopy(text: String): Boolean {
    val t = el("textarea") { setAttribute("readonly", ""); style.position = "fixed"; style.opacity = "0" } as org.w3c.dom.HTMLTextAreaElement
    t.value = text
    document.body!!.appendChild(t)
    t.select()
    val ok = runCatching { document.asDynamic().execCommand("copy") == true }.getOrDefault(false)
    t.remove()
    return ok
}

/** Keeps the screen awake while the app is visible, if the setting is on (needs iOS 16.4+). */
private var wakeLock: dynamic = null
fun applyWakeLock() {
    val api = window.navigator.asDynamic().wakeLock
    if (Store.keepScreenOn && document.asDynamic().visibilityState == "visible" && api != null) {
        if (wakeLock == null) api.request("screen").then { l: dynamic -> wakeLock = l; l.addEventListener("release", { wakeLock = null }) }.catch { }
    } else {
        wakeLock?.release(); wakeLock = null
    }
}

/** Exposed to Views. */
object Actions {
    val map get() = App.map
    val userLineups: List<Lineup> get() = App.userLineups
    val favourites get() = App.favourites
    val me get() = App.me
    val grenades get() = App.grenades
    val filterIsDefault get() = App.filter.copy(grenades = emptySet()).isDefault
    val targets get() = App.targets
    val browseSpots get() = App.browseSpots
    fun selectTarget(t: Target?) {
        App.targetId = t?.id; App.selectedId = null; App.pickId = null; App.cueIndex = 0; App.showAllMatches = false; App.browseSpots = false
        App.render()
    }
    fun toggleShowAllMatches() { App.showAllMatches = !App.showAllMatches; App.render() }
    fun toggleBrowseSpots(show: Boolean = !App.browseSpots) { App.browseSpots = show; App.render() }
    fun selectLineup(l: Lineup?) { App.selectedId = l?.id; App.render() }
    fun toggleFavourite(id: String) = App.toggleFavourite(id)
    val uiMode get() = Store.uiMode
    fun setUiMode(m: UiMode) = App.setUiMode(m)
    /** Simple: pick a situation card (starts its cues from the top). */
    fun pickCard(l: Lineup) { App.pickId = l.id; App.cueIndex = 0; App.render() }
    /** Simple: next cue, wrapping to the first after the last. */
    fun nextCue(count: Int) { App.cueIndex = if (count == 0) 0 else (App.cueIndex + 1) % count; App.render() }
    fun isMine(l: Lineup) = App.isMine(l)
    fun edit(l: Lineup) { App.selectedId = null; App.openForm(l); App.render() }
    fun record(l: Lineup) { App.selectedId = null; App.openForm(l.copy(id = Store.newId(), aim = Aim(""), placeholder = false, replaces = l.id)) }
    fun delete(l: Lineup) = App.deleteLineup(l)
    fun startAdd() = App.startAdd()
    fun export() = App.export()
    fun exportBackup() = App.exportBackup()
    fun import(f: File) = App.import(f)
    fun previewImport(parsed: ParsedImportFile, targetMap: MapData, confirmLegacyMap: Boolean) =
        App.previewImport(parsed, targetMap, confirmLegacyMap)
    fun applyImport(parsed: ParsedImportFile, targetMap: MapData, options: ImportOptions) =
        App.applyImport(parsed, targetMap, options)
    fun previewArchiveImport(parsed: ParsedPortableArchive) = App.previewArchiveImport(parsed)
    suspend fun applyArchiveImport(
        parsed: ParsedPortableArchive,
        archiveBytes: ByteArray,
        index: List<ZipIndexEntry>,
        options: ImportOptions,
    ) = App.applyArchiveImport(parsed, archiveBytes, index, options)
    fun fetchMap(id: String): Promise<MapData> = App.fetchMap(id)
    /** After a sync rewrote saved data: reload this map's own lineups and favourites. */
    fun reloadUserData() {
        if (!App.loaded) return
        App.refreshStoredLineups()
        App.favourites = Store.favourites(App.map.id)
        App.render()
    }
    fun switchMap(id: String) { if (Maps.all.any { it.first == id }) App.loadMap(id) }
    /** Every lineup, unrecorded ones included, for resolving playlists and executes. */
    val everyLineup: List<Lineup> get() = App.map.lineups + App.userLineups
    fun refresh() = App.render()
    /** Radar picture for the upper or lower level, once loaded. */
    fun radarImage(lower: Boolean) = if (lower) App.lowerImage ?: App.image else App.image
    fun settingsChanged() { App.targetId = null; App.selectedId = null; App.render(); applyWakeLock() }
}

private var lastViewportHeightPx = -1

/**
 * Sets `--app-h` dynamically to cover 100% of every viewport, including iPhone standalone PWAs
 * where `100vh`/`100dvh` stop short of the home-indicator / Dynamic Island region.
 */
private fun syncViewportHeight() {
    val win = window.asDynamic()
    val nav = window.navigator.asDynamic()
    val innerH = window.innerHeight.toDouble()
    val innerW = window.innerWidth.toDouble()
    val docH = document.documentElement?.asDynamic()?.clientHeight?.toString()?.toDoubleOrNull() ?: innerH
    val vv = win.visualViewport
    val vvH = vv?.height?.toString()?.toDoubleOrNull() ?: innerH
    val vvScale = vv?.scale?.toString()?.toDoubleOrNull() ?: 1.0
    val keyboardOpen = vv != null && vvScale <= 1.01 && vvH < innerH - 100.0
    val isStandalone = nav.standalone == true || window.matchMedia("(display-mode: standalone)").matches

    var targetH = if (keyboardOpen) vvH else maxOf(innerH, docH)
    if (!keyboardOpen && isStandalone) {
        val sw = win.screen?.width?.toString()?.toDoubleOrNull() ?: innerW
        val sh = win.screen?.height?.toString()?.toDoubleOrNull() ?: innerH
        val landscape = innerW > innerH
        val expectedW = if (landscape) maxOf(sw, sh) else minOf(sw, sh)
        val fullScreenH = if (landscape) minOf(sw, sh) else maxOf(sw, sh)
        if (abs(innerW - expectedW) <= 2.0 && fullScreenH >= targetH && (fullScreenH - targetH) <= 120.0) {
            targetH = fullScreenH
        }
    }

    val px = targetH.roundToInt()
    if (px > 0 && px != lastViewportHeightPx) {
        lastViewportHeightPx = px
        document.documentElement?.asDynamic()?.style?.setProperty("--app-h", "${px}px")
        if (App.loaded) App.radar.draw()
    }
}

fun main() {
    syncViewportHeight()
    window.addEventListener("resize", { syncViewportHeight() })
    window.addEventListener("orientationchange", { window.setTimeout({ syncViewportHeight() }, 120) })
    window.addEventListener("pageshow", { syncViewportHeight() })
    window.asDynamic().visualViewport?.addEventListener("resize", { syncViewportHeight() })

    val select = byId("mapSelect") as HTMLSelectElement
    for ((id, name) in Maps.all) select.appendChild(el("option", text = name) { setAttribute("value", id) })
    select.addEventListener("change", { App.loadMap(select.value) })
    val search = byId("search") as HTMLInputElement
    search.addEventListener("input", { App.query = search.value; App.targetId = null; App.render() })
    byId("menuBtn").apply { setIcon(Icons.MENU); addEventListener("click", { Views.drawer() }) }
    byId("searchBtn").apply { setIcon(Icons.SEARCH); addEventListener("click", { App.toggleSearch() }) }
    byId("searchClear").apply { setIcon(Icons.CLOSE, 20); addEventListener("click", { App.clearSearch() }) }
    byId("modePill").addEventListener("click", { App.setUiMode(if (Store.uiMode == UiMode.ADVANCED) UiMode.SIMPLE else UiMode.ADVANCED) })
    byId("clearPos").apply { insertBefore(Icons.svg(Icons.CLOSE, 16), firstChild); addEventListener("click", { App.clearPos() }) }
    byId("resetZoom").apply { insertBefore(Icons.svg(Icons.REFRESH, 16), firstChild); addEventListener("click", { App.radar.resetZoom() }) }
    window.addEventListener("click", {
        if (App.phaseMenuOpen) {
            App.phaseMenuOpen = false
            App.render()
        }
    })
    window.addEventListener("keydown", { e ->
        if (e.asDynamic().key == "Escape") {
            when {
                App.phaseMenuOpen -> { App.phaseMenuOpen = false; App.render() }
                !Views.closeTop() -> App.cancelAdd()
            }
        }
    })

    TeamViews.install()
    AccountViews.install()
    App.loadMap(Store.mapId?.takeIf { id -> Maps.all.any { it.first == id } } ?: Maps.all[0].first)
    applyWakeLock()
    document.addEventListener("visibilitychange", { applyWakeLock() })
    Views.installHint()
    // Ask the browser not to evict saved lineups under storage pressure.
    val storage = window.navigator.asDynamic().storage
    if (storage?.persist != null) storage.persist()
    window.navigator.asDynamic().serviceWorker?.register("sw.js")?.catch { }
}
