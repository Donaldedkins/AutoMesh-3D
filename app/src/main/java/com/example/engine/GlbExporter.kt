package com.example.engine

import android.util.Base64
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure-Kotlin glTF 2.0 (.glb binary & .gltf JSON) exporter and GLB stats inspector.
 */
object GlbExporter {

  data class GlbMeshStats(val triangleCount: Int, val vertexCount: Int)

  fun exportGlb(
    positions: FloatArray,
    normals: FloatArray,
    uvs: FloatArray,
    indices: IntArray,
    texturePngBytes: ByteArray?,
    meshName: String = "AutoMeshCar",
  ): ByteArray {
    val vertexCount = positions.size / 3
    val indexCount = indices.size

    var minX = Float.POSITIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var minZ = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    var maxZ = Float.NEGATIVE_INFINITY

    for (i in 0 until vertexCount) {
      val x = positions[i * 3]
      val y = positions[i * 3 + 1]
      val z = positions[i * 3 + 2]
      if (x < minX) minX = x
      if (y < minY) minY = y
      if (z < minZ) minZ = z
      if (x > maxX) maxX = x
      if (y > maxY) maxY = y
      if (z > maxZ) maxZ = z
    }
    if (vertexCount == 0) {
      minX = 0f; minY = 0f; minZ = 0f
      maxX = 0f; maxY = 0f; maxZ = 0f
    }

    val useShortIndices = vertexCount <= 65535
    val posBytesLen = positions.size * 4
    val normBytesLen = normals.size * 4
    val uvBytesLen = uvs.size * 4
    val idxBytesLen = if (useShortIndices) indexCount * 2 else indexCount * 4
    val idxPad = (4 - (idxBytesLen % 4)) % 4
    val texBytesLen = texturePngBytes?.size ?: 0
    val texPad = (4 - (texBytesLen % 4)) % 4

    val totalBinLen = posBytesLen + normBytesLen + uvBytesLen + idxBytesLen + idxPad + texBytesLen + texPad
    val binBuf = ByteBuffer.allocate(totalBinLen).order(ByteOrder.LITTLE_ENDIAN)

    for (v in positions) binBuf.putFloat(v)
    for (n in normals) binBuf.putFloat(n)
    for (t in uvs) binBuf.putFloat(t)
    if (useShortIndices) {
      for (idx in indices) binBuf.putShort(idx.toShort())
    } else {
      for (idx in indices) binBuf.putInt(idx)
    }
    repeat(idxPad) { binBuf.put(0.toByte()) }
    if (texturePngBytes != null) {
      binBuf.put(texturePngBytes)
      repeat(texPad) { binBuf.put(0.toByte()) }
    }
    val binBytes = binBuf.array()

    val jsonStr =
      buildGltfJson(
        bufferUri = null,
        totalBinLen = totalBinLen,
        posBytesLen = posBytesLen,
        normBytesLen = normBytesLen,
        uvBytesLen = uvBytesLen,
        idxBytesLen = idxBytesLen,
        texOffset = posBytesLen + normBytesLen + uvBytesLen + idxBytesLen + idxPad,
        texBytesLen = texBytesLen,
        vertexCount = vertexCount,
        indexCount = indexCount,
        useShortIndices = useShortIndices,
        minPos = floatArrayOf(minX, minY, minZ),
        maxPos = floatArrayOf(maxX, maxY, maxZ),
        meshName = meshName,
      )

    val rawJsonBytes = jsonStr.toByteArray(Charsets.UTF_8)
    val jsonPad = (4 - (rawJsonBytes.size % 4)) % 4
    val paddedJsonLen = rawJsonBytes.size + jsonPad

    val glbTotalLen = 12 + 8 + paddedJsonLen + 8 + binBytes.size
    val glb = ByteBuffer.allocate(glbTotalLen).order(ByteOrder.LITTLE_ENDIAN)
    // Header
    glb.putInt(0x46546C67) // "glTF"
    glb.putInt(2) // version 2
    glb.putInt(glbTotalLen)
    // JSON Chunk
    glb.putInt(paddedJsonLen)
    glb.putInt(0x4E4F534A) // "JSON"
    glb.put(rawJsonBytes)
    repeat(jsonPad) { glb.put(0x20.toByte()) } // space padding per glTF spec
    // BIN Chunk
    glb.putInt(binBytes.size)
    glb.putInt(0x004E4942) // "BIN\0"
    glb.put(binBytes)

    return glb.array()
  }

  fun exportGltfJson(
    positions: FloatArray,
    normals: FloatArray,
    uvs: FloatArray,
    indices: IntArray,
    texturePngBytes: ByteArray?,
    meshName: String = "AutoMeshCar",
  ): String {
    val vertexCount = positions.size / 3
    val indexCount = indices.size
    var minX = Float.POSITIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var minZ = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    var maxZ = Float.NEGATIVE_INFINITY

    for (i in 0 until vertexCount) {
      val x = positions[i * 3]
      val y = positions[i * 3 + 1]
      val z = positions[i * 3 + 2]
      if (x < minX) minX = x
      if (y < minY) minY = y
      if (z < minZ) minZ = z
      if (x > maxX) maxX = x
      if (y > maxY) maxY = y
      if (z > maxZ) maxZ = z
    }
    if (vertexCount == 0) {
      minX = 0f; minY = 0f; minZ = 0f
      maxX = 0f; maxY = 0f; maxZ = 0f
    }

    val useShortIndices = vertexCount <= 65535
    val posBytesLen = positions.size * 4
    val normBytesLen = normals.size * 4
    val uvBytesLen = uvs.size * 4
    val idxBytesLen = if (useShortIndices) indexCount * 2 else indexCount * 4
    val idxPad = (4 - (idxBytesLen % 4)) % 4
    val texBytesLen = texturePngBytes?.size ?: 0
    val texPad = (4 - (texBytesLen % 4)) % 4
    val totalBinLen = posBytesLen + normBytesLen + uvBytesLen + idxBytesLen + idxPad + texBytesLen + texPad

    val binBuf = ByteBuffer.allocate(totalBinLen).order(ByteOrder.LITTLE_ENDIAN)
    for (v in positions) binBuf.putFloat(v)
    for (n in normals) binBuf.putFloat(n)
    for (t in uvs) binBuf.putFloat(t)
    if (useShortIndices) {
      for (idx in indices) binBuf.putShort(idx.toShort())
    } else {
      for (idx in indices) binBuf.putInt(idx)
    }
    repeat(idxPad) { binBuf.put(0.toByte()) }
    if (texturePngBytes != null) {
      binBuf.put(texturePngBytes)
      repeat(texPad) { binBuf.put(0.toByte()) }
    }

    val base64Data = Base64.encodeToString(binBuf.array(), Base64.NO_WRAP)
    return buildGltfJson(
      bufferUri = "data:application/octet-stream;base64,$base64Data",
      totalBinLen = totalBinLen,
      posBytesLen = posBytesLen,
      normBytesLen = normBytesLen,
      uvBytesLen = uvBytesLen,
      idxBytesLen = idxBytesLen,
      texOffset = posBytesLen + normBytesLen + uvBytesLen + idxBytesLen + idxPad,
      texBytesLen = texBytesLen,
      vertexCount = vertexCount,
      indexCount = indexCount,
      useShortIndices = useShortIndices,
      minPos = floatArrayOf(minX, minY, minZ),
      maxPos = floatArrayOf(maxX, maxY, maxZ),
      meshName = meshName,
    )
  }

  /**
   * Extracts exact vertex and triangle counts from any valid GLB 2.0 binary (including Hunyuan3D Cloud outputs).
   */
  fun inspectGlbStats(glbBytes: ByteArray): GlbMeshStats {
    if (glbBytes.size < 20) return GlbMeshStats(0, 0)
    val buf = ByteBuffer.wrap(glbBytes).order(ByteOrder.LITTLE_ENDIAN)
    val magic = buf.getInt()
    if (magic != 0x46546C67) return GlbMeshStats(0, 0)
    buf.getInt() // version
    buf.getInt() // total length
    val jsonLen = buf.getInt()
    val jsonType = buf.getInt()
    if (jsonType != 0x4E4F534A || jsonLen <= 0 || jsonLen > glbBytes.size - 20) {
      return GlbMeshStats(0, 0)
    }
    val jsonBytes = ByteArray(jsonLen)
    buf.get(jsonBytes)
    return runCatching {
      val root = JSONObject(String(jsonBytes, Charsets.UTF_8))
      val accessors = root.optJSONArray("accessors") ?: JSONArray()
      val meshes = root.optJSONArray("meshes") ?: JSONArray()
      var totalTris = 0
      var totalVerts = 0
      for (m in 0 until meshes.length()) {
        val primitives = meshes.getJSONObject(m).optJSONArray("primitives") ?: continue
        for (p in 0 until primitives.length()) {
          val prim = primitives.getJSONObject(p)
          val attrs = prim.optJSONObject("attributes")
          val posIdx = attrs?.optInt("POSITION", -1) ?: -1
          if (posIdx in 0 until accessors.length()) {
            totalVerts += accessors.getJSONObject(posIdx).optInt("count", 0)
          }
          val idxAcc = prim.optInt("indices", -1)
          if (idxAcc in 0 until accessors.length()) {
            totalTris += accessors.getJSONObject(idxAcc).optInt("count", 0) / 3
          } else if (posIdx in 0 until accessors.length()) {
            totalTris += accessors.getJSONObject(posIdx).optInt("count", 0) / 3
          }
        }
      }
      GlbMeshStats(totalTris, totalVerts)
    }.getOrDefault(GlbMeshStats(0, 0))
  }

  private fun buildGltfJson(
    bufferUri: String?,
    totalBinLen: Int,
    posBytesLen: Int,
    normBytesLen: Int,
    uvBytesLen: Int,
    idxBytesLen: Int,
    texOffset: Int,
    texBytesLen: Int,
    vertexCount: Int,
    indexCount: Int,
    useShortIndices: Boolean,
    minPos: FloatArray,
    maxPos: FloatArray,
    meshName: String,
  ): String {
    val root = JSONObject()
    root.put("asset", JSONObject().apply {
      put("version", "2.0")
      put("generator", "AutoMesh 3D Studio Exporter")
    })
    root.put("scene", 0)
    root.put("scenes", JSONArray().put(JSONObject().put("nodes", JSONArray().put(0))))
    root.put(
      "nodes",
      JSONArray().put(
        JSONObject().apply {
          put("mesh", 0)
          put("name", meshName)
        }
      ),
    )

    val bufferObj = JSONObject().put("byteLength", totalBinLen)
    if (bufferUri != null) bufferObj.put("uri", bufferUri)
    root.put("buffers", JSONArray().put(bufferObj))

    val bufferViews = JSONArray()
    // 0: positions
    bufferViews.put(
      JSONObject().apply {
        put("buffer", 0)
        put("byteOffset", 0)
        put("byteLength", posBytesLen)
        put("target", 34962)
      }
    )
    // 1: normals
    bufferViews.put(
      JSONObject().apply {
        put("buffer", 0)
        put("byteOffset", posBytesLen)
        put("byteLength", normBytesLen)
        put("target", 34962)
      }
    )
    // 2: uvs
    bufferViews.put(
      JSONObject().apply {
        put("buffer", 0)
        put("byteOffset", posBytesLen + normBytesLen)
        put("byteLength", uvBytesLen)
        put("target", 34962)
      }
    )
    // 3: indices
    bufferViews.put(
      JSONObject().apply {
        put("buffer", 0)
        put("byteOffset", posBytesLen + normBytesLen + uvBytesLen)
        put("byteLength", idxBytesLen)
        put("target", 34963)
      }
    )
    if (texBytesLen > 0) {
      // 4: png texture
      bufferViews.put(
        JSONObject().apply {
          put("buffer", 0)
          put("byteOffset", texOffset)
          put("byteLength", texBytesLen)
        }
      )
    }
    root.put("bufferViews", bufferViews)

    val accessors = JSONArray()
    accessors.put(
      JSONObject().apply {
        put("bufferView", 0)
        put("componentType", 5126) // FLOAT
        put("count", vertexCount)
        put("type", "VEC3")
        put("min", JSONArray().put(minPos[0].toDouble()).put(minPos[1].toDouble()).put(minPos[2].toDouble()))
        put("max", JSONArray().put(maxPos[0].toDouble()).put(maxPos[1].toDouble()).put(maxPos[2].toDouble()))
      }
    )
    accessors.put(
      JSONObject().apply {
        put("bufferView", 1)
        put("componentType", 5126)
        put("count", vertexCount)
        put("type", "VEC3")
      }
    )
    accessors.put(
      JSONObject().apply {
        put("bufferView", 2)
        put("componentType", 5126)
        put("count", vertexCount)
        put("type", "VEC2")
      }
    )
    accessors.put(
      JSONObject().apply {
        put("bufferView", 3)
        put("componentType", if (useShortIndices) 5123 else 5125)
        put("count", indexCount)
        put("type", "SCALAR")
      }
    )
    root.put("accessors", accessors)

    val pbr =
      JSONObject().apply {
        put("metallicFactor", 0.35)
        put("roughnessFactor", 0.28)
        if (texBytesLen > 0) {
          put("baseColorTexture", JSONObject().put("index", 0))
        } else {
          put("baseColorFactor", JSONArray().put(0.75).put(0.8).put(0.88).put(1.0))
        }
      }

    root.put(
      "materials",
      JSONArray().put(
        JSONObject().apply {
          put("name", "AutomotivePaintPBR")
          put("pbrMetallicRoughness", pbr)
          put("doubleSided", false)
        }
      ),
    )

    if (texBytesLen > 0) {
      root.put(
        "samplers",
        JSONArray().put(
          JSONObject().apply {
            put("magFilter", 9729)
            put("minFilter", 9987)
            put("wrapS", 33071)
            put("wrapT", 33071)
          }
        ),
      )
      root.put(
        "images",
        JSONArray().put(
          JSONObject().apply {
            put("bufferView", 4)
            put("mimeType", "image/png")
          }
        ),
      )
      root.put(
        "textures",
        JSONArray().put(
          JSONObject().apply {
            put("sampler", 0)
            put("source", 0)
          }
        ),
      )
    }

    root.put(
      "meshes",
      JSONArray().put(
        JSONObject().apply {
          put("name", meshName)
          put(
            "primitives",
            JSONArray().put(
              JSONObject().apply {
                put(
                  "attributes",
                  JSONObject().apply {
                    put("POSITION", 0)
                    put("NORMAL", 1)
                    put("TEXCOORD_0", 2)
                  },
                )
                put("indices", 3)
                put("material", 0)
              }
            ),
          )
        }
      ),
    )

    return root.toString()
  }
}
