package com.example

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Downloads Store APK updates through the Chutki Worker and opens Android's
 * package installer from a private FileProvider URI. The browser is never used,
 * so GitHub release URLs are not exposed to the user.
 */
object AppUpdateChecker {
    private const val TAG = "ChutkiAppUpdate"
    private const val MANIFEST_URL =
        "https://chutki-api.nurhussainpramanik15.workers.dev/api/app-updates/store/manifest"
    private const val MIME_APK = "application/vnd.android.package-archive"
    private const val PREFS_NAME = "chutki_store_app_update"
    private const val KEY_PENDING_APK = "pending_apk_path"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 60_000
    private const val MAX_APK_BYTES = 100L * 1024L * 1024L

    private val downloadInProgress = AtomicBoolean(false)
    private val checkInProgress = AtomicBoolean(false)
    private val lastPromptedVersionCode = java.util.concurrent.atomic.AtomicLong(0L)

    fun checkForUpdate(activity: Activity) {
        if (!checkInProgress.compareAndSet(false, true)) return
        Thread {
            var connection: HttpURLConnection? = null
            try {
                val manifestUrl = if (BuildConfig.UPDATE_CHANNEL == "beta") {
                    "https://chutki-api.nurhussainpramanik15.workers.dev/api/app-updates/store/beta/manifest"
                } else MANIFEST_URL
                connection = openConnection(manifestUrl, "application/json")
                if (connection.responseCode !in 200..299) return@Thread

                val manifest = connection.inputStream.bufferedReader(Charsets.UTF_8).use {
                    JSONObject(it.readText())
                }
                val downloadUrl = manifest.optString("downloadUrl").trim()
                val remotePackage = manifest.optString("packageName").trim()
                if (!isTrustedStoreUpdateDownloadUrl(downloadUrl, BuildConfig.UPDATE_CHANNEL)) return@Thread
                if (remotePackage != activity.packageName) return@Thread

                @Suppress("DEPRECATION")
                val packageInfo = activity.packageManager.getPackageInfo(activity.packageName, 0)
                val installedVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    packageInfo.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    packageInfo.versionCode.toLong()
                }
                val latestVersionCode = manifest.optLong("versionCode", 0L)
                if (latestVersionCode <= installedVersionCode) return@Thread
                if (lastPromptedVersionCode.get() == latestVersionCode) return@Thread

                val versionName = manifest.optString("versionName", "Latest version")
                val releaseNotes = manifest.optString("releaseNotes", "").trim()
                val forceUpdate = manifest.optBoolean("forceUpdate", false)
                val apkSha256 = manifest.optString("apkSha256").trim()
                val message = buildString {
                    append("A new version (").append(versionName).append(") is available.")
                    if (releaseNotes.isNotBlank()) append("\n\n").append(releaseNotes)
                    append("\n\nThe update will download securely inside Chutki Store.")
                }

                activity.runOnUiThread {
                    if (activity.isFinishing || (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed)) return@runOnUiThread
                    if (lastPromptedVersionCode.get() == latestVersionCode) return@runOnUiThread
                    lastPromptedVersionCode.set(latestVersionCode)
                    val dialog = AlertDialog.Builder(activity)
                        .setTitle(if (forceUpdate) "Update required" else "Update available")
                        .setMessage(message)
                        .setPositiveButton("Download update") { _, _ ->
                            downloadAndInstall(activity, downloadUrl, latestVersionCode, apkSha256)
                        }
                    if (!forceUpdate) dialog.setNegativeButton("Later", null)
                    dialog.setCancelable(!forceUpdate)
                    dialog.show()
                }
            } catch (error: Exception) {
                // An unavailable update server must never block app startup or sign-in.
                Log.w(TAG, "Update check skipped", error)
            } finally {
                connection?.disconnect()
                checkInProgress.set(false)
            }
        }.start()
    }

    /**
     * Called from Activity.onResume after the user returns from Android's
     * "Install unknown apps" permission screen.
     */
    fun resumePendingInstall(activity: Activity) {
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val path = prefs.getString(KEY_PENDING_APK, null) ?: return
        val apk = File(path)
        if (!apk.isFile || apk.length() <= 0L) {
            prefs.edit().remove(KEY_PENDING_APK).apply()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) return
        launchPackageInstaller(activity, apk)
    }

    private fun downloadAndInstall(
        activity: Activity,
        downloadUrl: String,
        expectedVersionCode: Long,
        expectedSha256: String
    ) {
        if (!downloadInProgress.compareAndSet(false, true)) return

        val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 100
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val status = TextView(activity).apply {
            text = "Connecting to Chutki update server…"
            setPadding(0, 0, 0, 18)
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 14, 28, 8)
            addView(status)
            addView(progress)
        }
        val cancelled = AtomicBoolean(false)
        val activeConnection = AtomicReference<HttpURLConnection?>(null)
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Downloading Chutki Store update")
            .setView(content)
            .setNegativeButton("Cancel") { _, _ ->
                cancelled.set(true)
                activeConnection.get()?.disconnect()
            }
            .setCancelable(false)
            .create()
        dialog.show()

        Thread {
            val updateDir = File(activity.cacheDir, "updates")
            val temporaryApk = File(updateDir, "Chutki-Store-update.apk.part")
            val finalApk = File(updateDir, "Chutki-Store-update.apk")
            var connection: HttpURLConnection? = null
            try {
                if (!updateDir.exists() && !updateDir.mkdirs()) {
                    error("Could not create the update download folder.")
                }
                temporaryApk.delete()
                connection = openConnection(downloadUrl, MIME_APK)
                activeConnection.set(connection)
                val statusCode = connection.responseCode
                if (statusCode !in 200..299) {
                    error("Update server returned HTTP $statusCode.")
                }
                val contentLength = connection.contentLengthLong
                if (contentLength > MAX_APK_BYTES) error("Update APK is larger than expected.")

                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var lastUiUpdate = 0L
                connection.inputStream.use { input ->
                    FileOutputStream(temporaryApk).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (cancelled.get()) throw InterruptedException("Download cancelled.")
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            downloaded += count
                            if (downloaded > MAX_APK_BYTES) error("Update APK is larger than expected.")

                            if (System.currentTimeMillis() - lastUiUpdate >= 250L) {
                                lastUiUpdate = System.currentTimeMillis()
                                val current = downloaded
                                activity.runOnUiThread {
                                    if (!activity.isFinishing && dialog.isShowing) {
                                        if (contentLength > 0L) {
                                            progress.isIndeterminate = false
                                            progress.progress = ((current * 100L) / contentLength).toInt().coerceIn(0, 100)
                                            status.text = "Downloaded ${formatBytes(current)} of ${formatBytes(contentLength)}"
                                        } else {
                                            status.text = "Downloaded ${formatBytes(current)}…"
                                        }
                                    }
                                }
                            }
                        }
                        output.fd.sync()
                    }
                }
                if (downloaded <= 0L) error("The update server returned an empty APK.")

                val actualSha256 = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                if (expectedSha256.isNotBlank() &&
                    !actualSha256.equals(expectedSha256.removePrefix("sha256:"), ignoreCase = true)
                ) {
                    error("The downloaded APK did not pass its integrity check.")
                }

                @Suppress("DEPRECATION")
                val archivedPackage = activity.packageManager.getPackageArchiveInfo(temporaryApk.absolutePath, 0)
                    ?: error("The downloaded file is not a valid Android APK.")
                val archiveVersion = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    archivedPackage.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    archivedPackage.versionCode.toLong()
                }
                if (archivedPackage.packageName != activity.packageName) {
                    error("The downloaded APK belongs to a different app.")
                }
                if (archiveVersion != expectedVersionCode) {
                    error("The downloaded APK version does not match the update information.")
                }

                finalApk.delete()
                if (!temporaryApk.renameTo(finalApk)) {
                    error("Could not prepare the downloaded update for installation.")
                }
                activity.getSharedPreferences(PREFS_NAME, Activity.MODE_PRIVATE)
                    .edit().putString(KEY_PENDING_APK, finalApk.absolutePath).apply()

                activity.runOnUiThread {
                    if (dialog.isShowing) dialog.dismiss()
                    Toast.makeText(activity, "Update downloaded. Opening Android installer…", Toast.LENGTH_SHORT).show()
                    if (!activity.isFinishing) installOrRequestPermission(activity, finalApk)
                }
            } catch (error: Exception) {
                temporaryApk.delete()
                if (!cancelled.get()) {
                    Log.e(TAG, "Store update download failed", error)
                    activity.runOnUiThread {
                        if (dialog.isShowing) dialog.dismiss()
                        if (!activity.isFinishing) {
                            AlertDialog.Builder(activity)
                                .setTitle("Update download failed")
                                .setMessage(error.message ?: "Please check your internet connection and try again.")
                                .setPositiveButton("OK", null)
                                .show()
                        }
                    }
                } else {
                    activity.runOnUiThread { if (dialog.isShowing) dialog.dismiss() }
                }
            } finally {
                connection?.disconnect()
                activeConnection.set(null)
                downloadInProgress.set(false)
            }
        }.start()
    }

    private fun installOrRequestPermission(activity: Activity, apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            AlertDialog.Builder(activity)
                .setTitle("Allow Chutki Store updates")
                .setMessage("Android needs permission to install updates downloaded by Chutki Store. Allow “Install unknown apps”, then return here.")
                .setPositiveButton("Open settings") { _, _ ->
                    try {
                        activity.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:${activity.packageName}")
                            )
                        )
                    } catch (error: Exception) {
                        Log.e(TAG, "Unable to open install permission settings", error)
                        Toast.makeText(activity, "Open Settings and allow Chutki Store to install unknown apps.", Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton("Later", null)
                .show()
            return
        }
        launchPackageInstaller(activity, apk)
    }

    private fun launchPackageInstaller(activity: Activity, apk: File) {
        try {
            val uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                apk
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, MIME_APK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.getSharedPreferences(PREFS_NAME, Activity.MODE_PRIVATE)
                .edit().remove(KEY_PENDING_APK).apply()
            activity.startActivity(installIntent)
        } catch (error: Exception) {
            Log.e(TAG, "Unable to open Android package installer", error)
            Toast.makeText(activity, "Could not open Android installer. Please try the update again.", Toast.LENGTH_LONG).show()
        }
    }

    private fun openConnection(url: String, accept: String): HttpURLConnection {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("Accept", accept)
            setRequestProperty("Cache-Control", "no-cache")
        }
        return connection
    }

    private fun formatBytes(bytes: Long): String =
        if (bytes >= 1024L * 1024L) "${"%.1f".format(bytes / (1024.0 * 1024.0))} MB"
        else "${(bytes / 1024L).coerceAtLeast(1L)} KB"
}

internal fun isTrustedStoreUpdateDownloadUrl(
    value: String,
    channel: String = BuildConfig.UPDATE_CHANNEL
): Boolean = runCatching {
    val parsed = URL(value)
    parsed.protocol.equals("https", ignoreCase = true) &&
        parsed.host.equals("chutki-api.nurhussainpramanik15.workers.dev", ignoreCase = true) &&
        parsed.path == (if (channel == "beta") "/api/app-updates/store/beta/download" else "/api/app-updates/store/download") &&
        parsed.userInfo == null &&
        parsed.port == -1 &&
        parsed.query == null &&
        parsed.ref == null
}.getOrDefault(false)
