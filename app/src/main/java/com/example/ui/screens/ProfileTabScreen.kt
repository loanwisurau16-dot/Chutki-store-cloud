package com.example.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.location.Geocoder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Feedback
import androidx.compose.material.icons.filled.HeadsetMic
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.model.AdminSettings
import com.example.model.CommissionRules
import com.example.model.SecurityPosture
import com.example.model.SecurityShieldConfig
import com.example.model.StoreFeedback
import com.example.model.StoreProfile
import com.example.model.ToastKind
import com.example.ui.components.StoreFeedbackDialog
import com.example.ui.components.partnerFieldColors
import com.example.ui.theme.BgCard
import com.example.ui.theme.BgInput
import com.example.ui.theme.BgSurface
import com.example.ui.theme.BorderSlate
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.FreshGreen
import com.example.ui.theme.InfoSky
import com.example.ui.theme.SuccessTeal
import com.example.ui.theme.SunnyAmberInk
import com.example.ui.theme.SunnyYellow
import com.example.ui.theme.TextMain
import com.example.ui.theme.TextMuted
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarningSoft
import com.example.util.EarningsCalculator
import com.example.util.StoreUtils
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileTabScreen(
    storeProfile: StoreProfile,
    adminSettings: AdminSettings,
    commissionRules: CommissionRules,
    feedbacks: List<StoreFeedback>,
    securityPosture: SecurityPosture = SecurityPosture(),
    securityConfig: SecurityShieldConfig = SecurityShieldConfig(),
    onOpenSecurityShield: () -> Unit = {},
    onSaveProfile: (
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
    ) -> Unit,
    onSubmitFeedback: (subject: String, message: String, onDone: () -> Unit) -> Unit,
    onToast: (String, ToastKind) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var name by remember(storeProfile.name) { mutableStateOf(storeProfile.name) }
    var upiId by remember(storeProfile.upiId) { mutableStateOf(storeProfile.upiId) }
    var cuisine by remember(storeProfile.cuisine) { mutableStateOf(storeProfile.cuisine) }
    var phone by remember(storeProfile.phone) { mutableStateOf(storeProfile.phone) }
    var discountPct by remember(storeProfile.storeDiscountPercent) {
        mutableStateOf(storeProfile.storeDiscountPercent.toString())
    }
    var discountMin by remember(storeProfile.storeDiscountMinOrder) {
        mutableStateOf(storeProfile.storeDiscountMinOrder.toInt().toString())
    }
    var address by remember(storeProfile.address) { mutableStateOf(storeProfile.address) }
    val initialStoreTimes = remember(storeProfile.hours) { parseStoreHoursForPicker(storeProfile.hours) }
    var openTime by remember(storeProfile.hours) { mutableStateOf(initialStoreTimes.first) }
    var closeTime by remember(storeProfile.hours) { mutableStateOf(initialStoreTimes.second) }
    var selectedStoreIcon by remember(storeProfile.imageUrl) {
        mutableStateOf(storeProfile.imageUrl.takeIf { key -> STORE_ICON_OPTIONS.any { it.key == key } } ?: "preset:grocery")
    }
    var latText by remember(storeProfile.lat) { mutableStateOf(storeProfile.lat.takeIf { it.isFinite() }?.toString().orEmpty()) }
    var lngText by remember(storeProfile.lng) { mutableStateOf(storeProfile.lng.takeIf { it.isFinite() }?.toString().orEmpty()) }
    var gpsStatus by remember { mutableStateOf("") }
    var showFeedbackDialog by remember { mutableStateOf(false) }

    @SuppressLint("MissingPermission")
    fun detectStoreGps() {
        gpsStatus = "Locating..."
        val client = LocationServices.getFusedLocationProviderClient(context)
        client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
            .addOnSuccessListener { loc ->
                if (loc != null) {
                    latText = String.format(Locale.US, "%.6f", loc.latitude)
                    lngText = String.format(Locale.US, "%.6f", loc.longitude)
                    gpsStatus = "GPS Pinned"
                    scope.launch {
                        val resolved = withContext(Dispatchers.IO) {
                            runCatching {
                                @Suppress("DEPRECATION")
                                Geocoder(context, Locale.getDefault())
                                    .getFromLocation(loc.latitude, loc.longitude, 1)
                                    ?.firstOrNull()?.getAddressLine(0)
                            }.getOrNull()
                        }
                        if (!resolved.isNullOrBlank()) {
                            address = "${resolved.split(",").take(3).joinToString(", ")}, Gossaigaon"
                        }
                        onToast("Store GPS Fixed! Tap Save.", ToastKind.SUCCESS)
                    }
                } else {
                    gpsStatus = "Retry GPS"
                    onToast("Could not get GPS fix.", ToastKind.WARNING)
                }
            }
            .addOnFailureListener {
                gpsStatus = "Retry GPS"
                onToast("GPS Error: ${it.localizedMessage}", ToastKind.DANGER)
            }
    }

    val gpsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val granted = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) detectStoreGps()
        else onToast("Location permission denied.", ToastKind.WARNING)
    }

    if (showFeedbackDialog) {
        StoreFeedbackDialog(
            onDismiss = { showFeedbackDialog = false },
            onSubmit = { subject, msg ->
                onSubmitFeedback(subject, msg) {
                    showFeedbackDialog = false
                }
            }
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // Security, Anti-Scam & Hacker Shield Card
        item {
            Surface(
                color = BgSurface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, FreshGreen.copy(alpha = 0.65f)),
                shadowElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Shield, contentDescription = null, tint = FreshGreen)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Hacker, Spam & Scam Shield",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = FreshGreen
                            )
                            Text(
                                text = "Score ${securityPosture.overallScore}/100 • ${securityPosture.flaggedOrderCount} flagged order(s) • UPI Lock ${if (securityConfig.upiChangeLockEnabled) "ON" else "OFF"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted
                            )
                        }
                    }
                    Button(
                        onClick = onOpenSecurityShield,
                        colors = ButtonDefaults.buttonColors(containerColor = FreshGreen),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("profile_open_security_shield_button")
                    ) {
                        Icon(Icons.Default.Shield, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Open Security & Anti-Scam Center", fontWeight = FontWeight.ExtraBold)
                    }
                }
            }
        }

        // Store accounts can view the applied platform rate, but only Admin can change it.
        item {
            Surface(
                color = BgSurface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, SunnyYellow.copy(alpha = 0.75f)),
                shadowElevation = 1.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Platform commission",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextMain
                    )
                    Text(
                        text = EarningsCalculator.formatPercent(commissionRules.globalCommissionPercent),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = FreshGreen
                    )
                    Text(
                        text = "This rate is applied to eligible settled orders. Commission settings are managed by Admin.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted
                    )
                }
            }
        }

        // Helpline & Feedback Card
        item {
            Surface(
                color = BgSurface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, InfoSky.copy(alpha = 0.55f)),
                shadowElevation = 1.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.HeadsetMic, contentDescription = null, tint = InfoSky)
                        Column {
                            Text(
                                text = "Gossaigaon Bazar Helpline & Feedback",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = InfoSky
                            )
                            Text(
                                text = if (adminSettings.supportHours.isNotBlank()) {
                                    "Helpline Hours: ${adminSettings.supportHours}"
                                } else {
                                    "Need hub help or want to suggest an improvement?"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (adminSettings.supportPhone.isNotBlank()) {
                            OutlinedButton(
                                onClick = { StoreUtils.openDialer(context, adminSettings.supportPhone) },
                                border = BorderStroke(1.dp, BorderSlate),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.height(44.dp)
                            ) {
                                Icon(Icons.Default.Call, contentDescription = null, tint = TextMain, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Call Admin", color = TextMain)
                            }
                        }
                        val waTarget = adminSettings.supportWhatsapp.ifBlank { adminSettings.supportPhone }
                        if (waTarget.isNotBlank()) {
                            Button(
                                onClick = { StoreUtils.openWhatsApp(context, waTarget) },
                                colors = ButtonDefaults.buttonColors(containerColor = SuccessTeal),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.height(44.dp)
                            ) {
                                Icon(Icons.Default.SupportAgent, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("WhatsApp", fontWeight = FontWeight.Bold)
                            }
                        }
                        Button(
                            onClick = { showFeedbackDialog = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = InfoSky,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .height(44.dp)
                                .testTag("open_feedback_button")
                        ) {
                            Icon(Icons.Default.Feedback, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Send Feedback", fontWeight = FontWeight.ExtraBold)
                        }
                    }

                    feedbacks.take(3).forEach { fb ->
                        Surface(
                            color = BgInput,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, BorderSlate)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = fb.subject,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = TextMain
                                    )
                                    Text(
                                        text = fb.status,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (fb.status == "RESOLVED") SuccessTeal else WarningSoft
                                    )
                                }
                                if (fb.adminReply.isNotBlank()) {
                                    Text(
                                        text = "Admin: ${fb.adminReply}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = InfoSky
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Store Profile, Store-Wide Discount & GPS Location Card
        item {
            Surface(
                color = BgSurface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, BorderSlate),
                shadowElevation = 1.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Store Profile, Offers & GPS",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = TextMain,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                val fine = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.ACCESS_FINE_LOCATION
                                ) == PackageManager.PERMISSION_GRANTED
                                val coarse = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                ) == PackageManager.PERMISSION_GRANTED
                                if (fine || coarse) detectStoreGps()
                                else gpsPermissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                        Manifest.permission.ACCESS_FINE_LOCATION
                                    )
                                )
                            },
                            border = BorderStroke(1.dp, EmeraldPrimary),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("detect_store_gps_button")
                        ) {
                            Icon(Icons.Default.MyLocation, contentDescription = null, tint = EmeraldPrimary, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = gpsStatus.ifBlank { "Auto-Detect GPS" },
                                color = EmeraldPrimary,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }

                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Store Name") },
                        colors = partnerFieldColors(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_store_name_input")
                    )
                    OutlinedTextField(
                        value = upiId,
                        onValueChange = { upiId = it },
                        label = {
                            Text(
                                if (securityConfig.upiChangeLockEnabled) {
                                    "Store Payout UPI ID (Locked by Shield)"
                                } else {
                                    "Store Payout UPI ID"
                                }
                            )
                        },
                        enabled = !securityConfig.upiChangeLockEnabled || storeProfile.upiId.isBlank(),
                        leadingIcon = if (securityConfig.upiChangeLockEnabled) {
                            { Icon(Icons.Default.Lock, contentDescription = "UPI Locked", tint = SunnyAmberInk) }
                        } else null,
                        colors = partnerFieldColors(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_upi_input")
                    )
                    OutlinedTextField(
                        value = cuisine,
                        onValueChange = { cuisine = it },
                        label = { Text("Categories") },
                        colors = partnerFieldColors(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = phone,
                        onValueChange = { if (it.length <= 10) phone = it.filter(Char::isDigit) },
                        label = { Text("Contact Phone") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        colors = partnerFieldColors(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Store-Wide Customer Discount Offer
                    Surface(
                        color = WarningAmber.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.7f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.LocalOffer, contentDescription = null, tint = WarningAmber, modifier = Modifier.size(16.dp))
                                Text(
                                    text = "Store-Wide Customer Discount Offer",
                                    color = WarningAmber,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = discountPct,
                                    onValueChange = { discountPct = it.filter(Char::isDigit) },
                                    label = { Text("Discount (% OFF)") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    colors = partnerFieldColors(),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = discountMin,
                                    onValueChange = { discountMin = it.filter(Char::isDigit) },
                                    label = { Text("Min Order (₹)") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    colors = partnerFieldColors(),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Text(
                                text = "Set 0% to disable store-wide discount. Automatically applies in Customer checkout!",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted
                            )
                        }
                    }

                    OutlinedTextField(
                        value = address,
                        onValueChange = { address = it },
                        label = { Text("Store Physical Address") },
                        colors = partnerFieldColors(),
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // GPS Pinpoint Box
                    Surface(
                        color = EmeraldPrimary.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.7f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Store GPS Pinpoint (Rider Navigation)",
                                color = EmeraldPrimary,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = latText,
                                    onValueChange = { latText = it },
                                    label = { Text("Latitude") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    colors = partnerFieldColors(),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = lngText,
                                    onValueChange = { lngText = it },
                                    label = { Text("Longitude") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    colors = partnerFieldColors(),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    // Store operating schedule: the Worker enforces these times in IST.
                    Surface(
                        color = EmeraldPrimary.copy(alpha = 0.06f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.55f))
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Store Operating Hours (IST)",
                                color = EmeraldPrimary,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { showStoreTimePicker(context, openTime) { openTime = it } },
                                    border = BorderStroke(1.dp, EmeraldPrimary),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    modifier = Modifier.weight(1f).height(62.dp).testTag("store_open_time_picker")
                                ) {
                                    Column(horizontalAlignment = Alignment.Start) {
                                        Text("OPEN AT", color = TextMuted, style = MaterialTheme.typography.labelSmall)
                                        Text(displayStoreTime(openTime), color = TextMain, fontWeight = FontWeight.ExtraBold)
                                    }
                                }
                                OutlinedButton(
                                    onClick = { showStoreTimePicker(context, closeTime) { closeTime = it } },
                                    border = BorderStroke(1.dp, EmeraldPrimary),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    modifier = Modifier.weight(1f).height(62.dp).testTag("store_close_time_picker")
                                ) {
                                    Column(horizontalAlignment = Alignment.Start) {
                                        Text("CLOSE AT", color = TextMuted, style = MaterialTheme.typography.labelSmall)
                                        Text(displayStoreTime(closeTime), color = TextMain, fontWeight = FontWeight.ExtraBold)
                                    }
                                }
                            }
                            Text(
                                "Store automatically opens and closes at these times. Server checks use India Standard Time (IST), even when this app is closed.",
                                color = TextMuted,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }

                    // Four built-in Store icons replace the free-form banner URL.
                    Surface(
                        color = BgInput,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, BorderSlate)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Store Icon (Customer App)",
                                color = TextMain,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.ExtraBold
                            )
                            FlowRow(
                                maxItemsInEachRow = 2,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                STORE_ICON_OPTIONS.forEach { option ->
                                    val isSelected = selectedStoreIcon == option.key
                                    OutlinedButton(
                                        onClick = { selectedStoreIcon = option.key },
                                        border = BorderStroke(
                                            if (isSelected) 2.dp else 1.dp,
                                            if (isSelected) EmeraldPrimary else BorderSlate
                                        ),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = if (isSelected) EmeraldPrimary.copy(alpha = 0.10f) else BgSurface,
                                            contentColor = TextMain
                                        ),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                        modifier = Modifier.width(145.dp).height(54.dp).testTag("store_icon_" + option.id)
                                    ) {
                                        Text(option.emoji, style = MaterialTheme.typography.titleLarge)
                                        Spacer(Modifier.width(6.dp))
                                        Column(horizontalAlignment = Alignment.Start) {
                                            Text(option.label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                            if (isSelected) Text("Selected", color = EmeraldPrimary, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Button(
                        onClick = {
                            if (openTime == closeTime) {
                                onToast("Open aur Close time alag set karein.", ToastKind.WARNING)
                            } else {
                                onSaveProfile(
                                    name,
                                    upiId,
                                    cuisine,
                                    phone,
                                    discountPct,
                                    discountMin,
                                    address,
                                    openTime + "-" + closeTime,
                                    selectedStoreIcon,
                                    latText,
                                    lngText
                                )
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("save_store_profile_button")
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Save Store Profile, Offers & GPS", fontWeight = FontWeight.ExtraBold)
                    }
                }
            }
        }
    }
}

private data class StoreIconOption(
    val id: String,
    val key: String,
    val label: String,
    val emoji: String
)

private val STORE_ICON_OPTIONS = listOf(
    StoreIconOption("grocery", "preset:grocery", "Grocery", "🛒"),
    StoreIconOption("vegetables", "preset:vegetables", "Vegetables", "🥬"),
    StoreIconOption("fruits", "preset:fruits", "Fruits", "🍎"),
    StoreIconOption("general", "preset:general", "General Store", "🏪")
)

private fun parseStoreHoursForPicker(value: String): Pair<String, String> {
    val canonical = Regex("""^([01]\d|2[0-3]):([0-5]\d)-([01]\d|2[0-3]):([0-5]\d)$""")
        .matchEntire(value.trim())
    if (canonical != null) {
        val open = canonical.groupValues[1] + ":" + canonical.groupValues[2]
        val close = canonical.groupValues[3] + ":" + canonical.groupValues[4]
        return open to close
    }

    val legacy = Regex("""^(\d{1,2}):([0-5]\d)\s*(AM|PM)\s*-\s*(\d{1,2}):([0-5]\d)\s*(AM|PM)$""", RegexOption.IGNORE_CASE)
        .matchEntire(value.trim())
    fun to24(hourText: String, minuteText: String, suffixText: String): String? {
        var hour = hourText.toIntOrNull() ?: return null
        val minute = minuteText.toIntOrNull() ?: return null
        if (hour !in 1..12 || minute !in 0..59) return null
        val suffix = suffixText.uppercase(Locale.US)
        if (suffix == "PM" && hour != 12) hour += 12
        if (suffix == "AM" && hour == 12) hour = 0
        return String.format(Locale.US, "%02d:%02d", hour, minute)
    }
    if (legacy != null) {
        val open = to24(legacy.groupValues[1], legacy.groupValues[2], legacy.groupValues[3])
        val close = to24(legacy.groupValues[4], legacy.groupValues[5], legacy.groupValues[6])
        if (open != null && close != null) return open to close
    }
    return "07:00" to "21:00"
}

private fun displayStoreTime(value: String): String {
    val parts = value.split(":")
    val hour = parts.getOrNull(0)?.toIntOrNull() ?: 7
    val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
    val suffix = if (hour >= 12) "PM" else "AM"
    val displayHour = when (hour % 12) { 0 -> 12; else -> hour % 12 }
    return String.format(Locale.US, "%02d:%02d %s", displayHour, minute, suffix)
}

private fun showStoreTimePicker(
    context: android.content.Context,
    currentValue: String,
    onSelected: (String) -> Unit
) {
    val parts = currentValue.split(":")
    val hour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 7
    val minute = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
    TimePickerDialog(
        context,
        { _, selectedHour, selectedMinute ->
            onSelected(String.format(Locale.US, "%02d:%02d", selectedHour, selectedMinute))
        },
        hour,
        minute,
        android.text.format.DateFormat.is24HourFormat(context)
    ).show()
}
