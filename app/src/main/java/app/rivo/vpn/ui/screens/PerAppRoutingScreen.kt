package app.rivo.vpn.ui.screens

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.model.AppSettings
import app.rivo.vpn.ui.components.GlassCard
import app.rivo.vpn.ui.components.RivoTopBar
import app.rivo.vpn.ui.theme.RivoColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LaunchableAppItem(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?,
)

@Composable
fun PerAppRoutingScreen(
    graph: AppGraph,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by graph.settingsDataStore.settingsFlow.collectAsStateWithLifecycle(initialValue = AppSettings())

    var loadingApps by remember { mutableStateOf(true) }
    var installedApps by remember { mutableStateOf<List<LaunchableAppItem>>(emptyList()) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        installedApps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            // PackageManager.MATCH_ALL is an API 23 constant (its value is 0,
            // which is what 21/22 accept); spelling the flag out keeps the
            // launcher list identical on Android 5.0 without inlining a newer
            // constant that would trip lint on every build.
            @Suppress("DEPRECATION")
            val matchAll = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PackageManager.MATCH_ALL
            } else {
                0
            }
            val resolved = pm.queryIntentActivities(intent, matchAll)
            resolved
                .mapNotNull { info ->
                    val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                    if (pkg == context.packageName) return@mapNotNull null
                    val label = info.loadLabel(pm)?.toString().orEmpty().ifBlank { pkg }
                    val bmp = runCatching { drawableToImageBitmap(info.loadIcon(pm)) }.getOrNull()
                    LaunchableAppItem(packageName = pkg, label = label, icon = bmp)
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase() }
        }
        loadingApps = false
    }

    val filtered = remember(installedApps, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) installedApps
        else installedApps.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
    }

    val liveSubtitle = if (!settings.perAppEnabled) {
        "Everything is tunnelled"
    } else if (settings.isIncludeMode) {
        "${settings.perAppPackages.size} app(s) tunnelled"
    } else {
        "${settings.perAppPackages.size} app(s) bypassing"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        RivoTopBar(title = "Per-app routing", subtitle = liveSubtitle, onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp),
        ) {
            // SoftPurple master card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = RivoColors.SoftPurple,
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Split tunneling",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = RivoColors.PrimaryPurpleDark,
                        )
                        Text(
                            text = "Applies on next connect",
                            fontSize = 12.sp,
                            color = RivoColors.PrimaryPurpleDark.copy(alpha = 0.8f),
                        )
                    }
                    Switch(
                        checked = settings.perAppEnabled,
                        onCheckedChange = { scope.launch { graph.settingsDataStore.setPerAppEnabled(it) } },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = RivoColors.PrimaryPurple,
                        ),
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Mode pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ModePill(
                    text = "EXCLUDE SELECTED",
                    selected = !settings.isIncludeMode,
                    onClick = { scope.launch { graph.settingsDataStore.setPerAppMode(AppSettings.MODE_EXCLUDE) } },
                    modifier = Modifier.weight(1f),
                )
                ModePill(
                    text = "ONLY SELECTED",
                    selected = settings.isIncludeMode,
                    onClick = { scope.launch { graph.settingsDataStore.setPerAppMode(AppSettings.MODE_INCLUDE) } },
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (settings.isIncludeMode) {
                    "Only ticked apps use the VPN."
                } else {
                    "Ticked apps bypass the VPN."
                },
                fontSize = 12.sp,
                color = RivoColors.SecondaryText,
            )

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search apps…") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = RivoColors.SecondaryText) },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear")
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
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (loadingApps) "Loading installed apps…" else "${filtered.size} of ${installedApps.size} apps",
                    fontSize = 12.sp,
                    color = RivoColors.SecondaryText,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        val toAdd = filtered.map { it.packageName }.toSet()
                        scope.launch {
                            graph.settingsDataStore.setPerAppPackages(settings.perAppPackages + toAdd)
                        }
                    },
                    enabled = !loadingApps && filtered.isNotEmpty(),
                ) {
                    Text("Select all", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
                }
                TextButton(
                    onClick = {
                        val updated = if (query.isBlank()) {
                            emptySet()
                        } else {
                            settings.perAppPackages - filtered.map { it.packageName }.toSet()
                        }
                        scope.launch {
                            graph.settingsDataStore.setPerAppPackages(updated)
                        }
                    },
                    enabled = !loadingApps,
                ) {
                    Text("Clear", color = RivoColors.Error, fontWeight = FontWeight.Bold)
                }
            }

            if (!loadingApps && installedApps.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No launchable apps found on this device.", color = RivoColors.SecondaryText)
                }
            } else if (!loadingApps && filtered.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Nothing matches “$query”.", color = RivoColors.SecondaryText)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(filtered, key = { it.packageName }) { app ->
                        val checked = app.packageName in settings.perAppPackages
                        val rowAlpha = if (settings.perAppEnabled) 1f else 0.45f
                        GlassCard(
                            cornerRadius = 16.dp,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            onClick = {
                                val next = if (checked) {
                                    settings.perAppPackages - app.packageName
                                } else {
                                    settings.perAppPackages + app.packageName
                                }
                                scope.launch { graph.settingsDataStore.setPerAppPackages(next) }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(rowAlpha),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (app.icon != null) {
                                    Image(
                                        bitmap = app.icon,
                                        contentDescription = app.label,
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(10.dp)),
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(RivoColors.SoftPurple),
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = app.label,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = RivoColors.PrimaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = app.packageName,
                                        fontSize = 11.sp,
                                        color = RivoColors.SecondaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { isChecked ->
                                        val next = if (isChecked) {
                                            settings.perAppPackages + app.packageName
                                        } else {
                                            settings.perAppPackages - app.packageName
                                        }
                                        scope.launch { graph.settingsDataStore.setPerAppPackages(next) }
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = RivoColors.PrimaryPurple),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModePill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(50),
        color = if (selected) RivoColors.PrimaryPurple else RivoColors.SoftPurple,
    ) {
        Box(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                color = if (selected) Color.White else RivoColors.PrimaryPurpleDark,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
    }
}

private fun drawableToImageBitmap(drawable: Drawable): ImageBitmap {
    if (drawable is BitmapDrawable && drawable.bitmap != null) {
        return drawable.bitmap.asImageBitmap()
    }
    val w = drawable.intrinsicWidth.coerceAtLeast(48)
    val h = drawable.intrinsicHeight.coerceAtLeast(48)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
