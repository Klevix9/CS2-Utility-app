package app.cs2lineups

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import app.cs2lineups.ui.AppTheme
import app.cs2lineups.ui.LineupApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        val settings = AppSettings(applicationContext)
        val account = Account.get(this)
        setContent {
            val view = LocalView.current
            SideEffect { view.keepScreenOn = settings.keepScreenOn }
            var mapId by remember {
                mutableStateOf(prefs.getString("map", MAPS[0].first)?.takeIf { id -> MAPS.any { it.first == id } } ?: MAPS[0].first)
            }
            AppTheme {
                // key() gives each map fresh screen state (grenade, selection, position);
                // dataVersion reloads the files after a sync rewrites them.
                key(mapId, account.dataVersion) {
                    val repo = remember { LineupRepository(applicationContext, mapId, account::changed) }
                    LineupApp(repo, settings, account, MAPS) { mapId = it; prefs.edit().putString("map", it).apply() }
                }
            }
        }
    }

    companion object {
        val MAPS = app.cs2lineups.core.Maps.all
    }
}
