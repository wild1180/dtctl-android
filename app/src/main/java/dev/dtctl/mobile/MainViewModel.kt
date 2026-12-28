package dev.dtctl.mobile

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.dtctl.mobile.data.ContextStore
import dev.dtctl.mobile.data.DtClient
import dev.dtctl.mobile.data.DtContext
import dev.dtctl.mobile.data.ResourceItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class Category(val label: String, val documentType: String?) {
    NOTEBOOKS("Notebooks", "notebook"),
    DASHBOARDS("Dashboards", "dashboard"),
    SYNTHETIC("Synthetic", null),
    RUM("RUM", null),
}

enum class Tab { BROWSE, HEALTH, CONTEXTS }

data class HealthCheck(val name: String, val ok: Boolean, val detail: String, val millis: Long)

data class SchemaRow(val id: String, val displayName: String)

data class DetailState(val title: String, val body: String? = null, val loading: Boolean = true, val error: String? = null)

data class UiState(
    val tab: Tab = Tab.BROWSE,
    val contexts: List<DtContext> = emptyList(),
    val activeName: String? = null,

    val category: Category = Category.NOTEBOOKS,
    val search: String = "",
    val items: List<ResourceItem> = emptyList(),
    val nextPageKey: String? = null,
    val listLoading: Boolean = false,
    val listError: String? = null,

    /** Settings-backed categories: the schemas found for the category, and the one being browsed. */
    val schemas: List<SchemaRow> = emptyList(),
    val schema: SchemaRow? = null,

    val detail: DetailState? = null,

    val health: List<HealthCheck> = emptyList(),
    val healthRunning: Boolean = false,

    val message: String? = null,
) {
    val active: DtContext? get() = contexts.firstOrNull { it.name == activeName }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ContextStore(app)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var listJob: Job? = null

    init {
        val contexts = store.load()
        val active = store.activeName?.takeIf { n -> contexts.any { it.name == n } } ?: contexts.firstOrNull()?.name
        _state.value = UiState(contexts = contexts, activeName = active, tab = if (contexts.isEmpty()) Tab.CONTEXTS else Tab.BROWSE)
        if (active != null) loadCategory()
    }

    private fun client(): DtClient? = _state.value.active?.let { DtClient(it) }

    fun message(text: String?) = _state.update { it.copy(message = text) }

    fun selectTab(tab: Tab) = _state.update { it.copy(tab = tab) }

    // ---- contexts --------------------------------------------------------------------------

    fun addContext(name: String, url: String, token: String): String? {
        val cleanUrl = url.trim().trimEnd('/')
        ContextStore.validate(name.trim(), cleanUrl, token.trim())?.let { return it }
        if (_state.value.contexts.any { it.name == name.trim() }) return "A context named '${name.trim()}' already exists"
        val ctx = DtContext(name.trim(), cleanUrl, token.trim())
        val all = _state.value.contexts + ctx
        store.save(all)
        _state.update { it.copy(contexts = all) }
        switchContext(ctx.name)
        return null
    }

    fun deleteContext(name: String) {
        val all = _state.value.contexts.filterNot { it.name == name }
        store.save(all)
        val newActive = if (_state.value.activeName == name) all.firstOrNull()?.name else _state.value.activeName
        store.activeName = newActive
        _state.update { it.copy(contexts = all, activeName = newActive) }
        resetBrowse()
        if (newActive != null) loadCategory()
    }

    fun switchContext(name: String) {
        if (_state.value.contexts.none { it.name == name }) return
        store.activeName = name
        _state.update { it.copy(activeName = name, health = emptyList(), tab = Tab.BROWSE) }
        resetBrowse()
        loadCategory()
    }

    // ---- health ----------------------------------------------------------------------------

    /** Roughly what `dtctl doctor` verifies: reachability/auth, document access, DQL access, settings access. */
    fun runHealth() {
        val c = client() ?: return
        _state.update { it.copy(healthRunning = true, health = emptyList()) }
        viewModelScope.launch {
            val results = coroutineScope {
                listOf(
                    async { check("Authentication / documents") { c.listDocuments("notebook", "", null); "Document API reachable, token accepted" } },
                    async { check("DQL query") { c.dql("data record(ok = true)"); "Query API returned a result" } },
                    async { check("Settings") { val n = c.listSchemas().size; "$n schemas visible" } },
                ).map { it.await() }
            }
            _state.update { it.copy(health = results, healthRunning = false) }
        }
    }

    private suspend fun check(name: String, block: suspend () -> String): HealthCheck {
        val start = System.currentTimeMillis()
        return try {
            val detail = block()
            HealthCheck(name, true, detail, System.currentTimeMillis() - start)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            HealthCheck(name, false, e.message ?: e.javaClass.simpleName, System.currentTimeMillis() - start)
        }
    }

    // ---- browsing --------------------------------------------------------------------------

    private fun resetBrowse() {
        listJob?.cancel()
        _state.update {
            it.copy(items = emptyList(), nextPageKey = null, listError = null, listLoading = false,
                schemas = emptyList(), schema = null, detail = null)
        }
    }

    fun selectCategory(category: Category) {
        _state.update { it.copy(category = category, search = "") }
        resetBrowse()
        loadCategory()
    }

    fun setSearch(text: String) = _state.update { it.copy(search = text) }

    fun submitSearch() {
        resetBrowse()
        loadCategory()
    }

    fun refresh() {
        resetBrowse()
        loadCategory()
    }

    /** Leaves the schema's object list for the schema list. Returns false if there was nothing to go back from. */
    fun backFromSchema(): Boolean {
        if (_state.value.schema == null) return false
        listJob?.cancel()
        _state.update { it.copy(schema = null, items = emptyList(), nextPageKey = null, listError = null, listLoading = false) }
        return true
    }

    fun closeDetail(): Boolean {
        if (_state.value.detail == null) return false
        _state.update { it.copy(detail = null) }
        return true
    }

    private fun loadCategory() {
        val s = _state.value
        val c = client() ?: return
        val docType = s.category.documentType
        if (docType != null) {
            loadMore()
        } else {
            listJob?.cancel()
            _state.update { it.copy(listLoading = true, listError = null) }
            listJob = viewModelScope.launch {
                try {
                    val synthetic = s.category == Category.SYNTHETIC
                    val rows = c.listSchemas().filter { if (synthetic) isSynthetic(it.id, it.displayName) else isRum(it.id, it.displayName) }
                        .map { SchemaRow(it.id, it.displayName) }.sortedBy { it.id }
                    _state.update { it.copy(schemas = rows, listLoading = false) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _state.update { it.copy(listLoading = false, listError = e.message) }
                }
            }
        }
    }

    fun openSchema(schema: SchemaRow) {
        _state.update { it.copy(schema = schema, items = emptyList(), nextPageKey = null, listError = null) }
        loadMore()
    }

    /** Loads the first or next page of the current list (documents, or settings objects of the open schema). */
    fun loadMore() {
        val s = _state.value
        val c = client() ?: return
        if (s.listLoading) return
        val docType = s.category.documentType
        if (docType == null && s.schema == null) return
        _state.update { it.copy(listLoading = true, listError = null) }
        val ctxName = s.activeName
        listJob = viewModelScope.launch {
            try {
                val page = if (docType != null) c.listDocuments(docType, s.search, s.nextPageKey)
                else c.listSettingsObjects(s.schema!!.id, s.nextPageKey)
                // Ignore results that arrive after the user switched context.
                if (_state.value.activeName != ctxName) return@launch
                _state.update { it.copy(items = it.items + page.items, nextPageKey = page.nextPageKey, listLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(listLoading = false, listError = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    fun openItem(item: ResourceItem) {
        val s = _state.value
        val c = client() ?: return
        _state.update { it.copy(detail = DetailState(item.title)) }
        viewModelScope.launch {
            try {
                val body = if (s.category.documentType != null) c.documentContent(item.id) else c.settingsObject(item.id)
                _state.update { st -> st.copy(detail = st.detail?.copy(body = body, loading = false)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { st -> st.copy(detail = st.detail?.copy(loading = false, error = e.message ?: e.javaClass.simpleName)) }
            }
        }
    }

    companion object {
        fun isSynthetic(id: String, name: String) =
            id.contains("synthetic", ignoreCase = true) || name.contains("synthetic", ignoreCase = true)

        private val RUM_ID = Regex("(^|[.:_-])rum([.:_-]|$)", RegexOption.IGNORE_CASE)

        fun isRum(id: String, name: String) =
            RUM_ID.containsMatchIn(id) || name.contains("real user", ignoreCase = true) ||
                Regex("\\bRUM\\b").containsMatchIn(name)
    }
}
