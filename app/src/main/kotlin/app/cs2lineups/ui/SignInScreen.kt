package app.cs2lineups.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.cs2lineups.Account
import kotlinx.coroutines.launch

/**
 * Email-code sign-in. Shown once on first launch (with "Continue as guest") and
 * from Settings. Everything is saveable so switching to the mail app keeps the step.
 */
@Composable
fun SignInScreen(account: Account, guestLabel: String, onGuest: () -> Unit, onSignedIn: (synced: Boolean) -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var codeSent by rememberSaveable { mutableStateOf(false) }
    // Not saveable: after recreation no request is running, and a stuck true would lock every button.
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun run(action: suspend () -> Unit) {
        busy = true; error = null
        scope.launch {
            runCatching { action() }.onFailure { error = friendly(it) }
            busy = false
        }
    }
    val validEmail = email.trim().let { '@' in it && '.' in it.substringAfter('@') }
    fun send() { if (validEmail && !busy) run { account.sendCode(email.trim()); codeSent = true } }
    fun verify() { if (code.length >= 6 && !busy) run { onSignedIn(account.verify(email.trim(), code.trim())) } }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("CS2 UTILITY", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.5.sp)
                Text("Keep your lineups safe", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "Sign in to sync your lineups, favourites, and aim screenshots across phones and tablets. " +
                        "Playlists stay local to each device and personal video clips are not uploaded (use Export backup in the menu for full backups). " +
                        "No password: we email you a code. Guests keep everything on this device.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!codeSent) {
                    OutlinedTextField(
                        email, { email = it; error = null },
                        label = { Text("Email") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = ::send, enabled = validEmail && !busy, modifier = Modifier.fillMaxWidth()) {
                        Text(if (busy) "Sending…" else "Email me a code")
                    }
                } else {
                    Text("We sent a 6-digit code to ${email.trim()}. It can take a minute; check spam too.")
                    OutlinedTextField(
                        code, { v -> code = v.filter { it.isDigit() }.take(8); error = null },
                        label = { Text("Code") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { verify() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = ::verify, enabled = code.length >= 6 && !busy, modifier = Modifier.fillMaxWidth()) {
                        Text(if (busy) "Signing in…" else "Sign in")
                    }
                    TextButton(onClick = { codeSent = false; code = "" }, enabled = !busy) { Text("Use a different email") }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OutlinedButton(onClick = onGuest, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(guestLabel) }
            }
        }
    }
}

private fun friendly(e: Throwable): String {
    val msg = e.message.orEmpty().lowercase()
    return when {
        "expired" in msg || "invalid" in msg || "token" in msg -> "That code didn't work. Check it, or send a new one."
        "rate" in msg || "too many" in msg -> "Too many tries. Wait a minute and try again."
        "unable to resolve" in msg || "timeout" in msg || "connect" in msg -> "No connection. Check your internet and try again."
        else -> "Something went wrong. Try again."
    }
}
