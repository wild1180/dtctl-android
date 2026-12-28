package dev.dtctl.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
fun ContextsScreen(state: UiState, vm: MainViewModel, modifier: Modifier = Modifier) {
    var adding by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<String?>(null) }

    Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = { adding = true }) { Text("Add context") }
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
                            Text(c.url, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = { pendingDelete = c.name }) { Icon(Icons.Filled.Delete, "Delete ${c.name}") }
                    }
                }
            }
        }
    }

    if (adding) AddContextDialog(onDismiss = { adding = false }, onAdd = { n, u, t -> vm.addContext(n, u, t).also { if (it == null) adding = false } })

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
private fun AddContextDialog(onDismiss: () -> Unit, onAdd: (String, String, String) -> String?) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("https://") }
    var token by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add context") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(
                    url, { url = it }, label = { Text("Environment URL") }, singleLine = true,
                    placeholder = { Text("https://abc12345.apps.dynatrace.com") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    token, { token = it }, label = { Text("Platform token (dt0s16...)") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
                Text(
                    "Needs read scopes: document:documents:read, settings:objects:read, settings:schemas:read, " +
                        "storage:events:read, storage:buckets:read. Stored encrypted on this device only.",
                    style = MaterialTheme.typography.bodySmall,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = { error = onAdd(name, url, token) }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
