package app.rivo.vpn.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.rivo.vpn.R
import app.rivo.vpn.ui.components.RivoTopBar
import app.rivo.vpn.ui.theme.rememberRivoTap
import app.rivo.vpn.ui.theme.RivoColors

enum class PlusActionId {
    CUSTOM,
    IMPORT,
    SCAN_QR,
    EXPORT,
}

data class PlusMenuOption(
    val id: PlusActionId,
    val title: String,
    val description: String,
    val badge: String,
    val icon: ImageVector,
    val isPrimaryAccent: Boolean,
    val testTag: String,
)

@Composable
fun PlusMenuScreen(
    onBack: () -> Unit,
    onCustomClick: () -> Unit,
    onImportClick: () -> Unit,
    onExportClick: () -> Unit,
    modifier: Modifier = Modifier,
    onScanQrClick: () -> Unit = {},
) {
    BackHandler(onBack = onBack)

    val lifecycleOwner = LocalLifecycleOwner.current
    var selectedAction by remember { mutableStateOf<PlusActionId?>(null) }
    var lastActionTimestampMs by remember { mutableLongStateOf(-1_000L) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                selectedAction = null
                lastActionTimestampMs = -1_000L
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val options = listOf(
        PlusMenuOption(
            id = PlusActionId.CUSTOM,
            title = stringResource(R.string.plus_option_custom_title),
            description = stringResource(R.string.plus_option_custom_desc),
            badge = stringResource(R.string.plus_option_custom_badge),
            icon = Icons.Filled.Tune,
            isPrimaryAccent = true,
            testTag = "plus_option_custom",
        ),
        PlusMenuOption(
            id = PlusActionId.IMPORT,
            title = stringResource(R.string.plus_option_import_title),
            description = stringResource(R.string.plus_option_import_desc),
            badge = stringResource(R.string.plus_option_import_badge),
            icon = Icons.Filled.FileDownload,
            isPrimaryAccent = false,
            testTag = "plus_option_import",
        ),
        PlusMenuOption(
            id = PlusActionId.SCAN_QR,
            title = "Scan QR code",
            description = "Import a configuration from QR code.",
            badge = "Camera",
            icon = Icons.Filled.QrCodeScanner,
            isPrimaryAccent = false,
            testTag = "plus_option_scan_qr",
        ),
        PlusMenuOption(
            id = PlusActionId.EXPORT,
            title = stringResource(R.string.plus_option_export_title),
            description = stringResource(R.string.plus_option_export_desc),
            badge = stringResource(R.string.plus_option_export_badge),
            icon = Icons.Filled.Upload,
            isPrimaryAccent = false,
            testTag = "plus_option_export",
        ),
    )

    fun dispatchOption(action: PlusActionId) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastActionTimestampMs < 400L) return
        lastActionTimestampMs = now
        selectedAction = action
        when (action) {
            PlusActionId.CUSTOM -> onCustomClick()
            PlusActionId.IMPORT -> onImportClick()
            PlusActionId.SCAN_QR -> onScanQrClick()
            PlusActionId.EXPORT -> onExportClick()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Subtle White + Purple bottom wave consistent with AddVpnScreen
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
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                RivoTopBar(
                    title = stringResource(R.string.plus_menu_title),
                    subtitle = stringResource(R.string.plus_menu_subtitle),
                    onBack = onBack,
                )

                Spacer(modifier = Modifier.height(6.dp))

                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    options.forEach { option ->
                        PlusOptionCard(
                            option = option,
                            selected = selectedAction == option.id,
                            onClick = { dispatchOption(option.id) },
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun PlusOptionCard(
    option: PlusMenuOption,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val optionTap = rememberRivoTap()
    val isPressed by interactionSource.collectIsPressedAsState()
    val highlighted = selected || isPressed

    val containerColor by animateColorAsState(
        targetValue = if (highlighted) {
            RivoColors.SoftPurple.copy(alpha = 0.45f)
        } else {
            RivoColors.Card
        },
        label = "plusOptionContainer",
    )
    val borderColor by animateColorAsState(
        targetValue = if (highlighted) {
            RivoColors.PrimaryPurple
        } else {
            RivoColors.Border
        },
        label = "plusOptionBorder",
    )
    val borderWidth = if (highlighted) 1.5.dp else 1.dp

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(22.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = RivoColors.PrimaryPurple),
                onClick = {
                    optionTap()
                    onClick()
                },
            )
            .testTag(option.testTag),
        shape = RoundedCornerShape(22.dp),
        color = containerColor,
        border = BorderStroke(borderWidth, borderColor),
        shadowElevation = if (highlighted) 8.dp else 4.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (option.isPrimaryAccent) {
                            RivoColors.PrimaryGradient
                        } else {
                            Brush.linearGradient(
                                listOf(RivoColors.SoftPurple, RivoColors.SoftPurple)
                            )
                        }
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = option.icon,
                    contentDescription = null,
                    tint = if (option.isPrimaryAccent) Color.White else RivoColors.PrimaryPurpleDark,
                    modifier = Modifier.size(22.dp),
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = option.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp,
                        color = RivoColors.PrimaryText,
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(RivoColors.SoftPurple)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = option.badge,
                            color = RivoColors.PrimaryPurpleDark,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = option.description,
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = 12.sp,
                    color = RivoColors.SecondaryText,
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = if (highlighted) RivoColors.PrimaryPurple else RivoColors.SecondaryText,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}
