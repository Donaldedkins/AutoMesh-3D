package com.example.ui

import android.app.Application
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ImagePreprocessor
import com.example.data.SettingsRepository
import com.example.engine.GlbExporter
import com.example.engine.GradioHunyuanClient
import com.example.engine.PwaPackageExporter
import com.example.engine.VoxelSpaceCarver
import com.example.model.AppSettings
import com.example.model.CapturedAngleImage
import com.example.model.CarAngleSlot
import com.example.model.MeshData
import com.example.model.ReconstructionEngineMode
import com.example.model.ReconstructionProgress
import com.example.model.ViewportShadingMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AutoMeshViewModel(application: Application) : AndroidViewModel(application) {

  private val settingsRepo = SettingsRepository(application)
  private val preprocessor = ImagePreprocessor(application)
  private val cloudClient = GradioHunyuanClient()
  private val offlineCarver = VoxelSpaceCarver(preprocessor)

  val settings: StateFlow<AppSettings> =
    settingsRepo.settingsFlow.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = AppSettings(),
    )

  private val _captures = MutableStateFlow<Map<CarAngleSlot, CapturedAngleImage>>(emptyMap())
  val captures: StateFlow<Map<CarAngleSlot, CapturedAngleImage>> = _captures.asStateFlow()

  private val _progress = MutableStateFlow(ReconstructionProgress())
  val progress: StateFlow<ReconstructionProgress> = _progress.asStateFlow()

  private val _generatedMesh = MutableStateFlow<MeshData?>(null)
  val generatedMesh: StateFlow<MeshData?> = _generatedMesh.asStateFlow()

  private val _meshVersion = MutableStateFlow(0)
  val meshVersion: StateFlow<Int> = _meshVersion.asStateFlow()

  private val _shadingMode = MutableStateFlow(ViewportShadingMode.PBR)
  val shadingMode: StateFlow<ViewportShadingMode> = _shadingMode.asStateFlow()

  private val _autoSpin = MutableStateFlow(false)
  val autoSpin: StateFlow<Boolean> = _autoSpin.asStateFlow()

  private val _processingSlot = MutableStateFlow<CarAngleSlot?>(null)
  val processingSlot: StateFlow<CarAngleSlot?> = _processingSlot.asStateFlow()

  private val _statusBanner = MutableStateFlow<String?>(null)
  val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

  private var pendingGlbBase64: String = ""
  private var reconstructionJob: Job? = null

  fun dismissBanner() {
    _statusBanner.value = null
  }

  fun onImageCapturedOrPicked(slot: CarAngleSlot, uri: Uri) {
    val cfg = settings.value
    viewModelScope.launch {
      _processingSlot.value = slot
      try {
        val processed =
          preprocessor.processAndSave(
            uri = uri,
            slot = slot,
            autoCrop = cfg.autoCropEnabled,
            glareNormalize = cfg.glareNormalizeEnabled,
          )
        _captures.value = _captures.value + (slot to processed)
        _statusBanner.value =
          "${slot.shortLabel} ready (${processed.width}x${processed.height}, ${processed.sizeKb} KB)"
      } catch (e: Exception) {
        _statusBanner.value = "Failed to process ${slot.shortLabel}: ${e.message}"
      } finally {
        _processingSlot.value = null
      }
    }
  }

  fun removeCapture(slot: CarAngleSlot) {
    preprocessor.deleteCapture(slot)
    _captures.value = _captures.value - slot
  }

  fun clearAllCaptures() {
    preprocessor.clearAllCaptures()
    _captures.value = emptyMap()
    _statusBanner.value = "Cleared all capture slots"
  }

  fun startReconstruction(engineOverride: ReconstructionEngineMode? = null) {
    val currentCaptures = _captures.value
    val missingRequired = CarAngleSlot.requiredSlots.filter { !currentCaptures.containsKey(it) }
    if (missingRequired.isNotEmpty()) {
      _statusBanner.value =
        "Capture required angles first: ${missingRequired.joinToString { it.shortLabel }}"
      return
    }

    val cfg = settings.value
    val activeEngine = engineOverride ?: cfg.defaultEngine
    val orderedCaptures = CarAngleSlot.entries.mapNotNull { currentCaptures[it] }

    reconstructionJob?.cancel()
    reconstructionJob =
      viewModelScope.launch {
        _progress.value =
          ReconstructionProgress(
            isRunning = true,
            stage = "Initializing ${activeEngine.badge}",
            fraction = 0.04f,
            engine = activeEngine,
            detail = "Preparing ${orderedCaptures.size} normalized views",
          )
        try {
          val mesh =
            when (activeEngine) {
              ReconstructionEngineMode.CLOUD_HUNYUAN ->
                cloudClient.reconstruct(
                  captures = orderedCaptures,
                  spaceId = cfg.spaceId,
                  hfToken = cfg.hfToken,
                  onProgress = { _progress.value = it },
                )
              ReconstructionEngineMode.OFFLINE_VOXEL ->
                offlineCarver.reconstruct(
                  captures = orderedCaptures,
                  maxTriangles = cfg.maxOfflineTriangles,
                  onProgress = { _progress.value = it },
                )
            }

          pendingGlbBase64 =
            withContext(Dispatchers.Default) {
              Base64.encodeToString(mesh.glbBytes, Base64.NO_WRAP)
            }
          _generatedMesh.value = mesh
          _meshVersion.value += 1
          _progress.value = ReconstructionProgress()
          _statusBanner.value =
            "Generated ${mesh.triangleCount} tris via ${mesh.sourceEngine.badge} in ${mesh.generationTimeMs / 1000.0}s"
        } catch (_: CancellationException) {
          _progress.value = ReconstructionProgress()
          _statusBanner.value = "Reconstruction cancelled"
        } catch (e: Exception) {
          _progress.value =
            ReconstructionProgress(
              isRunning = false,
              engine = activeEngine,
              error = e.message ?: "Reconstruction failed",
            )
        }
      }
  }

  fun cancelReconstruction() {
    cloudClient.cancel()
    reconstructionJob?.cancel()
    _progress.value = ReconstructionProgress()
  }

  fun dismissError() {
    _progress.value = ReconstructionProgress()
  }

  fun setShadingMode(mode: ViewportShadingMode) {
    _shadingMode.value = mode
  }

  fun toggleAutoSpin() {
    _autoSpin.value = !_autoSpin.value
  }

  fun setStudioReflectivity(value: Float) {
    viewModelScope.launch {
      settingsRepo.updateSettings { it.copy(studioReflectivity = value.coerceIn(0f, 1f)) }
    }
  }

  fun saveSettings(
    spaceId: String,
    hfToken: String,
    defaultEngine: ReconstructionEngineMode,
    autoCrop: Boolean,
    glareNormalize: Boolean,
    maxOfflineTris: Int,
  ) {
    viewModelScope.launch {
      settingsRepo.updateSettings {
        it.copy(
          spaceId = spaceId,
          hfToken = hfToken,
          defaultEngine = defaultEngine,
          autoCropEnabled = autoCrop,
          glareNormalizeEnabled = glareNormalize,
          maxOfflineTriangles = maxOfflineTris,
        )
      }
      _statusBanner.value = "Studio settings saved"
    }
  }

  fun getPendingGlbLength(): Int = pendingGlbBase64.length

  fun getPendingGlbChunk(offset: Int, length: Int): String {
    if (offset < 0 || offset >= pendingGlbBase64.length) return ""
    val end = (offset + length).coerceAtMost(pendingGlbBase64.length)
    return pendingGlbBase64.substring(offset, end)
  }

  fun exportGlbToUri(uri: Uri) {
    val mesh = _generatedMesh.value ?: return
    viewModelScope.launch {
      try {
        withContext(Dispatchers.IO) {
          getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
            out.write(mesh.glbBytes)
          } ?: throw IllegalStateException("Unable to open destination file")
        }
        _statusBanner.value = "Exported ${mesh.modelName}.glb (${mesh.sizeKb} KB)"
      } catch (e: Exception) {
        _statusBanner.value = "Export failed: ${e.message}"
      }
    }
  }

  fun exportGltfToUri(uri: Uri) {
    val mesh = _generatedMesh.value ?: return
    viewModelScope.launch {
      try {
        val jsonContent =
          mesh.gltfJson
            ?: buildGltfWrapperFromGlb(mesh.glbBytes)
            ?: throw IllegalStateException("glTF conversion unavailable for this Cloud mesh")
        withContext(Dispatchers.IO) {
          getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
            out.write(jsonContent.toByteArray(Charsets.UTF_8))
          } ?: throw IllegalStateException("Unable to open destination file")
        }
        _statusBanner.value = "Exported ${mesh.modelName}.gltf"
      } catch (e: Exception) {
        _statusBanner.value = "glTF export failed: ${e.message}"
      }
    }
  }

  fun exportPwaZipToUri(uri: Uri) {
    viewModelScope.launch {
      try {
        getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
          PwaPackageExporter.writePwaZip(getApplication(), out)
        } ?: throw IllegalStateException("Unable to open destination file")
        _statusBanner.value = "Exported PWABuilder-ready AutoMesh3D_PWA.zip"
      } catch (e: Exception) {
        _statusBanner.value = "PWA zip export failed: ${e.message}"
      }
    }
  }

  /**
   * Converts a Cloud AI binary GLB into a standalone embedded-buffer .gltf JSON file
   * by rewriting its BIN chunk into a base64 data URI.
   */
  private fun buildGltfWrapperFromGlb(glb: ByteArray): String? {
    if (glb.size < 20) return null
    val buf = java.nio.ByteBuffer.wrap(glb).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    if (buf.getInt() != 0x46546C67) return null
    buf.getInt(); buf.getInt()
    var jsonStr: String? = null
    var binBytes: ByteArray? = null
    while (buf.remaining() >= 8) {
      val len = buf.getInt()
      val type = buf.getInt()
      if (len < 0 || len > buf.remaining()) break
      val data = ByteArray(len)
      buf.get(data)
      if (type == 0x4E4F534A) jsonStr = String(data, Charsets.UTF_8)
      else if (type == 0x004E4942) binBytes = data
    }
    if (jsonStr == null || binBytes == null) return null
    return runCatching {
      val root = org.json.JSONObject(jsonStr)
      val buffers = root.optJSONArray("buffers")
      if (buffers != null && buffers.length() > 0) {
        val b64 = Base64.encodeToString(binBytes, Base64.NO_WRAP)
        buffers.getJSONObject(0).put("uri", "data:application/octet-stream;base64,$b64")
      }
      root.toString()
    }.getOrNull()
  }
}
