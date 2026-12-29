package dev.dtctl.mobile.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import dev.dtctl.mobile.Category
import dev.dtctl.mobile.Kind
import dev.dtctl.mobile.data.TIME_RANGES
import dev.dtctl.mobile.MainViewModel
import dev.dtctl.mobile.UiState

@Composable
fun BrowseScreen(state: UiState, vm: MainViewModel, modifier: Modifier = Modifier) {
    if (state.active == null) {
        Text("Add a context on the Contexts tab to start browsing.", modifier.padding(16.dp))
        return
    }
    val detail = state.detail
    if (detail != null) {
        DetailView(detail.title, detail.body, detail.loading, detail.error, vm::closeDetail, modifier)
        return
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Category.entries.forEach { c ->
                FilterChip(selected = state.category == c, onClick = { vm.selectCategory(c) }, label = { Text(c.label) })
            }
        }

        val sections = state.category.kind == Kind.SECTIONS
        val topLevelSections = sections && state.schema == null && state.dqlView == null

        if (state.category.searchable) {
            OutlinedTextField(
                value = state.search, onValueChange = vm::setSearch,
                label = { Text("Search ${state.category.label.lowercase()} by name") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.submitSearch() }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }

        val view = state.dqlView
        val schema = state.schema
        if (view != null) {
            BackButton(label = view.label, onClick = { vm.backFromSub() })
            Text(view.description, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TIME_RANGES.forEach { r ->
                    FilterChip(selected = state.range == r, onClick = { vm.setRange(r) }, label = { Text("Last $r") })
                }
            }
        } else if (schema != null) {
            BackButton(label = schema.displayName.ifEmpty { schema.id }, onClick = { vm.backFromSub() })
        }

        state.listError?.let {
            Column(Modifier.padding(12.dp)) {
                Text(it, color = MaterialTheme.colorScheme.error)
                Button(onClick = { if (view != null) vm.setRange(state.range) else vm.refresh() }) { Text("Retry") }
            }
        }

        LazyColumn(Modifier.fillMaxSize()) {
            if (topLevelSections) {
                item { SectionHeader("Live data (DQL)") }
                items(state.category.views, key = { it.id }) { v ->
                    ListItem(
                        headlineContent = { Text(v.label) },
                        supportingContent = { Text(v.description) },
                        modifier = Modifier.clickable { vm.openView(v) },
                    )
                    HorizontalDivider()
                }
                item { SectionHeader("Configuration (settings)") }
                items(state.schemas, key = { it.id }) { s ->
                    ListItem(
                        headlineContent = { Text(s.displayName.ifEmpty { s.id }) },
                        supportingContent = { Text(s.id, fontSize = 12.sp) },
                        modifier = Modifier.clickable { vm.openSchema(s) },
                    )
                    HorizontalDivider()
                }
                if (!state.listLoading && state.listError == null && state.schemas.isEmpty()) {
                    item { Text("No ${state.category.label} settings schemas are visible to this token.", Modifier.padding(16.dp)) }
                }
            } else {
                items(state.items, key = { it.id }) { item ->
                    ListItem(
                        headlineContent = { Text(item.title) },
                        supportingContent = { if (item.subtitle.isNotEmpty()) Text(item.subtitle) },
                        modifier = Modifier.clickable { vm.openItem(item) },
                    )
                    HorizontalDivider()
                }
                if (state.nextPageKey != null && !state.listLoading) {
                    item { TextButton(onClick = vm::loadMore, modifier = Modifier.padding(8.dp)) { Text("Load more") } }
                }
                if (!state.listLoading && state.listError == null && state.items.isEmpty()) {
                    item { Text("Nothing found.", Modifier.padding(16.dp)) }
                }
            }
            if (state.listLoading) item { CircularProgressIndicator(Modifier.padding(16.dp)) }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

/** Back navigation button with an arrow slightly larger than the label text. */
@Composable
private fun BackButton(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Icon(
            Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(label)
    }
}

@Composable
private fun DetailView(title: String, body: String?, loading: Boolean, error: String?, onBack: () -> Boolean, modifier: Modifier) {
    Column(modifier.fillMaxSize().padding(12.dp)) {
        BackButton(label = "Back", onClick = { onBack() })
        Text(title, style = MaterialTheme.typography.titleMedium)
        when {
            loading -> CircularProgressIndicator(Modifier.padding(16.dp))
            error != null -> Text(error, color = MaterialTheme.colorScheme.error)
            body != null -> SelectionContainer {
                // Scrolls both ways so long JSON lines are readable without wrapping.
                Column(Modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
                    Text(body, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                }
            }
        }
    }
}
