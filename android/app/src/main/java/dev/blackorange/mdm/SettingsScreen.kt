package dev.blackorange.mdm

import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** "content://…/tree/primary%3ADownload%2FMDM" → "/storage/emulated/0/Download/MDM". */
private fun pathOf(tree: Uri): String? {
    val id = DocumentsContract.getTreeDocumentId(tree)
    val (volume, rel) = id.split(":", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
    val root = if (volume == "primary") Environment.getExternalStorageDirectory().absolutePath
    else "/storage/$volume"
    return if (volume == "home") null else (if (rel.isEmpty()) root else "$root/$rel")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var limitDialog by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val path = uri?.let(::pathOf) ?: return@rememberLauncherForActivityResult
        Prefs.putDownloadDir(path)
        scope.launch(Dispatchers.IO) { Native.setDownloadDir(path) }
    }
    fun relimit() = scope.launch(Dispatchers.IO) { Prefs.applyLimits() }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back))
                    }
                },
                scrollBehavior = scroll,
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            Section(R.string.set_storage)
            Entry(
                title = stringResource(R.string.set_folder),
                value = Prefs.downloadDir ?: stringResource(R.string.set_folder_default),
                onClick = { picker.launch(null) },
            )
            if (Prefs.downloadDir != null) {
                Entry(
                    title = stringResource(R.string.set_folder_reset),
                    value = null,
                    onClick = {
                        Prefs.putDownloadDir(null)
                        val def = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                        scope.launch(Dispatchers.IO) { Native.setDownloadDir(def.absolutePath) }
                    },
                )
            }

            Section(R.string.set_limits)
            Entry(
                stringResource(R.string.set_down),
                limitText(Prefs.downKb),
            ) { limitDialog = "down" }
            Entry(
                stringResource(R.string.set_up),
                limitText(Prefs.upKb),
            ) { limitDialog = "up" }
            Entry(
                stringResource(R.string.set_connections),
                if (Prefs.connections == 0) stringResource(R.string.set_auto) else Prefs.connections.toString(),
            ) { limitDialog = "conn" }
            Text(
                stringResource(R.string.set_limits_note),
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Section(R.string.set_behaviour)
            Toggle(R.string.set_wifi, R.string.set_wifi_hint, Prefs.wifiOnly) { Prefs.putWifiOnly(it) }
            Toggle(R.string.set_noseed, R.string.set_noseed_hint, Prefs.noSeed) { Prefs.putNoSeed(it) }

            Toggle(R.string.set_clip, R.string.set_clip_hint, Prefs.clip) { Prefs.putClip(it) }

            Section(R.string.set_look)
            Row(
                Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(0 to R.string.theme_system, 1 to R.string.theme_light, 2 to R.string.theme_dark)
                    .forEach { (v, label) ->
                        FilterChip(
                            selected = Prefs.theme.intValue == v,
                            onClick = { Prefs.putTheme(v) },
                            label = { Text(stringResource(label)) },
                        )
                    }
            }
            Text(
                stringResource(R.string.set_about, BuildConfig.VERSION_NAME),
                modifier = Modifier.padding(24.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    limitDialog?.let { which ->
        val current = when (which) { "down" -> Prefs.downKb; "up" -> Prefs.upKb; else -> Prefs.connections }
        var text by remember(which) { mutableStateOf(if (current == 0) "" else current.toString()) }
        AlertDialog(
            onDismissRequest = { limitDialog = null },
            title = {
                Text(
                    stringResource(
                        when (which) {
                            "down" -> R.string.set_down
                            "up" -> R.string.set_up
                            else -> R.string.set_connections
                        },
                    ),
                )
            },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { v -> text = v.filter { it.isDigit() }.take(6) },
                    singleLine = true,
                    label = {
                        Text(
                            stringResource(
                                if (which == "conn") R.string.set_conn_hint else R.string.set_kb_hint,
                            ),
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val n = text.toIntOrNull() ?: 0
                    when (which) {
                        "down" -> Prefs.putDownKb(n)
                        "up" -> Prefs.putUpKb(n)
                        else -> Prefs.putConnections(n.coerceAtMost(32))
                    }
                    relimit()
                    limitDialog = null
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { limitDialog = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun limitText(kb: Int): String = when {
    kb == 0 -> stringResource(R.string.set_unlimited)
    kb >= 1024 -> String.format(java.util.Locale.US, "%.1f MB/s", kb / 1024.0)
    else -> "$kb KB/s"
}

@Composable
private fun Section(title: Int) {
    Text(
        stringResource(title),
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 4.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun Entry(title: String, value: String?, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(PaddingValues(horizontal = 24.dp, vertical = 12.dp)),
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (value != null) {
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Toggle(title: Int, hint: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }
            .padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
