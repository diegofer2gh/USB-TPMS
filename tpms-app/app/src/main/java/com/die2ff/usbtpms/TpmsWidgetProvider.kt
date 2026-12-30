package com.die2ff.usbtpms

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Small round home-screen indicator for the overall TPMS state. */
class TpmsWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        TpmsManager.init(context)
        appWidgetIds.forEach { updateWidget(context, appWidgetManager, it) }
    }

    companion object {
        fun updateAll(context: Context) {
            TpmsManager.init(context)
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, TpmsWidgetProvider::class.java)
            manager.getAppWidgetIds(component).forEach { updateWidget(context, manager, it) }
        }

        private fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val views = RemoteViews(context.packageName, R.layout.tpms_widget)
            views.setImageViewResource(R.id.tpms_widget_icon, statusIcon())

            val openApp = PendingIntent.getActivity(
                context,
                widgetId,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.tpms_widget_root, openApp)
            manager.updateAppWidget(widgetId, views)
        }

        private fun statusIcon(): Int {
            val state = TpmsManager.tpmsState.value
            val tires = buildList {
                add(state.frontLeft)
                add(state.frontRight)
                add(state.rearLeft)
                add(state.rearRight)
                if (TpmsManager.spareEnabled.value) add(state.spare)
            }
            val knownTires = tires.filterNotNull()
            val alarms = TpmsManager.activeAlarms.value.values
            val hasPressureOrTemperatureProblem = alarms.any {
                it.endsWith(":Low") || it.endsWith(":High") ||
                    it.endsWith(":FastLeak") || it.endsWith(":SlowLeak") ||
                    it.endsWith(":Temp")
            } || knownTires.any { tire ->
                tire.pressurePsi < TpmsManager.lowPressurePsi.value ||
                    tire.pressurePsi > TpmsManager.highPressurePsi.value ||
                    tire.temperatureC > TpmsManager.highTempC.value ||
                    (tire.status and 0x08) != 0
            }
            if (hasPressureOrTemperatureProblem) return R.drawable.tpms_widget_rojo

            val hasLowBattery = alarms.any { it.endsWith(":Batt") } ||
                knownTires.any { it.isLowBattery }
            if (hasLowBattery) return R.drawable.tpms_widget_amarillo

            val offlineMinutes = TpmsManager.offlineAlarmMinutes.value
            val hasMissingOrStaleData = tires.any { tire ->
                tire == null || tire.cached || tire.noSignal ||
                    (offlineMinutes > 0 && tire.measurementAgeMs() > offlineMinutes * 60_000L)
            }
            if (hasMissingOrStaleData || knownTires.isEmpty()) return R.drawable.tpms_widget_gris
            return R.drawable.tpms_widget_verde
        }
    }
}
