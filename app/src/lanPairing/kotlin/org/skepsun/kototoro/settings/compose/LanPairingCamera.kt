package org.skepsun.kototoro.settings.compose

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.skepsun.kototoro.R
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal fun supportsLanPairingCamera(context: Context): Boolean =
    context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

/** No frames are saved, uploaded, or sent to an external scanner. */
@Composable
internal fun LanPairingCamera(onScan: (String) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val deliver by rememberUpdatedState(onScan)
    var unavailable by remember { mutableStateOf(false) }
    val previewView = remember(context) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }
    Column {
        if (!unavailable) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxWidth().height(220.dp))
            Text(stringResource(R.string.lan_pairing_scan_instructions))
        } else {
            Text(stringResource(R.string.lan_pairing_camera_unavailable))
        }
        Button(onClick = onCancel) { Text(stringResource(R.string.lan_pairing_close_camera)) }
    }
    if (unavailable) return
    DisposableEffect(context, lifecycle, previewView) {
        val accepting = AtomicBoolean(true)
        val executor = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        var cameraState: LiveData<CameraState>? = null
        val observer = Observer<CameraState> { state ->
            if (state.error != null && accepting.get()) unavailable = true
        }
        val preview = Preview.Builder().build().apply { surfaceProvider = previewView.surfaceProvider }
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        analysis.setAnalyzer(executor) { image ->
            val result = try {
                if (accepting.get()) decodeFrame(image) else null
            } finally {
                image.close()
            }
            if (result != null) main.execute {
                if (accepting.compareAndSet(true, false)) deliver(result)
            }
        }
        future.addListener({
            if (accepting.get()) {
                try {
                    check(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
                    val cameraProvider = future.get()
                    provider = cameraProvider
                    val selector = if (cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    } else CameraSelector.DEFAULT_FRONT_CAMERA
                    cameraState = cameraProvider.bindToLifecycle(lifecycle, selector, preview, analysis)
                        .cameraInfo.cameraState.also { it.observe(lifecycle, observer) }
                } catch (_: Exception) {
                    unavailable = true
                }
            }
        }, main)
        onDispose {
            accepting.set(false)
            cameraState?.removeObserver(observer)
            analysis.clearAnalyzer()
            provider?.unbind(preview, analysis)
            executor.shutdown()
        }
    }
}

private fun decodeFrame(image: ImageProxy): String? {
    if (image.format != ImageFormat.YUV_420_888) return null
    val y = image.planes.firstOrNull() ?: return null
    return decodeLanPairingLuma(y.buffer, y.rowStride, y.pixelStride, image.width, image.height)
}
