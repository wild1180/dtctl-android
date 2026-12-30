package dev.dtctl.mobile

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.dtctl.mobile.data.ContextStore
import dev.dtctl.mobile.data.DtClient
import dev.dtctl.mobile.data.DqlView
import dev.dtctl.mobile.data.DtContext
import dev.dtctl.mobile.data.OAuthLogin
import dev.dtctl.mobile.data.RestSpec
import dev.dtctl.mobile.data.RestSpecs
import dev.dtctl.mobile.data.ResourceItem
import dev.dtctl.mobile.data.RumContext
import dev.dtctl.mobile.data.rumAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch

enum class Kind { DOCUMENT, SECTIONS, REST, SETTINGS }

/** How each category is loaded. SECTIONS categories show canned DQL views plus the matching settings schemas. */
enum class Category(
    val label: String,
    val kind: Kind,
    val documentType: String? = null,
    val schemaId: String? = null,
    val searchable: Boolean = false,
) {
    NOTEBOOKS("Notebooks", Kind.DOCUMENT, documentType = "notebook", searchable = true),
    DASHBOARDS("Dashboards", Kind.DOCUMENT, documentType = "dashboard", searchable = true),
    SYNTHETIC("Synthetic", Kind.SECTIONS),
    RUM("RUM", Kind.SECTIONS),
    SLOS("SLOs", Kind.REST),
    WORKFLOWS("Workflows", Kind.REST, searchable = true),
    BUCKETS("Buckets", Kind.REST),
    ANOMALY_DETECTORS("Anomaly detectors", Kind.SETTINGS, schemaId = "builtin:davis.anomaly-detectors"),
    ;

    val restSpec: RestSpec?
        get() = when (this) {
            SLOS -> RestSpecs.slos
            WORKFLOWS -> RestSpecs.workflows
            BUCKETS -> RestSpecs.buckets
            else -> null
        }

    val views: List<DqlView>
        get() = when (this) {
            SYNTHETIC -> dev.dtctl.mobile.data.DqlViews.synthetic
            RUM -> dev.dtctl.mobile.data.DqlViews.rum
            else -> emptyList()
        }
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

    /** SECTIONS categories: the canned DQL view being shown, and its time range. */
    val dqlView: DqlView? = null,
    val range: String = "24h",

    val detail: DetailState? = null,

    val health: List<HealthCheck> = emptyList(),
    val healthRunning: Boolean = false,

    val signingIn: Boolean = false,

    val message: String? = null,
) {
    val active: DtContext? get() = contexts.firstOrNull { it.name == activeName }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ContextStore(app)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var listJob: Job? = null
    private var signInJob: Job? = null
    private val refreshMutex = Mutex()

    init {
        val contexts = store.load()
        val active = store.activeName?.takeIf { n -> contexts.any { it.name == n } } ?: contexts.firstOrNull()?.name
        _state.value = UiState(contexts = contexts, activeName = active, tab = if (contexts.isEmpty()) Tab.CONTEXTS else Tab.BROWSE)
        RumContext.set(active)
        if (active != null) loadCategory()
    }

    private fun client(): DtClient? = _state.value.active?.let { c -> DtClient(c) { freshToken(c.name) } }

    /**
     * The bearer token for a context. For browser sign-in contexts the short-lived access token is renewed
     * with the refresh token when it is within a minute of expiring, and the new tokens are stored.
     */
    private suspend fun freshToken(name: String): String = refreshMutex.withLock {
        val ctx = _state.value.contexts.firstOrNull { it.name == name } ?: throw IllegalStateException("Context '$name' was removed")
        val refresh = ctx.refreshToken
        if (refresh == null || ctx.expiresAtEpochSec - System.currentTimeMillis() / 1000 > 60) return@withLock ctx.token
        val t = try {
            OAuthLogin.refresh(ctx.url, refresh)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException("Sign-in expired for '$name'. Delete the context and sign in again. (${e.message})")
        }
        val updated = ctx.copy(token = t.access, refreshToken = t.refresh ?: refresh, expiresAtEpochSec = t.expiresAtEpochSec)
        val all = _state.value.contexts.map { if (it.name == name) updated else it }
        store.save(all)
        _state.update { it.copy(contexts = all) }
        updated.token
    }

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

    /**
     * Starts browser sign-in. Returns an error message if the input is unusable; otherwise sign-in continues in the
     * background (see [UiState.signingIn]) and the context is added when it succeeds.
     */
    fun signIn(name: String, url: String, openUrl: (String) -> Unit): String? {
        val cleanName = name.trim()
        val cleanUrl = url.trim().trimEnd('/')
        ContextStore.validateNameAndUrl(cleanName, cleanUrl)?.let { return it }
        if (!OAuthLogin.supports(cleanUrl)) {
            return "Browser sign-in supports prod (apps.dynatrace.com), sprint and dev environments only. Use a platform token for this URL."
        }
        if (_state.value.contexts.any { it.name == cleanName }) return "A context named '$cleanName' already exists"
        if (_state.value.signingIn) return "A sign-in is already in progress"
        _state.update { it.copy(signingIn = true) }
        signInJob = viewModelScope.launch {
            try {
                val t = OAuthLogin.login(cleanUrl, openUrl)
                val ctx = DtContext(cleanName, cleanUrl, t.access, refreshToken = t.refresh, expiresAtEpochSec = t.expiresAtEpochSec)
                val all = _state.value.contexts + ctx
                store.save(all)
                _state.update { it.copy(contexts = all) }
                switchContext(ctx.name)
                message("Signed in to $cleanName")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("Sign-in failed: ${e.message}")
            } finally {
                _state.update { it.copy(signingIn = false) }
            }
        }
        return null
    }

    fun cancelSignIn() {
        signInJob?.cancel()
    }

    fun deleteContext(name: String) {
        val all = _state.value.contexts.filterNot { it.name == name }
        store.save(all)
        val newActive = if (_state.value.activeName == name) all.firstOrNull()?.name else _state.value.activeName
        store.activeName = newActive
        _state.update { it.copy(contexts = all, activeName = newActive) }
        RumContext.set(newActive)
        resetBrowse()
        if (newActive != null) loadCategory()
    }

    fun switchContext(name: String) {
        if (_state.value.contexts.none { it.name == name }) return
        store.activeName = name
        _state.update { it.copy(activeName = name, health = emptyList(), tab = Tab.BROWSE) }
        RumContext.set(name)
        resetBrowse()
        loadCategory()
    }

    // ---- health ----------------------------------------------------------------------------

    /** Roughly what `dtctl doctor` verifies: reachability/auth, document access, DQL access, settings access. */
    fun runHealth() {
        val c = client() ?: return
        _state.update { it.copy(healthRunning = true, health = emptyList()) }
        viewModelScope.launch {
            // One user action around all three checks: the agent tracks a single open action at a time, so
            // a separate action per concurrent check gets its requests attached to the wrong action.
            val results = rumAction("Run health checks") {
                coroutineScope {
                    listOf(
                        async { check("Authentication / documents") { c.listDocuments("notebook", "", null); "Document API reachable, token accepted" } },
                        async { check("DQL query") { c.dql("data record(ok = true)"); "Query API returned a result" } },
                        async { check("Settings") { val n = c.listSchemas().size; "$n schemas visible" } },
                    ).map { it.await() }
                }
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
                schemas = emptyList(), schema = null, dqlView = null, detail = null)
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

    /** Leaves a DQL view or a schema's object list for the category's top level. Returns false if already there. */
    fun backFromSub(): Boolean {
        val st = _state.value
        if (st.schema == null && st.dqlView == null) return false
        listJob?.cancel()
        _state.update {
            it.copy(schema = null, dqlView = null, items = emptyList(), nextPageKey = null, listError = null, listLoading = false)
        }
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
        if (s.category.kind != Kind.SECTIONS) {
            loadMore()
            return
        }
        listJob?.cancel()
        _state.update { it.copy(listLoading = true, listError = null) }
        listJob = viewModelScope.launch {
            try {
                val synthetic = s.category == Category.SYNTHETIC
                val rows = rumAction(if (synthetic) "Load synthetic settings schemas" else "Load RUM settings schemas") { c.listSchemas() }.filter { if (synthetic) isSynthetic(it.id, it.displayName) else isRum(it.id, it.displayName) }
                    .map { SchemaRow(it.id, it.displayName) }.sortedBy { it.id }
                _state.update { it.copy(schemas = rows, listLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(listLoading = false, listError = e.message) }
            }
        }
    }

    fun openSchema(schema: SchemaRow) {
        _state.update { it.copy(schema = schema, dqlView = null, items = emptyList(), nextPageKey = null, listError = null) }
        loadMore()
    }

    fun openView(view: DqlView) {
        _state.update { it.copy(dqlView = view, schema = null, items = emptyList(), nextPageKey = null, listError = null) }
        loadView()
    }

    fun setRange(range: String) {
        _state.update { it.copy(range = range) }
        if (_state.value.dqlView != null) loadView()
    }

    private fun loadView() {
        val s = _state.value
        val c = client() ?: return
        val view = s.dqlView ?: return
        listJob?.cancel()
        _state.update { it.copy(items = emptyList(), listLoading = true, listError = null) }
        val ctxName = s.activeName
        listJob = viewModelScope.launch {
            try {
                val items = rumAction("Load ${view.label}") { c.dqlItems(view, s.range) }
                if (_state.value.activeName != ctxName || _state.value.dqlView?.id != view.id) return@launch
                _state.update { it.copy(items = items, listLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(listLoading = false, listError = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    /** Loads the first or next page of the current list (documents, REST resources, or settings objects). */
    fun loadMore() {
        val s = _state.value
        val c = client() ?: return
        if (s.listLoading) return
        val cat = s.category
        if (cat.kind == Kind.SECTIONS && s.schema == null) return
        _state.update { it.copy(listLoading = true, listError = null) }
        val ctxName = s.activeName
        listJob = viewModelScope.launch {
            try {
                val page = rumAction(if (cat.kind == Kind.SECTIONS) "Load ${s.schema!!.displayName.ifEmpty { s.schema!!.id }}" else "Load ${cat.label}") {
                    when (cat.kind) {
                        Kind.DOCUMENT -> c.listDocuments(cat.documentType!!, s.search, s.nextPageKey)
                        Kind.REST -> c.listRest(cat.restSpec!!, s.search, s.nextPageKey)
                        Kind.SETTINGS -> c.listSettingsObjects(cat.schemaId!!, s.nextPageKey)
                        Kind.SECTIONS -> c.listSettingsObjects(s.schema!!.id, s.nextPageKey)
                    }
                }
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
        // Items from REST lists and DQL views already carry their full JSON.
        if (item.raw != null) {
            _state.update { it.copy(detail = DetailState(item.title, body = item.raw, loading = false)) }
            return
        }
        _state.update { it.copy(detail = DetailState(item.title)) }
        viewModelScope.launch {
            try {
                val body = rumAction("Open ${s.category.label} item") {
                    if (s.category.kind == Kind.DOCUMENT) c.documentContent(item.id) else c.settingsObject(item.id)
                }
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
