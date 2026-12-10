package dev.blackorange.mdm

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedScroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class MainActivity : ComponentActivity() {
    /** A link or file that arrived from outside; the UI adds it. */
    private var incoming by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        incoming = linkFrom(intent)
        setContent {
            MdmTheme {
                MainScreen(
                    incoming = incoming,
                    onIncomingHandled = { incoming = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incoming = linkFrom(intent)
    }

    /** The link in a VIEW or SEND intent: a magnet or address as text, or a .torrent as content://. */
    private fun linkFrom(intent: Intent?): String? = when (intent?.action) {
        Intent.ACTION_VIEW -> intent.data?.toString()
        Intent.ACTION_SEND -> {
            // Apps share "Title https://…" as often as a bare link: take the first link in it.
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            text?.let { LINK.find(it)?.value ?: it.trim() }
                ?: streamOf(intent)?.toString()
        }
        else -> null
    }

    @Suppress("DEPRECATION")
    private fun streamOf(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else intent.getParcelableExtra(Intent.EXTRA_STREAM)

    private companion object {
        val LINK = Regex("""(magnet:\?\S+|(https?|ftp)://\S+)""", RegexOption.IGNORE_CASE)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen(incoming: String?, onIncomingHandled: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var items by remember { mutableStateOf<List<Item>>(emptyList()) }
    var showAdd by remember { mutableStateOf(false) }
    /** The torrent whose files are being chosen. */
    var chooseId by remember { mutableStateOf<String?>(null) }
    /** Torrents whose file list the person closed without deciding: not opened again by itself. */
    val dismissed = remember { mutableStateListOf<String>() }

    // Downloads go to the public Download folder, which needs access to all files (Android 11+)
    // or the storage permission (older).
    var hasStorage by remember { mutableStateOf(storageAccess(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) hasStorage = storageAccess(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val legacyStorage = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { hasStorage = storageAccess(context) }
    LaunchedEffect(hasStorage) {
        if (hasStorage) {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            withContext(Dispatchers.IO) { Native.setDownloadDir(dir.absolutePath) }
        }
    }

    val notifications = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {}

    fun report(answer: String) {
        Native.errorOf(answer)?.let { scope.launch { snackbar.showSnackbar(it) } }
    }

    /** Adds a link, magnet, or a content:// .torrent file. */
    fun add(link: String) {
        scope.launch {
            val answer = withContext(Dispatchers.IO) {
                if (link.startsWith("content://") || link.startsWith("file://")) {
                    val copy = File(context.cacheDir, "added-${System.nanoTime()}.torrent")
                    context.contentResolver.openInputStream(Uri.parse(link))?.use { input ->
                        copy.outputStream().use { input.copyTo(it) }
                    }
                    Native.addTorrentFile(copy.absolutePath)
                } else {
                    Native.add(link)
                }
            }
            report(answer)
            DownloadService.start(context)
        }
    }

    val pickTorrent = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let { add(it.toString()) } }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    LaunchedEffect(incoming) {
        incoming?.let { add(it); onIncomingHandled() }
    }
    LaunchedEffect(Unit) {
        while (true) {
            withContext(Dispatchers.IO) { Native.list() }?.let { items = it }
            delay(1000)
        }
    }
    // A torrent whose files are known asks the person which to take.
    LaunchedEffect(items) {
        if (chooseId == null) {
            items.firstOrNull { it.status == "choose" && it.id !in dismissed }
                ?.let { chooseId = it.id }
        }
    }

    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                scrollBehavior = scroll,
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAdd = true },
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                text = { Text(stringResource(R.string.add)) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (items.isEmpty()) {
            EmptyState(Modifier.padding(padding).fillMaxSize())
        } else {
            LazyColumn(
                Modifier.padding(padding).fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(items, key = { it.id }) { item ->
                    ItemCard(
                        item,
                        onPause = { scope.launch(Dispatchers.IO) { report(Native.pause(item.id)) } },
                        onResume = {
                            scope.launch(Dispatchers.IO) { report(Native.resume(item.id)) }
                            DownloadService.start(context)
                        },
                        onRemove = { scope.launch(Dispatchers.IO) { Native.remove(item.id, false) } },
                        onChoose = {
                            dismissed.remove(item.id)
                            chooseId = item.id
                        },
                    )
                }
            }
        }
    }

    chooseId?.let { id ->
        ChooseFilesDialog(
            id = id,
            onLater = {
                dismissed.add(id)
                chooseId = null
            },
            onCancel = {
                scope.launch(Dispatchers.IO) { Native.remove(id, false) }
                chooseId = null
            },
            onStart = { files ->
                chooseId = null
                scope.launch {
                    report(withContext(Dispatchers.IO) { Native.torrentStart(id, files) })
                    DownloadService.start(context)
                }
            },
        )
    }

    if (!hasStorage) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.storage_title)) },
            text = { Text(stringResource(R.string.storage_text)) },
            confirmButton = {
                TextButton(onClick = {
                    if (Build.VERSION.SDK_INT >= 30) {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:${context.packageName}"),
                            ),
                        )
                    } else {
                        legacyStorage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    }
                }) { Text(stringResource(R.string.allow)) }
            },
            dismissButton = {
                TextButton(onClick = { hasStorage = true }) { Text(stringResource(R.string.later)) }
            },
        )
    }

    if (showAdd) {
        AddDialog(
            onDismiss = { showAdd = false },
            onAdd = { link ->
                showAdd = false
                add(link)
            },
            onPickTorrent = {
                showAdd = false
                pickTorrent.launch(arrayOf("*/*"))
            },
        )
    }
}

@Composable
private fun EmptyState(modifier: Modifier) {
    Column(
        modifier.padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(88.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_download),
                contentDescription = null,
                modifier = Modifier.size(44.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.empty_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun statusLabel(status: String): String = stringResource(
    when (status) {
        "connecting" -> R.string.status_connecting
        "downloading" -> R.string.status_downloading
        "paused" -> R.string.status_paused
        "done" -> R.string.status_done
        "error" -> R.string.status_error
        "checking" -> R.string.status_checking
        "resolving" -> R.string.status_resolving
        "choose" -> R.string.status_choose
        else -> R.string.status_connecting
    },
)

@Composable
private fun ItemCard(
    item: Item,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRemove: () -> Unit,
    onChoose: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val (icon, tint) = when {
        item.status == "error" -> R.drawable.ic_error to scheme.error
        item.status == "done" -> R.drawable.ic_check_circle to scheme.primary
        item.kind == "torrent" -> R.drawable.ic_torrent to scheme.tertiary
        else -> R.drawable.ic_download to scheme.primary
    }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(icon), contentDescription = null, tint = tint)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    item.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.total > 0 && item.status != "choose") {
                    LinearProgressIndicator(
                        progress = { (item.done.toFloat() / item.total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(3.dp)),
                    )
                } else if (item.active) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().clip(RoundedCornerShape(3.dp)))
                }
                val size = when {
                    item.total > 0 && item.status == "choose" -> formatSize(item.total)
                    item.total > 0 -> "${formatSize(item.done)} / ${formatSize(item.total)}"
                    item.done > 0 -> formatSize(item.done)
                    else -> ""
                }
                val speed = if (item.speed > 0) "${formatSize(item.speed)}/s" else ""
                val line = listOf(statusLabel(item.status), size, speed)
                    .filter { it.isNotEmpty() }
                    .joinToString(" · ")
                Text(line, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                item.error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.error)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (item.status == "choose") {
                        FilledTonalButton(onClick = onChoose) { Text(stringResource(R.string.status_choose)) }
                    } else if (item.active && !item.id.startsWith("pend:")) {
                        IconButton(onClick = onPause) {
                            Icon(painterResource(R.drawable.ic_pause), stringResource(R.string.pause))
                        }
                    } else if ((item.status == "paused" || item.status == "error") && !item.id.startsWith("pend:")) {
                        IconButton(onClick = onResume) {
                            Icon(painterResource(R.drawable.ic_play), stringResource(R.string.resume))
                        }
                    }
                    IconButton(onClick = onRemove) {
                        Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.remove))
                    }
                }
            }
        }
    }
}

@Composable
private fun AddDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit, onPickTorrent: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.link_hint)) },
                    placeholder = { Text("https://…  magnet:?…") },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { clipboard.getText()?.text?.let { text = it.trim() } }) {
                        Text(stringResource(R.string.paste))
                    }
                    TextButton(onClick = onPickTorrent) { Text(stringResource(R.string.pick_torrent)) }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank(),
                onClick = { onAdd(text.trim()) },
            ) { Text(stringResource(R.string.download)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The files of a torrent, to tick before it starts. */
@Composable
private fun ChooseFilesDialog(
    id: String,
    onLater: () -> Unit,
    onCancel: () -> Unit,
    onStart: (List<Int>) -> Unit,
) {
    var info by remember(id) { mutableStateOf<TorrentInfo?>(null) }
    val chosen = remember(id) { mutableStateListOf<Int>() }
    LaunchedEffect(id) {
        val loaded = withContext(Dispatchers.IO) { Native.torrentFiles(id) }
        if (loaded == null) {
            onCancel()
        } else {
            chosen.clear()
            chosen.addAll(loaded.files.map { it.index })
            info = loaded
        }
    }
    val files = info?.files.orEmpty()
    val chosenSize = files.filter { it.index in chosen }.sumOf { it.size }
    AlertDialog(
        onDismissRequest = onLater,
        title = { Text(stringResource(R.string.choose_files_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (info == null) {
                    Text(stringResource(R.string.loading))
                } else {
                    Text(
                        info!!.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row {
                        TextButton(onClick = {
                            chosen.clear()
                            chosen.addAll(files.map { it.index })
                        }) { Text(stringResource(R.string.select_all)) }
                        TextButton(onClick = { chosen.clear() }) { Text(stringResource(R.string.select_none)) }
                    }
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(files, key = { it.index }) { file ->
                            val on = file.index in chosen
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    if (on) chosen.remove(file.index) else chosen.add(file.index)
                                },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = on,
                                    onCheckedChange = {
                                        if (on) chosen.remove(file.index) else chosen.add(file.index)
                                    },
                                )
                                Icon(
                                    painterResource(R.drawable.ic_file),
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Column(Modifier.padding(start = 10.dp)) {
                                    Text(
                                        file.path,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        formatSize(file.size),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        stringResource(
                            R.string.selected_of,
                            formatSize(chosenSize),
                            formatSize(info!!.total),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = info != null && chosen.isNotEmpty(),
                onClick = { onStart(chosen.toList()) },
            ) { Text(stringResource(R.string.start)) }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

private fun storageAccess(context: android.content.Context): Boolean =
    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else ContextCompat.checkSelfPermission(
        context, Manifest.permission.WRITE_EXTERNAL_STORAGE,
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED

fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var i = -1
    while (value >= 1024 && i < units.lastIndex) { value /= 1024; i++ }
    return String.format(Locale.US, "%.1f %s", value, units[i])
}
