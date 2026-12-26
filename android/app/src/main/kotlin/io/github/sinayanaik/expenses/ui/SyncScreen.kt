package io.github.sinayanaik.expenses.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sinayanaik.expenses.SettingsViewModel
import io.github.sinayanaik.expenses.core.masked
import io.github.sinayanaik.expenses.sync.SyncStatus
import io.github.sinayanaik.expenses.words

/** Connect, sign in, then see how the sync is doing: one step at a time. */
@Composable
fun SyncScreen(model: SettingsViewModel, onBack: () -> Unit) = Scaffold { inner ->
    val sync by model.sync.collectAsStateWithLifecycle()
    Column(Modifier.padding(inner).fillMaxSize().imePadding()) {
        PageTitle("Sync", onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                sync.connection == null -> Connect(model)
                sync.email == null -> SignIn(model, ended = (sync.status as? SyncStatus.Failed)?.why)
                else -> Status(model, sync.email!!, sync.status)
            }
            sync.connection?.let { c ->
                Section("Connection") {
                    Text(c.url, style = MaterialTheme.typography.bodyMedium)
                    Note("Key ${masked(c.key)}. Kept only on this phone: it is not in a backup and not synced.")
                    Leave(model, signedIn = sync.email != null)
                }
            }
        }
    }
    model.unreachable?.let {
        Confirm("Could not reach ${it.url}. Is the address right, and the phone online? You can save it now and sign in later.", "Save anyway", onYes = model::connectAnyway, onNo = { model.unreachable = null }, no = "Go back")
    }
}

@Composable
private fun Problem(text: String?) { if (text != null) Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }

@Composable
private fun Connect(model: SettingsViewModel) = Section("Connect to your project") {
    var url by rememberSaveable { mutableStateOf("") }
    var key by rememberSaveable { mutableStateOf("") }
    var shown by rememberSaveable { mutableStateOf(false) }
    Text("The web app and this phone share one list of entries through your own Supabase project. Enter the same address and key as in the web app, under Settings, Sync connection.")
    OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("Project URL") }, placeholder = { Text("https://abcd1234.supabase.co") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
    OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text("Public key") }, placeholder = { Text("anon / publishable key") }, singleLine = true,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
    Toggle("Show the key", shown) { shown = it }
    Note("Never use the secret / service_role key. No project yet? The README of the web app says how to make one.")
    Problem(model.problem)
    Button({ model.connect(url, key) }, enabled = !model.busy) { Text(if (model.busy) "Checking…" else "Connect") }
}

@Composable
private fun SignIn(model: SettingsViewModel, ended: String?) = Section("Sign in to sync") {
    var email by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    val sentTo = model.codeSentTo
    if (sentTo == null) {
        Problem(ended)
        Text("Use the same email as in the web app. You get a code by email, no password.")
        OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), label = { Text("Email") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false))
        Problem(model.problem)
        Button({ code = ""; model.sendCode(email) }, enabled = !model.busy && '@' in email) { Text("Send code") }
    } else {
        Text("A code was sent to $sentTo.")
        OutlinedTextField(code, { text -> code = text.filter { it in '0'..'9' }.take(10) }, Modifier.fillMaxWidth(), label = { Text("Code") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        Note("What is on this phone and what is in your account are brought together. Nothing is lost, and the same SMS is not added twice.")
        Problem(model.problem)
        Button({ model.signIn(code) }, enabled = !model.busy && code.length >= 6) { Text(if (model.busy) "Signing in…" else "Sign in") }
        TextButton({ model.problem = null; model.codeSentTo = null }) { Text("Use another email or send a new code") }
    }
}

@Composable
private fun Status(model: SettingsViewModel, email: String, status: SyncStatus) = Section("Signed in as $email") {
    val waiting by model.toSend.collectAsStateWithLifecycle()
    val last by model.lastSync.collectAsStateWithLifecycle()
    Text(status.words, color = if (status is SyncStatus.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
    if (status == SyncStatus.Running) LinearProgressIndicator(Modifier.fillMaxWidth())
    Note("Last synced: ${last?.let { DateUtils.getRelativeTimeSpanString(it.toEpochMilli()) } ?: "never"} · ${counted(waiting, "change")} to send")
    Note("It syncs by itself after a change and when you open the app. Budgets and payments to review stay on this phone.")
    Button(model::syncNow, enabled = status != SyncStatus.Running) { Text("Sync now") }
}

@Composable
private fun Leave(model: SettingsViewModel, signedIn: Boolean) = Column {
    val waiting by model.toSend.collectAsStateWithLifecycle()
    val clears by model.joined.collectAsStateWithLifecycle()
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    if (signedIn) TextButton({ asking = "Sign out" }, enabled = !model.busy) { Text("Sign out", color = MaterialTheme.colorScheme.error) }
    TextButton({ asking = "Remove" }, enabled = !model.busy) { Text("Remove connection", color = MaterialTheme.colorScheme.error) }
    asking?.let { what ->
        Confirm((if (clears) "This clears the entries on this phone, and payments that wait for review. What was synced stays in your account." else "The entries on this phone stay.") +
            if (clears && waiting > 0) " ${counted(waiting, "change")} not synced yet will be lost." else "",
            what, onYes = { asking = null; model.signOut(disconnect = what == "Remove") }, onNo = { asking = null }, no = "Cancel")
    }
}
