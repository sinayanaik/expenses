package io.github.sinayanaik.expenses.sync

import android.content.Context
import androidx.core.content.edit
import io.github.sinayanaik.expenses.core.Connection

/**
 * Your project's address and key, and the sign-in. Kept in the app's own files, which other apps cannot read and
 * Android does not back up: never in the database, a backup file or the sync.
 */
class Account(context: Context, name: String = "sync") {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private fun text(key: String) = prefs.getString(key, null)

    var connection: Connection?
        get() = text("url")?.let { url -> text("key")?.let { Connection(url, it) } }
        set(c) = prefs.edit(commit = true) { if (c == null) clear() else putString("url", c.url).putString("key", c.key) }

    /** Null when not signed in, or when the server ended it. */
    var session: Session?
        get() {
            return Session(text("user") ?: return null, text("email").orEmpty(), text("access") ?: return null, text("refresh") ?: return null, prefs.getLong("expires", 0))
        }
        set(s) = prefs.edit(commit = true) {
            if (s == null) for (key in listOf("user", "access", "refresh", "expires")) remove(key)      // the email stays, to fill in the form
            else putString("user", s.userId).putString("email", s.email).putString("access", s.accessToken).putString("refresh", s.refreshToken).putLong("expires", s.expiresAt)
        }

    val email: String get() = text("email").orEmpty()
}
