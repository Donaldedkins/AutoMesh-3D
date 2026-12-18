package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.model.CarAngleSlot
import java.io.File

@Composable
fun CameraCaptureOverlay(
  slot: CarAngleSlot,
  onPhotoCaptured: (Uri) -> Unit,
  onPickFromGallery: () -> Unit,
  onClose: () -> Unit,
) {
  BackHandler { onClose() }

  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current

  var hasPermission by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    )
  }
  var cameraError by remember { mutableStateOf<String?>(null) }

  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasPermission = granted
      if (!granted) {
        cameraError = "Camera permission denied. You can still pick photos from your gallery."
      }
    }

  LaunchedEffect(Unit) {
    if (!hasPermission) {
      permissionLauncher.launch(Manifest.permission.CAMERA)
    }
  }

  var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
  val previewView = remember { PreviewView(context) }

  DisposableEffect(hasPermission) {
    var provider: ProcessCameraProvider? = null
    if (hasPermission) {
      val future = ProcessCameraProvider.getInstance(context)
      future.addListener(
        {
          runCatching {
            val camProvider = future.get()
            provider = camProvider
            val preview = Preview.Builder().build().also {
              it.surfaceProvider = previewView.surfaceProvider
            }
            val capture =
              ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .build()
            imageCapture = capture
            camProvider.unbindAll()
            camProvider.bindToLifecycle(
              lifecycleOwner,
              CameraSelector.DEFAULT_BACK_CAMERA,
              preview,
              capture,
            )
          }.onFailure { err ->
            cameraError = err.message ?: "Camera unavailable on this device"
          }
        },
        ContextCompat.getMainExecutor(context),
      )
    }
    onDispose {
      runCatching { provider?.unbindAll() }
    }
  }

  Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
    if (hasPermission && cameraError == null) {
      AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
    }

    // Automotive Alignment Grid & Angle Reticle Overlay
    val cyan = MaterialTheme.colorScheme.primary
    val amber = MaterialTheme.colorScheme.secondary
    Canvas(modifier = Modifier.fillMaxSize()) {
      val w = size.width
      val h = size.height

      // Rule of thirds subtle grid
      val gridColor = Color.White.copy(alpha = 0.22f)
      drawLine(gridColor, Offset(w / 3f, 0f), Offset(w / 3f, h), strokeWidth = 1.dp.toPx())
      drawLine(gridColor, Offset(2f * w / 3f, 0f), Offset(2f * w / 3f, h), strokeWidth = 1.dp.toPx())
      drawLine(gridColor, Offset(0f, h / 3f), Offset(w, h / 3f), strokeWidth = 1.dp.toPx())
      drawLine(gridColor, Offset(0f, 2f * h / 3f), Offset(w, 2f * h / 3f), strokeWidth = 1.dp.toPx())

      // Aspect-aware vehicle target box (wider for side profiles, narrower for front/rear)
      val boxWFraction =
        when (slot) {
          CarAngleSlot.FRONT, CarAngleSlot.REAR -> 0.64f
          CarAngleSlot.LEFT, CarAngleSlot.RIGHT -> 0.86f
          else -> 0.78f
        }
      val boxHFraction =
        when (slot) {
          CarAngleSlot.FRONT, CarAngleSlot.REAR -> 0.34f
          CarAngleSlot.LEFT, CarAngleSlot.RIGHT -> 0.26f
          else -> 0.30f
        }

      val rectW = w * boxWFraction
      val rectH = h * boxHFraction
      val left = (w - rectW) / 2f
      val top = (h - rectH) / 2f

      drawRoundRect(
        color = cyan.copy(alpha = 0.85f),
        topLeft = Offset(left, top),
        size = Size(rectW, rectH),
        cornerRadius = CornerRadius(18.dp.toPx()),
        style =
          Stroke(
            width = 2.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f), 0f),
          ),
      )

      // Wheel ground horizon line
      val groundY = top + rectH * 0.90f
      drawLine(
        color = amber.copy(alpha = 0.8f),
        start = Offset(left - 20.dp.toPx(), groundY),
        end = Offset(left + rectW + 20.dp.toPx(), groundY),
        strokeWidth = 2.dp.toPx(),
      )

      // Center optical crosshair
      val cx = w / 2f
      val cy = h / 2f
      drawLine(cyan, Offset(cx - 16.dp.toPx(), cy), Offset(cx + 16.dp.toPx(), cy), strokeWidth = 1.5.dp.toPx())
      drawLine(cyan, Offset(cx, cy - 16.dp.toPx()), Offset(cx, cy + 16.dp.toPx()), strokeWidth = 1.5.dp.toPx())
    }

    // Top guidance banner & close button
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .statusBarsPadding()
          .padding(horizontal = 16.dp, vertical = 12.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
        modifier = Modifier.weight(1f).padding(end = 12.dp),
      ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
          Text(
            text = slot.fullLabel,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
          )
          Text(
            text = slot.guidanceHint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
      }

      Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
        shape = CircleShape,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
      ) {
        IconButton(onClick = onClose, modifier = Modifier.testTag("camera_close_btn")) {
          Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "Close camera",
            tint = MaterialTheme.colorScheme.onSurface,
          )
        }
      }
    }

    // Error / Permission Fallback Card
    if (!hasPermission || cameraError != null) {
      Surface(
        modifier = Modifier.align(Alignment.Center).padding(24.dp),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
      ) {
        Column(
          modifier = Modifier.padding(20.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Text(
            text = cameraError ?: "Camera access needed for guided capture",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!hasPermission) {
              OutlinedButton(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                Text("Grant Camera")
              }
            }
            Button(onClick = onPickFromGallery) {
              Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.size(6.dp))
              Text("Pick Photo")
            }
          }
        }
      }
    }

    // Bottom Shutter Bar
    Row(
      modifier =
        Modifier.align(Alignment.BottomCenter)
          .fillMaxWidth()
          .navigationBarsPadding()
          .padding(horizontal = 24.dp, vertical = 20.dp),
      horizontalArrangement = Arrangement.SpaceEvenly,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
        shape = CircleShape,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
      ) {
        IconButton(onClick = onPickFromGallery, modifier = Modifier.testTag("camera_gallery_btn")) {
          Icon(
            imageVector = Icons.Rounded.PhotoLibrary,
            contentDescription = "Choose from gallery",
            tint = MaterialTheme.colorScheme.onSurface,
          )
        }
      }

      Surface(
        onClick = {
          val capture = imageCapture ?: return@Surface
          val outFile = File(context.cacheDir, "cam_capture_${slot.degrees}.jpg")
          val outOpts = ImageCapture.OutputFileOptions.Builder(outFile).build()
          capture.takePicture(
            outOpts,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
              override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                onPhotoCaptured(Uri.fromFile(outFile))
              }

              override fun onError(exception: ImageCaptureException) {
                cameraError = exception.message ?: "Capture failed"
              }
            },
          )
        },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primary,
        border = BorderStroke(3.dp, Color.White),
        modifier = Modifier.size(72.dp).testTag("camera_shutter_btn"),
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
            imageVector = Icons.Rounded.CameraAlt,
            contentDescription = "Capture ${slot.shortLabel}",
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(30.dp),
          )
        }
      }

      Spacer(Modifier.size(48.dp))
    }
  }
}
