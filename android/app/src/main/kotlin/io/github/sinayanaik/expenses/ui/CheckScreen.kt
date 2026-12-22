package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.MainViewModel
import io.github.sinayanaik.expenses.canBeTicked
import io.github.sinayanaik.expenses.data.Home
import io.github.sinayanaik.expenses.data.Review
import io.github.sinayanaik.expenses.doubt

/** Every waiting payment, to save or skip many at once. */
@Composable
fun CheckScreen(home: Home?, model: MainViewModel, onOpen: (Review) -> Unit, onBack: () -> Unit) = Scaffold { inner ->
    Column(Modifier.padding(inner).fillMaxSize()) {
        PageTitle("Check payments", onBack)
        if (home == null) return@Column
        val ticked = home.waiting.filter { model.isTicked(it) }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (home.waiting.isEmpty()) item { Note("Nothing is waiting. Everything found was saved or skipped.") }
            else item {
                Note("Save keeps the ticked ones as they are shown here. Tap a payment to change it or to choose its category: other payments to the same shop then get it too.")
                TextButton({ if (ticked.isEmpty()) model.tickTheSureOnes() else model.untickAll(home) }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (ticked.isEmpty()) "Tick the sure ones" else "Untick all")
                }
            }
            items(home.waiting, key = { it.id }) { r ->
                Payment(r, r.doubt, model.isTicked(r), onTick = { model.tick(r, it) }, onOpen = { onOpen(r) })
            }
        }
        if (home.waiting.isNotEmpty()) Buttons(ticked, home.waiting.size, onSkip = { model.skipTicked(ticked) }, onSave = { model.saveTicked(ticked) })
    }
}

@Composable
private fun Payment(r: Review, doubt: String?, ticked: Boolean, onTick: (Boolean) -> Unit, onOpen: () -> Unit) = Card(onOpen, Modifier.fillMaxWidth()) {
    Row(Modifier.padding(end = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (r.canBeTicked) Checkbox(ticked, onTick, Modifier.semantics { contentDescription = "Tick ${r.title}" }) else Spacer(Modifier.width(48.dp))
        Column(Modifier.weight(1f)) {
            Text(r.title, style = MaterialTheme.typography.bodyLarge)
            Note("${if (r.draft.categoryId != null) details(r) else methodOf(r) ?: "Unknown card or account"} · ${shortDate(r.draft.date)}")
            if (r.draft.categoryId == null) Text("Choose a category", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            if (doubt != null) Text(doubt, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun Buttons(ticked: List<Review>, all: Int, onSkip: () -> Unit, onSave: () -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    var skipping by rememberSaveable { mutableStateOf(false) }
    val n = ticked.size
    Text("$n of $all ticked", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    TextButton({ skipping = true }, enabled = n > 0) { Text("Skip $n") }
    Button(onSave, Modifier.padding(start = 8.dp), enabled = n > 0) { Text("Save $n") }
    if (skipping) Confirm("Skip ${counted(n, "ticked payment")} without saving? A scan can bring them back.", "Skip", onYes = { skipping = false; onSkip() }, onNo = { skipping = false })
}
