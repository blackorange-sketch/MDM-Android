package dev.blackorange.mdm

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material3.FilterChip
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
            val dark = when (Prefs.theme.intValue) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            MdmTheme(dark) {
                var settings by remember { mutableStateOf(false) }
                if (settings) {
                    BackHandler { settings = false }
                    SettingsScreen(onBack = { settings = false })
                } else {
                    MainScreen(
                        incoming = incoming,
                        onIncomingHandled = { incoming = null },
                        onSettings = { settings = true },
                    )
                }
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
private fun MainScreen(incoming: String?, onIncomingHandled: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var items by remember { mutableStateOf<List<Item>>(emptyList()) }
    var showAdd by remember { mutableStateOf(false) }
    var showSort by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    /** The download the person is about to remove. */
    var removing by remember { mutableStateOf<Item?>(null) }
    var resumes by remember { mutableIntStateOf(0) }
    val clipboard = LocalClipboardManager.current
    /** The torrent whose files are being chosen. */
    var chooseId by remember { mutableStateOf<String?>(null) }
    /** The cards that are open (id): tapping a download opens its details. */
    val expanded = remember { mutableStateListOf<String>() }
    /** Torrents whose file list the person closed without deciding: not opened again by itself. */
    val dismissed = remember { mutableStateListOf<String>() }

    // Downloads go to the public Download folder, which needs access to all files (Android 11+)
    // or the storage permission (older).
    var hasStorage by remember { mutableStateOf(storageAccess(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasStorage = storageAccess(context)
                resumes++
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val legacyStorage = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { hasStorage = storageAccess(context) }
    LaunchedEffect(hasStorage) {
        if (hasStorage) {
            val dir = Prefs.downloadDir
                ?: Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
            withContext(Dispatchers.IO) { Native.setDownloadDir(dir) }
        }
    }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Prefs.applyLimits() } }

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

    /** Opens or shares what a finished download saved. */
    fun useFile(item: Item, share: Boolean) {
        scope.launch {
            val file = withContext(Dispatchers.IO) { Files.resolve(item) }
            val ok = file != null && (if (share) Files.share(context, file) else Files.open(context, file))
            if (!ok) snackbar.showSnackbar(context.getString(R.string.cant_open))
        }
    }

    // A link copied before the app opened is offered once.
    LaunchedEffect(resumes) {
        if (!Prefs.clip || incoming != null) return@LaunchedEffect
        delay(600) // the clipboard can be read only once the window has focus
        val text = clipboard.getText()?.text?.trim() ?: return@LaunchedEffect
        if (!CLIP_LINK.matches(text) || text == lastOffered) return@LaunchedEffect
        lastOffered = text
        val result = snackbar.showSnackbar(
            context.getString(R.string.clip_offer),
            actionLabel = context.getString(R.string.add),
            duration = androidx.compose.material3.SnackbarDuration.Long,
        )
        if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) add(text)
    }

    fun forEachItem(pick: (Item) -> Boolean, act: (Item) -> Unit) {
        scope.launch(Dispatchers.IO) { items.filter(pick).forEach(act) }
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
            withContext(Dispatchers.IO) {
                Native.list()?.also { list -> list.forEach { it.added = Prefs.seen(it.id) } }
            }?.let { items = it }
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
                actions = {
                    Box {
                        IconButton(onClick = { showSort = true }) {
                            Icon(painterResource(R.drawable.ic_sort), stringResource(R.string.sort))
                        }
                        SortMenu(showSort) { showSort = false }
                    }
                    IconButton(onClick = onSettings) {
                        Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings))
                    }
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(painterResource(R.drawable.ic_more), stringResource(R.string.more))
                        }
                        DropdownMenu(showMenu, { showMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.pause_all)) },
                                onClick = {
                                    showMenu = false
                                    forEachItem({ it.active && !it.id.startsWith("pend:") }) { Native.pause(it.id) }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.resume_all)) },
                                onClick = {
                                    showMenu = false
                                    forEachItem({ it.status == "paused" && !it.finished }) { Native.resume(it.id) }
                                    DownloadService.start(context)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.clear_finished)) },
                                onClick = {
                                    showMenu = false
                                    forEachItem({ it.finished }) { Native.remove(it.id, false) }
                                },
                            )
                        }
                    }
                },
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
                item(key = "summary") { Summary(items) }
                item(key = "filters") { Filters(query, { query = it }, filter) { filter = it } }
                val shown = sorted(items).filter { item ->
                    (query.isBlank() || item.name.contains(query.trim(), ignoreCase = true)) &&
                        when (filter) {
                            "active" -> !item.finished
                            "done" -> item.finished
                            "torrent" -> item.kind == "torrent"
                            else -> true
                        }
                }
                if (shown.isEmpty()) {
                    item(key = "none") {
                        Text(
                            stringResource(R.string.nothing_found),
                            Modifier.fillMaxWidth().padding(24.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(shown, key = { it.id }) { item ->
                    SwipeRow(
                        item,
                        onToggle = {
                            if (item.active) scope.launch(Dispatchers.IO) { report(Native.pause(item.id)) }
                            else {
                                scope.launch(Dispatchers.IO) { report(Native.resume(item.id)) }
                                DownloadService.start(context)
                            }
                        },
                        onDelete = { removing = item },
                    ) {
                        ItemCard(
                            item,
                            expanded = item.id in expanded,
                            onToggle = {
                                if (item.id in expanded) expanded.remove(item.id) else expanded.add(item.id)
                            },
                            onPause = { scope.launch(Dispatchers.IO) { report(Native.pause(item.id)) } },
                            onResume = {
                                scope.launch(Dispatchers.IO) { report(Native.resume(item.id)) }
                                DownloadService.start(context)
                            },
                            onRemove = { removing = item },
                            onOpen = { useFile(item, false) },
                            onShare = { useFile(item, true) },
                            onChoose = {
                                dismissed.remove(item.id)
                                chooseId = item.id
                            },
                            onError = ::report,
                        )
                    }
                }
            }
        }
    }

    removing?.let { item ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.remove_title)) },
            text = { Text(item.name, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        removing = null
                        expanded.remove(item.id)
                        scope.launch(Dispatchers.IO) { Native.remove(item.id, false) }
                    }) { Text(stringResource(R.string.remove_list)) }
                    if (item.finished) {
                        TextButton(onClick = {
                            removing = null
                            expanded.remove(item.id)
                            scope.launch(Dispatchers.IO) { Native.remove(item.id, true) }
                        }) { Text(stringResource(R.string.remove_with_file)) }
                    }
                }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } },
        )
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

/** The list in the person's order; running ones first when grouped. */
private fun sorted(list: List<Item>): List<Item> {
    val by: Comparator<Item> = when (Prefs.sortKey) {
        "name" -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        "size" -> compareBy { it.total }
        "progress" -> compareBy { if (it.total > 0) it.done.toDouble() / it.total else 0.0 }
        "speed" -> compareBy { it.speed }
        else -> compareBy { it.added }
    }
    val ordered = if (Prefs.sortDesc) by.reversed() else by
    val group: Comparator<Item> = if (Prefs.grouped) {
        compareBy { if (it.finished) 1 else 0 }
    } else {
        compareBy { 0 }
    }
    return list.sortedWith(group.then(ordered))
}

@Composable
private fun SortMenu(show: Boolean, onDismiss: () -> Unit) {
    DropdownMenu(show, onDismiss) {
        val keys = listOf(
            "added" to R.string.sort_added,
            "name" to R.string.sort_name,
            "size" to R.string.sort_size,
            "progress" to R.string.sort_progress,
            "speed" to R.string.sort_speed,
        )
        keys.forEach { (key, label) ->
            val on = Prefs.sortKey == key
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(label) + if (on) (if (Prefs.sortDesc) "  ↓" else "  ↑") else "",
                        color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                },
                onClick = { Prefs.sortBy(key); onDismiss() },
            )
        }
        DropdownMenuItem(
            text = {
                Text(stringResource(R.string.sort_group) + if (Prefs.grouped) "  ✓" else "")
            },
            onClick = { Prefs.putGrouped(!Prefs.grouped); onDismiss() },
        )
    }
}

private var lastOffered: String? = null
private val CLIP_LINK = Regex("""(magnet:\?\S+|(https?|ftp)://\S+)""", RegexOption.IGNORE_CASE)

/** A search box and the filter chips. */
@Composable
private fun Filters(query: String, onQuery: (String) -> Unit, filter: String, onFilter: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            placeholder = { Text(stringResource(R.string.search)) },
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "all" to R.string.filter_all,
                "active" to R.string.filter_active,
                "done" to R.string.filter_done,
                "torrent" to R.string.filter_torrents,
            ).forEach { (key, label) ->
                FilterChip(selected = filter == key, onClick = { onFilter(key) }, label = { Text(stringResource(label)) })
            }
        }
    }
}

/** Swipe right: pause or resume; left: remove (asks first). The card snaps back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LazyItemScope.SwipeRow(
    item: Item,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    content: @Composable () -> Unit,
) {
    val pending = item.id.startsWith("pend:") || item.status == "choose"
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        when (value) {
            SwipeToDismissBoxValue.StartToEnd -> if (!pending) onToggle()
            SwipeToDismissBoxValue.EndToStart -> onDelete()
            else -> {}
        }
        false
    })
    SwipeToDismissBox(
        state,
        modifier = Modifier.animateItem(),
        enableDismissFromStartToEnd = !pending && !item.finished,
        backgroundContent = {
            val toStart = state.dismissDirection == SwipeToDismissBoxValue.EndToStart
            val color = when (state.dismissDirection) {
                SwipeToDismissBoxValue.EndToStart -> MaterialTheme.colorScheme.errorContainer
                SwipeToDismissBoxValue.StartToEnd -> MaterialTheme.colorScheme.secondaryContainer
                else -> Color.Transparent
            }
            Box(
                Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(color).padding(horizontal = 24.dp),
                contentAlignment = if (toStart) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                if (state.dismissDirection != SwipeToDismissBoxValue.Settled) {
                    Icon(
                        painterResource(
                            if (toStart) R.drawable.ic_delete
                            else if (item.active) R.drawable.ic_pause else R.drawable.ic_play,
                        ),
                        contentDescription = null,
                    )
                }
            }
        },
    ) { content() }
}
