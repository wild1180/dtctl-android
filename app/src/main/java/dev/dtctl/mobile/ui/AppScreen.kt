package dev.dtctl.mobile.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.dtctl.mobile.MainViewModel
import dev.dtctl.mobile.Tab

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScreen(vm: MainViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val androidContext = LocalContext.current
    val openUrl: (String) -> Unit = { url ->
        androidContext.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.message(null)
        }
    }

    // Back unwinds: detail -> view or schema list -> (default behaviour).
    BackHandler(enabled = state.tab == Tab.BROWSE && (state.detail != null || state.schema != null || state.dqlView != null)) {
        if (!vm.closeDetail()) vm.backFromSub()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("dtctl Mobile") },
                actions = { ContextSwitcher(state.contexts.map { it.name }, state.activeName, vm::switchContext) },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    modifier = Modifier.semantics { contentDescription = "Browse" },
                    selected = state.tab == Tab.BROWSE, onClick = { vm.selectTab(Tab.BROWSE) },
                    icon = { Icon(Icons.Filled.FolderOpen, null) }, label = { Text("Browse") },
                )
                NavigationBarItem(
                    modifier = Modifier.semantics { contentDescription = "Health" },
                    selected = state.tab == Tab.HEALTH, onClick = { vm.selectTab(Tab.HEALTH) },
                    icon = { Icon(Icons.Filled.HealthAndSafety, null) }, label = { Text("Health") },
                )
                NavigationBarItem(
                    modifier = Modifier.semantics { contentDescription = "Contexts" },
                    selected = state.tab == Tab.CONTEXTS, onClick = { vm.selectTab(Tab.CONTEXTS) },
                    icon = { Icon(Icons.Filled.Dns, null) }, label = { Text("Contexts") },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val mod = Modifier.padding(padding)
        when (state.tab) {
            Tab.BROWSE -> BrowseScreen(state, vm, mod)
            Tab.HEALTH -> HealthScreen(state, vm, mod)
            Tab.CONTEXTS -> ContextsScreen(state, vm, mod, openUrl = openUrl)
        }
    }
}

@Composable
private fun ContextSwitcher(names: List<String>, active: String?, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, enabled = names.isNotEmpty()) {
            Text(active ?: "No context")
            Icon(Icons.Filled.ExpandMore, "Switch context")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            names.forEach { n ->
                DropdownMenuItem(text = { Text(n) }, onClick = { open = false; onSelect(n) })
            }
        }
    }
}
