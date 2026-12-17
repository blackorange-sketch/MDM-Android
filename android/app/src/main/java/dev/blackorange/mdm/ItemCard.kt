package dev.blackorange.mdm

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Files listed under one card; a torrent of thousands shows the first of them. */
private const val MAX_FILES = 200

@Composable
internal fun statusLabel(status: String): String = stringResource(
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

/** The totals above the list: speed and how many downloads run. */
@Composable
internal fun Summary(items: List<Item>) {
    val speed = items.sumOf { it.speed }
    val active = items.count { it.active }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill(stringResource(R.string.summary_speed, formatSize(speed)))
        Pill(stringResource(R.string.summary_active, active))
    }
}

@Composable
private fun Pill(text: String) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

/** One download: a tap opens its details (a torrent's files with progress, the swarm, the time left). */
@Composable
internal fun ItemCard(
    item: Item,
    expanded: Boolean,
    onToggle: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRemove: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onChoose: () -> Unit,
    onError: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val pending = item.id.startsWith("pend:")
    val accent = when {
        item.status == "error" -> scheme.error
        item.kind == "torrent" -> scheme.tertiary
        else -> scheme.primary
    }
    val icon = when {
        item.status == "error" -> R.drawable.ic_error
        item.status == "done" -> R.drawable.ic_check_circle
        item.kind == "torrent" -> R.drawable.ic_torrent
        else -> R.drawable.ic_download
    }
    val progress = if (item.total > 0 && item.status != "choose") {
        (item.done.toFloat() / item.total).coerceIn(0f, 1f)
    } else {
        null
    }

    // Running downloads are tinted with the accent colour, finished ones are calm, failed ones red.
    val container = when {
        item.status == "error" -> scheme.errorContainer.copy(alpha = 0.55f)
        item.finished -> scheme.surfaceContainerLow
        item.status == "paused" -> scheme.surfaceContainerHigh
        item.kind == "torrent" -> scheme.tertiaryContainer.copy(alpha = 0.55f)
        else -> scheme.primaryContainer.copy(alpha = 0.55f)
    }
    ElevatedCard(
        Modifier.fillMaxWidth().animateContentSize(),
        colors = CardDefaults.elevatedCardColors(containerColor = container),
    ) {
        Column {
            Row(
                Modifier.clickable(onClick = onToggle).padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                    if (progress != null && item.status != "done") {
                        CircularProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxSize(),
                            strokeWidth = 3.dp,
                            color = accent,
                            trackColor = accent.copy(alpha = 0.16f),
                        )
                    } else {
                        Box(Modifier.fillMaxSize().clip(CircleShape).background(accent.copy(alpha = 0.14f)))
                    }
                    Icon(painterResource(icon), contentDescription = null, Modifier.size(22.dp), tint = accent)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        item.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = if (expanded) 4 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.active && progress == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().clip(RoundedCornerShape(3.dp)))
                    }
                    val size = when {
                        item.total > 0 && item.status == "choose" -> formatSize(item.total)
                        item.total > 0 -> "${formatSize(item.done)} / ${formatSize(item.total)}"
                        item.done > 0 -> formatSize(item.done)
                        else -> ""
                    }
                    val speed = if (item.speed > 0) "↓ ${formatSize(item.speed)}/s" else ""
                    val line = listOf(statusLabel(item.status), size, speed)
                        .filter { it.isNotEmpty() }
                        .joinToString(" · ")
                    Text(line, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    item.error?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.error)
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    if (progress != null && item.status != "done") {
                        Text(
                            "${(progress * 100).toInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = accent,
                        )
                    }
                    when {
                        item.finished && !pending -> IconButton(onClick = onOpen) {
                            Icon(painterResource(R.drawable.ic_open), stringResource(R.string.open))
                        }
                        item.status == "choose" -> FilledTonalButton(onClick = onChoose) {
                            Text(stringResource(R.string.status_choose))
                        }
                        item.active && !pending -> IconButton(onClick = onPause) {
                            Icon(painterResource(R.drawable.ic_pause), stringResource(R.string.pause))
                        }
                        (item.status == "paused" || item.status == "error") && !pending ->
                            IconButton(onClick = onResume) {
                                Icon(painterResource(R.drawable.ic_play), stringResource(R.string.resume))
                            }
                    }
                }
            }
            AnimatedVisibility(visible = expanded) {
                DetailsPanel(item, onRemove, onOpen, onShare, onError)
            }
        }
    }
}

@Composable
private fun DetailsPanel(
    item: Item,
    onRemove: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onError: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var details by remember(item.id) { mutableStateOf<Details?>(null) }
    var reload by remember(item.id) { mutableStateOf(0) }
    if (!item.id.startsWith("pend:")) {
        LaunchedEffect(item.id, reload) {
            while (true) {
                details = withContext(Dispatchers.IO) { Native.details(item.id) }
                delay(2000)
            }
        }
    }
    val d = details
    val scheme = MaterialTheme.colorScheme

    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
        HorizontalDivider(Modifier.padding(bottom = 12.dp))
        if (d != null) {
            val remaining = (item.total - item.done).coerceAtLeast(0)
            val eta = if (item.speed > 0 && item.total > 0 && item.status == "downloading") {
                formatEta(remaining / item.speed)
            } else {
                "—"
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (d.kind == "torrent") {
                    val ratio = if (item.done > 0) {
                        String.format(Locale.US, "%.2f", d.uploaded.toDouble() / item.done)
                    } else {
                        "0.00"
                    }
                    InfoRow(
                        stringResource(R.string.info_size) to formatSize(item.total),
                        stringResource(R.string.info_downloaded) to formatSize(item.done),
                    )
                    InfoRow(
                        stringResource(R.string.info_uploaded) to
                            "${formatSize(d.uploaded)}" + if (d.upSpeed > 0) " · ↑ ${formatSize(d.upSpeed)}/s" else "",
                        stringResource(R.string.info_ratio) to ratio,
                    )
                    InfoRow(
                        stringResource(R.string.info_peers) to "${d.peers} (${d.peersSeen})",
                        stringResource(R.string.info_eta) to eta,
                    )
                } else {
                    d.url?.let { InfoRow(stringResource(R.string.info_link) to it) }
                    d.path?.let { InfoRow(stringResource(R.string.info_saved) to it) }
                    InfoRow(
                        stringResource(R.string.info_size) to if (item.total > 0) formatSize(item.total) else "—",
                        stringResource(R.string.info_downloaded) to formatSize(item.done),
                    )
                    InfoRow(
                        stringResource(R.string.info_connections) to d.connections.toString(),
                        stringResource(R.string.info_eta) to eta,
                    )
                }
            }
            if (d.files.isNotEmpty()) {
                Text(
                    stringResource(R.string.files_title, d.files.size),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                )
                d.files.take(MAX_FILES).forEach { file ->
                    FileRow(file) { wanted ->
                        val chosen = d.files.filter { it.wanted }.map { it.index }.toMutableList()
                        if (wanted) chosen.add(file.index) else chosen.remove(file.index)
                        if (chosen.isEmpty()) return@FileRow
                        scope.launch {
                            val answer = withContext(Dispatchers.IO) { Native.torrentChoose(item.id, chosen) }
                            Native.errorOf(answer)?.let(onError)
                            reload++
                        }
                    }
                }
                if (d.files.size > MAX_FILES) {
                    Text(
                        stringResource(R.string.more_files, d.files.size - MAX_FILES),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            if (item.finished && !item.id.startsWith("pend:")) {
                TextButton(onClick = onOpen) { Text(stringResource(R.string.open)) }
                TextButton(onClick = onShare) { Text(stringResource(R.string.share)) }
            }
            TextButton(onClick = onRemove) {
                Icon(painterResource(R.drawable.ic_delete), contentDescription = null, Modifier.size(18.dp))
                Text(stringResource(R.string.remove), Modifier.padding(start = 6.dp))
            }
        }
    }
}

/** One or two label/value pairs side by side. */
@Composable
private fun InfoRow(vararg cells: Pair<String, String>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        cells.forEach { (label, value) ->
            Column(Modifier.weight(1f)) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    value,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FileRow(file: FileProgress, onWanted: (Boolean) -> Unit) {
    val fraction = if (file.size > 0) (file.done.toFloat() / file.size).coerceIn(0f, 1f) else 1f
    Row(
        Modifier.fillMaxWidth().alpha(if (file.wanted) 1f else 0.55f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = file.wanted, onCheckedChange = onWanted)
        Column(Modifier.weight(1f).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                file.path,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (file.wanted) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(3.dp)),
                )
            }
            Text(
                "${formatSize(file.done)} / ${formatSize(file.size)} · ${(fraction * 100).toInt()}%",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 45s, 12m 30s, 2h 05m: the same in every language. */
private fun formatEta(seconds: Long): String = when {
    seconds < 60 -> "${seconds}s"
    seconds < 3600 -> "${seconds / 60}m ${"%02d".format(seconds % 60)}s"
    seconds < 86_400 -> "${seconds / 3600}h ${"%02d".format(seconds % 3600 / 60)}m"
    else -> "${seconds / 86_400}d ${seconds % 86_400 / 3600}h"
}
