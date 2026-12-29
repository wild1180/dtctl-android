package dev.dtctl.mobile.data

import android.net.Uri
import android.util.Log
import dev.dtctl.mobile.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class DtApiException(val code: Int, message: String) : Exception(message)

private const val TAG = "dtctl"

/** One row in a resource list. */
/** [raw] holds the item's own pretty JSON when the list response already contains everything the detail view needs. */
data class ResourceItem(val id: String, val title: String, val subtitle: String, val raw: String? = null)

data class Page(val items: List<ResourceItem>, val nextPageKey: String?)

/** Direct, read-only client for the Dynatrace platform APIs that dtctl wraps. */
class DtClient(
    private val ctx: DtContext,
    /** Supplies the bearer token per request, so OAuth contexts can refresh an expiring access token. */
    private val token: suspend () -> String = { ctx.token },
) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val base = ctx.url.trimEnd('/')

    private fun url(path: String, params: List<Pair<String, String>> = emptyList()) =
        (base + path).toHttpUrl().newBuilder().apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build()

    private fun request(u: okhttp3.HttpUrl) =
        Request.Builder().url(u)
            .header("Accept", "application/json")

    private suspend fun execute(unsigned: Request): String {
        val req = unsigned.newBuilder().header("Authorization", "Bearer ${token()}").build()
        return send(req)
    }

    private suspend fun send(req: Request): String = withContext(Dispatchers.IO) {
        if (BuildConfig.DEBUG) Log.d(TAG, "--> ${req.method} ${req.url}")
        http.newCall(req).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) {
                Log.w(TAG, "<-- HTTP ${r.code} for ${req.method} ${req.url}\n$body")
                throw DtApiException(r.code, describe(r.code, body))
            }
            if (BuildConfig.DEBUG) Log.d(TAG, "<-- HTTP ${r.code} (${body.length} chars)")
            body
        }
    }

    private fun describe(code: Int, body: String): String {
        val detail = runCatching {
            val e = Json.parseToJsonElement(body).jsonObject["error"]?.jsonObject
            e?.get("message")?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        val hint = when (code) {
            401 -> "Token rejected (expired or invalid)."
            403 -> "Token is missing a required scope."
            404 -> "Not found."
            else -> ""
        }
        return listOfNotNull("HTTP $code", hint.ifEmpty { null }, detail).joinToString(" ")
    }

    private suspend fun getJson(path: String, params: List<Pair<String, String>> = emptyList()): JsonObject =
        Json.parseToJsonElement(execute(request(url(path, params)).get().build())).jsonObject

    // ---- Documents (notebooks, dashboards) -------------------------------------------------

    suspend fun listDocuments(type: String, search: String, pageKey: String?): Page {
        val params = mutableListOf<Pair<String, String>>()
        // The Document API drops filters on later pages unless they are re-sent, so always send them.
        val conds = mutableListOf("type=='${type.escapeFilter()}'")
        if (search.isNotBlank()) conds += "name contains '${search.trim().escapeFilter()}'"
        params += "filter" to conds.joinToString(" and ")
        params += "sort" to "-modificationInfo.lastModifiedTime"
        params += "page-size" to "50"
        if (pageKey != null) params += "page-key" to pageKey
        val obj = getJson("/platform/document/v1/documents", params)
        val items = obj["documents"]?.jsonArray.orEmpty().map {
            val d = it.jsonObject
            val modified = d["modificationInfo"]?.jsonObject?.get("lastModifiedTime")?.str()
            ResourceItem(
                id = d.getValue("id").str(),
                title = d["name"]?.str().orEmpty().ifEmpty { "(unnamed)" },
                subtitle = listOfNotNull(d["owner"]?.str(), modified?.take(10)).joinToString(" \u00B7 "),
            )
        }
        return Page(items, obj["nextPageKey"]?.str())
    }

    /** Pretty JSON of the document's content (the dashboard/notebook body). */
    suspend fun documentContent(id: String): String =
        pretty(execute(request(url("/platform/document/v1/documents/${Uri.encode(id)}/content")).get().build()))

    // ---- Settings (synthetic, RUM) ----------------------------------------------------------

    data class Schema(val id: String, val displayName: String)

    suspend fun listSchemas(): List<Schema> {
        val obj = getJson("/platform/classic/environment-api/v2/settings/schemas")
        return obj["items"]?.jsonArray.orEmpty().map {
            val s = it.jsonObject
            Schema(s.getValue("schemaId").str(), s["displayName"]?.str().orEmpty())
        }
    }

    suspend fun listSettingsObjects(schemaId: String, pageKey: String?): Page {
        val params = if (pageKey != null) {
            // The Settings API embeds every other parameter in nextPageKey and rejects them beside it.
            listOf("nextPageKey" to pageKey)
        } else {
            listOf(
                "schemaIds" to schemaId,
                "fields" to "objectId,scope,schemaId,summary,value,modificationInfo",
                "pageSize" to "50",
            )
        }
        val obj = getJson("/platform/classic/environment-api/v2/settings/objects", params)
        val items = obj["items"]?.jsonArray.orEmpty().map {
            val o = it.jsonObject
            val value = o["value"] as? JsonObject
            val scope = o["scope"]?.str().orEmpty()
            val title = o["summary"]?.str()?.takeIf { s -> s.isNotBlank() }
                ?: value?.get("name")?.str()?.takeIf { s -> s.isNotBlank() }
                ?: value?.get("title")?.str()?.takeIf { s -> s.isNotBlank() }
                ?: scope.takeIf { s -> s.isNotBlank() && s != "environment" }
                ?: o.getValue("objectId").str().take(24)
            val subtitle = listOfNotNull(
                scope.takeIf { s -> s.isNotBlank() && s != title }?.let { s -> "scope: $s" },
                valueBrief(value),
            ).joinToString(" \u00B7 ")
            ResourceItem(o.getValue("objectId").str(), title, subtitle)
        }
        return Page(items, obj["nextPageKey"]?.str())
    }

    /** A short one-line digest of a settings value: its first few simple fields, e.g. "frequencyMin: 15, enabled: true". */
    private fun valueBrief(value: JsonObject?): String? {
        if (value == null) return null
        val parts = value.entries.mapNotNull { (k, v) ->
            when (v) {
                is JsonPrimitive -> v.contentOrNull?.takeIf { c -> c.length <= 40 }?.let { c -> "$k: $c" }
                is JsonArray -> "$k: ${v.size}"
                else -> null
            }
        }.take(3)
        return parts.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    suspend fun settingsObject(objectId: String): String =
        pretty(
            execute(
                request(url("/platform/classic/environment-api/v2/settings/objects/${Uri.encode(objectId)}")).get().build(),
            ),
        )


    // ---- Simple REST lists (SLOs, workflows, buckets) -----------------------------------------

    suspend fun listRest(spec: RestSpec, search: String, pageKey: String?): Page {
        val params = mutableListOf<Pair<String, String>>()
        params += spec.extraParams
        when (spec.paging) {
            Paging.PAGE_KEY -> {
                params += "page-size" to "50"
                if (pageKey != null) params += "page-key" to pageKey
            }
            Paging.OFFSET -> {
                params += "limit" to "50"
                if (pageKey != null) params += "offset" to pageKey
            }
            Paging.NONE -> Unit
        }
        if (spec.searchParam != null && search.isNotBlank()) params += spec.searchParam to search.trim()
        val obj = getJson(spec.path, params)
        val rows = obj[spec.listKey]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }
        val items = rows.map { ResourceItem(spec.id(it), spec.title(it), spec.subtitle(it), prettyEl(it)) }
        val next = when (spec.paging) {
            Paging.PAGE_KEY -> obj["nextPageKey"]?.str()?.takeIf { it.isNotEmpty() }
            Paging.OFFSET -> {
                val offset = pageKey?.toIntOrNull() ?: 0
                val total = obj["count"]?.str()?.toIntOrNull() ?: 0
                (offset + rows.size).takeIf { rows.isNotEmpty() && it < total }?.toString()
            }
            Paging.NONE -> null
        }
        return Page(items, next)
    }

    // ---- DQL-backed views -----------------------------------------------------------------------

    suspend fun dqlItems(view: DqlView, range: String): List<ResourceItem> =
        dql(view.query(range)).mapIndexedNotNull { i, el ->
            val rec = el as? JsonObject ?: return@mapIndexedNotNull null
            ResourceItem("$i", view.title(rec), view.subtitle(rec), prettyEl(rec))
        }

    // ---- DQL (health check, and the base for RUM/synthetic record views) --------------------

    /** Runs a DQL query and returns the records. Polls until the query finishes. */
    suspend fun dql(query: String): JsonArray {
        if (BuildConfig.DEBUG) Log.d(TAG, "DQL query:\n$query")
        val body = JsonObject(mapOf("query" to JsonPrimitive(query), "requestTimeoutMilliseconds" to JsonPrimitive(30000)))
            .toString().toRequestBody("application/json".toMediaType())
        var resp = Json.parseToJsonElement(
            execute(request(url("/platform/storage/query/v1/query:execute")).post(body).build()),
        ).jsonObject
        var attempts = 0
        while (resp["state"]?.str() in setOf("RUNNING", "NOT_STARTED") && attempts++ < 60) {
            val token = resp["requestToken"]?.str() ?: break
            delay(500)
            resp = getJson("/platform/storage/query/v1/query:poll", listOf("request-token" to token))
        }
        if (resp["state"]?.str() != "SUCCEEDED") throw DtApiException(0, "Query ended in state ${resp["state"]?.str()}")
        return (resp["result"] as? JsonObject)?.get("records")?.jsonArray ?: JsonArray(emptyList())
    }

    // ---- helpers -----------------------------------------------------------------------------

    private fun String.escapeFilter() = replace("'", "\\'")

    private fun JsonElement.str(): String = (this as? JsonPrimitive)?.content.orEmpty()

    private fun pretty(raw: String): String = prettyEl(Json.parseToJsonElement(raw))

    private fun prettyEl(el: JsonElement): String =
        Json { prettyPrint = true }.encodeToString(JsonElement.serializer(), el)
}
