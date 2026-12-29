package dev.dtctl.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.dtctl.mobile.MainViewModel
import dev.dtctl.mobile.UiState

@Composable
fun ContextsScreen(state: UiState, vm: MainViewModel, modifier: Modifier = Modifier, openUrl: (String) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<String?>(null) }

    Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = { adding = true }, enabled = !state.signingIn) { Text("Add context") }
        if (state.signingIn) {
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Text("Waiting for browser sign-in. Finish in the browser, then return here.", Modifier.weight(1f))
                    TextButton(onClick = vm::cancelSignIn) { Text("Cancel") }
                }
            }
        }
        if (state.contexts.isEmpty()) {
            Text(
                "A context is a Dynatrace environment plus a platform token. Add one to start browsing.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.contexts, key = { it.name }) { c ->
                Card(onClick = { vm.switchContext(c.name) }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (c.name == state.activeName) "${c.name}  (active)" else c.name,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                "${c.url} \u00B7 ${if (c.isOAuth) "browser sign-in" else "platform token"}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        IconButton(onClick = { pendingDelete = c.name }) { Icon(Icons.Filled.Delete, "Delete ${c.name}") }
                    }
                }
            }
        }
    }

    if (adding) {
        AddContextDialog(
            onDismiss = { adding = false },
            onAddToken = { n, u, t -> vm.addContext(n, u, t).also { if (it == null) adding = false } },
            onSignIn = { n, u -> vm.signIn(n, u, openUrl).also { if (it == null) adding = false } },
        )
    }

    pendingDelete?.let { name ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete context?") },
            text = { Text("Removes '$name' and its stored token from this device.") },
            confirmButton = { TextButton(onClick = { vm.deleteContext(name); pendingDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AddContextDialog(
    onDismiss: () -> Unit,
    onAddToken: (String, String, String) -> String?,
    onSignIn: (String, String) -> String?,
) {
    var browser by remember { mutableStateOf(true) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var envSel by remember { mutableStateOf("prod") }
    var token by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add context") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = browser, onClick = { browser = true; error = null }, label = { Text("Browser sign-in") })
                    FilterChip(selected = !browser, onClick = { browser = false; error = null }, label = { Text("Platform token") })
                }
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("prod", "sprint", "dev").forEach { e ->
                        FilterChip(selected = envSel == e, onClick = { envSel = e; error = null }, label = { Text(e) })
                    }
                }
                OutlinedTextField(
                    url, { url = it }, label = { Text("Tenant ID or full URL") }, singleLine = true,
                    placeholder = { Text("abc12345") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                Text(
                    "A bare tenant ID becomes " + expandTenantUrl(url.ifBlank { "abc12345" }, envSel) +
                        ". A full URL is used as typed.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (browser) {
                    Text(
                        "Opens your browser to sign in to Dynatrace. Uses the same sign-in client as the dtctl CLI " +
                            "(it will show as \"dtctl\") and asks for read-only scopes. Works for prod, sprint and dev environments.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    OutlinedTextField(
                        token, { token = it }, label = { Text("Platform token (dt0s16...)") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    Text(
                        "Needs read scopes: document:documents:read, settings:objects:read, settings:schemas:read, slo:slos:read, " +
                            "automation:workflows:read, storage:bucket-definitions:read, storage:events:read, storage:metrics:read, " +
                            "storage:user.events:read, storage:user.sessions:read, storage:entities:read.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text("Credentials are stored encrypted on this device only.", style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = { error = if (browser) onSignIn(name, expandTenantUrl(url, envSel)) else onAddToken(name, expandTenantUrl(url, envSel), token) }) {
                Text(if (browser) "Sign in" else "Add")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A bare tenant ID (no dots or slashes) is expanded for the chosen environment; anything else is kept as typed. */
private fun expandTenantUrl(input: String, env: String): String {
    val t = input.trim().trimEnd('/')
    if (t.isEmpty() || t.contains('.') || t.contains('/') || t.contains(':')) return t
    val host = when (env) {
        "sprint" -> "sprint.apps.dynatracelabs.com"
        "dev" -> "dev.apps.dynatracelabs.com"
        else -> "apps.dynatrace.com"
    }
    return "https://$t.$host"
}
