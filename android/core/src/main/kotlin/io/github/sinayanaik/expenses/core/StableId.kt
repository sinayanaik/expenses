package io.github.sinayanaik.expenses.core

import java.security.MessageDigest

/** Same text -> same UUID on every device and on the web: stableId() in js/db.js. */
fun stableId(text: String): String {
    val x = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        .take(16).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    return "${x.substring(0, 8)}-${x.substring(8, 12)}-${x.substring(12, 16)}-${x.substring(16, 20)}-${x.substring(20)}"
}
