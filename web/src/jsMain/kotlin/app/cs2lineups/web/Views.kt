package app.cs2lineups.web

import app.cs2lineups.core.Aim
import app.cs2lineups.core.Click
import app.cs2lineups.core.ConflictResolution
import app.cs2lineups.core.ExecutePlan
import app.cs2lineups.core.GamePhase
import app.cs2lineups.core.GamePhases
import app.cs2lineups.core.Getpos
import app.cs2lineups.core.Grenade
import app.cs2lineups.core.ImportMapStatus
import app.cs2lineups.core.ImportOptions
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LineupSteps
import app.cs2lineups.core.MapData
import app.cs2lineups.core.Maps
import app.cs2lineups.core.Movement
import app.cs2lineups.core.ParsedImportFile
import app.cs2lineups.core.ParsedPortableArchive
import app.cs2lineups.core.PracticeConfig
import app.cs2lineups.core.QuickPicks
import app.cs2lineups.core.Side
import app.cs2lineups.core.Stance
import app.cs2lineups.core.SyncStateKind
import app.cs2lineups.core.UiMode
import app.cs2lineups.core.Targets
import app.cs2lineups.core.ZipIndexEntry
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.HTMLTextAreaElement
import org.w3c.dom.get
import org.w3c.dom.pointerevents.PointerEvent
import org.w3c.dom.set
import org.w3c.dom.url.URL
import org.w3c.files.File
import org.w3c.files.get
import kotlin.math.hypot

/** Side panel contents and full-screen sheets (menu, settings, lineup form). */
object Views {
    private val sheets = mutableListOf<HTMLElement>()

    /** Closes the top sheet; false when none is open. */
    fun closeTop(): Boolean {
        val s = sheets.removeLastOrNull() ?: return false
        s.remove()
        return true
    }

    /** Closes [s] wherever it sits in the stack. */
    internal fun close(s: HTMLElement) { sheets.remove(s); s.remove() }

    internal fun sheet(cls: String, block: HTMLElement.() -> Unit): HTMLElement {
        val s = el("div", "sheet $cls", block = block)
        document.body!!.appendChild(s)
        sheets += s
        return s
    }

    // ---- side panel ----

    /** Landing spots for the current filters. [hint] off when the caller already explains what to tap. */
    fun targetList(p: HTMLElement, hint: Boolean = true) {
        val g = Actions.grenades.singleOrNull()?.label?.lowercase() ?: "grenade"
        val targets = Actions.targets
        val me = Actions.me
        if (targets.isEmpty()) {
            p.add("p", "hint", if (!Actions.filterIsDefault) "No $g lineups match your search or filters." else "No $g lineups yet. Open the menu and tap Add lineup to record one.")
            return
        }
        if (hint) {
            p.add("div", "listbar") {
                add("p", "hint grow", if (me == null) "Tap the map where you are to see throws near you, or pick a landing spot below."
                    else "Faded spots can't be reached from near you. Pick a landing spot to see where to throw from.")
                if (Actions.browseSpots) {
                    button("Back to throws", "link") { Actions.toggleBrowseSpots(false) }
                }
            }
        }
        val rows = targets.map { t -> t to me?.let { m -> t.lineups.minOf { it.from.distanceTo(m) } } }.sortedBy { it.second ?: 0.0 }
        for ((t, d) in rows) {
            val reachable = me == null || Targets.reachable(t, me)
            p.add("button", if (reachable) "row" else "row faded") {
                setAttribute("type", "button")
                appendChild(Icons.grenadeSvg(t.grenade, 18))
                add("span", "grow") {
                    add("b", text = t.name)
                    add("small", text = "${t.lineups.size} throw spot${if (t.lineups.size == 1) "" else "s"}")
                }
                if (d != null) add("small", text = "nearest ${d.toInt()} u")
                addEventListener("click", { Actions.selectTarget(t) })
            }
        }
    }

    /** Opens the step-by-step player for one lineup. */
    fun walkthrough(l: Lineup) = ExecuteViews.player(l.title, null, ExecutePlan.steps(listOf(l), Actions.map.radar))

    /** A lineup: header, primary actions, instructions, then (own lineups only) edit / delete at the bottom. */
    fun detail(p: HTMLElement, l: Lineup) {
        val fav = l.id in Actions.favourites
        p.add("div", "detail") {
            add("div", "head") {
                appendChild(Icons.grenadeSvg(l.grenade, 18))
                add("span", "kicker grow", "${l.grenade.label.uppercase()} · ${l.side.label} SIDE")
                iconButton(if (fav) Icons.STAR else Icons.STAR_BORDER, if (fav) "Remove from favourites" else "Add to favourites",
                    if (fav) "icon star on" else "icon star") { Actions.toggleFavourite(l.id) }
                iconButton(Icons.CLOSE, "Close") { Actions.selectLineup(null) }
            }
            add("h2", text = l.title)
            add("p", "muted", "From ${l.fromName} to ${l.targetName}")
            add("p", "verline", "${QuickPicks.pill(l)} · ${QuickPicks.pillExplanation(l)}")
            l.verificationLabel()?.let { ver ->
                add(
                    "p",
                    if (l.isVerified) "verbadge on" else "verbadge",
                    if (l.isVerified) ver else "$ver — test on a practice server before relying on it in a match.",
                )
            }
            add("div", "phasebadges") {
                for (p in GamePhases.of(l)) add("span", "phasebadge", p.label)
            }
            if (l.placeholder) add("p", "warnbox", "Not recorded yet. The spot is approximate and there's no aim point. On a practice server, stand here, aim, and tap Record this lineup.")
            add("div", "actions") {
                if (l.placeholder) {
                    button("Record this lineup", "btn primary", Icons.RECORD) { Actions.record(l) }
                    button("Walkthrough", "btn", Icons.PLAY) { walkthrough(l) }
                } else {
                    button("Walkthrough", "btn primary", Icons.PLAY) { walkthrough(l) }
                }
                PlaylistViews.button(this, l)
            }
            CardViews.switch(this) { Actions.refresh() }
            CardViews.instructions(this, l)
            if (Actions.isMine(l)) add("div", "manage") {
                add("h4", "section", "Your lineup")
                add("div", "actions") {
                    button("Edit", "btn", Icons.EDIT) { Actions.edit(l) }
                    lateinit var del: HTMLElement
                    del = button("Delete", "btn danger-outline", Icons.DELETE) {
                        if (del.dataset["armed"] == "1") Actions.delete(l)
                        else { del.dataset["armed"] = "1"; del.lastChild?.textContent = "Really delete?"; del.className = "btn danger" }
                    }
                }
            }
        }
    }

    /** The default layout: aim screenshot, then numbered steps. */
    fun steps(p: HTMLElement, l: Lineup) {
        l.image?.let { path -> screenshot(p, path, l.title) }
        LineupSteps.of(l, Actions.map.radar).forEachIndexed { i, step ->
            p.add("div", "step") {
                add("span", "n", "${i + 1}")
                add("div", "grow") {
                    add("b", text = step.title)
                    step.detail?.let { add("p", "muted", it) }
                    // Steps are stand, aim, throw, then an optional tip. The aim screenshot, when recorded, is shown above.
                    if (i < 3 && !(i == 1 && l.image != null)) screenshotPlaceholder(this)
                }
            }
        }
        practiceDetails(p, l)
    }

    /** Optional practice coordinates and provenance, outside the numbered instructions. */
    internal fun practiceDetails(p: HTMLElement, l: Lineup) {
        val command = LineupSteps.setposCommand(l)
        val notes = LineupSteps.practiceNotes(l)
        if (command == null && notes == null) return
        p.add("details", "practice-details") {
            add("summary", text = "Practice details")
            notes?.let { add("p", "muted", it) }
            command?.let { cmd ->
                add("code", "cmdline", cmd)
                button("Copy practice command", "link", Icons.COPY) { copy(cmd, "Command copied") }
            }
        }
    }

    /** Holds the place of a step's screenshot until one is recorded. */
    internal fun screenshotPlaceholder(p: HTMLElement) {
        p.add("div", "shot-empty", "Screenshot not added yet")
    }

    internal fun screenshot(parent: HTMLElement, path: String, title: String = "Aim point", clickable: Boolean = true) {
        if (!clickable) {
            val img = parent.add("img", "shot") { setAttribute("alt", "Aim point") }
            Store.loadImage(path).then { blob -> if (blob != null) img.setAttribute("src", URL.createObjectURL(blob)) else img.remove() }
            return
        }
        val btn = parent.add("button", "shotbtn") {
            setAttribute("type", "button")
            setAttribute("aria-label", "Open aim screenshot fullscreen for $title")
            setAttribute("title", "Tap to zoom fullscreen")
        }
        val img = btn.add("img", "shot") { setAttribute("alt", "Aim point for $title") }
        Store.loadImage(path).then { blob ->
            if (blob != null) {
                val url = URL.createObjectURL(blob)
                img.setAttribute("src", url)
                btn.addEventListener("click", { fullscreenImage(url, title) })
            } else {
                btn.remove()
            }
        }
    }

    fun fullscreenImage(src: String, title: String) {
        var scale = 1.0
        var panX = 0.0
        var panY = 0.0
        val pointers = mutableMapOf<Int, Pair<Double, Double>>()

        lateinit var imgEl: HTMLElement
        lateinit var zoomLabel: HTMLElement
        lateinit var resetBtn: HTMLElement
        lateinit var stage: HTMLElement
        lateinit var closeBtn: HTMLElement

        fun clampPan() {
            val w = stage.clientWidth.toDouble()
            val h = stage.clientHeight.toDouble()
            val maxX = ((scale - 1.0) * w / 2.0).coerceAtLeast(0.0)
            val maxY = ((scale - 1.0) * h / 2.0).coerceAtLeast(0.0)
            panX = panX.coerceIn(-maxX, maxX)
            panY = panY.coerceIn(-maxY, maxY)
        }

        fun syncTransform() {
            clampPan()
            imgEl.style.transform = "translate(${panX}px, ${panY}px) scale($scale)"
            val tenths = (scale * 10.0).toInt() / 10.0
            zoomLabel.textContent = "${tenths}×"
            if (scale > 1.01) resetBtn.removeAttribute("disabled") else resetBtn.setAttribute("disabled", "true")
        }

        fun setScale(next: Double) {
            scale = next.coerceIn(1.0, 6.0)
            if (scale <= 1.01) {
                scale = 1.0
                panX = 0.0
                panY = 0.0
            }
            syncTransform()
        }

        val s = sheet("page lightbox") {
            setAttribute("role", "dialog")
            setAttribute("aria-modal", "true")
            setAttribute("aria-label", "Fullscreen aim screenshot: $title")
            setAttribute("tabindex", "-1")

            add("div", "bar") {
                closeBtn = iconButton(Icons.CLOSE, "Close fullscreen aim screenshot") { closeTop() }
                add("h2", "grow", title.ifBlank { "Aim screenshot" })
                zoomLabel = add("span", "zoomreadout", "1×")
                resetBtn = iconButton(Icons.REFRESH, "Reset zoom") { setScale(1.0) }
                resetBtn.setAttribute("disabled", "true")
            }

            stage = add("div", "lightbox-stage") {
                imgEl = add("img", "lightbox-img") {
                    setAttribute("src", src)
                    setAttribute("alt", "Aim screenshot for $title")
                }
            }

            add("div", "lightbox-controls") {
                button("−", "btn small") { setScale(scale / 1.5) }.setAttribute("aria-label", "Zoom out")
                button("1×", "btn small") { setScale(1.0) }.setAttribute("aria-label", "Reset zoom")
                button("+", "btn small") { setScale(scale * 1.5) }.setAttribute("aria-label", "Zoom in")
            }
        }

        stage.addEventListener("pointerdown", { e ->
            e as PointerEvent
            stage.setPointerCapture(e.pointerId)
            pointers[e.pointerId] = e.clientX.toDouble() to e.clientY.toDouble()
        })
        stage.addEventListener("pointermove", { e ->
            e as PointerEvent
            val prev = pointers[e.pointerId] ?: return@addEventListener
            val now = e.clientX.toDouble() to e.clientY.toDouble()
            if (pointers.size == 1 && scale > 1.01) {
                panX += now.first - prev.first
                panY += now.second - prev.second
                syncTransform()
            } else if (pointers.size == 2) {
                val other = pointers.entries.first { it.key != e.pointerId }.value
                val d0 = hypot(prev.first - other.first, prev.second - other.second)
                val d1 = hypot(now.first - other.first, now.second - other.second)
                if (d0 > 0.0) {
                    scale = (scale * (d1 / d0)).coerceIn(1.0, 6.0)
                    syncTransform()
                }
            }
            pointers[e.pointerId] = now
        })
        val endPointer = { e: org.w3c.dom.events.Event ->
            e as PointerEvent
            pointers.remove(e.pointerId)
            Unit
        }
        stage.addEventListener("pointerup", endPointer)
        stage.addEventListener("pointercancel", endPointer)
        stage.addEventListener("dblclick", { setScale(if (scale > 1.05) 1.0 else 2.5) })
        stage.addEventListener("wheel", { e ->
            e.preventDefault()
            val delta = e.asDynamic().deltaY as Double
            setScale(if (delta < 0) scale * 1.2 else scale / 1.2)
        }, js("({passive: false})"))

        s.addEventListener("keydown", { e ->
            when (e.asDynamic().key as? String) {
                "+", "=" -> setScale(scale * 1.3)
                "-" -> setScale(scale / 1.3)
                "0" -> setScale(1.0)
            }
        })
        closeBtn.focus()
    }

    // ---- sheets ----

    private fun HTMLElement.item(icon: String, text: String, onClick: () -> Unit) = button(text, "item", icon, onClick)

    /** Simple / Advanced choice as two segments. */
    private fun HTMLElement.modeSwitch(onChange: () -> Unit) = add("div", "seg") {
        setAttribute("role", "group"); setAttribute("aria-label", "Interface mode")
        for (m in UiMode.entries) button(m.label, if (Actions.uiMode == m) "on" else "") {
            if (Actions.uiMode != m) { Actions.setUiMode(m); onChange() }
        }.setAttribute("aria-pressed", (Actions.uiMode == m).toString())
    }

    fun drawer() {
        sheet("drawer") {
            addEventListener("click", { e -> if (e.target == this) closeTop() })
            add("nav") {
                add("h4", text = "Play & Build")
                add("div", "item moderow") {
                    appendChild(Icons.svg(Icons.TUNE, 18))
                    add("span", "grow", "Mode")
                    modeSwitch { closeTop(); drawer() }
                }
                item(Icons.PLAYLIST, "Playlists") { closeTop(); PlaylistViews.list() }
                item(Icons.BOLT, "Executes") { closeTop(); ExecuteViews.list() }
                item(Icons.ADD, "Add lineup") { closeTop(); Actions.startAdd() }
                if (WebTeam.enabled) {
                    add("hr")
                    add("h4", text = "Team")
                    item(Icons.GROUP, WebTeam.group?.let { "Team group (${it.code})" } ?: "Create or join a team…") { closeTop(); TeamViews.open() }
                }
                val signedIn = WebAccount.enabled && WebAccount.email != null
                if (signedIn) {
                    add("hr")
                    add("h4", text = "Share & Backup")
                    val input = add("input") {
                        setAttribute("type", "file"); setAttribute("accept", ".zip,.json,application/zip,application/json,text/plain"); hidden = true
                    } as HTMLInputElement
                    input.addEventListener("change", { input.files?.get(0)?.let { f: File -> closeTop(); Actions.import(f) } })
                    item(Icons.DOWNLOAD, "Import lineups or backup…") { input.click() }
                    item(Icons.UPLOAD, "Export backup (media & playlists)…") { closeTop(); Actions.exportBackup() }
                    item(Icons.UPLOAD, "Export JSON only (excludes media)…") { closeTop(); Actions.export() }
                    val mail = WebAccount.email!!
                    val accountLabel = when (WebAccount.syncStatus.kind) {
                        SyncStateKind.FAILED -> "$mail · Sync failed"
                        SyncStateKind.CONFLICT -> "$mail · ${WebAccount.conflicts.size} conflict"
                        SyncStateKind.PENDING -> "$mail · Pending"
                        SyncStateKind.SYNCING -> "$mail · Syncing…"
                        else -> "Signed in: $mail"
                    }
                    item(Icons.ACCOUNT, accountLabel) { closeTop(); AccountViews.open() }
                } else if (WebAccount.enabled) {
                    add("hr")
                    add("h4", text = "Account")
                    item(Icons.ACCOUNT, "Sign in to sync, import & export…") { closeTop(); AccountViews.open() }
                }
                add("hr")
                item(Icons.SETTINGS, "Settings") { closeTop(); settings() }
            }
        }
    }

    fun importPreview(parsed: ParsedImportFile) {
        var targetMap: MapData = Actions.map
        var confirmLegacy = false
        var conflictResolution = ConflictResolution.ABORT
        var skipRejected = false
        var loadError: String? = null

        lateinit var body: HTMLElement
        fun renderBody() {
            body.clear()
            loadError?.let { err ->
                body.add("p", "errbox", err)
                return
            }
            val preview = runCatching { Actions.previewImport(parsed, targetMap, confirmLegacy) }
                .getOrElse {
                    body.add("p", "errbox", it.message ?: "Couldn't validate that lineup file.")
                    return
                }
            val options = ImportOptions(
                confirmLegacyMap = confirmLegacy,
                conflictResolution = conflictResolution,
                skipRejected = skipRejected,
            )

            when (val status = preview.mapStatus) {
                is ImportMapStatus.WrongMap -> {
                    body.add("p", "errbox", status.message)
                    body.add("div", "actions") {
                        if (Maps.all.any { it.first == status.fileMapId }) {
                            button("Switch to ${status.fileMapName}", "btn primary") {
                                closeTop()
                                Actions.switchMap(status.fileMapId)
                            }
                        }
                        button("Close", "link") { closeTop() }
                    }
                    return
                }
                ImportMapStatus.LegacyNeedsConfirmation,
                ImportMapStatus.LegacyConfirmed -> {
                    body.add("p", "warnbox", "This file has no map identifier (legacy format). Choose the target map and confirm below.")
                    body.add("p", "label", "Target map")
                    val sel = body.add("select", "import-select") {
                        setAttribute("aria-label", "Target map")
                        for ((id, name) in Maps.all) add("option", text = name) { setAttribute("value", id) }
                    } as HTMLSelectElement
                    sel.value = targetMap.id
                    sel.addEventListener("change", {
                        val nextId = sel.value
                        Actions.fetchMap(nextId).then { nextMap ->
                            targetMap = nextMap
                            confirmLegacy = false
                            loadError = null
                            renderBody()
                        }.catch {
                            loadError = "Couldn't load map data for $nextId."
                            renderBody()
                        }
                    })
                    body.add("label", "checkrow") {
                        val cb = add("input") { setAttribute("type", "checkbox") } as HTMLInputElement
                        cb.checked = confirmLegacy
                        cb.addEventListener("change", { confirmLegacy = cb.checked; renderBody() })
                        add("span", text = "I confirm these lineups belong to ${preview.targetMapName}")
                    }
                }
                ImportMapStatus.Matched -> {
                    body.add("p", "label", "Target map: ${preview.targetMapName} (${preview.totalEntries} entries in file)")
                }
            }

            body.add("div", "import-card") {
                add("div", text = "Add: ${preview.additions.size} · Update: ${preview.updates.size} · Unchanged: ${preview.unchanged.size}")
                add("small", text = "Conflicts: ${preview.conflicts.size} · Rejected: ${preview.rejected.size}")
            }

            if (preview.conflicts.isNotEmpty()) {
                body.add("h4", "section", "Conflicts (${preview.conflicts.size})")
                body.add("ul", "import-list") {
                    for (c in preview.conflicts) {
                        add("li", text = "${c.incoming.title.ifBlank { c.incoming.id }}: ${c.reason}")
                    }
                }
                body.add("p", "label", "Choose how to handle conflicts:")
                body.add("div", "chips") {
                    button("Skip conflicts", if (conflictResolution == ConflictResolution.SKIP) "chip on" else "chip") {
                        conflictResolution = ConflictResolution.SKIP; renderBody()
                    }
                    button("Import as new copies", if (conflictResolution == ConflictResolution.KEEP_BOTH) "chip on" else "chip") {
                        conflictResolution = ConflictResolution.KEEP_BOTH; renderBody()
                    }
                }
            }

            if (preview.rejected.isNotEmpty()) {
                body.add("h4", "section", "Rejected entries (${preview.rejected.size})")
                body.add("ul", "import-list err") {
                    for (r in preview.rejected) {
                        val label = r.title?.takeIf { it.isNotBlank() } ?: r.id?.takeIf { it.isNotBlank() } ?: "Entry #${r.index + 1}"
                        add("li", text = "$label: ${r.reason}")
                    }
                }
                val hasValid = preview.additions.isNotEmpty() || preview.updates.isNotEmpty() || preview.conflicts.isNotEmpty()
                if (hasValid) {
                    body.add("label", "checkrow") {
                        val cb = add("input") { setAttribute("type", "checkbox") } as HTMLInputElement
                        cb.checked = skipRejected
                        cb.addEventListener("change", { skipRejected = cb.checked; renderBody() })
                        add("span", text = "Skip ${preview.rejected.size} invalid entr${if (preview.rejected.size == 1) "y" else "ies"} and import valid ones")
                    }
                }
            }

            if (preview.additions.isNotEmpty()) {
                body.add("h4", "section", "Additions (${preview.additions.size})")
                body.add("ul", "import-list") {
                    for (a in preview.additions.take(12)) {
                        add("li", text = "${a.lineup.title.ifBlank { a.lineup.id }} (${a.lineup.fromName} → ${a.lineup.targetName})")
                    }
                    if (preview.additions.size > 12) add("li", "muted", "…and ${preview.additions.size - 12} more")
                }
            }

            if (preview.updates.isNotEmpty()) {
                body.add("h4", "section", "Updates (${preview.updates.size})")
                body.add("ul", "import-list") {
                    for (u in preview.updates.take(12)) add("li", text = u.updated.title.ifBlank { u.updated.id })
                    if (preview.updates.size > 12) add("li", "muted", "…and ${preview.updates.size - 12} more")
                }
            }

            preview.blockingReason(options)?.let { reason ->
                body.add("p", "warnbox", reason)
            }

            val importCount = preview.willImportCount(options)
            val canImport = preview.canApply(options) && importCount > 0
            body.add("div", "actions") {
                val btn = button(if (importCount > 0) "Import $importCount" else "Import", "btn primary") {
                    runCatching { Actions.applyImport(parsed, targetMap, options) }
                        .onSuccess { res ->
                            closeTop()
                            val n = res.importedCount
                            toast(if (n == 0) "No new lineups imported" else "Imported $n lineup${if (n == 1) "" else "s"}")
                        }
                        .onFailure { err ->
                            toast(err.message ?: "Couldn't import lineups.")
                        }
                }
                if (!canImport) btn.setAttribute("disabled", "true")
                button("Cancel", "link") { closeTop() }
            }
        }

        sheet("page") {
            add("div", "bar") {
                iconButton(Icons.CLOSE, "Cancel") { closeTop() }
                add("h2", text = "Import preview")
            }
            body = add("div", "scroll") {}
            renderBody()
        }
    }

    fun archiveImportPreview(parsed: ParsedPortableArchive, archiveBytes: ByteArray, index: List<ZipIndexEntry>) {
        var conflictResolution = ConflictResolution.ABORT
        var skipRejected = false
        var importing = false
        val scope = MainScope()

        lateinit var body: HTMLElement
        fun renderBody() {
            body.clear()
            val preview = runCatching { Actions.previewArchiveImport(parsed) }
                .getOrElse {
                    body.add("p", "errbox", it.message ?: "Couldn't validate that backup archive.")
                    return
                }
            val lp = preview.lineupPreview
            val pp = preview.playlistPreview
            val options = ImportOptions(
                confirmLegacyMap = false,
                conflictResolution = conflictResolution,
                skipRejected = skipRejected,
            )

            val wrongMapStatus = lp.mapStatus as? ImportMapStatus.WrongMap
            if (wrongMapStatus != null) {
                body.add("p", "errbox", wrongMapStatus.message)
                body.add("div", "actions") {
                    if (Maps.all.any { it.first == wrongMapStatus.fileMapId }) {
                        button("Switch to ${wrongMapStatus.fileMapName}", "btn primary") {
                            closeTop()
                            Actions.switchMap(wrongMapStatus.fileMapId)
                        }
                    }
                    button("Close", "link") { closeTop() }
                }
                return
            }

            body.add("p", "label", "Target map: ${lp.targetMapName} · Backup v${parsed.manifest.schemaVersion}")
            body.add("div", "import-card") {
                add("div", text = "Lineups — Add: ${lp.additions.size} · Update: ${lp.updates.size} · Unchanged: ${lp.unchanged.size}")
                add("div", text = "Playlists — Add: ${pp.additions.size} · Update: ${pp.updates.size} · Unchanged: ${pp.unchanged.size}" +
                    if (pp.prunedLineupRefs > 0) " (${pp.prunedLineupRefs} missing refs pruned)" else "")
                add("small", text = "Screenshots to import: ${preview.mediaToImport.size} · Conflicts: ${lp.conflicts.size} · Rejected: ${lp.rejected.size + pp.rejected.size}")
            }

            if (preview.missingMedia.isNotEmpty()) {
                body.add("h4", "section", "Missing or skipped media (${preview.missingMedia.size})")
                body.add("ul", "import-list") {
                    for (m in preview.missingMedia.take(8)) {
                        add("li", text = "${m.lineupTitle} (${m.kind}): ${m.reason}")
                    }
                    if (preview.missingMedia.size > 8) add("li", "muted", "…and ${preview.missingMedia.size - 8} more")
                }
            }

            if (lp.conflicts.isNotEmpty()) {
                body.add("h4", "section", "Conflicts (${lp.conflicts.size})")
                body.add("ul", "import-list") {
                    for (c in lp.conflicts) add("li", text = "${c.incoming.title.ifBlank { c.incoming.id }}: ${c.reason}")
                }
                body.add("p", "label", "Choose how to handle conflicts:")
                body.add("div", "chips") {
                    button("Skip conflicts", if (conflictResolution == ConflictResolution.SKIP) "chip on" else "chip") {
                        conflictResolution = ConflictResolution.SKIP; renderBody()
                    }
                    button("Import as new copies", if (conflictResolution == ConflictResolution.KEEP_BOTH) "chip on" else "chip") {
                        conflictResolution = ConflictResolution.KEEP_BOTH; renderBody()
                    }
                }
            }

            val totalRejected = lp.rejected.size + pp.rejected.size
            if (totalRejected > 0) {
                body.add("h4", "section", "Rejected entries ($totalRejected)")
                body.add("ul", "import-list err") {
                    for (r in lp.rejected) {
                        val label = r.title?.takeIf { it.isNotBlank() } ?: r.id?.takeIf { it.isNotBlank() } ?: "Entry #${r.index + 1}"
                        add("li", text = "$label: ${r.reason}")
                    }
                    for (pr in pp.rejected) {
                        add("li", text = "Playlist ${pr.name ?: pr.id ?: "#${pr.index + 1}"}: ${pr.reason}")
                    }
                }
                val hasValid = lp.additions.isNotEmpty() || lp.updates.isNotEmpty() || lp.conflicts.isNotEmpty() ||
                    pp.additions.isNotEmpty() || pp.updates.isNotEmpty()
                if (hasValid) {
                    body.add("label", "checkrow") {
                        val cb = add("input") { setAttribute("type", "checkbox") } as HTMLInputElement
                        cb.checked = skipRejected
                        cb.addEventListener("change", { skipRejected = cb.checked; renderBody() })
                        add("span", text = "Skip $totalRejected invalid entr${if (totalRejected == 1) "y" else "ies"} and import valid ones")
                    }
                }
            }

            preview.blockingReason(options)?.let { reason ->
                body.add("p", "warnbox", reason)
            }

            val importCount = preview.willImportCount(options)
            val canImport = !importing && preview.canApply(options) && importCount > 0
            body.add("div", "actions") {
                val btn = button(if (importing) "Importing…" else if (importCount > 0) "Import $importCount" else "Import", "btn primary") {
                    if (importing) return@button
                    importing = true; renderBody()
                    scope.launch {
                        runCatching { Actions.applyArchiveImport(parsed, archiveBytes, index, options) }
                            .onSuccess { res ->
                                closeTop()
                                val lCount = res.lineupResult.importedCount
                                val pCount = res.addedPlaylists + res.updatedPlaylists
                                toast("Imported $lCount lineups, $pCount playlists, ${res.importedMediaCount} screenshots")
                            }
                            .onFailure { err ->
                                importing = false; renderBody()
                                toast(err.message ?: "Couldn't import backup.")
                            }
                    }
                }
                if (!canImport) btn.setAttribute("disabled", "true")
                button("Cancel", "link") { closeTop() }
            }
        }

        sheet("page") {
            add("div", "bar") {
                iconButton(Icons.CLOSE, "Cancel") { closeTop() }
                add("h2", text = "Backup import preview")
            }
            body = add("div", "scroll") {}
            renderBody()
        }
    }

    fun settings() {
        sheet("page") {
            add("div", "bar") {
                iconButton(Icons.BACK, "Back") { closeTop() }
                add("h2", text = "Settings")
            }
            add("div", "scroll") {
                fun section(t: String) = add("h4", "section", t)
                fun rerender() { closeTop(); settings() }

                section("Interface mode")
                add("div", "modecard") {
                    modeSwitch { rerender() }
                    add("p", "muted", "Simple: the common, forgiving lineups across the map, followed one cue at a time.")
                    add("p", "muted", "Advanced: every lineup, with throw lines on the map and compact cue cards.")
                }

                section("When the app opens")
                add("p", "label", "Show this grenade")
                chips(Grenade.entries, { it == Store.defaultGrenade }, { it.label }, icon = { Icons.grenadeSvg(it, 16) }) { Store.defaultGrenade = it; rerender() }
                add("p", "label", "Show this side")
                chips(listOf<Side?>(null, Side.T, Side.CT), { it == Store.defaultSide }, { it?.label ?: "Both sides" }) { Store.defaultSide = it; rerender() }

                section("Display")
                toggle(this, "Keep screen on", "Stops the phone sleeping while it sits next to your PC.", Store.keepScreenOn) {
                    Store.keepScreenOn = it; Actions.settingsChanged()
                }
                toggle(this, "Rotate map for T / CT", "Rotates the radar so your selected side's spawn sits at the bottom. Off keeps the standard map orientation.", Store.rotateMapBySide) {
                    Store.rotateMapBySide = it; Actions.refresh()
                }
                toggle(this, "Card view for instructions", "Shows each lineup as three panels: where to stand, where to aim, how to throw.", Store.cardLayout) {
                    Store.cardLayout = it; Actions.refresh()
                }
                toggle(this, "Show unrecorded lineups", "Advanced mode only: lineups with an approximate spot and no aim screenshot yet. Hidden in Simple mode.", Store.showUnrecorded) {
                    Store.showUnrecorded = it; Actions.settingsChanged()
                }

                section("Practice server")
                add("p", "muted", "Paste these into the CS2 console on a local server to practise lineups.")
                button("Copy all commands", "btn primary", Icons.COPY) { copy(PracticeConfig.script(), "Practice commands copied") }
                add("details", "cmds") {
                    add("summary", text = "Show the ${PracticeConfig.commands.size} commands")
                    for ((cmd, what) in PracticeConfig.commands) add("div", "cmd") { add("code", text = cmd); add("small", text = what) }
                }

                section("About")
                val email = WebAccount.email
                add("p", "muted", when {
                    email != null -> "CS2 Utility for the web. Signed in as $email: your lineups, favourites, and aim screenshots sync with your account. " +
                        "Playlists stay in this browser and personal video files are not uploaded by screenshot sync (use Export backup in the menu to save them)."
                    WebAccount.enabled -> "CS2 Utility for the web. Everything you add is stored only in this browser until you sign in (menu → Sign in). " +
                        "Sign in to sync with your account and unlock import/export backups."
                    else -> "CS2 Utility for the web. Everything you add is stored only in this browser. Add it to your Home Screen so the browser keeps it."
                })
            }
        }
    }

    private fun toggle(parent: HTMLElement, title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) {
        parent.add("label", "toggle") {
            add("span", "grow") { add("span", text = title); add("small", text = detail) }
            val box = add("input") { setAttribute("type", "checkbox"); setAttribute("role", "switch") } as HTMLInputElement
            box.checked = on
            box.addEventListener("change", { onChange(box.checked) })
        }
    }

    /** Add / edit form; mirrors the Android LineupForm, including getpos paste. */
    fun form(initial: Lineup, onSave: (Lineup) -> Unit, onCancel: () -> Unit) {
        var grenade = initial.grenade
        var side = initial.side
        var stance = initial.stance
        var movement = initial.movement
        var click = initial.click
        var phases = initial.phases
        var image = initial.image
        sheet("page") {
            add("div", "bar") {
                iconButton(Icons.CLOSE, "Cancel") { closeTop(); onCancel() }
                add("h2", text = if (initial.aim.description.isBlank()) "Record lineup" else "Edit lineup")
            }
            add("div", "scroll form") {
                fun field(label: String, value: String, multi: Boolean = false): HTMLElement {
                    add("p", "label", label)
                    return add(if (multi) "textarea" else "input") {
                        setAttribute("aria-label", label)
                        if (multi) (this as HTMLTextAreaElement).value = value else (this as HTMLInputElement).value = value
                    }
                }
                fun value(e: HTMLElement) = (e.asDynamic().value as String).trim()
                fun chipField(block: HTMLElement.() -> Unit) = add("div", block = block)
                fun section(t: String) = add("h4", "section", t)

                section("Basics")
                val title = field("Name (e.g. Xbox smoke)", initial.title)
                var refreshPhases: (() -> Unit)? = null
                add("p", "label", "Grenade")
                lateinit var gBox: HTMLElement
                fun gChips() { gBox.clear(); gBox.chips(Grenade.entries, { it == grenade }, { it.label }, icon = { Icons.grenadeSvg(it, 16) }) { grenade = it; gChips(); refreshPhases?.invoke() } }
                gBox = chipField { }; gChips()
                lateinit var sBox: HTMLElement
                fun sChips() { sBox.clear(); sBox.chips(listOf(Side.T, Side.CT, Side.BOTH), { it == side }, { it.label }) { side = it; sChips(); refreshPhases?.invoke() } }
                add("p", "label", "Side")
                sBox = chipField { }; sChips()
                val fromName = field("Throw from (e.g. T spawn)", initial.fromName)
                val targetName = field("Lands at (e.g. Xbox)", initial.targetName)
                add("p", "label", "Round phase (optional, multiple allowed)")
                lateinit var phBox: HTMLElement
                phBox = chipField { }
                val phHint = add("small", "muted")
                fun syncPhases() {
                    phBox.clear()
                    phBox.chips(GamePhase.entries, { it in phases }, { it.label }) { p ->
                        phases = if (p in phases) phases - p else phases + p
                        syncPhases()
                    }
                    phHint.textContent = if (phases.isNotEmpty()) {
                        "Selected: " + GamePhase.entries.filter { it in phases }.joinToString(" · ") { it.label }
                    } else {
                        val inferred = GamePhases.infer(
                            initial.copy(
                                title = value(title).ifEmpty { initial.title },
                                grenade = grenade,
                                side = side,
                                fromName = value(fromName).ifEmpty { initial.fromName },
                                targetName = value(targetName).ifEmpty { initial.targetName },
                            ),
                        )
                        "Auto: " + inferred.joinToString(" · ") { it.label } + " (tap chips to override)"
                    }
                }
                refreshPhases = ::syncPhases
                listOf(title, fromName, targetName).forEach { it.addEventListener("input", { syncPhases() }) }
                syncPhases()
                val positionHint = field("Where to stand (map landmarks)", LineupSteps.positionHint(initial).orEmpty(), multi = true)
                    .apply { setAttribute("placeholder", "e.g. get on top of the tires and back into the wall corner") }

                section("Throw mechanics")
                add("p", "label", "Stance")
                lateinit var stBox: HTMLElement
                fun stChips() { stBox.clear(); stBox.chips(Stance.entries, { it == stance }, { it.label }) { stance = it; stChips() } }
                stBox = chipField { }; stChips()
                add("p", "label", "Movement")
                lateinit var mvBox: HTMLElement
                fun mvChips() { mvBox.clear(); mvBox.chips(Movement.entries, { it == movement }, { it.label }) { movement = it; mvChips() } }
                mvBox = chipField { }; mvChips()
                add("p", "label", "Throw")
                lateinit var clBox: HTMLElement
                fun clChips() { clBox.clear(); clBox.chips(Click.entries, { it == click }, { it.label.substringBefore(" (") }) { click = it; clChips() } }
                clBox = chipField { }; clChips()

                section("Aim & Media")
                val aim = field("Where to aim", initial.aim.description, multi = true)
                    .apply { setAttribute("placeholder", "e.g. crosshair on the left tip of the antenna") }
                val getpos = field("Optional: paste getpos output", "")
                val getposHint = add("small", "muted", "Type getpos in the CS2 console at the throw spot for an exact position and angle.")
                getpos.addEventListener("input", {
                    getposHint.textContent = when {
                        value(getpos).isBlank() -> "Type getpos in the CS2 console at the throw spot for an exact position and angle."
                        Getpos.parse(value(getpos)) != null -> "Using exact position and angle from getpos."
                        else -> "Couldn't read that. It should look like: setpos x y z;setang pitch yaw 0"
                    }
                })
                val notes = field("Notes (optional)", initial.notes.orEmpty())

                val shotBox = add("div")
                val picker = add("input") { setAttribute("type", "file"); setAttribute("accept", "image/*"); hidden = true } as HTMLInputElement
                fun renderShot() {
                    shotBox.clear()
                    image?.let { screenshot(shotBox, it) }
                    shotBox.add("div", "actions") {
                        button(if (image == null) "Add aim screenshot" else "Change screenshot", "btn", Icons.ADD) { picker.click() }
                        if (image != null) button("Remove", "link") { image = null; renderShot() }
                    }
                }
                picker.addEventListener("change", {
                    picker.files?.get(0)?.let { f -> Store.saveImage(f).then { image = it; renderShot() }.catch { toast("Couldn't save that image") } }
                })
                renderShot()

                add("div", "actions") {
                    button("Save", "btn primary") {
                        if (value(title).isBlank()) { toast("Give the lineup a name"); (title as HTMLInputElement).focus(); return@button }
                        val parsed = Getpos.parse(value(getpos))
                        closeTop()
                        onSave(initial.copy(
                            title = value(title), grenade = grenade, side = side,
                            from = parsed?.pos ?: initial.from, fromZ = parsed?.z ?: initial.fromZ,
                            fromName = value(fromName).ifEmpty { "Unnamed spot" },
                            targetName = value(targetName).ifEmpty { "Unnamed target" },
                            stance = stance, movement = movement, click = click,
                            aim = Aim(
                                description = value(aim).ifEmpty { "No aim description yet." },
                                pitch = parsed?.pitch ?: initial.aim.pitch, yaw = parsed?.yaw ?: initial.aim.yaw,
                            ),
                            image = image, notes = value(notes).ifEmpty { null },
                            positionHint = value(positionHint).ifEmpty { null },
                            phases = phases,
                            placeholder = false,
                        ))
                    }
                    button("Cancel", "link") { closeTop(); onCancel() }
                }
            }
        }
    }

    /** iPhone Safari only: explain Add to Home Screen, which also stops Safari clearing saved lineups. */
    fun installHint() {
        val nav = window.navigator.asDynamic()
        val ua = nav.userAgent as String
        val ios = Regex("iPhone|iPad|iPod").containsMatchIn(ua) || (ua.contains("Macintosh") && (nav.maxTouchPoints as Int) > 1)
        val standalone = nav.standalone == true || window.matchMedia("(display-mode: standalone)").matches
        if (!ios || standalone || Store.installHintDismissed) return
        document.body!!.add("div", "install") {
            add("span", "grow", "Install the app: tap Share, then Add to Home Screen. It works offline and keeps your lineups safe.")
            iconButton(Icons.CLOSE, "Dismiss") { Store.installHintDismissed = true; remove() }
        }
    }
}
