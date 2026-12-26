package com.example.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.ShoppingBasket
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.example.R
import com.example.model.PartnerTab
import com.example.model.StoreOrder
import com.example.model.StoreProfile
import com.example.model.ToastKind
import com.example.ui.StorePickupCodeNotice
import com.example.ui.StoreUiState
import com.example.ui.StoreViewModel
import com.example.ui.theme.BgDark
import com.example.ui.theme.BgInput
import com.example.ui.theme.BgSurface
import com.example.ui.theme.BorderSlate
import com.example.ui.theme.DangerRed
import com.example.ui.theme.DangerSoft
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.EmeraldSoft
import com.example.ui.theme.FreshGreen
import com.example.ui.theme.InfoSky
import com.example.ui.theme.InfoSoft
import com.example.ui.theme.SunnyAmberInk
import com.example.ui.theme.SunnyYellow
import com.example.ui.theme.TextMain
import com.example.ui.theme.TextMuted
import com.example.ui.theme.WarningSoft
import com.example.util.EarningsCalculator

@Composable
fun PartnerConsoleScaffold(
    state: StoreUiState,
    viewModel: StoreViewModel
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var lastBackPressTime by remember { mutableLongStateOf(0L) }

    BackHandler {
        if (state.selectedTab != PartnerTab.ORDERS) {
            viewModel.selectTab(PartnerTab.ORDERS)
        } else {
            val now = System.currentTimeMillis()
            if (now - lastBackPressTime < 2000L) {
                (context as? Activity)?.finish()
            } else {
                lastBackPressTime = now
                viewModel.showToast("Press BACK again to exit", ToastKind.INFO)
            }
        }
    }

    val pendingInventoryCount = remember(state.products) {
        state.products.count { !it.adminApproved || it.inventoryFlagged }
    }

    val navItems = remember(state.activeOrders.size) {
        listOf(
            Triple(PartnerTab.ORDERS, "Orders", Icons.Default.Inventory2),
            Triple(PartnerTab.MENU, "Products", Icons.Default.ShoppingBasket),
            Triple(PartnerTab.INVENTORY, "Inventory", Icons.AutoMirrored.Filled.FactCheck),
            Triple(PartnerTab.REPORTS, "Wallet", Icons.Default.AccountBalanceWallet),
            Triple(PartnerTab.PROFILE, "Store", Icons.Default.Settings)
        )
    }

    var reportsSubTab by remember { mutableIntStateOf(0) }

    if (state.showEarningsDashboard) {
        EarningsDashboardScreen(
            storeProfile = state.storeProfile,
            adminSettings = state.adminSettings,
            orderLedgerEntries = state.orderLedgerEntries,
            payouts = state.payouts,
            pendingCodOrderCount = state.pendingCodOrderCount,
            pendingCodGrossRevenue = state.pendingCodGrossRevenue,
            pendingCodCommission = state.pendingCodCommission,
            pendingCodStoreShare = state.pendingCodStoreShare,
            onRequestPayout = { viewModel.requestPayout() },
            onOpenWalletPayouts = {
                viewModel.closeEarningsDashboard()
                reportsSubTab = 1
                viewModel.selectTab(PartnerTab.REPORTS)
            },
            onBack = { viewModel.closeEarningsDashboard() }
        )
        return
    }

    if (state.showSecurityShield) {
        SecurityShieldScreen(
            storeProfile = state.storeProfile,
            securityConfig = state.securityConfig,
            securityPosture = state.securityPosture,
            orders = state.allOrders,
            riskAssessments = state.orderRiskAssessments,
            onBack = { viewModel.closeSecurityShield() },
            onUpdateConfig = { transform -> viewModel.updateSecurityConfig(transform) },
            onTogglePanicSafeMode = { viewModel.togglePanicSafeMode() },
            onMarkOrderSafe = { orderId -> viewModel.markOrderVerifiedSafe(orderId) },
            onReportSpamOrder = { order, assessment -> viewModel.reportAndRejectSpamOrder(order, assessment) }
        )
        return
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = BgDark,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                PartnerTopBarAndAlerts(
                    state = state,
                    onRingingClick = { viewModel.selectTab(PartnerTab.ORDERS) },
                    onToggleDuty = { viewModel.toggleStoreDuty() },
                    onToggleSound = { viewModel.toggleSound() },
                    onOpenEarningsDashboard = { viewModel.openEarningsDashboard() },
                    onOpenSecurityShield = { viewModel.openSecurityShield() },
                    onLogout = {
                        scope.launch { viewModel.logout() }
                    }
                )
            },
            bottomBar = {
                if (!useRail) {
                    Column {
                        HorizontalDivider(color = BorderSlate)
                        NavigationBar(
                            containerColor = BgSurface,
                            tonalElevation = 0.dp
                        ) {
                            navItems.forEach { (tab, label, icon) ->
                                val selected = state.selectedTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(tab) },
                                    icon = {
                                        if (tab == PartnerTab.ORDERS && state.activeOrders.isNotEmpty()) {
                                            BadgedBox(
                                                badge = {
                                                    Badge(containerColor = EmeraldPrimary, contentColor = Color.White) {
                                                        Text(state.activeOrders.size.toString())
                                                    }
                                                }
                                            ) {
                                                Icon(icon, contentDescription = label)
                                            }
                                        } else if (tab == PartnerTab.INVENTORY && pendingInventoryCount > 0) {
                                            BadgedBox(
                                                badge = {
                                                    Badge(containerColor = SunnyYellow, contentColor = TextMain) {
                                                        Text(pendingInventoryCount.toString())
                                                    }
                                                }
                                            ) {
                                                Icon(icon, contentDescription = label)
                                            }
                                        } else {
                                            Icon(icon, contentDescription = label)
                                        }
                                    },
                                    label = {
                                        Text(
                                            text = label,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = EmeraldPrimary,
                                        selectedTextColor = EmeraldPrimary,
                                        indicatorColor = EmeraldSoft,
                                        unselectedIconColor = TextMuted,
                                        unselectedTextColor = TextMuted
                                    ),
                                    modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = BgSurface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        navItems.forEach { (tab, label, icon) ->
                            val selected = state.selectedTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(tab) },
                                icon = {
                                    if (tab == PartnerTab.ORDERS && state.activeOrders.isNotEmpty()) {
                                        BadgedBox(
                                            badge = {
                                                Badge(containerColor = EmeraldPrimary, contentColor = Color.White) {
                                                    Text(state.activeOrders.size.toString())
                                                }
                                            }
                                        ) {
                                            Icon(icon, contentDescription = label)
                                        }
                                    } else if (tab == PartnerTab.INVENTORY && pendingInventoryCount > 0) {
                                        BadgedBox(
                                            badge = {
                                                Badge(containerColor = SunnyYellow, contentColor = TextMain) {
                                                    Text(pendingInventoryCount.toString())
                                                }
                                            }
                                        ) {
                                            Icon(icon, contentDescription = label)
                                        }
                                    } else {
                                        Icon(icon, contentDescription = label)
                                    }
                                },
                                label = {
                                    Text(label, fontWeight = FontWeight.Bold)
                                },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = EmeraldPrimary,
                                    selectedTextColor = EmeraldPrimary,
                                    indicatorColor = EmeraldSoft,
                                    unselectedIconColor = TextMuted,
                                    unselectedTextColor = TextMuted
                                ),
                                modifier = Modifier.testTag("nav_rail_${tab.name.lowercase()}")
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (state.selectedTab) {
                        PartnerTab.ORDERS -> OrdersTabScreen(
                            activeOrders = state.activeOrders,
                            storeProfile = state.storeProfile,
                            deliveryRiders = state.deliveryRiders,
                            customers = state.customers,
                            orderRiskAssessments = state.orderRiskAssessments,
                            pickupCodesByOrder = state.pickupCodeNotices.associate { it.orderId to it.code },
                            onUpdateStatus = { order: StoreOrder, status: String ->
                                viewModel.setOrderStatus(order, status)
                            },
                            onRejectOrder = { orderId, reason ->
                                viewModel.rejectOrder(orderId, reason)
                            },
                            onReportSpam = { order, assessment ->
                                viewModel.reportAndRejectSpamOrder(order, assessment)
                            },
                            onMarkOrderSafe = { orderId ->
                                viewModel.markOrderVerifiedSafe(orderId)
                            },
                            onToast = { msg, kind -> viewModel.showToast(msg, kind) }
                        )

                        PartnerTab.MENU -> ProductsTabScreen(
                            storeId = state.uid,
                            products = state.products,
                            searchQuery = state.productSearchQuery,
                            adminSettings = state.adminSettings,
                            commissionRules = state.commissionRules,
                            salesStats = state.productSalesStats,
                            isSavingProduct = state.productSaveInProgress,
                            onSearchChange = { viewModel.updateProductSearch(it) },
                            onToggleStock = { viewModel.toggleProductStock(it) },
                            onSaveProduct = { id, name, cost, sell, commPct, ruleSource, mrp, cat, onSale, saleTag, kw, desc, img, stockQty, avail, onDone ->
                                viewModel.saveProduct(
                                    id, name, cost, sell, commPct, ruleSource, mrp, cat,
                                    onSale, saleTag, kw, desc, img, stockQty, avail, onDone
                                )
                            },
                            onDeleteProduct = { viewModel.deleteProduct(it) },                            onToast = { msg, kind -> viewModel.showToast(msg, kind) }
                        )

                        PartnerTab.INVENTORY -> InventoryScreen(
                            products = state.products,
                            onUpdateStockQty = { item, newQty -> viewModel.updateStockQty(item, newQty) },
                            onToggleStock = { viewModel.toggleProductStock(it) }
                        )

                        PartnerTab.REPORTS -> Column(modifier = Modifier.fillMaxSize()) {
                            Surface(
                                color = BgSurface,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    listOf(
                                        0 to "Earnings Dashboard",
                                        1 to "Payouts & CSV"
                                    ).forEach { (idx, title) ->
                                        val selected = reportsSubTab == idx
                                        Surface(
                                            color = if (selected) FreshGreen else BgInput,
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(
                                                1.dp,
                                                if (selected) FreshGreen else BorderSlate
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { reportsSubTab = idx }
                                                .testTag("reports_subtab_$idx")
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier.padding(vertical = 15.dp)
                                            ) {
                                                Text(
                                                    text = title,
                                                    color = if (selected) Color.White else TextMain,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.ExtraBold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(color = BorderSlate)

                            Box(modifier = Modifier.weight(1f)) {
                                if (reportsSubTab == 0) {
                                    EarningsDashboardScreen(
                                        storeProfile = state.storeProfile,
                                        adminSettings = state.adminSettings,
                                        orderLedgerEntries = state.orderLedgerEntries,
                                        payouts = state.payouts,
                                        pendingCodOrderCount = state.pendingCodOrderCount,
                                        pendingCodGrossRevenue = state.pendingCodGrossRevenue,
                                        pendingCodCommission = state.pendingCodCommission,
                                        pendingCodStoreShare = state.pendingCodStoreShare,
                                        onRequestPayout = { viewModel.requestPayout() },
                                        onOpenWalletPayouts = { reportsSubTab = 1 },
                                        onBack = null
                                    )
                                } else {
                                    WalletTabScreen(
                                        storeProfile = state.storeProfile,
                                        adminSettings = state.adminSettings,
                                        deliveredCount = state.deliveredCount,
                                        grossRevenue = state.grossRevenue,
                                        totalChutkiCommission = state.totalChutkiCommission,
                                        netStoreShare = state.netStoreShare,
                                        totalEstimatedProfit = state.totalEstimatedProfit,
                                        totalSettled = state.totalSettled,
                                        pendingPayoutBalance = state.pendingPayoutBalance,
                                        payouts = state.payouts,
                                        allOrders = state.allOrders,
                                        orderLedgerEntries = state.orderLedgerEntries,
                                        pendingCodOrderCount = state.pendingCodOrderCount,
                                        pendingCodGrossRevenue = state.pendingCodGrossRevenue,
                                        pendingCodCommission = state.pendingCodCommission,
                                        pendingCodStoreShare = state.pendingCodStoreShare,
                                        onRequestPayout = { viewModel.requestPayout() },
                                        onToast = { msg, kind -> viewModel.showToast(msg, kind) }
                                    )
                                }
                            }
                        }

                        PartnerTab.PROFILE -> ProfileTabScreen(
                            storeProfile = state.storeProfile,
                            adminSettings = state.adminSettings,
                            commissionRules = state.commissionRules,
                            feedbacks = state.feedbacks,
                            securityPosture = state.securityPosture,
                            securityConfig = state.securityConfig,
                            onOpenSecurityShield = { viewModel.openSecurityShield() },
                                    onSaveProfile = { name, upi, cuisine, phone, discPct, discMin, addr, hrs, img, lat, lng ->
                                viewModel.saveStoreProfile(
                                    name, upi, cuisine, phone, discPct, discMin, addr, hrs, img, lat, lng
                                )
                            },
                            onSubmitFeedback = { subj, msg, onDone ->
                                viewModel.submitFeedback(subj, msg, onDone)
                            },
                            onToast = { msg, kind -> viewModel.showToast(msg, kind) }
                        )
                    }
                }
            }
        }
        state.pickupCodeNotices.firstOrNull { !it.dialogDismissed }?.let { notice ->
            StorePickupCodeDialog(
                notice = notice,
                onDismiss = { viewModel.dismissPickupCodeNotice(notice.orderId) }
            )
        }
    }
}

@Composable
private fun StorePickupCodeDialog(
    notice: StorePickupCodeNotice,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = { },
        title = {
            Text(
                text = "Store pickup confirmation",
                fontWeight = FontWeight.ExtraBold,
                color = TextMain
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Order #${notice.orderId.takeLast(6)} was accepted by your Store. Share this code only with the Rider assigned to this order when they arrive at your Store.",
                    color = TextMuted,
                    style = MaterialTheme.typography.bodyMedium
                )
                Surface(
                    color = EmeraldSoft,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, EmeraldPrimary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("store_pickup_code_dialog")
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp)
                    ) {
                        Text(
                            text = notice.code,
                            color = EmeraldPrimary,
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 8.sp,
                            modifier = Modifier.testTag("store_pickup_code_value")
                        )
                    }
                }
                Text(
                    text = "Copy the code before closing. It is shown once and is not stored in the database.",
                    color = TextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("Store pickup code", notice.code))
                        Toast.makeText(context, "Pickup code copied", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.testTag("copy_store_pickup_code_button")
                ) {
                    Text("Copy code", fontWeight = FontWeight.Bold)
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("dismiss_store_pickup_code_button")
                ) {
                    Text("Done", fontWeight = FontWeight.Bold)
                }
            }
        }
    )
}

@Composable
private fun PartnerTopBarAndAlerts(
    state: StoreUiState,
    onRingingClick: () -> Unit,
    onToggleDuty: () -> Unit,
    onToggleSound: () -> Unit,
    onOpenEarningsDashboard: () -> Unit,
    onOpenSecurityShield: () -> Unit,
    onLogout: () -> Unit
) {
    Surface(
        color = BgSurface,
        shadowElevation = 2.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
        ) {
            // Suspended Banner
            if (state.storeProfile.suspended) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DangerRed.copy(alpha = 0.14f))
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Store suspended by Admin — order processing locked.",
                        color = DangerSoft,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Store-Specific Admin Note
            if (state.storeProfile.adminNote.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SunnyYellow.copy(alpha = 0.24f))
                        .padding(horizontal = 16.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = "Admin Note: ${state.storeProfile.adminNote}",
                        color = WarningSoft,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Global Broadcast Banner
            if (state.adminSettings.storeAnnouncement.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(InfoSky.copy(alpha = 0.10f))
                        .padding(horizontal = 16.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        Icons.Default.Campaign,
                        contentDescription = null,
                        tint = InfoSoft,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = state.adminSettings.storeAnnouncement,
                        color = InfoSoft,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Main Header Row
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Surface(
                            modifier = Modifier.size(width = 78.dp, height = 40.dp),
                            color = Color.White,
                            shape = RoundedCornerShape(9.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.chutki_store_wordmark),
                                contentDescription = "Chutki Store",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize().padding(4.dp)
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = state.storeProfile.name.ifBlank { "Chutki Store" },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = TextMain,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when {
                                    state.storeProfile.suspended -> "Account Suspended"
                                    state.storeProfile.approved -> "Verified Store Partner"
                                    else -> "Pending Admin Verification"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    state.storeProfile.suspended -> DangerSoft
                                    state.storeProfile.approved -> FreshGreen
                                    else -> WarningSoft
                                }
                            )
                        }
                    }

                    IconButton(
                        onClick = onLogout,
                        modifier = Modifier.testTag("logout_button")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Logout,
                            contentDescription = "Log Out",
                            tint = TextMuted
                        )
                    }
                }

                // Compact horizontal action strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (state.ringingOrderCount > 0) {
                        val pulse = rememberInfiniteTransition(label = "ring_pulse")
                        val scale by pulse.animateFloat(
                            initialValue = 0.96f,
                            targetValue = 1.04f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(550),
                                repeatMode = RepeatMode.Reverse
                            ),
                            label = "ring_scale"
                        )
                        Surface(
                            color = DangerRed,
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier
                                .scale(scale)
                                .clip(RoundedCornerShape(20.dp))
                                .clickable { onRingingClick() }
                                .testTag("ringing_alert_pill")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    Icons.Default.NotificationsActive,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "${state.ringingOrderCount} NEW ORDER${if (state.ringingOrderCount > 1) "S" else ""}",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }

                    // Duty Pill
                    Surface(
                        color = if (state.storeProfile.isOpen) EmeraldSoft else BgInput,
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(
                            1.dp,
                            if (state.storeProfile.isOpen) EmeraldPrimary.copy(alpha = 0.45f) else BorderSlate
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(enabled = !state.isStoreDutyUpdating && !state.storeProfile.suspended) { onToggleDuty() }
                            .testTag("duty_toggle_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (state.storeProfile.isOpen) EmeraldPrimary else DangerRed)
                            )
                            Text(
                                text = when {
                                    state.isStoreDutyUpdating && state.storeProfile.isOpen -> "Opening…"
                                    state.isStoreDutyUpdating -> "Closing…"
                                    state.storeProfile.isOpen -> "Store Open"
                                    else -> "Store Closed"
                                },
                                color = if (state.storeProfile.isOpen) Color(0xFF14532D) else TextMain,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    // Sound Toggle Pill
                    Surface(
                        color = BgInput,
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, BorderSlate),
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { onToggleSound() }
                            .testTag("sound_toggle_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = if (state.soundEnabled) {
                                    Icons.AutoMirrored.Filled.VolumeUp
                                } else {
                                    Icons.AutoMirrored.Filled.VolumeOff
                                },
                                contentDescription = "Toggle order sound",
                                tint = if (state.soundEnabled) EmeraldPrimary else TextMuted,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (state.soundEnabled) "Sound On" else "Muted",
                                color = TextMain,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }

                    // Security Shield Quick Pill
                    val hasRiskAlerts = state.securityPosture.flaggedOrderCount > 0 || state.securityConfig.panicSafeModeActive
                    Surface(
                        color = if (hasRiskAlerts) DangerRed.copy(alpha = 0.14f) else EmeraldSoft,
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(
                            1.dp,
                            if (hasRiskAlerts) DangerRed.copy(alpha = 0.55f) else EmeraldPrimary.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { onOpenSecurityShield() }
                            .testTag("open_security_shield_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = "Open Security Shield",
                                tint = if (hasRiskAlerts) DangerSoft else EmeraldPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = when {
                                    state.securityConfig.panicSafeModeActive -> "Panic Lock"
                                    state.securityPosture.flaggedOrderCount > 0 -> "${state.securityPosture.flaggedOrderCount} Risk Alert"
                                    else -> "Shield ${state.securityPosture.overallScore}%"
                                },
                                color = if (hasRiskAlerts) DangerSoft else Color(0xFF14532D),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }

                    // Earnings Dashboard Quick Pill
                    Surface(
                        color = EmeraldSoft,
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { onOpenEarningsDashboard() }
                            .testTag("open_earnings_dashboard_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Analytics,
                                contentDescription = "Open Earnings Dashboard",
                                tint = EmeraldPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Earnings ${EarningsCalculator.formatRupees(state.netStoreShare)}",
                                color = Color(0xFF14532D),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }

                    // Store role sees the applied platform rate as read-only information.
                    Surface(
                        color = SunnyYellow.copy(alpha = 0.24f),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, SunnyYellow),
                        modifier = Modifier.testTag("store_platform_commission_rate")
                    ) {
                        Text(
                            text = "Platform ${EarningsCalculator.formatPercent(state.commissionRules.globalCommissionPercent)}",
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            color = SunnyAmberInk,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }

            HorizontalDivider(color = BorderSlate)
        }
    }
}


@Composable
fun StoreApprovalPendingScreen(
    profile: StoreProfile,
    onLogout: () -> Unit
) {
    val suspended = profile.suspended
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = BgDark
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                color = if (suspended) DangerSoft else WarningSoft,
                shape = CircleShape,
                modifier = Modifier.size(76.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (suspended) Icons.Default.Shield else Icons.Default.Storefront,
                        contentDescription = null,
                        tint = if (suspended) DangerRed else SunnyAmberInk,
                        modifier = Modifier.size(36.dp)
                    )
                }
            }
            Text(
                text = if (suspended) "Store Account Suspended" else "Store Approval Pending",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                color = TextMain
            )
            Text(
                text = profile.name.ifBlank { "Your Store" },
                style = MaterialTheme.typography.titleMedium,
                color = TextMuted,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = if (suspended)
                    "Admin ne is Store ko temporarily suspend kiya hai. Orders, products aur payouts access nahi honge. Admin se contact karein."
                else
                    "Email verification complete hai, lekin Store profile ko Admin approval abhi nahi mila. Approval milne tak Orders, Products aur Store operations locked rahenge.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextMuted
            )
            if (profile.adminNote.isNotBlank()) {
                Surface(
                    color = BgSurface,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("Admin note", color = TextMain, fontWeight = FontWeight.Bold)
                        Text(profile.adminNote, color = TextMuted)
                    }
                }
            }
            TextButton(onClick = onLogout, modifier = Modifier.testTag("pending_store_logout")) {
                Text("Log Out", color = EmeraldPrimary, fontWeight = FontWeight.Bold)
            }
        }
    }
}
