package org.example.project.util

/**
 * `?mode=signup` in the URL, read once at launch — how a mobile user redirected here by
 * [UrlOpener] lands straight on the sign-up form instead of sign-in. Always "sign in" on
 * platforms that never redirect here (there's no incoming URL to read).
 */
expect fun initialAuthModeIsSignUp(): Boolean
