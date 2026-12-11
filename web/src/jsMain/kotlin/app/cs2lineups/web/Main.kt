package app.cs2lineups.web

import app.cs2lineups.core.Playlists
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

    val radar = Radar(
        byId("radar") as HTMLCanvasElement,
        onMapTap = ::mapTap,
        onTargetTap = { targetId = it.id; selectedId = null; render() },
        onOptionTap = { selectedId = it.id; render() },
        onZoomChanged = { byId("resetZoom").hidden = !it },
    )

    val allLineups: List<Lineup>
        get() {
            val replaced = userLineups.mapNotNull { it.replaces }.toSet()
            return map.lineups.filter { it.id !in replaced && (Store.showUnrecorded || !it.placeholder) } + userLineups
        }

    val filter get() = LineupFilter(query = query, grenades = grenades, side = side, favouritesOnly = favouritesOnly)
    val targets get() = Targets.group(filter.apply(allLineups, favourites))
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
            query = ""; (byId("search") as HTMLInputElement).value = ""
            favouritesOnly = false; level = Level.UPPER; me = null; targetId = null; selectedId = null
            mode = Mode.BROWSE; draft = emptyList()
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
            Mode.BROWSE -> { me = p; targetId = null; selectedId = null }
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
        document.body!!.classList.toggle("has-selection", selected != null)
        byId("search").hidden = mode != Mode.BROWSE
        renderControls()
        renderLevel(hasLower, shownLevel)
        val browsing = mode == Mode.BROWSE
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
            highlighted = selected,
        )
        val panel = byId("panel")
        panel.clear()
        when {
            selected != null -> Views.detail(panel, selected)
            target != null -> Views.throwOptions(panel, target, options, me != null)
            else -> Views.targetList(panel)
        }
    }

    private fun renderControls() {
        val c = byId("controls")
        c.clear()
        if (mode == Mode.BROWSE) {
            c.chips(Grenade.entries, { it in grenades }, { it.label }, { it.color }) { g ->
                grenades = if (g in grenades) grenades - g else grenades + g; targetId = null; render()
            }
            c.chips(listOf<Side?>(null, Side.T, Side.CT), { it == side }, { it?.label ?: "Both sides" }) { side = it; targetId = null; render() }
            c.lastElementChild!!.let { it as HTMLElement }
                .button("★ Favourites only", if (favouritesOnly) "chip on" else "chip") { favouritesOnly = !favouritesOnly; targetId = null; render() }
        } else {
            c.chips(Grenade.entries, { it == grenade }, { it.label }, { it.color }) { grenades = setOf(it); render() }
            c.add("div", "banner") {
                add("span", text = if (mode == Mode.PICK_FROM) "Step 1 of 2: tap where you throw from" else "Step 2 of 2: tap where the grenade lands")
                button("Cancel", "link") { cancelAdd() }
            }
        }
    }

    private fun renderLevel(hasLower: Boolean, shown: Level) {
        val box = byId("level")
        box.clear()
        box.hidden = !hasLower
        if (hasLower) box.chips(listOf(Level.UPPER, Level.LOWER), { it == shown }, { if (it == Level.UPPER) "Upper" else "Lower" }) { level = it; render() }
    }

    fun openForm(l: Lineup) = Views.form(l, onSave = ::saveLineup, onCancel = ::cancelAdd)

    fun startAdd() { mode = Mode.PICK_FROM; draft = emptyList(); targetId = null; selectedId = null; render() }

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

fun copy(text: String, done: String) {
    window.navigator.asDynamic().clipboard?.writeText(text)?.then { toast(done) }?.catch { toast("Couldn't copy") }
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
    fun selectTarget(t: Target?) { App.targetId = t?.id; App.selectedId = null; App.render() }
    fun selectLineup(l: Lineup?) { App.selectedId = l?.id; App.render() }
    fun toggleFavourite(id: String) = App.toggleFavourite(id)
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
    /** Re-draw the side panel without changing the selection. */
    fun rerender() = App.render()
    fun settingsChanged() { App.targetId = null; App.selectedId = null; App.render(); applyWakeLock() }
}

fun main() {
    val select = byId("mapSelect") as HTMLSelectElement
    for ((id, name) in Maps.all) select.appendChild(el("option", text = name) { setAttribute("value", id) })
    select.addEventListener("change", { App.loadMap(select.value) })
    val search = byId("search") as HTMLInputElement
    search.addEventListener("input", { App.query = search.value; App.targetId = null; App.render() })
    byId("menuBtn").addEventListener("click", { Views.drawer() })
    byId("resetZoom").addEventListener("click", { App.radar.resetZoom() })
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
