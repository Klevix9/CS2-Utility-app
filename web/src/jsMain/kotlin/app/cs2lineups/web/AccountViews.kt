package app.cs2lineups.web

import app.cs2lineups.core.Maps
import app.cs2lineups.core.SyncConflictKind
import app.cs2lineups.core.SyncConflictResolution
import app.cs2lineups.core.SyncStateKind
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement

/** Sign in / sign up with an emailed code, and the signed-in account page. */
object AccountViews {
    private var page: HTMLElement? = null
    private var emailDraft = ""
    private var codeDraft = ""
    private var codeSent = false
    private var confirmDelete = false

    fun install() {
        WebAccount.onChange = { render() }
        WebAccount.onDataChanged = { Actions.reloadUserData() }
        WebAccount.start()
    }

    fun open() {
        confirmDelete = false
        page = Views.sheet("page") {
            add("div", "bar") {
                iconButton(Icons.BACK, "Back") { Views.closeTop(); page = null }
                add("h2", text = "Account")
            }
            add("div", "scroll team account")
        }
        render()
    }

    private fun render() {
        val p = page ?: return
        if (!p.isConnected) { page = null; return }
        val b = p.querySelector(".scroll") as HTMLElement
        b.clear()
        val email = WebAccount.email
        if (email != null) signedIn(b, email) else signIn(b)
    }

    private fun signIn(b: HTMLElement) {
        b.add("p", "muted", "Sign in to sync your lineups, favourites, and aim screenshots with the Android app and your other devices. " +
            "Playlists stay local in this browser and personal video files are not uploaded by screenshot sync (use Export backup in the menu for portable backups). " +
            "No password: we email you a 6-digit code. New email addresses get an account automatically.")
        b.add("label", "label", "Email")
        val mail = b.add("input", "field") {
            setAttribute("type", "email"); setAttribute("autocomplete", "email"); setAttribute("inputmode", "email")
            setAttribute("placeholder", "you@example.com")
        } as HTMLInputElement
        mail.value = emailDraft
        mail.addEventListener("input", { emailDraft = mail.value })
        b.add("div", "actions") {
            button(if (codeSent) "Send a new code" else "Send code", if (codeSent) "btn" else "btn primary") {
                if (!emailDraft.trim().matches(Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+"))) toast("Enter your email address")
                else WebAccount.sendCode(emailDraft, ::toast) { codeSent = true; codeDraft = ""; toast("Code sent. Check your email."); render() }
            }
        }
        if (codeSent) {
            b.add("label", "label", "Code from the email")
            val code = b.add("input", "field code-input") {
                setAttribute("inputmode", "numeric"); setAttribute("autocomplete", "one-time-code"); setAttribute("maxlength", "10")
                setAttribute("placeholder", "123456")
            } as HTMLInputElement
            code.value = codeDraft
            code.addEventListener("input", { codeDraft = code.value.filter { it.isDigit() }; code.value = codeDraft })
            b.add("div", "actions") {
                button("Sign in", "btn primary") {
                    if (codeDraft.length < 6) toast("Enter the code from the email")
                    else WebAccount.verify(emailDraft, codeDraft, ::toast) { codeSent = false; codeDraft = ""; toast("Signed in") }
                }
            }
            b.add("p", "muted small", "No email? Check spam, or wait a minute and send a new code.")
        }
        if (WebAccount.busy) b.add("p", "muted", "Working…")
    }

    private fun signedIn(b: HTMLElement, email: String) {
        b.add("small", "kicker", "SIGNED IN")
        b.add("h2", text = email)
        val status = WebAccount.syncStatus
        val statusClass = when (status.kind) {
            SyncStateKind.FAILED, SyncStateKind.CONFLICT -> "errbox"
            else -> "muted"
        }
        val statusText = when (status.kind) {
            SyncStateKind.LOCAL_ONLY -> "Local only"
            SyncStateKind.PENDING -> "Pending sync (${status.pendingMaps.size} map${if (status.pendingMaps.size == 1) "" else "s"} queued)"
            SyncStateKind.SYNCING -> "Syncing…"
            SyncStateKind.SYNCED -> "Synced"
            SyncStateKind.FAILED -> "Sync failed: ${status.lastError ?: "Check your connection"}"
            SyncStateKind.CONFLICT -> "${WebAccount.conflicts.size} sync conflict${if (WebAccount.conflicts.size == 1) "" else "s"} need review"
        }
        b.add("p", statusClass, statusText)
        b.add("p", "muted", "Syncs lineups, favourites, and aim screenshots. Playlists stay local to this browser and personal video files are not uploaded.")
        b.add("div", "actions") {
            if (status.kind == SyncStateKind.FAILED) {
                button("Retry sync", "btn primary") { WebAccount.retrySync() }
            } else {
                button(if (WebAccount.syncing) "Syncing…" else "Sync now", "btn") { WebAccount.sync() }
            }
            button("Sign out", "btn") { WebAccount.signOut { toast("Signed out. Your lineups stay in this browser.") } }
        }
        if (WebAccount.conflicts.isNotEmpty()) {
            b.add("h4", "section", "Sync conflicts")
            for (c in WebAccount.conflicts) {
                val mapName = Maps.displayName(c.mapId)
                val title = c.local?.title?.ifBlank { null } ?: c.remote?.title?.ifBlank { null } ?: c.lineupId
                val detail = when (c.kind) {
                    SyncConflictKind.EDIT_EDIT ->
                        "Edited differently in this browser (\"${c.local?.title.orEmpty()}\") and in cloud (\"${c.remote?.title.orEmpty()}\")."
                    SyncConflictKind.LOCAL_EDIT_REMOTE_DELETE ->
                        "Edited in this browser, but deleted on another device."
                    SyncConflictKind.LOCAL_DELETE_REMOTE_EDIT ->
                        "Deleted in this browser, but updated on another device (\"${c.remote?.title.orEmpty()}\")."
                }
                b.add("div", "import-card") {
                    add("b", text = "$mapName · $title")
                    add("p", "muted", detail)
                    add("div", "actions") {
                        when (c.kind) {
                            SyncConflictKind.EDIT_EDIT -> {
                                button("Keep mine", "btn small") { WebAccount.resolveConflict(c, SyncConflictResolution.KEEP_LOCAL, ::toast) }
                                button("Use cloud", "btn small") { WebAccount.resolveConflict(c, SyncConflictResolution.USE_REMOTE, ::toast) }
                                button("Keep both", "btn small") { WebAccount.resolveConflict(c, SyncConflictResolution.KEEP_BOTH, ::toast) }
                            }
                            SyncConflictKind.LOCAL_EDIT_REMOTE_DELETE -> {
                                button("Keep mine", "btn small") { WebAccount.resolveConflict(c, SyncConflictResolution.KEEP_LOCAL, ::toast) }
                                button("Accept delete", "btn small") { WebAccount.resolveConflict(c, SyncConflictResolution.USE_REMOTE, ::toast) }
                            }
                            SyncConflictKind.LOCAL_DELETE_REMOTE_EDIT -> {
                                button("Use cloud", "btn small") { WebAccount.resolveConflict(c, SyncConflictResolution.USE_REMOTE, ::toast) }
                                button("Delete everywhere", "btn small") { WebAccount.resolveConflict(c, SyncConflictResolution.KEEP_LOCAL, ::toast) }
                            }
                        }
                    }
                }
            }
        }
        b.add("h4", "section", "Delete account")
        b.add("p", "muted", "Deletes the account, its synced lineups and screenshots from the server. Lineups saved in this browser stay.")
        b.add("div", "actions") {
            if (!confirmDelete) button("Delete account…", "btn") { confirmDelete = true; render() }
            else {
                button("Yes, delete it", "btn danger") { WebAccount.deleteAccount(::toast) { confirmDelete = false; toast("Account deleted") } }
                button("Cancel", "btn") { confirmDelete = false; render() }
            }
        }
        if (WebAccount.busy) b.add("p", "muted", "Working…")
    }
}
