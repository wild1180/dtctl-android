package dev.dtctl.mobile.data

import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * Browser sign-in using the same OAuth client, endpoints and redirect as the dtctl CLI
 * (authorization code + PKCE, loopback redirect on localhost:3232). The registered redirect is
 * `http://localhost:3232/auth/login`, so the app listens on that loopback port while the user
 * signs in in their browser. Prod, sprint and dev environments, each with its own dtctl client.
 */
object OAuthLogin {
    /** Per-environment sign-in endpoints and client, copied from dtctl (sdk/session/oauth_flow.go). */
    enum class Env(val authUrl: String, val tokenUrl: String, val clientId: String) {
        PROD("https://sso.dynatrace.com/oauth2/authorize", "https://token.dynatrace.com/sso/oauth2/token", "dt0s12.dtctl-prod"),
        SPRINT("https://sso-sprint.dynatracelabs.com/oauth2/authorize", "https://hard.token.dynatracelabs.com/sso/oauth2/token", "dt0s12.dtctl-sprint"),
        DEV("https://sso-dev.dynatracelabs.com/oauth2/authorize", "https://dev.token.dynatracelabs.com/sso/oauth2/token", "dt0s12.dtctl-dev"),
    }

    /** Which environment an environment URL belongs to, or null if browser sign-in does not support it. */
    fun envFor(envUrl: String): Env? {
        val u = envUrl.lowercase()
        return when {
            u.contains("sprint.apps.dynatracelabs.com") -> Env.SPRINT
            u.contains("dev.apps.dynatracelabs.com") -> Env.DEV
            u.contains("apps.dynatrace.com") -> Env.PROD
            else -> null
        }
    }
    private const val PORT = 3232
    private const val CALLBACK_PATH = "/auth/login"
    private const val REDIRECT_URI = "http://localhost:$PORT$CALLBACK_PATH"
    private const val LOGIN_TIMEOUT_MS = 5 * 60_000L

    /** Read-only scopes this app needs (a subset of what dtctl requests at its `readonly` safety level). */
    val SCOPES = listOf(
        "openid", "offline_access",
        "document:documents:read", "settings:objects:read", "settings:schemas:read", "slo:slos:read",
        "automation:workflows:read", "storage:bucket-definitions:read", "storage:buckets:read",
        "storage:events:read", "storage:metrics:read", "storage:user.events:read",
        "storage:user.sessions:read", "storage:entities:read",
    )

    data class Tokens(val access: String, val refresh: String?, val expiresAtEpochSec: Long)

    fun supports(envUrl: String) = envFor(envUrl) != null

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /** Runs the whole sign-in. [openUrl] must open the given URL in the user's browser. */
    suspend fun login(envUrl: String, openUrl: (String) -> Unit): Tokens = withContext(Dispatchers.IO) {
        val env = envFor(envUrl) ?: throw IOException("Browser sign-in does not support this URL")
        val verifier = randomUrlSafe(32)
        val challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        val state = randomUrlSafe(24)

        val server = try {
            ServerSocket(PORT, 1, InetAddress.getByName("127.0.0.1"))
        } catch (e: IOException) {
            throw IOException("Could not listen on localhost:$PORT for the sign-in redirect. Is another sign-in in progress?", e)
        }
        server.use { srv ->
            srv.soTimeout = 1000
            val authUrl = Uri.parse(env.authUrl).buildUpon()
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("client_id", env.clientId)
                .appendQueryParameter("redirect_uri", REDIRECT_URI)
                .appendQueryParameter("scope", SCOPES.joinToString(" "))
                .appendQueryParameter("state", state)
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("resource", envUrl)
                .build().toString()
            withContext(Dispatchers.Main) { openUrl(authUrl) }
            val code = waitForCode(srv, state)
            tokenRequest(
                env,
                FormBody.Builder()
                    .add("grant_type", "authorization_code")
                    .add("code", code)
                    .add("client_id", env.clientId)
                    .add("redirect_uri", REDIRECT_URI)
                    .add("code_verifier", verifier)
                    .build(),
            )
        }
    }

    suspend fun refresh(envUrl: String, refreshToken: String): Tokens = withContext(Dispatchers.IO) {
        val env = envFor(envUrl) ?: throw IOException("Browser sign-in does not support this URL")
        tokenRequest(
            env,
            FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", refreshToken)
                .add("client_id", env.clientId)
                .build(),
        )
    }

    // ---- internals -------------------------------------------------------------------------

    private suspend fun waitForCode(srv: ServerSocket, state: String): String {
        val deadline = System.currentTimeMillis() + LOGIN_TIMEOUT_MS
        while (true) {
            currentCoroutineContext().ensureActive() // lets the user cancel; accept() wakes every second
            if (System.currentTimeMillis() > deadline) throw IOException("Sign-in timed out")
            val sock = try {
                srv.accept()
            } catch (e: SocketTimeoutException) {
                continue
            }
            sock.use { handle(it, state) }?.let { return it }
        }
    }

    /** Handles one browser request. Returns the authorization code, or null for unrelated requests (favicon etc.). */
    private fun handle(sock: Socket, state: String): String? {
        sock.soTimeout = 5000
        val line = sock.getInputStream().bufferedReader().readLine() ?: return null
        val target = line.split(" ").getOrNull(1) ?: return null
        val uri = Uri.parse("http://localhost$target")
        if (uri.path != CALLBACK_PATH) {
            respond(sock, 404, "Not found")
            return null
        }
        val error = uri.getQueryParameter("error")
        if (error != null) {
            val msg = "$error: ${uri.getQueryParameter("error_description").orEmpty()}".trim()
            respond(sock, 400, "Sign-in failed. You can close this tab.")
            throw IOException("Sign-in was refused ($msg)")
        }
        if (uri.getQueryParameter("state") != state) {
            respond(sock, 400, "Sign-in failed (state mismatch). You can close this tab.")
            throw IOException("Sign-in response did not match the request (state mismatch)")
        }
        val code = uri.getQueryParameter("code")
        if (code.isNullOrEmpty()) {
            respond(sock, 400, "Sign-in failed (no code). You can close this tab.")
            throw IOException("Sign-in response had no authorization code")
        }
        respond(sock, 200, "Signed in. You can close this tab and return to dtctl Mobile.")
        return code
    }

    private fun respond(sock: Socket, status: Int, message: String) {
        val body = "<html><body style=\"font-family:sans-serif;padding:2em\"><h3>$message</h3></body></html>"
        val reason = if (status == 200) "OK" else if (status == 404) "Not Found" else "Bad Request"
        val bytes = body.toByteArray(Charsets.UTF_8)
        sock.getOutputStream().apply {
            write("HTTP/1.1 $status $reason\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(bytes)
            flush()
        }
    }

    private fun tokenRequest(env: Env, form: FormBody): Tokens {
        val req = Request.Builder().url(env.tokenUrl).post(form).header("Accept", "application/json").build()
        http.newCall(req).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IOException("Token request failed: HTTP ${r.code} $body".trim())
            val o = Json.parseToJsonElement(body).jsonObject
            val expiresIn = o["expires_in"]?.jsonPrimitive?.content?.toLongOrNull() ?: 300L
            return Tokens(
                access = o.getValue("access_token").jsonPrimitive.content,
                refresh = o["refresh_token"]?.jsonPrimitive?.content,
                expiresAtEpochSec = System.currentTimeMillis() / 1000 + expiresIn,
            )
        }
    }

    private fun randomUrlSafe(bytes: Int): String = b64(ByteArray(bytes).also { SecureRandom().nextBytes(it) })

    private fun b64(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
}
