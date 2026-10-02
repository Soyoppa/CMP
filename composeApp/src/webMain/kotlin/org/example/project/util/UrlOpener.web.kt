package org.example.project.util

import kotlinx.browser.window

// Shared by the js and wasmJs targets (the Kotlin Gradle plugin's default hierarchy template
// wires both as children of webMain) — kotlinx.browser is identical on both.
actual object UrlOpener {
    actual fun open(url: String) {
        window.open(url, "_blank")
    }
}
