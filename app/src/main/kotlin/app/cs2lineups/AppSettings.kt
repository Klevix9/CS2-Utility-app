package app.cs2lineups

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.cs2lineups.core.Grenade
import app.cs2lineups.core.Side
import app.cs2lineups.core.UiMode

/** App-wide preferences (not per map), in the same "settings" file the repository uses. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var defaultGrenade by mutableStateOf(
        runCatching { Grenade.valueOf(prefs.getString("defaultGrenade", null)!!) }.getOrDefault(Grenade.SMOKE)
    )
        private set

    /** Null means both sides. */
    var defaultSide by mutableStateOf(
        prefs.getString("defaultSide", null)?.let { runCatching { Side.valueOf(it) }.getOrNull() }
    )
        private set

    var keepScreenOn by mutableStateOf(prefs.getBoolean("keepScreenOn", true))
        private set

    /** Rotates the radar so the selected side's spawn sits at the bottom. Off by default. */
    var rotateMapBySide by mutableStateOf(prefs.getBoolean("rotateMapBySide", false))
        private set

    /** Simple (curated easy lineups, guided cues) or Advanced (every lineup, trajectory map + cue grid). Pref `uiMode`. */
    var uiMode by mutableStateOf(UiMode.parse(prefs.getString("uiMode", null)))
        private set

    /** The first-launch sign-in screen was dismissed (or used). */
    var welcomeSeen by mutableStateOf(prefs.getBoolean("welcomeSeen", false))
        private set

    fun markWelcomeSeen() { welcomeSeen = true; prefs.edit().putBoolean("welcomeSeen", true).apply() }
    fun changeDefaultGrenade(g: Grenade) { defaultGrenade = g; prefs.edit().putString("defaultGrenade", g.name).apply() }
    fun changeDefaultSide(s: Side?) { defaultSide = s; prefs.edit().putString("defaultSide", s?.name).apply() }
    fun changeUiMode(m: UiMode) { uiMode = m; prefs.edit().putString("uiMode", m.key).apply() }
    fun changeKeepScreenOn(on: Boolean) { keepScreenOn = on; prefs.edit().putBoolean("keepScreenOn", on).apply() }
    fun changeRotateMapBySide(on: Boolean) { rotateMapBySide = on; prefs.edit().putBoolean("rotateMapBySide", on).apply() }
}
