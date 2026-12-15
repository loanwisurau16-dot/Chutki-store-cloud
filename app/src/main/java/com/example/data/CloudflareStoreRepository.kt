package com.example.data

import android.content.Context
import com.example.model.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import org.json.JSONObject

/**
 * D1-backed Store repository. Only operations with an implemented Worker contract are enabled.
 * Legacy admin-only finance/fraud controls intentionally fail closed until their API routes exist.
 */
class CloudflareStoreRepository(context: Context) : StoreDataSource {
    private val api = ChutkiApiClient(context)
    private val sessionState = MutableStateFlow(AuthSession())

    // Multiple dashboard observers consume the same Worker snapshot. Coalesce
    // their simultaneous startup polls so Riders+Customers share one security
    // request and Admin settings+commission+ledger+summary share one earnings
    // request instead of issuing six duplicate calls.
    private val securityContextMutex = Mutex()
    private var securityContextCache: JSONObject? = null
    private var securityContextCachedAtMs: Long = 0L

    private val earningsMutex = Mutex()
    private var earningsCache: JSONObject? = null
    private var earningsCachedAtMs: Long = 0L

    private suspend fun getCachedSecurityContext(): JSONObject = securityContextMutex.withLock {
        val now = System.currentTimeMillis()
        val cached = securityContextCache
        if (cached != null && now - securityContextCachedAtMs in 0..STARTUP_POLL_DEDUPE_MS) {
            cached
        } else {
            api.getSecurityContext().also {
                securityContextCache = it
                securityContextCachedAtMs = System.currentTimeMillis()
            }
        }
    }

    private suspend fun getCachedEarnings(): JSONObject = earningsMutex.withLock {
        val now = System.currentTimeMillis()
        val cached = earningsCache
        if (cached != null && now - earningsCachedAtMs in 0..STARTUP_POLL_DEDUPE_MS) {
            cached
        } else {
            api.getEarnings().also {
                earningsCache = it
                earningsCachedAtMs = System.currentTimeMillis()
            }
        }
    }

    private fun verifiedStoreSession(uid: String, email: String, response: JSONObject): AuthSession {
        val store = response.optJSONObject("store")
            ?: throw ChutkiApiException("Store profile is missing from the verified account response.")
        val status = store.optString("status", "pending")
        val approved = store.optInt("approved") == 1 &&
            status.equals("active", ignoreCase = true) &&
            store.optInt("suspended") != 1
        return AuthSession(
            uid = uid,
            email = email,
            isEmailVerified = true,
            pendingStoreApproval = !approved,
            storeName = store.optString("name"),
            storeStatus = status,
            storeAdminNote = store.optString("admin_note"),
            storeSuspended = store.optInt("suspended") == 1
        )
    }

    private suspend fun loadVerifiedStoreSession(uid: String, email: String): AuthSession {
        // A missing Store profile is an explicit error, not an inferred pending approval:
        // "Store profile is missing from the verified account response."
        // /api/auth/me returns the verified user and authoritative Store profile together.
        // Network failures never imply Admin approval.
        val response = api.getCurrentUser()
        return verifiedStoreSession(uid, email, response)
    }

    // Push login/logout changes immediately; restore persisted sessions in the background.
    override val authSessionFlow: Flow<AuthSession> = channelFlow {
        launch { sessionState.collect { send(it) } }
        launch {
            while (true) {
                if (!api.isSignedIn) {
                    // Preserve the pending email-verification gate while there is no JWT yet.
                    if (!sessionState.value.requiresEmailVerification) {
                        StoreOrderPollingCache.clear(sessionState.value.uid)
                        sessionState.value = AuthSession()
                    }
                } else {
                    val sessionResult = runCatching {
                        // /api/auth/me now includes the authoritative Store profile
                        // so restoring one saved Store session needs a single network round-trip.
                        val meResponse = api.getCurrentUser()
                        val user = meResponse.optJSONObject("user") ?: JSONObject()
                        val uid = user.optString("id")
                        val email = user.optString("email")
                        if (user.optString("role").equals("store", ignoreCase = true)) {
                            verifiedStoreSession(uid, email, meResponse)
                        } else {
                            AuthSession(
                                uid = uid.takeIf { it.isNotBlank() },
                                email = email,
                                isEmailVerified = true
                            )
                        }
                    }
                    sessionResult.onSuccess { sessionState.value = it }
                    sessionResult.onFailure { error ->
                        // A timeout/offline response is not proof that the JWT expired.
                        if (error is ChutkiApiException && error.httpStatus == 401) {
                            StoreOrderPollingCache.clear(sessionState.value.uid)
                            api.signOut()
                            sessionState.value = AuthSession()
                        } else if (error is ChutkiApiException &&
                            error.httpStatus == 403 &&
                            error.code == "EMAIL_VERIFICATION_REQUIRED") {
                            val email = sessionState.value.email.ifBlank { api.signedInEmail }
                            StoreOrderPollingCache.clear(sessionState.value.uid)
                            api.signOut()
                            sessionState.value = AuthSession(
                                email = email,
                                pendingEmailVerification = true
                            )
                        }
                    }
                }
                delay(30_000)
            }
        }
    }

    override val authUidFlow: Flow<String?> = authSessionFlow.map { it.uid }

    override suspend fun signIn(email: String, password: String): Result<String> = runCatching {
        try {
            val result = api.login(email, password)
            val user = result.optJSONObject("user") ?: error("Invalid login response")
            if (!user.optString("role").equals("store", ignoreCase = true)) {
                api.signOut()
                error("This login is for approved Store Partner accounts only.")
            }
            val uid = user.optString("id")
            require(uid.isNotBlank()) { "User ID missing from login response" }
            sessionState.value = loadVerifiedStoreSession(uid, user.optString("email"))
            uid
        } catch (error: ChutkiApiException) {
            if (error.code == "EMAIL_VERIFICATION_REQUIRED") {
                sessionState.value = AuthSession(
                    email = email.trim(),
                    pendingEmailVerification = true
                )
            }
            throw error
        }
    }

    override suspend fun signInWithGoogleIdToken(idToken: String): Result<AuthSession> = runCatching {
        require(idToken.isNotBlank()) { "Google ID token is required." }
        val result = api.loginWithGoogleIdToken(idToken)
        val user = result.optJSONObject("user") ?: error("Invalid Google login response")
        require(user.optString("role").equals("store", ignoreCase = true)) {
            "This Google account does not have Store access."
        }
        val uid = user.optString("id")
        require(uid.isNotBlank()) { "User ID missing from Google login response" }
        loadVerifiedStoreSession(uid, user.optString("email"))
            .also { sessionState.value = it }
    }

    override suspend fun sendEmailVerification(): Result<Unit> =
        Result.failure(UnsupportedOperationException("Use the Store email OTP resend flow."))

    override suspend fun resendStoreVerification(email: String): Result<Boolean> = runCatching {
        val result = api.resendStoreVerification(email)
        result.optBoolean("sent", false)
    }

    override suspend fun verifyStoreEmail(email: String, code: String): Result<AuthSession> = runCatching {
        val result = api.verifyStoreEmail(email, code)
        val user = result.optJSONObject("user") ?: error("Invalid Store verification response.")
        val uid = user.optString("id")
        require(uid.isNotBlank()) { "Store ID missing from verification response." }
        loadVerifiedStoreSession(uid, user.optString("email").ifBlank { email.trim() })
            .also { sessionState.value = it }
    }

    override suspend fun reloadEmailVerification(): Result<AuthSession> =
        runCatching {
            val user = api.getCurrentUser().optJSONObject("user") ?: JSONObject()
            val uid = user.optString("id")
            val email = user.optString("email")
            val session = if (user.optString("role").equals("store", ignoreCase = true)) {
                loadVerifiedStoreSession(uid, email)
            } else {
                AuthSession(uid, email, true)
            }
            session.also { sessionState.value = it }
        }

    override suspend fun sendPasswordResetEmail(email: String): Result<Unit> =
        apiResult { api.requestPasswordReset(email) }

    override suspend fun registerStore(name: String, email: String, cuisine: String, address: String, phone: String, upiId: String, password: String, lat: Double, lng: Double): Result<String> = runCatching {
        val result = api.submitStoreApplication(JSONObject()
            .put("name", name.trim())
            .put("email", email.trim())
            .put("cuisine", cuisine.trim())
            .put("address", address.trim())
            .put("phone", phone.filter { it.isDigit() }.takeLast(10))
            .put("upi_id", upiId.trim())
            .put("password", password)
            .put("latitude", lat)
            .put("longitude", lng))
        result.optString("applicationId").takeIf { it.isNotBlank() }
            ?: throw ChutkiApiException(result.optString("message").ifBlank { "Store application was not accepted." })
    }

    override fun signOut() {
        StoreOrderPollingCache.clear(sessionState.value.uid)
        api.signOut()
        sessionState.value = AuthSession()
    }

    override fun observeStoreProfile(uid: String): Flow<StoreProfile> = flow {
        while (true) {
            val store = runCatching { api.getStoreProfile().optJSONObject("store") }.getOrNull()
            if (store != null) emit(
                StoreProfile(
                    name = store.optString("name"),
                    email = api.signedInEmail,
                    cuisine = store.optString("cuisine"),
                    address = store.optString("address"),
                    phone = store.optString("phone"),
                    upiId = store.optString("upi_id"),
                    isOpen = store.optInt("is_open") == 1,
                    hours = store.optString("hours", "7:00 AM - 9:00 PM"),
                    imageUrl = store.optString("image_url"),
                    approved = store.optInt("approved") == 1,
                    status = store.optString("status", "pending"),
                    suspended = store.optInt("suspended") == 1,
                    adminNote = store.optString("admin_note"),
                    lat = store.optDouble("latitude", Double.NaN).takeIf { store.has("latitude") && !store.isNull("latitude") } ?: Double.NaN,
                    lng = store.optDouble("longitude", Double.NaN).takeIf { store.has("longitude") && !store.isNull("longitude") } ?: Double.NaN,
                    locationLink = store.optString("location_link"),
                    storeDiscountPercent = store.optInt("store_discount_percent", 0),
                    storeDiscountMinOrder = store.optDouble("store_discount_min_order", 0.0),
                    updatedAt = parseTime(store.optString("updated_at"))
                )
            )
            delay(PROFILE_POLL_MS)
        }
    }.distinctUntilChanged()

    override fun observeAllStores(): Flow<Map<String, StoreProfile>> = flow { emit(emptyMap()) }
    override fun observeStoreOrders(uid: String): Flow<List<StoreOrder>> =
        observeStoreOrdersWithPolling(uid, ORDERS_POLL_MS)

    // The foreground UI owns the fast poll. The monitor service uses this slower
    // flow only while the app is backgrounded, avoiding duplicate Worker requests.
    fun observeStoreOrdersForBackground(uid: String): Flow<List<StoreOrder>> =
        observeStoreOrdersWithPolling(uid, BACKGROUND_ORDERS_POLL_MS)

    @Suppress("UNUSED_PARAMETER")
    private fun observeStoreOrdersWithPolling(
        uid: String,
        pollIntervalMs: Long
    ): Flow<List<StoreOrder>> = flow {
        // Foreground UI and background notification service use separate repository
        // instances. Reuse one process-local cursor + order snapshot per Store UID,
        // so lifecycle restarts do not trigger another full 100-order D1 snapshot.
        val pollState = StoreOrderPollingCache.forUid(uid)
        val cachedSnapshot = pollState.mutex.withLock {
            if (pollState.initialized) pollState.snapshot() else null
        }
        if (cachedSnapshot != null) emit(cachedSnapshot)

        while (true) {
            val pollStartedAtMs = System.currentTimeMillis()
            val updatedSnapshot = pollState.mutex.withLock {
                val now = System.currentTimeMillis()
                // Prevent the foreground/background handoff from issuing two
                // requests for the same Store cursor at nearly the same time.
                if (pollState.initialized &&
                    now - pollState.lastSuccessfulPollAtMs < MIN_SHARED_ORDER_POLL_INTERVAL_MS
                ) {
                    return@withLock null
                }

                val payload = runCatching { api.getOrders(pollState.cursor) }.getOrNull()
                    ?: return@withLock null
                pollState.lastSuccessfulPollAtMs = System.currentTimeMillis()

                val responseCursor = payload.optLong("cursor", -1L)
                if (payload.optBoolean("not_modified", false)) {
                    if (responseCursor >= 0L) pollState.cursor = responseCursor
                    return@withLock null
                }

                val isDelta = payload.optBoolean("is_delta", false)
                if (!isDelta) pollState.orders.clear()

                val orders = payload.optJSONArray("orders")
                if (orders != null) {
                    for (i in 0 until orders.length()) {
                        val o = orders.optJSONObject(i) ?: continue
                        val orderId = o.optString("id")
                        if (orderId.isBlank()) continue

                        val itemsJson = o.optJSONArray("items")
                        val items = buildList {
                            if (itemsJson != null) for (j in 0 until itemsJson.length()) {
                                val item = itemsJson.optJSONObject(j) ?: continue
                                add(OrderItem(
                                    itemId = item.optString("product_id"),
                                    name = item.optString("product_name"),
                                    qty = item.optInt("quantity", 1),
                                    price = item.optLong("unit_price_paise") / 100.0
                                ))
                            }
                        }

                        pollState.orders[orderId] = StoreOrder(
                            orderId = orderId,
                            batchGroupId = o.optString("batch_group_id").ifBlank { orderId },
                            checkoutStoreCount = o.optInt("checkout_store_count", 1).coerceAtLeast(1),
                            restaurantId = o.optString("store_id"),
                            customerUid = o.optString("customer_id"),
                            deliveryUid = o.optString("rider_id"),
                            riderName = o.optString("rider_name"),
                            riderPhone = o.optString("rider_phone"),
                            riderAccepted = o.optBoolean("rider_accepted", false),
                            riderAcceptedAt = parseTime(o.optString("rider_accepted_at")),
                            pickupOtp = o.optString("pickup_code"),
                            status = o.optString("status").uppercase(),
                            paymentMode = o.optString("payment_method").uppercase(),
                            paymentStatus = normalizeStorePaymentStatus(o.optString("payment_status")),
                            address = o.optString("customer_address"),
                            phone = o.optString("customer_phone"),
                            subtotalAmount = o.optLong("subtotal_paise") / 100.0,
                            totalAmount = o.optLong("total_paise") / 100.0,
                            createdAt = parseTime(o.optString("created_at")),
                            updatedAt = parseTime(o.optString("updated_at")),
                            items = items,
                            cancelReason = o.optString("cancel_reason")
                        )
                    }
                }

                val removedIds = payload.optJSONArray("removed_order_ids")
                if (removedIds != null) {
                    for (i in 0 until removedIds.length()) {
                        val removedId = removedIds.optString(i)
                        if (removedId.isNotBlank()) pollState.orders.remove(removedId)
                    }
                }

                if (responseCursor >= 0L) pollState.cursor = responseCursor
                pollState.initialized = true
                pollState.snapshot()
            }

            if (updatedSnapshot != null) emit(updatedSnapshot)

            val elapsedMs = System.currentTimeMillis() - pollStartedAtMs
            delay((pollIntervalMs - elapsedMs).coerceAtLeast(MIN_ORDERS_POLL_DELAY_MS))
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    override fun observeIncomingKotOrders(uid: String): Flow<StoreOrder> =
        observeStoreOrders(uid)
            .map { orders -> orders.firstOrNull { it.status in setOf("PLACED", "CONFIRMED") } }
            .filterNotNull()
    override fun observeAllOrders(): Flow<List<StoreOrder>> = flow { emit(emptyList()) }

    override fun observeStoreProducts(uid: String): Flow<List<ProductItem>> = flow {
        while (true) {
            val products = runCatching { api.getProducts().optJSONArray("products") }.getOrNull()
            if (products != null) emit(buildList {
                if (products != null) for (i in 0 until products.length()) {
                    val p = products.optJSONObject(i) ?: continue
                    add(ProductItem(
                        itemId = p.optString("id"),
                        name = p.optString("name"),
                        price = p.optLong("price_paise") / 100.0,
                        sellingPrice = p.optLong("price_paise") / 100.0,
                        mrp = p.optLong("mrp_paise", p.optLong("price_paise")) / 100.0,
                        discountPercent = p.optInt("discount_percent"),
                        category = p.optString("category"),
                        searchKeywords = p.optString("search_keywords"),
                        description = p.optString("description"),
                        imageUrl = p.optString("image_key"),
                        available = p.optInt("available", p.optInt("active", 1)) == 1,
                        adminApproved = p.optInt("admin_approved") == 1,
                        approvalStatus = p.optString("approval_status", "PENDING"),
                        rejectionReason = p.optString("rejection_reason"),
                        updatedAt = parseTime(p.optString("updated_at")),
                        stockQty = if (p.has("stock") && !p.isNull("stock")) p.optInt("stock") else null,
                        serverInStock = if (p.has("in_stock") && !p.isNull("in_stock")) p.optInt("in_stock") == 1 else null
                    ))
                }
            })
            delay(CATALOG_POLL_MS)
        }
    }.distinctUntilChanged()

    override fun observeDeliveryRiders(): Flow<Map<String, DeliveryRider>> = flow {
        while (true) {
            val rows = runCatching { getCachedSecurityContext().optJSONArray("riders") }.getOrNull()
            if (rows != null) emit(buildMap {
                if (rows != null) for (i in 0 until rows.length()) {
                    val row = rows.optJSONObject(i) ?: continue
                    val rider = DeliveryRider(
                        uid = row.optString("id"),
                        name = row.optString("name"),
                        phone = row.optString("phone"),
                        lat = row.optDouble("current_latitude").takeIf { row.has("current_latitude") && !row.isNull("current_latitude") },
                        lng = row.optDouble("current_longitude").takeIf { row.has("current_longitude") && !row.isNull("current_longitude") }
                    )
                    if (rider.uid.isNotBlank()) put(rider.uid, rider)
                }
            })
            delay(SECURITY_POLL_MS)
        }
    }.distinctUntilChanged()
    override fun observeCustomers(): Flow<Map<String, CustomerRecord>> = flow {
        while (true) {
            val rows = runCatching { getCachedSecurityContext().optJSONArray("customers") }.getOrNull()
            if (rows != null) emit(buildMap {
                if (rows != null) for (i in 0 until rows.length()) {
                    val row = rows.optJSONObject(i) ?: continue
                    val uid = row.optString("id")
                    if (uid.isNotBlank()) put(uid, CustomerRecord(uid = uid, blocked = row.optString("status").equals("blocked", true)))
                }
            })
            delay(SECURITY_POLL_MS)
        }
    }.distinctUntilChanged()
    override fun observeAdminSettings(): Flow<AdminSettings> = flow {
        while (true) {
            val rules = runCatching { getCachedEarnings().optJSONObject("commissionRules") }.getOrNull()
            if (rules != null) emit(AdminSettings(commissionPercent = rules.optDouble("globalCommissionPercent", 5.0)))
            delay(FINANCE_POLL_MS)
        }
    }.distinctUntilChanged()
    override fun observeCommissionRules(): Flow<CommissionRules> = flow {
        while (true) {
            val rules = runCatching { getCachedEarnings().optJSONObject("commissionRules") }.getOrNull()
            if (rules != null) emit(CommissionRules(globalCommissionPercent = rules.optDouble("globalCommissionPercent", 5.0)))
            delay(FINANCE_POLL_MS)
        }
    }.distinctUntilChanged()
    override fun observeStoreEarningsLedger(uid: String): Flow<Map<String, OrderEarningsLedgerEntry>> = flow {
        while (true) {
            val ledger = runCatching { getCachedEarnings().optJSONArray("ledger") }.getOrNull()
            if (ledger != null) emit(buildMap {
                if (ledger != null) for (i in 0 until ledger.length()) {
                    val row = ledger.optJSONObject(i) ?: continue
                    val entry = OrderEarningsLedgerEntry(
                        orderId = row.optString("orderId"),
                        storeId = row.optString("storeId"),
                        storeName = row.optString("storeName"),
                        orderStatus = row.optString("orderStatus"),
                        paymentStatus = row.optString("paymentStatus"),
                        ledgerStatus = row.optString("ledgerStatus", "ACTIVE"),
                        grossAmount = row.optLong("grossAmount") / 100.0,
                        commissionPercentage = row.optDouble("commissionPercentage"),
                        commissionAmount = row.optLong("commissionAmount") / 100.0,
                        storeEarning = row.optLong("storeEarning") / 100.0,
                        commissionRuleSource = row.optString("commissionRuleSource", "GLOBAL"),
                        commissionDeducted = row.optBoolean("commissionDeducted"),
                        pendingGrossAmount = row.optLong("pendingGrossAmount") / 100.0,
                        pendingCommissionAmount = row.optLong("pendingCommissionAmount") / 100.0,
                        pendingStoreEarning = row.optLong("pendingStoreEarning") / 100.0,
                        pendingPaymentReason = row.optString("pendingPaymentReason"),
                        createdAt = parseTime(row.optString("createdAt")),
                        updatedAt = parseTime(row.optString("updatedAt"))
                    )
                    if (entry.orderId.isNotBlank()) put(entry.orderId, entry)
                }
            })
            delay(FINANCE_POLL_MS)
        }
    }.distinctUntilChanged()
    override fun observeStoreEarningsSummary(uid: String): Flow<StoreEarningsSummary?> = flow {
        emit(null)
        while (true) {
            val totals = runCatching { getCachedEarnings().optJSONObject("totals") }.getOrNull()
            if (totals != null) {
                emit(
                    StoreEarningsSummary(
                        totalOrderCount = totals.optInt("totalOrderCount", 0).coerceAtLeast(0),
                        inProgressOrderCount = totals.optInt("inProgressOrderCount", 0).coerceAtLeast(0),
                        pendingPaymentOrderCount = totals.optInt("pendingPaymentOrderCount", 0).coerceAtLeast(0),
                        reversedOrderCount = totals.optInt("reversedOrderCount", 0).coerceAtLeast(0),
                        deliveredOrderCount = totals.optInt("deliveredOrderCount", 0).coerceAtLeast(0),
                        grossRevenue = totals.optLong("grossAmountPaise", 0L).coerceAtLeast(0L) / 100.0,
                        totalCommission = totals.optLong("commissionAmountPaise", 0L).coerceAtLeast(0L) / 100.0,
                        storeEarning = totals.optLong("storeEarningPaise", 0L).coerceAtLeast(0L) / 100.0,
                        paidPayout = totals.optLong("payoutPaidPaise", 0L).coerceAtLeast(0L) / 100.0,
                        payoutReserved = totals.optLong("payoutReservedPaise", 0L).coerceAtLeast(0L) / 100.0,
                        paidPayoutCount = totals.optInt("payoutPaidCount", 0).coerceAtLeast(0),
                        pendingPayoutCount = totals.optInt("payoutPendingCount", 0).coerceAtLeast(0),
                        rejectedPayoutCount = totals.optInt("payoutRejectedCount", 0).coerceAtLeast(0),
                        availableBalance = totals.optLong("availablePaise", 0L).coerceAtLeast(0L) / 100.0,
                        pendingCodOrderCount = totals.optInt("pendingCodOrderCount", 0).coerceAtLeast(0),
                        pendingCodGrossRevenue = totals.optLong("pendingCodGrossAmountPaise", 0L).coerceAtLeast(0L) / 100.0,
                        pendingCodCommission = totals.optLong("pendingCodCommissionAmountPaise", 0L).coerceAtLeast(0L) / 100.0,
                        pendingCodStoreShare = totals.optLong("pendingCodStoreEarningPaise", 0L).coerceAtLeast(0L) / 100.0,
                        ledgerRowsReturned = totals.optInt("ledgerRowsReturned", 0).coerceAtLeast(0),
                        ledgerRowsLimit = totals.optInt("ledgerRowsLimit", 500).coerceAtLeast(1)
                    )
                )
            }
            delay(FINANCE_POLL_MS)
        }
    }.distinctUntilChanged()
    override fun observeAllEarningsLedger(): Flow<Map<String, OrderEarningsLedgerEntry>> = flow { emit(emptyMap()) }
    override fun observeStorePayouts(uid: String): Flow<List<StorePayout>> = flow {
        while (true) {
            val payouts = runCatching { api.getPayouts().optJSONArray("payouts") }.getOrNull()
            if (payouts != null) emit(buildList {
                if (payouts != null) for (i in 0 until payouts.length()) {
                    val row = payouts.optJSONObject(i) ?: continue
                    add(StorePayout(
                        payoutId = row.optString("id"),
                        storeId = row.optString("store_id"),
                        storeName = row.optString("store_name"),
                        storePhone = row.optString("store_phone"),
                        storeUpiId = row.optString("store_upi_id"),
                        amount = row.optLong("amount_paise") / 100.0,
                        status = row.optString("status").uppercase(),
                        adminRef = row.optString("payment_reference"),
                        createdAt = parseTime(row.optString("created_at"))
                    ))
                }
            })
            delay(PAYOUT_POLL_MS)
        }
    }.distinctUntilChanged()
    override fun observeStoreFeedbacks(uid: String): Flow<List<StoreFeedback>> = flow {
        while (true) {
            val rows = runCatching { api.getFeedback().optJSONArray("feedbacks") }.getOrNull()
            if (rows != null) emit(buildList {
                if (rows != null) for (i in 0 until rows.length()) {
                    val row = rows.optJSONObject(i) ?: continue
                    add(StoreFeedback(
                        feedbackId = row.optString("feedbackId"),
                        role = row.optString("role", "STORE"),
                        uid = row.optString("uid"),
                        name = row.optString("name"),
                        phone = row.optString("phone"),
                        subject = row.optString("subject"),
                        message = row.optString("message"),
                        status = row.optString("status", "OPEN"),
                        adminReply = row.optString("adminReply"),
                        createdAt = parseTime(row.optString("createdAt"))
                    ))
                }
            })
            delay(FEEDBACK_POLL_MS)
        }
    }.distinctUntilChanged()

    override suspend fun toggleStoreOpen(uid: String, isOpen: Boolean): Result<Unit> = apiResult { api.setStoreOpen(isOpen) }
    override suspend fun updateStoreProfile(uid: String, updates: Map<String, Any>): Result<Unit> = apiResult {
        val current = api.getStoreProfile().optJSONObject("store") ?: JSONObject()
        val payload = JSONObject()
            .put("name", current.optString("name"))
            .put("address", current.optString("address"))
            .put("phone", current.optString("phone"))
            .put("cuisine", current.optString("cuisine"))
            .put("upi_id", current.optString("upi_id"))
            .put("hours", current.optString("hours"))
            .put("image_url", current.optString("image_url"))
            .put("location_link", current.optString("location_link"))
        val requestedLat = (updates["lat"] ?: updates["latitude"]) as? Number
        val requestedLng = (updates["lng"] ?: updates["longitude"]) as? Number
        val currentLat = current.optDouble("latitude", Double.NaN)
        val currentLng = current.optDouble("longitude", Double.NaN)
        val resolvedLat = requestedLat?.toDouble() ?: currentLat
        val resolvedLng = requestedLng?.toDouble() ?: currentLng
        if (resolvedLat.isFinite() && resolvedLng.isFinite()) {
            require(resolvedLat in -90.0..90.0 && resolvedLng in -180.0..180.0) {
                "Store latitude/longitude are invalid."
            }
            payload.put("latitude", resolvedLat)
            payload.put("longitude", resolvedLng)
        } else if (requestedLat != null || requestedLng != null) {
            throw IllegalArgumentException("Set both valid store coordinates together.")
        }
        updates.forEach { (key, value) ->
            val wireKey = when (key) {
                "upiId" -> "upi_id"; "imageUrl" -> "image_url"; "locationLink" -> "location_link"
                "storeDiscountPercent" -> "store_discount_percent"; "storeDiscountMinOrder" -> "store_discount_min_order"
                "lat", "latitude", "lng", "longitude" -> null
                "isOpen" -> "is_open"
                else -> key
            }
            if (wireKey != null) payload.put(wireKey, value)
        }
        api.updateStoreProfile(payload)
    }
    override suspend fun updateOrderStatus(orderId: String, newStatus: String, pickupOtpIfNeeded: String?): Result<String?> = runCatching {
        when (newStatus.lowercase()) {
            "confirmed", "preparing" -> {
                val requestedStatus = newStatus.lowercase()
                val result = try {
                    api.updateOrderStatus(orderId, requestedStatus)
                } catch (requestError: Exception) {
                    // A duplicate tap, another Store device, or a lost HTTP response can
                    // race with a successful D1 commit. Reconcile from a fresh Worker read;
                    // never infer success from the local order card or a cached snapshot.
                    val committedOrder = runCatching {
                        val orders = api.getOrdersFresh().optJSONArray("orders")
                            ?: return@runCatching null
                        (0 until orders.length())
                            .mapNotNull { orders.optJSONObject(it) }
                            .firstOrNull { it.optString("id") == orderId }
                    }.getOrNull()
                    if (committedOrder == null ||
                        !isCommittedStoreOrderStatus(committedOrder.optString("status"), requestedStatus)
                    ) {
                        throw requestError
                    }
                    committedOrder
                }
                if (newStatus.equals("confirmed", ignoreCase = true)) {
                    result.optString("pickup_code").takeIf { it.matches(Regex("^\\d{4}$")) }
                        ?: error("Worker did not return the Store acceptance pickup code")
                } else {
                    null
                }
            }
            "ready_for_pickup", "ready for pickup" -> {
                val result = api.markOrderReady(orderId)
                result.optString("pickup_code").takeIf { it.isNotBlank() }
                    ?: error("Worker did not return the pickup confirmation code")
            }
            else -> throw UnsupportedOperationException("This order transition is Admin/Rider controlled.")
        }
    }
    override suspend fun rejectOrder(orderId: String, reason: String): Result<Unit> = runCatching {
        try {
            api.rejectOrder(orderId, reason)
        } catch (requestError: Exception) {
            // A timeout or duplicate request can arrive after the Worker committed
            // the cancellation. Confirm the authoritative Store-owned cancellation
            // before telling the operator that rejection failed.
            val committed = runCatching {
                val orders = api.getOrdersFresh().optJSONArray("orders")
                (0 until (orders?.length() ?: 0))
                    .mapNotNull { orders?.optJSONObject(it) }
                    .firstOrNull { it.optString("id") == orderId }
                    ?.let { order ->
                        isCommittedStoreOrderRejection(
                            status = order.optString("status"),
                            cancelledBy = order.optString("cancelled_by"),
                            cancelReason = order.optString("cancel_reason"),
                            requestedReason = reason
                        )
                    } == true
            }.getOrDefault(false)
            if (!committed) throw requestError
        }
        Unit
    }

    override suspend fun reportOrderSpam(orderId: String, storeId: String, customerUid: String, phone: String, reason: String, riskScore: Int): Result<Unit> = apiResult {
        api.reportOrderSpam(orderId, customerUid, phone, reason, riskScore)
    }
    override suspend fun clearOrderSpamFlag(orderId: String): Result<Unit> = apiResult { api.clearOrderSpamFlag(orderId) }
    override suspend fun syncOrderEarningsLedger(entry: OrderEarningsLedgerEntry): Result<Unit> =
        Result.success(Unit) // The Worker computes the ledger from settled D1 orders; clients cannot write earnings.
    override suspend fun saveGlobalCommissionSettings(globalPercent: Double, globalRuleEnabled: Boolean, allowLossMakingProducts: Boolean): Result<Unit> = unsupported()
    override suspend fun saveStoreCommissionRule(storeId: String, storeName: String, percent: Double, enabled: Boolean): Result<Unit> = unsupported()
    override suspend fun deleteStoreCommissionRule(storeId: String): Result<Unit> = unsupported()
    override suspend fun saveCategoryCommissionRule(categoryId: String, categoryName: String, percent: Double, enabled: Boolean): Result<Unit> = unsupported()
    override suspend fun deleteCategoryCommissionRule(categoryId: String): Result<Unit> = unsupported()
    override suspend fun saveProductCommissionRule(productId: String, storeId: String, productName: String, percent: Double, enabled: Boolean): Result<Unit> = unsupported()
    override suspend fun deleteProductCommissionRule(productId: String): Result<Unit> = unsupported()

    override suspend fun uploadProductImage(dataUrl: String): Result<String> = runCatching { api.uploadProductImage(dataUrl) }

    override suspend fun saveProduct(uid: String, itemId: String?, itemData: Map<String, Any>): Result<Unit> = apiResult {
        // Updates can be partial (for example, price recalculation). Merge with the
        // current D1 product so omitted fields never erase its image or catalog data.
        val existing = if (itemId.isNullOrBlank()) null else {
            val products = api.getProducts().optJSONArray("products")
            (0 until (products?.length() ?: 0))
                .mapNotNull { products?.optJSONObject(it) }
                .firstOrNull { it.optString("id") == itemId }
                ?: error("Product not found; refresh the catalog and retry.")
        }
        val currentPrice = (existing?.optLong("price_paise") ?: 0L) / 100.0
        val currentMrp = (existing?.optLong("mrp_paise") ?: existing?.optLong("price_paise") ?: 0L) / 100.0
        val payload = JSONObject().apply {
            put("name", itemData["name"] ?: existing?.optString("name").orEmpty())
            put("description", itemData["description"] ?: existing?.optString("description").orEmpty())
            put("price", itemData["sellingPrice"] ?: itemData["price"] ?: currentPrice)
            put("mrp", itemData["mrp"] ?: if (currentMrp > 0) currentMrp else (itemData["price"] ?: itemData["sellingPrice"] ?: 0))
            put("discount_percent", itemData["discountPercent"] ?: (existing?.optInt("discount_percent") ?: 0))
            put("category", itemData["category"] ?: existing?.optString("category").orEmpty())
            put("search_keywords", itemData["searchKeywords"] ?: existing?.optString("search_keywords").orEmpty())
            put("stock", itemData["stockQty"] ?: (existing?.optInt("stock") ?: 0))
            put("available", itemData["available"] ?: ((existing?.optInt("available", 1) ?: 1) == 1))
            put("image_key", itemData["imageUrl"] ?: existing?.optString("image_key").orEmpty())
        }
        if (itemId.isNullOrBlank()) {
            val requestId = itemData["requestId"]?.toString().orEmpty()
            require(Regex("^[A-Za-z0-9_-]{16,64}$").matches(requestId)) {
                "Product create request ID is missing. Please retry."
            }
            api.createProduct(payload.put("request_id", requestId))
        } else {
            api.updateProduct(itemId, payload)
        }
    }
    override suspend fun toggleProductStock(uid: String, itemId: String, available: Boolean): Result<Unit> = apiResult {
        api.updateProductInventory(itemId, available = available)
    }
    override suspend fun deleteProduct(uid: String, itemId: String): Result<Unit> = apiResult { api.deleteProduct(itemId) }
    override suspend fun setInventoryApproval(uid: String, itemId: String, approved: Boolean): Result<Unit> = unsupported()
    override suspend fun setInventoryFlag(uid: String, itemId: String, flagged: Boolean, reason: String): Result<Unit> = unsupported()
    override suspend fun updateProductStockQty(uid: String, itemId: String, stockQty: Int): Result<Unit> = apiResult {
        api.updateProductInventory(itemId, stock = stockQty.coerceIn(0, 1_000_000))
    }
    override suspend fun quickSeedProducts(uid: String, rules: CommissionRules): Result<Unit> = unsupported()
    override suspend fun requestPayout(payout: Map<String, Any>): Result<Unit> = apiResult {
        val amount = (payout["amount"] as? Number)?.toDouble() ?: error("Payout amount is missing")
        api.requestPayout(amount)
    }
    override suspend fun submitFeedback(feedback: Map<String, Any>): Result<Unit> = apiResult {
        api.submitFeedback(JSONObject()
            .put("subject", feedback["subject"] ?: "")
            .put("message", feedback["message"] ?: ""))
    }

    private suspend fun apiResult(block: suspend () -> JSONObject): Result<Unit> = runCatching { block(); Unit }
    private fun <T> unsupported(): Result<T> = Result.failure(UnsupportedOperationException("This feature's Cloudflare D1 API is not implemented yet; no legacy backend fallback is used."))
    private fun <T> flowOfEmpty(): Flow<T> = flow { }
    private fun parseTime(value: String): Long = runCatching { java.time.Instant.parse(value).toEpochMilli() }.getOrDefault(0L)

    companion object {
        // Keep live order updates quick; slow-changing panels poll less often to reduce
        // concurrent Worker/D1 requests and improve responsiveness on budget devices.
        private const val ORDERS_POLL_MS = 2_000L
        private const val BACKGROUND_ORDERS_POLL_MS = 5_000L
        private const val MIN_ORDERS_POLL_DELAY_MS = 250L
        private const val MIN_SHARED_ORDER_POLL_INTERVAL_MS = 500L
        private const val PROFILE_POLL_MS = 30_000L
        private const val CATALOG_POLL_MS = 20_000L
        private const val SECURITY_POLL_MS = 30_000L
        private const val FINANCE_POLL_MS = 60_000L
        private const val PAYOUT_POLL_MS = 30_000L
        private const val FEEDBACK_POLL_MS = 60_000L
        private const val STARTUP_POLL_DEDUPE_MS = 10_000L
    }
}
