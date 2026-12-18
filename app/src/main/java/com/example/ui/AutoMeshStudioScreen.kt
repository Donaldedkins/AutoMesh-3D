package com.example.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.model.CapturedAngleImage
import com.example.model.CarAngleSlot
import com.example.model.ReconstructionEngineMode
import com.example.ui.components.CameraCaptureOverlay
import com.example.ui.components.ExportBottomSheet
import com.example.ui.components.SettingsBottomSheet
import com.example.ui.components.SlotCaptureSheet
import com.example.ui.components.StudioViewport
import java.io.File

@Composable
fun AutoMeshStudioScreen(vm: AutoMeshViewModel = viewModel()) {
  val settings by vm.settings.collectAsStateWithLifecycle()
  val captures by vm.captures.collectAsStateWithLifecycle()
  val progress by vm.progress.collectAsStateWithLifecycle()
  val generatedMesh by vm.generatedMesh.collectAsStateWithLifecycle()
  val meshVersion by vm.meshVersion.collectAsStateWithLifecycle()
  val shadingMode by vm.shadingMode.collectAsStateWithLifecycle()
  val autoSpin by vm.autoSpin.collectAsStateWithLifecycle()
  val processingSlot by vm.processingSlot.collectAsStateWithLifecycle()
  val statusBanner by vm.statusBanner.collectAsStateWithLifecycle()

  var activeSlotSheet by remember { mutableStateOf<CarAngleSlot?>(null) }
  var activeCameraSlot by remember { mutableStateOf<CarAngleSlot?>(null) }
  var pendingGallerySlot by remember { mutableStateOf<CarAngleSlot?>(null) }
  var showSettingsSheet by remember { mutableStateOf(false) }
  var showExportSheet by remember { mutableStateOf(false) }

  val snackbarHostState = remember { SnackbarHostState() }
  LaunchedEffect(statusBanner) {
    val msg = statusBanner
    if (!msg.isNullOrBlank()) {
      snackbarHostState.showSnackbar(msg)
      vm.dismissBanner()
    }
  }

  val galleryLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
      val slot = pendingGallerySlot
      pendingGallerySlot = null
      if (uri != null && slot != null) {
        vm.onImageCapturedOrPicked(slot, uri)
      }
    }

  val glbExportLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("model/gltf-binary")) { uri ->
      if (uri != null) vm.exportGlbToUri(uri)
    }

  val gltfExportLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("model/gltf+json")) { uri ->
      if (uri != null) vm.exportGltfToUri(uri)
    }

  val pwaZipExportLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
      if (uri != null) vm.exportPwaZipToUri(uri)
    }

  val requiredCapturedCount = CarAngleSlot.requiredSlots.count { captures.containsKey(it) }
  val readyToBuild = requiredCapturedCount == CarAngleSlot.requiredSlots.size && !progress.isRunning

  Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    Scaffold(
      containerColor = MaterialTheme.colorScheme.background,
      contentWindowInsets = WindowInsets(0, 0, 0, 0),
      snackbarHost = { SnackbarHost(snackbarHostState) },
      topBar = {
        StudioTopBar(
          engine = settings.defaultEngine,
          hasMesh = generatedMesh != null,
          onOpenSettings = { showSettingsSheet = true },
          onOpenExport = { showExportSheet = true },
        )
      },
    ) { innerPadding ->
      Column(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
      ) {
        // 3D Studio Viewport Hero
        Box(
          modifier =
            Modifier.weight(1f)
              .fillMaxWidth()
              .background(
                Brush.verticalGradient(
                  listOf(
                    MaterialTheme.colorScheme.background,
                    MaterialTheme.colorScheme.surface,
                  )
                )
              )
        ) {
          StudioViewport(
            mesh = generatedMesh,
            meshVersion = meshVersion,
            shadingMode = shadingMode,
            reflectivity = settings.studioReflectivity,
            autoSpin = autoSpin,
            getGlbLength = vm::getPendingGlbLength,
            getGlbChunk = vm::getPendingGlbChunk,
            onShadingModeChange = vm::setShadingMode,
            onReflectivityChange = vm::setStudioReflectivity,
            onToggleAutoSpin = vm::toggleAutoSpin,
          )
        }

        // Bottom Sheet Control Dock (8-Angle Capture Deck + Dual Engine CTA)
        Surface(
          color = MaterialTheme.colorScheme.surface,
          shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          tonalElevation = 4.dp,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier =
              Modifier.fillMaxWidth()
                .widthIn(max = 640.dp)
                .align(Alignment.CenterHorizontally)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            // Handle + Status Row
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column {
                Text(
                  text = "8-Angle Car Capture",
                  style = MaterialTheme.typography.titleMedium,
                  color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                  text = "$requiredCapturedCount/4 required • ${captures.size}/8 total • 1024px JPEG",
                  style = MaterialTheme.typography.labelMedium,
                  color =
                    if (readyToBuild) MaterialTheme.colorScheme.tertiary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }

              if (captures.isNotEmpty()) {
                IconButton(
                  onClick = vm::clearAllCaptures,
                  modifier = Modifier.testTag("clear_captures_btn"),
                ) {
                  Icon(
                    imageVector = Icons.Outlined.DeleteSweep,
                    contentDescription = "Clear all captures",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }

            // 8 Guided Capture Slots in 2x4 Grid
            val topRow = CarAngleSlot.entries.take(4)
            val bottomRow = CarAngleSlot.entries.drop(4)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                topRow.forEach { slot ->
                  AngleSlotCard(
                    slot = slot,
                    captured = captures[slot],
                    isProcessing = processingSlot == slot,
                    onClick = { activeSlotSheet = slot },
                    modifier = Modifier.weight(1f),
                  )
                }
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                bottomRow.forEach { slot ->
                  AngleSlotCard(
                    slot = slot,
                    captured = captures[slot],
                    isProcessing = processingSlot == slot,
                    onClick = { activeSlotSheet = slot },
                    modifier = Modifier.weight(1f),
                  )
                }
              }
            }

            // Dual Reconstruction CTA Bar
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Button(
                onClick = { vm.startReconstruction() },
                enabled = readyToBuild,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f).height(52.dp).testTag("generate_mesh_btn"),
              ) {
                Icon(
                  imageVector =
                    if (settings.defaultEngine == ReconstructionEngineMode.CLOUD_HUNYUAN)
                      Icons.Rounded.AutoAwesome
                    else Icons.Rounded.Memory,
                  contentDescription = null,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                  text =
                    if (settings.defaultEngine == ReconstructionEngineMode.CLOUD_HUNYUAN)
                      "Generate (Cloud AI)"
                    else "Generate (Offline)",
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }

              OutlinedButton(
                onClick = { vm.startReconstruction(ReconstructionEngineMode.OFFLINE_VOXEL) },
                enabled = readyToBuild,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.height(52.dp).testTag("offline_fallback_btn"),
              ) {
                Icon(
                  imageVector = Icons.Rounded.Memory,
                  contentDescription = "Run offline voxel engine",
                  modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Voxel")
              }
            }
          }
        }
      }
    }

    // Live Reconstruction Progress Overlay
    AnimatedVisibility(visible = progress.isRunning) {
      Box(
        modifier =
          Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.82f)),
        contentAlignment = Alignment.Center,
      ) {
        Surface(
          shape = RoundedCornerShape(22.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
          modifier = Modifier.padding(24.dp).fillMaxWidth().widthIn(max = 420.dp),
        ) {
          Column(
            modifier = Modifier.padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = progress.engine.displayName,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
              )
              Text(
                text = "${(progress.fraction * 100).toInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
              )
            }
            Text(
              text = progress.stage,
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onSurface,
            )
            LinearProgressIndicator(
              progress = { progress.fraction.coerceIn(0f, 1f) },
              modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
            )
            if (progress.detail.isNotBlank()) {
              Text(
                text = progress.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            OutlinedButton(
              onClick = vm::cancelReconstruction,
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("cancel_reconstruction_btn"),
            ) {
              Text("Cancel")
            }
          }
        }
      }
    }

    // Cloud Error + One-Tap Offline Fallback Overlay
    val errorMsg = progress.error
    if (!progress.isRunning && errorMsg != null) {
      Box(
        modifier =
          Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.82f)),
        contentAlignment = Alignment.Center,
      ) {
        Surface(
          shape = RoundedCornerShape(22.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
          modifier = Modifier.padding(24.dp).fillMaxWidth().widthIn(max = 420.dp),
        ) {
          Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Text(
              text = "${progress.engine.badge} Issue",
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.error,
            )
            Text(
              text = errorMsg,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              TextButton(
                onClick = vm::dismissError,
                modifier = Modifier.height(48.dp),
              ) {
                Text("Dismiss")
              }
              Button(
                onClick = {
                  vm.dismissError()
                  vm.startReconstruction(ReconstructionEngineMode.OFFLINE_VOXEL)
                },
                modifier = Modifier.weight(1f).height(48.dp).testTag("error_use_offline_btn"),
              ) {
                Text("Use Offline Voxel")
              }
            }
          }
        }
      }
    }

    // Guided CameraX Overlay
    val camSlot = activeCameraSlot
    if (camSlot != null) {
      CameraCaptureOverlay(
        slot = camSlot,
        onPhotoCaptured = { uri ->
          activeCameraSlot = null
          vm.onImageCapturedOrPicked(camSlot, uri)
        },
        onPickFromGallery = {
          activeCameraSlot = null
          pendingGallerySlot = camSlot
          galleryLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
          )
        },
        onClose = { activeCameraSlot = null },
      )
    }
  }

  // Slot Action Bottom Sheet
  val slotForSheet = activeSlotSheet
  if (slotForSheet != null) {
    SlotCaptureSheet(
      slot = slotForSheet,
      captured = captures[slotForSheet],
      onLaunchCamera = { activeCameraSlot = slotForSheet },
      onPickGallery = {
        pendingGallerySlot = slotForSheet
        galleryLauncher.launch(
          PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
      },
      onClearSlot = { vm.removeCapture(slotForSheet) },
      onDismiss = { activeSlotSheet = null },
    )
  }

  // Settings Bottom Sheet
  if (showSettingsSheet) {
    SettingsBottomSheet(
      settings = settings,
      onSave = vm::saveSettings,
      onDismiss = { showSettingsSheet = false },
    )
  }

  // Export Bottom Sheet
  if (showExportSheet) {
    ExportBottomSheet(
      mesh = generatedMesh,
      onExportGlb = {
        val name = generatedMesh?.modelName ?: "automesh_car"
        glbExportLauncher.launch("$name.glb")
      },
      onExportGltf = {
        val name = generatedMesh?.modelName ?: "automesh_car"
        gltfExportLauncher.launch("$name.gltf")
      },
      onExportPwaZip = { pwaZipExportLauncher.launch("AutoMesh3D_PWA_PWABuilder.zip") },
      onDismiss = { showExportSheet = false },
    )
  }
}

@Composable
private fun StudioTopBar(
  engine: ReconstructionEngineMode,
  hasMesh: Boolean,
  onOpenSettings: () -> Unit,
  onOpenExport: () -> Unit,
) {
  Surface(
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
  ) {
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .statusBarsPadding()
          .padding(horizontal = 16.dp, vertical = 10.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column {
        Text(
          text = "AutoMesh 3D",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector =
              if (engine == ReconstructionEngineMode.CLOUD_HUNYUAN) Icons.Rounded.CloudQueue
              else Icons.Rounded.Memory,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(13.dp),
          )
          Text(
            text = "${engine.badge} • 4GB SAFE",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        IconButton(
          onClick = onOpenSettings,
          modifier = Modifier.testTag("open_settings_btn"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Settings,
            contentDescription = "Engine settings",
            tint = MaterialTheme.colorScheme.onSurface,
          )
        }
        IconButton(
          onClick = onOpenExport,
          modifier = Modifier.testTag("open_export_btn"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Download,
            contentDescription = "Export 3D model or PWA",
            tint =
              if (hasMesh) MaterialTheme.colorScheme.primary
              else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@Composable
private fun AngleSlotCard(
  slot: CarAngleSlot,
  captured: CapturedAngleImage?,
  isProcessing: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val borderColor =
    when {
      captured != null -> MaterialTheme.colorScheme.tertiary
      slot.isRequired -> MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
      else -> MaterialTheme.colorScheme.outline
    }

  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainer,
    border = BorderStroke(if (captured != null) 1.5.dp else 1.dp, borderColor),
    modifier = modifier.height(64.dp).testTag("slot_${slot.degrees}_btn"),
  ) {
    Box(modifier = Modifier.fillMaxSize()) {
      if (captured != null) {
        AsyncImage(
          model = File(captured.filePath),
          contentDescription = slot.fullLabel,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
        Box(
          modifier =
            Modifier.fillMaxSize()
              .background(MaterialTheme.colorScheme.background.copy(alpha = 0.35f))
        )
      }

      Column(
        modifier = Modifier.fillMaxSize().padding(6.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.Start,
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Surface(
            color = MaterialTheme.colorScheme.background.copy(alpha = 0.78f),
            shape = RoundedCornerShape(6.dp),
          ) {
            Text(
              text = "${slot.degrees}°",
              style = MaterialTheme.typography.labelSmall,
              color =
                if (captured != null) MaterialTheme.colorScheme.tertiary
                else if (slot.isRequired) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
          }

          if (isProcessing) {
            CircularProgressIndicator(
              modifier = Modifier.size(14.dp),
              strokeWidth = 2.dp,
              color = MaterialTheme.colorScheme.primary,
            )
          } else if (captured != null) {
            Icon(
              imageVector = Icons.Rounded.CheckCircle,
              contentDescription = "Captured",
              tint = MaterialTheme.colorScheme.tertiary,
              modifier = Modifier.size(15.dp).background(MaterialTheme.colorScheme.background, CircleShape),
            )
          } else {
            Icon(
              imageVector = Icons.Rounded.AddAPhoto,
              contentDescription = null,
              tint =
                if (slot.isRequired) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(14.dp),
            )
          }
        }

        Text(
          text =
            when {
              captured != null -> "${captured.sizeKb}K"
              slot.isRequired -> "REQ"
              else -> "OPT"
            },
          style = MaterialTheme.typography.labelSmall,
          color =
            if (captured != null) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
      }
    }
  }
}
