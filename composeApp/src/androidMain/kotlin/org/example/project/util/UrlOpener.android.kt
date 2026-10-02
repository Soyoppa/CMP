package org.example.project.util

import android.content.Intent
import android.net.Uri
import org.example.project.data.device.AndroidAppContext

actual object UrlOpener {
    actual fun open(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { AndroidAppContext.context.startActivity(intent) }
    }
}
