package app.cs2lineups

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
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
        val team = Team.get(this)
        setContent {
            val view = LocalView.current
            SideEffect { view.keepScreenOn = settings.keepScreenOn }
            var mapId by remember {
                mutableStateOf(prefs.getString("map", MAPS[0].first)?.takeIf { id -> MAPS.any { it.first == id } } ?: MAPS[0].first)
            }
            // The leader called an execute on another map: go there so the prompt can show it.
            val call = team.group?.takeIf { team.hasNewCall }
            LaunchedEffect(call?.id, call?.callSeq) {
                val target = call?.mapId ?: return@LaunchedEffect
                if (target != mapId && MAPS.any { it.first == target }) { mapId = target; prefs.edit().putString("map", target).apply() }
            }
            AppTheme {
                // key() gives each map fresh screen state (grenade, selection, position);
                // dataVersion reloads the files after a sync rewrites them.
                key(mapId, account.dataVersion) {
                    val repo = remember { LineupRepository(applicationContext, mapId, account::changed) }
                    LineupApp(repo, settings, account, team, MAPS) { mapId = it; prefs.edit().putString("map", it).apply() }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        Team.get(this).setForeground(true)
    }

    override fun onStop() {
        Team.get(this).setForeground(false)
        super.onStop()
    }

    companion object {
        val MAPS = app.cs2lineups.core.Maps.all
    }
}
