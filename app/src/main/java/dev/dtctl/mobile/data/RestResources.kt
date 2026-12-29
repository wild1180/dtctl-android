package dev.dtctl.mobile.data

import kotlinx.serialization.json.JsonObject

enum class Paging { NONE, PAGE_KEY, OFFSET }

/** A simple JSON-list endpoint. Each list item is shown as a row and its own JSON is the detail view. */
data class RestSpec(
    val path: String,
    val listKey: String,
    val paging: Paging,
    val id: (JsonObject) -> String,
    val title: (JsonObject) -> String,
    val subtitle: (JsonObject) -> String,
    val searchParam: String? = null,
    val extraParams: List<Pair<String, String>> = emptyList(),
)

object RestSpecs {
    val slos = RestSpec(
        path = "/platform/slo/v1/slos",
        listKey = "slos",
        paging = Paging.PAGE_KEY,
        id = { it.s("id") ?: it.toString().hashCode().toString() },
        title = { it.s("name") ?: "(unnamed)" },
        subtitle = { it.s("description") ?: "" },
    )

    val workflows = RestSpec(
        path = "/platform/automation/v1/workflows",
        listKey = "results",
        paging = Paging.OFFSET,
        id = { it.s("id") ?: it.toString().hashCode().toString() },
        title = { it.s("title") ?: "(untitled)" },
        subtitle = {
            listOfNotNull(
                if (it.s("isDeployed") == "true") "deployed" else "not deployed",
                it.s("ownerType"),
                it.s("description")?.take(60),
            ).joinToString(" \u00B7 ")
        },
        searchParam = "search",
    )

    val buckets = RestSpec(
        path = "/platform/storage/management/v1/bucket-definitions",
        listKey = "buckets",
        paging = Paging.NONE,
        id = { it.s("bucketName") ?: it.toString().hashCode().toString() },
        title = { it.s("displayName") ?: it.s("bucketName") ?: "(unnamed)" },
        subtitle = {
            listOfNotNull(
                it.s("table"),
                it.s("retentionDays")?.let { d -> "$d days" },
                it.s("status"),
            ).joinToString(" \u00B7 ")
        },
        extraParams = listOf("add-fields" to "records"),
    )
}
