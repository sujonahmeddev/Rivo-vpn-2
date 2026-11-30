package app.rivo.vpn.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rivo.vpn.ui.components.GlassCard
import app.rivo.vpn.ui.components.RivoTopBar
import app.rivo.vpn.ui.theme.RivoColors

@Composable
fun AboutScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current

    val versionPair = remember(context) {
        runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            (info.versionName ?: "unknown") to code
        }.getOrElse { "unknown" to 0L }
    }

    var copiedKey by remember { mutableStateOf<String?>(null) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showTermsDialog by remember { mutableStateOf(false) }

    fun copyToClipboard(key: String, label: String, value: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, value))
        copiedKey = key
    }

    fun openTelegramOrFallback(label: String, url: String) {
        val uri = Uri.parse(url)
        val telegramPackages = listOf(
            "org.telegram.messenger",
            "org.telegram.messenger.web",
            "org.thunderdog.challegram",
        )
        for (pkg in telegramPackages) {
            val intent = Intent(Intent.ACTION_VIEW, uri).setPackage(pkg)
            if (runCatching { context.startActivity(intent) }.isSuccess) {
                return
            }
        }
        val browserIntent = Intent(Intent.ACTION_VIEW, uri)
        if (runCatching { context.startActivity(browserIntent) }.isFailure) {
            copyToClipboard(label, label, url)
            Toast.makeText(
                context,
                "No app could open $label — link copied instead",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    fun openBrowserUrl(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        if (runCatching { context.startActivity(intent) }.isFailure) {
            Toast.makeText(context, "No browser available", Toast.LENGTH_SHORT).show()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        RivoTopBar(title = "About", onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Centred brand block
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(84.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(RivoColors.PrimaryPurple),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "R",
                        color = Color.White,
                        fontWeight = FontWeight.Black,
                        fontSize = 42.sp,
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Rivo VPN",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = RivoColors.PrimaryText,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Private · Encrypted · Fast",
                    style = MaterialTheme.typography.bodySmall,
                    color = RivoColors.SecondaryText,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "v${versionPair.first} (${versionPair.second})",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RivoColors.PrimaryPurpleDark,
                )
            }

            // Developer & community card
            GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Developer & community",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = RivoColors.PrimaryText,
                )
                Spacer(modifier = Modifier.height(6.dp))
                AboutLinkRow(
                    icon = Icons.AutoMirrored.Filled.Send,
                    title = "Telegram Channel",
                    subtitle = "Release announcements",
                    onOpen = { openTelegramOrFallback("Telegram Channel", "https://t.me/ItsRivo") },
                )
                HorizontalDivider(color = RivoColors.Hairline)
                AboutLinkRow(
                    icon = Icons.Filled.Forum,
                    title = "Contact Developer",
                    subtitle = "Telegram support",
                    onOpen = { openTelegramOrFallback("Contact Developer", "https://t.me/RivoDev") },
                )
                HorizontalDivider(color = RivoColors.Hairline)
                AboutLinkRow(
                    icon = Icons.Filled.Public,
                    title = "GitHub repository",
                    subtitle = "github.com/sujonahmeddev/Rivo-VPN",
                    copied = copiedKey == "repo",
                    onCopy = {
                        copyToClipboard("repo", "GitHub repository", "https://github.com/sujonahmeddev/Rivo-VPN")
                    },
                    onOpen = { openBrowserUrl("https://github.com/sujonahmeddev/Rivo-VPN") },
                )
                HorizontalDivider(color = RivoColors.Hairline)
                AboutLinkRow(
                    icon = Icons.Filled.Public,
                    title = "Report an issue",
                    subtitle = "GitHub issue tracker",
                    copied = copiedKey == "issues",
                    onCopy = {
                        copyToClipboard("issues", "Report an issue", "https://github.com/sujonahmeddev/Rivo-VPN/issues")
                    },
                    onOpen = { openBrowserUrl("https://github.com/sujonahmeddev/Rivo-VPN/issues") },
                )
            }

            // Supported protocols card
            GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Supported protocols",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = RivoColors.PrimaryText,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "DNSTT + SSH",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = RivoColors.PrimaryPurpleDark,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "SSH over DNS tunnel",
                    fontSize = 12.sp,
                    color = RivoColors.SecondaryText,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "SSH · VLESS · VMess · Trojan",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = RivoColors.PrimaryPurpleDark,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Shadowsocks (SS/SSR/2022) · Hysteria2 · TUIC · WireGuard · SOCKS · HTTP · RAW JSON",
                    fontSize = 12.sp,
                    color = RivoColors.SecondaryText,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "New protocols run on the bundled sing-box core (one extra core, pinned & checksum-verified). " +
                        "ShadowsocksR has no sing-box outbound and is reported as unsupported instead of failing silently.",
                    fontSize = 11.sp,
                    color = RivoColors.SecondaryText,
                )
            }

            // Privacy & terms card
            GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Privacy & terms",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = RivoColors.PrimaryText,
                )
                Spacer(modifier = Modifier.height(6.dp))
                AboutLinkRow(
                    icon = Icons.Filled.Policy,
                    title = "Privacy Policy",
                    subtitle = "Local-only data summary",
                    onOpen = { showPrivacyDialog = true },
                )
                HorizontalDivider(color = RivoColors.Hairline)
                AboutLinkRow(
                    icon = Icons.Filled.Description,
                    title = "Terms of Service",
                    subtitle = "Apache-2.0 terms",
                    onOpen = { showTermsDialog = true },
                )
                HorizontalDivider(color = RivoColors.Hairline)
                AboutLinkRow(
                    icon = Icons.Filled.Description,
                    title = "Apache License 2.0",
                    subtitle = "apache.org/licenses/LICENSE-2.0",
                    copied = copiedKey == "apache",
                    onCopy = {
                        copyToClipboard("apache", "Apache License 2.0", "https://www.apache.org/licenses/LICENSE-2.0")
                    },
                    onOpen = { openBrowserUrl("https://www.apache.org/licenses/LICENSE-2.0") },
                )
            }

            // Open source licenses card
            GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Open source licenses",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = RivoColors.PrimaryText,
                )
                Spacer(modifier = Modifier.height(8.dp))
                listOf(
                    "Kotlin & Jetpack Compose — Apache-2.0",
                    "dnstt — CC0-1.0 / public domain",
                    "sing-box ${app.rivo.vpn.BuildConfig.SING_BOX_VERSION} — GPL-3.0",
                    "JSch 0.1.55 — BSD-style",
                    "kotlinx.coroutines — Apache-2.0",
                    "kotlinx.serialization — Apache-2.0",
                    "Room / DataStore — Apache-2.0",
                ).forEach { line ->
                    Text(
                        text = "• $line",
                        fontSize = 12.sp,
                        color = RivoColors.PrimaryText,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "See THIRD_PARTY_LICENSES.md",
                    fontSize = 11.sp,
                    color = RivoColors.SecondaryText,
                )
            }

            // Security model card
            GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Security model",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = RivoColors.PrimaryText,
                )
                Spacer(modifier = Modifier.height(8.dp))
                SecurityModelItem(
                    "Encrypted at rest",
                    "AES-256-GCM local & .rivo encryption",
                )
                Spacer(modifier = Modifier.height(8.dp))
                SecurityModelItem(
                    "No analytics",
                    "Zero telemetry, accounts, or tracking",
                )
                Spacer(modifier = Modifier.height(8.dp))
                SecurityModelItem(
                    "Honest engines",
                    "Real tunnel engines, explicit errors",
                )
            }

            // Bottom centred SoftPurple pill
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = RivoColors.SoftPurple,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Shield,
                            contentDescription = null,
                            tint = RivoColors.PrimaryPurple,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "No tracking. No accounts. No cloud.",
                            color = RivoColors.PrimaryPurpleDark,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            containerColor = RivoColors.Card,
            title = { Text("Privacy Policy", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "No analytics or telemetry. Configs stay encrypted on-device.",
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = { showPrivacyDialog = false }) {
                    Text("OK", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
                }
            },
        )
    }

    if (showTermsDialog) {
        AlertDialog(
            onDismissRequest = { showTermsDialog = false },
            containerColor = RivoColors.Card,
            title = { Text("Terms of Service", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "Provided under Apache License 2.0 without warranty.",
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = { showTermsDialog = false }) {
                    Text("OK", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
                }
            },
        )
    }
}

@Composable
private fun AboutLinkRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    copied: Boolean = false,
    onCopy: (() -> Unit)? = null,
    onOpen: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = RivoColors.PrimaryPurple,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = RivoColors.PrimaryText)
            Text(text = subtitle, fontSize = 12.sp, color = RivoColors.SecondaryText)
        }
        if (onCopy != null) {
            IconButton(onClick = onCopy) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = "Copy $title",
                    tint = if (copied) RivoColors.Success else RivoColors.SecondaryText,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        TextButton(onClick = onOpen) {
            Text("Open", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SecurityModelItem(title: String, body: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            imageVector = Icons.Filled.Security,
            contentDescription = null,
            tint = RivoColors.PrimaryPurple,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(17.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = RivoColors.PrimaryText)
            Text(text = body, fontSize = 12.sp, color = RivoColors.SecondaryText)
        }
    }
}
