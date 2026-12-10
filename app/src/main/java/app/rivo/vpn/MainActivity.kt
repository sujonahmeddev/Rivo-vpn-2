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
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
        hideSystemNavigationBar()

        setContent {
            RivoVpnTheme {
                RivoAppShell(graph = appGraph)
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Focus loss (a dialog, the permission sheet, the share sheet) can
        // bring the system bars back for good. Re-hide the navigation bar
        // every time focus returns so the app stays immersive. The swipe
        // reveal still works: the bars stay hidden until the user swipes.
        if (hasFocus) hideSystemNavigationBar()
    }

    private fun hideSystemNavigationBar() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        // Bars reappear only transiently when swiped from the screen edge,
        // then slide away on their own — the bottom navigation bar stays the
        // visual bottom of the app instead of sharing it with the system's.
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.navigationBars())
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
