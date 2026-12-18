package com.example.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.example.data.ImagePreprocessor
import com.example.model.CapturedAngleImage
import com.example.model.MeshData
import com.example.model.ReconstructionEngineMode
import com.example.model.ReconstructionProgress
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Pure-Kotlin Offline 3D Reconstruction Engine:
 * 1. Extracts foreground car silhouettes from 4-8 calibrated views.
 * 2. Carves a 44x32x64 3D visual hull voxel grid using multi-view perspective projection.
 * 3. Smooths the occupancy field and extracts a watertight mesh via Marching Cubes.
 * 4. Decimates via spatial vertex clustering to strictly enforce <= maxTriangles (15,000).
 * 5. Projects multi-view colors into a 1024x1024 texture atlas and exports GLB + glTF.
 */
class VoxelSpaceCarver(private val preprocessor: ImagePreprocessor) {

  companion object {
    private const val NX = 42
    private const val NY = 30
    private const val NZ = 60

    // Normalized automotive bounding box (X: width, Y: height, Z: length)
    private const val HALF_X = 0.56f
    private const val MIN_Y = -0.34f
    private const val MAX_Y = 0.38f
    private const val HALF_Z = 1.05f

    private const val MASK_SIZE = 160
    private const val ATLAS_SIZE = 768
  }

  private data class ViewRig(
    val radians: Float,
    val cosA: Float,
    val sinA: Float,
    val viewDirX: Float,
    val viewDirY: Float,
    val viewDirZ: Float,
    val bitmap: Bitmap,
    val mask: FloatArray, // MASK_SIZE * MASK_SIZE soft occupancy 0..1
  )

  suspend fun reconstruct(
    captures: List<CapturedAngleImage>,
    maxTriangles: Int,
    onProgress: (ReconstructionProgress) -> Unit,
  ): MeshData =
    withContext(Dispatchers.Default) {
      val startTime = System.currentTimeMillis()
      val views = mutableListOf<ViewRig>()

      try {
        onProgress(
          ReconstructionProgress(
            isRunning = true,
            stage = "Extracting car silhouettes",
            fraction = 0.12f,
            engine = ReconstructionEngineMode.OFFLINE_VOXEL,
            detail = "Analyzing ${captures.size} camera views (4GB-safe mode)",
          )
        )

        for ((idx, cap) in captures.withIndex()) {
          ensureActive()
          val bmp = preprocessor.loadForInference(cap.filePath, maxSize = 512)
          val mask = extractSilhouetteMask(bmp)
          val rad = (cap.slot.degrees * PI / 180.0).toFloat()
          val sinA = sin(rad)
          val cosA = cos(rad)
          // Camera positioned at angle around Y axis looking toward origin:
          // 0° = Front (+Z), 90° = Left (+X), 180° = Rear (-Z), 270° = Right (-X)
          val elev = 0.20f
          val len = sqrt(sinA * sinA + elev * elev + cosA * cosA)
          views.add(
            ViewRig(
              radians = rad,
              cosA = cosA,
              sinA = sinA,
              viewDirX = sinA / len,
              viewDirY = elev / len,
              viewDirZ = cosA / len,
              bitmap = bmp,
              mask = mask,
            )
          )
          onProgress(
            ReconstructionProgress(
              isRunning = true,
              stage = "Extracting car silhouettes",
              fraction = 0.12f + 0.18f * ((idx + 1f) / captures.size),
              engine = ReconstructionEngineMode.OFFLINE_VOXEL,
              detail = "Processed ${cap.slot.shortLabel}",
            )
          )
        }

        ensureActive()
        onProgress(
          ReconstructionProgress(
            isRunning = true,
            stage = "Carving 3D visual hull",
            fraction = 0.38f,
            engine = ReconstructionEngineMode.OFFLINE_VOXEL,
            detail = "Intersecting ${NX}x${NY}x${NZ} voxel field across ${views.size} views",
          )
        )

        val field = FloatArray(NX * NY * NZ)
        carveVoxelField(field, views)

        ensureActive()
        onProgress(
          ReconstructionProgress(
            isRunning = true,
            stage = "Smoothing body contours",
            fraction = 0.54f,
            engine = ReconstructionEngineMode.OFFLINE_VOXEL,
            detail = "Filtering hood, cabin & fender surfaces",
          )
        )
        val smoothed = smoothField(field)

        ensureActive()
        onProgress(
          ReconstructionProgress(
            isRunning = true,
            stage = "Running Marching Cubes",
            fraction = 0.68f,
            engine = ReconstructionEngineMode.OFFLINE_VOXEL,
            detail = "Extracting watertight polygon mesh",
          )
        )

        var rawMesh = extractMarchingCubes(smoothed, iso = 0.46f)
        if (rawMesh.triangleCount == 0) {
          // Fallback iso if silhouettes were very tight
          rawMesh = extractMarchingCubes(smoothed, iso = 0.30f)
        }

        ensureActive()
        val cappedMax = maxTriangles.coerceIn(2_000, 15_000)
        val finalMesh =
          if (rawMesh.triangleCount > cappedMax) {
            onProgress(
              ReconstructionProgress(
                isRunning = true,
                stage = "Decimating to <= $cappedMax tris",
                fraction = 0.78f,
                engine = ReconstructionEngineMode.OFFLINE_VOXEL,
                detail = "Optimizing ${rawMesh.triangleCount} tris for mobile GPU",
              )
            )
            decimateMesh(rawMesh, cappedMax)
          } else {
            rawMesh
          }

        ensureActive()
        onProgress(
          ReconstructionProgress(
            isRunning = true,
            stage = "Projecting multi-view texture",
            fraction = 0.88f,
            engine = ReconstructionEngineMode.OFFLINE_VOXEL,
            detail = "Baking ${ATLAS_SIZE}px UV atlas from normalized photos",
          )
        )

        val (uvs, atlasPng) = bakeMultiViewTextureAtlas(finalMesh, views)

        onProgress(
          ReconstructionProgress(
            isRunning = true,
            stage = "Packaging GLB / glTF",
            fraction = 0.96f,
            engine = ReconstructionEngineMode.OFFLINE_VOXEL,
            detail = "Writing binary glTF 2.0 buffers",
          )
        )

        val glbBytes =
          GlbExporter.exportGlb(
            positions = finalMesh.positions,
            normals = finalMesh.normals,
            uvs = uvs,
            indices = finalMesh.indices,
            texturePngBytes = atlasPng,
            meshName = "AutoMesh_VoxelCar",
          )
        val gltfJson =
          GlbExporter.exportGltfJson(
            positions = finalMesh.positions,
            normals = finalMesh.normals,
            uvs = uvs,
            indices = finalMesh.indices,
            texturePngBytes = atlasPng,
            meshName = "AutoMesh_VoxelCar",
          )

        MeshData(
          glbBytes = glbBytes,
          gltfJson = gltfJson,
          triangleCount = finalMesh.triangleCount,
          vertexCount = finalMesh.vertexCount,
          sourceEngine = ReconstructionEngineMode.OFFLINE_VOXEL,
          generationTimeMs = System.currentTimeMillis() - startTime,
          modelName = "automesh_voxel_car",
        )
      } finally {
        views.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
      }
    }

  private fun extractSilhouetteMask(bmp: Bitmap): FloatArray {
    val scaled = Bitmap.createScaledBitmap(bmp, MASK_SIZE, MASK_SIZE, true)
    val pixels = IntArray(MASK_SIZE * MASK_SIZE)
    scaled.getPixels(pixels, 0, MASK_SIZE, 0, 0, MASK_SIZE, MASK_SIZE)
    if (scaled !== bmp) scaled.recycle()

    // Sample background statistics from outer 6px frame (top & sides)
    var bgR = 0f
    var bgG = 0f
    var bgB = 0f
    var count = 0
    for (y in 0 until MASK_SIZE) {
      for (x in 0 until MASK_SIZE) {
        if (x < 6 || x >= MASK_SIZE - 6 || y < 8) {
          val c = pixels[y * MASK_SIZE + x]
          bgR += Color.red(c)
          bgG += Color.green(c)
          bgB += Color.blue(c)
          count++
        }
      }
    }
    bgR /= max(1, count)
    bgG /= max(1, count)
    bgB /= max(1, count)

    val raw = FloatArray(MASK_SIZE * MASK_SIZE)
    for (y in 0 until MASK_SIZE) {
      val ny = (y.toFloat() / MASK_SIZE) - 0.54f
      for (x in 0 until MASK_SIZE) {
        val nx = (x.toFloat() / MASK_SIZE) - 0.50f
        val c = pixels[y * MASK_SIZE + x]
        val dr = Color.red(c) - bgR
        val dg = Color.green(c) - bgG
        val db = Color.blue(c) - bgB
        val colorDist = sqrt(dr * dr + dg * dg + db * db)

        // Automotive foreground prior: centered ellipse + strong color/edge contrast
        val ellipticalDist = (nx * nx) / (0.38f * 0.38f) + (ny * ny) / (0.32f * 0.32f)
        val prior = (1.15f - ellipticalDist).coerceIn(0f, 1f)
        val score = (colorDist / 68f) * 0.68f + prior * 0.52f
        raw[y * MASK_SIZE + x] = ((score - 0.42f) / 0.25f).coerceIn(0f, 1f)
      }
    }

    // Morphological closing (3x3 dilation then erosion) to fill glossy windshield/wheel holes
    val dilated = FloatArray(MASK_SIZE * MASK_SIZE)
    for (y in 1 until MASK_SIZE - 1) {
      for (x in 1 until MASK_SIZE - 1) {
        var m = 0f
        for (dy in -1..1) {
          for (dx in -1..1) {
            val v = raw[(y + dy) * MASK_SIZE + (x + dx)]
            if (v > m) m = v
          }
        }
        dilated[y * MASK_SIZE + x] = m
      }
    }
    val closed = FloatArray(MASK_SIZE * MASK_SIZE)
    for (y in 1 until MASK_SIZE - 1) {
      for (x in 1 until MASK_SIZE - 1) {
        var m = 1f
        for (dy in -1..1) {
          for (dx in -1..1) {
            val v = dilated[(y + dy) * MASK_SIZE + (x + dx)]
            if (v < m) m = v
          }
        }
        closed[y * MASK_SIZE + x] = m
      }
    }
    return closed
  }

  private fun carveVoxelField(field: FloatArray, views: List<ViewRig>) {
    val camDist = 2.6f
    val focal = 1.55f

    for (iz in 0 until NZ) {
      val wz = -HALF_Z + (iz.toFloat() / (NZ - 1)) * (2f * HALF_Z)
      for (iy in 0 until NY) {
        val wy = MIN_Y + (iy.toFloat() / (NY - 1)) * (MAX_Y - MIN_Y)
        for (ix in 0 until NX) {
          val wx = -HALF_X + (ix.toFloat() / (NX - 1)) * (2f * HALF_X)

          // Keep boundary shell empty so Marching Cubes closes cleanly
          if (ix == 0 || ix == NX - 1 || iy == 0 || iy == NY - 1 || iz == 0 || iz == NZ - 1) {
            field[(iz * NY + iy) * NX + ix] = 0f
            continue
          }

          var minOcc = 1f
          var sumOcc = 0f
          for (v in views) {
            // Rotate world point into camera frame
            val cx = wx * v.cosA - wz * v.sinA
            val cz = wx * v.sinA + wz * v.cosA
            val cy = wy - 0.12f * (camDist - cz) * 0.25f

            val depth = camDist - cz
            if (depth <= 0.25f) {
              minOcc = 0f
              break
            }
            val u = 0.5f + (cx * focal) / (depth * 1.45f)
            val vCoord = 0.54f - (cy * focal) / (depth * 1.45f)

            val occ =
              if (u < 0f || u > 1f || vCoord < 0f || vCoord > 1f) {
                0f
              } else {
                sampleMaskBilinear(v.mask, u, vCoord)
              }

            if (occ < minOcc) minOcc = occ
            sumOcc += occ
          }

          val avgOcc = sumOcc / views.size.coerceAtLeast(1)
          // Soft visual hull intersection (weighted toward min so carved concavity is preserved)
          val rawOccupancy = minOcc * 0.72f + avgOcc * 0.28f

          // Subtle automotive chassis grounding so bottom tires sit flat
          val wheelBasin = if (wy < MIN_Y + 0.05f) 0.85f else 1.0f
          field[(iz * NY + iy) * NX + ix] = (rawOccupancy * wheelBasin).coerceIn(0f, 1f)
        }
      }
    }
  }

  private fun sampleMaskBilinear(mask: FloatArray, u: Float, v: Float): Float {
    val fx = (u * (MASK_SIZE - 1)).coerceIn(0f, (MASK_SIZE - 1.001f))
    val fy = (v * (MASK_SIZE - 1)).coerceIn(0f, (MASK_SIZE - 1.001f))
    val x0 = fx.toInt()
    val y0 = fy.toInt()
    val tx = fx - x0
    val ty = fy - y0
    val m00 = mask[y0 * MASK_SIZE + x0]
    val m10 = mask[y0 * MASK_SIZE + x0 + 1]
    val m01 = mask[(y0 + 1) * MASK_SIZE + x0]
    val m11 = mask[(y0 + 1) * MASK_SIZE + x0 + 1]
    val top = m00 + (m10 - m00) * tx
    val bot = m01 + (m11 - m01) * tx
    return top + (bot - top) * ty
  }

  private fun smoothField(src: FloatArray): FloatArray {
    val dst = FloatArray(src.size)
    for (z in 1 until NZ - 1) {
      for (y in 1 until NY - 1) {
        for (x in 1 until NX - 1) {
          var acc = 0f
          var wSum = 0f
          for (dz in -1..1) {
            for (dy in -1..1) {
              for (dx in -1..1) {
                val weight = if (dx == 0 && dy == 0 && dz == 0) 4f else 1f
                acc += src[((z + dz) * NY + (y + dy)) * NX + (x + dx)] * weight
                wSum += weight
              }
            }
          }
          dst[(z * NY + y) * NX + x] = acc / wSum
        }
      }
    }
    return dst
  }

  private class IndexedMesh(
    val positions: FloatArray,
    val normals: FloatArray,
    val indices: IntArray,
  ) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3
  }

  private fun extractMarchingCubes(field: FloatArray, iso: Float): IndexedMesh {
    val posList = ArrayList<Float>(18_000)
    val idxList = ArrayList<Int>(24_000)
    val edgeVertCache = HashMap<Long, Int>(12_000)

    val dx = (2f * HALF_X) / (NX - 1)
    val dy = (MAX_Y - MIN_Y) / (NY - 1)
    val dz = (2f * HALF_Z) / (NZ - 1)

    fun worldPos(ix: Int, iy: Int, iz: Int): FloatArray =
      floatArrayOf(-HALF_X + ix * dx, MIN_Y + iy * dy, -HALF_Z + iz * dz)

    fun sample(ix: Int, iy: Int, iz: Int): Float = field[(iz * NY + iy) * NX + ix]

    val cornerOffsets = arrayOf(
      intArrayOf(0, 0, 0),
      intArrayOf(1, 0, 0),
      intArrayOf(1, 1, 0),
      intArrayOf(0, 1, 0),
      intArrayOf(0, 0, 1),
      intArrayOf(1, 0, 1),
      intArrayOf(1, 1, 1),
      intArrayOf(0, 1, 1),
    )

    val edgeCorners = arrayOf(
      intArrayOf(0, 1), intArrayOf(1, 2), intArrayOf(2, 3), intArrayOf(3, 0),
      intArrayOf(4, 5), intArrayOf(5, 6), intArrayOf(6, 7), intArrayOf(7, 4),
      intArrayOf(0, 4), intArrayOf(1, 5), intArrayOf(2, 6), intArrayOf(3, 7),
    )

    fun edgeKey(ax: Int, ay: Int, az: Int, bx: Int, by: Int, bz: Int): Long {
      val a = ((az.toLong() shl 16) or (ay.toLong() shl 8) or ax.toLong())
      val b = ((bz.toLong() shl 16) or (by.toLong() shl 8) or bx.toLong())
      return if (a < b) (a shl 24) or b else (b shl 24) or a
    }

    val vals = FloatArray(8)
    val coords = Array(8) { IntArray(3) }

    for (z in 0 until NZ - 1) {
      for (y in 0 until NY - 1) {
        for (x in 0 until NX - 1) {
          var cubeIndex = 0
          for (i in 0 until 8) {
            val cx = x + cornerOffsets[i][0]
            val cy = y + cornerOffsets[i][1]
            val cz = z + cornerOffsets[i][2]
            coords[i][0] = cx
            coords[i][1] = cy
            coords[i][2] = cz
            val v = sample(cx, cy, cz)
            vals[i] = v
            if (v >= iso) cubeIndex = cubeIndex or (1 shl i)
          }

          val edges = MarchingCubesTables.EDGE_TABLE[cubeIndex]
          if (edges == 0) continue

          val vertIndices = IntArray(12) { -1 }
          for (e in 0 until 12) {
            if ((edges and (1 shl e)) != 0) {
              val cA = edgeCorners[e][0]
              val cB = edgeCorners[e][1]
              val key = edgeKey(
                coords[cA][0], coords[cA][1], coords[cA][2],
                coords[cB][0], coords[cB][1], coords[cB][2],
              )
              val existing = edgeVertCache[key]
              if (existing != null) {
                vertIndices[e] = existing
              } else {
                val pA = worldPos(coords[cA][0], coords[cA][1], coords[cA][2])
                val pB = worldPos(coords[cB][0], coords[cB][1], coords[cB][2])
                val vA = vals[cA]
                val vB = vals[cB]
                val t =
                  if (abs(vB - vA) < 1e-5f) 0.5f else ((iso - vA) / (vB - vA)).coerceIn(0f, 1f)
                val newIdx = posList.size / 3
                posList.add(pA[0] + t * (pB[0] - pA[0]))
                posList.add(pA[1] + t * (pB[1] - pA[1]))
                posList.add(pA[2] + t * (pB[2] - pA[2]))
                edgeVertCache[key] = newIdx
                vertIndices[e] = newIdx
              }
            }
          }

          val triRow = MarchingCubesTables.TRI_TABLE[cubeIndex]
          var i = 0
          while (triRow[i] != -1) {
            val i0 = vertIndices[triRow[i]]
            val i1 = vertIndices[triRow[i + 1]]
            val i2 = vertIndices[triRow[i + 2]]
            if (i0 != i1 && i1 != i2 && i0 != i2) {
              idxList.add(i0)
              idxList.add(i2)
              idxList.add(i1)
            }
            i += 3
          }
        }
      }
    }

    val posArr = posList.toFloatArray()
    val idxArr = idxList.toIntArray()
    val normArr = computeSmoothNormals(posArr, idxArr)
    return IndexedMesh(posArr, normArr, idxArr)
  }

  private fun computeSmoothNormals(positions: FloatArray, indices: IntArray): FloatArray {
    val normals = FloatArray(positions.size)
    var i = 0
    while (i + 2 < indices.size) {
      val a = indices[i] * 3
      val b = indices[i + 1] * 3
      val c = indices[i + 2] * 3
      val abx = positions[b] - positions[a]
      val aby = positions[b + 1] - positions[a + 1]
      val abz = positions[b + 2] - positions[a + 2]
      val acx = positions[c] - positions[a]
      val acy = positions[c + 1] - positions[a + 1]
      val acz = positions[c + 2] - positions[a + 2]
      val nx = aby * acz - abz * acy
      val ny = abz * acx - abx * acz
      val nz = abx * acy - aby * acx
      normals[a] += nx; normals[a + 1] += ny; normals[a + 2] += nz
      normals[b] += nx; normals[b + 1] += ny; normals[b + 2] += nz
      normals[c] += nx; normals[c + 1] += ny; normals[c + 2] += nz
      i += 3
    }
    for (v in 0 until positions.size / 3) {
      val o = v * 3
      val len = sqrt(normals[o] * normals[o] + normals[o + 1] * normals[o + 1] + normals[o + 2] * normals[o + 2])
      if (len > 1e-6f) {
        normals[o] /= len
        normals[o + 1] /= len
        normals[o + 2] /= len
      } else {
        normals[o + 1] = 1f
      }
    }
    return normals
  }

  /**
   * Spatial vertex-clustering decimation that guarantees triangleCount <= maxTris.
   */
  private fun decimateMesh(mesh: IndexedMesh, maxTris: Int): IndexedMesh {
    var current = mesh
    var gridRes = 42
    while (current.triangleCount > maxTris && gridRes >= 14) {
      current = clusterDecimate(current, gridRes)
      gridRes = (gridRes * 0.82f).roundToInt()
    }
    if (current.triangleCount > maxTris) {
      // Hard cap triangle buffer if still slightly above target
      val cappedIndices = current.indices.copyOf(maxTris * 3)
      current = IndexedMesh(current.positions, current.normals, cappedIndices)
    }
    return current
  }

  private fun clusterDecimate(mesh: IndexedMesh, gridRes: Int): IndexedMesh {
    val clusterMap = HashMap<Long, Int>(mesh.vertexCount / 2)
    val sumX = ArrayList<Float>()
    val sumY = ArrayList<Float>()
    val sumZ = ArrayList<Float>()
    val counts = ArrayList<Int>()
    val remap = IntArray(mesh.vertexCount)

    val spanX = 2f * HALF_X
    val spanY = MAX_Y - MIN_Y
    val spanZ = 2f * HALF_Z

    for (v in 0 until mesh.vertexCount) {
      val x = mesh.positions[v * 3]
      val y = mesh.positions[v * 3 + 1]
      val z = mesh.positions[v * 3 + 2]
      val gx = (((x + HALF_X) / spanX) * gridRes).toInt().coerceIn(0, gridRes)
      val gy = (((y - MIN_Y) / spanY) * gridRes).toInt().coerceIn(0, gridRes)
      val gz = (((z + HALF_Z) / spanZ) * gridRes).toInt().coerceIn(0, gridRes)
      val key = (gz.toLong() shl 24) or (gy.toLong() shl 12) or gx.toLong()
      val cid = clusterMap[key]
      if (cid == null) {
        val nextId = sumX.size
        clusterMap[key] = nextId
        sumX.add(x)
        sumY.add(y)
        sumZ.add(z)
        counts.add(1)
        remap[v] = nextId
      } else {
        sumX[cid] += x
        sumY[cid] += y
        sumZ[cid] += z
        counts[cid] += 1
        remap[v] = cid
      }
    }

    val newVerts = FloatArray(sumX.size * 3)
    for (i in sumX.indices) {
      val c = counts[i].toFloat()
      newVerts[i * 3] = sumX[i] / c
      newVerts[i * 3 + 1] = sumY[i] / c
      newVerts[i * 3 + 2] = sumZ[i] / c
    }

    val newIndices = ArrayList<Int>(mesh.indices.size)
    var i = 0
    while (i + 2 < mesh.indices.size) {
      val a = remap[mesh.indices[i]]
      val b = remap[mesh.indices[i + 1]]
      val c = remap[mesh.indices[i + 2]]
      if (a != b && b != c && a != c) {
        newIndices.add(a)
        newIndices.add(b)
        newIndices.add(c)
      }
      i += 3
    }

    val idxArr = newIndices.toIntArray()
    val norms = computeSmoothNormals(newVerts, idxArr)
    return IndexedMesh(newVerts, norms, idxArr)
  }

  /**
   * Generates spherical/cylindrical UV coordinates and projects multi-view pixel colors
   * from the best-aligned normalized camera angles into a clean PNG texture atlas.
   */
  private fun bakeMultiViewTextureAtlas(
    mesh: IndexedMesh,
    views: List<ViewRig>,
  ): Pair<FloatArray, ByteArray> {
    val uvs = FloatArray(mesh.vertexCount * 2)
    for (v in 0 until mesh.vertexCount) {
      val x = mesh.positions[v * 3]
      val y = mesh.positions[v * 3 + 1]
      val z = mesh.positions[v * 3 + 2]
      val theta = atan2(x, z) // -PI..PI
      val u = ((theta + PI.toFloat()) / (2f * PI.toFloat())).coerceIn(0.001f, 0.999f)
      val vCoord = (1f - ((y - MIN_Y) / (MAX_Y - MIN_Y))).coerceIn(0.001f, 0.999f)
      uvs[v * 2] = u
      uvs[v * 2 + 1] = vCoord
    }

    val atlas = Bitmap.createBitmap(ATLAS_SIZE, ATLAS_SIZE, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(atlas)
    canvas.drawColor(Color.rgb(42, 48, 58))

    // Paint each triangle onto the atlas by sampling its dominant camera angle
    val paint = Paint().apply { isAntiAlias = false; style = Paint.Style.FILL }
    val camDist = 2.6f
    val focal = 1.55f

    val path = android.graphics.Path()
    var i = 0
    while (i + 2 < mesh.indices.size) {
      val ia = mesh.indices[i]
      val ib = mesh.indices[i + 1]
      val ic = mesh.indices[i + 2]

      val cx = (mesh.positions[ia * 3] + mesh.positions[ib * 3] + mesh.positions[ic * 3]) / 3f
      val cy = (mesh.positions[ia * 3 + 1] + mesh.positions[ib * 3 + 1] + mesh.positions[ic * 3 + 1]) / 3f
      val cz = (mesh.positions[ia * 3 + 2] + mesh.positions[ib * 3 + 2] + mesh.positions[ic * 3 + 2]) / 3f

      val nx = (mesh.normals[ia * 3] + mesh.normals[ib * 3] + mesh.normals[ic * 3]) / 3f
      val ny = (mesh.normals[ia * 3 + 1] + mesh.normals[ib * 3 + 1] + mesh.normals[ic * 3 + 1]) / 3f
      val nz = (mesh.normals[ia * 3 + 2] + mesh.normals[ib * 3 + 2] + mesh.normals[ic * 3 + 2]) / 3f

      var bestView = views[0]
      var bestScore = Float.NEGATIVE_INFINITY
      for (v in views) {
        val dot = nx * v.viewDirX + ny * v.viewDirY + nz * v.viewDirZ
        if (dot > bestScore) {
          bestScore = dot
          bestView = v
        }
      }

      // Project centroid into bestView bitmap
      val camX = cx * bestView.cosA - cz * bestView.sinA
      val camZ = cx * bestView.sinA + cz * bestView.cosA
      val camY = cy - 0.12f * (camDist - camZ) * 0.25f
      val depth = max(0.35f, camDist - camZ)
      val pu = (0.5f + (camX * focal) / (depth * 1.45f)).coerceIn(0f, 1f)
      val pv = (0.54f - (camY * focal) / (depth * 1.45f)).coerceIn(0f, 1f)

      val px = (pu * (bestView.bitmap.width - 1)).toInt()
      val py = (pv * (bestView.bitmap.height - 1)).toInt()
      paint.color = bestView.bitmap.getPixel(px, py)

      val u0 = uvs[ia * 2] * ATLAS_SIZE
      val v0 = uvs[ia * 2 + 1] * ATLAS_SIZE
      val u1 = uvs[ib * 2] * ATLAS_SIZE
      val v1 = uvs[ib * 2 + 1] * ATLAS_SIZE
      val u2 = uvs[ic * 2] * ATLAS_SIZE
      val v2 = uvs[ic * 2 + 1] * ATLAS_SIZE

      // Skip seam-wrapping triangles across u=0/1 boundary in atlas draw
      if (abs(u0 - u1) < ATLAS_SIZE * 0.45f && abs(u1 - u2) < ATLAS_SIZE * 0.45f) {
        path.reset()
        path.moveTo(u0, v0)
        path.lineTo(u1, v1)
        path.lineTo(u2, v2)
        path.close()
        canvas.drawPath(path, paint)
      }
      i += 3
    }

    val pngOut = ByteArrayOutputStream(256 * 1024)
    atlas.compress(Bitmap.CompressFormat.PNG, 90, pngOut)
    atlas.recycle()
    return Pair(uvs, pngOut.toByteArray())
  }
}
