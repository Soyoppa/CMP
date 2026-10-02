package org.example.project.util

import kotlinx.browser.window

actual fun initialAuthModeIsSignUp(): Boolean =
    window.location.search.contains("mode=signup")
