package dev.blackorange.mdm

import android.content.Context
import android.net.ConnectivityManager

/** The settings that act on downloads while they run: Wi-Fi only, and no seeding. */
object Guard {
    private val heldByNetwork = mutableSetOf<String>()
    private val seedPaused = mutableSetOf<String>()

    /** Call from a background thread, with the current list. */
    @Synchronized
    fun tick(context: Context, items: List<Item>) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val metered = cm?.isActiveNetworkMetered ?: false
        if (Prefs.wifiOnly && metered) {
            items.filter { it.active && !it.id.startsWith("pend:") && it.id !in heldByNetwork }
                .forEach {
                    Native.pause(it.id)
                    heldByNetwork.add(it.id)
                }
        } else if (heldByNetwork.isNotEmpty()) {
            heldByNetwork.toList().forEach { Native.resume(it) }
            heldByNetwork.clear()
        }
        if (Prefs.noSeed) {
            items.filter { it.kind == "torrent" && it.finished && it.status == "done" && it.id !in seedPaused }
                .forEach {
                    Native.pause(it.id)
                    seedPaused.add(it.id)
                }
        }
    }

    /** Downloads waiting for Wi-Fi: the service stays up for them. */
    @Synchronized
    fun holding(): Boolean = heldByNetwork.isNotEmpty()
}
