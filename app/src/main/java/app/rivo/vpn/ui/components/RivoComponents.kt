package app.rivo.vpn.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.ui.sound.rememberTapFeedback
import app.rivo.vpn.ui.theme.LocalMotion
import app.rivo.vpn.ui.theme.RivoColors
import app.rivo.vpn.ui.theme.rivoTappable
import app.rivo.vpn.ui.theme.rememberRivoTap
import app.rivo.vpn.ui.theme.pressFeedback

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    containerColor: Color = RivoColors.GlassWhite,
    borderColor: Color = RivoColors.GlassBorder,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val tapFeedback = rememberTapFeedback()
    val clickModifier = if (onClick != null) {
        val interactionSource = remember { MutableInteractionSource() }
        Modifier
            // Still NO ripple (design spec), but a card that neither rippled
            // nor moved looked dead: on a glass surface you could not tell a
            // tap from a scroll. It now dips 2.5% while pressed. Scale is not a
            // ripple - nothing is painted - and it is driven only by the press
            // gesture, so it cannot imply data that is not there.
            .pressFeedback(interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
            ) {
                // The card has no ripple and no colour change on press, so the
                // tick and haptic are the only confirmation the tap landed.
                // The user asked for sound on cards too: silence here read as
                // "nothing happened" on the surfaces with no ripple.
                tapFeedback()
                onClick()
            }
    } else {
        Modifier
    }

    Surface(
        modifier = modifier
            .shadow(
                elevation = 8.dp,
                shape = shape,
                ambientColor = RivoColors.PrimaryPurple.copy(alpha = 0.09f),
                spotColor = RivoColors.PrimaryPurple.copy(alpha = 0.12f),
            )
            .clip(shape)
            .then(clickModifier),
        shape = shape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content,
        )
    }
}

@Composable
fun RivoSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text.uppercase(),
        modifier = modifier,
        color = RivoColors.SecondaryText,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.1.sp,
    )
}

@Composable
fun DetailRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = RivoColors.PrimaryText,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = RivoColors.SecondaryText,
            fontSize = 13.sp,
            modifier = Modifier.weight(0.42f),
        )
        Row(
            modifier = Modifier.weight(0.58f),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = value,
                color = valueColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (trailingContent != null) {
                Spacer(modifier = Modifier.width(6.dp))
                trailingContent()
            }
        }
    }
}

/**
 * The one switch style used everywhere.
 *
 * Every screen used to set only `checkedThumbColor`/`checkedTrackColor`, so the
 * OFF state fell back to Material3 defaults, which are barely visible on the
 * app's #F8F7FC background — an OFF switch looked blank or disabled. The track,
 * thumb and border are now set for all four combinations, and a checkable-but-
 * locked switch (a forced lock, for example) stays readable while showing that
 * it cannot be changed.
 */
@Composable
fun RivoSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    // A switch is the one control whose entire purpose is its state, and it had
    // no sound and no tick: flipping it made a colour change and nothing else.
    val tapFeedback = rememberTapFeedback()
    Switch(
        checked = checked,
        onCheckedChange = {
            tapFeedback()
            onCheckedChange(it)
        },
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = RivoColors.SwitchOffThumb,
            checkedTrackColor = RivoColors.PrimaryPurple,
            checkedBorderColor = RivoColors.PrimaryPurple,
            uncheckedThumbColor = RivoColors.SwitchOffThumb,
            uncheckedTrackColor = RivoColors.SwitchOffTrack,
            uncheckedBorderColor = RivoColors.SwitchOffBorder,
            // Read-only ON (a lock forced by the selection) keeps the purple
            // so "it is on" is still obvious, only slightly softened.
            disabledCheckedThumbColor = RivoColors.SwitchLockedThumb,
            disabledCheckedTrackColor = RivoColors.SwitchLockedTrack,
            disabledCheckedBorderColor = RivoColors.SwitchLockedTrack,
            disabledUncheckedThumbColor = RivoColors.SwitchOffThumb,
            disabledUncheckedTrackColor = RivoColors.SwitchOffTrack,
            disabledUncheckedBorderColor = RivoColors.SwitchOffBorder,
        ),
        modifier = modifier,
    )
}

@Composable
fun ProtocolBadge(
    // No default on purpose. This used to default to "DNSTT + SSH", so any call
    // site that forgot the argument printed a protocol name - and it would have
    // printed that one even for a locked file of a different protocol. Making it
    // required turns that mistake into a compile error.
    text: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(RivoColors.ProtocolBadgeBg)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            color = RivoColors.ProtocolBadgeText,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * Shared "paste a share link" dialog used by the editors and the Import flow.
 *
 * The parser runs in [ShareLinkCodec]; this dialog only collects text and shows
 * the parser's message, so invalid links always produce a clear error.
 */
@Composable
fun PasteShareLinkDialog(
    title: String,
    hint: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    confirmLabel: String = "Import",
) {
    var link by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        shape = RoundedCornerShape(22.dp),
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                OutlinedTextField(
                    value = link,
                    onValueChange = { link = it; error = null },
                    placeholder = { Text(hint, fontSize = 12.sp) },
                    minLines = 3,
                    singleLine = false,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RivoColors.PrimaryPurple,
                        unfocusedBorderColor = RivoColors.Border,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("share_link_input"),
                )
                if (error != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(error.orEmpty(), color = RivoColors.Error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmed = link.trim()
                    if (trimmed.isEmpty()) {
                        error = "Paste a link first"
                    } else {
                        onConfirm(trimmed)
                    }
                },
                modifier = Modifier.testTag("share_link_confirm"),
            ) {
                Text(confirmLabel, color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = RivoColors.SecondaryText) }
        },
    )
}

@Composable
fun StatusDot(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(color),
    )
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryLinkLabel: String? = null,
    onSecondaryLink: (() -> Unit)? = null,
    tertiaryLinkLabel: String? = null,
    onTertiaryLink: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(88.dp)
                .clip(CircleShape)
                .background(RivoColors.SoftPurple),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = RivoColors.PrimaryPurple,
                modifier = Modifier.size(38.dp),
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = RivoColors.PrimaryText,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = RivoColors.SecondaryText,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(modifier = Modifier.height(18.dp))
            Button(
                onClick = onAction,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = RivoColors.PrimaryPurple),
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 11.dp),
                modifier = Modifier.testTag("empty_state_action"),
            ) {
                Text(
                    text = actionLabel,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }
        }
        if (secondaryLinkLabel != null && onSecondaryLink != null) {
            Spacer(modifier = Modifier.height(10.dp))
            TextButton(onClick = onSecondaryLink) {
                Text(
                    text = secondaryLinkLabel,
                    color = RivoColors.PrimaryPurple,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        if (tertiaryLinkLabel != null && onTertiaryLink != null) {
            TextButton(onClick = onTertiaryLink) {
                Text(
                    text = tertiaryLinkLabel,
                    color = RivoColors.PrimaryPurple,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
fun RivoTopBar(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    actions: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.testTag("top_bar_back"),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                tint = RivoColors.PrimaryText,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                color = RivoColors.PrimaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = RivoColors.SecondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions()
    }
}

@Composable
fun RivoGradientPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    testTag: String? = null,
) {
    val brush = if (enabled) {
        RivoColors.PrimaryGradient
    } else {
        Brush.linearGradient(listOf(RivoColors.MutedSecondary, RivoColors.MutedSecondary))
    }
    val pillInteraction = remember { MutableInteractionSource() }
    val pillTap = rememberRivoTap()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clip(RoundedCornerShape(16.dp))
            .background(brush)
            // The app's own CTA: a press dip and a tick, because the gradient
            // surface swallowed the ripple and the button felt dead.
            .rivoTappable(pillInteraction)
            .clickable(
                interactionSource = pillInteraction,
                indication = LocalIndication.current,
                enabled = enabled,
                onClickLabel = null,
                role = Role.Button,
                onClick = {
                    pillTap()
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(19.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = text,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
            )
            if (trailingIcon != null) {
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}

@Composable
fun RivoBottomBar(
    currentTabRoute: String,
    onSelectTab: (String) -> Unit,
    onAddClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .height(84.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(66.dp),
            color = RivoColors.Card,
            shadowElevation = 12.dp,
        ) {
            Column {
                HorizontalDivider(color = RivoColors.Hairline, thickness = 1.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(65.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BottomBarItem(
                        label = "Home",
                        icon = Icons.Filled.Home,
                        selected = currentTabRoute == "home",
                        onClick = { onSelectTab("home") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tab_home"),
                    )
                    BottomBarItem(
                        label = "Configs",
                        icon = Icons.Filled.VpnLock,
                        selected = currentTabRoute == "configs",
                        onClick = { onSelectTab("configs") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tab_configs"),
                    )
                    Spacer(modifier = Modifier.width(76.dp))
                    BottomBarItem(
                        label = "Tools",
                        icon = Icons.Filled.Build,
                        selected = currentTabRoute == "tools",
                        onClick = { onSelectTab("tools") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tab_tools"),
                    )
                    BottomBarItem(
                        label = "Settings",
                        icon = Icons.Filled.Settings,
                        selected = currentTabRoute == "settings",
                        onClick = { onSelectTab("settings") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tab_settings"),
                    )
                }
            }
        }

        // The "+" is the app's biggest tap target and, until now, the quietest:
        // it opened the plus menu with no acknowledgement beyond a ripple that
        // the flood of white icon hides. It now sinks while pressed and the
        // icon turns a little as the sheet comes up, so the gesture and the
        // result are visibly one action.
        val addInteraction = remember { MutableInteractionSource() }
        val addTapFeedback = rememberTapFeedback()
        val addPressed by addInteraction.collectIsPressedAsState()
        val addRotation by animateFloatAsState(
            targetValue = if (addPressed) 45f else 0f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
            label = "addRotation",
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = 2.dp)
                .size(64.dp)
                .shadow(
                    elevation = 12.dp,
                    shape = CircleShape,
                    ambientColor = RivoColors.PrimaryPurple,
                    spotColor = RivoColors.PrimaryPurple,
                )
                .clip(CircleShape)
                .background(RivoColors.PrimaryGradient)
                .border(2.dp, Color.White, CircleShape)
                .pressFeedback(addInteraction, pressedScale = 0.92f)
                .clickable(
                    interactionSource = addInteraction,
                    // The "+" keeps its ripple (unlike glass cards): it is a
                    // raised, unmistakable button, and the ripple reading on the
                    // purple fill is the clearest cue it has.
                    indication = LocalIndication.current,
                ) {
                    addTapFeedback()
                    onAddClick()
                }
                .testTag("bottom_bar_add_button"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Add,
                contentDescription = "Add VPN",
                tint = Color.White,
                modifier = Modifier
                    .size(34.dp)
                    .graphicsLayer { rotationZ = addRotation },
            )
        }
    }
}

@Composable
private fun BottomBarItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings = LocalMotion.current

    // The bar deliberately has no ripple (a ripple across a 56dp target painted
    // a grey square over the icon). Without one, a tap gave no feedback at all
    // until the next screen finished composing. Three cheap signals fix that
    // without adding a ripple back:
    //   * the icon springs up a little while the finger is down (pressFeedback),
    //   * the colour travels to purple instead of snapping,
    //   * the selected tab's icon sits slightly proud of the others.
    val interactionSource = remember { MutableInteractionSource() }
    val tapFeedback = rememberTapFeedback()
    val color by animateColorAsState(
        targetValue = if (selected) RivoColors.PrimaryPurple else RivoColors.SecondaryText,
        animationSpec = tween(if (settings.enabled) 200 else 0),
        label = "bottomBarColor",
    )
    val iconLift by animateDpAsState(
        targetValue = if (selected) 1.dp else 0.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "bottomBarLift",
    )
    val iconScale by animateFloatAsState(
        targetValue = if (selected) 1.06f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy),
        label = "bottomBarScale",
    )

    Column(
        modifier = modifier
            .height(56.dp)
            .pressFeedback(interactionSource, pressedScale = 0.94f)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
            ) {
                tapFeedback()
                onClick()
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = color,
            modifier = Modifier
                .size(23.dp)
                .offset(y = -iconLift)
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                },
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            color = color,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
fun NewCollectionDialog(
    title: String = "New collection",
    onDismiss: () -> Unit,
    onCreate: (name: String, colorHex: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var selectedColor by remember { mutableStateOf(RivoColors.CollectionColors.first()) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RivoColors.Card,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                text = title,
                fontWeight = FontWeight.Bold,
                color = RivoColors.PrimaryText,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        error = null
                    },
                    label = { Text("Collection name") },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { { Text(it, color = RivoColors.Error) } },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RivoColors.PrimaryPurple,
                        unfocusedBorderColor = RivoColors.Border,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "Color",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = RivoColors.PrimaryText,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    RivoColors.CollectionColors.forEach { hex ->
                        val color = parseHexColor(hex)
                        val isSelected = selectedColor == hex
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(color)
                                .then(
                                    if (isSelected) {
                                        Modifier.border(2.5.dp, RivoColors.PrimaryText, CircleShape)
                                    } else {
                                        Modifier
                                    }
                                )
                                .clickable { selectedColor = hex },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmed = name.trim()
                    if (trimmed.isEmpty()) {
                        error = "Name must not be empty"
                    } else {
                        onCreate(trimmed, selectedColor)
                    }
                },
            ) {
                Text("Create", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = RivoColors.SecondaryText)
            }
        },
    )
}

@Composable
fun DnsHelpDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RivoColors.Card,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                text = "DNS Address",
                fontWeight = FontWeight.Bold,
                color = RivoColors.PrimaryText,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "The recursive DNS resolver the tunnel talks to, for example 8.8.8.8 " +
                        "or 1.1.1.1. Your server's nameserver does NOT go here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = RivoColors.PrimaryText,
                )
                Text(
                    text = "Some carriers block UDP port 53. If connecting fails, switch the " +
                        "DNS transport to DoH in this editor and try 1.1.1.1:53 again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = RivoColors.SecondaryText,
                )
                Text(
                    text = "Nameserver is your dnstt domain (like ns.yourserver.com) and the " +
                        "public key is the 64 hex characters printed by 'dnstt-server -gen-key'.",
                    style = MaterialTheme.typography.bodySmall,
                    color = RivoColors.SecondaryText,
                )
                // This editor is DNSTT only, so a Paste-link button would have nothing to
                // paste: DNSTT has no share-link format. Saying so is better than leaving
                // people wondering why the other protocols have one and this screen does not.
                Text(
                    text = "There is no paste-link option here because dnstt has no share-link " +
                        "format. Fill the fields manually, or import a .rivo file.",
                    style = MaterialTheme.typography.bodySmall,
                    color = RivoColors.SecondaryText,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Got it", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
            }
        },
    )
}

fun parseHexColor(hex: String, fallback: Color = RivoColors.PrimaryPurple): Color {
    return runCatching {
        val clean = hex.trim().removePrefix("#")
        val value = clean.toLong(16)
        when (clean.length) {
            6 -> Color((0xFF000000L or value).toInt())
            8 -> Color(value.toInt())
            else -> fallback
        }
    }.getOrDefault(fallback)
}

/**
 * Per-protocol help behind the editor's "?" button.
 *
 * The DNSTT editor always had one; the other editors had the button missing, so
 * the shared header looked unfinished. Each protocol explains its own fields
 * rather than showing DNS instructions that do not apply to it.
 */
@Composable
fun ProtocolHelpDialog(
    protocol: VpnProtocol,
    onDismiss: () -> Unit,
    onPasteLink: (() -> Unit)? = null,
) {
    val (title, lines) = remember(protocol) { protocolHelp(protocol) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RivoColors.Card,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                text = title,
                fontWeight = FontWeight.Bold,
                color = RivoColors.PrimaryText,
            )
        },
        text = {
            Column(
                modifier = Modifier.testTag("protocol_help_dialog"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                lines.forEachIndexed { index, line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (index == 0) RivoColors.PrimaryText else RivoColors.SecondaryText,
                    )
                }
            }
        },
        dismissButton = if (onPasteLink != null) {
            {
                // The header now carries one button, so pasting a share link lives
                // here instead of competing for space beside the "?".
                TextButton(
                    onClick = {
                        onDismiss()
                        onPasteLink()
                    },
                ) {
                    Text("Paste link", color = RivoColors.PrimaryPurple)
                }
            }
        } else {
            null
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Got it", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
            }
        },
    )
}

private fun protocolHelp(protocol: VpnProtocol): Pair<String, List<String>> = when (protocol) {
    VpnProtocol.SSH -> "SSH" to listOf(
        "Address and Port are your SSH server, for example server.example.com:22.",
        "Username and Password are the SSH account. A private key can be used instead of a password.",
        "The server must allow TCP forwarding (some hosts disable it).",
        "SSH carries TCP only: UDP apps such as voice calls and games cannot pass through it.",
    )
    VpnProtocol.VLESS -> "VLESS" to listOf(
        "UUID is the user id from your server (8-4-4-4-12).",
        "Security: none, TLS or Reality. Reality needs a server name, the server's public key " +
            "(43 base64url characters) and an optional short ID of up to 16 hex digits.",
        "Flow xtls-rprx-vision only works with TLS or Reality over TCP.",
        "Transport also sets Path (WebSocket) or Service name (gRPC) where those apply.",
    )
    VpnProtocol.VMESS -> "VMess" to listOf(
        "User ID is the UUID from your server.",
        "Alter ID must be 0: the bundled core uses AEAD authentication and does not implement " +
            "legacy Alter ID.",
        "Encrypt method (auto, aes-128-gcm, chacha20-poly1305, none) is separate from the TLS " +
            "mode - they are not the same setting.",
        "Transport sets Path for WebSocket or Service name for gRPC.",
    )
    VpnProtocol.TROJAN -> "Trojan" to listOf(
        "Address, Port and Password come from your Trojan server. Trojan always runs inside TLS.",
        "SNI must match the certificate the server presents.",
        "Header type is Trojan-Go obfuscation, which the bundled core does not support - leave " +
            "it as none.",
        "If you set TLS type to none the password would travel unencrypted; keep TLS on.",
    )
    VpnProtocol.SHADOWSOCKS -> "Shadowsocks" to listOf(
        "Method must match the server exactly. SS2022 needs a 2022-blake3-* method and a key of " +
            "the matching length.",
        "Password is the server password (for SS2022 it is the base64 key).",
        "ShadowsocksR is not supported by the bundled core.",
    )
    VpnProtocol.HYSTERIA2 -> "Hysteria2" to listOf(
        "Password authenticates you to the server; both ends must agree exactly.",
        "SNI must match the server certificate. Salamander obfuscation also needs its own " +
            "password if your server uses it.",
        "Hysteria2 runs over UDP/QUIC, so UDP apps work when the network allows UDP.",
    )
    VpnProtocol.TUIC -> "TUIC" to listOf(
        "UUID and Password are both required and come from the server.",
        "Congestion control (bbr, cubic, newer no) must be one the server accepts.",
        "TUIC runs over UDP/QUIC: if the network blocks UDP, the connection cannot start.",
        "ALPN usually stays h3.",
    )
    VpnProtocol.WIREGUARD -> "WireGuard" to listOf(
        "Private key is yours; Peer public key is the server's. Pre-shared key is optional and " +
            "must match the server.",
        "Local address is the tunnel IP assigned to you, for example 10.7.0.2/32.",
        "Allowed IPs decide what goes through the tunnel: 0.0.0.0/0, ::/0 sends everything. " +
            "List narrower prefixes for split tunnelling.",
        "Persistent keepalive keeps NAT mappings open; leave it empty if you do not need it.",
        "Endpoint is host:port of the WireGuard server (UDP).",
    )
    VpnProtocol.PROXY -> "Proxy" to listOf(
        "Type picks the real protocol: SOCKS5, SOCKS4, HTTP or HTTPS.",
        "SOCKS4 has no username/password authentication - use SOCKS5 if your proxy needs one.",
        "HTTPS means TLS is established to the proxy itself before the HTTP CONNECT.",
        "Domain destinations can be resolved by the proxy, so local DNS is not always used.",
    )
    VpnProtocol.RAW_JSON -> "RAW config" to listOf(
        "Paste a complete sing-box JSON document. Rivo removes its own tun inbound and drives " +
            "the config through a loopback inbound.",
        "The document must declare at least one outbound.",
    )
    VpnProtocol.DNSTT -> "DNSTT + SSH" to listOf(
        "See the DNS Address help inside the DNSTT editor.",
    )
}
