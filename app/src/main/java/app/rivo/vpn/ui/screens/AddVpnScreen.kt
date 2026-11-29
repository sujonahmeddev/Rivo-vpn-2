package app.rivo.vpn.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.QuestionMark
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rivo.vpn.ui.components.DnsHelpDialog
import app.rivo.vpn.ui.components.RivoGradientPillButton
import app.rivo.vpn.ui.theme.RivoColors

@Composable
fun AddVpnScreen(
    onBack: () -> Unit,
    onNextDnsttSsh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showHelpDialog by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Bottom light purple wave decoration
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp)
                .align(Alignment.BottomCenter),
        ) {
            val w = size.width
            val h = size.height
            val wave = Path().apply {
                moveTo(0f, h * 0.45f)
                cubicTo(w * 0.3f, 0f, w * 0.65f, h * 0.85f, w, h * 0.25f)
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
            drawPath(
                path = wave,
                brush = Brush.verticalGradient(
                    listOf(
                        RivoColors.SoftPurple.copy(alpha = 0.75f),
                        RivoColors.PrimaryPurpleLight.copy(alpha = 0.25f),
                    )
                ),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // Top row: back arrow, centred title "Add VPN", purple circular "?" button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("add_vpn_back"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = RivoColors.PrimaryText,
                    )
                }
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Add VPN",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = RivoColors.PrimaryText,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(RivoColors.PrimaryPurple)
                        .clickable { showHelpDialog = true }
                        .testTag("add_vpn_help"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.QuestionMark,
                        contentDescription = "DNS Address help",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Decorative header: light world-map illustration with purple gradient shield containing white "+", orbit rings and dots
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f

                    // Subtle world-map landmass silhouettes in SoftPurple
                    val mapColor = RivoColors.PrimaryPurpleLight.copy(alpha = 0.22f)
                    drawOval(mapColor, Offset(cx - 140.dp.toPx(), cy - 42.dp.toPx()), androidx.compose.ui.geometry.Size(72.dp.toPx(), 42.dp.toPx()))
                    drawOval(mapColor, Offset(cx - 105.dp.toPx(), cy + 6.dp.toPx()), androidx.compose.ui.geometry.Size(44.dp.toPx(), 54.dp.toPx()))
                    drawOval(mapColor, Offset(cx - 20.dp.toPx(), cy - 54.dp.toPx()), androidx.compose.ui.geometry.Size(80.dp.toPx(), 48.dp.toPx()))
                    drawOval(mapColor, Offset(cx + 42.dp.toPx(), cy - 30.dp.toPx()), androidx.compose.ui.geometry.Size(96.dp.toPx(), 58.dp.toPx()))
                    drawOval(mapColor, Offset(cx + 88.dp.toPx(), cy + 22.dp.toPx()), androidx.compose.ui.geometry.Size(48.dp.toPx(), 32.dp.toPx()))

                    // Orbit rings
                    drawCircle(
                        color = RivoColors.SecondaryPurple.copy(alpha = 0.35f),
                        radius = 60.dp.toPx(),
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                    drawCircle(
                        color = RivoColors.PrimaryPurpleLight.copy(alpha = 0.28f),
                        radius = 78.dp.toPx(),
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.2.dp.toPx()),
                    )

                    // Orbit dots
                    drawCircle(RivoColors.PrimaryPurple, 4.dp.toPx(), Offset(cx - 56.dp.toPx(), cy - 22.dp.toPx()))
                    drawCircle(RivoColors.SecondaryPurple, 3.5.dp.toPx(), Offset(cx + 68.dp.toPx(), cy - 36.dp.toPx()))
                    drawCircle(RivoColors.PrimaryPurple, 5.dp.toPx(), Offset(cx + 52.dp.toPx(), cy + 32.dp.toPx()))
                    drawCircle(RivoColors.SecondaryPurple, 3.dp.toPx(), Offset(cx - 72.dp.toPx(), cy + 28.dp.toPx()))

                    // Purple gradient shield
                    val sw = 68.dp.toPx()
                    val sh = 80.dp.toPx()
                    val shield = Path().apply {
                        moveTo(cx, cy - sh * 0.5f)
                        lineTo(cx + sw * 0.5f, cy - sh * 0.32f)
                        lineTo(cx + sw * 0.44f, cy + sh * 0.14f)
                        quadraticTo(cx + sw * 0.3f, cy + sh * 0.4f, cx, cy + sh * 0.52f)
                        quadraticTo(cx - sw * 0.3f, cy + sh * 0.4f, cx - sw * 0.44f, cy + sh * 0.14f)
                        lineTo(cx - sw * 0.5f, cy - sh * 0.32f)
                        close()
                    }
                    drawPath(
                        path = shield,
                        brush = Brush.linearGradient(
                            colors = listOf(RivoColors.PrimaryPurple, RivoColors.SecondaryPurple),
                            start = Offset(cx - sw / 2f, cy - sh / 2f),
                            end = Offset(cx + sw / 2f, cy + sh / 2f),
                        ),
                    )
                }
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(34.dp),
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Select Protocol",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                color = RivoColors.PrimaryText,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Choose a protocol to add a new VPN configuration",
                style = MaterialTheme.typography.bodyMedium,
                color = RivoColors.SecondaryText,
            )

            Spacer(modifier = Modifier.height(18.dp))

            // ONE protocol card: DNSTT + SSH
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = Color.White,
                border = BorderStroke(1.5.dp, RivoColors.PrimaryPurple),
                shadowElevation = 6.dp,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(RivoColors.SoftPurple)
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = "Available",
                            color = RivoColors.PrimaryPurpleDark,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(15.dp))
                                .background(RivoColors.PrimaryGradient),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Terminal,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "DNSTT + SSH",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 17.sp,
                                color = RivoColors.PrimaryText,
                            )
                            Text(
                                text = "Fast & Secure Connection",
                                fontSize = 13.sp,
                                color = RivoColors.SecondaryText,
                            )
                        }
                        RadioButton(
                            selected = true,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(selectedColor = RivoColors.PrimaryPurple),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // SoftPurple note box with lightbulb icon
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = RivoColors.SoftPurple,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lightbulb,
                        contentDescription = null,
                        tint = RivoColors.PrimaryPurple,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "More protocols will be available in future updates.",
                        color = RivoColors.PrimaryPurpleDark,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            RivoGradientPillButton(
                text = "Next",
                trailingIcon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                onClick = onNextDnsttSsh,
                testTag = "add_vpn_next_button",
            )

            Spacer(modifier = Modifier.height(28.dp))
        }
    }

    if (showHelpDialog) {
        DnsHelpDialog(onDismiss = { showHelpDialog = false })
    }
}
