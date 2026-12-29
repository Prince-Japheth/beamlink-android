package com.beamlink.mobile.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Base64
import com.beamlink.mobile.BeamLinkApplication
import com.beamlink.protocol.model.NotificationMirrorPayload
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Mirrors posted Android notifications to the paired Mac over BeamLink's E2EE channel
 * when the user enables "Sync Notifications" in Settings and grants Notification Access.
 */
class BeamLinkNotificationListener : NotificationListenerService() {
    private val lastByKey = ConcurrentHashMap<String, String>()
    private val recentSignatures = ConcurrentHashMap<String, Long>()
    private val appIconCache = ConcurrentHashMap<String, String>()

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val key = sbn?.key ?: return
        lastByKey.remove(key)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val statusBarNotif = sbn ?: return
        val pkg = statusBarNotif.packageName ?: return
        if (pkg == packageName) return

        val app = application as? BeamLinkApplication ?: return
        val graph = app.appGraph
        if (!graph.preferences.value.syncNotifications) return

        val notif = statusBarNotif.notification ?: return
        // Skip ongoing foreground-service notifications and group summaries.
        if (statusBarNotif.isOngoing) return
        if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notif.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val body = (
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)
            )?.toString()?.trim().orEmpty()
        if (title.isEmpty() && body.isEmpty()) return

        // Suppress repeated progress-bar / FLAG_ONLY_ALERT_ONCE updates for the same notification key
        // while the title & body are unchanged (or while progress is ticking).
        val key = statusBarNotif.key
        val textSig = "$pkg|$title|$body"
        val progressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val isIndeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        val hasProgress = progressMax > 0 || isIndeterminate
        val prevText = lastByKey[key]
        if (prevText != null) {
            if (prevText == textSig) return
            if (hasProgress && (notif.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0) return
        }
        lastByKey[key] = textSig
        if (lastByKey.size > 256) {
            lastByKey.clear()
            lastByKey[key] = textSig
        }

        // Deduplicate rapid reposts across different keys within 5 seconds.
        val now = System.currentTimeMillis()
        val prev = recentSignatures[textSig]
        if (prev != null && now - prev < 5_000L) return
        recentSignatures[textSig] = now
        if (recentSignatures.size > 128) {
            recentSignatures.entries.removeIf { now - it.value > 30_000L }
        }

        val appName = runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(pkg.substringAfterLast('.'))

        val iconBase64 = getOrEncodeAppIcon(pkg)
        val payload = NotificationMirrorPayload(
            // Stable ID per Android notification key so macOS replaces/updates it in place.
            id = "mirror-${key.hashCode()}",
            appName = appName.take(40),
            packageName = pkg.take(80),
            title = title.take(120),
            body = body.take(360),
            postTs = statusBarNotif.postTime,
            appIconBase64 = iconBase64
        )
        graph.engine.sendNotificationMirror(payload)
    }

    private fun getOrEncodeAppIcon(pkg: String): String? {
        appIconCache[pkg]?.let { return it }
        return runCatching {
            val drawable = packageManager.getApplicationIcon(pkg)
            val size = 64
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 90, out)
            bmp.recycle()
            val bytes = out.toByteArray()
            if (bytes.size > 16_384) return null
            val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
            if (appIconCache.size > 40) appIconCache.clear()
            appIconCache[pkg] = encoded
            encoded
        }.getOrNull()
    }

    companion object {
        fun isAccessGranted(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val target = ComponentName(context, BeamLinkNotificationListener::class.java).flattenToString()
            return flat.split(':').any { it.equals(target, ignoreCase = true) }
        }
    }
}
