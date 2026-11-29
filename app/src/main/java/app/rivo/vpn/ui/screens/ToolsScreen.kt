package app.rivo.vpn.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Https
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rivo.vpn.ui.components.GlassCard
import app.rivo.vpn.ui.theme.RivoColors

data class ToolDescriptor(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
)

val RIVO_TOOLS = listOf(
    ToolDescriptor("ip", "IP Lookup", "Your public IP & geo", Icons.Filled.Public),
    ToolDescriptor("ping", "Ping Test", "TCP latency, loss, jitter", Icons.Filled.Timer),
    ToolDescriptor("speed", "Speed Test", "Download & upload Mbps", Icons.Filled.Speed),
    ToolDescriptor("host", "Host Checker", "Resolve & reverse DNS", Icons.Filled.Dns),
    ToolDescriptor("dns", "DNS Lookup", "A, AAAA, MX, NS, TXT", Icons.Filled.Language),
    ToolDescriptor("port", "Port Checker", "Is a port reachable?", Icons.Filled.Lan),
    ToolDescriptor("tls", "TLS Checker", "Cert chain & expiry", Icons.Filled.Https),
    ToolDescriptor("traceroute", "Traceroute", "Hop-by-hop route", Icons.AutoMirrored.Filled.CallSplit),
    ToolDescriptor("netinfo", "Network Information", "Transport, link, addresses", Icons.Filled.Wifi),
    ToolDescriptor("diagnostics", "Connection Diagnostics", "End-to-end health checks", Icons.Filled.Build),
    ToolDescriptor("tester", "Config Tester", "11-stage diagnostic of a saved config", Icons.Filled.Build),
    ToolDescriptor("json", "JSON Validator", "Syntax & error position report", Icons.Filled.Code),
)

@Composable
fun ToolsScreen(
    onOpenTool: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp),
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Tools",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.ExtraBold,
            color = RivoColors.PrimaryText,
        )
        Text(
            text = "Real network operations — nothing here is simulated",
            style = MaterialTheme.typography.bodySmall,
            color = RivoColors.SecondaryText,
        )
        Spacer(modifier = Modifier.height(14.dp))

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(RIVO_TOOLS, key = { it.id }) { tool ->
                GlassCard(
                    cornerRadius = 20.dp,
                    contentPadding = PaddingValues(14.dp),
                    onClick = { onOpenTool(tool.id) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tool_card_${tool.id}"),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(RivoColors.SoftPurple),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = tool.icon,
                            contentDescription = tool.title,
                            tint = RivoColors.PrimaryPurple,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = tool.title,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = RivoColors.PrimaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = tool.subtitle,
                        fontSize = 11.sp,
                        color = RivoColors.SecondaryText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 15.sp,
                    )
                }
            }
        }
    }
}
