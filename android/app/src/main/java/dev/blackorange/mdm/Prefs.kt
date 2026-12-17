package dev.blackorange.mdm

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The person's settings. Read them from anywhere; the ones the screens show are Compose state. */
object Prefs {
    private lateinit var sp: SharedPreferences

    /** 0: the device's, 1: light, 2: dark. */
    val theme = mutableIntStateOf(0)

    /** Where new downloads go; null: the phone's Download folder. */
    var downloadDir by mutableStateOf<String?>(null)
        private set

    /** KB/s, 0: unlimited. */
    var downKb by mutableIntStateOf(0)
        private set
    var upKb by mutableIntStateOf(0)
        private set

    /** Connections per download, 0: the engine's own number. */
    var connections by mutableIntStateOf(0)
        private set

    var wifiOnly by mutableStateOf(false)
        private set

    /** Pause a torrent once it has everything, so it does not seed. */
    var noSeed by mutableStateOf(false)
        private set

    /** Offer a link found on the clipboard when the app opens. */
    var clip by mutableStateOf(true)
        private set

    var sortKey by mutableStateOf("added")
        private set
    var sortDesc by mutableStateOf(true)
        private set
    var grouped by mutableStateOf(true)
        private set

    fun init(context: Context) {
        sp = context.getSharedPreferences("mdm", Context.MODE_PRIVATE)
        theme.intValue = sp.getInt("theme", 0)
        downloadDir = sp.getString("dir", null)
        downKb = sp.getInt("down_kb", 0)
        upKb = sp.getInt("up_kb", 0)
        connections = sp.getInt("connections", 0)
        wifiOnly = sp.getBoolean("wifi_only", false)
        noSeed = sp.getBoolean("no_seed", false)
        clip = sp.getBoolean("clip", true)
        sortKey = sp.getString("sort", "added") ?: "added"
        sortDesc = sp.getBoolean("sort_desc", true)
        grouped = sp.getBoolean("grouped", true)
    }

    fun putTheme(v: Int) { theme.intValue = v; sp.edit().putInt("theme", v).apply() }
    fun putDownloadDir(v: String?) { downloadDir = v; sp.edit().putString("dir", v).apply() }
    fun putDownKb(v: Int) { downKb = v; sp.edit().putInt("down_kb", v).apply() }
    fun putUpKb(v: Int) { upKb = v; sp.edit().putInt("up_kb", v).apply() }
    fun putConnections(v: Int) { connections = v; sp.edit().putInt("connections", v).apply() }
    fun putWifiOnly(v: Boolean) { wifiOnly = v; sp.edit().putBoolean("wifi_only", v).apply() }
    fun putNoSeed(v: Boolean) { noSeed = v; sp.edit().putBoolean("no_seed", v).apply() }
    fun putClip(v: Boolean) { clip = v; sp.edit().putBoolean("clip", v).apply() }
    fun putGrouped(v: Boolean) { grouped = v; sp.edit().putBoolean("grouped", v).apply() }

    /** Picks a sort; the same one again turns it around. */
    fun sortBy(key: String) {
        if (key == sortKey) {
            sortDesc = !sortDesc
        } else {
            sortKey = key
            sortDesc = key != "name"
        }
        sp.edit().putString("sort", sortKey).putBoolean("sort_desc", sortDesc).apply()
    }

    /** When the person first saw this download here (for "date added"). */
    fun seen(id: String): Long {
        val key = "seen_$id"
        val known = sp.getLong(key, 0)
        if (known != 0L) return known
        val now = System.currentTimeMillis()
        sp.edit().putLong(key, now).apply()
        return now
    }

    /** Sends the limits to the core (on a background thread). */
    fun applyLimits() {
        Native.setLimits(downKb * 1024L, upKb * 1024L, connections)
    }
}
