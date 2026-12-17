package app.lyra.music.ui.screens.primary

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.lyra.music.R
import app.lyra.music.data.jam.LocalJamQrCodec
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraModalSheet
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.EnumMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline CameraX + ZXing QR code scanner bottom sheet for joining a Local Jam room.
 * Requests `CAMERA` permission strictly on user opt-in and performs all decoding locally.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyraJamQrScannerSheet(
    onQrDecoded: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val context = LocalContext.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var permissionDeniedOnce by remember { mutableStateOf(false) }
    var invalidQrSeen by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
        if (!granted) {
            permissionDeniedOnce = true
        }
    }

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.jam_scan_qr_title),
        subtitle = if (hasCameraPermission) stringResource(R.string.jam_scan_qr_hint) else null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.pageGutter),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!hasCameraPermission) {
                LyraCard(
                    shape = LyraShapes.Card,
                    containerColor = colors.surface,
                    borderColor = colors.hairline,
                    showHairline = true,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(spacing.space4),
                        verticalArrangement = Arrangement.spacedBy(spacing.space3),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.QrCodeScanner,
                            contentDescription = null,
                            tint = colors.interactiveAccent,
                            modifier = Modifier.size(36.dp),
                        )
                        Text(
                            text = stringResource(R.string.jam_scan_qr_permission_title),
                            style = typography.titleCard,
                            color = colors.primaryText,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = stringResource(R.string.jam_scan_qr_permission_body),
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                            textAlign = TextAlign.Center,
                        )
                        LyraButton(
                            text = stringResource(R.string.jam_scan_qr_allow_camera),
                            onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 360.dp)
                        .aspectRatio(1f)
                        .clip(LyraShapes.Card)
                        .background(colors.canvas)
                        .border(1.5.dp, colors.interactiveAccent, LyraShapes.Card),
                    contentAlignment = Alignment.Center,
                ) {
                    OfflineQrCameraPreview(
                        onValidQrScanned = onQrDecoded,
                        onInvalidQrScanned = { invalidQrSeen = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                if (invalidQrSeen) {
                    Text(
                        text = stringResource(R.string.jam_scan_qr_invalid),
                        style = typography.bodySecondary,
                        color = colors.error,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            if (permissionDeniedOnce && !hasCameraPermission) {
                LyraButton(
                    text = stringResource(R.string.common_cancel),
                    style = LyraButtonStyle.Outlined,
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(modifier = Modifier.height(spacing.space4))
        }
    }
}

@Composable
private fun OfflineQrCameraPreview(
    onValidQrScanned: (String) -> Unit,
    onInvalidQrScanned: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val handledOnce = remember { AtomicBoolean(false) }

    DisposableEffect(lifecycleOwner) {
        val executor = Executors.newSingleThreadExecutor()
        val mainExecutor = ContextCompat.getMainExecutor(context)
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val reader = MultiFormatReader().apply {
            setHints(
                EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
                    put(DecodeHintType.POSSIBLE_FORMATS, listOf(BarcodeFormat.QR_CODE))
                    put(DecodeHintType.TRY_HARDER, true)
                },
            )
        }

        val listener = Runnable {
            val provider = runCatching { cameraProviderFuture.get() }.getOrNull() ?: return@Runnable
            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }
            @Suppress("DEPRECATION")
            val analysis = ImageAnalysis.Builder()
                .setTargetResolution(Size(960, 720))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { imageAnalysis ->
                    imageAnalysis.setAnalyzer(executor) { proxy ->
                        try {
                            if (handledOnce.get()) return@setAnalyzer
                            val text = decodeQrFromImageProxy(reader, proxy) ?: return@setAnalyzer
                            if (LocalJamQrCodec.decode(text) != null) {
                                if (handledOnce.compareAndSet(false, true)) {
                                    mainExecutor.execute { onValidQrScanned(text) }
                                }
                            } else {
                                mainExecutor.execute(onInvalidQrScanned)
                            }
                        } finally {
                            proxy.close()
                        }
                    }
                }

            runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                )
            }
        }
        cameraProviderFuture.addListener(listener, mainExecutor)

        onDispose {
            runCatching { cameraProviderFuture.get().unbindAll() }
            executor.shutdownNow()
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier,
    )
}

private fun decodeQrFromImageProxy(reader: MultiFormatReader, proxy: ImageProxy): String? {
    if (proxy.format != ImageFormat.YUV_420_888 &&
        proxy.format != ImageFormat.YUV_422_888 &&
        proxy.format != ImageFormat.YUV_444_888
    ) {
        return null
    }
    val plane = proxy.planes.firstOrNull() ?: return null
    val width = proxy.width
    val height = proxy.height
    if (width <= 0 || height <= 0) return null

    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    val buffer = plane.buffer.duplicate()
    val yBytes = ByteArray(width * height)
    if (pixelStride == 1 && rowStride == width) {
        buffer.get(yBytes, 0, yBytes.size.coerceAtMost(buffer.remaining()))
    } else {
        val rowBuffer = ByteArray(rowStride)
        for (row in 0 until height) {
            val bytesToRead = minOf(rowStride, buffer.remaining())
            if (bytesToRead <= 0) break
            buffer.get(rowBuffer, 0, bytesToRead)
            for (col in 0 until width) {
                val srcIndex = col * pixelStride
                if (srcIndex < bytesToRead) {
                    yBytes[row * width + col] = rowBuffer[srcIndex]
                }
            }
        }
    }

    val source = PlanarYUVLuminanceSource(
        yBytes,
        width,
        height,
        0,
        0,
        width,
        height,
        false,
    )
    return runCatching {
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
    }.getOrNull().also {
        reader.reset()
    }
}
