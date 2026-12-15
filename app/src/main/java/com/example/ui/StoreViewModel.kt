package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.StoreDataSource
import com.example.model.AdminSettings
import com.example.model.AuthSession
import com.example.model.CommissionRuleSource
import com.example.model.CommissionRules
import com.example.model.CustomerRecord
import com.example.model.DeliveryRider
import com.example.model.OrderEarningsLedgerEntry
import com.example.model.OrderRiskAssessment
import com.example.model.OrderRiskLevel
import com.example.model.PartnerTab
import com.example.model.ProductItem
import com.example.model.ProductSalesStat
import com.example.model.SecurityPosture
import com.example.model.SecurityShieldConfig
import com.example.model.StoreFeedback
import com.example.model.StoreOrder
import com.example.model.StorePayout
import com.example.model.StoreProfile
import com.example.model.StoreSummaryReport
import com.example.model.StoreEarningsSummary
import com.example.model.ToastKind
import com.example.model.ToastMessage
import com.example.util.EarningsCalculator
import com.example.util.SecurityGuard
import com.example.util.StoreUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class StorePickupCodeNotice(
    val orderId: String,
    val code: String,
    val dialogDismissed: Boolean = false
)

private data class InventoryOptimisticPatch(
    val stockQty: Int? = null,
    val available: Boolean? = null
)

data class StoreUiState(
    val isAuthenticated: Boolean = false,
    val isStoreDutyUpdating: Boolean = false,
    val uid: String = "",
    val authEmail: String = "",
    val authLoading: Boolean = false,
    val authError: String = "",
    val authSuccessMessage: String = "",
    val pendingEmailVerification: Boolean = false,
    val verificationEmail: String = "",
    val resendVerificationCooldownSeconds: Int = 0,
    val selectedTab: PartnerTab = PartnerTab.ORDERS,
    val showAdminCommissionHub: Boolean = false,
    val showEarningsDashboard: Boolean = false,
    val showSecurityShield: Boolean = false,
    val authLockoutSeconds: Int = 0,
    val soundEnabled: Boolean = true,
    val productSearchQuery: String = "",
    val productSaveInProgress: Boolean = false,
    val securityConfig: SecurityShieldConfig = SecurityShieldConfig(),
    val orderRiskAssessments: Map<String, OrderRiskAssessment> = emptyMap(),
    val securityPosture: SecurityPosture = SecurityPosture(),
    val safeMarkedOrderIds: Set<String> = emptySet(),
    val storeProfile: StoreProfile = StoreProfile(),
    val allOrders: List<StoreOrder> = emptyList(),
    val activeOrders: List<StoreOrder> = emptyList(),
    val ringingOrderCount: Int = 0,
    val products: List<ProductItem> = emptyList(),
    val deliveryRiders: Map<String, DeliveryRider> = emptyMap(),
    val customers: Map<String, CustomerRecord> = emptyMap(),
    val adminSettings: AdminSettings = AdminSettings(),
    val commissionRules: CommissionRules = CommissionRules(),
    val orderLedgerEntries: Map<String, OrderEarningsLedgerEntry> = emptyMap(),
    val allStores: Map<String, StoreProfile> = emptyMap(),
    val allAdminOrders: List<StoreOrder> = emptyList(),
    val allLedgerEntries: Map<String, OrderEarningsLedgerEntry> = emptyMap(),
    val storeReports: List<StoreSummaryReport> = emptyList(),
    val payouts: List<StorePayout> = emptyList(),
    val earningsSummary: StoreEarningsSummary? = null,
    val feedbacks: List<StoreFeedback> = emptyList(),
    val productSalesStats: Map<String, ProductSalesStat> = emptyMap(),
    val deliveredCount: Int = 0,
    val grossRevenue: Double = 0.0,
    val totalChutkiCommission: Double = 0.0,
    val netStoreShare: Double = 0.0,
    val totalEstimatedProfit: Double = 0.0,
    val totalSettled: Double = 0.0,
    val pendingPayoutBalance: Double = 0.0,
    val pendingCodOrderCount: Int = 0,
    val pendingCodGrossRevenue: Double = 0.0,
    val pendingCodCommission: Double = 0.0,
    val pendingCodStoreShare: Double = 0.0,
    val activeToast: ToastMessage? = null,
    val pickupCodeNotices: List<StorePickupCodeNotice> = emptyList()
)

@OptIn(ExperimentalCoroutinesApi::class)
class StoreViewModel(
    private val repo: StoreDataSource,
    private val playKotChime: () -> Unit,
    private val enablePeriodicRinging: Boolean
) : ViewModel() {

    private val _selectedTab = MutableStateFlow(PartnerTab.ORDERS)
    private val _showAdminCommissionHub = MutableStateFlow(false)
    private val _showEarningsDashboard = MutableStateFlow(false)
    private val _showSecurityShield = MutableStateFlow(false)
    private val _soundEnabled = MutableStateFlow(true)
    private val _productSearch = MutableStateFlow("")
    private val _productSaveInProgress = MutableStateFlow(false)
    private val _authLoading = MutableStateFlow(false)
    private val _authError = MutableStateFlow("")
    private val _authSuccessMessage = MutableStateFlow("")
    private val _resendCooldownSeconds = MutableStateFlow(0)
    private val _authLockoutSeconds = MutableStateFlow(0)
    private val _securityConfig = MutableStateFlow(SecurityShieldConfig())
    private val _safeMarkedOrderIds = MutableStateFlow<Set<String>>(emptySet())
    private val _runtimeTamperState = MutableStateFlow(false to emptyList<String>())
    private val _toast = MutableStateFlow<ToastMessage?>(null)
    private val _pickupCodeNotices = MutableStateFlow<List<StorePickupCodeNotice>>(emptyList())
    // Inventory buttons update this local overlay immediately; D1 reconciliation runs in the background.
    private val _inventoryOptimisticPatches = MutableStateFlow<Map<String, InventoryOptimisticPatch>>(emptyMap())
    // Instant UI overlay while Store availability is saved to D1.
    private val _storeDutyMutation = MutableStateFlow(StoreDutyMutationState())
    private val storeDutyMutex = Mutex()
    // Serialize per-product writes so rapid taps cannot reorder stock/listing values in D1.
    private val inventoryMutationLocks = ConcurrentHashMap<String, Mutex>()
    // A single in-flight Product save lock blocks rapid duplicate taps before Compose recomposes.
    private val productSaveMutex = Mutex()
    // Prevent a rapid double tap from sending concurrent status mutations for one order.
    private val orderStatusUpdatesInFlight = ConcurrentHashMap.newKeySet<String>()
    private var lastProductCreateFingerprint: String? = null
    private var lastProductCreateRequestId: String? = null
    private val alertedKotOrderIds = mutableSetOf<String>()
    private var failedLoginAttempts = 0

    // authSessionFlow performs a network-backed session restore. Share it once:
    // separate collectors must not start duplicate /me + Store-profile verification loops.
    private val authSessionState = repo.authSessionFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AuthSession()
    )

    private val verifiedUidFlow = authSessionState
        .map { session -> if (session.isFullyAuthenticated) session.uid else null }
        .distinctUntilChanged()

    // One shared two-second foreground D1 order poll feeds both the dashboard and KOT alerts.
    // This avoids issuing a second full orders request just for the alert observer.
    private val storeOrdersFlow = verifiedUidFlow.flatMapLatest { uid ->
        if (uid == null) flowOf(emptyList())
        else repo.observeStoreOrders(uid).onStart { emit(emptyList()) }
    }.shareIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        replay = 1
    )

    private data class StoreRealtimeBundle(
        val uid: String,
        val profile: StoreProfile,
        val orders: List<StoreOrder>,
        val products: List<ProductItem>,
        val riders: Map<String, DeliveryRider>,
        val customers: Map<String, CustomerRecord>,
        val adminSettings: AdminSettings,
        val commissionRules: CommissionRules,
        val storeLedger: Map<String, OrderEarningsLedgerEntry>,
        val earningsSummary: StoreEarningsSummary?,
        val payouts: List<StorePayout>,
        val feedbacks: List<StoreFeedback>,
        val allStores: Map<String, StoreProfile>,
        val allOrders: List<StoreOrder>,
        val allLedger: Map<String, OrderEarningsLedgerEntry>
    )

    private val storeBundleFlow = verifiedUidFlow.flatMapLatest { uid ->
        if (uid == null) {
            alertedKotOrderIds.clear()
            flowOf(null)
        } else {
            val coreLeft = combine(
                repo.observeStoreProfile(uid).onStart {
                    // Approval has already been checked by the session restore. Render the
                    // first screen from that verified snapshot while the richer profile loads.
                    val session = authSessionState.value
                    val approved = session.isFullyAuthenticated &&
                        !session.pendingStoreApproval &&
                        session.storeStatus.equals("active", ignoreCase = true) &&
                        !session.storeSuspended
                    emit(StoreProfile(
                        name = session.storeName,
                        approved = approved,
                        status = session.storeStatus,
                        suspended = session.storeSuspended,
                        adminNote = session.storeAdminNote
                    ))
                },
                storeOrdersFlow,
                repo.observeStoreProducts(uid).onStart { emit(emptyList()) },
                repo.observeDeliveryRiders().onStart { emit(emptyMap()) },
                repo.observeCustomers().onStart { emit(emptyMap()) }
            ) { profile, orders, products, riders, customers ->
                listOf(profile, orders, products, riders, customers)
            }
            val coreRight = combine(
                repo.observeAdminSettings().onStart { emit(AdminSettings()) },
                repo.observeCommissionRules().onStart { emit(CommissionRules()) },
                repo.observeStoreEarningsLedger(uid).onStart { emit(emptyMap()) },
                repo.observeStorePayouts(uid).onStart { emit(emptyList()) },
                repo.observeStoreFeedbacks(uid).onStart { emit(emptyList()) }
            ) { admin, commRules, storeLedger, payouts, feedbacks ->
                listOf(admin, commRules, storeLedger, payouts, feedbacks)
            }
            val adminOverlay = combine(
                repo.observeAllStores(),
                repo.observeAllOrders(),
                repo.observeAllEarningsLedger()
            ) { stores, allOrders, allLedger ->
                Triple(stores, allOrders, allLedger)
            }

            combine(coreLeft, coreRight, adminOverlay, repo.observeStoreEarningsSummary(uid)) { left, right, adminData, earningsSummary ->
                @Suppress("UNCHECKED_CAST")
                StoreRealtimeBundle(
                    uid = uid,
                    profile = left[0] as StoreProfile,
                    orders = left[1] as List<StoreOrder>,
                    products = left[2] as List<ProductItem>,
                    riders = left[3] as Map<String, DeliveryRider>,
                    customers = left[4] as Map<String, CustomerRecord>,
                    adminSettings = right[0] as AdminSettings,
                    commissionRules = right[1] as CommissionRules,
                    storeLedger = right[2] as Map<String, OrderEarningsLedgerEntry>,
                    earningsSummary = earningsSummary,
                    payouts = right[3] as List<StorePayout>,
                    feedbacks = right[4] as List<StoreFeedback>,
                    allStores = adminData.first,
                    allOrders = adminData.second,
                    allLedger = adminData.third
                )
            }
        }
    }.onEach { bundle ->
        if (bundle == null) {
            _inventoryOptimisticPatches.value = emptyMap()
        } else if (_inventoryOptimisticPatches.value.isNotEmpty()) {
            // Reconcile successful optimistic edits once a products poll returns the matching D1 values.

            val serverProducts = bundle.products.associateBy { it.itemId }
            val current = _inventoryOptimisticPatches.value
            val remaining = current.filter { (id, patch) ->
                val product = serverProducts[id] ?: return@filter true
                val stockConfirmed = patch.stockQty == null || product.stockQty == patch.stockQty
                val availabilityConfirmed = patch.available == null || product.available == patch.available
                !(stockConfirmed && availabilityConfirmed)
            }
            if (remaining != current) _inventoryOptimisticPatches.value = remaining
        }
    }.shareIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        replay = 1
    )

    private data class UiControlBundle(
        val tab: PartnerTab,
        val showAdminHub: Boolean,
        val showEarningsDashboard: Boolean,
        val showSecurityShield: Boolean,
        val sound: Boolean,
        val search: String,
        val loading: Boolean,
        val err: String,
        val successMsg: String,
        val resendCooldownSeconds: Int,
        val authLockoutSeconds: Int,
        val securityConfig: SecurityShieldConfig,
        val safeMarkedOrderIds: Set<String>,
        val runtimeTamper: Pair<Boolean, List<String>>,
        val productSaveInProgress: Boolean,
        val storeDutyMutation: StoreDutyMutationState
    )

    private data class UiSecurityBundle(
        val authLockoutSeconds: Int,
        val securityConfig: SecurityShieldConfig,
        val safeMarkedOrderIds: Set<String>,
        val runtimeTamper: Pair<Boolean, List<String>>,
        val productSaveInProgress: Boolean,
        val storeDutyMutation: StoreDutyMutationState
    )

    private data class UiRiskBundle(
        val securityConfig: SecurityShieldConfig,
        val safeMarkedOrderIds: Set<String>,
        val runtimeTamper: Pair<Boolean, List<String>>
    )

    private val uiControlFlow = combine(
        combine(_selectedTab, _showAdminCommissionHub, _showEarningsDashboard, _showSecurityShield, _soundEnabled) { tab, showHub, showEarnings, showShield, sound ->
            listOf(tab, showHub, showEarnings, showShield, sound)
        },
        combine(_productSearch, _authLoading, _authError, _authSuccessMessage, _resendCooldownSeconds) { search, loading, err, successMsg, resendCd ->
            listOf(search, loading, err, successMsg, resendCd)
        },
        combine(
            combine(_authLockoutSeconds, _securityConfig, _safeMarkedOrderIds, _runtimeTamperState, _productSaveInProgress) { lockout, cfg, safeIds, tamper, productSaving ->
                UiSecurityBundle(
                    authLockoutSeconds = lockout,
                    securityConfig = cfg,
                    safeMarkedOrderIds = safeIds,
                    runtimeTamper = tamper,
                    productSaveInProgress = productSaving,
                    storeDutyMutation = StoreDutyMutationState()
                )
            },
            _storeDutyMutation
        ) { security, duty -> security.copy(storeDutyMutation = duty) }
    ) { left, right, sec ->
        @Suppress("UNCHECKED_CAST")
        UiControlBundle(
            tab = left[0] as PartnerTab,
            showAdminHub = left[1] as Boolean,
            showEarningsDashboard = left[2] as Boolean,
            showSecurityShield = left[3] as Boolean,
            sound = left[4] as Boolean,
            search = right[0] as String,
            loading = right[1] as Boolean,
            err = right[2] as String,
            successMsg = right[3] as String,
            resendCooldownSeconds = right[4] as Int,
            authLockoutSeconds = sec.authLockoutSeconds,
            securityConfig = sec.securityConfig,
            safeMarkedOrderIds = sec.safeMarkedOrderIds,
            runtimeTamper = sec.runtimeTamper,
            productSaveInProgress = sec.productSaveInProgress,
            storeDutyMutation = sec.storeDutyMutation
        )
    }

    private val uiRiskFlow = combine(
        _securityConfig,
        _safeMarkedOrderIds,
        _runtimeTamperState
    ) { securityConfig, safeMarkedOrderIds, runtimeTamper ->
        UiRiskBundle(securityConfig, safeMarkedOrderIds, runtimeTamper)
    }

    private val baseUiState: StateFlow<StoreUiState> = combine(
        storeBundleFlow,
        authSessionState,
        uiRiskFlow
    ) { bundle, authSession, risk ->

        if (bundle == null || !authSession.isFullyAuthenticated) {
            val storePendingApproval = authSession.isFullyAuthenticated && authSession.pendingStoreApproval
            StoreUiState(
                isAuthenticated = storePendingApproval,
                storeProfile = if (storePendingApproval) StoreProfile(
                    name = authSession.storeName,
                    approved = false,
                    status = authSession.storeStatus,
                    suspended = authSession.storeSuspended,
                    adminNote = authSession.storeAdminNote
                ) else StoreProfile(),
                pendingEmailVerification = authSession.requiresEmailVerification,
                verificationEmail = authSession.email,
                securityConfig = risk.securityConfig,
                pickupCodeNotices = emptyList()
            )
        } else {
            val effectiveRules = EarningsCalculator.effectiveRules(bundle.commissionRules, bundle.adminSettings)
            val productIndex = EarningsCalculator.buildProductIndex(bundle.products)

            val activeOrders = bundle.orders.filter {
                it.status != "DELIVERED" && it.status != "CANCELLED" && it.status != "REFUNDED"
            }
            val ringingCount = bundle.orders.count { o ->
                o.status == "PLACED" && !(o.paymentMode == "UPI" && o.paymentStatus != "VERIFIED")
            }
            val riskAssessments = bundle.orders.associate { order ->
                order.orderId to SecurityGuard.evaluateOrderRisk(
                    order = order,
                    allOrders = bundle.orders,
                    customers = bundle.customers,
                    config = risk.securityConfig,
                    safeMarkedOrderIds = risk.safeMarkedOrderIds
                )
            }
            val posture = SecurityGuard.evaluateMerchantPosture(
                profile = bundle.profile,
                config = risk.securityConfig,
                assessments = riskAssessments,
                activeOrders = activeOrders,
                cachedRuntimeTamper = risk.runtimeTamper
            )

            // Build deterministic store order ledger preserving historical entries and reversing cancelled/refunded
            val effectiveStoreLedger = buildMap<String, OrderEarningsLedgerEntry> {
                bundle.orders.forEach { order ->
                    val existing = bundle.storeLedger[order.orderId]
                    put(
                        order.orderId,
                        EarningsCalculator.buildOrUpdateOrderLedger(
                            order = order,
                            productsByIdOrName = productIndex,
                            rules = effectiveRules,
                            existingEntry = existing,
                            storeName = bundle.profile.name
                        )
                    )
                }
                bundle.storeLedger.forEach { (id, entry) ->
                    if (!containsKey(id)) put(id, entry)
                }
            }

            // Build global ledger view for Admin Commission & Earnings Reports
            val effectiveAllLedger = buildMap<String, OrderEarningsLedgerEntry> {
                bundle.allOrders.forEach { order ->
                    val existing = bundle.allLedger[order.orderId]
                    val storeNm = bundle.allStores[order.restaurantId]?.name.orEmpty()
                    put(
                        order.orderId,
                        EarningsCalculator.buildOrUpdateOrderLedger(
                            order = order,
                            productsByIdOrName = if (order.restaurantId == bundle.uid) productIndex else emptyMap(),
                            rules = effectiveRules,
                            existingEntry = existing,
                            storeName = storeNm
                        )
                    )
                }
                bundle.allLedger.forEach { (id, entry) ->
                    if (!containsKey(id)) put(id, entry)
                }
            }

            val salesStats = mutableMapOf<String, ProductSalesStat>()
            var deliveredCount = 0
            var grossRevenue = 0.0
            var totalChutkiCommission = 0.0
            var netShare = 0.0
            var totalProfit = 0.0

            bundle.orders.forEach { o ->
                if (EarningsCalculator.isRevenueEligible(o)) {
                    deliveredCount++
                    val ledger = effectiveStoreLedger[o.orderId]
                    grossRevenue += ledger?.grossAmount ?: o.itemsValue
                    totalChutkiCommission += ledger?.commissionAmount ?: 0.0
                    netShare += ledger?.storeEarning ?: o.itemsValue
                    totalProfit += ledger?.estimatedProfit ?: 0.0
                    o.items.forEach { item ->
                        val key = item.itemId.ifBlank { item.name }
                        val prev = salesStats[key] ?: ProductSalesStat()
                        salesStats[key] = ProductSalesStat(
                            qty = prev.qty + item.qty,
                            revenue = prev.revenue + (item.price * item.qty)
                        )
                    }
                }
            }

            grossRevenue = EarningsCalculator.round2(grossRevenue)
            totalChutkiCommission = EarningsCalculator.round2(totalChutkiCommission)
            netShare = EarningsCalculator.round2(netShare)
            totalProfit = EarningsCalculator.round2(totalProfit)

            // Lifetime sales, commission and payout reservations come from the
            // authoritative D1 aggregate; the loaded order list is intentionally recent-only.
            bundle.earningsSummary?.let { summary ->
                deliveredCount = summary.deliveredOrderCount
                grossRevenue = summary.grossRevenue
                totalChutkiCommission = summary.totalCommission
                netShare = summary.storeEarning
            }
            val settled = bundle.earningsSummary?.paidPayout ?: EarningsCalculator.round2(
                bundle.payouts.filter { it.status == "PAID" }.sumOf { it.amount }
            )
            var pendingCodCount = effectiveStoreLedger.values.count { it.ledgerStatus.equals("PENDING_PAYMENT", true) && (it.pendingPaymentReason == "COD_REMITTANCE_PENDING" || it.paymentStatus.equals("COD", true)) }
            var pendingCodGross = effectiveStoreLedger.values.filter { it.pendingPaymentReason == "COD_REMITTANCE_PENDING" || (it.ledgerStatus.equals("PENDING_PAYMENT", true) && it.paymentStatus.equals("COD", true)) }.sumOf { it.pendingGrossAmount }
            var pendingCodCommission = effectiveStoreLedger.values.filter { it.pendingPaymentReason == "COD_REMITTANCE_PENDING" || (it.ledgerStatus.equals("PENDING_PAYMENT", true) && it.paymentStatus.equals("COD", true)) }.sumOf { it.pendingCommissionAmount }
            var pendingCodStoreShare = effectiveStoreLedger.values.filter { it.pendingPaymentReason == "COD_REMITTANCE_PENDING" || (it.ledgerStatus.equals("PENDING_PAYMENT", true) && it.paymentStatus.equals("COD", true)) }.sumOf { it.pendingStoreEarning }
            bundle.earningsSummary?.let { summary ->
                pendingCodCount = summary.pendingCodOrderCount
                pendingCodGross = summary.pendingCodGrossRevenue
                pendingCodCommission = summary.pendingCodCommission
                pendingCodStoreShare = summary.pendingCodStoreShare
            }
            val pendingBalance = bundle.earningsSummary?.availableBalance
                ?: EarningsCalculator.calculateWithdrawableStoreBalance(
                    settledStoreEarnings = netShare,
                    payouts = bundle.payouts
                )
            val storeReports = EarningsCalculator.buildStoreReports(
                ledgerEntries = effectiveAllLedger.values.toList(),
                storesById = bundle.allStores
            )

            StoreUiState(
                isAuthenticated = true,
                uid = bundle.uid,
                authEmail = authSession.email,
                pendingEmailVerification = false,
                verificationEmail = authSession.email,
                securityConfig = risk.securityConfig,
                orderRiskAssessments = riskAssessments,
                securityPosture = posture,
                safeMarkedOrderIds = risk.safeMarkedOrderIds,
                storeProfile = bundle.profile,
                allOrders = bundle.orders,
                activeOrders = activeOrders,
                ringingOrderCount = ringingCount,
                products = bundle.products,
                deliveryRiders = bundle.riders,
                customers = bundle.customers,
                adminSettings = bundle.adminSettings,
                commissionRules = effectiveRules,
                orderLedgerEntries = effectiveStoreLedger,
                allStores = bundle.allStores,
                allAdminOrders = bundle.allOrders,
                allLedgerEntries = effectiveAllLedger,
                storeReports = storeReports,
                payouts = bundle.payouts,
                earningsSummary = bundle.earningsSummary,
                feedbacks = bundle.feedbacks,
                productSalesStats = salesStats,
                deliveredCount = deliveredCount,
                grossRevenue = grossRevenue,
                totalChutkiCommission = totalChutkiCommission,
                netStoreShare = netShare,
                totalEstimatedProfit = totalProfit,
                totalSettled = settled,
                pendingPayoutBalance = pendingBalance,
                pendingCodOrderCount = pendingCodCount,
                pendingCodGrossRevenue = EarningsCalculator.round2(pendingCodGross),
                pendingCodCommission = EarningsCalculator.round2(pendingCodCommission),
                pendingCodStoreShare = EarningsCalculator.round2(pendingCodStoreShare)
            )
        }
    // Order-risk scoring, global ledger aggregation and report derivation can be
    // CPU-heavy for a busy store. Keep that work off the Android main thread.
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = StoreUiState()
    )

    // Keep fast-changing UI controls out of the expensive D1/risk/ledger projection.
    // Tab switches, KOT toasts, search and dialogs should never trigger a full dashboard rebuild.
    val uiState: StateFlow<StoreUiState> = combine(
        baseUiState,
        uiControlFlow,
        _toast,
        _pickupCodeNotices,
        _inventoryOptimisticPatches
    ) { state, controls, toast, pickupCodeNotices, patches ->
        val withInventory = if (patches.isEmpty() || state.products.isEmpty()) state
        else state.copy(products = state.products.map { product ->
            val patch = patches[product.itemId] ?: return@map product
            val stock = patch.stockQty ?: product.stockQty
            val available = patch.available ?: product.available
            product.copy(
                stockQty = stock,
                available = available,
                serverInStock = if (stock == null) product.serverInStock else available && stock > 0
            )
        })
        withInventory.copy(
            authLoading = controls.loading,
            authError = controls.err,
            authSuccessMessage = controls.successMsg,
            resendVerificationCooldownSeconds = controls.resendCooldownSeconds,
            selectedTab = controls.tab,
            showAdminCommissionHub = withInventory.isAuthenticated && withInventory.storeProfile.approved && controls.showAdminHub,
            showEarningsDashboard = withInventory.isAuthenticated && withInventory.storeProfile.approved && controls.showEarningsDashboard,
            showSecurityShield = withInventory.isAuthenticated && withInventory.storeProfile.approved && controls.showSecurityShield,
            authLockoutSeconds = controls.authLockoutSeconds,
            soundEnabled = controls.sound,
            productSearchQuery = controls.search,
            productSaveInProgress = controls.productSaveInProgress,
            storeProfile = controls.storeDutyMutation.optimisticIsOpen?.let { withInventory.storeProfile.copy(isOpen = it) }
                ?: withInventory.storeProfile,
            isStoreDutyUpdating = controls.storeDutyMutation.isUpdating,
            activeToast = toast,
            pickupCodeNotices = if (withInventory.isAuthenticated && withInventory.storeProfile.approved) pickupCodeNotices else emptyList()
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = StoreUiState()
    )

    init {
        // Retire the optimistic override only after a newer authoritative D1 profile is observed.
        viewModelScope.launch {
            baseUiState.collect { serverState ->
                val mutation = _storeDutyMutation.value
                if (serverState.isAuthenticated && shouldClearStoreDutyOverride(mutation, serverState.storeProfile)) {
                    _storeDutyMutation.value = StoreDutyMutationState()
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            _runtimeTamperState.value = SecurityGuard.inspectRuntimeTamper()
        }

        // A pickup code is a one-time secret. Clear any queued plaintext codes
        // as soon as the Store session is no longer authenticated.
        viewModelScope.launch {
            repo.authSessionFlow.collect { session ->
                if (!session.isFullyAuthenticated) _pickupCodeNotices.value = emptyList()
            }
        }

        // Dedicated lightweight order observer keeps KOT alerts responsive even if
        // a slower profile/finance endpoint is still loading the full Store dashboard.
        // API-level short-lived cache coalesces overlapping reads with the dashboard stream.
        viewModelScope.launch {
            storeOrdersFlow
                .map { orders -> orders.firstOrNull { it.status in setOf("PLACED", "CONFIRMED") } }
                .filterNotNull()
                .collect { incomingOrder ->
                onIncomingKotOrder(incomingOrder)
            }
        }

        if (enablePeriodicRinging) {
            viewModelScope.launch {
                while (true) {
                    val state = uiState.value
                    if (state.isAuthenticated && state.soundEnabled && state.ringingOrderCount > 0) {
                        playKotChime()
                    }
                    delay(3500L)
                }
            }
        }

        // Keep order ledger snapshots and reversals in the Cloudflare-backed repository
        viewModelScope.launch {
            storeBundleFlow.collect { bundle ->
                if (bundle != null && bundle.orders.isNotEmpty()) {
                    val effectiveRules = EarningsCalculator.effectiveRules(
                        bundle.commissionRules,
                        bundle.adminSettings
                    )
                    val productIndex = EarningsCalculator.buildProductIndex(bundle.products)
                    bundle.orders.forEach { order ->
                        val existing = bundle.storeLedger[order.orderId]
                        val reversed = EarningsCalculator.isOrderReversed(order)
                        val needsCreate = existing == null || !existing.commissionDeducted
                        val needsReversal = existing != null && existing.commissionDeducted &&
                            reversed && existing.ledgerStatus != "REVERSED"
                        if (needsCreate || needsReversal) {
                            val entry = EarningsCalculator.buildOrUpdateOrderLedger(
                                order = order,
                                productsByIdOrName = productIndex,
                                rules = effectiveRules,
                                existingEntry = existing,
                                storeName = bundle.profile.name
                            )
                            repo.syncOrderEarningsLedger(entry)
                        }
                    }
                }
            }
        }
    }

    private fun onIncomingKotOrder(order: StoreOrder) {
        if (!StoreUtils.isActionableKotOrder(order)) return
        if (!alertedKotOrderIds.add(order.orderId)) return
        val current = uiState.value
        val risk = SecurityGuard.evaluateOrderRisk(
            order = order,
            allOrders = current.allOrders,
            customers = current.customers,
            config = _securityConfig.value,
            safeMarkedOrderIds = _safeMarkedOrderIds.value
        )
        if (_soundEnabled.value) {
            playKotChime()
        }
        val alertText = if (risk.level == OrderRiskLevel.HIGH || risk.level == OrderRiskLevel.CRITICAL) {
            val topFlag = risk.reasons.firstOrNull().orEmpty()
            "SCAM/SPAM RISK #${order.orderId.takeLast(6)}: ${topFlag.ifBlank { risk.level.label }}"
        } else {
            StoreUtils.formatIncomingKotAlertText(order)
        }
        showToast(
            text = alertText,
            kind = if (risk.level == OrderRiskLevel.HIGH || risk.level == OrderRiskLevel.CRITICAL) {
                ToastKind.DANGER
            } else {
                ToastKind.WARNING
            },
            isKotAlert = true
        )
    }

    fun showToast(
        text: String,
        kind: ToastKind = ToastKind.SUCCESS,
        isKotAlert: Boolean = false
    ) {
        val msg = ToastMessage(
            id = System.currentTimeMillis(),
            text = text,
            kind = kind,
            isKotAlert = isKotAlert
        )
        _toast.value = msg
        val durationMs = if (isKotAlert) 5500L else 3600L
        viewModelScope.launch {
            delay(durationMs)
            if (_toast.value?.id == msg.id) {
                _toast.value = null
            }
        }
    }

    fun onToastTapped() {
        val current = _toast.value
        if (current?.isKotAlert == true) {
            _showAdminCommissionHub.value = false
            _showEarningsDashboard.value = false
            _showSecurityShield.value = false
            _selectedTab.value = PartnerTab.ORDERS
        }
        _toast.value = null
    }

    fun dismissToast() {
        _toast.value = null
    }

    fun clearAuthError() {
        _authError.value = ""
        _authSuccessMessage.value = ""
    }

    fun selectTab(tab: PartnerTab) {
        _selectedTab.value = tab
    }

    fun openAdminCommissionHub() {
        showToast("Commission rules and inventory approvals are managed from the Admin panel.", ToastKind.INFO)
    }

    fun closeAdminCommissionHub() {
        _showAdminCommissionHub.value = false
    }

    fun openEarningsDashboard() {
        _showEarningsDashboard.value = true
    }

    fun closeEarningsDashboard() {
        _showEarningsDashboard.value = false
    }

    fun openSecurityShield() {
        _showSecurityShield.value = true
    }

    fun closeSecurityShield() {
        _showSecurityShield.value = false
    }

    fun updateSecurityConfig(transform: (SecurityShieldConfig) -> SecurityShieldConfig) {
        _securityConfig.value = transform(_securityConfig.value)
    }

    fun togglePanicSafeMode() {
        val next = !_securityConfig.value.panicSafeModeActive
        val previous = _securityConfig.value.panicSafeModeActive
        _securityConfig.value = _securityConfig.value.copy(panicSafeModeActive = next)
        val state = uiState.value
        if (next && state.isAuthenticated && state.storeProfile.isOpen) {
            viewModelScope.launch {
                repo.toggleStoreOpen(state.uid, false).onSuccess {
                    showToast("Panic Safe-Mode ACTIVE: Store closed & payouts locked!", ToastKind.DANGER)
                }.onFailure { error ->
                    _securityConfig.value = _securityConfig.value.copy(panicSafeModeActive = previous)
                    showToast("Panic Safe-Mode could not close the Store: ${error.localizedMessage ?: "Network error"}", ToastKind.DANGER)
                }
            }
        } else {
            showToast(
                text = if (next) "Panic Safe-Mode ACTIVE: payouts locked." else "Panic Safe-Mode deactivated.",
                kind = if (next) ToastKind.DANGER else ToastKind.SUCCESS
            )
        }
    }

    fun markOrderVerifiedSafe(orderId: String) {
        if (orderId.isBlank()) return
        val previous = _safeMarkedOrderIds.value
        viewModelScope.launch {
            repo.clearOrderSpamFlag(orderId).onSuccess {
                _safeMarkedOrderIds.value = _safeMarkedOrderIds.value + orderId
                showToast("Order #${orderId.takeLast(6)} marked verified safe.", ToastKind.SUCCESS)
            }.onFailure { error ->
                _safeMarkedOrderIds.value = previous
                showToast("Could not clear order risk flag: ${error.localizedMessage ?: "Network error"}", ToastKind.DANGER)
            }
        }
    }

    fun reportAndRejectSpamOrder(order: StoreOrder, assessment: OrderRiskAssessment) {
        val state = uiState.value
        val reason = assessment.reasons.joinToString(" • ").ifBlank { "Suspected Scam / Spam Order" }
        viewModelScope.launch {
            repo.reportOrderSpam(
                orderId = order.orderId,
                storeId = state.uid,
                customerUid = order.customerUid,
                phone = order.phone,
                reason = reason,
                riskScore = assessment.score
            ).onSuccess {
                val cancelledOrder = order.copy(status = "CANCELLED", cancelReason = reason, isSpamSuspect = true)
                val reversedEntry = EarningsCalculator.buildOrUpdateOrderLedger(
                    order = cancelledOrder,
                    productsByIdOrName = EarningsCalculator.buildProductIndex(state.products),
                    rules = state.commissionRules,
                    existingEntry = state.orderLedgerEntries[order.orderId],
                    storeName = state.storeProfile.name
                )
                repo.syncOrderEarningsLedger(reversedEntry)
                showToast("Spam reported & order #${order.orderId.takeLast(6)} blocked!", ToastKind.DANGER)
            }.onFailure {
                showToast("Failed to report spam order.", ToastKind.DANGER)
            }
        }
    }

    fun toggleSound() {
        val next = !_soundEnabled.value
        _soundEnabled.value = next
        showToast(
            if (next) "Order sound alert active." else "Order sound muted.",
            ToastKind.INFO
        )
    }

    fun updateProductSearch(query: String) {
        _productSearch.value = query
    }

    fun login(email: String, password: String) {
        if (_authLockoutSeconds.value > 0) {
            _authError.value = "Too many failed attempts. Wait ${_authLockoutSeconds.value}s."
            return
        }
        val cleanEmail = email.trim()
        if (!SecurityGuard.isValidEmail(cleanEmail) || password.isBlank()) {
            _authError.value = "Please enter a valid email and password."
            return
        }
        viewModelScope.launch {
            _authLoading.value = true
            _authError.value = ""
            _authSuccessMessage.value = ""
            repo.signIn(cleanEmail, password)
                .onSuccess {
                    failedLoginAttempts = 0
                    _authLockoutSeconds.value = 0
                }
                .onFailure { error ->
                    if (error is com.example.data.ChutkiApiException &&
                        error.code == "EMAIL_VERIFICATION_REQUIRED") {
                        failedLoginAttempts = 0
                        _authLockoutSeconds.value = 0
                        _authError.value = error.localizedMessage ?: "Verify your Store email to continue."
                    } else {
                        failedLoginAttempts++
                        if (failedLoginAttempts >= 5) {
                            failedLoginAttempts = 0
                            startAuthLockout(30)
                            _authError.value = "Too many failed attempts. Login locked for 30s."
                        } else {
                            _authError.value = error.localizedMessage ?: "Login failed"
                        }
                    }
                }
            _authLoading.value = false
        }
    }

    fun signInWithGoogleIdToken(idToken: String) {
        if (idToken.isBlank()) {
            _authError.value = "Google ID token was empty. Try again."
            return
        }
        viewModelScope.launch {
            _authLoading.value = true
            _authError.value = ""
            _authSuccessMessage.value = ""
            repo.signInWithGoogleIdToken(idToken)
                .onSuccess {
                    failedLoginAttempts = 0
                    _authLockoutSeconds.value = 0
                    showToast("Signed in with Google!", ToastKind.SUCCESS)
                }
                .onFailure { err ->
                    _authError.value = err.localizedMessage ?: "Google Sign-In failed"
                }
            _authLoading.value = false
        }
    }

    fun reportGoogleSignInError(message: String) {
        _authLoading.value = false
        _authError.value = message
    }

    fun sendPasswordReset(email: String, onDone: () -> Unit = {}) {
        val cleanEmail = email.trim()
        if (!SecurityGuard.isValidEmail(cleanEmail)) {
            _authError.value = "Enter a valid store email address for password reset."
            return
        }
        viewModelScope.launch {
            _authLoading.value = true
            _authError.value = ""
            _authSuccessMessage.value = ""
            repo.sendPasswordResetEmail(cleanEmail)
                .onSuccess {
                    val notice = "Password reset request submitted for $cleanEmail. Admin will verify the Store owner before resetting the account."
                    _authSuccessMessage.value = notice
                    showToast("Password reset request sent to Admin.", ToastKind.SUCCESS)
                    onDone()
                }
                .onFailure { err ->
                    _authError.value = err.localizedMessage ?: "Could not send password reset email."
                }
            _authLoading.value = false
        }
    }

    fun resendVerificationEmail() {
        val email = uiState.value.verificationEmail.trim()
        if (!SecurityGuard.isValidEmail(email)) {
            _authError.value = "Store email address is missing. Sign in again to request a code."
            return
        }
        if (_resendCooldownSeconds.value > 0) return
        viewModelScope.launch {
            _authLoading.value = true
            _authError.value = ""
            _authSuccessMessage.value = ""
            repo.resendStoreVerification(email)
                .onSuccess { sent ->
                    startResendCooldown(60)
                    if (sent) {
                        _authSuccessMessage.value = "A 6-digit verification code was sent to $email. Check Inbox and Spam."
                        showToast("Store verification code sent.", ToastKind.SUCCESS)
                    } else {
                        _authSuccessMessage.value = "A code was recently requested. Check Inbox and Spam, then try again when the timer ends."
                        showToast("Please wait before requesting another code.", ToastKind.WARNING)
                    }
                }
                .onFailure { error ->
                    _authError.value = error.localizedMessage ?: "Could not resend Store verification code."
                }
            _authLoading.value = false
        }
    }

    fun checkEmailVerification(code: String) {
        val email = uiState.value.verificationEmail.trim()
        val cleanCode = code.trim()
        if (!SecurityGuard.isValidEmail(email)) {
            _authError.value = "Store email address is missing. Sign in again."
            return
        }
        if (!Regex("^\\d{6}$").matches(cleanCode)) {
            _authError.value = "Enter the 6-digit code sent to your Store email."
            return
        }
        viewModelScope.launch {
            _authLoading.value = true
            _authError.value = ""
            _authSuccessMessage.value = ""
            repo.verifyStoreEmail(email, cleanCode)
                .onSuccess {
                    failedLoginAttempts = 0
                    _authLockoutSeconds.value = 0
                    _resendCooldownSeconds.value = 0
                    _authSuccessMessage.value = "Email verified. Store account sign-in completed."
                    showToast("Store email verified successfully.", ToastKind.SUCCESS)
                }
                .onFailure { error ->
                    _authError.value = error.localizedMessage ?: "Verification code is invalid or expired."
                }
            _authLoading.value = false
        }
    }

    private fun startAuthLockout(seconds: Int) {
        viewModelScope.launch {
            for (rem in seconds downTo 1) {
                _authLockoutSeconds.value = rem
                delay(1000L)
            }
            _authLockoutSeconds.value = 0
        }
    }

    private fun startResendCooldown(seconds: Int) {
        viewModelScope.launch {
            for (rem in seconds downTo 1) {
                _resendCooldownSeconds.value = rem
                delay(1000L)
            }
            _resendCooldownSeconds.value = 0
        }
    }

    fun registerStore(
        name: String,
        email: String,
        cuisine: String,
        address: String,
        phone: String,
        upiId: String,
        password: String,
        lat: Double,
        lng: Double
    ) {
        val cleanName = StoreUtils.sanitizeText(name)
        val cleanCuisine = StoreUtils.sanitizeText(cuisine)
        val cleanAddress = StoreUtils.sanitizeText(address)
        val cleanEmail = email.trim()
        val cleanPhone = phone.trim()
        val cleanUpi = upiId.trim()

        if (cleanName.isBlank() || !SecurityGuard.isValidEmail(cleanEmail) || cleanCuisine.isBlank() || cleanAddress.isBlank()) {
            _authError.value = "Please complete all required store fields with a valid email."
            return
        }
        if (!StoreUtils.isValidIndianMobile(cleanPhone)) {
            _authError.value = "Enter valid 10-digit mobile number!"
            return
        }

        if (!lat.isFinite() || lat !in -90.0..90.0 ||
            !lng.isFinite() || lng !in -180.0..180.0) {
            _authError.value = "Store location missing. Tap Auto GPS and allow location permission before registering."
            return
        }
        if (!StoreUtils.isValidUpiId(cleanUpi)) {
            _authError.value = "Enter valid UPI ID (e.g. store@okicici)!"
            return
        }
        if (password.length < 10) {
            _authError.value = "Use a password with at least 10 characters."
            return
        }
        val pwCheck = SecurityGuard.evaluatePasswordStrength(password)
        if (!pwCheck.isAcceptable) {
            _authError.value = pwCheck.message
            return
        }

        viewModelScope.launch {
            _authLoading.value = true
            _authError.value = ""
            _authSuccessMessage.value = ""
            repo.registerStore(
                name = cleanName,
                email = cleanEmail,
                cuisine = cleanCuisine,
                address = cleanAddress,
                phone = cleanPhone,
                upiId = cleanUpi,
                password = password,
                lat = lat,
                lng = lng
            ).onSuccess {
                _authSuccessMessage.value = "Store application submitted for $cleanEmail. Admin will review it; sign in after your Store owner account is approved."
            }.onFailure {
                _authError.value = it.localizedMessage ?: "Registration failed"
            }
            _authLoading.value = false
        }
    }

    fun logout() {
        _pickupCodeNotices.value = emptyList()
        _storeDutyMutation.value = StoreDutyMutationState()
        repo.signOut()
        _authError.value = ""
        _authSuccessMessage.value = ""
        _resendCooldownSeconds.value = 0
        _selectedTab.value = PartnerTab.ORDERS
        _showAdminCommissionHub.value = false
        _showEarningsDashboard.value = false
        _showSecurityShield.value = false
    }

    fun toggleStoreDuty() {
        val state = uiState.value
        if (!state.isAuthenticated || state.isStoreDutyUpdating) return
        if (state.storeProfile.suspended) {
            showToast("Store suspended by Admin!", ToastKind.DANGER)
            return
        }
        val newStatus = !state.storeProfile.isOpen
        if (newStatus && state.securityConfig.panicSafeModeActive) {
            showToast("Deactivate Panic Safe-Mode in Security Shield before opening store!", ToastKind.DANGER)
            return
        }
        if (!storeDutyMutex.tryLock()) return

        // Reflect the user's selection immediately instead of waiting for profile polling.
        _storeDutyMutation.value = StoreDutyMutationState(
            optimisticIsOpen = newStatus,
            isUpdating = true,
            baselineUpdatedAt = state.storeProfile.updatedAt
        )
        viewModelScope.launch {
            try {
                repo.toggleStoreOpen(state.uid, newStatus).onSuccess {
                    _storeDutyMutation.value = _storeDutyMutation.value.copy(
                        isUpdating = false,
                        awaitingServerEcho = true
                    )
                    showToast(
                        if (newStatus) "Dukaan OPEN ho gayi!" else "Dukaan CLOSED mark ho gayi.",
                        if (newStatus) ToastKind.SUCCESS else ToastKind.INFO
                    )
                }.onFailure { error ->
                    // Roll back the pill only when the Worker rejects the change.
                    _storeDutyMutation.value = StoreDutyMutationState()
                    showToast("Store status update failed: ${error.localizedMessage ?: "Network error"}", ToastKind.DANGER)
                }
            } finally {
                storeDutyMutex.unlock()
            }
        }
    }

    fun setOrderStatus(order: StoreOrder, newStatus: String) {
        val state = uiState.value
        if (state.storeProfile.suspended) {
            showToast("Store suspended by Admin!", ToastKind.DANGER)
            return
        }
        if (order.paymentMode == "UPI" && order.paymentStatus != "VERIFIED" &&
            newStatus != "CANCELLED" && newStatus != "REFUNDED"
        ) {
            showToast("UPI unverified! Dispatch blocked.", ToastKind.DANGER)
            return
        }
        if (!orderStatusUpdatesInFlight.add(order.orderId)) {
            showToast("Order update already in progress. Please wait for refresh.", ToastKind.INFO)
            return
        }
        viewModelScope.launch {
            try {
                repo.updateOrderStatus(order.orderId, newStatus, null).onSuccess { pickupCode ->
                    val updatedOrder = order.copy(status = newStatus)
                    val existingLedger = state.orderLedgerEntries[order.orderId]
                    val syncedEntry = EarningsCalculator.buildOrUpdateOrderLedger(
                        order = updatedOrder,
                        productsByIdOrName = EarningsCalculator.buildProductIndex(state.products),
                        rules = state.commissionRules,
                        existingEntry = existingLedger,
                        storeName = state.storeProfile.name
                    )
                    repo.syncOrderEarningsLedger(syncedEntry)
                    if (newStatus.uppercase() in setOf("CONFIRMED", "READY_FOR_PICKUP") && !pickupCode.isNullOrBlank()) {
                        val previousNotice = _pickupCodeNotices.value.firstOrNull { it.orderId == order.orderId }
                        if (previousNotice?.code != pickupCode) {
                            val notice = StorePickupCodeNotice(orderId = order.orderId, code = pickupCode)
                            _pickupCodeNotices.value = (
                                _pickupCodeNotices.value.filterNot { it.orderId == order.orderId } + notice
                            ).takeLast(10)
                        }
                        showToast(
                            if (newStatus.equals("confirmed", ignoreCase = true))
                                "Order accepted. Pickup code is shown for this order; share it only with its assigned Rider at the Store."
                            else
                                "Order ready. The assigned Rider can now reveal this code after arriving at the Store.",
                            ToastKind.SUCCESS
                        )
                    } else {
                        showToast("Order status: $newStatus!", ToastKind.INFO)
                    }
                }.onFailure {
                    showToast("Update failed: ${it.localizedMessage}", ToastKind.DANGER)
                }
            } finally {
                orderStatusUpdatesInFlight.remove(order.orderId)
            }
        }
    }

    fun dismissPickupCodeNotice(orderId: String) {
        // Close only the one-time dialog. Keep the code in memory so the order card
        // can continue showing it during this authenticated app session.
        _pickupCodeNotices.value = _pickupCodeNotices.value.map { notice ->
            if (notice.orderId == orderId) notice.copy(dialogDismissed = true) else notice
        }
    }

    fun rejectOrder(orderId: String, reason: String) {
        val state = uiState.value
        val cleanReason = StoreUtils.sanitizeText(reason).ifBlank { "Item Out of Stock / Unverified UPI" }
        viewModelScope.launch {
            repo.rejectOrder(orderId, cleanReason).onSuccess {
                val matched = state.allOrders.firstOrNull { it.orderId == orderId }
                if (matched != null) {
                    val cancelledOrder = matched.copy(status = "CANCELLED", cancelReason = cleanReason)
                    val reversedEntry = EarningsCalculator.buildOrUpdateOrderLedger(
                        order = cancelledOrder,
                        productsByIdOrName = EarningsCalculator.buildProductIndex(state.products),
                        rules = state.commissionRules,
                        existingEntry = state.orderLedgerEntries[orderId],
                        storeName = state.storeProfile.name
                    )
                    repo.syncOrderEarningsLedger(reversedEntry)
                }
                showToast("Order rejected & earnings reversed.", ToastKind.DANGER)
            }.onFailure { error ->
                val detail = error.message?.trim().orEmpty()
                showToast(
                    if (detail.isNotBlank()) "Failed to reject order: $detail" else "Failed to reject order. Please refresh and retry.",
                    ToastKind.DANGER
                )
            }
        }
    }

    fun saveProduct(
        itemId: String?,
        name: String,
        purchaseCostText: String,
        sellingPriceText: String,
        commissionPercentText: String,
        commissionRuleSource: CommissionRuleSource,
        mrpText: String,
        category: String,
        isOnSale: Boolean,
        saleBadgeText: String,
        searchKeywords: String,
        description: String,
        imageUrlRaw: String,
        stockQtyText: String,
        available: Boolean,
        onDone: () -> Unit
    ) {
        val state = uiState.value
        if (!state.adminSettings.allowStoreProductEdit) {
            showToast("Catalog editing locked by Admin!", ToastKind.DANGER)
            return
        }
        val cleanName = StoreUtils.sanitizeText(name)
        val cleanDescription = StoreUtils.sanitizeText(description)
        var cleanImg = StoreUtils.cleanAndResolveImageUrl(imageUrlRaw)
        val galleryDataUrl = imageUrlRaw.takeIf { it.startsWith("data:image/", ignoreCase = true) }

        if (cleanName.isBlank()) {
            showToast("Product name enter karein!", ToastKind.DANGER)
            return
        }
        if (cleanDescription.length > 240) {
            showToast("Product description 240 characters se chhota rakhein!", ToastKind.DANGER)
            return
        }
        val stockQty = stockQtyText.trim().toIntOrNull()
        if (stockQty == null || stockQty !in 0..1_000_000) {
            showToast("Stock quantity 0 se 10,00,000 units ke beech whole number honi chahiye!", ToastKind.DANGER)
            return
        }

        val validation = EarningsCalculator.validateAndCalculate(
            purchaseCostText = purchaseCostText,
            sellingPriceText = sellingPriceText,
            commissionPercentText = commissionPercentText,
            ruleSource = commissionRuleSource,
            allowLossMakingProducts = state.commissionRules.allowLossMakingProducts
        )
        if (!validation.isValid || validation.breakdown == null) {
            showToast(validation.errorMessage ?: "Invalid pricing values!", ToastKind.DANGER)
            return
        }
        if (galleryDataUrl == null && cleanImg.isBlank()) {
            showToast("Photo upload karein ya valid HTTPS image URL dalein!", ToastKind.DANGER)
            return
        }
        if (galleryDataUrl == null && state.securityConfig.strictLinkSanitizer &&
            !SecurityGuard.isSafeExternalUrl(cleanImg)
        ) {
            showToast("Blocked suspicious/shortened image URL! Use direct HTTPS image.", ToastKind.DANGER)
            return
        }

        val calc = validation.breakdown
        val mrp = mrpText.toDoubleOrNull() ?: 0.0
        val effectiveMrp = if (mrp > calc.sellingPrice) EarningsCalculator.round2(mrp) else calc.sellingPrice
        val discountPct = if (effectiveMrp > calc.sellingPrice) {
            (((effectiveMrp - calc.sellingPrice) / effectiveMrp) * 100.0).roundToInt()
        } else 0
        val now = System.currentTimeMillis()

        val payload = mutableMapOf<String, Any>(
            "name" to cleanName,
            "price" to calc.sellingPrice,
            "sellingPrice" to calc.sellingPrice,
            "purchaseCost" to calc.purchaseCost,
            "commissionPercentage" to calc.commissionPercentage,
            "commissionAmount" to calc.commissionAmount,
            "storeEarning" to calc.storeEarning,
            "estimatedProfit" to calc.estimatedProfit,
            "commissionRuleSource" to calc.ruleSource.name,
            "lastUpdated" to now,
            "mrp" to effectiveMrp,
            "discountPercent" to discountPct,
            "isOnSale" to isOnSale,
            "saleBadgeText" to StoreUtils.sanitizeText(saleBadgeText),
            "searchKeywords" to StoreUtils.sanitizeText(searchKeywords),
            "category" to category.trim().uppercase(),
            "description" to cleanDescription,
            "imageUrl" to cleanImg,
            "stockQty" to stockQty,
            "available" to available,
            "adminApproved" to false,
            "approvalStatus" to "PENDING",
            "updatedAt" to now
        )

        if (!productSaveMutex.tryLock()) {
            showToast("Product save already chal raha hai. Please wait.", ToastKind.INFO)
            return
        }
        if (itemId.isNullOrBlank()) {
            payload["requestId"] = resolveProductCreateRequestId(payload)
        }
        _productSaveInProgress.value = true

        viewModelScope.launch {
            try {
                if (galleryDataUrl != null) {
                    repo.uploadProductImage(galleryDataUrl).onSuccess { uploadedUrl ->
                        payload["imageUrl"] = uploadedUrl
                        saveProductPayload(state.uid, itemId, payload, onDone)
                    }.onFailure { error ->
                        showToast("Product photo upload failed: ${error.localizedMessage}", ToastKind.DANGER)
                    }
                } else {
                    if (cleanImg.length > 500 || !cleanImg.startsWith("https://")) {
                        showToast("Valid HTTPS image URL dalein.", ToastKind.DANGER)
                        return@launch
                    }
                    payload["imageUrl"] = cleanImg
                    saveProductPayload(state.uid, itemId, payload, onDone)
                }
            } catch (error: Exception) {
                showToast("Product save failed: ${error.localizedMessage}", ToastKind.DANGER)
            } finally {
                _productSaveInProgress.value = false
                productSaveMutex.unlock()
            }
        }
    }

    private fun resolveProductCreateRequestId(payload: Map<String, Any>): String {
        // Keep the same key for a retry of the same form payload, but issue a new
        // key when the Store changes any product field or starts a fresh Add flow.
        val stablePayload = payload.toSortedMap()
            .filterKeys { it != "lastUpdated" && it != "updatedAt" && it != "requestId" }
            .entries.joinToString("\\n") { "${it.key}=${it.value}" }
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(stablePayload.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        if (fingerprint != lastProductCreateFingerprint || lastProductCreateRequestId.isNullOrBlank()) {
            lastProductCreateFingerprint = fingerprint
            lastProductCreateRequestId = UUID.randomUUID().toString()
        }
        return lastProductCreateRequestId!!
    }

    private suspend fun saveProductPayload(uid: String, itemId: String?, payload: Map<String, Any>, onDone: () -> Unit) {
        repo.saveProduct(uid, itemId, payload).onSuccess {
            if (itemId.isNullOrBlank() && payload["requestId"] == lastProductCreateRequestId) {
                lastProductCreateFingerprint = null
                lastProductCreateRequestId = null
            }
            onDone()
            showToast("Product & earnings saved for Admin verification!", ToastKind.SUCCESS)
        }.onFailure {
            showToast("Save failed: ${it.localizedMessage}", ToastKind.DANGER)
        }
    }

    private fun setOptimisticStock(productId: String, value: Int?) {
        val current = _inventoryOptimisticPatches.value
        val patch = (current[productId] ?: InventoryOptimisticPatch()).copy(stockQty = value)
        _inventoryOptimisticPatches.value = if (patch.stockQty == null && patch.available == null) current - productId else current + (productId to patch)
    }

    private fun setOptimisticAvailability(productId: String, value: Boolean?) {
        val current = _inventoryOptimisticPatches.value
        val patch = (current[productId] ?: InventoryOptimisticPatch()).copy(available = value)
        _inventoryOptimisticPatches.value = if (patch.stockQty == null && patch.available == null) current - productId else current + (productId to patch)
    }

    fun toggleProductStock(item: ProductItem) {
        val state = uiState.value
        val next = !item.available
        // Compose reflects the toggle on the next frame; the network write does not block the UI.
        setOptimisticAvailability(item.itemId, next)
        val lock = inventoryMutationLocks.getOrPut(item.itemId) { Mutex() }
        viewModelScope.launch {
            lock.withLock {
                repo.toggleProductStock(state.uid, item.itemId, next).onSuccess {
                    showToast(
                        when {
                            !next -> "Listing paused. Customers cannot order this item."
                            item.stockQty != null && item.stockQty <= 0 -> "Listing enabled, but stock is 0. Restock before selling."
                            else -> "Listing enabled. Stock is available."
                        },
                        ToastKind.INFO
                    )
                }.onFailure { error ->
                    // Do not roll back a newer tap that is already queued for this product.
                    if (_inventoryOptimisticPatches.value[item.itemId]?.available == next) {
                        val serverValue = baseUiState.value.products.firstOrNull { it.itemId == item.itemId }?.available
                        setOptimisticAvailability(item.itemId, serverValue)
                    }
                    showToast("Listing update failed: ${error.localizedMessage}", ToastKind.DANGER)
                }
            }
        }
    }

    fun deleteProduct(item: ProductItem) {
        val state = uiState.value
        if (!state.adminSettings.allowStoreProductEdit) return
        viewModelScope.launch {
            repo.deleteProduct(state.uid, item.itemId).onSuccess {
                showToast("Product removed.", ToastKind.DANGER)
            }.onFailure { error ->
                showToast("Product could not be deleted: ${error.localizedMessage ?: "Network error"}", ToastKind.DANGER)
            }
        }
    }

    fun toggleApproveInventory(item: ProductItem) {
        val state = uiState.value
        val nextApproved = !item.adminApproved
        viewModelScope.launch {
            repo.setInventoryApproval(state.uid, item.itemId, nextApproved).onSuccess {
                showToast(
                    if (nextApproved) "${item.name} inventory update approved."
                    else "${item.name} moved to pending review.",
                    if (nextApproved) ToastKind.SUCCESS else ToastKind.INFO
                )
            }.onFailure {
                showToast("Approval update failed: ${it.localizedMessage}", ToastKind.DANGER)
            }
        }
    }

    fun toggleFlagInventory(item: ProductItem, reason: String = "") {
        val state = uiState.value
        val nextFlagged = !item.inventoryFlagged
        val cleanReason = StoreUtils.sanitizeText(reason).ifBlank { "Needs stock/price verification" }
        viewModelScope.launch {
            repo.setInventoryFlag(state.uid, item.itemId, nextFlagged, cleanReason).onSuccess {
                showToast(
                    if (nextFlagged) "${item.name} flagged for review."
                    else "${item.name} flag cleared.",
                    if (nextFlagged) ToastKind.WARNING else ToastKind.INFO
                )
            }.onFailure {
                showToast("Flag update failed: ${it.localizedMessage}", ToastKind.DANGER)
            }
        }
    }

    fun updateStockQty(item: ProductItem, newQty: Int) {
        val state = uiState.value
        val safeQty = newQty.coerceIn(0, 1_000_000)
        if (item.stockQty == safeQty) return
        // Stock number and meter update locally immediately; Worker persistence runs asynchronously.
        setOptimisticStock(item.itemId, safeQty)
        val lock = inventoryMutationLocks.getOrPut(item.itemId) { Mutex() }
        viewModelScope.launch {
            lock.withLock {
                repo.updateProductStockQty(state.uid, item.itemId, safeQty).onSuccess {
                    showToast("Stock level updated to $safeQty units.", ToastKind.INFO)
                }.onFailure { error ->
                    // A late failure must never overwrite a more recent optimistic stock value.
                    if (_inventoryOptimisticPatches.value[item.itemId]?.stockQty == safeQty) {
                        val serverValue = baseUiState.value.products.firstOrNull { it.itemId == item.itemId }?.stockQty
                        setOptimisticStock(item.itemId, serverValue)
                    }
                    showToast("Stock update failed: ${error.localizedMessage}", ToastKind.DANGER)
                }
            }
        }
    }

    fun quickSeedProducts() {
        showToast(
            "Demo product seeding is disabled. Add real products individually so no sample data enters production.",
            ToastKind.INFO
        )
    }

    fun saveGlobalCommissionSettings(
        percentText: String,
        globalRuleEnabled: Boolean,
        allowLossMakingProducts: Boolean
    ) {
        val pct = percentText.toDoubleOrNull()
        if (pct == null || !pct.isFinite() || pct < 0.0 || pct > 100.0) {
            showToast("Commission % must be between 0 and 100!", ToastKind.DANGER)
            return
        }
        viewModelScope.launch {
            repo.saveGlobalCommissionSettings(pct, globalRuleEnabled, allowLossMakingProducts).onSuccess {
                val updatedRules = uiState.value.commissionRules.copy(
                    globalCommissionPercent = EarningsCalculator.round2(pct),
                    globalRuleEnabled = globalRuleEnabled,
                    allowLossMakingProducts = allowLossMakingProducts
                )
                recalculateStoreCatalogProducts(updatedRules)
                showToast("Global commission settings updated & products recalculated!", ToastKind.SUCCESS)
            }.onFailure {
                showToast("Failed to save global settings: ${it.localizedMessage}", ToastKind.DANGER)
            }
        }
    }

    fun saveStoreCommissionRule(storeId: String, storeName: String, percentText: String, enabled: Boolean) {
        val pct = percentText.toDoubleOrNull()
        if (storeId.isBlank()) {
            showToast("Select or enter a Store ID!", ToastKind.DANGER)
            return
        }
        if (pct == null || !pct.isFinite() || pct < 0.0 || pct > 100.0) {
            showToast("Store commission % must be between 0 and 100!", ToastKind.DANGER)
            return
        }
        viewModelScope.launch {
            repo.saveStoreCommissionRule(storeId, storeName, pct, enabled).onSuccess {
                val current = uiState.value.commissionRules
                val updated = current.copy(
                    storeCommissions = current.storeCommissions + (storeId.trim() to com.example.model.CommissionRuleEntry(
                        targetId = storeId.trim(),
                        targetLabel = storeName,
                        storeId = storeId.trim(),
                        percent = EarningsCalculator.round2(pct),
                        enabled = enabled
                    ))
                )
                if (storeId.trim() == uiState.value.uid) {
                    recalculateStoreCatalogProducts(updated)
                }
                showToast("Store commission rule saved!", ToastKind.SUCCESS)
            }.onFailure {
                showToast("Failed: ${it.localizedMessage}", ToastKind.DANGER)
            }
        }
    }

    fun deleteStoreCommissionRule(storeId: String) {
        viewModelScope.launch {
            repo.deleteStoreCommissionRule(storeId).onSuccess {
                val current = uiState.value.commissionRules
                recalculateStoreCatalogProducts(
                    current.copy(storeCommissions = current.storeCommissions - storeId.trim())
                )
                showToast("Store commission rule removed.", ToastKind.INFO)
            }
        }
    }

    fun saveCategoryCommissionRule(categoryId: String, categoryName: String, percentText: String, enabled: Boolean) {
        val pct = percentText.toDoubleOrNull()
        if (categoryId.isBlank()) {
            showToast("Select or enter a Category!", ToastKind.DANGER)
            return
        }
        if (pct == null || !pct.isFinite() || pct < 0.0 || pct > 100.0) {
            showToast("Category commission % must be between 0 and 100!", ToastKind.DANGER)
            return
        }
        val cleanCat = categoryId.trim().uppercase()
        viewModelScope.launch {
            repo.saveCategoryCommissionRule(cleanCat, categoryName, pct, enabled).onSuccess {
                val current = uiState.value.commissionRules
                recalculateStoreCatalogProducts(
                    current.copy(
                        categoryCommissions = current.categoryCommissions + (cleanCat to com.example.model.CommissionRuleEntry(
                            targetId = cleanCat,
                            targetLabel = categoryName,
                            percent = EarningsCalculator.round2(pct),
                            enabled = enabled
                        ))
                    )
                )
                showToast("Category commission saved & recalculated!", ToastKind.SUCCESS)
            }.onFailure {
                showToast("Failed: ${it.localizedMessage}", ToastKind.DANGER)
            }
        }
    }

    fun deleteCategoryCommissionRule(categoryId: String) {
        val cleanCat = categoryId.trim().uppercase()
        viewModelScope.launch {
            repo.deleteCategoryCommissionRule(cleanCat).onSuccess {
                val current = uiState.value.commissionRules
                recalculateStoreCatalogProducts(
                    current.copy(categoryCommissions = current.categoryCommissions - cleanCat)
                )
                showToast("Category commission rule removed.", ToastKind.INFO)
            }
        }
    }

    fun saveProductCommissionRule(
        productId: String,
        storeId: String,
        productName: String,
        percentText: String,
        enabled: Boolean
    ) {
        val pct = percentText.toDoubleOrNull()
        if (productId.isBlank()) {
            showToast("Select a Product!", ToastKind.DANGER)
            return
        }
        if (pct == null || !pct.isFinite() || pct < 0.0 || pct > 100.0) {
            showToast("Product commission % must be between 0 and 100!", ToastKind.DANGER)
            return
        }
        viewModelScope.launch {
            repo.saveProductCommissionRule(productId, storeId, productName, pct, enabled).onSuccess {
                val current = uiState.value.commissionRules
                recalculateStoreCatalogProducts(
                    current.copy(
                        productCommissions = current.productCommissions + (productId.trim() to com.example.model.CommissionRuleEntry(
                            targetId = productId.trim(),
                            targetLabel = productName,
                            storeId = storeId,
                            percent = EarningsCalculator.round2(pct),
                            enabled = enabled
                        ))
                    )
                )
                showToast("Product commission override saved!", ToastKind.SUCCESS)
            }.onFailure {
                showToast("Failed: ${it.localizedMessage}", ToastKind.DANGER)
            }
        }
    }

    fun deleteProductCommissionRule(productId: String) {
        viewModelScope.launch {
            repo.deleteProductCommissionRule(productId).onSuccess {
                val current = uiState.value.commissionRules
                recalculateStoreCatalogProducts(
                    current.copy(productCommissions = current.productCommissions - productId.trim())
                )
                showToast("Product override removed.", ToastKind.INFO)
            }
        }
    }

    private suspend fun recalculateStoreCatalogProducts(updatedRules: CommissionRules) {
        val state = uiState.value
        if (!state.isAuthenticated || state.uid.isBlank()) return
        val now = System.currentTimeMillis()
        state.products.forEach { item ->
            if (item.commissionRuleSource == CommissionRuleSource.CUSTOM_OVERRIDE.name) return@forEach
            val resolved = EarningsCalculator.resolveCommission(
                productId = item.itemId,
                storeId = state.uid,
                category = item.category,
                rules = updatedRules
            )
            val sell = if (item.sellingPrice > 0.0) item.sellingPrice else item.price
            if (sell > 0.0) {
                val calc = EarningsCalculator.calculate(
                    purchaseCost = item.purchaseCost,
                    sellingPrice = sell,
                    commissionPercent = resolved.percent,
                    ruleSource = resolved.source
                )
                repo.saveProduct(
                    state.uid,
                    item.itemId,
                    mapOf(
                        "sellingPrice" to calc.sellingPrice,
                        "price" to calc.sellingPrice,
                        "commissionPercentage" to calc.commissionPercentage,
                        "commissionAmount" to calc.commissionAmount,
                        "storeEarning" to calc.storeEarning,
                        "estimatedProfit" to calc.estimatedProfit,
                        "commissionRuleSource" to calc.ruleSource.name,
                        "lastUpdated" to now
                    )
                )
            }
        }
    }

    fun requestPayout() {
        val state = uiState.value
        if (state.securityConfig.panicSafeModeActive) {
            showToast("Payouts locked while Panic Safe-Mode is active!", ToastKind.DANGER)
            return
        }
        val pending = state.pendingPayoutBalance
        val minPayout = state.adminSettings.minStorePayout
        val maxPayout = state.adminSettings.maxStorePayout

        if (pending <= 0.0) {
            showToast("No pending payout balance!", ToastKind.INFO)
            return
        }
        if (pending < minPayout) {
            showToast("Minimum ₹${minPayout.toInt()} required for payout!", ToastKind.WARNING)
            return
        }
        if (!StoreUtils.isValidUpiId(state.storeProfile.upiId)) {
            showToast("Save valid UPI ID in Store Settings first!", ToastKind.DANGER)
            selectTab(PartnerTab.PROFILE)
            return
        }
        if (state.payouts.any { it.status == "PENDING" }) {
            showToast("A payout request is already pending!", ToastKind.INFO)
            return
        }

        val reqAmount = ((min(pending, maxPayout)) * 100.0).roundToInt() / 100.0
        val payload = mapOf<String, Any>(
            "storeId" to state.uid,
            "storeName" to state.storeProfile.name.ifBlank { "Store" },
            "storePhone" to state.storeProfile.phone,
            "storeUpiId" to state.storeProfile.upiId,
            "amount" to reqAmount,
            "status" to "PENDING",
            "adminRef" to "",
            "createdAt" to System.currentTimeMillis()
        )
        viewModelScope.launch {
            repo.requestPayout(payload).onSuccess {
                showToast("₹${String.format("%.2f", reqAmount)} Payout Request sent to Admin!", ToastKind.SUCCESS)
            }.onFailure {
                showToast("Payout request failed.", ToastKind.DANGER)
            }
        }
    }

    fun saveStoreProfile(
        name: String,
        upiId: String,
        cuisine: String,
        phone: String,
        discountPercentText: String,
        discountMinText: String,
        address: String,
        hours: String,
        imageUrl: String,
        latText: String,
        lngText: String
    ) {
        val state = uiState.value
        val cleanPhone = phone.trim()
        val cleanUpi = upiId.trim()
        if (!StoreUtils.isValidIndianMobile(cleanPhone)) {
            showToast("Valid 10-digit mobile number enter karein!", ToastKind.DANGER)
            return
        }
        if (!StoreUtils.isValidUpiId(cleanUpi)) {
            showToast("Valid UPI ID enter karein!", ToastKind.DANGER)
            return
        }
        if (state.securityConfig.upiChangeLockEnabled &&
            state.storeProfile.upiId.isNotBlank() &&
            !cleanUpi.equals(state.storeProfile.upiId, ignoreCase = true)
        ) {
            showToast("UPI Payout Lock active! Unlock in Security Shield before changing UPI.", ToastKind.DANGER)
            return
        }
        val cleanLatText = latText.trim()
        val cleanLngText = lngText.trim()
        val hasLat = cleanLatText.isNotEmpty()
        val hasLng = cleanLngText.isNotEmpty()
        if (hasLat != hasLng) {
            showToast("GPS latitude and longitude dono fill karein, ya dono blank chhodein.", ToastKind.DANGER)
            return
        }
        val coordinates = if (hasLat && hasLng) {
            val lat = cleanLatText.toDoubleOrNull()
            val lng = cleanLngText.toDoubleOrNull()
            if (lat == null || lng == null || !lat.isFinite() || !lng.isFinite() ||
                lat !in -90.0..90.0 || lng !in -180.0..180.0) {
                showToast("Valid GPS coordinates enter karein ya Auto-Detect GPS use karein.", ToastKind.DANGER)
                return
            }
            lat to lng
        } else null
        val discountPctInput = discountPercentText.trim().toIntOrNull()
        val discountMinInput = discountMinText.trim().toDoubleOrNull()
        if (discountPctInput == null || discountPctInput !in 0..80 ||
            discountMinInput == null || !discountMinInput.isFinite() || discountMinInput !in 0.0..10000.0) {
            showToast("Discount percentage 0–80 aur minimum order ₹0–₹10,000 ke beech enter karein.", ToastKind.DANGER)
            return
        }
        val discountPct = discountPctInput
        val discountMin = discountMinInput
        val normalizedHours = hours.trim()
        val hoursPattern = Regex("""^(?:[01]\d|2[0-3]):[0-5]\d-(?:[01]\d|2[0-3]):[0-5]\d$""")
        val hoursParts = normalizedHours.split("-")
        if (!hoursPattern.matches(normalizedHours) || hoursParts.size != 2 || hoursParts[0] == hoursParts[1]) {
            showToast("Valid and different Store opening and closing times select karein.", ToastKind.DANGER)
            return
        }
        val selectedStoreIcon = imageUrl.trim()
        val allowedStoreIcons = setOf(
            "preset:grocery",
            "preset:vegetables",
            "preset:fruits",
            "preset:general"
        )
        if (selectedStoreIcon !in allowedStoreIcons) {
            showToast("Customer App ke liye 4 built-in Store icons mein se ek select karein.", ToastKind.DANGER)
            return
        }

        val updates = linkedMapOf<String, Any>(
            "name" to StoreUtils.sanitizeText(name),
            "upiId" to cleanUpi,
            "cuisine" to StoreUtils.sanitizeText(cuisine),
            "phone" to cleanPhone,
            "storeDiscountPercent" to discountPct,
            "storeDiscountMinOrder" to discountMin,
            "address" to StoreUtils.sanitizeText(address),
            "hours" to normalizedHours,
            "imageUrl" to selectedStoreIcon
        )
        coordinates?.let { (lat, lng) ->
            updates["lat"] = lat
            updates["lng"] = lng
            updates["locationLink"] = "https://www.google.com/maps?q=$lat,$lng"
        }
        viewModelScope.launch {
            repo.updateStoreProfile(state.uid, updates).onSuccess {
                showToast("Store profile, discounts & GPS saved!", ToastKind.SUCCESS)
            }.onFailure {
                showToast("Save failed: ${it.localizedMessage}", ToastKind.DANGER)
            }
        }
    }

    fun submitFeedback(subject: String, message: String, onDone: () -> Unit) {
        val state = uiState.value
        val cleanSubject = StoreUtils.sanitizeText(subject)
        val cleanMsg = StoreUtils.sanitizeText(message)
        if (cleanSubject.isBlank() || cleanMsg.isBlank()) {
            showToast("Please enter subject and message.", ToastKind.DANGER)
            return
        }
        val payload = mapOf<String, Any>(
            "role" to "STORE",
            "uid" to state.uid,
            "name" to state.storeProfile.name.ifBlank { "Store" },
            "phone" to state.storeProfile.phone,
            "subject" to cleanSubject,
            "message" to cleanMsg,
            "status" to "OPEN",
            "createdAt" to System.currentTimeMillis()
        )
        viewModelScope.launch {
            repo.submitFeedback(payload).onSuccess {
                onDone()
                showToast("Feedback sent to Admin Hub!", ToastKind.SUCCESS)
            }.onFailure {
                showToast("Failed to send feedback.", ToastKind.DANGER)
            }
        }
    }
}
