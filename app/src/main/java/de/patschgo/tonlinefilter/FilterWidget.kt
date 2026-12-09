package de.patschgo.tonlinefilter

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * Home screen widgets in three fixed sizes:
 * 4x1 [FilterWidget] (status, last moved mail, button), 2x1 [FilterWidgetMedium]
 * (short status and reload button) and 1x1 [FilterWidgetSmall] (reload button only).
 */
open class FilterWidget : AppWidgetProvider() {

    protected open val size: Size = Size.LARGE

    enum class Size { LARGE, MEDIUM, SMALL }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = buildViews(context, size, javaClass)
        ids.forEach { manager.updateAppWidget(it, views) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_CHECK_NOW) {
            Settings(context).report("Checking…", "Checking…")
            FilterWorker.runNow(context)
        }
    }

    companion object {
        const val ACTION_CHECK_NOW = "de.patschgo.tonlinefilter.CHECK_NOW"

        private val ALL = listOf(
            FilterWidget::class.java to Size.LARGE,
            FilterWidgetMedium::class.java to Size.MEDIUM,
            FilterWidgetSmall::class.java to Size.SMALL,
        )

        /** Redraws every placed widget with the current status. */
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            for ((cls, size) in ALL) {
                val ids = manager.getAppWidgetIds(ComponentName(context, cls))
                if (ids.isEmpty()) continue
                val views = buildViews(context, size, cls)
                ids.forEach { manager.updateAppWidget(it, views) }
            }
        }

        private fun buildViews(context: Context, size: Size, cls: Class<*>): RemoteViews {
            val settings = Settings(context)
            val layout = when (size) {
                Size.LARGE -> R.layout.widget
                Size.MEDIUM -> R.layout.widget_medium
                Size.SMALL -> R.layout.widget_small
            }
            val views = RemoteViews(context.packageName, layout)

            when (size) {
                Size.LARGE -> {
                    views.setTextViewText(R.id.widgetStatus, settings.status)
                    val lastMoved = settings.log.lineSequence().firstOrNull { it.isNotBlank() }
                    views.setTextViewText(
                        R.id.widgetLast,
                        lastMoved?.let { "Last moved: $it" } ?: "Nothing moved yet"
                    )
                }
                Size.MEDIUM -> views.setTextViewText(R.id.widgetStatus, settings.shortStatus)
                Size.SMALL -> Unit
            }

            val checkIntent = Intent(context, cls).setAction(ACTION_CHECK_NOW)
            views.setOnClickPendingIntent(
                R.id.widgetCheck,
                PendingIntent.getBroadcast(
                    context, size.ordinal, checkIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            if (size != Size.SMALL) {
                views.setOnClickPendingIntent(
                    R.id.widgetRoot,
                    PendingIntent.getActivity(
                        context, 100, Intent(context, MainActivity::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            }
            return views
        }
    }
}

class FilterWidgetMedium : FilterWidget() {
    override val size = Size.MEDIUM
}

class FilterWidgetSmall : FilterWidget() {
    override val size = Size.SMALL
}
