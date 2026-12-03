package app.rivo.vpn.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Minimize
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.LogLevel
import app.rivo.vpn.core.security.Redactor
import app.rivo.vpn.ui.components.EmptyState
import app.rivo.vpn.ui.components.RivoTopBar
import app.rivo.vpn.ui.components.rememberSayer
import app.rivo.vpn.ui.theme.RivoColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

private enum class LogLevelFilter(val label: String) {
    ALL("ALL"),
    DEBUG("DEBUG"),
    INFO("INFO"),
    WARN("WARN"),
    ERROR("ERROR"),
}

@Composable
fun LogsScreen(
    graph: AppGraph,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // Confirmations go through the shell's snackbar, not a system Toast.
    // rememberSayer() keeps that surface when one exists and only falls back
    // to a Toast when this screen is composed outside the app shell.
    val say = rememberSayer()
    val scope = rememberCoroutineScope()
    val logs by graph.logRepository.logsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    var levelFilter by remember { mutableStateOf(LogLevelFilter.ALL) }
    var search by remember { mutableStateOf("") }
    var showClearDialog by remember { mutableStateOf(false) }

    val filteredLogs = remember(logs, levelFilter, search) {
        val q = search.trim().lowercase()
        logs.filter { entry ->
            val levelMatches = when (levelFilter) {
                LogLevelFilter.ALL -> true
                LogLevelFilter.DEBUG -> entry.level == LogLevel.DEBUG
                LogLevelFilter.INFO -> entry.level == LogLevel.INFO
                LogLevelFilter.WARN -> entry.level == LogLevel.WARN
                LogLevelFilter.ERROR -> entry.level == LogLevel.ERROR
            }
            if (!levelMatches) return@filter false
            if (q.isEmpty()) return@filter true
            entry.message.lowercase().contains(q) || entry.tag.lowercase().contains(q)
        }
    }

    val countLabel = if (filteredLogs.size == 1) "1 entry" else "${filteredLogs.size} entries"
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        RivoTopBar(
            title = "Logs",
            subtitle = countLabel,
            onBack = onBack,
            actions = {
                IconButton(
                    onClick = {
                        val payload = filteredLogs.joinToString("\n") { entry ->
                            val dt = Formatters.formatDateTime(entry.timestamp)
                            val redacted = Redactor.redact(entry.message)
                            "$dt [${entry.level.name}] ${entry.tag}: $redacted"
                        }
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("RIVO logs", payload))
                        say("Logs copied")
                    },
                ) {
                    Icon(
                        imageVector = Icons.Filled.ContentCopy,
                        contentDescription = "Copy logs",
                        tint = RivoColors.PrimaryPurple,
                    )
                }
                IconButton(onClick = { showClearDialog = true }) {
                    Icon(
                        imageVector = Icons.Filled.DeleteSweep,
                        contentDescription = "Clear logs",
                        tint = RivoColors.Error,
                    )
                }
            },
        )

        LazyRow(
            contentPadding = PaddingValues(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(LogLevelFilter.entries) { filter ->
                val selected = levelFilter == filter
                FilterChip(
                    selected = selected,
                    onClick = { levelFilter = filter },
                    label = { Text(filter.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = RivoColors.PrimaryPurple,
                        selectedLabelColor = Color.White,
                    ),
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            placeholder = { Text("Filter logs…") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = RivoColors.SecondaryText) },
            trailingIcon = if (search.isNotEmpty()) {
                {
                    IconButton(onClick = { search = "" }) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear filter")
                    }
                }
            } else null,
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = RivoColors.PrimaryPurple,
                unfocusedBorderColor = RivoColors.Border,
                focusedContainerColor = Color.White,
                unfocusedContainerColor = Color.White,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
        )

        Spacer(modifier = Modifier.height(8.dp))

        if (logs.isEmpty()) {
            EmptyState(
                icon = Icons.Filled.Minimize,
                title = "No logs yet",
                subtitle = "Tunnel activity appears here.",
            )
        } else if (filteredLogs.isEmpty()) {
            EmptyState(
                icon = Icons.Filled.Search,
                title = "Nothing matches",
                subtitle = "Adjust the level filter or search text.",
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
            ) {
                itemsIndexed(filteredLogs) { idx, entry ->
                    val levelColor = when (entry.level) {
                        LogLevel.ERROR -> RivoColors.Error
                        LogLevel.WARN -> RivoColors.Warning
                        else -> RivoColors.SecondaryText
                    }
                    val safeMsg = Redactor.redact(entry.message)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = timeFmt.format(Date(entry.timestamp)),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = RivoColors.SecondaryText,
                            modifier = Modifier.width(64.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "[${entry.level.name}] ${entry.tag}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = levelColor,
                            )
                            Text(
                                text = safeMsg,
                                fontSize = 12.sp,
                                color = RivoColors.PrimaryText,
                            )
                        }
                    }
                    if (idx < filteredLogs.lastIndex) {
                        HorizontalDivider(color = RivoColors.Hairline)
                    }
                }
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            containerColor = RivoColors.Card,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Clear all logs?", fontWeight = FontWeight.Bold) },
            text = {
                Text("Delete stored logs from this device?")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch { graph.logRepository.clearAll() }
                        showClearDialog = false
                    },
                ) {
                    Text("Clear", color = RivoColors.Error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text("Cancel", color = RivoColors.SecondaryText)
                }
            },
        )
    }
}
