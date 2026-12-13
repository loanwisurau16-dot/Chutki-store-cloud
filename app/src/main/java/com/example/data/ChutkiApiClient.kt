package com.example.data

import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Cloudflare Worker client for the Chutki Store app.
 *
 * This is the transport/auth foundation for the D1 migration. It deliberately
 * keeps the JWT in private app preferences and never accepts a D1 credential.
 */
class ChutkiApiClient(context: Context) {
    private data class CachedRead(val payload: String, val savedAtMs: Long)
    private val readCache = ConcurrentHashMap<String, CachedRead>()
    private val readLocks = ConcurrentHashMap<String, Mutex>()
    private val earningsMutex = Mutex()
    private val sessionRefreshLock = Any()
    @Volatile private var lastTokenRotation: Triple<String, String, String>? = null
    @Volatile private var cachedEarningsPayload: JSONObject? = null
    @Volatile private var cachedEarningsAtMs: Long = 0L

    private fun invalidateEarningsCache() {
        cachedEarningsPayload = null
        cachedEarningsAtMs = 0L
    }

    private fun invalidateReadCache(vararg paths: String) {
        paths.forEach { readCache.remove(it) }
    }

    private fun clearReadCache() {
        readCache.clear()
    }
    private val preferences = context.applicationContext.getSharedPreferences(
        "chutki_store_cloudflare_session",
        Context.MODE_PRIVATE
    )

    val isSignedIn: Boolean
        get() = !preferences.getString(KEY_TOKEN, null).isNullOrBlank()

    val accessToken: String?
        get() = preferences.getString(KEY_TOKEN, null)

    val signedInEmail: String
        get() = preferences.getString(KEY_EMAIL, null).orEmpty()

    suspend fun login(email: String, password: String): JSONObject = withContext(Dispatchers.IO) {
        val result = request(
            method = "POST",
            path = "/api/auth/login",
            body = JSONObject()
                .put("email", email.trim())
                .put("password", password),
            authenticated = false
        )
        val user = result.optJSONObject("user")
            ?: throw ChutkiApiException("Login response did not include a user.")
        if (user.optString("role") != "store") {
            throw ChutkiApiException("This account is not a Store account.")
        }
        val token = result.optString("token")
        if (token.isBlank()) throw ChutkiApiException("Login response did not include a session token.")
        preferences.edit()
            .putString(KEY_TOKEN, token)
            .putString(KEY_USER_ID, user.optString("id"))
            .putString(KEY_EMAIL, user.optString("email"))
            .putString(KEY_NAME, user.optString("name"))
            .apply()
        lastTokenRotation = null
        invalidateEarningsCache()
        clearReadCache()
        result
    }

    suspend fun loginWithGoogleIdToken(idToken: String): JSONObject = withContext(Dispatchers.IO) {
        val result = request(
            method = "POST",
            path = "/api/auth/google",
            body = JSONObject().put("idToken", idToken).put("role", "store"),
            authenticated = false
        )
        val user = result.optJSONObject("user")
            ?: throw ChutkiApiException("Google login response did not include a user.")
        if (user.optString("role") != "store") {
            throw ChutkiApiException("This Google account is not a Store account.")
        }
        val token = result.optString("token")
        if (token.isBlank()) throw ChutkiApiException("Google login response did not include a session token.")
        preferences.edit()
            .putString(KEY_TOKEN, token)
            .putString(KEY_USER_ID, user.optString("id"))
            .putString(KEY_EMAIL, user.optString("email"))
            .putString(KEY_NAME, user.optString("name"))
            .apply()
        lastTokenRotation = null
        invalidateEarningsCache()
        clearReadCache()
        result
    }

    suspend fun getCurrentUser(): JSONObject = get("/api/auth/me")

    suspend fun resendStoreVerification(email: String): JSONObject =
        postPublic("/api/auth/store/resend-verification", JSONObject().put("email", email.trim()))

    suspend fun verifyStoreEmail(email: String, code: String): JSONObject = withContext(Dispatchers.IO) {
        val result = request(
            method = "POST",
            path = "/api/auth/store/verify-email",
            body = JSONObject().put("email", email.trim()).put("code", code.trim()),
            authenticated = false
        )
        val user = result.optJSONObject("user")
            ?: throw ChutkiApiException("Email verification response did not include a Store account.")
        if (!user.optString("role").equals("store", ignoreCase = true)) {
            throw ChutkiApiException("This verification response is not for a Store account.")
        }
        val token = result.optString("token")
        if (token.isBlank()) throw ChutkiApiException("Email verification response did not include a session token.")
        preferences.edit()
            .putString(KEY_TOKEN, token)
            .putString(KEY_USER_ID, user.optString("id"))
            .putString(KEY_EMAIL, user.optString("email"))
            .putString(KEY_NAME, user.optString("name"))
            .apply()
        lastTokenRotation = null
        invalidateEarningsCache()
        clearReadCache()
        result
    }

    suspend fun requestPasswordReset(email: String): JSONObject =
        postPublic("/api/auth/forgot-password", JSONObject().put("email", email.trim()))

    suspend fun submitStoreApplication(payload: JSONObject): JSONObject =
        postPublic("/api/store/applications", payload)



    suspend fun getStoreProfile(): JSONObject = get("/api/store/profile")

    suspend fun updateStoreProfile(payload: JSONObject): JSONObject =
        put("/api/store/profile", payload).also { invalidateReadCache("/api/store/profile") }

    suspend fun getOrders(cursor: Long? = null): JSONObject =
        if (cursor == null) {
            get("/api/store/orders")
        } else {
            withContext(Dispatchers.IO) {
                request("GET", "/api/store/orders?cursor=$cursor")
            }
        }

    /**
     * Read the Store's current orders directly from the Worker, bypassing the
     * short-lived UI cache. Used to reconcile a mutation whose HTTP response was
     * lost after the D1 transaction may already have committed.
     */
    suspend fun getOrdersFresh(): JSONObject = withContext(Dispatchers.IO) {
        invalidateReadCache("/api/store/orders")
        request("GET", "/api/store/orders")
    }

    suspend fun updateOrderStatus(orderId: String, status: String): JSONObject =
        post(
            "/api/store/orders/status",
            JSONObject().put("order_id", orderId).put("status", status)
        ).also { invalidateEarningsCache(); invalidateReadCache("/api/store/orders") }

    suspend fun rejectOrder(orderId: String, reason: String): JSONObject =
        post(
            "/api/store/orders/reject",
            JSONObject().put("order_id", orderId).put("reason", reason)
        ).also { invalidateEarningsCache(); invalidateReadCache("/api/store/orders") }

    suspend fun setStoreOpen(isOpen: Boolean): JSONObject =
        post("/api/store/open-status", JSONObject().put("is_open", isOpen))
            .also { invalidateReadCache("/api/store/profile") }

    suspend fun markOrderReady(orderId: String): JSONObject =
        post("/api/store/orders/ready-for-pickup", JSONObject().put("order_id", orderId))
            .also { invalidateEarningsCache(); invalidateReadCache("/api/store/orders") }

    // These three Store screens consume the same earnings payload. Coalesce their
    // polling into a short in-memory cache to avoid duplicate D1 reads on tab startup.
    suspend fun getEarnings(): JSONObject = withContext(Dispatchers.IO) {
        earningsMutex.withLock {
            val now = System.currentTimeMillis()
            val cached = cachedEarningsPayload
            if (cached != null && now - cachedEarningsAtMs < EARNINGS_CACHE_TTL_MS) {
                return@withLock JSONObject(cached.toString())
            }
            val fresh = request("GET", "/api/store/earnings")
            cachedEarningsPayload = JSONObject(fresh.toString())
            cachedEarningsAtMs = now
            JSONObject(fresh.toString())
        }
    }

    suspend fun getPayouts(): JSONObject = get("/api/store/payouts")

    suspend fun getFeedback(): JSONObject = get("/api/store/feedback")

    suspend fun getSecurityContext(): JSONObject = get("/api/store/security-context")

    suspend fun reportOrderSpam(orderId: String, customerId: String, phone: String, reason: String, riskScore: Int): JSONObject =
        post("/api/store/security/report", JSONObject()
            .put("order_id", orderId)
            .put("customer_id", customerId)
            .put("phone", phone)
            .put("reason", reason)
            .put("risk_score", riskScore))
            .also { invalidateReadCache("/api/store/security-context") }

    suspend fun clearOrderSpamFlag(orderId: String): JSONObject =
        post("/api/store/security/clear", JSONObject().put("order_id", orderId))
            .also { invalidateReadCache("/api/store/security-context") }


    suspend fun submitFeedback(payload: JSONObject): JSONObject =
        post("/api/store/feedback", payload)


    suspend fun requestPayout(amount: Double): JSONObject =
        post("/api/store/payouts", JSONObject().put("amount", amount))
            .also { invalidateEarningsCache() }

    suspend fun uploadProductImage(dataUrl: String): String = withContext(Dispatchers.IO) {
        val result = request("POST", "/api/store/images", JSONObject().put("data_url", dataUrl))
        result.optString("image_url").takeIf { it.startsWith("https://") }
            ?: throw ChutkiApiException("Image upload response was invalid.")
    }

    suspend fun getProducts(): JSONObject = get("/api/store/products")

    suspend fun createProduct(payload: JSONObject): JSONObject =
        post("/api/store/products", payload)

    suspend fun updateProduct(productId: String, payload: JSONObject): JSONObject =
        put("/api/store/products/${encodePathSegment(productId)}", payload)

    suspend fun updateProductInventory(productId: String, stock: Int? = null, available: Boolean? = null): JSONObject {
        require(stock == null || stock in 0..1_000_000) { "Stock quantity is outside the allowed range." }
        require(stock != null || available != null) { "Stock or listing status is required." }
        val payload = JSONObject().put("product_id", productId)
        if (stock != null) payload.put("stock", stock)
        if (available != null) payload.put("available", available)
        return post("/api/store/products/inventory", payload)
    }

    suspend fun deleteProduct(productId: String): JSONObject =
        delete("/api/store/products/${encodePathSegment(productId)}")

    fun signOut() {
        val token = preferences.getString(KEY_TOKEN, null).orEmpty()
        invalidateEarningsCache()
        clearReadCache()
        // Local logout is immediate; revoke the captured JWT asynchronously without blocking UI.
        preferences.edit().clear().apply()
        lastTokenRotation = null
        if (token.isNotBlank()) {
            Thread({
                var connection: HttpURLConnection? = null
                try {
                    connection = (URL(BASE_URL + "/api/auth/logout").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 2_500
                        readTimeout = 2_500
                        setRequestProperty("Accept", "application/json")
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        setRequestProperty("Authorization", "Bearer $token")
                        doOutput = true
                    }
                    connection.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
                    val status = connection.responseCode
                    val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                    stream?.close()
                } catch (_: Exception) {
                    // Local session is already cleared; JWT expires normally if the device is offline.
                } finally {
                    connection?.disconnect()
                }
            }, "chutki-store-session-revoke").apply { isDaemon = true }.start()
        }
    }

    private suspend fun postPublic(path: String, body: JSONObject): JSONObject =
        withContext(Dispatchers.IO) { request("POST", path, body, authenticated = false) }

    private suspend fun get(path: String): JSONObject = withContext(Dispatchers.IO) {
        val ttlMs = when (path) {
            "/api/store/orders" -> ORDERS_READ_CACHE_TTL_MS
            "/api/store/security-context" -> SECURITY_CONTEXT_READ_CACHE_TTL_MS
            "/api/store/profile" -> STORE_PROFILE_READ_CACHE_TTL_MS
            else -> 0L
        }
        if (ttlMs == 0L) return@withContext request("GET", path)
        val lock = readLocks.computeIfAbsent(path) { Mutex() }
        lock.withLock {
            val now = System.currentTimeMillis()
            val cached = readCache[path]
            if (cached != null && now - cached.savedAtMs < ttlMs) {
                return@withLock JSONObject(cached.payload)
            }
            val fresh = request("GET", path)
            readCache[path] = CachedRead(fresh.toString(), System.currentTimeMillis())
            JSONObject(fresh.toString())
        }
    }

    private suspend fun post(path: String, body: JSONObject): JSONObject =
        withContext(Dispatchers.IO) { request("POST", path, body) }

    private suspend fun put(path: String, body: JSONObject): JSONObject =
        withContext(Dispatchers.IO) { request("PUT", path, body) }

    private suspend fun delete(path: String): JSONObject =
        withContext(Dispatchers.IO) { request("DELETE", path) }

    private fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        authenticated: Boolean = true,
        tokenOverride: String? = null,
        allowRefresh: Boolean = true
    ): JSONObject {
        val token = if (authenticated) tokenOverride ?: accessToken else null
        val requestUserId = if (authenticated) preferences.getString(KEY_USER_ID, null) else null
        if (authenticated && token.isNullOrBlank()) {
            throw ChutkiApiException("Session expired. Please sign in again.", 401)
        }

        val connection = (URL(BASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            if (authenticated && !token.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $token")
            }
        }

        try {
            if (body != null) {
                connection.outputStream.use { output ->
                    output.write(body.toString().toByteArray(Charsets.UTF_8))
                }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { it.readText() }
            }.orEmpty()
            val json = if (text.isBlank()) JSONObject() else runCatching { JSONObject(text) }
                .getOrElse { throw ChutkiApiException("Server returned an invalid response.", status) }

            if (status == 401 && authenticated && allowRefresh &&
                !token.isNullOrBlank() && path != "/api/auth/refresh"
            ) {
                val renewedToken = try {
                    synchronized(sessionRefreshLock) {
                        val latestToken = accessToken.orEmpty()
                        val latestUserId = preferences.getString(KEY_USER_ID, null)
                        if (requestUserId.isNullOrBlank() || latestUserId != requestUserId) {
                            throw ChutkiApiException("Store session changed. Please retry.", 0)
                        }
                        if (latestToken != token) {
                            val rotation = lastTokenRotation
                            if (rotation?.first == token &&
                                rotation.second == latestToken &&
                                rotation.third == requestUserId
                            ) {
                                latestToken
                            } else {
                                throw ChutkiApiException("Store session changed. Please retry.", 0)
                            }
                        } else {
                            val refresh = request(
                                method = "POST",
                                path = "/api/auth/refresh",
                                body = JSONObject(),
                                authenticated = true,
                                tokenOverride = token,
                                allowRefresh = false
                            )
                            val renewed = refresh.optString("token").trim()
                            if (renewed.isBlank()) {
                                throw ChutkiApiException("Cloudflare did not return a renewed Store session.", 502)
                            }
                            if (accessToken != token || preferences.getString(KEY_USER_ID, null) != requestUserId) {
                                throw ChutkiApiException("Store session changed during renewal. Please retry.", 0)
                            }
                            preferences.edit().putString(KEY_TOKEN, renewed).apply()
                            lastTokenRotation = Triple(token, renewed, requestUserId)
                            renewed
                        }
                    }
                } catch (error: Exception) {
                    if (error is ChutkiApiException &&
                        (error.httpStatus == 401 || error.httpStatus == 403) &&
                        accessToken == token &&
                        preferences.getString(KEY_USER_ID, null) == requestUserId
                    ) {
                        preferences.edit().clear().apply()
                        lastTokenRotation = null
                        invalidateEarningsCache()
                    }
                    throw error
                }

                return request(
                    method = method,
                    path = path,
                    body = body,
                    authenticated = authenticated,
                    tokenOverride = renewedToken,
                    allowRefresh = false
                )
            }

            if (status !in 200..299 || json.optBoolean("success", true).not()) {
                if (status == 401 && authenticated && !allowRefresh &&
                    !token.isNullOrBlank() &&
                    accessToken == token &&
                    preferences.getString(KEY_USER_ID, null) == requestUserId
                ) {
                    preferences.edit().clear().apply()
                    lastTokenRotation = null
                    invalidateEarningsCache()
                }
                throw ChutkiApiException(
                    json.optString("message").ifBlank { "Request failed ($status)." },
                    status,
                    json.optString("code").takeIf { it.isNotBlank() }
                )
            }
            return json
        } finally {
            connection.disconnect()
        }
    }

    private fun encodePathSegment(value: String): String =
        java.net.URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

    companion object {
        // Public Worker origin only. JWT_SECRET and D1 credentials must never ship in the APK.
        const val BASE_URL = "https://chutki-api.nurhussainpramanik15.workers.dev"
        private const val KEY_TOKEN = "jwt"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_EMAIL = "email"
        private const val KEY_NAME = "name"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val EARNINGS_CACHE_TTL_MS = 5_000L
        private const val ORDERS_READ_CACHE_TTL_MS = 500L
        private const val SECURITY_CONTEXT_READ_CACHE_TTL_MS = 1_500L
        private const val STORE_PROFILE_READ_CACHE_TTL_MS = 2_500L
    }
}

class ChutkiApiException(
    message: String,
    val httpStatus: Int = 0,
    val code: String? = null
) : Exception(message)
