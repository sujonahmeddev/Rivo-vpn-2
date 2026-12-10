package app.rivo.vpn.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Icon
import app.rivo.vpn.ui.components.RivoIconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.rivo.vpn.AppGraph
import app.rivo.vpn.ui.components.EmptyState
import app.rivo.vpn.ui.components.GlassCard
import app.rivo.vpn.ui.components.ProtocolBadge
import app.rivo.vpn.ui.components.RivoTopBar
import app.rivo.vpn.ui.theme.RivoColors
import kotlinx.coroutines.launch

@Composable
fun CollectionDetailScreen(
    collectionId: String,
    graph: AppGraph,
    onBack: () -> Unit,
    onOpenExport: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val collections by graph.configRepository.collectionsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val configs by graph.configRepository.configsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    val collection = remember(collections, collectionId) {
        collections.firstOrNull { it.id == collectionId }
    }
    val members = remember(configs, collectionId) {
        configs.filter { it.collectionId == collectionId }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        RivoTopBar(
            title = collection?.name ?: "Collection",
            subtitle = "${members.size} configuration(s)",
            onBack = onBack,
            actions = {
                RivoIconButton(onClick = { onOpenExport("collection:$collectionId") }) {
                    Icon(
                        imageVector = Icons.Filled.Upload,
                        contentDescription = "Export collection",
                        tint = RivoColors.PrimaryPurple,
                    )
                }
            },
        )

        if (members.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
            EmptyState(
                icon = Icons.Filled.FolderSpecial,
                title = "Empty collection",
                subtitle = "Move configs here from the Configs tab.",
            )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(members, key = { it.id }) { cfg ->
                    GlassCard(
                        cornerRadius = 18.dp,
                        contentPadding = PaddingValues(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(RivoColors.SoftPurple),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    // `safeShortCode` is empty for a locked file,
                                    // so this tile shows a padlock instead of the
                                    // two letters that name its protocol.
                                    text = if (cfg.locked) "🔒" else cfg.safeShortCode,
                                    fontWeight = FontWeight.Black,
                                    color = RivoColors.PrimaryPurpleDark,
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = cfg.name,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = RivoColors.PrimaryText,
                                    )
                                    if (cfg.locked) {
                                        Icon(
                                            imageVector = Icons.Filled.Lock,
                                            contentDescription = "Locked",
                                            tint = RivoColors.SecondaryText,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                                if (cfg.safeSummary.isNotBlank()) {
                                    Text(
                                        text = cfg.safeSummary,
                                        fontSize = 12.sp,
                                        color = RivoColors.SecondaryText,
                                    )
                                }
                                ProtocolBadge(
                                    text = cfg.badgeLabel,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                            RivoIconButton(
                                onClick = {
                                    scope.launch {
                                        graph.configRepository.moveToCollection(listOf(cfg.id), null)
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Remove from collection",
                                    tint = RivoColors.SecondaryText,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
