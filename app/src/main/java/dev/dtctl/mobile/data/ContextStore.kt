package dev.dtctl.mobile.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject

/**
 * A named Dynatrace environment plus the credential used to reach it (like a dtctl context).
 * Platform-token contexts have no [refreshToken]; for browser sign-in contexts [token] is a short-lived
 * access token that is renewed with [refreshToken] shortly before [expiresAtEpochSec].
 */
data class DtContext(
    val name: String,
    val url: String,
    val token: String,
    val refreshToken: String? = null,
    val expiresAtEpochSec: Long = 0,
) {
    val isOAuth: Boolean get() = refreshToken != null
}

/**
 * Persists contexts in EncryptedSharedPreferences (AES-256, key held in the Android Keystore).
 * Tokens never leave this store except as the Authorization header of requests to the context's own URL.
 */
class ContextStore(appContext: Context) {
    private val prefs = EncryptedSharedPreferences.create(
        appContext,
        "dtctl_contexts",
        MasterKey.Builder(appContext).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    fun load(): List<DtContext> {
        val raw = prefs.getString(KEY_CONTEXTS, null) ?: return emptyList()
        val arr = JSONArray(raw)
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            DtContext(
                o.getString("name"), o.getString("url"), o.getString("token"),
                refreshToken = o.optString("refresh", "").ifEmpty { null },
                expiresAtEpochSec = o.optLong("exp", 0),
            )
        }
    }

    fun save(contexts: List<DtContext>) {
        val arr = JSONArray()
        contexts.forEach {
            val o = JSONObject().put("name", it.name).put("url", it.url).put("token", it.token)
            it.refreshToken?.let { r -> o.put("refresh", r).put("exp", it.expiresAtEpochSec) }
            arr.put(o)
        }
        prefs.edit().putString(KEY_CONTEXTS, arr.toString()).apply()
    }

    var activeName: String?
        get() = prefs.getString(KEY_ACTIVE, null)
        set(value) = prefs.edit().putString(KEY_ACTIVE, value).apply()

    companion object {
        private const val KEY_CONTEXTS = "contexts"
        private const val KEY_ACTIVE = "active"

        private val NAME = Regex("[A-Za-z0-9][\\w.-]{0,63}")

        /** Returns an error message, or null when name and URL are acceptable. Mirrors dtctl-console's checks. */
        fun validateNameAndUrl(name: String, url: String): String? {
            if (!NAME.matches(name)) return "Name must start with a letter or digit and use only letters, digits, . _ -"
            if (!Regex("https://[A-Za-z0-9.-]+(:\\d+)?").matches(url.trimEnd('/'))) {
                return "URL must be a plain https://host address, e.g. https://abc12345.apps.dynatrace.com"
            }
            return null
        }

        fun validate(name: String, url: String, token: String): String? {
            validateNameAndUrl(name, url)?.let { return it }
            if (token.isBlank()) return "Platform token is required"
            return null
        }
    }
}
