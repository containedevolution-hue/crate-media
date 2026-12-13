package org.cratemedia.app

import android.Manifest
import android.content.ContentResolver
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.journeyapps.barcodescanner.*
import kotlinx.coroutines.*
import org.json.JSONObject

private fun readImage(resolver: ContentResolver, uri: Uri): String {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    require(options.outHeight > 0 && options.outWidth > 0)
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 2048) {
        options.inSampleSize *= 2
    }
    options.inJustDecodeBounds = false
    val bitmap = requireNotNull(resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) })
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    try { bitmap.getPixels(pixels, 0, w, 0, 0, w, h) } finally { bitmap.recycle() }
    val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, pixels)))
    return QRCodeReader().decode(image).text
}

@Composable
internal fun PairScanner(onDismiss: () -> Unit, onCode: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var camera by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Opening camera…") }
    fun close() { finished = true; camera = false; onDismiss() }
    fun found(raw: String) {
        if (finished) return
        if (runCatching { JSONObject(raw).optInt("crate") }.getOrNull() != 1) {
            status = "Scan a Crate media pairing code from your computer."
            return
        }
        finished = true
        camera = false
        onCode(raw)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        camera = allowed
        if (!allowed) status = "Allow camera access, choose an image or enter a code manually."
    }
    fun start() {
        status = "Opening camera…"
        if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) camera = true
        else permission.launch(Manifest.permission.CAMERA)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) { start(); return@rememberLauncherForActivityResult }
        scope.launch {
            reading = true
            status = "Reading image…"
            try {
                found(withContext(Dispatchers.IO) { readImage(context.contentResolver, uri) })
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = "No QR code found. Try a clearer image or start the camera." }
            finally { reading = false }
        }
    }
    LaunchedEffect(Unit) { start() }
    Dialog(onDismissRequest = { close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(16.dp).widthIn(max = 420.dp).fillMaxWidth(),
            shape = RoundedCornerShape(18.dp), color = Color.White, contentColor = Color(0xff222222)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Scan QR code", Modifier.weight(1f), fontSize = 19.sp)
                    IconButton(onClick = { close() }, modifier = Modifier.semantics { contentDescription = "Close scanner" }) {
                        Text("×", fontSize = 25.sp)
                    }
                }
                Box(Modifier.fillMaxWidth().height(240.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xff202322))) {
                    if (camera) CameraPreviewView(
                        onCode = { if (camera) found(it) },
                        onStarted = { status = "Point your camera at the Crate media QR code on Windows." },
                        onError = { camera = false; status = "Camera unavailable. Start it again or choose an image." }
                    )
                }
                val colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xff222222), disabledContentColor = Color.DarkGray)
                OutlinedButton(onClick = { start() }, enabled = !camera && !reading, colors = colors,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp)) { Text("Start camera") }
                OutlinedButton(onClick = { camera = false; picker.launch("image/*") }, enabled = !reading, colors = colors,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp)) { Text("Or choose a QR image") }
                Text(status, fontSize = 15.sp)
            }
        }
    }
}

@Composable
private fun CameraPreviewView(onCode: (String) -> Unit, onStarted: () -> Unit, onError: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = remember { BarcodeView(context).apply {
        isUseTextureView = true
        marginFraction = 0.0
        decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
    } }
    AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
    DisposableEffect(view, lifecycle) {
        var active = false
        view.addStateListener(object : CameraPreview.StateListener {
            override fun previewSized() {}
            override fun previewStarted() { if (active) onStarted() }
            override fun previewStopped() {}
            override fun cameraClosed() {}
            override fun cameraError(error: Exception) { if (active) onError() }
        })
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    active = true
                    view.decodeContinuous { if (active) onCode(it.text) }
                    view.resume()
                }
                Lifecycle.Event.ON_PAUSE -> { active = false; view.pause() }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            active = false
            lifecycle.removeObserver(observer)
            view.stopDecoding()
            view.pause()
        }
    }
}
