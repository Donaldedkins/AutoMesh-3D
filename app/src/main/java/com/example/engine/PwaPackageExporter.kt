package com.example.engine

import android.content.Context
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Packages the complete PWABuilder-ready web bundle (manifest.json, sw.js, index.html,
 * viewer.html, JS modules, and 192/512 icons) into a portable .zip archive.
 */
object PwaPackageExporter {

  private val pwaFiles =
    listOf(
      "pwa/manifest.json",
      "pwa/sw.js",
      "pwa/index.html",
      "pwa/viewer.html",
      "pwa/app.js",
      "pwa/js/studio-viewport.js",
      "pwa/icons/icon-192.png",
      "pwa/icons/icon-512.png",
    )

  suspend fun writePwaZip(context: Context, outputStream: OutputStream) =
    withContext(Dispatchers.IO) {
      ZipOutputStream(outputStream).use { zip ->
        for (assetPath in pwaFiles) {
          val entryName = assetPath.removePrefix("pwa/")
          zip.putNextEntry(ZipEntry(entryName))
          context.assets.open(assetPath).use { input -> input.copyTo(zip) }
          zip.closeEntry()
        }
      }
    }
}
