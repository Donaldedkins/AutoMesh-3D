package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.model.AppSettings
import com.example.model.CapturedAngleImage
import com.example.model.CarAngleSlot
import com.example.model.MeshData
import com.example.model.ReconstructionEngineMode
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SlotCaptureSheet(
  slot: CarAngleSlot,
  captured: CapturedAngleImage?,
  onLaunchCamera: () -> Unit,
  onPickGallery: () -> Unit,
  onClearSlot: () -> Unit,
  onDismiss: () -> Unit,
) {
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor = MaterialTheme.colorScheme.surface,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = slot.fullLabel,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = if (slot.isRequired) "Required orthogonal view • ${slot.guidanceHint}"
            else "Optional diagonal view • ${slot.guidanceHint}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (captured != null) {
          IconButton(onClick = {
            onClearSlot()
            onDismiss()
          }) {
            Icon(
              imageVector = Icons.Outlined.DeleteOutline,
              contentDescription = "Clear slot",
              tint = MaterialTheme.colorScheme.error,
            )
          }
        }
      }

      if (captured != null) {
        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.surfaceContainer,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AsyncImage(
              model = File(captured.filePath),
              contentDescription = slot.fullLabel,
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(12.dp)),
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = "${captured.width}x${captured.height}px • ${captured.sizeKb} KB",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
              )
              Text(
                text = "Luma ${captured.meanLuma} • Glare -${captured.glareReducedPercent}%",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary,
              )
            }
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Button(
          onClick = {
            onDismiss()
            onLaunchCamera()
          },
          modifier = Modifier.weight(1f).height(52.dp).testTag("slot_camera_btn"),
        ) {
          Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text("Guided Camera")
        }

        OutlinedButton(
          onClick = {
            onDismiss()
            onPickGallery()
          },
          modifier = Modifier.weight(1f).height(52.dp).testTag("slot_gallery_btn"),
        ) {
          Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text("Gallery")
        }
      }
      Spacer(Modifier.height(12.dp))
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBottomSheet(
  settings: AppSettings,
  onSave: (
    spaceId: String,
    hfToken: String,
    defaultEngine: ReconstructionEngineMode,
    autoCrop: Boolean,
    glareNormalize: Boolean,
    maxOfflineTris: Int,
  ) -> Unit,
  onDismiss: () -> Unit,
) {
  var spaceId by remember(settings) { mutableStateOf(settings.spaceId) }
  var hfToken by remember(settings) { mutableStateOf(settings.hfToken) }
  var showToken by remember { mutableStateOf(false) }
  var engine by remember(settings) { mutableStateOf(settings.defaultEngine) }
  var autoCrop by remember(settings) { mutableStateOf(settings.autoCropEnabled) }
  var glareNormalize by remember(settings) { mutableStateOf(settings.glareNormalizeEnabled) }
  var maxTris by remember(settings) { mutableFloatStateOf(settings.maxOfflineTriangles.toFloat()) }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor = MaterialTheme.colorScheme.surface,
  ) {
    Column(
      modifier =
        Modifier.fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .navigationBarsPadding()
          .padding(horizontal = 20.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Text(
        text = "Engine & Memory Settings",
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onSurface,
      )

      Text(
        text = "Default Reconstruction Engine",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ReconstructionEngineMode.entries.forEach { mode ->
          val selected = mode == engine
          Surface(
            onClick = { engine = mode },
            color =
              if (selected) MaterialTheme.colorScheme.primaryContainer
              else MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(14.dp),
            border =
              BorderStroke(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
              ),
            modifier = Modifier.weight(1f).testTag("engine_option_${mode.name.lowercase()}"),
          ) {
            Column(
              modifier = Modifier.padding(12.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Icon(
                imageVector =
                  if (mode == ReconstructionEngineMode.CLOUD_HUNYUAN) Icons.Rounded.CloudQueue
                  else Icons.Rounded.Memory,
                contentDescription = null,
                tint =
                  if (selected) MaterialTheme.colorScheme.primary
                  else MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Text(
                text = mode.badge,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Text(
                text =
                  if (mode == ReconstructionEngineMode.CLOUD_HUNYUAN) "Hunyuan3D-2mv"
                  else "Voxel Hull <=15K",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }

      OutlinedTextField(
        value = spaceId,
        onValueChange = { spaceId = it },
        label = { Text("Gradio Space ID or URL") },
        placeholder = { Text("tencent/Hunyuan3D-2mv") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("settings_space_id_input"),
      )

      OutlinedTextField(
        value = hfToken,
        onValueChange = { hfToken = it },
        label = { Text("Hugging Face Token (Optional)") },
        placeholder = { Text("hf_...") },
        singleLine = true,
        visualTransformation =
          if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
          IconButton(onClick = { showToken = !showToken }) {
            Icon(
              imageVector = if (showToken) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
              contentDescription = "Toggle token visibility",
            )
          }
        },
        modifier = Modifier.fillMaxWidth().testTag("settings_hf_token_input"),
      )

      Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
              Text("Auto-Crop Subject", style = MaterialTheme.typography.titleSmall)
              Text(
                "Centers vehicle & trims excess floor/sky within 1024px JPEG 0.85 cap",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(checked = autoCrop, onCheckedChange = { autoCrop = it })
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
              Text("Glare & Exposure Normalization", style = MaterialTheme.typography.titleSmall)
              Text(
                "Tames glossy paint/glass highlights & lifts dark wheel-well shadows",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(checked = glareNormalize, onCheckedChange = { glareNormalize = it })
          }

          Column {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text("Offline Triangle Budget", style = MaterialTheme.typography.titleSmall)
              Text(
                text = "${maxTris.roundToInt()} TRIS",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
              )
            }
            Slider(
              value = maxTris,
              onValueChange = { maxTris = it },
              valueRange = 4_000f..15_000f,
              steps = 10,
            )
          }
        }
      }

      Button(
        onClick = {
          onSave(
            spaceId,
            hfToken,
            engine,
            autoCrop,
            glareNormalize,
            maxTris.roundToInt().coerceIn(4_000, 15_000),
          )
          onDismiss()
        },
        modifier = Modifier.fillMaxWidth().height(52.dp).testTag("settings_save_btn"),
      ) {
        Text("Save Studio Settings")
      }
      Spacer(Modifier.height(10.dp))
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportBottomSheet(
  mesh: MeshData?,
  onExportGlb: () -> Unit,
  onExportGltf: () -> Unit,
  onExportPwaZip: () -> Unit,
  onDismiss: () -> Unit,
) {
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor = MaterialTheme.colorScheme.surface,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text(
        text = "Export 3D Asset & PWA",
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onSurface,
      )

      if (mesh != null) {
        Surface(
          color = MaterialTheme.colorScheme.surfaceContainer,
          shape = RoundedCornerShape(14.dp),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column {
              Text(
                text = "${mesh.modelName}.glb",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
              )
              Text(
                text = "${mesh.triangleCount} triangles • ${mesh.vertexCount} vertices • ${mesh.sizeKb} KB",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Icon(Icons.Rounded.ViewInAr, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
          }
        }
      } else {
        Text(
          text = "Generate a 3D car mesh first to unlock .glb and .gltf downloads.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      Button(
        onClick = {
          onDismiss()
          onExportGlb()
        },
        enabled = mesh != null,
        modifier = Modifier.fillMaxWidth().height(52.dp).testTag("export_glb_btn"),
      ) {
        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Download Binary .GLB")
      }

      OutlinedButton(
        onClick = {
          onDismiss()
          onExportGltf()
        },
        enabled = mesh != null,
        modifier = Modifier.fillMaxWidth().height(52.dp).testTag("export_gltf_btn"),
      ) {
        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Download Embedded .glTF")
      }

      OutlinedButton(
        onClick = {
          onDismiss()
          onExportPwaZip()
        },
        modifier = Modifier.fillMaxWidth().height(52.dp).testTag("export_pwa_zip_btn"),
      ) {
        Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Export PWABuilder Bundle (.zip)")
      }
      Spacer(Modifier.height(10.dp))
    }
  }
}
