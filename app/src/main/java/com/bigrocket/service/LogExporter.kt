package com.bigrocket.service

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Gets the report off the device in one tap.
 *
 * The previous flow was "menu → ذخیره لاگ… → a system file picker → remember where it went →
 * find it again → attach it". Every extra step is a place where a field report silently never
 * happens, and a report that never arrives cannot be debugged. Sharing is the shortest path
 * from "it dropped again" to "here is the file", and it goes through whatever the user already
 * uses to talk to a person (Telegram, email, Drive).
 *
 * The file is written to the app's own cache and handed out through the FileProvider declared
 * for `cache/logs` - no storage permission, no access to anything else in the app.
 */
object LogExporter {
    const val PROVIDER_AUTHORITY_SUFFIX = ".files"
    private const val DIR = "logs"
    /** Reports are small; keeping a couple lets the user send the previous one too. */
    private const val KEEP_FILES = 3

    fun writeReport(context: Context): File {
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        prune(dir)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "bigrocket-report-$stamp.txt")
        file.writeText(AppLogger.exportText())
        return file
    }

    fun shareIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            context.packageName + PROVIDER_AUTHORITY_SUFFIX,
            file,
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "BigRocket diagnostic report")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "ارسال گزارش عیب‌یابی").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun prune(dir: File) {
        val old = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: return
        old.drop(KEEP_FILES - 1).forEach { runCatching { it.delete() } }
    }
}
