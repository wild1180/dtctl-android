package dev.dtctl.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.dtctl.mobile.MainViewModel
import dev.dtctl.mobile.UiState

@Composable
fun HealthScreen(state: UiState, vm: MainViewModel, modifier: Modifier = Modifier) {
    // Run once when the tab opens for a context that has no results yet.
    LaunchedEffect(state.activeName) {
        if (state.active != null && state.health.isEmpty() && !state.healthRunning) vm.runHealth()
    }

    Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val active = state.active
        if (active == null) {
            Text("Add a context first.")
            return@Column
        }
        Text(active.name, style = MaterialTheme.typography.titleLarge)
        Text(active.url, style = MaterialTheme.typography.bodySmall)
        Button(onClick = vm::runHealth, enabled = !state.healthRunning) { Text("Run checks") }
        if (state.healthRunning) CircularProgressIndicator()
        state.health.forEach { c ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(
                        if (c.ok) Icons.Filled.CheckCircle else Icons.Filled.Error,
                        contentDescription = if (c.ok) "Passed" else "Failed",
                        tint = if (c.ok) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                    )
                    Column {
                        Text("${c.name}  \u00B7  ${c.millis} ms", style = MaterialTheme.typography.titleSmall)
                        Text(c.detail, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
