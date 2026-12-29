package dev.dtctl.mobile.data

import kotlinx.serialization.json.JsonObject

/**
 * A canned, read-only DQL query shown as a list. [query] receives a DQL duration such as "24h".
 * Each result record becomes one row; tapping a row shows the whole record as JSON.
 * The queries were checked against a live tenant (synthetic events/metrics, user.events, user.sessions, dt.frontend.* metrics).
 */
data class DqlView(
    val id: String,
    val label: String,
    val description: String,
    val query: (range: String) -> String,
    val title: (JsonObject) -> String,
    val subtitle: (JsonObject) -> String,
)

val TIME_RANGES = listOf("1h", "24h", "7d")

object DqlViews {

    val synthetic = listOf(
        DqlView(
            id = "syn-http",
            label = "HTTP monitors",
            description = "Availability and response time per HTTP monitor, worst availability first.",
            query = { r ->
                """
                timeseries {avail = avg(dt.synthetic.http.availability), dur = avg(dt.synthetic.http.duration)}, from: now()-$r, by: {dt.entity.http_check}
                | lookup [fetch dt.entity.http_check | fields id, entity.name], sourceField: dt.entity.http_check, lookupField: id, prefix: "e."
                | fieldsAdd name = e.entity.name, availability = arrayAvg(avail), duration_ms = arrayAvg(dur)
                | fieldsRemove avail, dur, timeframe, interval, e.id, e.entity.name
                | sort availability asc, name asc
                | limit 200
                """.trimIndent()
            },
            title = { it.s("name") ?: it.s("dt.entity.http_check") ?: "(unnamed)" },
            subtitle = { "${fmtPercent(it.d("availability"))} available \u00B7 ${fmtMs(it.d("duration_ms"))}" },
        ),
        DqlView(
            id = "syn-browser",
            label = "Browser monitors",
            description = "Executions and failures per browser monitor, most failures first.",
            query = { r ->
                """
                fetch events, from: now()-$r
                | filter event.kind == "SYNTHETIC_EVENT" and event.type == "browser_monitor_execution"
                | summarize {runs = count(), failures = countIf(result.state == "FAIL")}, by: {monitor = monitor.name}
                | fieldsAdd success_rate = round(100.0 * (runs - failures) / runs, decimals: 1)
                | sort failures desc, runs desc
                | limit 200
                """.trimIndent()
            },
            title = { it.s("monitor") ?: "(unnamed)" },
            subtitle = { "${fmtPercent(it.d("success_rate"))} success \u00B7 ${fmtCount(it.d("failures"))} of ${fmtCount(it.d("runs"))} failed" },
        ),
        DqlView(
            id = "syn-failures",
            label = "Failed browser runs",
            description = "Most recent failed browser monitor executions.",
            query = { r ->
                """
                fetch events, from: now()-$r
                | filter event.kind == "SYNTHETIC_EVENT" and event.type == "browser_monitor_execution" and result.state == "FAIL"
                | sort timestamp desc
                | limit 100
                | fields timestamp, monitor = monitor.name, state = result.state, category = result.status.category, message = result.status.message, details = result.status.details, location = dt.entity.synthetic_location, test = dt.entity.synthetic_test
                """.trimIndent()
            },
            title = { it.s("monitor") ?: "(unnamed)" },
            subtitle = { listOfNotNull(fmtTime(it.s("timestamp")), it.s("category")).joinToString(" \u00B7 ") },
        ),
    )

    val rum = listOf(
        DqlView(
            id = "rum-frontends",
            label = "Frontends",
            description = "Errors, requests and average LCP per frontend (from dt.frontend.* metrics).",
            query = { r ->
                """
                timeseries {errors = sum(dt.frontend.error.count), reqs = sum(dt.frontend.request.count), lcp = avg(dt.frontend.web.page.largest_contentful_paint)}, from: now()-$r, by: {frontend.name}
                | fieldsAdd error_count = arraySum(errors), request_count = arraySum(reqs), lcp_ms = arrayAvg(lcp)
                | fieldsRemove errors, reqs, lcp, timeframe, interval
                | sort error_count desc
                | limit 100
                """.trimIndent()
            },
            title = { it.s("frontend.name") ?: "(no frontend dimension)" },
            subtitle = {
                "${fmtCount(it.d("error_count"))} errors \u00B7 ${fmtCount(it.d("request_count"))} requests \u00B7 LCP ${fmtMs(it.d("lcp_ms"))}"
            },
        ),
        DqlView(
            id = "rum-errors",
            label = "Error groups",
            description = "Most frequent frontend errors, grouped.",
            query = { r ->
                """
                fetch user.events, from: now()-$r
                | filter characteristics.has_error == true
                | summarize {count = count(), sessions = countDistinct(dt.rum.session.id)}, by: {error = dt.rum.error.grouping.name, frontend = frontend.name}
                | sort count desc
                | limit 100
                """.trimIndent()
            },
            title = { it.s("error") ?: "(ungrouped error)" },
            subtitle = {
                listOfNotNull(
                    "${fmtCount(it.d("count"))} events",
                    "${fmtCount(it.d("sessions"))} sessions",
                    it.s("frontend"),
                ).joinToString(" \u00B7 ")
            },
        ),
        DqlView(
            id = "rum-sessions",
            label = "Recent sessions",
            description = "Latest user sessions (real, synthetic and robot).",
            query = { r ->
                """
                fetch user.sessions, from: now()-$r
                | sort start_time desc
                | limit 100
                | fields start_time, session = dt.rum.session.id, user_type = dt.rum.user_type, os = os.name, browser = browser.name, device = device.type, duration, errors = error.count, events = event_count, end_reason, frontend = frontend.name
                """.trimIndent()
            },
            title = { listOfNotNull(fmtTime(it.s("start_time")), it.s("user_type")).joinToString(" \u00B7 ") },
            subtitle = {
                listOfNotNull(
                    it.s("browser") ?: it.s("os") ?: it.s("device"),
                    fmtNanos(it.d("duration")),
                    "${fmtCount(it.d("errors"))} errors",
                ).joinToString(" \u00B7 ")
            },
        ),
    )
}
