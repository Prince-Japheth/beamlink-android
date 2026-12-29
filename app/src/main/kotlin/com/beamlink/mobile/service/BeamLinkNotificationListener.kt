package com.beamlink.mobile.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.beamlink.mobile.BeamLinkApplication
import com.beamlink.protocol.model.NotificationMirrorPayload
import java.util.concurrent.ConcurrentHashMap

/**
 * Mirrors posted Android notifications to the paired Mac over BeamLink's E2EE channel
 * when the user enables "Sync Notifications" in Settings and grants Notification Access.
 */
class BeamLinkNotificationListener : NotificationListenerService() {
    private val recentSignatures = ConcurrentHashMap<String, Long>()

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

        // Deduplicate rapid reposts within 3 seconds.
        val sig = "$pkg|$title|$body"
        val now = System.currentTimeMillis()
        val prev = recentSignatures[sig]
        if (prev != null && now - prev < 3_000L) return
        recentSignatures[sig] = now
        if (recentSignatures.size > 128) {
            recentSignatures.entries.removeIf { now - it.value > 15_000L }
        }

        val appName = runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(pkg.substringAfterLast('.'))

        val payload = NotificationMirrorPayload(
            id = "${statusBarNotif.key.hashCode()}-$now",
            appName = appName.take(40),
            packageName = pkg.take(80),
            title = title.take(120),
            body = body.take(360),
            postTs = statusBarNotif.postTime
        )
        graph.engine.sendNotificationMirror(payload)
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
