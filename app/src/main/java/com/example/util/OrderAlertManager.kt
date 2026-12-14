package com.example.util

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import java.nio.ByteBuffer
import java.nio.ByteOrder
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.model.StoreOrder
import com.example.service.OrderMonitorService
import java.util.Collections

object OrderAlertManager {

    const val ORDER_CHANNEL_ID = "kot_orders_chime_v2"
    const val MONITOR_CHANNEL_ID = "store_monitor_channel_v1"
    const val MONITOR_NOTIFICATION_ID = 1001
    private const val CHIME_SAMPLE_RATE = 22_050
    private const val CHIME_LOOP_DURATION_MS = 2_800

    private val notifiedOrderIds = Collections.synchronizedSet(mutableSetOf<String>())
    private var chimeTrack: AudioTrack? = null
    private var previousAlarmVolume: Int? = null

    @Volatile
    var isSoundEnabled: Boolean = true
        private set

    fun setSoundEnabled(enabled: Boolean) {
        isSoundEnabled = enabled
        if (!enabled) {
            stopLoudRinging()
        }
    }

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val alarmAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        if (manager.getNotificationChannel(ORDER_CHANNEL_ID) == null) {
            val orderChannel = NotificationChannel(
                ORDER_CHANNEL_ID,
                "New Order Alerts (Loud Ring)",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Loud ringing alerts and heads-up notifications for incoming KOT orders"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 600, 300, 600, 300, 800)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, alarmAttrs)
                runCatching { setBypassDnd(true) }
            }
            manager.createNotificationChannel(orderChannel)
        }

        if (manager.getNotificationChannel(MONITOR_CHANNEL_ID) == null) {
            val monitorChannel = NotificationChannel(
                MONITOR_CHANNEL_ID,
                "Store Live Order Listener",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps store connected in background to receive new orders immediately"
                setShowBadge(false)
            }
            manager.createNotificationChannel(monitorChannel)
        }
    }

    fun buildMonitorNotification(context: Context): Notification {
        ensureChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            context,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, MONITOR_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Gossaigaon Store Online")
            .setContentText("Listening for incoming grocery KOT orders...")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingOpen)
            .build()
    }

    fun showNewOrderNotification(context: Context, order: StoreOrder) {
        if (order.orderId.isBlank()) return
        if (!notifiedOrderIds.add(order.orderId)) return

        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("order_id", order.orderId)
        }
        val pendingOpen = PendingIntent.getActivity(
            context,
            order.orderId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(context, OrderMonitorService::class.java).apply {
            action = OrderMonitorService.ACTION_STOP_RING
        }
        val pendingStop = PendingIntent.getService(
            context,
            order.orderId.hashCode() + 1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val shortCode = order.orderId.takeLast(6)
        val totalItems = order.items.sumOf { it.qty.coerceAtLeast(1) }
        val amount = EarningsCalculator.formatRupees(order.itemsValue)
        val payMode = order.paymentMode.ifBlank { "COD" }
        val itemsSummary = order.items.take(3).joinToString(", ") { "${it.qty}x ${it.name}" }

        val title = "NEW ORDER #$shortCode ($amount)"
        val body = "$totalItems items • $payMode" +
            if (itemsSummary.isNotBlank()) "\n$itemsSummary" else ""

        val notification = NotificationCompat.Builder(context, ORDER_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText("$totalItems items • $payMode • Tap to Accept")
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setDefaults(NotificationCompat.DEFAULT_VIBRATE)
            .setVibrate(longArrayOf(0, 600, 300, 600, 300, 800))
            .setContentIntent(pendingOpen)
            .addAction(
                android.R.drawable.ic_media_pause,
                "Stop Ring",
                pendingStop
            )
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(notificationIdFor(order.orderId), notification)
        }
    }

    fun syncActiveOrderNotifications(context: Context, orders: List<StoreOrder>) {
        val actionable = orders.filter { StoreUtils.isActionableKotOrder(it) }
        val actionableIds = actionable.map { it.orderId }.toSet()

        val staleIds = notifiedOrderIds.filter { it !in actionableIds }
        staleIds.forEach { oldId ->
            cancelOrderNotification(context, oldId)
        }

        actionable.forEach { order ->
            showNewOrderNotification(context, order)
        }
    }

    fun cancelOrderNotification(context: Context, orderId: String) {
        notifiedOrderIds.remove(orderId)
        runCatching {
            NotificationManagerCompat.from(context).cancel(notificationIdFor(orderId))
        }
    }

    fun clearAllOrderNotifications(context: Context) {
        val ids = notifiedOrderIds.toList()
        ids.forEach { cancelOrderNotification(context, it) }
    }

    @Synchronized
    fun startLoudRinging(context: Context) {
        if (!isSoundEnabled) return
        if (chimeTrack?.playState == AudioTrack.PLAYSTATE_PLAYING) return

        val appCtx = context.applicationContext
        boostAlarmVolumeTemporarily(appCtx)
        startVibration(appCtx)

        val started = runCatching {
            stopPlayerOnly()
            val pcm = buildStoreOrderChimePcm()
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(CHIME_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(pcm.size)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            if (track.state != AudioTrack.STATE_INITIALIZED) {
                track.release()
                error("Could not initialize Store order chime")
            }
            val written = track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
            if (written != pcm.size) {
                track.release()
                error("Could not load Store order chime")
            }
            val loopResult = track.setLoopPoints(0, pcm.size / 2, -1)
            if (loopResult != AudioTrack.SUCCESS) {
                track.release()
                error("Could not loop Store order chime")
            }
            track.setVolume(0.82f)
            track.play()
            chimeTrack = track
            true
        }.getOrDefault(false)

        if (!started) {
            StoreUtils.playOrderChimePulse()
        }
    }

    @Synchronized
    fun stopLoudRinging(context: Context? = null) {
        stopPlayerOnly()
        context?.let {
            stopVibration(it.applicationContext)
            restoreAlarmVolume(it.applicationContext)
        }
    }

    @Synchronized
    fun isRinging(): Boolean = chimeTrack?.playState == AudioTrack.PLAYSTATE_PLAYING

    private fun stopPlayerOnly() {
        runCatching {
            chimeTrack?.let { track ->
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.stop()
                track.flush()
                track.release()
            }
        }
        chimeTrack = null
    }

    /**
     * Four-note G-major bell phrase synthesized locally. It sounds consistently
     * on every handset and does not depend on the device's chosen alarm ringtone.
     * A quiet tail separates each phrase so the repeating alert is less harsh.
     */
    private fun buildStoreOrderChimePcm(): ByteArray {
        val totalSamples = CHIME_SAMPLE_RATE * CHIME_LOOP_DURATION_MS / 1000
        val samples = DoubleArray(totalSamples)
        val frequencies = intArrayOf(784, 988, 1175, 1568) // G5, B5, D6, G6
        val noteStartsMs = intArrayOf(0, 250, 500, 750)
        val noteDurationMs = 650

        for (noteIndex in frequencies.indices) {
            val frequency = frequencies[noteIndex]
            val startSample = CHIME_SAMPLE_RATE * noteStartsMs[noteIndex] / 1000
            val noteSamples = CHIME_SAMPLE_RATE * noteDurationMs / 1000
            for (offset in 0 until noteSamples) {
                val sampleIndex = startSample + offset
                if (sampleIndex >= totalSamples) break
                val time = offset.toDouble() / CHIME_SAMPLE_RATE
                val attack = (offset.toDouble() / (CHIME_SAMPLE_RATE * 0.008)).coerceIn(0.0, 1.0)
                val decay = exp(-time * 4.8)
                val fundamental = sin(2.0 * PI * frequency * time)
                val secondPartial = 0.28 * sin(2.0 * PI * frequency * 2.76 * time) * exp(-time * 8.0)
                val thirdPartial = 0.10 * sin(2.0 * PI * frequency * 4.08 * time) * exp(-time * 12.0)
                samples[sampleIndex] += 0.42 * attack * decay *
                    (fundamental + secondPartial + thirdPartial)
            }
        }

        val peak = samples.maxOf { kotlin.math.abs(it) }.coerceAtLeast(0.0001)
        val scale = 0.86 / peak
        val pcm = ByteBuffer.allocate(totalSamples * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { sample ->
            val normalized = (sample * scale).coerceIn(-1.0, 1.0)
            pcm.putShort((normalized * Short.MAX_VALUE).toInt().toShort())
        }
        return pcm.array()
    }

    private fun boostAlarmVolumeTemporarily(context: Context) {
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val current = am.getStreamVolume(AudioManager.STREAM_ALARM)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            val target = (max * 0.85f).toInt().coerceAtLeast(1)
            if (current < target) {
                if (previousAlarmVolume == null) {
                    previousAlarmVolume = current
                }
                am.setStreamVolume(AudioManager.STREAM_ALARM, target, 0)
            }
        }
    }

    private fun restoreAlarmVolume(context: Context) {
        val prev = previousAlarmVolume ?: return
        previousAlarmVolume = null
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            am.setStreamVolume(AudioManager.STREAM_ALARM, prev, 0)
        }
    }

    private fun startVibration(context: Context) {
        runCatching {
            val pattern = longArrayOf(0, 500, 300, 500, 600)
            val vibrator = getVibrator(context) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, 0)
            }
        }
    }

    private fun stopVibration(context: Context) {
        runCatching {
            getVibrator(context)?.cancel()
        }
    }

    private fun getVibrator(context: Context): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun notificationIdFor(orderId: String): Int =
        2000 + (orderId.hashCode() and 0x7FFF)
}
