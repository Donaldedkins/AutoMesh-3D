package com.example.model

enum class ReconstructionEngineMode(val displayName: String, val badge: String) {
  CLOUD_HUNYUAN("Cloud AI (Hunyuan3D-2mv)", "CLOUD AI"),
  OFFLINE_VOXEL("Offline Voxel Hull", "OFFLINE"),
}

enum class ViewportShadingMode(val label: String) {
  PBR("PBR"),
  CLAY("Clay"),
  WIREFRAME("Wire"),
}

data class AppSettings(
  val spaceId: String = "tencent/Hunyuan3D-2mv",
  val hfToken: String = "",
  val defaultEngine: ReconstructionEngineMode = ReconstructionEngineMode.CLOUD_HUNYUAN,
  val autoCropEnabled: Boolean = true,
  val glareNormalizeEnabled: Boolean = true,
  val maxOfflineTriangles: Int = 15_000,
  val studioReflectivity: Float = 0.65f,
)

data class MeshData(
  val glbBytes: ByteArray,
  val gltfJson: String?,
  val triangleCount: Int,
  val vertexCount: Int,
  val sourceEngine: ReconstructionEngineMode,
  val generationTimeMs: Long,
  val modelName: String = "automesh_car",
) {
  val sizeKb: Int get() = (glbBytes.size / 1024).coerceAtLeast(1)
}

data class ReconstructionProgress(
  val isRunning: Boolean = false,
  val stage: String = "",
  val fraction: Float = 0f,
  val engine: ReconstructionEngineMode = ReconstructionEngineMode.CLOUD_HUNYUAN,
  val detail: String = "",
  val error: String? = null,
)
