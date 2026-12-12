package app.cs2lineups.web

import app.cs2lineups.core.Playlists
import app.cs2lineups.core.QuickPicks
import app.cs2lineups.core.UiMode
import app.cs2lineups.core.Aim
import app.cs2lineups.core.Grenade
import app.cs2lineups.core.Level
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LineupExchange
import app.cs2lineups.core.LineupFilter
import app.cs2lineups.core.MapData
import app.cs2lineups.core.MapParser
import app.cs2lineups.core.Maps
import app.cs2lineups.core.RadarProjection
import app.cs2lineups.core.Side
import app.cs2lineups.core.Target
import app.cs2lineups.core.Targets
import app.cs2lineups.core.WorldPos
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLImageElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.url.URL
import org.w3c.files.Blob
import org.w3c.files.BlobPropertyBag
import org.w3c.files.File
import org.w3c.files.FilePropertyBag

private enum class Mode { BROWSE, PICK_FROM, PICK_TARGET }

private fun byId(id: String) = document.getElementById(id) as HTMLElement

/** The whole web app: one state, re-rendered on change (the map canvas just redraws). */
private object App {
    lateinit var map: MapData
    val loaded get() = ::map.isInitialized
    var image: HTMLImageElement? = null
    var lowerImage: HTMLImageElement? = null
    var userLineups = mutableListOf<Lineup>()
    var favourites = emptySet<String>()

    var grenades = setOf(Store.defaultGrenade)
    var side = Store.defaultSide
    var query = ""
    var favouritesOnly = false
    var level = Level.UPPER
    var me: WorldPos? = null
    var targetId: String? = null
    var selectedId: String? = null
    var mode = Mode.BROWSE
    var draft = emptyList<WorldPos>()
    var searchOpen = false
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
    val visible: List<Lineup> get() {
        val all = allLineups
        val shown = filter.apply(all, favourites)
        if (Store.uiMode == UiMode.ADVANCED) return shown
        val ids = simpleIds(all)
        return shown.filter { it.id in ids }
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
            userLineups = Store.lineups(map.id).toMutableList()
            favourites = Store.favourites(map.id)
            image = loadImage(map.radar.image)
            lowerImage = map.radar.lowerImage?.let(::loadImage)
            grenades = setOf(Store.defaultGrenade); side = Store.defaultSide
            query = ""; (byId("search") as HTMLInputElement).value = ""; searchOpen = false
            favouritesOnly = false; level = Level.UPPER; me = null; targetId = null; selectedId = null
            mode = Mode.BROWSE; draft = emptyList(); pickId = null; cueIndex = 0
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
            Mode.BROWSE -> { me = p; targetId = null; selectedId = null; pickId = null; cueIndex = 0 }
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

    fun clearPos() { me = null; targetId = null; selectedId = null; pickId = null; cueIndex = 0; render() }

    fun cancelAdd() { mode = Mode.BROWSE; draft = emptyList(); render() }

    fun saveLineup(l: Lineup) {
        val i = userLineups.indexOfFirst { it.id == l.id }
        if (i >= 0) userLineups[i] = l else userLineups.add(l)
        Store.saveLineups(map.id, userLineups)
        mode = Mode.BROWSE; draft = emptyList()
        if (grenades.isNotEmpty() && l.grenade !in grenades) grenades = grenades + l.grenade
        targetId = targets.firstOrNull { t -> t.lineups.any { it.id == l.id } }?.id
        selectedId = l.id
        render()
    }

    fun deleteLineup(l: Lineup) {
        userLineups.removeAll { it.id == l.id }
        Store.saveLineups(map.id, userLineups)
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
        val cards = if (browsing) QuickPicks.cards(visible, me, target, if (simple) 5 else QuickPicks.LIMIT) else emptyList()
        val pick = if (simple) cards.firstOrNull { it.lineup.id == pickId } ?: cards.firstOrNull() else null
        renderTop(browsing, simple)
        renderControls()
        renderLevel(hasLower, shownLevel)
        val options = target?.let { Targets.throwOptions(it, me) }.orEmpty()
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
            // Numbered trajectories for throws near you (a picked landing spot keeps its numbered throw spots).
            cards = if (browsing && me != null && target == null) cards else emptyList(),
            guide = if (browsing && simple) pick?.lineup else null,
        )
        val panel = byId("panel")
        panel.clear()
        when {
            selected != null -> Views.detail(panel, selected)
            !browsing -> Views.targetList(panel)
            simple -> QuickViews.simple(panel, cards, pick, target, cueIndex, me != null)
            cards.isNotEmpty() -> QuickViews.advanced(panel, cards, target, me != null)
            else -> Views.targetList(panel)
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
        query = ""; (byId("search") as HTMLInputElement).value = ""; searchOpen = false; targetId = null
        render()
    }

    fun setUiMode(m: UiMode) { Store.uiMode = m; selectedId = null; pickId = null; cueIndex = 0; render() }

    /** One horizontally scrolling row: grenades, side (cycles Both → T → CT), favourites. */
    private fun renderControls() {
        val c = byId("controls")
        c.clear()
        if (mode == Mode.BROWSE) {
            c.add("div", "chips scrollrow") {
                for (g in Grenade.entries) chip(g.label, g in grenades, dot = g.color) {
                    grenades = if (g in grenades) grenades - g else grenades + g; targetId = null; render()
                }
                chip(side?.label ?: "Both", side != null) {
                    side = when (side) { null -> Side.T; Side.T -> Side.CT; else -> null }; targetId = null; render()
                }.setAttribute("aria-label", "Side: ${side?.label ?: "both"}. Tap to change.")
                add("button", if (favouritesOnly) "chip fav on" else "chip fav") {
                    setAttribute("type", "button"); setAttribute("aria-pressed", favouritesOnly.toString())
                    setAttribute("aria-label", "Favourites only"); setAttribute("title", "Favourites only")
                    appendChild(Icons.svg(if (favouritesOnly) Icons.STAR else Icons.STAR_BORDER, 20))
                    addEventListener("click", { favouritesOnly = !favouritesOnly; targetId = null; render() })
                }
            }
        } else {
            c.add("div", "chips scrollrow") {
                for (g in Grenade.entries) chip(g.label, g == grenade, dot = g.color) { grenades = setOf(g); render() }
            }
            c.add("div", "banner") {
                add("span", text = if (mode == Mode.PICK_FROM) "Step 1 of 2: tap where you throw from" else "Step 2 of 2: tap where the grenade lands")
                button("Cancel", "link") { cancelAdd() }
            }
        }
    }

    private fun HTMLElement.chip(text: String, on: Boolean, dot: String? = null, onTap: () -> Unit) =
        button(text, if (on) "chip on" else "chip") { onTap() }.apply {
            setAttribute("aria-pressed", on.toString())
            if (dot != null) insertBefore(el("span", "dot") { style.background = dot }, firstChild)
        }

    private fun renderLevel(hasLower: Boolean, shown: Level) {
        val box = byId("level")
        box.clear()
        box.hidden = !hasLower
        if (hasLower) box.chips(listOf(Level.UPPER, Level.LOWER), { it == shown }, { if (it == Level.UPPER) "Upper" else "Lower" }) { level = it; render() }
    }

    fun openForm(l: Lineup) = Views.form(l, onSave = ::saveLineup, onCancel = ::cancelAdd)

    fun startAdd() { mode = Mode.PICK_FROM; draft = emptyList(); targetId = null; selectedId = null; searchOpen = false; render() }

    fun export() {
        if (userLineups.isEmpty()) { toast("You haven't added any lineups yet"); return }
        val text = LineupExchange.encode(map.id, userLineups.map { it.copy(image = null) })
        val name = "${map.id.removePrefix("de_")}-lineups.json"
        val file = File(arrayOf(text), name, FilePropertyBag(type = "application/json"))
        val nav = window.navigator.asDynamic()
        val data: dynamic = js("({})")
        data.files = arrayOf(file)
        // Share sheet on phones (save to Files, AirDrop, chat apps); a download elsewhere.
        if (nav.canShare != null && nav.canShare(data) == true) {
            nav.share(data).catch { }
        } else {
            val a = el("a") { setAttribute("download", name); setAttribute("href", URL.createObjectURL(Blob(arrayOf(text), BlobPropertyBag("application/json")))) }
            a.click()
        }
    }

    fun import(file: File) {
        file.asDynamic().text().then { text: String ->
            val n = runCatching { importText(text) }.getOrElse { toast("That file isn't a lineup export."); return@then }
            toast(if (n == 0) "No ${map.displayName} lineups in that file" else "Imported $n lineup${if (n == 1) "" else "s"}")
            render()
        }
    }

    /** Same rules as the Android import: only lineups on this map's radar, fresh ids for anything not ours. */
    private fun importText(text: String): Int {
        val bundled = map.lineups.map { it.id }.toSet()
        val proj = RadarProjection(map.radar)
        val incoming = LineupExchange.decode(text)
            .filter { proj.toRadar(it.from).let { (u, v) -> u in 0.0..1.0 && v in 0.0..1.0 } }
            .map { l -> l.copy(id = if (l.id in bundled || !l.id.startsWith("user-")) Store.newId() else l.id, image = null, placeholder = false) }
        for (l in incoming) {
            val i = userLineups.indexOfFirst { it.id == l.id }
            if (i >= 0) userLineups[i] = l else userLineups.add(l)
        }
        Store.saveLineups(map.id, userLineups)
        return incoming.size
    }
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
    fun selectTarget(t: Target?) { App.targetId = t?.id; App.selectedId = null; App.pickId = null; App.cueIndex = 0; App.render() }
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
    fun import(f: File) = App.import(f)
    /** After a sync rewrote saved data: reload this map's own lineups and favourites. */
    fun reloadUserData() {
        if (!App.loaded) return
        App.userLineups = Store.lineups(App.map.id).toMutableList()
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

fun main() {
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
    window.addEventListener("keydown", { e -> if (e.asDynamic().key == "Escape" && !Views.closeTop()) App.cancelAdd() })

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
