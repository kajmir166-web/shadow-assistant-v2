package com.shadow.assistant.codegen

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Saves generated projects as plain files + a ZIP (for Downloads / sharing). All I/O runs on Dispatchers.IO. */
object ProjectStore {

    /** Writes the project folder under the app's private storage and returns it. */
    suspend fun saveFolder(ctx: Context, p: CodeProject): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "projects/${p.name}")
        p.files.forEach { f ->
            val target = File(dir, f.path)
            if (!target.canonicalPath.startsWith(dir.canonicalPath)) return@forEach // path-escape guard
            target.parentFile?.mkdirs()
            target.writeText(f.content, Charsets.UTF_8)
        }
        dir
    }

    private fun writeZip(p: CodeProject, out: java.io.OutputStream) {
        ZipOutputStream(out.buffered()).use { z ->
            p.files.forEach { f ->
                z.putNextEntry(ZipEntry("${p.name}/${f.path}"))
                z.write(f.content.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
    }

    /** Saves "<name>.zip" into Downloads/SHADOW (no storage permission needed on Android 10+). Returns a human path. */
    suspend fun exportToDownloads(ctx: Context, p: CodeProject): String = withContext(Dispatchers.IO) {
        val fileName = "${p.name}.zip"
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/SHADOW")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw java.io.IOException("Downloads-এ ফাইল তৈরি করা যায়নি।")
            ctx.contentResolver.openOutputStream(uri)?.use { writeZip(p, it) }
                ?: throw java.io.IOException("Downloads-এ লেখা যায়নি।")
            "Downloads/SHADOW/$fileName"
        } else {
            val f = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, fileName)
            f.outputStream().use { writeZip(p, it) }
            f.absolutePath
        }
    }

    /** Opens the Android share sheet with the project ZIP (via FileProvider). */
    suspend fun shareZip(ctx: Context, p: CodeProject): Intent = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "zips").apply { mkdirs() }
        val f = File(dir, "${p.name}.zip")
        f.outputStream().use { writeZip(p, it) }
        val uri: Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("application/zip")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            "Share ${p.name}"
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
