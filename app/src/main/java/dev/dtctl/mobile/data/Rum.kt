package dev.dtctl.mobile.data

import com.dynatrace.android.agent.Dynatrace
import com.dynatrace.android.agent.UserActionConfiguration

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
