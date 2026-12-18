package com.example.ui.components

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.LensBlur
import androidx.compose.material.icons.rounded.Tonality
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.model.MeshData
import com.example.model.ViewportShadingMode
import java.text.NumberFormat
import java.util.Locale

private class GlbAndroidBridge(
  private val getLength: () -> Int,
  private val getChunk: (Int, Int) -> String,
) {
  @JavascriptInterface fun getGlbLength(): Int = getLength()

  @JavascriptInterface fun getGlbBase64Chunk(offset: Int, length: Int): String = getChunk(offset, length)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun StudioViewport(
  mesh: MeshData?,
  meshVersion: Int,
  shadingMode: ViewportShadingMode,
  reflectivity: Float,
  autoSpin: Boolean,
  getGlbLength: () -> Int,
  getGlbChunk: (Int, Int) -> String,
  onShadingModeChange: (ViewportShadingMode) -> Unit,
  onReflectivityChange: (Float) -> Unit,
  onToggleAutoSpin: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var webViewRef by remember { mutableStateOf<WebView?>(null) }
  var pageLoaded by remember { mutableStateOf(false) }

  LaunchedEffect(pageLoaded, meshVersion) {
    if (pageLoaded && meshVersion > 0) {
      webViewRef?.evaluateJavascript("window.loadPendingGlbFromBridge();", null)
    }
  }

  LaunchedEffect(pageLoaded, shadingMode) {
    if (pageLoaded) {
      webViewRef?.evaluateJavascript("window.setShadingMode(${shadingMode.ordinal});", null)
    }
  }

  LaunchedEffect(pageLoaded, reflectivity) {
    if (pageLoaded) {
      webViewRef?.evaluateJavascript("window.setReflectivity($reflectivity);", null)
    }
  }

  LaunchedEffect(pageLoaded, autoSpin) {
    if (pageLoaded) {
      webViewRef?.evaluateJavascript("window.setAutoSpin($autoSpin);", null)
    }
  }

  Box(modifier = modifier.fillMaxSize()) {
    AndroidView(
      factory = { context ->
        WebView(context).apply {
          setBackgroundColor(AndroidColor.TRANSPARENT)
          settings.javaScriptEnabled = true
          settings.domStorageEnabled = true
          settings.allowFileAccess = true
          settings.cacheMode = WebSettings.LOAD_NO_CACHE
          addJavascriptInterface(GlbAndroidBridge(getGlbLength, getGlbChunk), "AutoMeshBridge")
          webViewClient =
            object : WebViewClient() {
              override fun onPageFinished(view: WebView?, url: String?) {
                pageLoaded = true
              }
            }
          loadUrl("file:///android_asset/pwa/viewer.html")
          webViewRef = this
        }
      },
      modifier = Modifier.fillMaxSize().testTag("studio_webgl_viewport"),
    )

    // Top-left Poly Counter & Engine Telemetry HUD
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.84f),
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          val formattedTris =
            NumberFormat.getNumberInstance(Locale.US).format(mesh?.triangleCount ?: 0)
          Text(
            text = if (mesh != null) "$formattedTris TRIS" else "STUDIO READY",
            style = MaterialTheme.typography.labelMedium,
            color =
              if (mesh != null) MaterialTheme.colorScheme.primary
              else MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (mesh != null) {
            Text(
              text = "• ${mesh.sizeKb} KB • ${mesh.sourceEngine.badge}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.tertiary,
            )
          }
        }
      }

      // Camera Quick Controls (Auto-Spin + Reset Orbit)
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(
          color =
            if (autoSpin) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f)
            else MaterialTheme.colorScheme.surface.copy(alpha = 0.84f),
          shape = RoundedCornerShape(14.dp),
          border =
            BorderStroke(
              1.dp,
              if (autoSpin) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            ),
        ) {
          IconButton(
            onClick = onToggleAutoSpin,
            modifier = Modifier.testTag("toggle_autospin_btn"),
          ) {
            Icon(
              imageVector = Icons.Outlined.RotateRight,
              contentDescription = "Toggle turntable auto-spin",
              tint =
                if (autoSpin) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.size(20.dp),
            )
          }
        }

        Surface(
          color = MaterialTheme.colorScheme.surface.copy(alpha = 0.84f),
          shape = RoundedCornerShape(14.dp),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
          IconButton(
            onClick = { webViewRef?.evaluateJavascript("window.resetCamera();", null) },
            modifier = Modifier.testTag("reset_camera_btn"),
          ) {
            Icon(
              imageVector = Icons.Outlined.CenterFocusWeak,
              contentDescription = "Reset 3D camera view",
              tint = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.size(20.dp),
            )
          }
        }
      }
    }

    // Center empty hint when no model generated yet
    if (mesh == null) {
      Surface(
        modifier = Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
      ) {
        Column(
          modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.DirectionsCar,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(32.dp),
          )
          Text(
            text = "Turntable Ready",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = "Capture 4 required views (0°, 90°, 180°, 270°) below to build a PBR car mesh.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    // Bottom Viewport Controls: Shading Mode Pills + Studio Reflectivity Slider
    Column(
      modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        // PBR / Clay / Wire Toggle Pills
        Surface(
          color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
          shape = RoundedCornerShape(14.dp),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
          Row(modifier = Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ViewportShadingMode.entries.forEach { mode ->
              val selected = mode == shadingMode
              val icon =
                when (mode) {
                  ViewportShadingMode.PBR -> Icons.Rounded.LensBlur
                  ViewportShadingMode.CLAY -> Icons.Rounded.Tonality
                  ViewportShadingMode.WIREFRAME -> Icons.Rounded.GridOn
                }
              Surface(
                onClick = { onShadingModeChange(mode) },
                color =
                  if (selected) MaterialTheme.colorScheme.primary
                  else Color.Transparent,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.testTag("shading_${mode.name.lowercase()}_btn"),
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Icon(
                    imageVector = icon,
                    contentDescription = mode.label,
                    tint =
                      if (selected) MaterialTheme.colorScheme.onPrimary
                      else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                  )
                  Spacer(Modifier.width(4.dp))
                  Text(
                    text = mode.label,
                    style = MaterialTheme.typography.labelMedium,
                    color =
                      if (selected) MaterialTheme.colorScheme.onPrimary
                      else MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
          }
        }

        // Studio Reflectivity Slider Card
        if (shadingMode == ViewportShadingMode.PBR) {
          Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.weight(1f).padding(start = 8.dp),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "REFL",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
              )
              Slider(
                value = reflectivity,
                onValueChange = onReflectivityChange,
                valueRange = 0f..1f,
                colors =
                  SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = MaterialTheme.colorScheme.outline,
                  ),
                modifier = Modifier.weight(1f).padding(start = 6.dp).testTag("reflectivity_slider"),
              )
            }
          }
        }
      }
    }
  }
}
