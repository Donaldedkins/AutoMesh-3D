package com.example.engine

import android.util.Log
import com.example.model.CapturedAngleImage
import com.example.model.CarAngleSlot
import com.example.model.MeshData
import com.example.model.ReconstructionEngineMode
import com.example.model.ReconstructionProgress
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Cloud AI client compatible with Hugging Face Gradio Spaces (tencent/Hunyuan3D-2mv).
 * Supports editable Space ID, optional HF token, live SSE progress streaming, and instant cancel.
 */
class GradioHunyuanClient {

  companion object {
    private const val TAG = "GradioHunyuanClient"
  }

  private val client =
    OkHttpClient.Builder()
      .connectTimeout(25, TimeUnit.SECONDS)
      .readTimeout(120, TimeUnit.SECONDS)
      .writeTimeout(60, TimeUnit.SECONDS)
      .build()

  private val activeCall = AtomicReference<Call?>(null)

  fun cancel() {
    activeCall.getAndSet(null)?.cancel()
  }

  suspend fun reconstruct(
    captures: List<CapturedAngleImage>,
    spaceId: String,
    hfToken: String,
    onProgress: (ReconstructionProgress) -> Unit,
  ): MeshData =
    withContext(Dispatchers.IO) {
      val startTime = System.currentTimeMillis()
      val baseUrl = resolveSpaceBaseUrl(spaceId)
      val token = hfToken.trim()

      onProgress(
        ReconstructionProgress(
          isRunning = true,
          stage = "Connecting to $spaceId",
          fraction = 0.08f,
          engine = ReconstructionEngineMode.CLOUD_HUNYUAN,
          detail = "Resolving Gradio multi-view endpoint",
        )
      )

      // Map required 4 orthogonal views (Front 0, Left 90, Rear 180, Right 270)
      val front = captures.firstOrNull { it.slot == CarAngleSlot.FRONT } ?: captures.first()
      val left = captures.firstOrNull { it.slot == CarAngleSlot.LEFT } ?: captures.getOrElse(1) { front }
      val back = captures.firstOrNull { it.slot == CarAngleSlot.REAR } ?: captures.getOrElse(2) { front }
      val right = captures.firstOrNull { it.slot == CarAngleSlot.RIGHT } ?: captures.getOrElse(3) { front }

      val orderedFiles = listOf(front, back, left, right)
      val uploadedPaths = mutableListOf<String>()

      for ((i, cap) in orderedFiles.withIndex()) {
        ensureActive()
        onProgress(
          ReconstructionProgress(
            isRunning = true,
            stage = "Uploading ${cap.slot.shortLabel}",
            fraction = 0.14f + 0.18f * ((i + 1f) / orderedFiles.size),
            engine = ReconstructionEngineMode.CLOUD_HUNYUAN,
            detail = "${cap.sizeKb} KB (${cap.width}x${cap.height})",
          )
        )
        val remotePath = uploadFile(baseUrl, File(cap.filePath), token)
        uploadedPaths.add(remotePath)
      }

      ensureActive()
      onProgress(
        ReconstructionProgress(
          isRunning = true,
          stage = "Submitting multi-view job",
          fraction = 0.36f,
          engine = ReconstructionEngineMode.CLOUD_HUNYUAN,
          detail = "Queueing Hunyuan3D-2mv shape & texture synthesis",
        )
      )

      // Inspect /gradio_api/info to pick best matching endpoint or default to generation_all
      val endpointName = discoverEndpoint(baseUrl, token)
      val eventId = submitCall(baseUrl, endpointName, uploadedPaths, token)

      ensureActive()
      val glbUrl =
        streamSseUntilComplete(
          baseUrl = baseUrl,
          endpointName = endpointName,
          eventId = eventId,
          token = token,
          onProgress = onProgress,
        )

      ensureActive()
      onProgress(
        ReconstructionProgress(
          isRunning = true,
          stage = "Downloading textured GLB",
          fraction = 0.90f,
          engine = ReconstructionEngineMode.CLOUD_HUNYUAN,
          detail = "Fetching 3D mesh from $spaceId",
        )
      )

      val fullDownloadUrl =
        when {
          glbUrl.startsWith("http://") || glbUrl.startsWith("https://") -> glbUrl
          glbUrl.startsWith("/") -> "$baseUrl$glbUrl"
          else -> "$baseUrl/gradio_api/file=$glbUrl"
        }

      val glbBytes = downloadBytes(fullDownloadUrl, token)
      val stats = GlbExporter.inspectGlbStats(glbBytes)

      MeshData(
        glbBytes = glbBytes,
        gltfJson = null,
        triangleCount = stats.triangleCount,
        vertexCount = stats.vertexCount,
        sourceEngine = ReconstructionEngineMode.CLOUD_HUNYUAN,
        generationTimeMs = System.currentTimeMillis() - startTime,
        modelName = "hunyuan3d_car",
      )
    }

  private fun resolveSpaceBaseUrl(spaceId: String): String {
    val clean = spaceId.trim().removeSuffix("/")
    if (clean.startsWith("http://") || clean.startsWith("https://")) return clean
    val slug = clean.lowercase().replace("/", "-").replace("_", "-").replace(".", "-")
    return "https://$slug.hf.space"
  }

  private fun Request.Builder.applyAuth(token: String): Request.Builder {
    if (token.isNotBlank()) header("Authorization", "Bearer $token")
    return this
  }

  private fun uploadFile(baseUrl: String, file: File, token: String): String {
    val body =
      MultipartBody.Builder()
        .setType(MultipartBody.FORM)
        .addFormDataPart("files", file.name, file.asRequestBody("image/jpeg".toMediaType()))
        .build()

    val urls = listOf("$baseUrl/gradio_api/upload", "$baseUrl/upload")
    var lastErr: Exception? = null
    for (url in urls) {
      val req = Request.Builder().url(url).applyAuth(token).post(body).build()
      val call = client.newCall(req)
      activeCall.set(call)
      try {
        call.execute().use { resp ->
          if (resp.isSuccessful) {
            val raw = resp.body?.string() ?: "[]"
            val arr = JSONArray(raw)
            if (arr.length() > 0) return arr.getString(0)
          } else {
            lastErr = IllegalStateException("Upload failed (HTTP ${resp.code}) on $url")
          }
        }
      } catch (e: Exception) {
        lastErr = e
      } finally {
        activeCall.compareAndSet(call, null)
      }
    }
    throw lastErr ?: IllegalStateException("Failed to upload image to Gradio Space")
  }

  private fun discoverEndpoint(baseUrl: String, token: String): String {
    val infoUrls = listOf("$baseUrl/gradio_api/info", "$baseUrl/info")
    for (url in infoUrls) {
      val req = Request.Builder().url(url).applyAuth(token).get().build()
      val call = client.newCall(req)
      activeCall.set(call)
      try {
        call.execute().use { resp ->
          if (!resp.isSuccessful) continue
          val body = resp.body?.string() ?: continue
          val json = JSONObject(body)
          val named = json.optJSONObject("named_endpoints") ?: continue
          val candidates = listOf("/generation_all", "generation_all", "/shape_generation", "shape_generation", "/predict")
          for (c in candidates) {
            if (named.has(c)) return c.removePrefix("/")
          }
          val keys = named.keys()
          if (keys.hasNext()) return keys.next().removePrefix("/")
        }
      } catch (e: Exception) {
        Log.w(TAG, "Info lookup skipped on $url: ${e.message}")
      } finally {
        activeCall.compareAndSet(call, null)
      }
    }
    return "generation_all"
  }

  private fun submitCall(
    baseUrl: String,
    endpointName: String,
    uploadedPaths: List<String>,
    token: String,
  ): String {
    fun fileObj(path: String): JSONObject =
      JSONObject().apply {
        put("path", path)
        put("meta", JSONObject().put("_type", "gradio.FileData"))
      }

    // Standard Hunyuan3D-2mv multi-view payload: [front, back, left, right, steps, guidance, seed, octree, remove_bg]
    val dataArr =
      JSONArray().apply {
        put(fileObj(uploadedPaths[0]))
        put(fileObj(uploadedPaths[1]))
        put(fileObj(uploadedPaths[2]))
        put(fileObj(uploadedPaths[3]))
        put(30)
        put(5.0)
        put(1234)
        put(256)
        put(true)
      }
    val payload = JSONObject().put("data", dataArr).toString()
    val req =
      Request.Builder()
        .url("$baseUrl/gradio_api/call/$endpointName")
        .applyAuth(token)
        .post(payload.toRequestBody("application/json".toMediaType()))
        .build()

    val call = client.newCall(req)
    activeCall.set(call)
    try {
      call.execute().use { resp ->
        val raw = resp.body?.string() ?: ""
        if (!resp.isSuccessful) {
          throw IllegalStateException(
            "Space returned HTTP ${resp.code}. If private or rate-limited, add an HF token in Settings or switch to Offline Voxel."
          )
        }
        val json = JSONObject(raw)
        return json.getString("event_id")
      }
    } finally {
      activeCall.compareAndSet(call, null)
    }
  }

  private fun streamSseUntilComplete(
    baseUrl: String,
    endpointName: String,
    eventId: String,
    token: String,
    onProgress: (ReconstructionProgress) -> Unit,
  ): String {
    val req =
      Request.Builder()
        .url("$baseUrl/gradio_api/call/$endpointName/$eventId")
        .applyAuth(token)
        .header("Accept", "text/event-stream")
        .get()
        .build()
    val call = client.newCall(req)
    activeCall.set(call)
    try {
      call.execute().use { resp ->
        if (!resp.isSuccessful) {
          throw IllegalStateException("SSE stream error HTTP ${resp.code}")
        }
        val stream = resp.body?.byteStream() ?: throw IllegalStateException("Empty SSE stream")
        BufferedReader(InputStreamReader(stream)).use { reader ->
          var currentEvent = ""
          var line: String?
          var stepFrac = 0.42f
          while (reader.readLine().also { line = it } != null) {
            val l = line!!.trim()
            if (l.startsWith("event:")) {
              currentEvent = l.removePrefix("event:").trim()
            } else if (l.startsWith("data:")) {
              val dataStr = l.removePrefix("data:").trim()
              when (currentEvent) {
                "generating", "heartbeat" -> {
                  stepFrac = (stepFrac + 0.06f).coerceAtMost(0.84f)
                  onProgress(
                    ReconstructionProgress(
                      isRunning = true,
                      stage = "Cloud AI synthesizing 3D mesh",
                      fraction = stepFrac,
                      engine = ReconstructionEngineMode.CLOUD_HUNYUAN,
                      detail = "Hunyuan3D-2mv diffusion & texture baking...",
                    )
                  )
                }
                "error" -> {
                  throw IllegalStateException("Cloud Space error: $dataStr")
                }
                "complete" -> {
                  val url = extractGlbUrlFromGradioOutput(dataStr)
                  if (url != null) return url
                  throw IllegalStateException("Gradio job completed without a .glb mesh output")
                }
              }
            }
          }
        }
      }
      throw IllegalStateException("Connection closed before Cloud AI job completed")
    } finally {
      activeCall.compareAndSet(call, null)
    }
  }

  private fun extractGlbUrlFromGradioOutput(dataStr: String): String? {
    val arr = runCatching { JSONArray(dataStr) }.getOrNull() ?: return null
    for (i in 0 until arr.length()) {
      val item = arr.opt(i)
      when (item) {
        is JSONObject -> {
          val url = item.optString("url").ifBlank { item.optString("path") }
          if (url.contains(".glb", ignoreCase = true) || url.contains(".gltf", ignoreCase = true)) {
            return url
          }
          val nested = item.optJSONObject("value")
          val nestedUrl = nested?.optString("url")?.ifBlank { nested.optString("path") }
          if (!nestedUrl.isNullOrBlank()) return nestedUrl
        }
        is String -> {
          if (item.contains(".glb", ignoreCase = true) || item.contains(".gltf", ignoreCase = true)) {
            return item
          }
        }
      }
    }
    return null
  }

  private fun downloadBytes(url: String, token: String): ByteArray {
    val req = Request.Builder().url(url).applyAuth(token).get().build()
    val call = client.newCall(req)
    activeCall.set(call)
    try {
      call.execute().use { resp ->
        if (!resp.isSuccessful) throw IllegalStateException("Download GLB failed (HTTP ${resp.code})")
        return resp.body?.bytes() ?: throw IllegalStateException("Empty GLB response")
      }
    } finally {
      activeCall.compareAndSet(call, null)
    }
  }
}
