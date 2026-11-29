package app.rivo.vpn

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import app.rivo.vpn.ui.navigation.RivoAppShell
import app.rivo.vpn.ui.theme.RivoVpnTheme

class MainActivity : AppCompatActivity() {

    private lateinit var appGraph: AppGraph

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)

        appGraph = AppGraph.from(this)
        handleIncomingIntent(intent)

        setContent {
            RivoVpnTheme {
                RivoAppShell(graph = appGraph)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val extracted = extractImportUris(intent)
        if (extracted.isNotEmpty()) {
            appGraph.enqueueImportUris(extracted)
        }
    }

    private fun extractImportUris(intent: Intent): List<Uri> {
        val result = mutableListOf<Uri>()
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val data = intent.data
                if (data != null) {
                    if (data.scheme == "rivo" && data.host == "import") {
                        val nested = data.getQueryParameter("uri")
                        if (!nested.isNullOrBlank()) {
                            runCatching { Uri.parse(nested) }.getOrNull()?.let { result += it }
                        }
                    } else {
                        result += data
                    }
                }
            }

            Intent.ACTION_SEND -> {
                val streamUri = IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_STREAM,
                    Uri::class.java,
                )
                if (streamUri != null) {
                    result += streamUri
                } else {
                    val clip = intent.clipData
                    if (clip != null) {
                        for (i in 0 until clip.itemCount) {
                            clip.getItemAt(i).uri?.let { result += it }
                        }
                    }
                }
            }

            Intent.ACTION_SEND_MULTIPLE -> {
                val list = IntentCompat.getParcelableArrayListExtra(
                    intent,
                    Intent.EXTRA_STREAM,
                    Uri::class.java,
                )
                if (!list.isNullOrEmpty()) {
                    result.addAll(list)
                }
            }
        }
        return result.distinct()
    }
}
