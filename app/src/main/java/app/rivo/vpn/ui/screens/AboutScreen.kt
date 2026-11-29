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
                    text = "Real VPN engines with honest status — nothing simulated, nothing faked",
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

            // Description card
            GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Rivo VPN is an open-source VPN client for Android. It runs genuine protocol engines on your device, encrypts your configurations at rest, and always tells you the truth about what is connected, what failed, and what could not be verified.",
                    fontSize = 13.sp,
                    color = RivoColors.PrimaryText,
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
                    subtitle = "Announcements and release news",
                    onOpen = { openTelegramOrFallback("Telegram Channel", "https://t.me/ItsRivo") },
                )
                HorizontalDivider(color = RivoColors.Hairline)
                AboutLinkRow(
                    icon = Icons.Filled.Forum,
                    title = "Contact Developer",
                    subtitle = "Chat with the developer on Telegram",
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
                    subtitle = "https://github.com/sujonahmeddev/Rivo-VPN/issues",
                    copied = copiedKey == "issues",
                    onCopy = {
                        copyToClipboard("issues", "Report an issue", "https://github.com/sujonahmeddev/Rivo-VPN/issues")
                    },
                    onOpen = { openBrowserUrl("https://github.com/sujonahmeddev/Rivo-VPN/issues") },
                )
            }

            // Developer note card
            GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "sujonahmeddev",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = RivoColors.PrimaryText,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Independent developer. Contributions and issue reports are welcome on GitHub; support requests are best sent via Contact Developer above.",
                    fontSize = 12.sp,
                    color = RivoColors.SecondaryText,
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
                    text = "The one protocol this app runs",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = RivoColors.PrimaryPurpleDark,
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "DNSTT + SSH — a source-built dnstt client carrying a real SSH session through DNS tunnels. Every other protocol was permanently removed from this app.",
                    fontSize = 12.sp,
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
                    subtitle = "How this build handles your data",
                    onOpen = { showPrivacyDialog = true },
                )
                HorizontalDivider(color = RivoColors.Hairline)
                AboutLinkRow(
                    icon = Icons.Filled.Description,
                    title = "Terms of Service",
                    subtitle = "Terms for using this build",
                    onOpen = { showTermsDialog = true },
                )
                HorizontalDivider(color = RivoColors.Hairline)
                AboutLinkRow(
                    icon = Icons.Filled.Description,
                    title = "Apache License 2.0",
                    subtitle = "https://www.apache.org/licenses/LICENSE-2.0",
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
                    text = "Full dependency list: THIRD_PARTY_LICENSES.md in the repository.",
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
                    "Configurations and credentials are sealed with AES-256-GCM; exported .rivo files use PBKDF2-HMAC-SHA256 key derivation and per-file nonces.",
                )
                Spacer(modifier = Modifier.height(8.dp))
                SecurityModelItem(
                    "No analytics",
                    "No telemetry, accounts, crash reporters or advertising identifiers. Network access happens only when a feature you invoked needs the network.",
                )
                Spacer(modifier = Modifier.height(8.dp))
                SecurityModelItem(
                    "Honest engines",
                    "Only the protocols listed above as working have real engines. Everything else fails loudly — never silently faked.",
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
                    text = "No hosted privacy policy URL is configured in this build.\n\n" +
                        "Summary of how this build handles data:\n" +
                        "• No analytics, telemetry, user accounts, or advertising identifiers.\n" +
                        "• Configurations and credentials stay on-device encrypted with AES-256-GCM.\n" +
                        "• Connection history and logs remain local and leave the device only if you export or copy them.\n" +
                        "• Network requests happen only for features you explicitly invoke.\n\n" +
                        "When an official policy is published, this entry will link to it — no URL is shown until one exists.",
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
                    text = "Hosted terms are not yet configured.\n\n" +
                        "This build is provided under Apache License 2.0 without warranties of any kind. You are solely responsible for the servers you connect to and compliance with applicable laws and network policies.\n\n" +
                        "When an official policy is published, this entry will link to it — no URL is shown until one exists.",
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
