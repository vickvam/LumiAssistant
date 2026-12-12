package com.vickvam.lumi.core

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.MimeTypeMap
import com.vickvam.lumi.data.Attachment
import com.vickvam.lumi.data.newId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object Files {
    const val DOWNLOAD_SUBDIR = "LumiAssistant"

    /** Menyalin file pilihan user ke penyimpanan internal Lumi (tanpa batas ukuran). */
    suspend fun importUri(context: Context, uri: Uri, mediaDir: File): Attachment = withContext(Dispatchers.IO) {
        val cr = context.contentResolver
        var name = "file"
        var size = -1L
        cr.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0) name = c.getString(ni) ?: name
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
        }
        val mime = cr.getType(uri)
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
        val out = File(mediaDir, "att_${newId()}_${name.replace(Regex("[^A-Za-z0-9._-]"), "_")}")
        cr.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it, 64 * 1024) } }
            ?: throw IllegalStateException("Tidak bisa membuka file")
        Attachment(name = name, mime = mime, path = out.absolutePath, size = if (size > 0) size else out.length())
    }

    /** Simpan gambar hasil AI (data URL atau base64) ke penyimpanan internal. */
    suspend fun saveGeneratedImage(dataUrl: String, mediaDir: File): String? = withContext(Dispatchers.IO) {
        try {
            val ext = when {
                dataUrl.startsWith("data:image/jpeg") || dataUrl.startsWith("data:image/jpg") -> "jpg"
                dataUrl.startsWith("data:image/webp") -> "webp"
                else -> "png"
            }
            val bytes = if (dataUrl.startsWith("data:")) {
                Base64.decode(dataUrl.substringAfter(","), Base64.DEFAULT)
            } else if (dataUrl.startsWith("http")) {
                com.vickvam.lumi.api.Http.client.newCall(okhttp3.Request.Builder().url(dataUrl).build()).execute()
                    .use { it.body!!.bytes() }
            } else {
                Base64.decode(dataUrl, Base64.DEFAULT)
            }
            val f = File(mediaDir, "img_${newId()}.$ext")
            f.writeBytes(bytes)
            f.absolutePath
        } catch (e: Exception) {
            null
        }
    }

    fun mimeOf(name: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"

    /** Simpan file ke /Downloads/LumiAssistant (hanya dipanggil saat user menekan Unduh). */
    suspend fun saveToDownloads(context: Context, source: File, displayName: String, mime: String = mimeOf(displayName)): String =
        withContext(Dispatchers.IO) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + DOWNLOAD_SUBDIR)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val cr = context.contentResolver
            val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Gagal membuat file unduhan")
            cr.openOutputStream(uri)?.use { os -> source.inputStream().use { it.copyTo(os, 64 * 1024) } }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            cr.update(uri, values, null, null)
            "Download/$DOWNLOAD_SUBDIR/$displayName"
        }

    fun readTextLimited(path: String, maxChars: Int): Pair<String, Boolean> {
        val f = File(path)
        val sb = StringBuilder()
        f.bufferedReader().use { r ->
            val buf = CharArray(8192)
            while (sb.length < maxChars) {
                val n = r.read(buf)
                if (n < 0) return sb.toString() to false
                sb.append(buf, 0, n)
            }
        }
        return sb.substring(0, minOf(sb.length, maxChars)) to (f.length() > maxChars)
    }

    fun base64DataUrl(path: String, mime: String): String {
        val bos = ByteArrayOutputStream()
        File(path).inputStream().use { it.copyTo(bos) }
        return "data:$mime;base64," + Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
    }

    fun zip(files: List<Pair<String, ByteArray>>, out: File) {
        ZipOutputStream(out.outputStream()).use { zos ->
            files.forEach { (path, bytes) ->
                zos.putNextEntry(ZipEntry(path.trimStart('/')))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
    }

    fun humanSize(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format("%.1f GB", bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> String.format("%.1f MB", bytes / (1L shl 20).toDouble())
        bytes >= 1L shl 10 -> String.format("%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

/** Mendeteksi file proyek dalam jawaban AI: blok ```file:path/nama.ext */
object ProjectParser {
    private val FILE_BLOCK = Regex("```file:([^\\n`]+)\\n([\\s\\S]*?)```")

    fun extract(content: String): List<Pair<String, String>> =
        FILE_BLOCK.findAll(content).map { m ->
            m.groupValues[1].trim().trimStart('/') to m.groupValues[2].trimEnd('\n') + "\n"
        }.distinctBy { it.first }.toList()

    fun isAndroid(files: List<Pair<String, String>>): Boolean = files.any {
        val p = it.first.lowercase()
        p.endsWith("build.gradle") || p.endsWith("build.gradle.kts") || p.endsWith("androidmanifest.xml")
    }

    fun slug(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(30).ifEmpty { "proyek" }

    /** Workflow yang dipasang di repo proyek Android agar APK dibangun otomatis di GitHub. */
    val ANDROID_WORKFLOW = """
name: Lumi Build APK

on:
  push:
    branches: [main]
    paths-ignore:
      - "input/**"
  workflow_dispatch:

permissions:
  contents: write

jobs:
  build:
    runs-on: ubuntu-latest
    timeout-minutes: 40
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: "17"
      - uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: "8.11.1"
      - name: Build
        run: |
          set -o pipefail
          if [ -f gradlew ]; then chmod +x gradlew; ./gradlew assembleDebug --stacktrace 2>&1 | tee build.log; else gradle assembleDebug --stacktrace 2>&1 | tee build.log; fi
      - name: Release
        env:
          GH_TOKEN: ${'$'}{{ github.token }}
        run: |
          APK=${'$'}(find . -path "*outputs/apk/*" -name "*.apk" | head -1)
          cp "${'$'}APK" app-${'$'}{{ github.run_number }}.apk
          gh release create "build-${'$'}{{ github.run_number }}" app-${'$'}{{ github.run_number }}.apk --title "Build ${'$'}{{ github.run_number }}" --notes "Dibangun oleh Lumi Assistant" --latest
""".trimStart()
}
