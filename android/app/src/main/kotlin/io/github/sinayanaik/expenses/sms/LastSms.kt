package io.github.sinayanaik.expenses.sms

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.time.Instant

/** When the last SMS was seen and what came of it, so a silent phone can be told apart from an ignored message. */
data class LastSms(val at: Instant, val outcome: String) {
    companion object {
        private fun prefs(context: Context) = context.getSharedPreferences("last_sms", Context.MODE_PRIVATE)

        fun save(context: Context, last: LastSms) =
            prefs(context).edit { putLong("at", last.at.toEpochMilli()).putString("outcome", last.outcome) }

        /** Calls [onChange] whenever another SMS is seen, until the returned function is called. */
        fun watch(context: Context, onChange: () -> Unit): () -> Unit {
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> onChange() }
            prefs(context).registerOnSharedPreferenceChangeListener(listener)
            return { prefs(context).unregisterOnSharedPreferenceChangeListener(listener) }
        }

        fun load(context: Context): LastSms? = prefs(context).run {
            getString("outcome", null)?.let { LastSms(Instant.ofEpochMilli(getLong("at", 0)), it) }
        }
    }
}
