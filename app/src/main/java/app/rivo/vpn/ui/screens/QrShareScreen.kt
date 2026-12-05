package app.rivo.vpn.ui.screens

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import app.rivo.vpn.ui.components.RivoIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.fileformat.RivoQrCodec
import app.rivo.vpn.ui.components.EmptyState
import app.rivo.vpn.ui.components.GlassCard
import app.rivo.vpn.ui.components.RivoTopBar
import app.rivo.vpn.ui.theme.RivoColors
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun QrShareScreen(
    graph: AppGraph,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val shareData = remember { graph.pendingQrShare }
    val payloads = remember(shareData) {
        shareData?.let { RivoQrCodec.encodeToQrPayloads(it.bytes) }.orEmpty()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxSize(),
        ) {
            RivoTopBar(
                title = "Share as QR",
                subtitle = shareData?.title,
                onBack = onBack,
            )

            if (payloads.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    EmptyState(
                        icon = Icons.Filled.QrCode2,
                        title = "Nothing to share",
                        subtitle = "Choose configurations in Export to create a QR code.",
                    )
                }
            } else {
                val pagerState = rememberPagerState(pageCount = { payloads.size })
                val scope = rememberCoroutineScope()
                var autoPlay by remember { mutableStateOf(payloads.size > 1) }

                LaunchedEffect(payloads.size, autoPlay, pagerState.currentPage) {
                    if (payloads.size > 1 && autoPlay) {
                        delay(2000L)
                        val nextPage = (pagerState.currentPage + 1) % payloads.size
                        pagerState.animateScrollToPage(nextPage)
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = RivoColors.SoftPurple,
                    ) {
                        Text(
                            text = "${pagerState.currentPage + 1}/${payloads.size}",
                            color = RivoColors.PrimaryPurpleDark,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 14.sp,
                            modifier = Modifier
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                                .testTag("qr_share_counter"),
                        )
                    }

                    GlassCard(
                        cornerRadius = 24.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("qr_share_pager"),
                        ) { pageIndex ->
                            val chunkText = payloads[pageIndex]
                            val qrBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = chunkText) {
                                value = withContext(Dispatchers.Default) {
                                    renderQrBitmap(chunkText, sizePx = 640)
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color.White)
                                    .clickable {
                                        if (payloads.size > 1) {
                                            scope.launch {
                                                val nextPage = (pagerState.currentPage + 1) % payloads.size
                                                pagerState.animateScrollToPage(nextPage)
                                            }
                                        }
                                    }
                                    .padding(14.dp)
                                    .testTag("qr_share_image"),
                                contentAlignment = Alignment.Center,
                            ) {
                                val bmp = qrBitmap
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = "QR code ${pageIndex + 1} of ${payloads.size}",
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    CircularProgressIndicator(
                                        color = RivoColors.PrimaryPurple,
                                        modifier = Modifier.size(32.dp),
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = if (payloads.size == 1) {
                            "Scan this code from another device."
                        } else {
                            "Auto-advancing every 2s · swipe or tap to step."
                        },
                        fontSize = 13.sp,
                        color = RivoColors.SecondaryText,
                        textAlign = TextAlign.Center,
                    )

                    if (payloads.size > 1) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = Color.White,
                                border = BorderStroke(1.dp, RivoColors.Border),
                            ) {
                                RivoIconButton(
                                    onClick = {
                                        scope.launch {
                                            val prev = if (pagerState.currentPage == 0) {
                                                payloads.lastIndex
                                            } else {
                                                pagerState.currentPage - 1
                                            }
                                            pagerState.animateScrollToPage(prev)
                                        }
                                    },
                                    modifier = Modifier.testTag("qr_share_prev"),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.NavigateBefore,
                                        contentDescription = "Previous QR part",
                                        tint = RivoColors.PrimaryText,
                                    )
                                }
                            }

                            Surface(
                                shape = CircleShape,
                                color = RivoColors.PrimaryPurple,
                            ) {
                                RivoIconButton(
                                    onClick = { autoPlay = !autoPlay },
                                    modifier = Modifier.testTag("qr_share_toggle_autoplay"),
                                ) {
                                    Icon(
                                        imageVector = if (autoPlay) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = if (autoPlay) "Pause auto-advance" else "Resume auto-advance",
                                        tint = Color.White,
                                    )
                                }
                            }

                            Surface(
                                shape = CircleShape,
                                color = Color.White,
                                border = BorderStroke(1.dp, RivoColors.Border),
                            ) {
                                RivoIconButton(
                                    onClick = {
                                        scope.launch {
                                            val next = (pagerState.currentPage + 1) % payloads.size
                                            pagerState.animateScrollToPage(next)
                                        }
                                    },
                                    modifier = Modifier.testTag("qr_share_next"),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.NavigateNext,
                                        contentDescription = "Next QR part",
                                        tint = RivoColors.PrimaryText,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

private fun renderQrBitmap(content: String, sizePx: Int): ImageBitmap? {
    return runCatching {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 1,
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val w = matrix.width
        val h = matrix.height
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val rowOffset = y * w
            for (x in 0 until w) {
                pixels[rowOffset + x] = if (matrix.get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE
            }
        }
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
        bitmap.asImageBitmap()
    }.getOrNull()
}
