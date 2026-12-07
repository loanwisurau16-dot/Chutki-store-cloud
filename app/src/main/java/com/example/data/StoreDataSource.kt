package com.example.data

import com.example.model.AdminSettings
import com.example.model.AuthSession
import com.example.model.CommissionRuleEntry
import com.example.model.CommissionRuleSource
import com.example.model.CommissionRules
import com.example.model.CustomCategory
import com.example.model.CustomerRecord
import com.example.model.DeliveryRider
import com.example.model.OrderEarningsLedgerEntry
import com.example.model.OrderItem
import com.example.model.ProductItem
import com.example.model.StoreFeedback
import com.example.model.StoreEarningsSummary
import com.example.model.StoreOrder
import com.example.model.StorePayout
import com.example.model.StoreProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOf

interface StoreDataSource {
    val authUidFlow: Flow<String?>
    val authSessionFlow: Flow<AuthSession>
        get() = authUidFlow.map { uid ->
            AuthSession(uid = uid, isEmailVerified = !uid.isNullOrBlank())
        }
    suspend fun signIn(email: String, password: String): Result<String>
    suspend fun signInWithGoogleIdToken(idToken: String): Result<AuthSession> =
        Result.failure(UnsupportedOperationException("Google Sign-In is unavailable"))
    suspend fun sendEmailVerification(): Result<Unit> = Result.success(Unit)
    suspend fun resendStoreVerification(email: String): Result<Boolean> =
        Result.failure(UnsupportedOperationException("Store verification resend is unavailable"))
    suspend fun verifyStoreEmail(email: String, code: String): Result<AuthSession> =
        Result.failure(UnsupportedOperationException("Store email verification is unavailable"))
    suspend fun reloadEmailVerification(): Result<AuthSession> =
        Result.failure(UnsupportedOperationException("Email verification refresh is unavailable"))
    suspend fun sendPasswordResetEmail(email: String): Result<Unit> = Result.success(Unit)
    suspend fun registerStore(
        name: String,
        email: String,
        cuisine: String,
        address: String,
        phone: String,
        upiId: String,
        password: String,
        lat: Double,
        lng: Double
    ): Result<String>
    fun signOut()
    fun observeStoreProfile(uid: String): Flow<StoreProfile>
    fun observeAllStores(): Flow<Map<String, StoreProfile>>
    fun observeStoreOrders(uid: String): Flow<List<StoreOrder>>
    fun observeIncomingKotOrders(uid: String): Flow<StoreOrder>
    fun observeAllOrders(): Flow<List<StoreOrder>>
    fun observeStoreProducts(uid: String): Flow<List<ProductItem>>
    fun observeDeliveryRiders(): Flow<Map<String, DeliveryRider>>
    fun observeCustomers(): Flow<Map<String, CustomerRecord>>
    fun observeAdminSettings(): Flow<AdminSettings>
    fun observeCommissionRules(): Flow<CommissionRules>
    fun observeStoreEarningsLedger(uid: String): Flow<Map<String, OrderEarningsLedgerEntry>>
    fun observeStoreEarningsSummary(uid: String): Flow<StoreEarningsSummary?> = flowOf(null)
    fun observeAllEarningsLedger(): Flow<Map<String, OrderEarningsLedgerEntry>>
    fun observeStorePayouts(uid: String): Flow<List<StorePayout>>
    fun observeStoreFeedbacks(uid: String): Flow<List<StoreFeedback>>
    suspend fun toggleStoreOpen(uid: String, isOpen: Boolean): Result<Unit>
    suspend fun updateStoreProfile(uid: String, updates: Map<String, Any>): Result<Unit>
    suspend fun updateOrderStatus(orderId: String, newStatus: String, pickupOtpIfNeeded: String? = null): Result<String?>
    suspend fun rejectOrder(orderId: String, reason: String): Result<Unit>
    suspend fun reportOrderSpam(
        orderId: String,
        storeId: String,
        customerUid: String,
        phone: String,
        reason: String,
        riskScore: Int
    ): Result<Unit>
    suspend fun clearOrderSpamFlag(orderId: String): Result<Unit>
    suspend fun syncOrderEarningsLedger(entry: OrderEarningsLedgerEntry): Result<Unit>
    suspend fun saveGlobalCommissionSettings(
        globalPercent: Double,
        globalRuleEnabled: Boolean,
        allowLossMakingProducts: Boolean
    ): Result<Unit>
    suspend fun saveStoreCommissionRule(storeId: String, storeName: String, percent: Double, enabled: Boolean): Result<Unit>
    suspend fun deleteStoreCommissionRule(storeId: String): Result<Unit>
    suspend fun saveCategoryCommissionRule(categoryId: String, categoryName: String, percent: Double, enabled: Boolean): Result<Unit>
    suspend fun deleteCategoryCommissionRule(categoryId: String): Result<Unit>
    suspend fun saveProductCommissionRule(
        productId: String,
        storeId: String,
        productName: String,
        percent: Double,
        enabled: Boolean
    ): Result<Unit>
    suspend fun deleteProductCommissionRule(productId: String): Result<Unit>
    suspend fun uploadProductImage(dataUrl: String): Result<String>
    suspend fun saveProduct(uid: String, itemId: String?, itemData: Map<String, Any>): Result<Unit>
    suspend fun toggleProductStock(uid: String, itemId: String, available: Boolean): Result<Unit>
    suspend fun deleteProduct(uid: String, itemId: String): Result<Unit>
    suspend fun setInventoryApproval(uid: String, itemId: String, approved: Boolean): Result<Unit>
    suspend fun setInventoryFlag(uid: String, itemId: String, flagged: Boolean, reason: String): Result<Unit>
    suspend fun updateProductStockQty(uid: String, itemId: String, stockQty: Int): Result<Unit>
    suspend fun quickSeedProducts(uid: String, rules: CommissionRules): Result<Unit>
    suspend fun requestPayout(payout: Map<String, Any>): Result<Unit>
    suspend fun submitFeedback(feedback: Map<String, Any>): Result<Unit>
}
