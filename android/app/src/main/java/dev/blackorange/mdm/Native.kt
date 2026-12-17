package dev.blackorange.mdm

import android.content.Context
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch

/** The Rust core (engine + torrents). Everything goes through two JNI calls with JSON. */
object Native {
    init {
        System.loadLibrary("mdm_android_core")
    }

    @JvmStatic
    private external fun initTls(context: Context)

    @JvmStatic
    private external fun init(dataDir: String, downloadDir: String): String

    @JvmStatic
    private external fun call(method: String, args: String): String

    private val ready = CountDownLatch(1)

    @Volatile
    var initError: String = ""
        private set

    /** Starts the core on a background thread; [request] waits until it is up. */
    fun start(context: Context) {
        val app = context.applicationContext
        Thread {
            initError = try {
                val dir = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: app.filesDir
                initTls(app)
                init(app.filesDir.absolutePath, dir.absolutePath)
            } catch (t: Throwable) {
                t.message ?: t.javaClass.simpleName
            }
            ready.countDown()
        }.start()
    }

    /** Blocks: call from a background thread only. Returns the core's JSON answer. */
    fun request(method: String, args: JSONObject = JSONObject()): String {
        ready.await()
        if (initError.isNotEmpty()) return JSONObject().put("error", initError).toString()
        return call(method, args.toString())
    }

    fun add(link: String) = request("add", JSONObject().put("link", link))

    fun addTorrentFile(path: String) = request("add_torrent_file", JSONObject().put("path", path))

    /** New downloads go to [path] (existing ones keep their folder). */
    fun setDownloadDir(path: String) = request("set_download_dir", JSONObject().put("path", path))

    /** The files of a torrent that is waiting for the person's choice. */
    fun torrentFiles(id: String): TorrentInfo? {
        val o = JSONObject(request("torrent_files", JSONObject().put("id", id)))
        if (o.has("error")) return null
        val arr = o.getJSONArray("files")
        return TorrentInfo(
            name = o.getString("name"),
            total = o.getLong("total"),
            files = List(arr.length()) { i ->
                val f = arr.getJSONObject(i)
                TorrentFile(f.getInt("index"), f.getString("path"), f.getLong("size"))
            },
        )
    }

    /** Starts the torrent with these files ([TorrentFile.index]). */
    fun torrentStart(id: String, files: List<Int>) =
        request("torrent_start", JSONObject().put("id", id).put("files", JSONArray(files)))

    /** What the expanded card shows; null when the core has nothing for it. */
    fun details(id: String): Details? {
        val o = JSONObject(request("details", JSONObject().put("id", id)))
        if (o.has("error")) return null
        val arr = o.getJSONArray("files")
        return Details(
            kind = o.getString("kind"),
            files = List(arr.length()) { i ->
                val f = arr.getJSONObject(i)
                FileProgress(
                    f.getInt("index"), f.getString("path"), f.getLong("size"),
                    f.getLong("done"), f.getBoolean("wanted"),
                )
            },
            uploaded = o.optLong("uploaded"),
            upSpeed = o.optLong("up_speed"),
            peers = o.optInt("peers"),
            peersSeen = o.optInt("peers_seen"),
            trackers = o.optInt("trackers"),
            url = o.optString("url").ifEmpty { null },
            path = if (o.isNull("path")) null else o.optString("path").ifEmpty { null },
            connections = o.optInt("connections"),
            dir = o.optString("dir").ifEmpty { null },
        )
    }

    /** The files a torrent downloads, from now on ([FileProgress.index]). */
    fun torrentChoose(id: String, files: List<Int>) =
        request("torrent_choose", JSONObject().put("id", id).put("files", JSONArray(files)))

    /** Speed limits in bytes/s (0: none) and connections per download (0: the engine's own). */
    fun setLimits(down: Long, up: Long, connections: Int) = request(
        "set_limits",
        JSONObject().put("down", down).put("up", up).put("connections", connections),
    )

    fun pause(id: String) = request("pause", JSONObject().put("id", id))

    fun resume(id: String) = request("resume", JSONObject().put("id", id))

    fun remove(id: String, deleteFiles: Boolean) =
        request("remove", JSONObject().put("id", id).put("delete_files", deleteFiles))

    /** The list; null when the core answered with an error. */
    fun list(): List<Item>? {
        val text = request("list")
        if (!text.startsWith("[")) return null
        val arr = JSONArray(text)
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Item(
                id = o.getString("id"),
                kind = o.getString("kind"),
                name = o.getString("name"),
                status = o.getString("status"),
                done = o.optLong("done"),
                total = if (o.isNull("total")) -1 else o.optLong("total", -1),
                speed = o.optLong("speed"),
                error = if (o.isNull("error")) null else o.optString("error"),
            )
        }
    }

    /** The error in an answer, or null. */
    fun errorOf(answer: String): String? =
        runCatching { JSONObject(answer).optString("error").ifEmpty { null } }.getOrNull()
}

data class TorrentFile(val index: Int, val path: String, val size: Long)

data class TorrentInfo(val name: String, val total: Long, val files: List<TorrentFile>)

data class FileProgress(
    val index: Int,
    val path: String,
    val size: Long,
    val done: Long,
    val wanted: Boolean,
)

data class Details(
    val kind: String,
    val files: List<FileProgress>,
    val uploaded: Long,
    val upSpeed: Long,
    val peers: Int,
    val peersSeen: Int,
    val trackers: Int,
    val url: String?,
    val path: String?,
    val connections: Int,
    /** Torrents: the folder the download was put in (best effort). */
    val dir: String? = null,
)

data class Item(
    val id: String,
    val kind: String,
    val name: String,
    val status: String,
    val done: Long,
    val total: Long,
    val speed: Long,
    val error: String?,
) {
    /** When the app first saw it (for sorting); set by the list screen. */
    var added: Long = 0

    /** Done, or a torrent that has everything (and so may be paused to stop seeding). */
    val finished get() = status == "done" || (kind == "torrent" && total > 0 && done >= total)

    val active get() = status == "downloading" || status == "connecting" ||
        status == "resolving" || status == "checking"
}
