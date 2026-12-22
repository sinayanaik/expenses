package io.github.sinayanaik.expenses.core

import java.net.URI
import java.util.Base64

/** Your Supabase project. A port of checkConnection() in js/supabase.js. */
data class Connection(val url: String, val key: String)

/** Why a connection cannot be used, in words for the person who typed it. */
class BadConnection(message: String) : Exception(message)

/** The phone may hold only the public key. A secret key bypasses Row Level Security, so it is refused outright. */
fun checkConnection(url: String, key: String): Connection {
    fun refuse(why: String): Nothing = throw BadConnection(why)
    val k = key.trim()
    val u = runCatching { URI(url.trim().trimEnd('/')) }.getOrNull()
    if (u == null || u.scheme == null || u.host == null) refuse("The project URL is not a valid URL")
    if (!u.scheme.equals("https", ignoreCase = true)) refuse("The project URL must start with https://")
    if (u.rawPath.orEmpty().isNotEmpty() || u.rawQuery != null || u.rawFragment != null || u.rawUserInfo != null)
        refuse("Use just the project URL, e.g. https://abcd1234.supabase.co")
    if (k.isEmpty()) refuse("Enter the anon / publishable key")
    if (k.any { it <= ' ' || it > '~' }) refuse("The key has a space or another character that keys do not have. Copy it again")
    if (k.startsWith("sb_secret_") || jwtRole(k) == "service_role")
        refuse("That is a secret (service_role) key. Use the anon / publishable key: the secret key must never be in an app")
    return Connection("https://${u.host.lowercase()}${if (u.port == -1) "" else ":${u.port}"}", k)
}

private val ROLE = Regex(""""role"\s*:\s*"([^"]*)"""")

private fun jwtRole(key: String): String? = runCatching {
    ROLE.find(String(Base64.getUrlDecoder().decode(key.split('.')[1].trimEnd('='))))?.groupValues?.get(1)
}.getOrNull()

/** Enough to recognise a key, not to copy it. */
fun masked(key: String) = if (key.length > 14) "${key.take(8)}…${key.takeLast(4)}" else "••••••••"
