package app.cs2lineups.web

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
                button("←", "icon") { Views.closeTop(); page = null }.setAttribute("aria-label", "Back")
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
        b.add("p", "muted", "Sign in to keep your lineups, favourites and screenshots in sync with the Android app and your other devices. " +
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
        b.add("p", "muted", if (WebAccount.syncing) "Syncing…" else "Your lineups, favourites and screenshots sync with this account.")
        b.add("div", "actions") {
            button("Sync now", "btn") { WebAccount.sync() }
            button("Sign out", "btn") { WebAccount.signOut { toast("Signed out. Your lineups stay in this browser.") } }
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
