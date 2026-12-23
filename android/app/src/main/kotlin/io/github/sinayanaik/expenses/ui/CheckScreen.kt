package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.runtime.rememberUpdatedState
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
import io.github.sinayanaik.expenses.needsALook

/** Every waiting payment, to save or skip many at once. */
@Composable
fun CheckScreen(home: Home?, model: MainViewModel, onOpen: (Review) -> Unit, onBack: () -> Unit, messages: @Composable () -> Unit = {}) {
    val ticked = home?.waiting.orEmpty().filter { model.isTicked(it) }
    val buttons = @Composable { if (home != null && home.waiting.isNotEmpty()) Buttons(ticked, home.waiting.size, onSkip = { model.skipTicked(ticked) }, onSave = { model.saveTicked(ticked) }) }
    Scaffold(bottomBar = buttons, snackbarHost = messages) { inner -> Column(Modifier.padding(inner).fillMaxSize()) {
        PageTitle("Check payments", onBack)
        if (home == null) return@Column
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (home.waiting.isEmpty()) item { Note("Nothing is waiting. Everything found was saved or skipped.") }
            else item {
                Note("$SWIPE_HINT Save keeps all the ticked ones as they are shown here.")
                TextButton({ if (ticked.isEmpty()) model.tickTheSureOnes() else model.untickAll(home) }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (ticked.isEmpty()) "Tick the sure ones" else "Untick all")
                }
            }
            items(home.waiting, key = { it.id }) { r ->
                ReviewSwipe(r, model::saveNow, model::skipNow, Modifier.animateItem()) { modifier ->
                    Payment(r, r.doubt, model.isTicked(r), modifier, onTick = { model.tick(r, it) }, onOpen = { onOpen(r) })
                }
            }
        }
    } }
}

internal const val SWIPE_HINT = "Swipe right to save, left to skip. Tap a payment to change it."

/** To the right: saved, or asked for what is missing. To the left: skipped. */
@Composable
internal fun ReviewSwipe(r: Review, onSave: suspend (Review) -> Boolean, onSkip: suspend (Review) -> Boolean, modifier: Modifier = Modifier, row: @Composable (Modifier) -> Unit) {
    val now by rememberUpdatedState(r)                           // its category can change while the row is here
    SwipeRow(
        right = when {
            r.needsALook -> Swipe("Check", CHANGE_COLOR) { onSave(now) }
            r.draft.categoryId == null -> Swipe("Choose category", CHANGE_COLOR) { onSave(now) }
            else -> Swipe("Save", SAVE_COLOR) { onSave(now) }
        },
        left = Swipe("Skip", SKIP_COLOR) { onSkip(now) }, modifier, row)
}

@Composable
private fun Payment(r: Review, doubt: String?, ticked: Boolean, modifier: Modifier, onTick: (Boolean) -> Unit, onOpen: () -> Unit) = Card(onOpen, modifier.fillMaxWidth()) {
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
private fun Buttons(ticked: List<Review>, all: Int, onSkip: () -> Unit, onSave: () -> Unit) = Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    var skipping by rememberSaveable { mutableStateOf(false) }
    val n = ticked.size
    Text("$n of $all ticked", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    TextButton({ skipping = true }, enabled = n > 0) { Text("Skip $n") }
    Button(onSave, Modifier.padding(start = 8.dp), enabled = n > 0) { Text("Save $n") }
    if (skipping) Confirm("Skip ${counted(n, "ticked payment")} without saving? A scan can bring them back.", "Skip", onYes = { skipping = false; onSkip() }, onNo = { skipping = false })
}
