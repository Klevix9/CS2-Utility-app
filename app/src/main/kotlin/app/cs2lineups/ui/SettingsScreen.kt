package app.cs2lineups.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.cs2lineups.Account
import app.cs2lineups.AppSettings
import app.cs2lineups.LineupRepository
import app.cs2lineups.core.Grenade
import app.cs2lineups.core.PracticeConfig
import app.cs2lineups.core.Side
import app.cs2lineups.core.UiMode

/** Full-screen settings, opened from the menu. */
@Composable
fun SettingsScreen(
    settings: AppSettings,
    repo: LineupRepository,
    account: Account,
    onSignIn: () -> Unit,
    onShowUnrecordedChanged: () -> Unit,
    onPickRadar: () -> Unit,
    onCopied: (String) -> Unit,
    onClose: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var commandsOpen by rememberSaveable { mutableStateOf(false) }
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                Text("Settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
                InterfaceModeCard(settings)
                if (account.enabled) AccountSection(account, onSignIn, onCopied)
                Section("When the app opens")
                Label("Show this grenade")
                ChoiceChips(
                    Grenade.entries, settings.defaultGrenade, { it.label }, settings::changeDefaultGrenade,
                    modifier = Modifier.padding(horizontal = 16.dp), dotColor = { it.color },
                )
                Label("Show this side")
                ChoiceChips(
                    listOf<Side?>(null, Side.T, Side.CT), settings.defaultSide, { it?.label ?: "Both sides" },
                    settings::changeDefaultSide, modifier = Modifier.padding(horizontal = 16.dp),
                )

                Section("Display")
                Toggle("Keep screen on", "Stops the phone sleeping while it sits next to your PC.", settings.keepScreenOn) {
                    settings.changeKeepScreenOn(it)
                }
                Toggle(
                    "Show unrecorded lineups",
                    "Advanced mode only: lineups with an approximate spot and no aim screenshot yet. Hidden in Simple mode.",
                    repo.showUnrecorded,
                ) { repo.changeShowUnrecorded(it); onShowUnrecordedChanged() }
                Toggle(
                    "Card view for instructions",
                    "Shows each lineup as three panels: where to stand, where to aim, how to throw.",
                    repo.cardLayout,
                ) { repo.changeCardLayout(it) }
                Toggle("Animated walkthrough", "Off shows each walkthrough step as a still.", repo.animateWalkthrough) {
                    repo.changeAnimateWalkthrough(it)
                }

                Section("${repo.map.displayName} radar")
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onPickRadar) { Text("Use my own image…") }
                    // Reading radarImage (state) makes this row update right after picking or clearing.
                    if (repo.radarImage.let { repo.hasCustomRadar }) TextButton(onClick = repo::clearRadar) { Text("Use drawn map") }
                }

                Section("Practice server")
                Text(
                    "Paste these into the CS2 console on a local server to practise lineups.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = { clipboard.setText(AnnotatedString(PracticeConfig.script())); onCopied("Practice commands copied") },
                    ) { Text("Copy all commands") }
                    TextButton(onClick = { commandsOpen = !commandsOpen }) {
                        Text(if (commandsOpen) "Hide list" else "Show list")
                        Icon(
                            if (commandsOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                            contentDescription = null,
                        )
                    }
                }
                if (commandsOpen) {
                    for ((cmd, what) in PracticeConfig.commands) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                            Text(cmd, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                            Text(what, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                Section("About")
                val email = account.email
                Text(
                    "CS2 Utility $version\n" + (
                        if (account.enabled && email != null) "Your lineups are saved on this device and synced to your account ($email)."
                        else "Everything you add is stored only on this device."
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
    }
}

/** Simple / Advanced choice, near the top so it's easy to find. */
@Composable
private fun InterfaceModeCard(settings: AppSettings) {
    Column(
        Modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Interface mode", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        ChoiceChips(UiMode.entries, settings.uiMode, { it.label }, settings::changeUiMode)
        Text(
            "Simple: the common, forgiving lineups across the map, with step-by-step cues.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Advanced: every lineup, with throw lines on the map and a grid of quick cue cards.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Section(title: String) {
    HorizontalDivider(Modifier.padding(top = 16.dp))
    Text(
        title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
}

/** A whole-row switch, so the large label is the tap target, not just the switch. */
@Composable
private fun Toggle(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun AccountSection(account: Account, onSignIn: () -> Unit, onMessage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    fun run(done: String, action: suspend () -> Unit) {
        scope.launch { runCatching { action() }.onSuccess { onMessage(done) }.onFailure { onMessage("Couldn't reach the server. Try again.") } }
    }
    Section("Account")
    val email = account.email
    if (email == null) {
        Text(
            "You're using the app as a guest. Your lineups are only on this device.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Button(onClick = onSignIn, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { Text("Sign in or create account") }
        return
    }
    Text("Signed in as $email", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp))
    Text(
        "Lineups you add and your favourites sync automatically.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { run("Synced") { account.syncNow() } }, enabled = !account.syncing) {
            Text(if (account.syncing) "Syncing…" else "Sync now")
        }
        TextButton(onClick = { run("Signed out. Your lineups stay on this device.") { account.signOut() } }) { Text("Sign out") }
    }
    if (confirmDelete) {
        Text(
            "Delete your account and everything backed up to it? Lineups on this device stay. This can't be undone.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { confirmDelete = false; run("Account deleted") { account.deleteAccount() } }) { Text("Yes, delete it") }
            TextButton(onClick = { confirmDelete = false }) { Text("Keep my account") }
        }
    } else {
        TextButton(onClick = { confirmDelete = true }, modifier = Modifier.padding(horizontal = 4.dp)) {
            Text("Delete account", color = MaterialTheme.colorScheme.error)
        }
    }
}
