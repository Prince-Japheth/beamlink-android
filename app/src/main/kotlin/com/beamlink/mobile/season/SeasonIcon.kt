package com.beamlink.mobile.season

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.beamlink.protocol.util.ChurchYear
import com.beamlink.protocol.util.Season
import java.time.LocalDate

/**
 * Automatically dresses the BeamLink launcher icon for the current Christian season.
 * Each season has its own activity-alias in AndroidManifest.xml; only one is enabled at a time.
 */
object SeasonIcon {
    private const val EVERYDAY_ALIAS = "com.beamlink.mobile.icon.Everyday"

    private fun aliasFor(season: Season?): String =
        if (season == null) EVERYDAY_ALIAS else "com.beamlink.mobile.icon.${season.name}"

    fun update(context: Context, today: LocalDate = LocalDate.now()) {
        val pm = context.packageManager
        val wanted = aliasFor(ChurchYear.seasonOn(today))
        val all = listOf(EVERYDAY_ALIAS) + Season.entries.map(::aliasFor)

        // Enable wanted alias FIRST so the app is never briefly icon-less
        for (name in listOf(wanted) + (all - wanted)) {
            val component = ComponentName(context.packageName, name)
            val isEnabled = when (pm.getComponentEnabledSetting(component)) {
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> name == EVERYDAY_ALIAS
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                else -> false
            }
            val shouldBeEnabled = (name == wanted)
            if (isEnabled == shouldBeEnabled) continue
            pm.setComponentEnabledSetting(
                component,
                if (shouldBeEnabled) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                },
                PackageManager.DONT_KILL_APP
            )
        }
    }
}

class SeasonDateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED -> SeasonIcon.update(context)
        }
    }
}
