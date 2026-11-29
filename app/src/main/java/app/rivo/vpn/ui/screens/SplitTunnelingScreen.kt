package app.rivo.vpn.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.model.AppSettings
import app.rivo.vpn.ui.components.DetailRow
import app.rivo.vpn.ui.components.GlassCard
import app.rivo.vpn.ui.components.RivoTopBar
import app.rivo.vpn.ui.theme.RivoColors
import kotlinx.coroutines.launch

data class EffectiveRoutingSummary(
    val throughVpn: String,
    val directBypassing: String,
    val note: String,
)

object SplitTunnelingResolver {
    fun resolve(settings: AppSettings): EffectiveRoutingSummary {
        val count = settings.perAppPackages.size
        return when {
            !settings.perAppEnabled -> EffectiveRoutingSummary(
                throughVpn = "All apps (except Rivo VPN itself)",
                directBypassing = "Rivo VPN itself only",
                note = "Split tunneling is off — every installed app routes through the DNSTT + SSH tunnel.",
            )
            settings.isIncludeMode -> EffectiveRoutingSummary(
                throughVpn = "$count selected app(s)",
                directBypassing = "Every app not selected",
                note = if (count == 0) {
                    "Only-selected mode is active with 0 apps selected — nothing except explicitly added apps will tunnel."
                } else {
                    "$count selected app(s) use the VPN; all others connect directly."
                },
            )
            else -> EffectiveRoutingSummary(
                throughVpn = "All apps except $count bypassed",
                directBypassing = "$count selected app(s) + Rivo VPN itself",
                note = "$count selected app(s) bypass the VPN directly; all remaining apps are tunnelled.",
            )
        }
    }
}

@Composable
fun SplitTunnelingScreen(
    graph: AppGraph,
    onBack: () -> Unit,
    onOpenPerApp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val settings by graph.settingsDataStore.settingsFlow.collectAsStateWithLifecycle(initialValue = AppSettings())
    val summary = SplitTunnelingResolver.resolve(settings)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        RivoTopBar(title = "Smart Split Tunneling", onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Choose which apps travel through the VPN tunnel and which connect directly. This is the same routing the Per-App screen edits — one shared system, applied when the tunnel is (re)established.",
                style = MaterialTheme.typography.bodySmall,
                color = RivoColors.SecondaryText,
            )

            // Routing mode card
            GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Routing mode",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = RivoColors.PrimaryText,
                )
                Spacer(modifier = Modifier.height(6.dp))

                RoutingModeRadioRow(
                    title = "All apps use the VPN",
                    subtitle = "Split tunneling off — everything is tunnelled",
                    selected = !settings.perAppEnabled,
                    onClick = { scope.launch { graph.settingsDataStore.setPerAppEnabled(false) } },
                )
                HorizontalDivider(color = RivoColors.Hairline)
                RoutingModeRadioRow(
                    title = "Only selected apps use the VPN",
                    subtitle = "Everything else connects directly",
                    selected = settings.perAppEnabled && settings.isIncludeMode,
                    onClick = {
                        scope.launch {
                            graph.settingsDataStore.setPerAppMode(AppSettings.MODE_INCLUDE)
                            graph.settingsDataStore.setPerAppEnabled(true)
                        }
                    },
                )
                HorizontalDivider(color = RivoColors.Hairline)
                RoutingModeRadioRow(
                    title = "Selected apps bypass the VPN",
                    subtitle = "Selected apps connect directly; the rest are tunnelled",
                    selected = settings.perAppEnabled && !settings.isIncludeMode,
                    onClick = {
                        scope.launch {
                            graph.settingsDataStore.setPerAppMode(AppSettings.MODE_EXCLUDE)
                            graph.settingsDataStore.setPerAppEnabled(true)
                        }
                    },
                )
            }

            // Effective routing card
            GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Effective routing",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = RivoColors.PrimaryText,
                )
                Spacer(modifier = Modifier.height(6.dp))
                DetailRow("Through the VPN", summary.throughVpn)
                HorizontalDivider(color = RivoColors.Hairline)
                DetailRow("Direct / bypassing", summary.directBypassing)
                HorizontalDivider(color = RivoColors.Hairline)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = summary.note,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = RivoColors.PrimaryPurpleDark,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Changes apply the next time the tunnel is established — reconnect to apply them now.",
                    fontSize = 11.sp,
                    color = RivoColors.SecondaryText,
                )
            }

            // Choose apps card
            GlassCard(
                cornerRadius = 20.dp,
                onClick = onOpenPerApp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Apps,
                        contentDescription = null,
                        tint = RivoColors.PrimaryPurple,
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Choose apps",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = RivoColors.PrimaryText,
                        )
                        Text(
                            text = "${settings.perAppPackages.size} app(s) selected — search, tick, Select all / Clear",
                            fontSize = 12.sp,
                            color = RivoColors.SecondaryText,
                        )
                    }
                    Text(
                        text = "OPEN",
                        color = RivoColors.PrimaryPurple,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun RoutingModeRadioRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = RadioButtonDefaults.colors(selectedColor = RivoColors.PrimaryPurple),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = RivoColors.PrimaryText)
            Text(text = subtitle, fontSize = 12.sp, color = RivoColors.SecondaryText)
        }
    }
}
