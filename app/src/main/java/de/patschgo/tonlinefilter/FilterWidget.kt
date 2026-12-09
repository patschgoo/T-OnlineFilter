package de.patschgo.tonlinefilter

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Home screen widget: shows the last result and has a "Check now" button. */
class FilterWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { manager.updateAppWidget(it, buildViews(context)) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_CHECK_NOW) {
            val settings = Settings(context)
            settings.status = "Checking…"
            FilterWorker.runNow(context)
        }
    }

    companion object {
        const val ACTION_CHECK_NOW = "de.patschgo.tonlinefilter.CHECK_NOW"

        /** Redraws every placed widget with the current status. */
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, FilterWidget::class.java))
            if (ids.isEmpty()) return
            val views = buildViews(context)
            ids.forEach { manager.updateAppWidget(it, views) }
        }

        private fun buildViews(context: Context): RemoteViews {
            val settings = Settings(context)
            val views = RemoteViews(context.packageName, R.layout.widget)
            views.setTextViewText(R.id.widgetStatus, settings.status)
            val lastMoved = settings.log.lineSequence().firstOrNull { it.isNotBlank() }
            views.setTextViewText(R.id.widgetLast, lastMoved?.let { "Last moved: $it" } ?: "Nothing moved yet")

            val checkIntent = Intent(context, FilterWidget::class.java).setAction(ACTION_CHECK_NOW)
            views.setOnClickPendingIntent(
                R.id.widgetCheck,
                PendingIntent.getBroadcast(
                    context, 0, checkIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            val openIntent = Intent(context, MainActivity::class.java)
            views.setOnClickPendingIntent(
                R.id.widgetRoot,
                PendingIntent.getActivity(
                    context, 1, openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            return views
        }
    }
}
