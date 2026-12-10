package app.rivo.vpn.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import app.rivo.vpn.ui.components.RivoIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import app.rivo.vpn.ui.components.RivoTextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.HistoryResult
import app.rivo.vpn.ui.components.EmptyState
import app.rivo.vpn.ui.components.ProtocolBadge
import app.rivo.vpn.ui.components.RivoTopBar
import app.rivo.vpn.ui.theme.RivoColors
import kotlinx.coroutines.launch

@Composable
fun HistoryScreen(
    graph: AppGraph,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val history by graph.historyRepository.historyFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    var showClearDialog by remember { mutableStateOf(false) }

    val totalSeconds = remember(history) { history.sumOf { it.durationSeconds } }
    val totalBytes = remember(history) { history.sumOf { it.bytesDown + it.bytesUp } }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        RivoTopBar(
            title = "History",
            subtitle = "${history.size} sessions",
            onBack = onBack,
            actions = {
                RivoIconButton(onClick = { showClearDialog = true }) {
                    Icon(
                        imageVector = Icons.Filled.DeleteSweep,
                        contentDescription = "Clear history",
                        tint = RivoColors.Error,
                    )
                }
            },
        )

        if (history.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
            EmptyState(
                icon = Icons.Filled.History,
                title = "No sessions yet",
                subtitle = "Finished sessions appear here.",
            )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SummaryPill(
                    label = "Sessions",
                    value = history.size.toString(),
                    modifier = Modifier.weight(1f),
                )
                SummaryPill(
                    label = "Total time",
                    value = Formatters.formatDuration(totalSeconds),
                    modifier = Modifier.weight(1f),
                )
                SummaryPill(
                    label = "Data",
                    value = Formatters.formatBytes(totalBytes),
                    modifier = Modifier.weight(1f),
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
            ) {
                itemsIndexed(history, key = { _, item -> item.id }) { idx, item ->
                    val isSuccess = item.result == HistoryResult.SUCCESS
                    val total = item.bytesDown + item.bytesUp
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            // A cleared history used to empty the screen in one
                            // frame with nothing to say it had. Keyed above, so
                            // the rows can fade out and the survivors close up.
                            .animateItem()
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSuccess) RivoColors.SuccessTintBg else RivoColors.ErrorTintBg),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = if (isSuccess) RivoColors.Success else RivoColors.Error,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.configName,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = RivoColors.PrimaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${Formatters.formatDateTime(item.startedAt)}  ·  ${Formatters.formatDuration(item.durationSeconds)}",
                                fontSize = 11.sp,
                                color = RivoColors.SecondaryText,
                            )
                            Text(
                                text = "⇅ ${Formatters.formatBytes(total)}  ·  ↓${Formatters.formatBytes(item.bytesDown)} ↑${Formatters.formatBytes(item.bytesUp)}",
                                fontSize = 11.sp,
                                color = RivoColors.SecondaryText,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        // A session that used a locked file shows a padlock, not
                        // a protocol badge. The label is not even stored for such
                        // a row (HistoryRepository), so this cannot fall back to a
                        // protocol name by accident.
                        if (item.locked) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = "Locked",
                                tint = RivoColors.SecondaryText,
                                modifier = Modifier
                                    .size(15.dp)
                                    .testTag("history_locked_row"),
                            )
                        } else {
                            ProtocolBadge(item.protocolLabel)
                        }
                    }
                    if (idx < history.lastIndex) {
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
            title = { Text("Clear connection history?", fontWeight = FontWeight.Bold) },
            text = { Text("All recorded sessions will be deleted from this device.") },
            confirmButton = {
                RivoTextButton(
                    onClick = {
                        scope.launch { graph.historyRepository.clearAll() }
                        showClearDialog = false
                    },
                ) {
                    Text("Clear", color = RivoColors.Error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                RivoTextButton(onClick = { showClearDialog = false }) {
                    Text("Cancel", color = RivoColors.SecondaryText)
                }
            },
        )
    }
}

@Composable
private fun SummaryPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = RivoColors.SoftPurple,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = value,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 14.sp,
                color = RivoColors.PrimaryPurpleDark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = label,
                fontSize = 11.sp,
                color = RivoColors.PrimaryPurpleDark.copy(alpha = 0.75f),
            )
        }
    }
}
