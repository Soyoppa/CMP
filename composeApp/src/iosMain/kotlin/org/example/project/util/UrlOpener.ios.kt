package org.example.project.util

import platform.Foundation.NSURL
import platform.UIKit.UIApplication

actual object UrlOpener {
    actual fun open(url: String) {
        val target = NSURL(string = url) ?: return
        UIApplication.sharedApplication.openURL(target)
    }
}
