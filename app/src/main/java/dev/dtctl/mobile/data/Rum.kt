package dev.dtctl.mobile.data

import com.dynatrace.android.agent.Dynatrace
import com.dynatrace.agent.api.SessionPropertyEventData
import com.dynatrace.agent.api.UserActionConfiguration

/**
 * The active context's name (a nickname for the tenant), reported to Dynatrace so RUM data can be filtered by it.
 * Both keys must be allowed in the frontend's "Capture properties" settings, or Dynatrace drops them at ingest:
 * allow `context_name` as both a session property and an event property.
 */
object RumContext {
    @Volatile
    var name: String? = null
        private set

    /** Records the active context and sends it as a session property (a session keeps one value per property). */
    fun set(contextName: String?) {
        name = contextName
        if (contextName == null) return
        try {
            Dynatrace.sendSessionPropertyEvent(
                SessionPropertyEventData().addSessionProperty("session_properties.context_name", contextName),
            )
        } catch (e: Throwable) {
            // monitoring problems never affect the app
        }
    }
}

/**
 * Runs [block] inside a custom-named Dynatrace user action, so the web requests it makes are grouped
 * under that name (the agent cannot rename individual requests). Monitoring problems never affect the app.
 */
inline fun <T> rumAction(name: String, block: () -> T): T {
    val action = try {
        Dynatrace.createUserAction(UserActionConfiguration(name))
    } catch (e: Throwable) {
        null
    }
    // Per-action property, so each action stays correct even in a session that switches contexts.
    RumContext.name?.let { ctx ->
        try {
            action?.addEventProperty("event_properties.context_name", ctx)
        } catch (e: Throwable) {
            // ignore
        }
    }
    try {
        return block()
    } finally {
        try {
            action?.complete()
        } catch (e: Throwable) {
            // ignore
        }
    }
}
