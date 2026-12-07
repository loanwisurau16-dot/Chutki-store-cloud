package com.example

import com.example.model.CommissionRules
import com.example.model.OrderItem
import com.example.model.StoreOrder
import com.example.util.EarningsCalculator
import com.example.util.LedgerFilterOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreSettlementRevenueGuardTest {

    private fun deliveredOrder(paymentStatus: String) = StoreOrder(
        orderId = "order-1",
        restaurantId = "store-1",
        status = "DELIVERED",
        paymentMode = "COD",
        paymentStatus = paymentStatus,
        subtotalAmount = 200.0,
        totalAmount = 200.0,
        items = listOf(
            OrderItem(itemId = "item-1", name = "Rice", qty = 2, price = 100.0, purchaseCost = 60.0)
        )
    )

    private val rules = CommissionRules(globalCommissionPercent = 5.0, globalRuleEnabled = true)

    @Test
    fun deliveredCodIsNotRevenueUntilRiderCashIsSettled() {
        val order = deliveredOrder("COD")

        assertFalse(EarningsCalculator.isRevenueEligible(order))
        val ledger = EarningsCalculator.buildOrUpdateOrderLedger(
            order = order,
            productsByIdOrName = emptyMap(),
            rules = rules,
            existingEntry = null
        )

        assertEquals("PENDING_PAYMENT", ledger.ledgerStatus)
        assertFalse(ledger.commissionDeducted)
        assertEquals(0.0, ledger.grossAmount, 0.001)
        assertEquals(0.0, ledger.commissionAmount, 0.001)
        assertEquals(0.0, ledger.storeEarning, 0.001)
        assertEquals(0.0, ledger.estimatedProfit, 0.001)
        assertEquals(200.0, ledger.pendingGrossAmount, 0.001)
        assertEquals(10.0, ledger.pendingCommissionAmount, 0.001)
        assertEquals(190.0, ledger.pendingStoreEarning, 0.001)
        assertEquals("COD_REMITTANCE_PENDING", ledger.pendingPaymentReason)
    }

    @Test
    fun pendingUpiAndLegacyUnknownPaymentStatusesAreNotRevenue() {
        assertFalse(EarningsCalculator.isRevenueEligible(deliveredOrder("PENDING_VERIFICATION")))
        assertFalse(EarningsCalculator.isRevenueEligible(deliveredOrder("PENDING")))
        assertFalse(EarningsCalculator.isRevenueEligible(deliveredOrder("")))
    }

    @Test
    fun paidVerifiedAndCompletedDeliveredOrdersAreRevenueEligible() {
        listOf("PAID", "VERIFIED", "COMPLETED").forEach { status ->
            assertTrue("Expected $status to be settled", EarningsCalculator.isRevenueEligible(deliveredOrder(status)))
        }
    }

    @Test
    fun refundedDeliveredOrderNeverBecomesRevenueEligible() {
        assertFalse(EarningsCalculator.isRevenueEligible(deliveredOrder("REFUNDED")))
    }

    @Test
    fun pendingPaymentLedgerDoesNotInflateStoreDashboardOrReports() {
        val pending = EarningsCalculator.buildOrUpdateOrderLedger(
            order = deliveredOrder("COD"),
            productsByIdOrName = emptyMap(),
            rules = rules,
            existingEntry = null
        )
        val summary = EarningsCalculator.summarizeStoreDashboard(listOf(pending), emptyList())
        val report = EarningsCalculator.buildStoreReports(listOf(pending), emptyMap()).single()

        assertEquals(0, summary.deliveredOrderCount)
        assertEquals(0.0, summary.totalSalesDelivered, 0.001)
        assertEquals(0.0, summary.deliveredStoreIncome, 0.001)
        assertEquals(1, summary.pendingCodOrderCount)
        assertEquals(200.0, summary.pendingCodGrossRevenue, 0.001)
        assertEquals(10.0, summary.pendingCodCommission, 0.001)
        assertEquals(190.0, summary.pendingCodStoreShare, 0.001)
        assertEquals(0.0, summary.withdrawableBalance, 0.001)
        assertEquals(0, report.activeOrders)
        assertEquals(0.0, report.grossSales, 0.001)
        assertTrue(EarningsCalculator.filterLedgerEntries(listOf(pending), LedgerFilterOption.DELIVERED).isNotEmpty())
    }

    @Test
    fun formerlyPendingDeliveredOrderActivatesOnlyAfterPaymentSettles() {
        val pending = EarningsCalculator.buildOrUpdateOrderLedger(
            order = deliveredOrder("COD"),
            productsByIdOrName = emptyMap(),
            rules = rules,
            existingEntry = null
        )
        val settled = EarningsCalculator.buildOrUpdateOrderLedger(
            order = deliveredOrder("PAID"),
            productsByIdOrName = emptyMap(),
            rules = rules,
            existingEntry = pending
        )

        assertEquals("PENDING_PAYMENT", pending.ledgerStatus)
        assertEquals("ACTIVE", settled.ledgerStatus)
        assertTrue(settled.commissionDeducted)
        assertEquals(200.0, settled.grossAmount, 0.001)
        assertTrue(settled.storeEarning > 0.0)
    }
    @Test
    fun withdrawableBalanceReservesPaidPendingApprovedAndProcessingPayouts() {
        val payouts = listOf(
            com.example.model.StorePayout(amount = 20.0, status = "PAID"),
            com.example.model.StorePayout(amount = 30.0, status = "PENDING"),
            com.example.model.StorePayout(amount = 10.0, status = "APPROVED"),
            com.example.model.StorePayout(amount = 5.0, status = "PROCESSING"),
            com.example.model.StorePayout(amount = 50.0, status = "REJECTED")
        )

        assertEquals(
            35.0,
            EarningsCalculator.calculateWithdrawableStoreBalance(100.0, payouts),
            0.001
        )
    }

    @Test
    fun withdrawableBalanceNeverGoesBelowZero() {
        val payouts = listOf(
            com.example.model.StorePayout(amount = 90.0, status = "PAID"),
            com.example.model.StorePayout(amount = 40.0, status = "PENDING")
        )

        assertEquals(
            0.0,
            EarningsCalculator.calculateWithdrawableStoreBalance(100.0, payouts),
            0.001
        )
    }

}
