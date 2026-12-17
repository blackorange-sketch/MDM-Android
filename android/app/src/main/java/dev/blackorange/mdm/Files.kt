package dev.blackorange.mdm

import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File

/** Finding, opening and sharing what a finished download saved. */
object Files {
    /** The file to open for [item]; a torrent with many files gives its biggest one. Call off the main thread. */
    fun resolve(item: Item): File? {
        val d = Native.details(item.id) ?: return null
        if (d.kind != "torrent") return d.path?.let(::File)?.takeIf { it.exists() }
        val dir = d.dir ?: return null
        val root = File(dir, item.name)
        if (root.isFile) return root
        return d.files.filter { it.wanted }.sortedByDescending { it.size }
            .asSequence()
            .flatMap { sequenceOf(File(root, it.path), File(dir, it.path)) }
            .firstOrNull { it.isFile }
            ?: root.takeIf { it.exists() }
    }

    private fun mime(file: File) =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"

    private fun uri(context: Context, file: File) =
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    fun open(context: Context, file: File): Boolean = runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri(context, file), if (file.isDirectory) "resource/folder" else mime(file))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.isSuccess

    fun share(context: Context, file: File): Boolean = runCatching {
        val send = Intent(Intent.ACTION_SEND)
            .setType(mime(file))
            .putExtra(Intent.EXTRA_STREAM, uri(context, file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
}
