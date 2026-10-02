package org.example.project.util

/**
 * Opens [url] in the platform's own browser — never inside the app. Used only to send someone to
 * the web app to sign up and pay (see `SETUP.md` "Paid cloud sync"): the native apps never embed
 * a payment flow, so there is nothing here for App Store / Play Store review to find.
 */
expect object UrlOpener {
    fun open(url: String)
}
