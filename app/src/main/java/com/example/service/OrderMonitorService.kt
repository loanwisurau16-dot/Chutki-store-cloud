package com.example.service

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.data.CloudflareStoreRepository
import com.example.util.OrderAlertManager
import com.example.util.StoreUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class OrderMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val repo by lazy { CloudflareStoreRepository(applicationContext) }
    private var monitorJob: Job? = null
    private var activeUid: String? = null
    private var appForeground = true
    private val monitorPreferences by lazy {
        getSharedPreferences(MONITOR_PREFERENCES, Context.MODE_PRIVATE)
    }
    private val appStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_SET_APP_FOREGROUND) return
            val uid = intent.getStringExtra(EXTRA_STORE_UID)
                ?: activeUid
                ?: monitorPreferences.getString(KEY_STORE_UID, null)
            appForeground = intent.getBooleanExtra(
                EXTRA_APP_FOREGROUND,
                monitorPreferences.getBoolean(KEY_APP_FOREGROUND, true)
            )
            activeUid = uid
            persistMonitorState(uid, appForeground)
            updateOrderMonitoring()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(
            this,
            appStateReceiver,
            IntentFilter(ACTION_SET_APP_FOREGROUND),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = OrderAlertManager.buildMonitorNotification(this)
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            OrderAlertManager.MONITOR_NOTIFICATION_ID,
            notification,
            fgsType
        )

        if (intent?.action == ACTION_STOP_RING) {
            OrderAlertManager.stopLoudRinging(this)
            return START_STICKY
        }
        if (intent?.action == ACTION_STOP_SERVICE) {
            OrderAlertManager.stopLoudRinging(this)
            OrderAlertManager.clearAllOrderNotifications(this)
            monitorPreferences.edit().clear().apply()
            stopSelf()
            return START_NOT_STICKY
        }

        val uid = intent?.getStringExtra(EXTRA_STORE_UID)
            ?: activeUid
            ?: monitorPreferences.getString(KEY_STORE_UID, null)
        if (uid.isNullOrBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }

        activeUid = uid
        appForeground = intent?.getBooleanExtra(
            EXTRA_APP_FOREGROUND,
            monitorPreferences.getBoolean(KEY_APP_FOREGROUND, true)
        ) ?: monitorPreferences.getBoolean(KEY_APP_FOREGROUND, true)
        persistMonitorState(uid, appForeground)
        updateOrderMonitoring()
        return START_STICKY
    }

    private fun persistMonitorState(uid: String?, foreground: Boolean) {
        monitorPreferences.edit().apply {
            if (uid.isNullOrBlank()) remove(KEY_STORE_UID) else putString(KEY_STORE_UID, uid)
            putBoolean(KEY_APP_FOREGROUND, foreground)
        }.apply()
    }

    private fun updateOrderMonitoring() {
        val uid = activeUid
        if (appForeground || uid.isNullOrBlank()) {
            monitorJob?.cancel()
            monitorJob = null
            if (appForeground) OrderAlertManager.stopLoudRinging(this)
            return
        }
        if (monitorJob?.isActive != true) startListeningForOrders(uid)
    }

    private fun startListeningForOrders(uid: String) {
        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            repo.observeStoreOrdersForBackground(uid).collect { orders ->
                OrderAlertManager.syncActiveOrderNotifications(this@OrderMonitorService, orders)
                val hasActionableOrder = orders.any { StoreUtils.isActionableKotOrder(it) }
                if (hasActionableOrder && OrderAlertManager.isSoundEnabled) {
                    OrderAlertManager.startLoudRinging(this@OrderMonitorService)
                } else {
                    OrderAlertManager.stopLoudRinging(this@OrderMonitorService)
                }
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        OrderAlertManager.stopLoudRinging(this)
        stopSelf()
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        OrderAlertManager.stopLoudRinging(this)
        // Remove the foreground monitor notification even when Android stops the service directly.
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        runCatching { unregisterReceiver(appStateReceiver) }
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_STORE_UID = "extra_store_uid"
        const val ACTION_STOP_RING = "com.example.action.STOP_RING"
        const val ACTION_STOP_SERVICE = "com.example.action.STOP_SERVICE"
        const val ACTION_SET_APP_FOREGROUND = "com.example.action.SET_APP_FOREGROUND"
        const val EXTRA_APP_FOREGROUND = "extra_app_foreground"
        private const val MONITOR_PREFERENCES = "chutki_store_order_monitor"
        private const val KEY_STORE_UID = "store_uid"
        private const val KEY_APP_FOREGROUND = "app_foreground"

        fun start(context: Context, uid: String) {
            if (uid.isBlank()) return
            val intent = Intent(context, OrderMonitorService::class.java).apply {
                putExtra(EXTRA_STORE_UID, uid)
                putExtra(EXTRA_APP_FOREGROUND, true)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun setAppForeground(context: Context, uid: String, foreground: Boolean) {
            if (uid.isBlank()) return
            context.getSharedPreferences(MONITOR_PREFERENCES, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_STORE_UID, uid)
                .putBoolean(KEY_APP_FOREGROUND, foreground)
                .apply()
            val intent = Intent(ACTION_SET_APP_FOREGROUND).apply {
                setPackage(context.packageName)
                putExtra(EXTRA_STORE_UID, uid)
                putExtra(EXTRA_APP_FOREGROUND, foreground)
            }
            context.sendBroadcast(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, OrderMonitorService::class.java).apply {
                action = ACTION_STOP_SERVICE
            }
            context.getSharedPreferences(MONITOR_PREFERENCES, Context.MODE_PRIVATE)
                .edit().clear().apply()
            runCatching {
                context.stopService(intent)
            }
        }
    }
}
