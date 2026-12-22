package com.cronosmanager.app.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cronosmanager.app.ui.components.BackCircle
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.GlassChip
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LanQrTarget(
    val host: String,
    val port: Int,
    val password: String? = null,
)

/**
 * Parses a scanned LAN QR payload into [LanQrTarget] (host, port, optional session PIN/password).
 * Supports `ftp://cronos:pin@ip:port`, `ftp://ip:port`, `cronos://lan?host=ip&port=port&pin=pin`,
 * `ip:port`, or bare IPv4 `ip`.
 */
fun parseLanQrTarget(raw: String, defaultPort: Int): LanQrTarget? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null

    if (trimmed.startsWith("cronos://", ignoreCase = true)) {
        val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
        val h = uri.getQueryParameter("host")?.trim().orEmpty()
        val p = uri.getQueryParameter("port")?.trim()?.toIntOrNull() ?: defaultPort
        val pin = (uri.getQueryParameter("pin") ?: uri.getQueryParameter("pass"))?.trim()?.takeIf { it.isNotEmpty() }
        return if (isValidLanHost(h) && p in 1..65535) LanQrTarget(h, p, pin) else null
    }

    if (trimmed.startsWith("ftp://", ignoreCase = true)) {
        val uri = runCatching { Uri.parse(trimmed) }.getOrNull()
        val h = uri?.host?.trim().orEmpty()
        val p = uri?.port?.takeIf { it in 1..65535 } ?: defaultPort
        val userInfo = uri?.userInfo
        val pin = userInfo?.substringAfter(':', "")?.takeIf { it.isNotEmpty() }
        if (isValidLanHost(h)) return LanQrTarget(h, p, pin)
    }

    val stripped = trimmed
        .removePrefix("ftp://")
        .removePrefix("FTP://")
        .substringBefore("/")
        .substringAfterLast("@")
        .trim()

    val colon = stripped.lastIndexOf(':')
    val hostPart = if (colon > 0) stripped.substring(0, colon).trim() else stripped
    val portPart = if (colon > 0) stripped.substring(colon + 1).trim().toIntOrNull() else defaultPort
    if (portPart == null || portPart !in 1..65535) return null
    return if (isValidLanHost(hostPart)) LanQrTarget(hostPart, portPart, null) else null
}

fun parseLanQrPayload(raw: String, defaultPort: Int): Pair<String, Int>? =
    parseLanQrTarget(raw, defaultPort)?.let { it.host to it.port }

private fun isValidLanHost(host: String): Boolean {
    if (host.isBlank() || host.contains(' ')) return false
    val parts = host.split('.')
    if (parts.size == 4 && parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }) {
        return true
    }
    return host.endsWith(".local", ignoreCase = true)
}

@Composable
fun rememberQrImageBitmap(content: String, sizePx: Int = 512): ImageBitmap? {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, content, sizePx) {
        value = withContext(Dispatchers.Default) {
            runCatching { generateQrBitmap(content, sizePx).asImageBitmap() }.getOrNull()
        }
    }
    return bitmap
}

private fun generateQrBitmap(content: String, sizePx: Int): Bitmap {
    val hints = mapOf(
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        EncodeHintType.MARGIN to 1,
        EncodeHintType.CHARACTER_SET to "UTF-8",
    )
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val w = matrix.width
    val h = matrix.height
    val pixels = IntArray(w * h)
    val dark = 0xFF0B0F17.toInt()
    val light = 0xFFFFFFFF.toInt()
    for (y in 0 until h) {
        val offset = y * w
        for (x in 0 until w) {
            pixels[offset + x] = if (matrix[x, y]) dark else light
        }
    }
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, w, 0, 0, w, h)
    }
}

@Composable
fun LanQrShareSection(
    addresses: List<String>,
    port: Int,
    password: String? = null,
    modifier: Modifier = Modifier,
) {
    if (addresses.isEmpty()) return
    var selectedIdx by remember(addresses) { mutableIntStateOf(0) }
    var showZoomSheet by remember { mutableStateOf(false) }

    val safeIdx = selectedIdx.coerceIn(0, addresses.lastIndex)
    val activeIp = addresses[safeIdx]
    val displayUrl = "ftp://$activeIp:$port"
    val qrPayload = if (!password.isNullOrEmpty()) "ftp://cronos:$password@$activeIp:$port" else displayUrl
    val qrBitmap = rememberQrImageBitmap(qrPayload, sizePx = 560)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(GlassWhite.copy(alpha = 0.05f))
            .border(0.8.dp, CronosCyan.copy(alpha = 0.28f), RoundedCornerShape(20.dp))
            .padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.QrCode2, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(7.dp))
            Text(
                text = "Quick Scan QR",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(CronosBlue.copy(alpha = 0.22f))
                    .bounceClick(pressedScale = 0.94f) { showZoomSheet = true }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.ZoomOutMap, contentDescription = "Enlarge QR", tint = CronosCyan, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text("Enlarge", style = MaterialTheme.typography.labelSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(12.dp))

        QrFrameBox(
            bitmap = qrBitmap,
            size = 186.dp,
            onClick = { showZoomSheet = true },
        )

        Spacer(Modifier.height(10.dp))
        Text(
            text = "Scan from another Cronos phone to connect instantly",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            textAlign = TextAlign.Center,
        )

        if (addresses.size > 1) {
            Spacer(Modifier.height(10.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(addresses) { idx, ip ->
                    GlassChip(
                        text = ip,
                        selected = idx == safeIdx,
                        onClick = { selectedIdx = idx },
                    )
                }
            }
        }
    }

    if (showZoomSheet) {
        CronosBottomSheet(onDismissRequest = { showZoomSheet = false }, glow = CronosCyan) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "Scan to Connect",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (!password.isNullOrEmpty()) "$displayUrl · PIN $password" else displayUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = CronosCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(16.dp))
                QrFrameBox(bitmap = qrBitmap, size = 256.dp, onClick = null)
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "Open Quick Share → Connect → Scan QR on the other phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                SecondaryButton("Close", Modifier.fillMaxWidth()) { showZoomSheet = false }
            }
        }
    }
}

@Composable
private fun QrFrameBox(
    bitmap: ImageBitmap?,
    size: Dp,
    onClick: (() -> Unit)?,
) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(Color.White)
            .border(1.5.dp, CronosCyan.copy(alpha = 0.55f), shape)
            .then(
                if (onClick != null) Modifier.bounceClick(pressedScale = 0.97f, onClick = onClick)
                else Modifier,
            )
            .padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = "LAN QR Code",
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            CircularProgressIndicator(
                color = CronosBlue,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(30.dp),
            )
        }
    }
}

@Composable
fun LanQrScannerOverlay(
    onScanned: (String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = LocalHapticFeedback.current
    var torchOn by remember { mutableStateOf(false) }
    var handled by remember { mutableStateOf(false) }

    BackHandler(enabled = true) { onClose() }

    val barcodeView = remember(context) {
        BarcodeView(context).apply {
            setUseTextureView(true)
            decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
        }
    }

    DisposableEffect(lifecycleOwner, barcodeView) {
        barcodeView.decodeContinuous(
            object : BarcodeCallback {
                override fun barcodeResult(result: BarcodeResult?) {
                    val text = result?.text?.trim().orEmpty()
                    if (handled || text.isEmpty()) return
                    handled = true
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    runCatching { barcodeView.stopDecoding() }
                    runCatching { barcodeView.pause() }
                    onScanned(text)
                }
            },
        )
        runCatching { barcodeView.resume() }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> if (!handled) runCatching { barcodeView.resume() }
                Lifecycle.Event.ON_PAUSE -> runCatching { barcodeView.pause() }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { barcodeView.setTorch(false) }
            runCatching { barcodeView.stopDecoding() }
            runCatching { barcodeView.pause() }
        }
    }

    val laserProgress = if (MotionPrefs.enabled) {
        rememberInfiniteTransition(label = "qrLaser").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "laserY",
        ).value
    } else {
        0.5f
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        AndroidView(
            factory = { barcodeView },
            modifier = Modifier.fillMaxSize(),
        )

        ScannerReticleMask(
            laserProgress = laserProgress,
            modifier = Modifier.fillMaxSize(),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BackCircle(onClick = onClose)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Scan QR Code",
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Instant Quick Share pairing",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.78f),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(if (torchOn) CronosCyan.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.50f))
                        .border(0.8.dp, if (torchOn) CronosCyan else Color.White.copy(alpha = 0.24f), CircleShape)
                        .bounceClick(pressedScale = 0.90f) {
                            torchOn = !torchOn
                            runCatching { barcodeView.setTorch(torchOn) }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (torchOn) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                        contentDescription = if (torchOn) "Turn off flash" else "Turn on flash",
                        tint = if (torchOn) CronosCyan else Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xCC0D111A))
                    .border(0.8.dp, CronosCyan.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Point at the QR code on the sender's Quick Share screen",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextPrimary,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ScannerReticleMask(
    laserProgress: Float,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier.graphicsLayer {
            compositingStrategy = CompositingStrategy.Offscreen
        },
    ) {
        val boxSide = (size.minDimension * 0.68f).coerceAtMost(276.dp.toPx())
        val left = (size.width - boxSide) / 2f
        val top = (size.height - boxSide) / 2f
        val cornerR = 26.dp.toPx()

        drawRect(color = Color.Black.copy(alpha = 0.58f))
        drawRoundRect(
            color = Color.Transparent,
            topLeft = Offset(left, top),
            size = Size(boxSide, boxSide),
            cornerRadius = CornerRadius(cornerR, cornerR),
            blendMode = BlendMode.Clear,
        )

        val strokePx = 3.5.dp.toPx()
        val arm = 30.dp.toPx()
        val accent = CronosCyan

        // Top-left bracket
        drawLine(accent, Offset(left, top + arm), Offset(left, top + cornerR * 0.45f), strokePx, StrokeCap.Round)
        drawLine(accent, Offset(left + cornerR * 0.45f, top), Offset(left + arm, top), strokePx, StrokeCap.Round)
        // Top-right bracket
        drawLine(accent, Offset(left + boxSide - arm, top), Offset(left + boxSide - cornerR * 0.45f, top), strokePx, StrokeCap.Round)
        drawLine(accent, Offset(left + boxSide, top + cornerR * 0.45f), Offset(left + boxSide, top + arm), strokePx, StrokeCap.Round)
        // Bottom-left bracket
        drawLine(accent, Offset(left, top + boxSide - arm), Offset(left, top + boxSide - cornerR * 0.45f), strokePx, StrokeCap.Round)
        drawLine(accent, Offset(left + cornerR * 0.45f, top + boxSide), Offset(left + arm, top + boxSide), strokePx, StrokeCap.Round)
        // Bottom-right bracket
        drawLine(accent, Offset(left + boxSide - arm, top + boxSide), Offset(left + boxSide - cornerR * 0.45f, top + boxSide), strokePx, StrokeCap.Round)
        drawLine(accent, Offset(left + boxSide, top + boxSide - cornerR * 0.45f), Offset(left + boxSide, top + boxSide - arm), strokePx, StrokeCap.Round)

        // Smooth scanning laser bar
        val pad = 16.dp.toPx()
        val laserY = top + pad + (boxSide - pad * 2f) * laserProgress
        drawLine(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, CronosCyan, CronosBlue, CronosCyan, Color.Transparent),
                startX = left + pad,
                endX = left + boxSide - pad,
            ),
            start = Offset(left + pad, laserY),
            end = Offset(left + boxSide - pad, laserY),
            strokeWidth = 2.4.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}
