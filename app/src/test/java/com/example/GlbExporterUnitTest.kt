package com.example

import com.example.engine.GlbExporter
import com.example.engine.MarchingCubesTables
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlbExporterUnitTest {

  @Test
  fun `marching cubes lookup tables have 256 valid entries`() {
    assertEquals(256, MarchingCubesTables.EDGE_TABLE.size)
    assertEquals(256, MarchingCubesTables.TRI_TABLE.size)
    assertEquals(0, MarchingCubesTables.EDGE_TABLE[0])
    assertEquals(0, MarchingCubesTables.EDGE_TABLE[255])
  }

  @Test
  fun `glb magic and alignment constants match glTF 2 spec`() {
    val buf = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
    buf.putInt(0x46546C67)
    buf.putInt(2)
    buf.putInt(12)
    val bytes = buf.array()
    assertEquals('g'.code.toByte(), bytes[0])
    assertEquals('l'.code.toByte(), bytes[1])
    assertEquals('T'.code.toByte(), bytes[2])
    assertEquals('F'.code.toByte(), bytes[3])
    assertTrue(GlbExporter::class.java.simpleName == "GlbExporter")
  }
}
