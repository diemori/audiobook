package com.audiobook.reader.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * Hands [file] to Quick Share. Android has no official way to open it directly, so the known entry points are tried
 * first (Google's, then Samsung's), and otherwise the system share sheet, which lists it.
 */
fun quickShare(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    fun send(action: String = Intent.ACTION_SEND) = Intent(action)
        .setType("application/zip")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .apply { clipData = ClipData.newRawUri(file.name, uri) }

    val direct = listOf(
        send("com.google.android.gms.SHARE_NEARBY").setPackage("com.google.android.gms"),
        send().setPackage("com.samsung.android.app.sharelive"),
    )
    for (intent in direct) {
        try {
            context.startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
    context.startActivity(Intent.createChooser(send(), null))
}
